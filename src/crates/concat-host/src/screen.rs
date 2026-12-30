// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah and Concat contributors

//! Screen recording: the main display, written to a file until it is
//! stopped. No sound.
//!
//! Each system is asked its own way. Windows gives the picture through GDI
//! and an X11 desktop through the server, both read thirty times a second on
//! a thread here and encoded as they come, the pointer included on Windows.
//! macOS has a recorder of its own, `screencapture -v`, which is run and,
//! to stop it, interrupted: it finishes its file on that signal. A Wayland
//! session and a phone are refused, each with the reason.

use std::path::{Path, PathBuf};

/// A recording under way. [`Recording::stop`] ends it; dropping it ends it
/// too, keeping what was written.
pub struct Recording {
    path: PathBuf,
    inner: platform::Running,
}

/// Why this machine cannot record its screen, when it cannot.
pub fn unavailable() -> Option<&'static str> {
    platform::unavailable()
}

/// The extension a recording is written with here.
pub const fn extension() -> &'static str {
    if cfg!(target_os = "macos") {
        "mov"
    } else {
        "mp4"
    }
}

/// Starts recording the main display into `path`.
pub fn start(path: &Path) -> Result<Recording, String> {
    if let Some(why) = unavailable() {
        return Err(why.to_owned());
    }
    if let Some(folder) = path.parent() {
        std::fs::create_dir_all(folder)
            .map_err(|error| format!("{}: {error}", folder.display()))?;
    }
    Ok(Recording {
        path: path.to_path_buf(),
        inner: platform::start(path)?,
    })
}

impl Recording {
    /// Ends the recording and answers with its file. Waits for the file to
    /// be closed, so it belongs off the window's thread.
    pub fn stop(self) -> Result<PathBuf, String> {
        let Recording { path, inner } = self;
        inner.stop()?;
        if path.is_file() {
            Ok(path)
        } else {
            Err("no recording was written".to_owned())
        }
    }
}

/// The frame-by-frame recorder Windows and X11 share: a thread that reads
/// the screen and encodes it until told to stop.
#[cfg(any(windows, target_os = "linux"))]
mod frames {
    use std::path::Path;
    use std::sync::Arc;
    use std::sync::atomic::{AtomicBool, Ordering};
    use std::sync::mpsc;
    use std::time::{Duration, Instant};

    use concat_core::{Frame, FrameRate};
    use concat_media::{ColorRange, EncodeOptions, Encoder, FrameSink, RateMode, VideoCodec};

    /// Frames a second of a recording.
    const FPS: u32 = 30;

    /// Something that reads the screen.
    pub(super) trait Grab {
        fn grab(&mut self) -> Result<Frame, String>;
    }

    pub(super) struct Running {
        stop: Arc<AtomicBool>,
        thread: Option<std::thread::JoinHandle<Result<(), String>>>,
    }

    impl Running {
        /// Runs the recorder on a thread of its own. `open` makes the
        /// grabber there, since a screen's handles stay on their thread.
        /// Answers once the first frame is in, so a screen that cannot be
        /// read is said at once.
        pub(super) fn spawn<G: Grab>(
            path: &Path,
            open: impl FnOnce() -> Result<G, String> + Send + 'static,
        ) -> Result<Running, String> {
            let stop = Arc::new(AtomicBool::new(false));
            let flag = Arc::clone(&stop);
            let path = path.to_path_buf();
            let (ready, answer) = mpsc::channel();
            let thread = std::thread::Builder::new()
                .name("screen recording".into())
                .spawn(move || {
                    let opened = open().and_then(|mut screen| {
                        let first = even(&screen.grab()?);
                        Ok((screen, first))
                    });
                    match opened {
                        Ok((screen, first)) => {
                            let _ = ready.send(Ok(()));
                            record(&flag, &path, screen, first)
                        }
                        Err(error) => {
                            let _ = ready.send(Err(error));
                            Ok(())
                        }
                    }
                })
                .map_err(|error| error.to_string())?;
            answer
                .recv()
                .map_err(|_| "the recorder stopped".to_owned())??;
            Ok(Running {
                stop,
                thread: Some(thread),
            })
        }

        pub(super) fn stop(mut self) -> Result<(), String> {
            self.finish()
        }

        fn finish(&mut self) -> Result<(), String> {
            self.stop.store(true, Ordering::Relaxed);
            match self.thread.take() {
                Some(thread) => thread
                    .join()
                    .map_err(|_| "the recorder stopped".to_owned())?,
                None => Ok(()),
            }
        }
    }

