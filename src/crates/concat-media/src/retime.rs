//! Export-session source-rate interpolation. A separate temporal graph is used
//! because a motion filter consumes several frames before producing output.
//! Original source clocks are preserved; audio never reads these intermediates.

use crate::{DecodeOptions, Decoder, EncodeOptions, Encoder, FrameSink, FrameSource};
use concat_core::{
    frame::{Frame, Signal},
    time::{FrameRate, Rational},
};
use ffmpeg_the_third::{self as ffmpeg, filter, format::Pixel, util::frame::video::Video};
use std::{
    collections::HashMap,
    path::{Path, PathBuf},
    sync::atomic::{AtomicBool, AtomicU64, Ordering},
};

const MAX_BYTES: u64 = 2 * 1024 * 1024 * 1024;
const MAX_FRAMES: u64 = 30_000;
const MAX_SIDE: u32 = 1920;
static NEXT: AtomicU64 = AtomicU64::new(0);

/// Temporal interpolation algorithm, independent of the editorial source clock.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub enum Interpolation {
    /// Linearly blend adjacent source frames.
    Blend,
    /// FFmpeg motion-compensated interpolation with scene-cut detection.
    Motion,
}

/// Isolated intermediates, deduplicated within one export and removed on drop.
pub struct TemporalCache {
    directory: PathBuf,
    entries: HashMap<(PathBuf, u32, Interpolation), PathBuf>,
    bytes: u64,
}
impl TemporalCache {
    /// Creates a private per-export directory beside the destination.
    pub fn new(parent: &Path) -> std::io::Result<Self> {
        let parent = if parent.as_os_str().is_empty() {
            Path::new(".")
        } else {
            parent
        };
        for _ in 0..128 {
            let id = NEXT.fetch_add(1, Ordering::Relaxed);
            let directory =
                parent.join(format!(".concat-interpolation-{}-{id}", std::process::id()));
            match std::fs::create_dir(&directory) {
                Ok(()) => {
                    return Ok(Self {
                        directory,
                        entries: HashMap::new(),
                        bytes: 0,
                    });
                }
                Err(e) if e.kind() == std::io::ErrorKind::AlreadyExists => continue,
                Err(e) => return Err(e),
            }
        }
        Err(std::io::Error::other(
            "could not allocate interpolation cache directory",
        ))
    }

    /// Generates or reuses an interpolated source. Returns None if its cadence
    /// is already high enough. Unsupported sources fail explicitly, never
    /// silently degrade to frame hold.
    pub fn prepare(
        &mut self,
        source: &Path,
        output_fps: f64,
        slowest: f64,
        mode: Interpolation,
        cancel: &AtomicBool,
    ) -> Result<Option<PathBuf>, String> {
        let target = target_rate(output_fps, slowest)?;
        let source = source.canonicalize().map_err(|e| e.to_string())?;
        let metadata = source.metadata().map_err(|e| e.to_string())?;
        if !metadata.is_file() {
            return Err("interpolation requires a regular media file".into());
        }
        let info = crate::probe(&source).map_err(|e| e.to_string())?;
        let video = info.require_video().map_err(|e| e.to_string())?;
        let source_rate = video.cadence;
        if source_rate.fps().as_f64() >= f64::from(target) {
            return Ok(None);
        }
        if video.signal != Signal::Sdr
            || !matches!(
                video.codec.as_str(),
                "h264" | "hevc" | "mpeg4" | "mpeg2video"
            )
        {
            return Err("interpolation currently requires opaque SDR video".into());
        }
        let duration = info
            .duration
            .ok_or("interpolation requires a known source duration")?
            .as_f64();
        let output_count = count(duration, f64::from(target))?;
        let input_count = count(duration, source_rate.fps().as_f64())?;
        let key = (source.clone(), target, mode);
        if let Some(path) = self.entries.get(&key) {
            return Ok(Some(path.clone()));
        }
        let path = self.directory.join(format!("{}.mp4", self.entries.len()));
        let available = MAX_BYTES.saturating_sub(self.bytes);
        if available == 0 {
            return Err("interpolation cache budget exhausted".into());
        }
        build(
            &source,
            &path,
            source_rate,
            target,
            input_count,
            output_count,
            mode,
            available,
            cancel,
        )?;
        let after = source.metadata().map_err(|e| e.to_string())?;
        if metadata.len() != after.len() || metadata.modified().ok() != after.modified().ok() {
            return Err("source changed during interpolation".into());
        }
        self.bytes = self
            .bytes
            .saturating_add(path.metadata().map_err(|e| e.to_string())?.len());
        if self.bytes > MAX_BYTES {
            return Err("interpolation cache budget exceeded".into());
        }
        self.entries.insert(key, path.clone());
        Ok(Some(path))
    }
}
impl Drop for TemporalCache {
    fn drop(&mut self) {
        let _ = std::fs::remove_dir_all(&self.directory);
    }
}

