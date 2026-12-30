//! Bounded pre-flight media preparation for cloud prompts.
//! The caller supplies the trusted FFmpeg executable; Concat's normal local
//! rendering remains in-process and does not depend on this executable.
use std::{
    ffi::OsString,
    fs, io,
    path::{Path, PathBuf},
    process::{Command, Stdio},
    sync::atomic::{AtomicBool, Ordering},
    time::{Duration, Instant},
};

/// Output encoding selected by the task's input contract.
#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum MediaPayload {
    /// At most 720 pixels high and 1280 wide, H.264 at CRF 24.
    Video,
    /// At most 1024 pixels on the long edge, WebP quality 80.
    Image,
    /// Lossless RGBA when alpha must survive.
    ImageAlpha,
    /// 16 kHz mono Opus.
    Audio,
}

impl MediaPayload {
    fn name(self) -> &'static str {
        match self {
            Self::Video => "input.mp4",
            Self::Image => "input.webp",
            Self::ImageAlpha => "input.png",
            Self::Audio => "input.opus",
        }
    }
    fn cap(self) -> u64 {
        match self {
            Self::Video => 32 * 1024 * 1024,
            Self::Image | Self::ImageAlpha => 8 * 1024 * 1024,
            Self::Audio => 2 * 1024 * 1024,
        }
    }
}

/// A prepared local file. The private temporary directory lives until the
/// upload consumer drops this value.
pub struct PreparedMedia {
    _directory: tempfile::TempDir,
    path: PathBuf,
    bytes: u64,
}
impl PreparedMedia {
    /// Path to the complete optimized media file.
    pub fn path(&self) -> &Path {
        &self.path
    }
    /// Byte length verified after the encoder exits.
    pub fn bytes(&self) -> u64 {
        self.bytes
    }
}

fn command_args(
    source: &Path,
    output: &Path,
    kind: MediaPayload,
    start: f64,
    duration: f64,
) -> Vec<OsString> {
    let mut args: Vec<OsString> = [
        "-nostdin",
        "-hide_banner",
        "-loglevel",
        "error",
        "-y",
        "-protocol_whitelist",
        "file,pipe",
        "-threads",
        "2",
        "-filter_threads",
        "1",
    ]
    .into_iter()
    .map(Into::into)
    .collect();
    let mut push = |v: &str| args.push(v.into());
    if !matches!(kind, MediaPayload::Image | MediaPayload::ImageAlpha) {
        push("-ss");
        push(&format!("{start:.6}"));
    }
    push("-i");
    args.push(source.as_os_str().to_owned());
    let mut push = |v: &str| args.push(v.into());
    match kind {
        MediaPayload::Video => {
            push("-t");
            push(&format!("{duration:.6}"));
            for v in [
                "-map",
                "0:v:0",
                "-an",
                "-sn",
                "-dn",
                "-vf",
                "scale=w='min(1280,iw)':h='min(720,ih)':force_original_aspect_ratio=decrease:force_divisible_by=2",
                "-c:v",
                "libx264",
                "-crf",
                "24",
                "-preset",
                "fast",
                "-pix_fmt",
                "yuv420p",
                "-movflags",
                "+faststart",
                "-threads",
                "2",
            ] {
                push(v);
            }
        }
        MediaPayload::Image | MediaPayload::ImageAlpha => {
            for v in [
                "-map",
                "0:v:0",
                "-frames:v",
                "1",
                "-an",
                "-sn",
                "-dn",
                "-vf",
                "scale=w='min(1024,iw)':h='min(1024,ih)':force_original_aspect_ratio=decrease",
            ] {
                push(v);
            }
            if kind == MediaPayload::Image {
                for v in ["-c:v", "libwebp", "-quality", "80"] {
                    push(v);
                }
            } else {
                for v in ["-c:v", "png", "-pix_fmt", "rgba"] {
                    push(v);
                }
            }
        }
        MediaPayload::Audio => {
            push("-t");
            push(&format!("{duration:.6}"));
            for v in [
                "-map", "0:a:0", "-vn", "-sn", "-dn", "-ac", "1", "-ar", "16000", "-c:a",
                "libopus", "-b:a", "32k",
            ] {
                push(v);
            }
        }
    }
    for v in ["-map_metadata", "-1", "-map_chapters", "-1", "-fs"] {
        push(v);
    }
    push(&kind.cap().to_string());
    args.push(output.as_os_str().to_owned());
    args
}