    impl Drop for Running {
        fn drop(&mut self) {
            if let Err(error) = self.finish() {
                log::warn!("screen recording: {error}");
            }
        }
    }

    /// Even sides, which the encoder wants.
    fn even(frame: &Frame) -> Frame {
        crate::enhance::crop(frame, frame.width() & !1, frame.height() & !1)
    }

    /// Encodes the screen at [`FPS`] until `stop`. A frame the system could
    /// not give - a locked screen, a permission prompt - holds the one
    /// before, and a machine that cannot keep up repeats frames, so the
    /// file runs as long as the recording did.
    fn record<G: Grab>(
        stop: &AtomicBool,
        path: &Path,
        mut screen: G,
        first: Frame,
    ) -> Result<(), String> {
        let options = EncodeOptions {
            codec: VideoCodec::H264,
            preset: "veryfast".to_owned(),
            crf: 20,
            rate_mode: RateMode::Vbr,
            bitrate_kbps: 0,
            ten_bit: false,
            color_range: ColorRange::Limited,
            hardware: false,
            threads: 4,
            software_only: false,
        };
        let (width, height) = (first.width(), first.height());
        let mut encoder = Encoder::create(path, width, height, FrameRate::THIRTY, &options)
            .map_err(|error| error.to_string())?;
        let began = Instant::now();
        let mut written = 0u64;
        let mut frame = first;
        loop {
            let due = (began.elapsed().as_secs_f64() * f64::from(FPS)) as u64 + 1;
            while written < due {
                encoder
                    .write_frame(&frame)
                    .map_err(|error| error.to_string())?;
                written += 1;
            }
            if stop.load(Ordering::Relaxed) {
                break;
            }
            let next = began + Duration::from_secs_f64(written as f64 / f64::from(FPS));
            if let Some(wait) = next.checked_duration_since(Instant::now()) {
                std::thread::sleep(wait);
            }
            // A display that changed size keeps the file's: the old frame
            // stands rather than a frame the encoder would refuse.
            if let Ok(shown) = screen.grab() {
                let shown = even(&shown);
                if (shown.width(), shown.height()) == (width, height) {
                    frame = shown;
                }
            }
        }
        encoder.finish().map_err(|error| error.to_string())
    }
}

#[cfg(windows)]
mod platform {
    use std::path::Path;
    use std::ptr::null_mut;

    use concat_core::Frame;
    use windows_sys::Win32::Graphics::Gdi::{
        BI_RGB, BITMAPINFO, BITMAPINFOHEADER, BitBlt, CAPTUREBLT, CreateCompatibleDC,
        CreateDIBSection, DIB_RGB_COLORS, DeleteDC, DeleteObject, GetDC, HBITMAP, HDC, ReleaseDC,
        SRCCOPY, SelectObject,
    };
    use windows_sys::Win32::UI::WindowsAndMessaging::{
        CURSOR_SHOWING, CURSORINFO, DI_NORMAL, DrawIconEx, GetCursorInfo, GetIconInfo,
        GetSystemMetrics, ICONINFO, SM_CXSCREEN, SM_CYSCREEN,
    };

    use super::frames::Grab;
    pub(super) use super::frames::Running;