fn target_rate(output_fps: f64, slowest: f64) -> Result<u32, String> {
    let target = (output_fps / slowest).ceil();
    if !output_fps.is_finite()
        || output_fps <= 0.0
        || !slowest.is_finite()
        || slowest <= 0.0
        || !(1.0..=240.0).contains(&target)
    {
        return Err("interpolation source cadence must be between 1 and 240 fps".into());
    }
    Ok(target as u32)
}
fn count(duration: f64, fps: f64) -> Result<u64, String> {
    let frames = (duration * fps).ceil();
    if !duration.is_finite()
        || !fps.is_finite()
        || duration <= 0.0
        || fps <= 0.0
        || !(1.0..=MAX_FRAMES as f64).contains(&frames)
    {
        return Err("interpolation source exceeds the per-export frame budget".into());
    }
    Ok(frames as u64)
}
fn cancelled(cancel: &AtomicBool) -> Result<(), String> {
    if cancel.load(Ordering::Relaxed) {
        Err("export cancelled".into())
    } else {
        Ok(())
    }
}

#[allow(clippy::too_many_arguments)]
fn build(
    source: &Path,
    output: &Path,
    source_rate: FrameRate,
    target: u32,
    input_count: u64,
    output_count: u64,
    mode: Interpolation,
    byte_budget: u64,
    cancel: &AtomicBool,
) -> Result<(), String> {
    cancelled(cancel)?;
    let info = crate::probe(source).map_err(|e| e.to_string())?;
    let video = info.require_video().map_err(|e| e.to_string())?;
    // Refuse oversize sources rather than quietly reducing export resolution.
    if video.width.max(video.height) > MAX_SIDE
        || video.width % 2 != 0
        || video.height % 2 != 0
        || video.width.min(video.height) < 32
    {
        return Err("interpolation requires even SDR dimensions between 32 and 1920 pixels".into());
    }
    let (width, height) = (video.width, video.height);
    let mut decoder = Decoder::open(
        source,
        &DecodeOptions::default()
            .in_software()
            .threaded(2)
            .scaled_to(width, height)
            .at_rate(source_rate)
            .repeating(),
    )
    .map_err(|e| e.to_string())?;
    let mut graph = filter::Graph::new();
    let fps = source_rate.fps();
    let pix = Into::<ffmpeg::sys::AVPixelFormat>::into(Pixel::RGBA).0;
    let args = format!(
        "video_size={width}x{height}:pix_fmt={pix}:time_base={}/{}:pixel_aspect=1/1",
        fps.denominator(),
        fps.numerator()
    );
    let missing = |name: &str| format!("required FFmpeg filter {name} is unavailable");
    graph
        .add(
            &filter::find("buffer").ok_or_else(|| missing("buffer"))?,
            "in",
            &args,
        )
        .map_err(|e| e.to_string())?;
    graph
        .add(
            &filter::find("buffersink").ok_or_else(|| missing("buffersink"))?,
            "out",
            "",
        )
        .map_err(|e| e.to_string())?;
    let method = match mode {
        Interpolation::Blend => "mi_mode=blend",
        Interpolation::Motion => "mi_mode=mci:mc_mode=aobmc:me_mode=bidir:vsbmc=1:scd=fdiff",
    };
    let spec = format!(
        "scale=in_range=pc:out_range=tv:out_color_matrix=bt709,format=yuv420p,minterpolate=fps={target}:{method},scale=in_range=tv:out_range=pc:in_color_matrix=bt709,format=rgba"
    );
    graph
        .output("in", 0)
        .and_then(|p| p.input("out", 0))
        .and_then(|p| p.parse(&spec))
        .map_err(|e| e.to_string())?;
    graph.validate().map_err(|e| e.to_string())?;
    let rate = FrameRate::new(Rational::from_int(i64::from(target)));
    let options = EncodeOptions {
        preset: "fast".into(),
        crf: 12,
        hardware: false,
        software_only: true,
        threads: 2,
        ..Default::default()
    };
    let mut encoder =
        Encoder::create(output, width, height, rate, &options).map_err(|e| e.to_string())?;
    let mut written = 0u64;
    let mut fed = 0u64;
    let mut flushed = false;
    while written < output_count {
        cancelled(cancel)?;
        let mut out = Video::empty();
        let pulled = graph
            .get("out")
            .ok_or("missing interpolation output")?
            .sink()
            .frame(&mut out);
        match pulled {
            Ok(()) => {
                if out.width() != width || out.height() != height || out.format() != Pixel::RGBA {
                    return Err("interpolation output format changed".into());
                }
                // minterpolate emits the requested constant-rate grid. Reject
                // any missing timestamp rather than shifting source time.
                if out.pts() != Some(written as i64) {
                    return Err(format!(
                        "interpolation timestamp discontinuity at frame {written}: {:?}",
                        out.pts()
                    ));
                }
                let row = width as usize * 4;
                let stride = out.stride(0);
                let data = out.data(0);
                let mut pixels = Vec::with_capacity(row * height as usize);
                for y in 0..height as usize {
                    pixels.extend_from_slice(&data[y * stride..y * stride + row]);
                }
                let frame =
                    Frame::from_rgba(width, height, pixels).ok_or("invalid interpolated frame")?;
                encoder.write_frame(&frame).map_err(|e| e.to_string())?;
                written += 1;
                if written.is_multiple_of(16)
                    && output.metadata().is_ok_and(|m| m.len() > byte_budget)
                {
                    return Err("interpolation cache budget exceeded".into());
                }
            }
            Err(e) if crate::ffi::is_again(&e) && !flushed => {
                // Two repeated source frames supply the motion filter's tail
                // lookahead. They are not emitted beyond the original duration.
                if fed >= input_count + 3 {
                    graph
                        .get("in")
                        .ok_or("missing interpolation input")?
                        .source()
                        .flush()
                        .map_err(|e| e.to_string())?;
                    flushed = true;
                    continue;
                }
                let frame = decoder
                    .next_frame()
                    .map_err(|e| e.to_string())?
                    .ok_or("source ended before interpolation completed")?;
                if frame.pixels().chunks_exact(4).any(|p| p[3] != 255) {
                    return Err("interpolation cannot discard source alpha".into());
                }
                let mut rgba = Video::new(Pixel::RGBA, width, height);
                let stride = rgba.stride(0);
                let row = width as usize * 4;
                let data = rgba.data_mut(0);
                for y in 0..height as usize {
                    data[y * stride..y * stride + row]
                        .copy_from_slice(&frame.pixels()[y * row..(y + 1) * row]);
                }
                rgba.set_pts(Some(fed as i64));
                graph
                    .get("in")
                    .ok_or("missing interpolation input")?
                    .source()
                    .add(&rgba)
                    .map_err(|e| e.to_string())?;
                fed += 1;
            }
            Err(e) => {
                return Err(format!(
                    "interpolation ended before {output_count} frames: {e}"
                ));
            }
        }
    }
    encoder.finish().map_err(|e| e.to_string())?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn budgets_are_bounded() {
        assert_eq!(target_rate(30.0, 0.25).unwrap(), 120);
        assert!(target_rate(60.0, 0.0625).is_err());
        assert!(target_rate(f64::NAN, 0.25).is_err());
        assert!(count(200.0, 240.0).is_err());
        assert_eq!(count(1.0, 120.0).unwrap(), 120);
    }
}