/// Prepare a local regular file on a worker. Long video spans must be split
/// by the caller; silently truncating source media is forbidden.
#[allow(clippy::too_many_arguments)]
pub fn prepare(
    ffmpeg: &Path,
    source: &Path,
    cache_dir: &Path,
    kind: MediaPayload,
    start: f64,
    duration: f64,
    cancel: &AtomicBool,
    timeout: Duration,
) -> io::Result<PreparedMedia> {
    if !ffmpeg.is_absolute()
        || !ffmpeg.is_file()
        || !source.is_file()
        || timeout.is_zero()
        || !start.is_finite()
        || start < 0.0
        || !duration.is_finite()
        || duration <= 0.0
        || (kind == MediaPayload::Video && duration > 15.0)
        || (kind == MediaPayload::Audio && duration > 120.0)
    {
        return Err(io::Error::new(
            io::ErrorKind::InvalidInput,
            "invalid optimizer configuration or clip span",
        ));
    }
    if cancel.load(Ordering::Acquire) {
        return Err(io::Error::new(io::ErrorKind::Interrupted, "cancelled"));
    }
    fs::create_dir_all(cache_dir)?;
    let directory = tempfile::Builder::new()
        .prefix("ai-media-")
        .tempdir_in(cache_dir)?;
    let output = directory.path().join(kind.name());
    let source = source.canonicalize()?;
    let args = command_args(&source, &output, kind, start, duration);
    let deadline = Instant::now()
        .checked_add(timeout.min(Duration::from_secs(600)))
        .ok_or_else(|| io::Error::other("invalid optimizer deadline"))?;
    let mut child = Command::new(ffmpeg)
        .args(args)
        .stdin(Stdio::null())
        .stdout(Stdio::null())
        .stderr(Stdio::null())
        .spawn()?;
    let result = loop {
        if cancel.load(Ordering::Acquire) {
            break Err(io::Error::new(io::ErrorKind::Interrupted, "cancelled"));
        }
        if Instant::now() >= deadline {
            break Err(io::Error::new(
                io::ErrorKind::TimedOut,
                "media optimization timed out",
            ));
        }
        if fs::metadata(&output).is_ok_and(|m| m.len() >= kind.cap()) {
            break Err(io::Error::other("optimized media exceeds byte ceiling"));
        }
        match child.try_wait() {
            Ok(Some(status)) if status.success() => break Ok(()),
            Ok(Some(_)) => {
                break Err(io::Error::other(
                    "FFmpeg could not encode the requested media",
                ));
            }
            Ok(None) => std::thread::sleep(Duration::from_millis(50)),
            Err(error) => break Err(error),
        }
    };
    if result.is_err() {
        let _ = child.kill();
        let _ = child.wait();
    }
    result?;
    let bytes = fs::metadata(&output)?.len();
    if bytes == 0 || bytes >= kind.cap() {
        return Err(io::Error::other(
            "optimized output is empty or exceeds byte ceiling",
        ));
    }
    Ok(PreparedMedia {
        _directory: directory,
        path: output,
        bytes,
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn argument_boundaries_and_protocols_are_fixed() {
        let args = command_args(
            Path::new("name;with spaces.mp4"),
            Path::new("out.mp4"),
            MediaPayload::Video,
            0.0,
            15.0,
        );
        assert!(args.iter().any(|v| v == "name;with spaces.mp4"));
        assert!(args.iter().any(|v| v == "file,pipe"));
        assert!(args.iter().any(|v| v == "libx264"));
        assert!(args.windows(2).any(|v| v[0] == "-crf" && v[1] == "24"));
    }
}