    pub(super) fn unavailable() -> Option<&'static str> {
        None
    }

    pub(super) fn start(path: &Path) -> Result<Running, String> {
        Running::spawn(path, Screen::open)
    }

    /// The main display, and a bitmap of its size to copy it into.
    struct Screen {
        screen: HDC,
        memory: HDC,
        bitmap: HBITMAP,
        bits: *const u8,
        width: i32,
        height: i32,
    }

    impl Screen {
        fn open() -> Result<Screen, String> {
            // SAFETY: plain GDI calls; every handle is checked, and freed by
            // Drop, which tolerates the ones never made.
            unsafe {
                let width = GetSystemMetrics(SM_CXSCREEN);
                let height = GetSystemMetrics(SM_CYSCREEN);
                if width <= 0 || height <= 0 {
                    return Err("there is no display to record".to_owned());
                }
                let mut held = Screen {
                    screen: GetDC(null_mut()),
                    memory: null_mut(),
                    bitmap: null_mut(),
                    bits: std::ptr::null(),
                    width,
                    height,
                };
                if held.screen.is_null() {
                    return Err("Windows would not give the screen".to_owned());
                }
                held.memory = CreateCompatibleDC(held.screen);
                let mut info: BITMAPINFO = std::mem::zeroed();
                info.bmiHeader.biSize = std::mem::size_of::<BITMAPINFOHEADER>() as u32;
                info.bmiHeader.biWidth = width;
                // Negative: the first row in memory is the top one.
                info.bmiHeader.biHeight = -height;
                info.bmiHeader.biPlanes = 1;
                info.bmiHeader.biBitCount = 32;
                info.bmiHeader.biCompression = BI_RGB;
                let mut bits = null_mut();
                held.bitmap =
                    CreateDIBSection(held.screen, &info, DIB_RGB_COLORS, &mut bits, null_mut(), 0);
                if held.memory.is_null() || held.bitmap.is_null() || bits.is_null() {
                    return Err("Windows would not make a bitmap of the screen".to_owned());
                }
                held.bits = bits.cast::<u8>().cast_const();
                SelectObject(held.memory, held.bitmap);
                Ok(held)
            }
        }

        /// Draws the pointer where it is, which the copy leaves out.
        fn draw_pointer(&self) {
            // SAFETY: the structures are sized and zeroed before the calls
            // fill them, and the two bitmaps GetIconInfo makes are ours to
            // delete.
            unsafe {
                let mut cursor: CURSORINFO = std::mem::zeroed();
                cursor.cbSize = std::mem::size_of::<CURSORINFO>() as u32;
                if GetCursorInfo(&mut cursor) == 0 || cursor.flags != CURSOR_SHOWING {
                    return;
                }
                let mut icon: ICONINFO = std::mem::zeroed();
                if GetIconInfo(cursor.hCursor, &mut icon) == 0 {
                    return;
                }
                DrawIconEx(
                    self.memory,
                    cursor.ptScreenPos.x - icon.xHotspot as i32,
                    cursor.ptScreenPos.y - icon.yHotspot as i32,
                    cursor.hCursor,
                    0,
                    0,
                    0,
                    null_mut(),
                    DI_NORMAL,
                );
                for bitmap in [icon.hbmMask, icon.hbmColor] {
                    if !bitmap.is_null() {
                        DeleteObject(bitmap);
                    }
                }
            }
        }
    }

    impl Grab for Screen {
        fn grab(&mut self) -> Result<Frame, String> {
            // SAFETY: both contexts live as long as `self`, and the bitmap
            // selected into `memory` is `width` by `height`.
            let copied = unsafe {
                BitBlt(
                    self.memory,
                    0,
                    0,
                    self.width,
                    self.height,
                    self.screen,
                    0,
                    0,
                    SRCCOPY | CAPTUREBLT,
                )
            };
            if copied == 0 {
                return Err("the screen could not be copied".to_owned());
            }
            self.draw_pointer();
            let length = self.width as usize * self.height as usize * 4;
            // SAFETY: a 32-bit DIB of this size is exactly `length` bytes,
            // and nothing writes it until the next grab.
            let bgra = unsafe { std::slice::from_raw_parts(self.bits, length) };
            let mut rgba = Vec::with_capacity(length);
            for pixel in bgra.chunks_exact(4) {
                rgba.extend_from_slice(&[pixel[2], pixel[1], pixel[0], 255]);
            }
            Frame::from_rgba(self.width as u32, self.height as u32, rgba)
                .ok_or_else(|| "the screen's frame did not add up".to_owned())
        }
    }

    impl Drop for Screen {
        fn drop(&mut self) {
            // SAFETY: each handle is ours, freed once, and only when made.
            unsafe {
                if !self.memory.is_null() {
                    DeleteDC(self.memory);
                }
                if !self.bitmap.is_null() {
                    DeleteObject(self.bitmap);
                }
                if !self.screen.is_null() {
                    ReleaseDC(null_mut(), self.screen);
                }
            }
        }
    }
}

#[cfg(target_os = "linux")]
mod platform {
    use std::path::Path;

    use concat_core::Frame;
    use x11rb::connection::Connection;
    use x11rb::protocol::xproto::{ConnectionExt, ImageFormat, ImageOrder};
    use x11rb::rust_connection::RustConnection;

    use super::frames::Grab;
    pub(super) use super::frames::Running;

    pub(super) fn unavailable() -> Option<&'static str> {
        if std::env::var_os("WAYLAND_DISPLAY").is_some() {
            Some("screen recording needs an X11 session; this desktop runs Wayland")
        } else if std::env::var_os("DISPLAY").is_none() {
            Some("there is no display to record")
        } else {
            None
        }
    }

    pub(super) fn start(path: &Path) -> Result<Running, String> {
        Running::spawn(path, Screen::open)
    }

    struct Screen {
        connection: RustConnection,
        root: u32,
        width: u16,
        height: u16,
    }

    impl Screen {
        fn open() -> Result<Screen, String> {
            let (connection, number) = x11rb::connect(None).map_err(|error| error.to_string())?;
            let setup = connection.setup();
            let screen = setup
                .roots
                .get(number)
                .ok_or_else(|| "there is no display to record".to_owned())?;
            if screen.root_depth < 24 || setup.image_byte_order != ImageOrder::LSB_FIRST {
                return Err("this display's pixel layout cannot be recorded".to_owned());
            }
            let (root, width, height) =
                (screen.root, screen.width_in_pixels, screen.height_in_pixels);
            Ok(Screen {
                connection,
                root,
                width,
                height,
            })
        }
    }

    impl Grab for Screen {
        fn grab(&mut self) -> Result<Frame, String> {
            let image = self
                .connection
                .get_image(
                    ImageFormat::Z_PIXMAP,
                    self.root,
                    0,
                    0,
                    self.width,
                    self.height,
                    !0,
                )
                .map_err(|error| error.to_string())?
                .reply()
                .map_err(|error| error.to_string())?;
            let length = usize::from(self.width) * usize::from(self.height) * 4;
            if image.data.len() != length {
                return Err("this display's pixel layout cannot be recorded".to_owned());
            }
            let mut rgba = Vec::with_capacity(length);
            for pixel in image.data.chunks_exact(4) {
                rgba.extend_from_slice(&[pixel[2], pixel[1], pixel[0], 255]);
            }
            Frame::from_rgba(u32::from(self.width), u32::from(self.height), rgba)
                .ok_or_else(|| "the screen's frame did not add up".to_owned())
        }
    }
}

#[cfg(target_os = "macos")]
mod platform {
    use std::path::Path;
    use std::process::{Child, Command, Stdio};
    use std::time::Duration;

    pub(super) struct Running {
        child: Option<Child>,
    }

    pub(super) fn unavailable() -> Option<&'static str> {
        None
    }

    pub(super) fn start(path: &Path) -> Result<Running, String> {
        let child = Command::new("/usr/sbin/screencapture")
            .args(["-v", "-x"])
            .arg(path)
            .stdin(Stdio::null())
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            .spawn()
            .map_err(|error| format!("macOS would not start recording: {error}"))?;
        Ok(Running { child: Some(child) })
    }

    impl Running {
        pub(super) fn stop(mut self) -> Result<(), String> {
            self.finish()
        }

        /// Interrupts the recorder and waits for it, asking again should it
        /// not have heard; ends it outright only as the last resort, which
        /// loses the file.
        fn finish(&mut self) -> Result<(), String> {
            let Some(mut child) = self.child.take() else {
                return Ok(());
            };
            for _ in 0..4 {
                // SAFETY: the id is our own child's, not yet waited for.
                unsafe { libc::kill(child.id() as libc::pid_t, libc::SIGINT) };
                for _ in 0..30 {
                    if child
                        .try_wait()
                        .map_err(|error| error.to_string())?
                        .is_some()
                    {
                        return Ok(());
                    }
                    std::thread::sleep(Duration::from_millis(100));
                }
            }
            let _ = child.kill();
            let _ = child.wait();
            Err(
                "the recording did not finish; allow Screen Recording for CipCit in System Settings"
                    .to_owned(),
            )
        }
    }

    impl Drop for Running {
        fn drop(&mut self) {
            if let Err(error) = self.finish() {
                log::warn!("screen recording: {error}");
            }
        }
    }
}

#[cfg(not(any(windows, target_os = "linux", target_os = "macos")))]
mod platform {
    use std::path::Path;

    pub(super) enum Running {}

    pub(super) fn unavailable() -> Option<&'static str> {
        Some("this device cannot record its screen from inside the app")
    }

    pub(super) fn start(_path: &Path) -> Result<Running, String> {
        Err("this device cannot record its screen from inside the app".to_owned())
    }

    impl Running {
        pub(super) fn stop(self) -> Result<(), String> {
            match self {}
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_recording_has_the_container_its_recorder_writes() {
        assert_eq!(
            extension(),
            if cfg!(target_os = "macos") {
                "mov"
            } else {
                "mp4"
            }
        );
    }
}
