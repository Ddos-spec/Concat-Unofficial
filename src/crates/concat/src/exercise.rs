// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah and Concat contributors

//! `cipcit --exercise <DIR>`: the app works through a list of its own
//! actions and says which of them did what they say.
//!
//! For CI, and above all for the iOS Simulator, where nothing else ever
//! presses a button. Every check calls the callback the button itself calls,
//! then reads the project, the pixels the preview draws or the file written,
//! and fails when they are not what the action promises. It does not touch
//! the screen: where a control sits, and whether a finger reaches it, is not
//! proved here. Files are answered to the system picker from a queue, since
//! nothing can tap one.
//!
//! It writes into this user's app data, as any run does, so it is meant for
//! a machine that is thrown away. Each check prints one line, `exercise: ok`,
//! `FAIL` or `skip`, with the parity items it proves; the last line is the
//! tally, and the process exits with 1 when anything failed.

use std::collections::VecDeque;
use std::path::{Path, PathBuf};
use std::sync::Mutex;
use std::time::{Duration, Instant};

use concat_effects::{Catalogue, Kind};
use concat_project::Command;
use concat_project::model::{Background, Clip, ClipKind, Project};
use slint::{ComponentHandle, Model};

use crate::host::Shell;
use crate::i18n::t;
use crate::studio::{SIZES, Studio};
use crate::ui::{
    App, Backdrop, ClipField, ClipTextField, Doodle, Editor, ExportPhase, KeyEditor, Keyframes,
    PackStickers, Scopes, Sounds, SourcePreview, SpeedRamp,
};

/// The answers the system's file dialogs get while a script runs.
struct Script {
    open: VecDeque<Vec<PathBuf>>,
    save: VecDeque<PathBuf>,
}

static SCRIPT: Mutex<Option<Script>> = Mutex::new(None);

/// The files to answer the next "open" dialog with; `None` when no script
/// is running, and the dialog is shown as ever.
pub(crate) fn scripted_open() -> Option<Vec<PathBuf>> {
    let mut script = SCRIPT.lock().ok()?;
    Some(script.as_mut()?.open.pop_front().unwrap_or_default())
}

/// [`scripted_open`] for a "save as" dialog: `Some(None)` is a script with
/// no answer queued, which cancels the dialog. A phone asks no such dialog.
#[cfg_attr(any(target_os = "android", target_os = "ios"), allow(dead_code))]
pub(crate) fn scripted_save() -> Option<Option<PathBuf>> {
    let mut script = SCRIPT.lock().ok()?;
    Some(script.as_mut()?.save.pop_front())
}

fn queue_open(files: &[&Path]) {
    if let Ok(mut script) = SCRIPT.lock()
        && let Some(script) = script.as_mut()
    {
        script
            .open
            .push_back(files.iter().map(|path| path.to_path_buf()).collect());
    }
}

fn queue_save(file: &Path) {
    if let Ok(mut script) = SCRIPT.lock()
        && let Some(script) = script.as_mut()
    {
        script.save.push_back(file.to_path_buf());
    }
}

/// What the checks hand on to one another.
#[derive(Default)]
struct Vars {
    out: PathBuf,
    // Media ids in the first project.
    red: String,
    blue: String,
    card: String,
    tone: String,
    green: String,
    clicks: String,
    video: String,
    // Clip ids.
    a: String,
    b: String,
    d: String,
    seconds: f64,
    number: f64,
    count: usize,
    project: String,
    template: String,
}

impl Vars {
    fn file(&self, name: &str) -> PathBuf {
        self.out.join(name)
    }
}

/// Asked again and again until it says yes or the check runs out of time.
/// An error beginning `final:` is not asked again.
type Expect = Box<dyn FnMut(&mut Studio, &mut Vars) -> Result<(), String>>;

/// Does one thing and says what should come of it.
type Act = fn(&App, &mut Vars) -> Result<Expect, String>;

/// What a check needs before it acts. The runner makes it, so that what
/// became of the checks before does not matter.
#[derive(Clone, Copy, PartialEq, Eq)]
enum Need {
    Nothing,
    /// A project open.
    Project,
    /// And the five files of the material in its bin.
    Material,
    /// And the video the export check wrote.
    Video,
    /// A project whose timeline holds the SRT file's captions.
    Captions,
}

struct Check {
    name: &'static str,
    /// The parity items a pass proves; empty for set-up.
    ids: &'static str,
    seconds: u64,
    need: Need,
    act: Act,
}

impl Check {
    fn needs(mut self, need: Need) -> Self {
        self.need = need;
        self
    }
}

fn check(name: &'static str, ids: &'static str, seconds: u64, act: Act) -> Check {
    Check {
        name,
        ids,
        seconds,
        need: Need::Material,
        act,
    }
}

fn expect(
    body: impl FnMut(&mut Studio, &mut Vars) -> Result<(), String> + 'static,
) -> Result<Expect, String> {
    Ok(Box::new(body))
}

fn ensure(holds: bool, what: impl FnOnce() -> String) -> Result<(), String> {
    if holds { Ok(()) } else { Err(what()) }
}

fn with<T>(body: impl FnOnce(&mut Studio) -> T) -> Result<T, String> {
    let mut out = None;
    Shell::with(|shell, _| out = Some(body(&mut shell.studio.borrow_mut())));
    out.ok_or_else(|| "there is no window".to_owned())
}

// ── reading the project ──
//
// The session's own, not the echo a gesture in flight draws over it: an
// action that never committed has not happened.

fn project(studio: &Studio) -> Result<&Project, String> {
    studio
        .session
        .as_ref()
        .map(|session| session.project())
        .ok_or_else(|| "no project is open".to_owned())
}

fn clips(studio: &Studio) -> Result<Vec<Clip>, String> {
    Ok(project(studio)?
        .active()
        .clips
        .iter()
        .map(|clip| Clip::clone(clip))
        .collect())
}

fn clip(studio: &Studio, id: &str) -> Result<Clip, String> {
    project(studio)?
        .active()
        .clip(id)
        .cloned()
        .ok_or_else(|| "the clip is gone".to_owned())
}

fn count(studio: &Studio) -> Result<usize, String> {
    Ok(project(studio)?.active().clips.len())
}

fn only_of(studio: &Studio, kind: ClipKind) -> Result<Clip, String> {
    let mut found = clips(studio)?.into_iter().filter(|clip| clip.kind == kind);
    match (found.next(), found.next()) {
        (Some(clip), None) => Ok(clip),
        (None, _) => Err(format!("no {kind:?} clip")),
        _ => Err(format!("more than one {kind:?} clip")),
    }
}

// ── reading the picture ──

struct Frame {
    width: u32,
    height: u32,
    rgba: Vec<u8>,
}

impl Frame {
    fn at(&self, x: f32, y: f32) -> [u8; 3] {
        let x = ((self.width as f32 * x) as u32).min(self.width - 1);
        let y = ((self.height as f32 * y) as u32).min(self.height - 1);
        let at = ((y * self.width + x) * 4) as usize;
        [self.rgba[at], self.rgba[at + 1], self.rgba[at + 2]]
    }

    fn share(&self, holds: impl Fn([u8; 3]) -> bool) -> f32 {
        let pixels = self.rgba.chunks_exact(4);
        let all = pixels.len().max(1);
        pixels
            .filter(|pixel| holds([pixel[0], pixel[1], pixel[2]]))
            .count() as f32
            / all as f32
    }

    /// The share of pixels that differ from `other` by more than encoding
    /// noise would.
    fn changed(&self, other: &Frame) -> f32 {
        if self.rgba.len() != other.rgba.len() {
            return 1.0;
        }
        let pairs = self.rgba.chunks_exact(4).zip(other.rgba.chunks_exact(4));
        let all = pairs.len().max(1);
        pairs
            .filter(|(a, b)| (0..3).any(|c| a[c].abs_diff(b[c]) > 6))
            .count() as f32
            / all as f32
    }

    fn mean(&self) -> f32 {
        let pixels = self.rgba.chunks_exact(4);
        let all = pixels.len().max(1) * 3;
        pixels
            .map(|p| f32::from(p[0]) + f32::from(p[1]) + f32::from(p[2]))
            .sum::<f32>()
            / all as f32
    }
}

fn reddish(p: [u8; 3]) -> bool {
    p[0] > 180 && p[1] < 80 && p[2] < 80
}

fn bluish(p: [u8; 3]) -> bool {
    p[2] > 180 && p[0] < 80 && p[1] < 80
}

/// The frame the preview draws at `time`, small.
fn render(studio: &mut Studio, time: f64) -> Result<Frame, String> {
    let (clips, settings) = studio.preview_clips().ok_or("nothing to draw")?;
    let (output_width, output_height) = studio.output_size();
    let width = 320u32;
    let height = (width * output_height / output_width.max(1)).max(2) & !1;
    let video = project(studio)?.active().video;
    let spec = concat_host::preview::FrameSpec {
        time,
        width,
        height,
        moving: false,
        proxy: false,
        color_space: video.color_space,
        canvas: video.canvas,
    };
    let rgba = studio.host.monitor.frame(clips, &settings, spec)?;
    ensure(rgba.len() == (width * height * 4) as usize, || {
        "the frame came back the wrong size".to_owned()
    })?;
    Ok(Frame {
        width,
        height,
        rgba,
    })
}

fn middle(clip: &Clip) -> f64 {
    clip.start + clip.duration / 2.0
}

// ── acting ──

fn row(studio: &Studio, media: &str) -> Result<i32, String> {
    studio
        .media
        .row_of(media)
        .ok_or_else(|| "the file has no row in the bin".to_owned())
}

/// Puts media `id` at `seconds`, the way a double press in the bin does.
fn place(app: &App, id: &str, seconds: f64) -> Result<(), String> {
    let row = with(|studio| row(studio, id))??;
    let editor = app.global::<Editor>();
    editor.invoke_seek(seconds as f32);
    editor.invoke_media_activate(row);
    Ok(())
}

/// A new timeline holding `id` alone; answers with its clip's id.
fn fresh(app: &App, id: &str) -> Result<String, String> {
    app.global::<Editor>().invoke_tab_added();
    ensure(with(|studio| count(studio))?? == 0, || {
        "the new timeline is not empty".to_owned()
    })?;
    place(app, id, 0.0)?;
    app.global::<Editor>().invoke_seek(0.0);
    let placed = with(|studio| clips(studio))??;
    placed
        .iter()
        .find(|clip| {
            matches!(
                clip.kind,
                ClipKind::Video | ClipKind::Image | ClipKind::Audio
            )
        })
        .map(|clip| clip.id.clone())
        .ok_or_else(|| "the file did not reach the timeline".to_owned())
}

/// Selects `id` alone, as a long press or a right click does.
fn pick(app: &App, id: &str) {
    let editor = app.global::<Editor>();
    editor.invoke_shortcut("deselect".into());
    editor.invoke_clip_context(id.into());
}

fn menu(app: &App, id: &str, action: &str) {
    pick(app, id);
    app.global::<Editor>().invoke_menu_selected(action.into());
}

fn set(app: &App, field: ClipField, value: f32) {
    let editor = app.global::<Editor>();
    editor.invoke_clip_set(field, value);
    editor.invoke_clip_commit();
}

/// Drags clip `id`'s tail until it lasts `seconds`.
fn shorten(app: &App, id: &str, seconds: f64) -> Result<(), String> {
    let length = with(|studio| clip(studio, id))??.duration;
    let editor = app.global::<Editor>();
    editor.invoke_shortcut("deselect".into());
    editor.invoke_seek(0.0);
    editor.invoke_clip_pressed(id.into(), false, 1);
    editor.invoke_clip_dragged((seconds - length) as f32, 0.0);
    editor.invoke_clip_released();
    Ok(())
}

/// A new timeline with the red picture, then the blue one after it:
/// `vars.a` and `vars.b`.
fn two_clips(app: &App, vars: &mut Vars) -> Result<(), String> {
    vars.a = fresh(app, &vars.red)?;
    let first = with(|studio| clip(studio, &vars.a))??;
    place(app, &vars.blue, first.start + first.duration)?;
    vars.b = with(|studio| clips(studio))??
        .into_iter()
        .find(|clip| clip.id != vars.a)
        .ok_or("the second file did not arrive")?
        .id;
    app.global::<Editor>().invoke_seek(0.0);
    Ok(())
}

/// [`two_clips`] with a title over the second: `vars.d`, which starts at
/// `vars.seconds`.
fn titled(app: &App, vars: &mut Vars) -> Result<(), String> {
    two_clips(app, vars)?;
    let b = with(|studio| clip(studio, &vars.b))??;
    vars.seconds = middle(&b);
    let editor = app.global::<Editor>();
    editor.invoke_shortcut("deselect".into());
    editor.invoke_seek(vars.seconds as f32);
    editor.invoke_library_add_text("default".into());
    let title = with(|studio| only_of(studio, ClipKind::Text))??;
    vars.d = title.id.clone();
    pick(app, &title.id);
    editor.invoke_clip_set_text(ClipTextField::Content, "cipcit-autosave-check".into());
    editor.invoke_clip_commit();
    set(app, ClipField::FontSize, 0.12);
    Ok(())
}

/// [`two_clips`] ready for their cut: `vars.seconds` is just inside the
/// second.
fn cut(app: &App, vars: &mut Vars) -> Result<(), String> {
    two_clips(app, vars)?;
    let second = with(|studio| clip(studio, &vars.b))??;
    vars.seconds = second.start + 0.12;
    app.global::<Editor>().invoke_shortcut("deselect".into());
    Ok(())
}

/// Red then blue, a second and a half each, over the tone: what the export
/// checks write out. `vars.a` is the red clip.
fn short_film(app: &App, vars: &mut Vars) -> Result<(), String> {
    let first = fresh(app, &vars.red)?;
    shorten(app, &first, 1.5)?;
    let end = with(|studio| clip(studio, &first))??.duration;
    place(app, &vars.blue, end)?;
    let second = with(|studio| clips(studio))??
        .into_iter()
        .find(|clip| clip.media_id == vars.blue)
        .ok_or("the second clip did not arrive")?;
    shorten(app, &second.id, 1.5)?;
    let editor = app.global::<Editor>();
    // The blue clip up against the red one, where a lane that is not
    // magnetic left a gap.
    let blue = with(|studio| clips(studio))??
        .into_iter()
        .find(|clip| clip.media_id == vars.blue)
        .ok_or("the second clip is gone")?;
    editor.invoke_clip_pressed(blue.id.as_str().into(), false, -1);
    editor.invoke_clip_dragged((1.5 - blue.start) as f32, 0.0);
    editor.invoke_clip_released();
    place(app, &vars.tone, 0.0)?;
    vars.a = with(|studio| clips(studio))??
        .into_iter()
        .find(|clip| clip.media_id == vars.red)
        .ok_or("the first clip is gone")?
        .id;
    Ok(())
}

// ── what a check needs ──

const FILES: [&str; 6] = [
    "red.png",
    "blue.png",
    "card.png",
    "green.png",
    "tone.wav",
    "clicks.wav",
];

/// The export check's video, and its name in the bin.
const VIDEO: &str = "check-video.mp4";

fn media_id(studio: &Studio, name: &str) -> Result<String, String> {
    project(studio)?
        .media
        .iter()
        .find(|item| item.name == name)
        .map(|item| item.id.clone())
        .ok_or_else(|| format!("{name} is not in the bin"))
}

/// Reads the ids of the material into `vars`.
fn take_material(studio: &Studio, vars: &mut Vars) -> Result<(), String> {
    vars.red = media_id(studio, "red.png")?;
    vars.blue = media_id(studio, "blue.png")?;
    vars.card = media_id(studio, "card.png")?;
    vars.green = media_id(studio, "green.png")?;
    vars.tone = media_id(studio, "tone.wav")?;
    vars.clicks = media_id(studio, "clicks.wav")?;
    Ok(())
}

/// Picks `files` at the bin's Import button.
fn import(app: &App, files: &[PathBuf]) {
    queue_open(&files.iter().map(PathBuf::as_path).collect::<Vec<_>>());
    app.global::<Editor>().invoke_import_media();
}

fn bring_material(app: &App, vars: &mut Vars) -> Result<Option<Expect>, String> {
    let missing: Vec<PathBuf> = with(|studio| {
        FILES
            .iter()
            .filter(|name| media_id(studio, name).is_err())
            .map(|name| vars.file(name))
            .collect()
    })?;
    if missing.is_empty() {
        with(|studio| take_material(studio, vars))??;
        return Ok(None);
    }
    import(app, &missing);
    expect(|studio, vars| take_material(studio, vars)).map(Some)
}

fn bring_video(app: &App, vars: &mut Vars) -> Result<Option<Expect>, String> {
    if let Ok(id) = with(|studio| media_id(studio, VIDEO))? {
        vars.video = id;
        return Ok(None);
    }
    let path = vars.file("exports").join(VIDEO);
    ensure(path.is_file(), || "no video was exported".to_owned())?;
    import(app, &[path]);
    expect(|studio, vars| {
        vars.video = media_id(studio, VIDEO)?;
        Ok(())
    })
    .map(Some)
}

/// Whether the timeline holds both of the SRT file's captions.
fn captioned(studio: &Studio) -> Result<(), String> {
    let words: Vec<String> = clips(studio)?
        .into_iter()
        .filter_map(|clip| clip.text.map(|text| text.content))
        .collect();
    ensure(
        ["Hello from the script", "Second line"]
            .iter()
            .all(|line| words.iter().any(|held| held == line)),
        || format!("the captions are {words:?}"),
    )
}

/// Makes what `need` asks for and is missing. `Some` is still on its way:
/// wait for it, then ask again.
fn prepare(need: Need, app: &App, vars: &mut Vars) -> Result<Option<Expect>, String> {
    if need == Need::Nothing {
        return Ok(None);
    }
    with(|studio| project(studio).map(|_| ()))??;
    match need {
        Need::Nothing | Need::Project => Ok(None),
        Need::Material => bring_material(app, vars),
        Need::Video => match bring_material(app, vars)? {
            Some(expect) => Ok(Some(expect)),
            None => bring_video(app, vars),
        },
        Need::Captions => {
            if with(|studio| captioned(studio))?.is_ok() {
                return Ok(None);
            }
            app.global::<Editor>().invoke_tab_added();
            queue_open(&[&vars.file("cues.srt")]);
            app.invoke_captions_import_srt();
            expect(|studio, _| captioned(studio)).map(Some)
        }
    }
}

/// Leaves nothing of the check before: an answer no dialog took, a preview
/// on the monitor, an export, a notice that would be read as the next
/// check's.
fn reset(app: &App) {
    if let Ok(mut script) = SCRIPT.lock()
        && let Some(script) = script.as_mut()
    {
        script.open.clear();
        script.save.clear();
    }
    if with(|studio| studio.host.exporter.is_busy()).unwrap_or(false) {
        app.invoke_export_cancel();
    }
    app.invoke_export_closed();
    let _ = with(|studio| {
        if studio.playing {
            studio.pause();
        }
        studio.close_source();
        studio.doodle_close();
        studio.confirm = None;
        // A new timeline takes the background of the one in view: one
        // check's colour would be behind every later picture, and show
        // where a later one keys a colour out.
        let coloured = project(studio)
            .ok()
            .map(|project| project.active())
            .filter(|timeline| timeline.background != Background::default())
            .map(|timeline| timeline.id.clone());
        if let Some(timeline_id) = coloured {
            studio.apply(Command::SetTimelineBackground {
                timeline_id,
                background: Background::default(),
            });
        }
        studio.toast.message.clear();
        studio.toast.failed = false;
    });
}

/// Opens the export sheet and starts an export called `name`.
fn export(app: &App, out: &Path, name: &str, sound: bool, gif: bool) -> Result<(), String> {
    let folder = out.join("exports");
    std::fs::create_dir_all(&folder).map_err(|error| error.to_string())?;
    // A file from before would put up "replace it?" instead of exporting.
    for ext in ["mp4", "gif", "m4a"] {
        let _ = std::fs::remove_file(folder.join(format!("{name}.{ext}")));
    }
    app.invoke_export_closed();
    app.invoke_export_clicked();
    with(|studio| {
        studio.export.folder = folder.to_string_lossy().into_owned();
        studio.toast.message.clear();
    })?;
    app.invoke_export_name_edited(name.into());
    app.invoke_export_sound_only_changed(sound);
    app.invoke_export_gif_changed(gif);
    app.invoke_export_start();
    Ok(())
}

/// The file a finished export wrote.
fn written(studio: &Studio, vars: &Vars, file: &str) -> Result<PathBuf, String> {
    match studio.export.phase {
        ExportPhase::Done => {}
        ExportPhase::Failed => return Err(format!("final: {}", studio.export.message)),
        ExportPhase::Idle if !studio.host.exporter.is_busy() => {
            return Err(format!(
                "final: no export started {:?}",
                studio.toast.message
            ));
        }
        _ => return Err("the export is still running".to_owned()),
    }
    let path = vars.file("exports").join(file);
    let size = std::fs::metadata(&path)
        .map_err(|error| format!("final: {}: {error}", path.display()))?
        .len();
    ensure(size > 100, || format!("final: {file} is {size} bytes"))?;
    Ok(path)
}

// ── the material ──

/// A 16-bit mono WAV: a second of tone, one of silence, a second of tone.
fn tone() -> Vec<u8> {
    const RATE: u32 = 44_100;
    let samples: Vec<i16> = (0..RATE * 3)
        .map(|n| {
            if n / RATE == 1 {
                0
            } else {
                let turn = n as f32 * 440.0 / RATE as f32;
                ((turn * std::f32::consts::TAU).sin() * 12_000.0) as i16
            }
        })
        .collect();
    wav(&samples, RATE)
}

/// Six seconds of clicks at uneven times: beats anything can hear, and only
/// one way for two copies to line up by sound.
fn clicks() -> Vec<u8> {
    const RATE: u32 = 44_100;
    const AT: [u32; 8] = [500, 1_000, 1_700, 2_200, 3_100, 3_600, 4_500, 5_000];
    let mut samples = vec![0i16; RATE as usize * 6];
    for at in AT {
        let from = (RATE * at / 1_000) as usize;
        for (n, sample) in samples[from..from + RATE as usize * 3 / 100]
            .iter_mut()
            .enumerate()
        {
            let turn = n as f32 * 1_000.0 / RATE as f32;
            *sample = ((turn * std::f32::consts::TAU).sin() * 28_000.0) as i16;
        }
    }
    wav(&samples, RATE)
}

/// Mono 16-bit samples as a WAV file.
fn wav(samples: &[i16], rate: u32) -> Vec<u8> {
    let bytes = samples.len() as u32 * 2;
    let mut wav = Vec::with_capacity(bytes as usize + 44);
    wav.extend_from_slice(b"RIFF");
    wav.extend_from_slice(&(bytes + 36).to_le_bytes());
    wav.extend_from_slice(b"WAVEfmt ");
    wav.extend_from_slice(&16u32.to_le_bytes());
    wav.extend_from_slice(&1u16.to_le_bytes());
    wav.extend_from_slice(&1u16.to_le_bytes());
    wav.extend_from_slice(&rate.to_le_bytes());
    wav.extend_from_slice(&(rate * 2).to_le_bytes());
    wav.extend_from_slice(&2u16.to_le_bytes());
    wav.extend_from_slice(&16u16.to_le_bytes());
    wav.extend_from_slice(b"data");
    wav.extend_from_slice(&bytes.to_le_bytes());
    for sample in samples {
        wav.extend_from_slice(&sample.to_le_bytes());
    }
    wav
}

/// A `.cube` table that inverts the picture.
fn inverting_cube() -> String {
    let mut text = String::from("LUT_3D_SIZE 2\n");
    for blue in 0..2 {
        for green in 0..2 {
            for red in 0..2 {
                text.push_str(&format!("{} {} {}\n", 1 - red, 1 - green, 1 - blue));
            }
        }
    }
    text
}

const CUES: &str = "1\n00:00:00,000 --> 00:00:01,000\nHello from the script\n\n\
                    2\n00:00:01,000 --> 00:00:02,000\nSecond line\n";

fn material(out: &Path) -> Result<(), String> {
    std::fs::create_dir_all(out.join("projects")).map_err(|error| error.to_string())?;
    let still = |name: &str, paint: &dyn Fn(u32, u32) -> [u8; 4]| {
        image::RgbaImage::from_fn(640, 360, |x, y| image::Rgba(paint(x, y)))
            .save(out.join(name))
            .map_err(|error| error.to_string())
    };
    still("red.png", &|_, _| [255, 0, 0, 255])?;
    still("blue.png", &|_, _| [0, 0, 255, 255])?;
    // The chroma key's own default colour.
    still("green.png", &|_, _| [0, 177, 64, 255])?;
    // Colour ramps under a grid, so that a look, a blur or a warp shows.
    still("card.png", &|x, y| {
        if x % 80 < 8 || y % 60 < 6 {
            [230, 230, 230, 255]
        } else {
            [(x * 255 / 640) as u8, (y * 255 / 360) as u8, 110, 255]
        }
    })?;
    let write = |name: &str, bytes: &[u8]| {
        std::fs::write(out.join(name), bytes).map_err(|error| error.to_string())
    };
    write("tone.wav", &tone())?;
    write("clicks.wav", &clicks())?;
    write("cipcit-check-invert.cube", inverting_cube().as_bytes())?;
    write("cues.srt", CUES.as_bytes())
}

/// The asset pack's packages of one kind, the first few.
fn pack_packages(kind: Kind) -> Vec<String> {
    Catalogue::builtin()
        .packages()
        .filter(|package| package.folder.is_some() && package.kind() == kind)
        .filter(|package| !package.id().starts_with("user."))
        .take(3)
        .map(|package| package.id().to_owned())
        .collect()
}

/// The id `cipcit-check-invert.cube` is imported under.
const LOOK: &str = "user.cipcit-check-invert";

// ── the script ──

fn checks() -> Vec<Check> {
    let mut all = vec![
        check(
            "a new project from the launch screen",
            "proj-list",
            30,
            |app, vars| {
                app.invoke_start_compose();
                app.invoke_start_name_edited("Exercise".into());
                let projects = vars.file("projects").to_string_lossy().into_owned();
                app.invoke_start_location_edited(projects.into());
                app.invoke_start_size_changed(SIZES.len() as i32);
                app.invoke_start_custom_width_edited(640.0);
                app.invoke_start_custom_height_edited(360.0);
                app.invoke_start_create();
                expect(|studio, _| {
                    project(studio)?;
                    ensure(!studio.on_start, || "still on the launch screen".to_owned())?;
                    let size = studio.output_size();
                    ensure(size == (640, 360), || format!("the frame is {size:?}"))
                })
            },
        )
        .needs(Need::Nothing),
        check(
            "several files from the picker at once",
            "media-import-multi media-bin",
            20,
            |app, vars| {
                import(app, &FILES.map(|name| vars.file(name)));
                expect(|studio, vars| {
                    take_material(studio, vars)?;
                    // The rows are given out as the files are added: one
                    // without by now never gets it here.
                    row(studio, &vars.tone)
                        .map(|_| ())
                        .map_err(|why| format!("final: {why}"))
                })
            },
        )
        .needs(Need::Project),
        check(
            "files go onto the timeline",
            "media-bin",
            10,
            |app, vars| {
                two_clips(app, vars)?;
                expect(|studio, vars| {
                    let (a, b) = (clip(studio, &vars.a)?, clip(studio, &vars.b)?);
                    ensure(
                        count(studio)? == 2 && b.start >= a.start + a.duration - 0.05,
                        || "the second clip does not follow the first".to_owned(),
                    )
                })
            },
        ),
        check(
            "the preview composites the clips",
            "pv-composite",
            20,
            |app, vars| {
                two_clips(app, vars)?;
                expect(|studio, vars| {
                    let (a, b) = (clip(studio, &vars.a)?, clip(studio, &vars.b)?);
                    let first = render(studio, middle(&a))?.share(reddish);
                    let second = render(studio, middle(&b))?.share(bluish);
                    ensure(first > 0.95 && second > 0.95, || {
                        format!("final: {first:.2} red, then {second:.2} blue")
                    })
                })
            },
        ),
        check("play moves the playhead", "pv-play", 30, |app, vars| {
            two_clips(app, vars)?;
            app.global::<Editor>().invoke_play_toggled();
            let since = Instant::now();
            expect(move |studio, _| {
                ensure(studio.playing, || "final: nothing is playing".to_owned())?;
                if studio.playhead > 0.3 {
                    studio.play_toggle();
                    return Ok(());
                }
                // The clock is the sound device's own, and a machine
                // without one cannot show this.
                if since.elapsed() > Duration::from_secs(15) {
                    studio.play_toggle();
                    return Err("skip: no sound output moves the clock here".to_owned());
                }
                Err(format!("the playhead is at {:.2}", studio.playhead))
            })
        }),
        check("split at the playhead", "tl-split", 10, |app, vars| {
            two_clips(app, vars)?;
            let a = with(|studio| clip(studio, &vars.a))??;
            let editor = app.global::<Editor>();
            editor.invoke_shortcut("deselect".into());
            editor.invoke_seek(middle(&a) as f32);
            editor.invoke_split();
            expect(|studio, _| {
                let found = count(studio)?;
                ensure(found == 3, || format!("{found} clips"))
            })
        }),
        check("undo", "proj-undo", 10, |app, vars| {
            two_clips(app, vars)?;
            let a = with(|studio| clip(studio, &vars.a))??;
            let editor = app.global::<Editor>();
            // Split takes the selection when there is one, and the clip
            // placed last is selected: not the one under the playhead here.
            editor.invoke_shortcut("deselect".into());
            editor.invoke_seek(middle(&a) as f32);
            editor.invoke_split();
            let split = with(|studio| count(studio))??;
            ensure(split == 3, || format!("{split} clips after the split"))?;
            editor.invoke_undo();
            expect(|studio, _| {
                let found = count(studio)?;
                ensure(found == 2, || format!("{found} clips"))
            })
        }),
        check("redo", "proj-undo", 10, |app, vars| {
            two_clips(app, vars)?;
            let a = with(|studio| clip(studio, &vars.a))??;
            let editor = app.global::<Editor>();
            // Split takes the selection when there is one, and the clip
            // placed last is selected: not the one under the playhead here.
            editor.invoke_shortcut("deselect".into());
            editor.invoke_seek(middle(&a) as f32);
            editor.invoke_split();
            editor.invoke_undo();
            let undone = with(|studio| count(studio))??;
            ensure(undone == 2, || format!("{undone} clips after the undo"))?;
            editor.invoke_redo();
            expect(|studio, _| {
                let found = count(studio)?;
                ensure(found == 3, || format!("{found} clips"))
            })
        }),
        check("delete the selected clip", "tl-delete", 10, |app, vars| {
            two_clips(app, vars)?;
            pick(app, &vars.b);
            app.global::<Editor>().invoke_delete_selected();
            expect(|studio, vars| {
                let found = count(studio)?;
                ensure(found == 1 && clip(studio, &vars.b).is_err(), || {
                    format!("{found} clips")
                })
            })
        }),
        check("duplicate", "tl-copy-paste", 10, |app, vars| {
            two_clips(app, vars)?;
            menu(app, &vars.b, "duplicate");
            expect(|studio, _| {
                let found = count(studio)?;
                ensure(found == 3, || format!("{found} clips"))
            })
        }),
        check(
            "opacity shows in the picture",
            "tf-opacity tf-numeric",
            10,
            |app, vars| {
                two_clips(app, vars)?;
                pick(app, &vars.b);
                set(app, ClipField::Opacity, 0.4);
                expect(|studio, vars| {
                    let d = clip(studio, &vars.b)?;
                    ensure((d.opacity - 0.4).abs() < 0.01, || {
                        format!("opacity is {}", d.opacity)
                    })?;
                    let blue = render(studio, middle(&d))?.at(0.5, 0.5)[2];
                    ensure((40..220).contains(&blue), || {
                        format!("final: blue is {blue}")
                    })
                })
            },
        ),
        check(
            "copy, then paste attributes",
            "tl-paste-attr tl-copy-paste",
            10,
            |app, vars| {
                two_clips(app, vars)?;
                pick(app, &vars.b);
                set(app, ClipField::Opacity, 0.4);
                menu(app, &vars.b, "copy");
                menu(app, &vars.a, "paste-attributes");
                expect(|studio, vars| {
                    let a = clip(studio, &vars.a)?;
                    ensure((a.opacity - 0.4).abs() < 0.01, || {
                        format!("opacity is {}", a.opacity)
                    })
                })
            },
        ),
        check(
            "trim by dragging the clip's edge",
            "tl-trim-drag",
            10,
            |app, vars| {
                two_clips(app, vars)?;
                let b = with(|studio| clip(studio, &vars.b))??;
                vars.number = b.duration;
                let editor = app.global::<Editor>();
                editor.invoke_shortcut("deselect".into());
                editor.invoke_seek(0.0);
                editor.invoke_clip_pressed(vars.b.as_str().into(), false, 1);
                editor.invoke_clip_dragged(-2.0, 0.0);
                editor.invoke_clip_released();
                expect(|studio, vars| {
                    let now = clip(studio, &vars.b)?.duration;
                    ensure((vars.number - now - 2.0).abs() < 0.4, || {
                        format!("{:.2}s became {now:.2}s", vars.number)
                    })
                })
            },
        ),
        check(
            "move by dragging the clip",
            "tl-drag-move",
            10,
            |app, vars| {
                two_clips(app, vars)?;
                let b = with(|studio| clip(studio, &vars.b))??;
                vars.number = b.start;
                // A magnetic lane would pull the clip straight back.
                let magnetic = with(|studio| {
                    let was = studio.prefs.magnetic();
                    studio.prefs.set_magnetic(false);
                    was
                })?;
                let editor = app.global::<Editor>();
                editor.invoke_shortcut("deselect".into());
                editor.invoke_clip_pressed(vars.b.as_str().into(), false, -1);
                editor.invoke_clip_dragged(2.0, 0.0);
                editor.invoke_clip_released();
                with(|studio| studio.prefs.set_magnetic(magnetic))?;
                expect(|studio, vars| {
                    let now = clip(studio, &vars.b)?.start;
                    ensure((now - vars.number - 2.0).abs() < 0.4, || {
                        format!("it started at {:.2}s and is at {now:.2}s", vars.number)
                    })
                })
            },
        ),
        check(
            "trim everything left of the playhead",
            "tl-split-lr",
            10,
            |app, vars| {
                two_clips(app, vars)?;
                let a = with(|studio| clip(studio, &vars.a))??;
                vars.number = a.duration;
                let editor = app.global::<Editor>();
                editor.invoke_shortcut("deselect".into());
                editor.invoke_seek(middle(&a) as f32);
                editor.invoke_shortcut("delete-left".into());
                expect(|studio, vars| {
                    let red: Vec<f64> = clips(studio)?
                        .iter()
                        .filter(|clip| clip.media_id == vars.red)
                        .map(|clip| clip.duration)
                        .collect();
                    ensure(red.len() == 1 && red[0] < vars.number * 0.75, || {
                        format!("{red:?} of {:.2}s", vars.number)
                    })
                })
            },
        ),
        check("add a track", "tl-multitrack", 10, |app, vars| {
            vars.count = with(|studio| project(studio).map(|p| p.active().tracks.len()))??;
            app.global::<Editor>().invoke_add_track(false);
            expect(|studio, vars| {
                let now = project(studio)?.active().tracks.len();
                ensure(now == vars.count + 1, || format!("{now} tracks"))
            })
        })
        .needs(Need::Project),
        check(
            "mute a track from its head",
            "tl-track-head",
            10,
            |app, vars| {
                two_clips(app, vars)?;
                let row = with(|studio| {
                    let track = clip(studio, &vars.b)?.track_id;
                    Ok::<_, String>(studio.row_of(&track))
                })??;
                app.global::<Editor>()
                    .invoke_track_flag_changed(row, true, true, false);
                expect(|studio, vars| {
                    let track = clip(studio, &vars.b)?.track_id;
                    let muted = project(studio)?
                        .active()
                        .tracks
                        .iter()
                        .any(|held| held.id == track && held.muted);
                    ensure(muted, || "the track is not muted".to_owned())
                })
            },
        ),
        check("set a marker", "tl-markers", 10, |app, _| {
            let editor = app.global::<Editor>();
            editor.invoke_tab_added();
            editor.invoke_seek(1.0);
            editor.invoke_shortcut("marker".into());
            expect(|studio, _| {
                let markers = project(studio)?.active().markers();
                ensure(markers.len() == 1, || format!("{markers:?}"))
            })
        })
        .needs(Need::Project),
        check("zoom the timeline", "tl-zoom", 10, |app, vars| {
            vars.number = with(|studio| f64::from(studio.lanes.seconds_per_pixel))?;
            app.global::<Editor>().invoke_zoom(2.0, 0.0);
            expect(|studio, vars| {
                let now = f64::from(studio.lanes.seconds_per_pixel);
                ensure((now - vars.number).abs() > vars.number * 0.2, || {
                    format!("{now} seconds a pixel, as before")
                })
            })
        })
        .needs(Need::Project),
        check(
            "scale shows in the picture",
            "tf-numeric",
            15,
            |app, vars| {
                two_clips(app, vars)?;
                pick(app, &vars.a);
                set(app, ClipField::Scale, 0.5);
                expect(|studio, vars| {
                    let a = clip(studio, &vars.a)?;
                    ensure((a.scale - 0.5).abs() < 0.01, || {
                        format!("scale is {}", a.scale)
                    })?;
                    let frame = render(studio, middle(&a))?;
                    let (centre, corner) = (frame.at(0.5, 0.5), frame.at(0.05, 0.05));
                    ensure(reddish(centre) && !reddish(corner), || {
                        format!("final: centre {centre:?}, corner {corner:?}")
                    })
                })
            },
        ),
        check(
            "a background colour behind it",
            "canvas-bg",
            15,
            |app, vars| {
                two_clips(app, vars)?;
                pick(app, &vars.a);
                set(app, ClipField::Scale, 0.5);
                app.global::<Backdrop>()
                    .invoke_set_colour(false, slint::Color::from_rgb_u8(0, 255, 0));
                expect(|studio, vars| {
                    let a = clip(studio, &vars.a)?;
                    let corner = render(studio, middle(&a))?.at(0.05, 0.05);
                    ensure(corner[1] > 180 && corner[0] < 80, || {
                        format!("the corner is {corner:?}")
                    })
                })
            },
        ),
        check(
            "another aspect ratio, and back with undo",
            "canvas-ratio",
            10,
            |app, _| {
                let editor = app.global::<Editor>();
                editor.invoke_ratio_changed(2);
                let (width, height) = with(|studio| studio.output_size())?;
                editor.invoke_undo();
                ensure(height > width, || format!("{width}x{height}"))?;
                expect(|studio, _| {
                    let size = studio.output_size();
                    ensure(size == (640, 360), || format!("{size:?} after the undo"))
                })
            },
        )
        .needs(Need::Project),
        check("an entrance animation", "an-clip", 10, |app, vars| {
            two_clips(app, vars)?;
            pick(app, &vars.a);
            set(app, ClipField::AnimationIn, 0.0);
            expect(|studio, vars| {
                ensure(clip(studio, &vars.a)?.animation_in.is_some(), || {
                    "the clip has no animation".to_owned()
                })
            })
        }),
        check("a keyframe", "an-keyframes", 10, |app, vars| {
            two_clips(app, vars)?;
            let a = with(|studio| clip(studio, &vars.a))??;
            pick(app, &vars.a);
            app.global::<Editor>().invoke_seek(middle(&a) as f32);
            app.global::<Keyframes>().invoke_toggle(ClipField::Opacity);
            expect(|studio, vars| {
                ensure(!clip(studio, &vars.a)?.keys.is_empty(), || {
                    "no key was laid".to_owned()
                })
            })
        }),
        check("an easing on a keyframe", "an-ease", 10, |app, vars| {
            let id = fresh(app, &vars.card)?;
            pick(app, &id);
            let editor = app.global::<Editor>();
            let keys = app.global::<Keyframes>();
            editor.invoke_seek(0.25);
            keys.invoke_toggle(ClipField::Opacity);
            editor.invoke_seek(1.25);
            keys.invoke_toggle(ClipField::Opacity);
            let at = with(|studio| clip(studio, &id))??
                .keys
                .first()
                .map(|key| key.at)
                .ok_or("no key was laid")?;
            app.global::<KeyEditor>().invoke_set_ease(
                ClipField::Opacity,
                "".into(),
                at as f32,
                0.42,
                0.0,
                1.0,
                1.0,
            );
            expect(move |studio, _| {
                let keys = clip(studio, &id)?.keys;
                let eased = keys.iter().any(|key| (key.ease.0[0] - 0.42).abs() < 0.01);
                ensure(keys.len() == 2 && eased, || {
                    format!("the keys are {keys:?}")
                })
            })
        }),
        check("auto adjust", "cl-auto", 60, |app, vars| {
            let id = fresh(app, &vars.card)?;
            menu(app, &id, "auto-adjust");
            expect(move |studio, _| {
                let chain = clip(studio, &id)?.video_effects;
                ensure(chain.iter().any(|link| link.id == "concat.adjust"), || {
                    "the picture was not graded".to_owned()
                })
            })
        }),
        check("the colour scopes", "cl-scopes", 30, |app, vars| {
            fresh(app, &vars.card)?;
            app.global::<Scopes>().invoke_toggled(true);
            let window = app.as_weak();
            expect(move |_, _| {
                let app = window.upgrade().ok_or("final: the window is gone")?;
                let scopes = app.global::<Scopes>();
                let drawn = [
                    scopes.get_histogram(),
                    scopes.get_waveform(),
                    scopes.get_vectorscope(),
                ];
                ensure(drawn.iter().all(|image| image.size().width > 0), || {
                    "a scope is empty".to_owned()
                })?;
                scopes.invoke_toggled(false);
                Ok(())
            })
        }),
        check(
            "lining two recordings up by sound",
            "tl-multicam",
            60,
            |app, vars| {
                let first = fresh(app, &vars.clicks)?;
                place(app, &vars.clicks, 2.0)?;
                let second = with(|studio| clips(studio))??
                    .into_iter()
                    .find(|clip| clip.id != first)
                    .ok_or("the second recording did not arrive")?;
                ensure(second.start > 1.0, || {
                    format!("it starts at {:.2}s", second.start)
                })?;
                menu(app, &second.id, "sync-sound");
                expect(move |studio, _| {
                    let moved = clip(studio, &second.id)?.start;
                    let held = clip(studio, &first)?.start;
                    ensure((moved - held).abs() < 0.05, || {
                        format!("{held:.2}s and {moved:.2}s")
                    })
                })
            },
        ),
        check("import a font", "tx-fonts-import", 30, |app, vars| {
            titled(app, vars)?;
            let font = vars.file("GermaniaOne-Regular.ttf");
            std::fs::write(
                &font,
                include_bytes!("../../concat-text/fonts/GermaniaOne-Regular.ttf"),
            )
            .map_err(|error| error.to_string())?;
            pick(app, &vars.d);
            queue_open(&[&font]);
            app.global::<Editor>().invoke_import_font();
            expect(|studio, vars| {
                let family = clip(studio, &vars.d)?
                    .text
                    .ok_or("not a title")?
                    .font_family;
                ensure(family.contains("Germania"), || {
                    format!("the title is set in {family}")
                })
            })
        }),
        check("a title", "tx-style", 15, |app, vars| {
            titled(app, vars)?;
            expect(|studio, vars| {
                let text = clip(studio, &vars.d)?.text.ok_or("not a title")?;
                ensure(
                    text.content == "cipcit-autosave-check" && (text.font_size - 0.12).abs() < 0.01,
                    || format!("{:?} at {}", text.content, text.font_size),
                )?;
                // White words: neither the blue clip nor a canvas is.
                let light = render(studio, vars.seconds + 0.5)?
                    .share(|p| p.iter().all(|channel| *channel > 180));
                ensure(light > 0.002, || {
                    format!("the words are not drawn ({light:.4})")
                })
            })
        }),
        check(
            "the project saves itself",
            "proj-autosave",
            20,
            |app, vars| {
                titled(app, vars)?;
                expect(|studio, _| {
                    let folder = studio
                        .session
                        .as_ref()
                        .map(|session| PathBuf::from(session.path()))
                        .ok_or("no project is open")?;
                    let saved = std::fs::read_to_string(folder.join("concat.json"))
                        .map_err(|error| error.to_string())?;
                    ensure(saved.contains("cipcit-autosave-check"), || {
                        "the title is not in the file on disk".to_owned()
                    })
                })
            },
        ),
        check("curved text", "tx-curve-glow", 15, |app, vars| {
            titled(app, vars)?;
            let time = vars.seconds + 0.5;
            let straight = with(|studio| render(studio, time))??;
            pick(app, &vars.d);
            set(app, ClipField::Curve, 0.9);
            expect(move |studio, vars| {
                let curve = clip(studio, &vars.d)?.text.ok_or("not a title")?.curve;
                ensure(curve > 0.8, || format!("curve is {curve}"))?;
                let moved = render(studio, time)?.changed(&straight);
                ensure(moved > 0.002, || format!("the picture moved {moved:.4}"))
            })
        }),
        check(
            "a title preset from the pack",
            "as-text-tpl",
            15,
            |app, vars| {
                let (preset, family, colour) = with(|studio| {
                    let own = crate::presets::builtin();
                    studio
                        .text_presets
                        .iter()
                        .find(|preset| own.iter().all(|held| held.id != preset.id))
                        .map(|preset| {
                            (
                                preset.id.clone(),
                                preset.style.font_family.clone(),
                                preset.style.color.clone(),
                            )
                        })
                })?
                .ok_or("skip: no pack presets here")?;
                let editor = app.global::<Editor>();
                editor.invoke_shortcut("deselect".into());
                editor.invoke_seek(vars.seconds as f32);
                vars.count = with(|studio| count(studio))??;
                editor.invoke_library_add_text(preset.as_str().into());
                expect(move |studio, vars| {
                    ensure(count(studio)? == vars.count + 1, || {
                        "no new title".to_owned()
                    })?;
                    let worn = clips(studio)?.into_iter().any(|clip| {
                        clip.text
                            .is_some_and(|text| text.font_family == family && text.color == colour)
                    });
                    ensure(worn, || format!("no title wears {family} in {colour}"))
                })
            },
        )
        .needs(Need::Project),
        check("a shape sticker", "st-add", 10, |app, vars| {
            let editor = app.global::<Editor>();
            editor.invoke_shortcut("deselect".into());
            editor.invoke_seek(vars.seconds as f32);
            editor.invoke_library_add_shape("circle".into(), "Circle".into());
            expect(|studio, _| only_of(studio, ClipKind::Shape).map(|_| ()))
        })
        .needs(Need::Project),
        check("a drawing over the picture", "st-draw", 10, |app, vars| {
            vars.count = with(|studio| count(studio))??;
            let doodle = app.global::<Doodle>();
            doodle.invoke_open_requested();
            doodle.invoke_pressed(0.2, 0.2);
            doodle.invoke_moved(0.5, 0.5);
            doodle.invoke_moved(0.8, 0.8);
            doodle.invoke_released();
            doodle.invoke_add();
            expect(|studio, vars| {
                let now = count(studio)?;
                ensure(now == vars.count + 1, || {
                    format!("{now} clips, {} before", vars.count)
                })
            })
        })
        .needs(Need::Project),
        check(
            "a picture sticker from the pack",
            "as-stickers",
            20,
            |app, vars| {
                let stickers = app.global::<PackStickers>();
                stickers.invoke_group_picked(0);
                let first = stickers
                    .get_items()
                    .row_data(0)
                    .ok_or("skip: no pack stickers here")?;
                app.global::<Editor>().invoke_shortcut("deselect".into());
                vars.count = with(|studio| count(studio))??;
                stickers.invoke_placed(first.id, 0);
                expect(|studio, vars| {
                    let now = count(studio)?;
                    let adopted = project(studio)?
                        .media
                        .iter()
                        .any(|item| item.path.replace('\\', "/").contains("/stickers/"));
                    ensure(now == vars.count + 1 && adopted, || {
                        format!("{now} clips, {} before", vars.count)
                    })
                })
            },
        )
        .needs(Need::Project),
        check("a screenshot of the editor", "", 20, |_, _| shot("editor")).needs(Need::Nothing),
        // ── the pack's sounds, and timelines of one file each ──
        check("a new timeline", "proj-multi-timeline", 10, |app, vars| {
            vars.count = with(|studio| project(studio).map(|p| p.timelines.len()))??;
            app.global::<Editor>().invoke_tab_added();
            expect(|studio, vars| {
                let now = project(studio)?.timelines.len();
                ensure(now == vars.count + 1 && count(studio)? == 0, || {
                    format!("{now} timelines")
                })
            })
        })
        .needs(Need::Project),
        check("a sound effect from the pack", "as-sfx", 20, |app, _| {
            // Category 1 is Whoosh.
            add_sound(app, 1)
        })
        .needs(Need::Project),
        check("music from the pack", "as-music", 20, |app, _| {
            // Category 5 is Music.
            add_sound(app, 5)
        })
        .needs(Need::Project),
        check("volume", "au-volume", 10, |app, vars| {
            let id = fresh(app, &vars.tone)?;
            pick(app, &id);
            set(app, ClipField::Volume, 0.5);
            expect(move |studio, _| {
                let volume = clip(studio, &id)?.volume;
                ensure((volume - 0.5).abs() < 0.01, || {
                    format!("volume is {volume}")
                })
            })
        }),
        check("a voice effect", "au-voicefx", 10, |app, vars| {
            let id = fresh(app, &vars.tone)?;
            let effect = Catalogue::builtin()
                .packages()
                .find(|package| package.kind() == Kind::Audio)
                .map(|package| package.id().to_owned())
                .ok_or("there are no audio effects")?;
            pick(app, &id);
            let before = with(|studio| clip(studio, &id))??;
            let had = before.filters.len() + before.video_effects.len();
            app.global::<Editor>()
                .invoke_library_apply_audio(effect.as_str().into());
            expect(move |studio, _| {
                let now = clip(studio, &id)?;
                ensure(now.filters.len() + now.video_effects.len() > had, || {
                    format!("{effect} is not on the clip")
                })
            })
        }),
        check("a dub over the clip", "bl-dub", 15, |app, vars| {
            // The two halves the models make are stood in for by lines
            // written here and the tone as their readings: what is checked
            // is the laying of them, which needs no download.
            let id = fresh(app, &vars.tone)?;
            let mut takes = Vec::new();
            for (number, (from, to)) in [(0.5, 1.0), (1.5, 2.0)].into_iter().enumerate() {
                let path = vars.file(&format!("dub-{number}.wav"));
                std::fs::write(&path, tone()).map_err(|error| error.to_string())?;
                takes.push(crate::dub::Take {
                    line: crate::dub::Line {
                        from,
                        to,
                        text: format!("line {number}"),
                    },
                    sound: concat_host::media::probe(&path.to_string_lossy())?,
                });
            }
            let lanes = with(|studio| project(studio).map(|p| p.active().tracks.len()))??;
            let laid = with(|studio| studio.lay_dub(&id, &takes))?.ok_or("nothing was laid")?;
            ensure(laid.lines == 2 && laid.ducked, || format!("{laid:?}"))?;
            let original = with(|studio| clip(studio, &id))??;
            let mut dubbed: Vec<Clip> = with(|studio| clips(studio))??
                .into_iter()
                .filter(|clip| clip.id != id)
                .collect();
            dubbed.sort_by(|a, b| a.start.total_cmp(&b.start));
            ensure(dubbed.len() == 2, || format!("{} new clips", dubbed.len()))?;
            let (first, second) = (&dubbed[0], &dubbed[1]);
            ensure(
                first.track_id != original.track_id && second.track_id == first.track_id,
                || "the lines are not on a track of their own".to_owned(),
            )?;
            ensure(
                (first.start - 0.5).abs() < 0.01
                    && first.speed > 1.4
                    && second.start >= first.start + first.duration - 0.001,
                || {
                    format!(
                        "lines at {} x{} and {}",
                        first.start, first.speed, second.start
                    )
                },
            )?;
            ensure(
                original
                    .keys_on(concat_project::model::KeyProperty::Volume)
                    .any(|key| key.value < 0.1),
                || "the original was not turned down".to_owned(),
            )?;
            app.global::<Editor>().invoke_shortcut("undo".into());
            expect(move |studio, _| {
                let now = project(studio)?.active().tracks.len();
                let left = count(studio)?;
                ensure(now == lanes && left == 1, || {
                    format!("after one undo, {left} clips on {now} tracks")
                })
            })
        }),
        check(
            "a filter from the pack",
            "as-filters fx-video",
            15,
            |app, vars| {
                let ids = pack_packages(Kind::Filter);
                ensure(!ids.is_empty(), || "skip: no pack filters here".to_owned())?;
                fresh(app, &vars.card)?;
                let plain = with(|studio| render(studio, 1.0))??;
                let mut seen = Vec::new();
                for id in &ids {
                    let editor = app.global::<Editor>();
                    editor.invoke_shortcut("deselect".into());
                    editor.invoke_seek(0.0);
                    editor.invoke_library_apply_filter(id.as_str().into(), "Filter".into());
                    let changed = with(|studio| render(studio, 1.0))??.changed(&plain);
                    seen.push(format!("{id} {changed:.3}"));
                    if changed > 0.01 {
                        return expect(|studio, _| only_of(studio, ClipKind::Layer).map(|_| ()));
                    }
                    editor.invoke_undo();
                }
                Err(format!("no filter changed the picture: {seen:?}"))
            },
        ),
        check(
            "an effect from the pack",
            "as-effects fx-video",
            15,
            |app, vars| {
                let ids = pack_packages(Kind::Effect);
                ensure(!ids.is_empty(), || "skip: no pack effects here".to_owned())?;
                let clip_id = fresh(app, &vars.card)?;
                let plain = with(|studio| render(studio, 1.0))??;
                let mut seen = Vec::new();
                for id in &ids {
                    pick(app, &clip_id);
                    let editor = app.global::<Editor>();
                    editor.invoke_library_apply_effect(id.as_str().into());
                    let worn = with(|studio| clip(studio, &clip_id))??
                        .video_effects
                        .iter()
                        .any(|held| &held.id == id);
                    let changed = with(|studio| render(studio, 1.0))??.changed(&plain);
                    seen.push(format!("{id} {changed:.3}"));
                    if worn && changed > 0.01 {
                        return expect(|_, _| Ok(()));
                    }
                    editor.invoke_undo();
                }
                Err(format!("no effect changed the picture: {seen:?}"))
            },
        ),
        check("the body effects draw", "as-body", 20, |app, vars| {
            let clip_id = fresh(app, &vars.card)?;
            let plain = with(|studio| render(studio, 1.0))??;
            let mut bare = Vec::new();
            for id in [
                "concat.shades",
                "concat.crown",
                "concat.angel-wings",
                "concat.heart-orbit",
                "concat.speed-lines",
                "concat.target-lock",
            ] {
                pick(app, &clip_id);
                let editor = app.global::<Editor>();
                editor.invoke_library_apply_effect(id.into());
                let worn = with(|studio| clip(studio, &clip_id))??
                    .video_effects
                    .iter()
                    .any(|held| held.id == id);
                let changed = with(|studio| render(studio, 1.0))??.changed(&plain);
                if !worn || changed <= 0.005 {
                    bare.push(format!("{id} {changed:.3}"));
                }
                editor.invoke_undo();
            }
            ensure(bare.is_empty(), || format!("nothing drawn by {bare:?}"))?;
            expect(|_, _| Ok(()))
        }),
        check("brightness", "cl-basic", 15, |app, vars| {
            let id = fresh(app, &vars.card)?;
            vars.number = f64::from(with(|studio| render(studio, 1.0))??.mean());
            pick(app, &id);
            let editor = app.global::<Editor>();
            editor.invoke_adjust_set("brightness".into(), 60.0);
            editor.invoke_clip_commit();
            expect(|studio, vars| {
                let now = f64::from(render(studio, 1.0)?.mean());
                ensure(now > vars.number + 8.0, || {
                    format!("mean {:.1} became {now:.1}", vars.number)
                })
            })
        }),
        check("an adjustment layer", "cl-adj-layer", 15, |app, vars| {
            fresh(app, &vars.card)?;
            vars.number = f64::from(with(|studio| render(studio, 1.0))??.mean());
            let editor = app.global::<Editor>();
            editor.invoke_shortcut("deselect".into());
            editor.invoke_seek(0.0);
            editor.invoke_library_add_adjustment("Adjustment".into());
            let layer = with(|studio| only_of(studio, ClipKind::Layer))??;
            pick(app, &layer.id);
            editor.invoke_adjust_set("brightness".into(), 60.0);
            editor.invoke_clip_commit();
            expect(|studio, vars| {
                let now = f64::from(render(studio, 1.0)?.mean());
                ensure(now > vars.number + 8.0, || {
                    format!("mean {:.1} became {now:.1}", vars.number)
                })
            })
        }),
        check("import a LUT", "cl-lut", 30, |app, vars| {
            queue_open(&[&vars.file("cipcit-check-invert.cube")]);
            app.global::<Editor>().invoke_library_import_lut();
            expect(|_, _| {
                ensure(Catalogue::builtin().get(LOOK).is_some(), || {
                    "the table was not imported".to_owned()
                })
            })
        })
        .needs(Need::Project),
        check("the LUT changes the picture", "cl-lut", 15, |app, vars| {
            ensure(Catalogue::builtin().get(LOOK).is_some(), || {
                "blocked: the table was not imported".to_owned()
            })?;
            let id = fresh(app, &vars.red)?;
            pick(app, &id);
            app.global::<Editor>()
                .invoke_library_apply_lut(LOOK.into(), "Inverted".into());
            expect(|studio, _| {
                let pixel = render(studio, 1.0)?.at(0.5, 0.5);
                ensure(pixel[0] < 90 && pixel[1] > 160, || {
                    format!("inverted red is {pixel:?}")
                })
            })
        }),
        check(
            "a transition on the cut",
            "tr-cut-button",
            15,
            |app, vars| {
                cut(app, vars)?;
                app.global::<Editor>()
                    .invoke_clip_cut(vars.b.as_str().into());
                expect(|studio, vars| {
                    ensure(clip(studio, &vars.b)?.transition_in.is_some(), || {
                        "the cut has no transition".to_owned()
                    })?;
                    let blue = render(studio, vars.seconds)?.share(bluish);
                    ensure(blue < 0.98, || "the cut is still a hard one".to_owned())
                })
            },
        ),
        check(
            "a transition from the pack",
            "as-transitions",
            15,
            |app, vars| {
                let ids = pack_packages(Kind::Transition);
                ensure(!ids.is_empty(), || {
                    "skip: no pack transitions here".to_owned()
                })?;
                cut(app, vars)?;
                let mut seen = Vec::new();
                for id in &ids {
                    let editor = app.global::<Editor>();
                    pick(app, &vars.b);
                    editor.invoke_library_apply_transition(id.as_str().into());
                    let worn = with(|studio| clip(studio, &vars.b))??
                        .transition_in
                        .is_some_and(|held| held.id == *id);
                    let blue = with(|studio| render(studio, vars.seconds))??.share(bluish);
                    seen.push(format!("{id} worn {worn} blue {blue:.2}"));
                    if worn && blue < 0.98 {
                        return expect(|_, _| Ok(()));
                    }
                }
                Err(format!("no pack transition drew: {seen:?}"))
            },
        ),
        check(
            "the transition on every cut",
            "tr-apply-all",
            10,
            |app, vars| {
                cut(app, vars)?;
                app.global::<Editor>()
                    .invoke_clip_cut(vars.b.as_str().into());
                let second = with(|studio| clip(studio, &vars.b))??;
                place(app, &vars.card, second.start + second.duration)?;
                let editor = app.global::<Editor>();
                editor.invoke_shortcut("deselect".into());
                editor.invoke_clip_pressed(vars.b.as_str().into(), false, 2);
                editor.invoke_clip_released();
                editor.invoke_transition_apply_all();
                expect(|studio, vars| {
                    let third = clips(studio)?
                        .into_iter()
                        .find(|clip| clip.media_id == vars.card)
                        .ok_or("the third clip did not arrive")?;
                    ensure(third.transition_in.is_some(), || {
                        "the second cut has no transition".to_owned()
                    })
                })
            },
        ),
        // ── more clip tools ──
        check("crop", "tf-crop", 15, |app, vars| {
            let id = fresh(app, &vars.card)?;
            let plain = with(|studio| render(studio, 1.0))??;
            pick(app, &id);
            set(app, ClipField::CropLeft, 0.4);
            expect(move |studio, _| {
                ensure(clip(studio, &id)?.crop.is_some(), || {
                    "the clip has no crop".to_owned()
                })?;
                let changed = render(studio, 1.0)?.changed(&plain);
                ensure(changed > 0.1, || format!("only {changed:.3} changed"))
            })
        }),
        check("a mask", "ai-mask", 15, |app, vars| {
            let id = fresh(app, &vars.card)?;
            let plain = with(|studio| render(studio, 1.0))??;
            pick(app, &id);
            // The third shape is the circle.
            set(app, ClipField::MaskShape, 2.0);
            expect(move |studio, _| {
                ensure(clip(studio, &id)?.mask.is_some(), || {
                    "the clip has no mask".to_owned()
                })?;
                let changed = render(studio, 1.0)?.changed(&plain);
                ensure(changed > 0.1, || format!("only {changed:.3} changed"))
            })
        }),
        check(
            "a blend mode over another picture",
            "tf-blend",
            15,
            |app, vars| {
                fresh(app, &vars.card)?;
                place(app, &vars.blue, 0.0)?;
                let placed = with(|studio| clips(studio))??;
                ensure(placed.len() == 2, || format!("{} clips", placed.len()))?;
                let plain = with(|studio| render(studio, 1.0))??;
                // Both to multiply, so that whichever lies on top takes it.
                for clip in &placed {
                    pick(app, &clip.id);
                    set(app, ClipField::Blend, 1.0);
                }
                expect(move |studio, _| {
                    let changed = render(studio, 1.0)?.changed(&plain);
                    ensure(changed > 0.2, || format!("only {changed:.3} changed"))
                })
            },
        ),
        check("chroma key", "ai-chroma", 15, |app, vars| {
            let id = fresh(app, &vars.green)?;
            let green = |p: [u8; 3]| p[1] > 140 && p[0] < 60;
            let before = with(|studio| render(studio, 1.0))??.share(green);
            ensure(before > 0.9, || format!("{before:.2} green to start with"))?;
            pick(app, &id);
            app.global::<Editor>()
                .invoke_library_apply_effect("concat.chroma-key".into());
            expect(move |studio, _| {
                let now = render(studio, 1.0)?.share(green);
                ensure(now < 0.1, || format!("{now:.2} still green"))
            })
        }),
        check(
            "HSL takes the colour out of red",
            "cl-hsl",
            15,
            |app, vars| {
                let id = fresh(app, &vars.red)?;
                let plain = with(|studio| render(studio, 1.0))??;
                pick(app, &id);
                let editor = app.global::<Editor>();
                editor.invoke_adjust_open_hsl();
                let index = with(|studio| clip(studio, &id))??
                    .video_effects
                    .iter()
                    .position(|held| held.id == "concat.hsl")
                    .ok_or("HSL did not join the clip")?;
                editor.invoke_chain_set_param(false, index as i32, "red_sat".into(), -100.0);
                editor.invoke_clip_commit();
                expect(move |studio, _| {
                    let changed = render(studio, 1.0)?.changed(&plain);
                    ensure(changed > 0.5, || format!("only {changed:.3} changed"))
                })
            },
        ),
        check("a point on the luma curve", "cl-curves", 15, |app, vars| {
            let id = fresh(app, &vars.card)?;
            vars.number = f64::from(with(|studio| render(studio, 1.0))??.mean());
            pick(app, &id);
            let editor = app.global::<Editor>();
            editor.invoke_curve_point(-1, "luma".into(), -1, 0.5, 0.85);
            editor.invoke_clip_commit();
            expect(|studio, vars| {
                let now = f64::from(render(studio, 1.0)?.mean());
                ensure(now > vars.number + 8.0, || {
                    format!("mean {:.1} became {now:.1}", vars.number)
                })
            })
        }),
        check("one grade onto every clip", "cl-preset", 10, |app, vars| {
            let first = fresh(app, &vars.card)?;
            place(app, &vars.red, 10.0)?;
            pick(app, &first);
            let editor = app.global::<Editor>();
            editor.invoke_adjust_set("brightness".into(), 40.0);
            editor.invoke_clip_commit();
            menu(app, &first, "grade-all");
            expect(move |studio, _| {
                let graded = clips(studio)?
                    .into_iter()
                    .filter(|clip| clip.id != first)
                    .any(|clip| {
                        clip.video_effects.iter().any(|held| {
                            held.params
                                .get("brightness")
                                .is_some_and(|value| (*value - 40.0).abs() < 0.5)
                        })
                    });
                ensure(graded, || "the other clip has no grade".to_owned())
            })
        }),
        check(
            "drag the picture on the preview",
            "tf-gesture",
            10,
            |app, vars| {
                let id = fresh(app, &vars.card)?;
                let editor = app.global::<Editor>();
                editor.invoke_shortcut("deselect".into());
                editor.invoke_stage_pressed(0.5, 0.5, false);
                editor.invoke_stage_dragged(0.7, 0.5, false);
                editor.invoke_stage_released();
                expect(move |studio, _| {
                    let x = clip(studio, &id)?.offset_x;
                    ensure(x > 0.1, || format!("it is at {x:.3} across"))
                })
            },
        ),
        check(
            "drag a title on the preview",
            "tx-position",
            10,
            |app, vars| {
                let editor = app.global::<Editor>();
                editor.invoke_tab_added();
                editor.invoke_seek(0.0);
                editor.invoke_library_add_text("default".into());
                let id = with(|studio| only_of(studio, ClipKind::Text))??.id;
                vars.d = id.clone();
                editor.invoke_shortcut("deselect".into());
                editor.invoke_stage_pressed(0.5, 0.5, false);
                editor.invoke_stage_dragged(0.5, 0.75, false);
                editor.invoke_stage_released();
                expect(move |studio, _| {
                    let y = clip(studio, &id)?.offset_y;
                    ensure(y > 0.1, || format!("it is at {y:.3} down"))
                })
            },
        )
        .needs(Need::Project),
        check(
            "a title's entrance animation",
            "an-text",
            15,
            |app, vars| {
                let editor = app.global::<Editor>();
                editor.invoke_tab_added();
                editor.invoke_seek(0.0);
                editor.invoke_library_add_text("default".into());
                vars.d = with(|studio| only_of(studio, ClipKind::Text))??.id;
                let start = with(|studio| clip(studio, &vars.d))??.start;
                let plain = with(|studio| render(studio, start + 0.03))??;
                pick(app, &vars.d);
                set(app, ClipField::AnimationIn, 0.0);
                expect(move |studio, vars| {
                    ensure(clip(studio, &vars.d)?.animation_in.is_some(), || {
                        "the title has no animation".to_owned()
                    })?;
                    let changed = render(studio, start + 0.03)?.changed(&plain);
                    ensure(changed > 0.001, || format!("only {changed:.4} changed"))
                })
            },
        )
        .needs(Need::Project),
        check("disable a clip", "tl-deactivate", 10, |app, vars| {
            let id = fresh(app, &vars.card)?;
            menu(app, &id, "toggle-disabled");
            expect(move |studio, _| {
                ensure(clip(studio, &id)?.disabled, || {
                    "the clip is still enabled".to_owned()
                })?;
                let mean = render(studio, 1.0)?.mean();
                ensure(mean < 10.0, || format!("it is still drawn ({mean:.1})"))
            })
        }),
        check(
            "select all, then make a compound clip",
            "tl-compound",
            10,
            |app, vars| {
                let first = fresh(app, &vars.red)?;
                place(app, &vars.blue, 10.0)?;
                let editor = app.global::<Editor>();
                editor.invoke_shortcut("deselect".into());
                editor.invoke_shortcut("select-all".into());
                editor.invoke_clip_context(first.as_str().into());
                editor.invoke_menu_selected("group-compound".into());
                let grouped = with(|studio| only_of(studio, ClipKind::Compound))??;
                ensure(with(|studio| count(studio))?? == 1, || {
                    "the clips were not folded into one".to_owned()
                })?;
                menu(app, &grouped.id, "ungroup-compound");
                expect(|studio, _| {
                    let found = count(studio)?;
                    ensure(found == 2, || format!("{found} clips after ungrouping"))
                })
            },
        ),
        check(
            "select all and delete",
            "tl-multiselect",
            10,
            |app, vars| {
                two_clips(app, vars)?;
                let editor = app.global::<Editor>();
                editor.invoke_shortcut("deselect".into());
                editor.invoke_shortcut("select-all".into());
                editor.invoke_delete_selected();
                expect(|studio, _| {
                    let found = count(studio)?;
                    ensure(found == 0, || format!("{found} clips left"))
                })
            },
        ),
        check(
            "the magnetic track closes a gap",
            "tl-snap-magnet",
            10,
            |app, vars| {
                let first = fresh(app, &vars.red)?;
                let length = with(|studio| clip(studio, &first))??.duration;
                place(app, &vars.blue, length)?;
                let was = with(|studio| {
                    let was = studio.prefs.magnetic();
                    studio.prefs.set_magnetic(true);
                    was
                })?;
                pick(app, &first);
                app.global::<Editor>().invoke_delete_selected();
                with(|studio| studio.prefs.set_magnetic(was))?;
                expect(|studio, _| {
                    let all = clips(studio)?;
                    ensure(all.len() == 1 && all[0].start < 0.05, || {
                        format!(
                            "{:?}",
                            all.iter().map(|clip| clip.start).collect::<Vec<_>>()
                        )
                    })
                })
            },
        ),
        check("split a sound", "au-edit", 10, |app, vars| {
            fresh(app, &vars.tone)?;
            let editor = app.global::<Editor>();
            editor.invoke_shortcut("deselect".into());
            editor.invoke_seek(1.5);
            editor.invoke_split();
            expect(|studio, _| {
                let found = count(studio)?;
                ensure(found == 2, || format!("{found} clips"))
            })
        }),
        check("remove the pauses", "cc-filler", 60, |app, vars| {
            let id = fresh(app, &vars.tone)?;
            menu(app, &id, "remove-pauses");
            expect(|studio, _| {
                let length: f64 = clips(studio)?.iter().map(|clip| clip.duration).sum();
                ensure(length > 1.0 && length < 2.6, || {
                    format!("{length:.2}s of 3s are left")
                })
            })
        }),
        check("replace a clip's file", "media-replace", 30, |app, vars| {
            let id = fresh(app, &vars.red)?;
            queue_open(&[&vars.file("blue.png")]);
            menu(app, &id, "replace");
            expect(|studio, _| {
                let blue = render(studio, 1.0)?.share(bluish);
                ensure(blue > 0.9, || format!("{blue:.2} blue"))
            })
        }),
        // ── out to files ──
        check("set up a short film", "", 15, |app, vars| {
            short_film(app, vars)?;
            expect(|studio, _| {
                let all = clips(studio)?;
                ensure(all.len() == 3, || format!("{} clips", all.len()))?;
                let red = render(studio, 0.7)?.share(reddish);
                let blue = render(studio, 2.2)?.share(bluish);
                ensure(red > 0.9 && blue > 0.9, || {
                    format!("{red:.2} red, then {blue:.2} blue")
                })
            })
        }),
        check("set a cover", "ex-cover", 30, |app, vars| {
            short_film(app, vars)?;
            app.global::<Editor>().invoke_seek(0.7);
            app.global::<Editor>().invoke_set_cover();
            expect(|studio, _| {
                let session = studio.session.as_ref().ok_or("no project is open")?;
                let path = concat_host::media::cover_path(session.path());
                let picture = image::open(&path)
                    .map_err(|error| format!("{}: {error}", path.display()))?
                    .to_rgb8();
                let pixel = picture
                    .get_pixel(picture.width() / 2, picture.height() / 2)
                    .0;
                ensure(reddish(pixel), || format!("the cover is {pixel:?}"))
            })
        }),
        check("cancel an export", "ex-progress", 60, |app, vars| {
            short_film(app, vars)?;
            export(app, &vars.out, "check-cancel", false, false)?;
            ensure(with(|studio| studio.host.exporter.is_busy())?, || {
                "the export did not start".to_owned()
            })?;
            app.invoke_export_cancel();
            app.invoke_export_closed();
            expect(|studio, vars| {
                ensure(!studio.host.exporter.is_busy(), || {
                    "the export is still running".to_owned()
                })?;
                let file = vars.file("exports").join("check-cancel.mp4");
                ensure(
                    studio.export.phase == ExportPhase::Idle && !file.exists(),
                    || "final: the export was written all the same".to_owned(),
                )
            })
        }),
        check("export a video", "ex-codec ex-hw-all", 180, |app, vars| {
            short_film(app, vars)?;
            export(app, &vars.out, "check-video", false, false)?;
            expect(|studio, vars| {
                let path = written(studio, vars, "check-video.mp4")?;
                let probed = concat_host::media::probe(&path.to_string_lossy())?;
                let length = probed.duration.unwrap_or(0.0);
                let size = probed.video.as_ref().map(|v| (v.width, v.height));
                ensure(size == Some((640, 360)) && length > 2.8, || {
                    format!("final: {size:?}, {length:.2}s")
                })?;
                ensure(probed.audio.is_some(), || {
                    "final: it has no sound".to_owned()
                })
            })
        }),
    ];
    // A phone hands a finished export to its gallery; the notice comes once
    // it is there.
    if cfg!(target_os = "ios") {
        all.push(check(
            "the video reaches Photos",
            "ex-share",
            180,
            |app, vars| {
                short_film(app, vars)?;
                export(app, &vars.out, "check-photos", false, false)?;
                expect(|studio, vars| {
                    written(studio, vars, "check-photos.mp4")?;
                    ensure(
                        studio.toast.message == t("export.exportFinished") && !studio.toast.failed,
                        || format!("the notice is {:?}", studio.toast.message),
                    )
                })
            },
        ));
    }
    all.extend([
        check("a screenshot of the export sheet", "", 20, |app, _| {
            app.invoke_export_clicked();
            shot("export")
        })
        .needs(Need::Project),
        check("export a GIF", "ex-still-audio", 180, |app, vars| {
            short_film(app, vars)?;
            export(app, &vars.out, "check-gif", false, true)?;
            expect(|studio, vars| {
                let path = written(studio, vars, "check-gif.gif")?;
                let bytes = std::fs::read(path).map_err(|error| error.to_string())?;
                ensure(bytes.starts_with(b"GIF8"), || "final: not a GIF".to_owned())
            })
        }),
        check(
            "export the sound alone",
            "ex-still-audio au-extract",
            120,
            |app, vars| {
                short_film(app, vars)?;
                export(app, &vars.out, "check-sound", true, false)?;
                expect(|studio, vars| {
                    let path = written(studio, vars, "check-sound.m4a")?;
                    let probed = concat_host::media::probe(&path.to_string_lossy())?;
                    ensure(probed.audio.is_some() && probed.video.is_none(), || {
                        "final: not a sound file".to_owned()
                    })
                })
            },
        ),
        check(
            "a photo exports as a picture",
            "ux-photo ex-still-audio",
            120,
            |app, vars| {
                app.invoke_export_closed();
                fresh(app, &vars.card)?;
                let folder = vars.file("exports");
                let _ = std::fs::remove_file(folder.join("check-still.png"));
                app.invoke_export_clicked();
                let offered = with(|studio| {
                    studio.export.folder = folder.to_string_lossy().into_owned();
                    studio.export.still
                })?;
                ensure(offered, || {
                    "Picture was not switched on by itself".to_owned()
                })?;
                app.invoke_export_name_edited("check-still".into());
                app.invoke_export_sound_only_changed(false);
                app.invoke_export_gif_changed(false);
                app.invoke_export_start();
                expect(|studio, _| {
                    if studio.export.phase == ExportPhase::Failed {
                        return Err(format!("final: {}", studio.export.message));
                    }
                    if studio.export.phase == ExportPhase::Idle && !studio.host.exporter.is_busy() {
                        return Err(format!(
                            "final: no export started {:?}",
                            studio.toast.message
                        ));
                    }
                    ensure(studio.export.phase == ExportPhase::Done, || {
                        "the export is still running".to_owned()
                    })?;
                    let picture = image::open(&studio.export.written)
                        .map_err(|error| format!("final: {}: {error}", studio.export.written))?;
                    let size = (picture.width(), picture.height());
                    ensure(size == (640, 360), || format!("final: {size:?}"))
                })
            },
        ),
        check("import the exported video", "", 30, |app, vars| {
            let video = vars.file("exports").join(VIDEO);
            ensure(video.is_file(), || {
                "blocked: no video was exported".to_owned()
            })?;
            import(app, &[video]);
            expect(|studio, vars| {
                vars.video = media_id(studio, VIDEO)?;
                row(studio, &vars.video)
                    .map(|_| ())
                    .map_err(|why| format!("final: {why}"))
            })
        }),
        check(
            "mark a stretch and place it",
            "media-preview-trim",
            15,
            |app, vars| {
                let editor = app.global::<Editor>();
                editor.invoke_tab_added();
                editor.invoke_seek(0.0);
                let row = with(|studio| row(studio, &vars.video))??;
                editor.invoke_media_preview(row);
                let source = app.global::<SourcePreview>();
                source.invoke_seek(1.0);
                source.invoke_mark(false);
                source.invoke_seek(2.0);
                source.invoke_mark(true);
                source.invoke_place();
                expect(|studio, vars| {
                    let placed = clips(studio)?
                        .into_iter()
                        .find(|clip| clip.media_id == vars.video)
                        .ok_or("nothing was placed")?;
                    ensure(
                        (placed.source_start - 1.0).abs() < 0.2
                            && (placed.duration - 1.0).abs() < 0.2,
                        || format!("{:.2}s from {:.2}s", placed.duration, placed.source_start),
                    )
                })
            },
        )
        .needs(Need::Video),
        check("split at the scene change", "ai-scenes", 90, |app, vars| {
            let id = fresh(app, &vars.video)?;
            menu(app, &id, "scenes");
            expect(|studio, vars| {
                let pictures = clips(studio)?
                    .iter()
                    .filter(|clip| clip.kind == ClipKind::Video && clip.media_id == vars.video)
                    .count();
                ensure(pictures >= 2, || format!("{pictures} piece"))
            })
        })
        .needs(Need::Video),
        check("detach the sound", "au-extract", 15, |app, vars| {
            let id = fresh(app, &vars.video)?;
            menu(app, &id, "detach");
            expect(|studio, _| only_of(studio, ClipKind::Audio).map(|_| ()))
        })
        .needs(Need::Video),
        check("freeze a frame", "sp-freeze", 30, |app, vars| {
            let id = fresh(app, &vars.video)?;
            let editor = app.global::<Editor>();
            editor.invoke_seek(0.7);
            pick(app, &id);
            editor.invoke_shortcut("freeze".into());
            expect(|studio, _| only_of(studio, ClipKind::Image).map(|_| ()))
        })
        .needs(Need::Video),
        check("double speed", "sp-constant", 10, |app, vars| {
            let id = fresh(app, &vars.video)?;
            vars.number = with(|studio| clip(studio, &id))??.duration;
            pick(app, &id);
            set(app, ClipField::Speed, 2.0);
            expect(move |studio, vars| {
                let now = clip(studio, &id)?.duration;
                ensure((now * 2.0 - vars.number).abs() < 0.2, || {
                    format!("{:.2}s became {now:.2}s", vars.number)
                })
            })
        })
        .needs(Need::Video),
        check("a speed curve", "sp-curve-preset", 10, |app, vars| {
            let id = fresh(app, &vars.video)?;
            pick(app, &id);
            app.global::<SpeedRamp>().invoke_preset_chosen(1);
            app.global::<Editor>().invoke_clip_commit();
            expect(move |studio, _| {
                ensure(clip(studio, &id)?.speed_curve.is_some(), || {
                    "the clip has no curve".to_owned()
                })
            })
        })
        .needs(Need::Video),
        check(
            "points on the speed curve",
            "sp-curve-custom",
            15,
            |app, vars| {
                let id = fresh(app, &vars.video)?;
                pick(app, &id);
                let ramp = app.global::<SpeedRamp>();
                let editor = app.global::<Editor>();
                ramp.invoke_curve(true);
                editor.invoke_clip_commit();
                // A point of its own, four times as fast, in the middle.
                ramp.invoke_point(-1, 0.5, 0.75);
                editor.invoke_clip_commit();
                ramp.invoke_smoothness(false);
                editor.invoke_clip_commit();
                expect(move |studio, _| {
                    let curve = clip(studio, &id)?.speed_curve.ok_or("no curve")?;
                    ensure(
                        curve.len() == 3
                            && (curve[1].speed - 4.0).abs() < 0.1
                            && curve.iter().all(|point| point.slope.is_none()),
                        || format!("the curve is {curve:?}"),
                    )
                })
            },
        )
        .needs(Need::Video),
        check("a colour match", "cl-match", 60, |app, vars| {
            let id = fresh(app, &vars.video)?;
            let editor = app.global::<Editor>();
            // The film is red, then blue: cut it where it turns.
            pick(app, &id);
            editor.invoke_seek(1.5);
            editor.invoke_split();
            let second = with(|studio| clips(studio))??
                .into_iter()
                .find(|clip| clip.id != id)
                .ok_or("the clip was not split")?
                .id;
            menu(app, &second, "colour-match");
            expect(move |studio, _| {
                let now = clip(studio, &second)?;
                let moved = now
                    .video_effects
                    .iter()
                    .find(|link| link.id == "concat.adjust")
                    .is_some_and(|link| {
                        let off = |key: &str, rest: f64| {
                            link.params
                                .get(key)
                                .is_some_and(|value| (value - rest).abs() > 1.0)
                        };
                        off("temperature", 6500.0) || off("brightness", 0.0)
                    });
                ensure(moved, || "the clip was not graded to match".to_owned())
            })
        })
        .needs(Need::Video),
        check(
            "beats, and a velocity edit on them",
            "au-beats sp-velocity",
            60,
            |app, vars| {
                let video = fresh(app, &vars.video)?;
                // The clicks under the video, on their own lane.
                place(app, &vars.clicks, 0.0)?;
                let music = with(|studio| clips(studio))??
                    .into_iter()
                    .find(|clip| clip.media_id == vars.clicks)
                    .ok_or("the clicks did not arrive")?
                    .id;
                menu(app, &music, "detect-beats");
                expect(move |studio, _| {
                    let beats = clip(studio, &music)?
                        .beat_markers()
                        .iter()
                        .filter(|beat| beat.primary)
                        .count();
                    ensure(beats >= 6, || format!("{beats} beats heard"))?;
                    studio.velocity_on_beats(&video);
                    ensure(clip(studio, &video)?.speed_curve.is_some(), || {
                        "final: no ramp to the beat".to_owned()
                    })
                })
            },
        )
        .needs(Need::Video),
        check(
            "cutting to another angle",
            "tl-multicam",
            30,
            |app, vars| {
                let first = fresh(app, &vars.video)?;
                place(app, &vars.video, 0.5)?;
                let second = with(|studio| clips(studio))??
                    .into_iter()
                    .find(|clip| clip.id != first)
                    .ok_or("the second angle did not arrive")?
                    .id;
                app.global::<Editor>().invoke_seek(1.5);
                menu(app, &second, "cut-to-angle");
                expect(|studio, _| {
                    let all = clips(studio)?;
                    let off = all.iter().filter(|clip| clip.disabled).count();
                    ensure(all.len() == 4 && off > 0, || {
                        format!("{} clips, {off} of them off", all.len())
                    })
                })
            },
        )
        .needs(Need::Video),
        check("reverse", "sp-reverse", 120, |app, vars| {
            let id = fresh(app, &vars.video)?;
            // The tray's and the phone's button: the clip's own menu has none.
            pick(app, &id);
            app.global::<Editor>().invoke_shortcut("reverse".into());
            expect(move |studio, vars| {
                let now = clip(studio, &id)?;
                ensure(now.media_id != vars.video, || {
                    "the clip still plays the file as it was".to_owned()
                })?;
                // Blue was last, so it now comes first.
                let blue = render(studio, 0.4)?.share(bluish);
                ensure(blue > 0.9, || format!("{blue:.2} blue at the start"))
            })
        })
        .needs(Need::Video),
        check("deflicker", "ai-relight", 120, |app, vars| {
            let id = fresh(app, &vars.video)?;
            menu(app, &id, "deflicker");
            expect(move |studio, vars| {
                ensure(clip(studio, &id)?.media_id != vars.video, || {
                    "the clip still plays the file as it was".to_owned()
                })
            })
        })
        .needs(Need::Video),
        check("captions from an SRT file", "cc-srt", 20, |app, vars| {
            app.global::<Editor>().invoke_tab_added();
            queue_open(&[&vars.file("cues.srt")]);
            app.invoke_captions_import_srt();
            expect(|studio, _| {
                let words: Vec<String> = clips(studio)?
                    .into_iter()
                    .filter_map(|clip| clip.text.map(|text| text.content))
                    .collect();
                ensure(
                    words == ["Hello from the script", "Second line"]
                        || words == ["Second line", "Hello from the script"],
                    || format!("{words:?}"),
                )
            })
        })
        .needs(Need::Project),
        check("captions to an SRT file", "cc-srt", 20, |app, vars| {
            // A desktop asks where. An iPhone asks nothing: it keeps the
            // file in Documents/Exports, which Files shows, and says so.
            let ios = cfg!(target_os = "ios");
            let target = vars.file("out.srt");
            let kept = PathBuf::from(crate::studio::home_folder("Documents/Exports"));
            let had = if ios { srt_files(&kept) } else { Vec::new() };
            if !ios {
                let _ = std::fs::remove_file(&target);
                queue_save(&target);
            }
            app.invoke_captions_export_srt();
            expect(move |studio, _| {
                let files = if ios {
                    let mut new = srt_files(&kept);
                    new.retain(|path| !had.contains(path));
                    new
                } else {
                    vec![target.clone()]
                };
                let found = files
                    .iter()
                    .filter_map(|path| std::fs::read_to_string(path).ok())
                    .any(|text| text.contains("Hello from the script"));
                ensure(found, || "no SRT file holds the words".to_owned())?;
                let told = !studio.toast.failed && studio.toast.message.contains("Exports");
                ensure(!ios || told, || {
                    format!("the notice is {:?}", studio.toast.message)
                })
            })
        })
        .needs(Need::Captions),
        check("one look on every caption", "cc-style", 10, |app, _| {
            let looks = |studio: &Studio| -> Result<String, String> {
                Ok(clips(studio)?
                    .into_iter()
                    .filter_map(|clip| clip.text)
                    .map(|text| format!("{text:?}"))
                    .collect())
            };
            let before = with(|studio| looks(studio))??;
            // The first template may be the look they already wear.
            for index in 0..4 {
                app.invoke_captions_template_changed(index);
                app.invoke_captions_apply_template();
                if with(|studio| looks(studio))?? != before {
                    return expect(|_, _| Ok(()));
                }
            }
            Err("no template changed a caption".to_owned())
        })
        .needs(Need::Captions),
        check(
            "karaoke cuts a caption into its words",
            "cc-karaoke",
            10,
            |app, vars| {
                let id = with(|studio| clips(studio))??
                    .into_iter()
                    .find(|clip| {
                        clip.text
                            .as_ref()
                            .is_some_and(|text| text.content == "Hello from the script")
                    })
                    .map(|clip| clip.id)
                    .ok_or("the first caption is gone")?;
                vars.count = with(|studio| count(studio))??;
                menu(app, &id, "karaoke");
                expect(|studio, vars| {
                    let now = count(studio)?;
                    ensure(now >= vars.count + 3, || {
                        format!("{now} clips, {} before", vars.count)
                    })
                })
            },
        )
        .needs(Need::Captions),
        check("Ctrl+Z from a keyboard", "ux-shortcuts", 10, |app, vars| {
            fresh(app, &vars.red)?;
            let editor = app.global::<Editor>();
            editor.invoke_shortcut("deselect".into());
            editor.invoke_seek(1.0);
            editor.invoke_split();
            let split = with(|studio| count(studio))??;
            ensure(split == 2, || format!("{split} clips after the split"))?;
            let taken = editor.invoke_key_chord("z".into(), false, false, true, false, false);
            ensure(taken, || "the chord was not taken".to_owned())?;
            expect(|studio, _| {
                let now = count(studio)?;
                ensure(now == 1, || format!("{now} clips"))
            })
        }),
        check(
            "a built-in template over a video",
            "as-templates tp-gallery",
            60,
            |app, vars| {
                let template = concat_effects::templates_capcut::builtin_templates()
                    .first()
                    .map(|template| template.id.clone())
                    .ok_or("there are no built-in templates")?;
                vars.project = with(|studio| {
                    studio
                        .session
                        .as_ref()
                        .map(|session| session.path().to_owned())
                })?
                .ok_or("no project is open")?;
                let video = vars.file("exports").join(VIDEO);
                ensure(video.is_file(), || {
                    "blocked: no video was exported".to_owned()
                })?;
                app.global::<Editor>().invoke_shortcut("deselect".into());
                queue_open(&[&video]);
                app.global::<Editor>()
                    .invoke_library_use_template(format!("builtin:{template}").into());
                expect(|studio, vars| {
                    let path = studio
                        .session
                        .as_ref()
                        .map(|session| session.path().to_owned())
                        .ok_or("no project is open")?;
                    ensure(path != vars.project && count(studio)? > 0, || {
                        "no new project of the template".to_owned()
                    })
                })
            },
        ),
        check("save as a template", "tp-save", 20, |app, vars| {
            let had: Vec<String> = with(|studio| {
                studio
                    .templates
                    .iter()
                    .map(|(info, _)| info.path.clone())
                    .collect()
            })?;
            vars.template.clear();
            app.global::<Editor>().invoke_library_save_template();
            expect(move |studio, vars| {
                vars.template = studio
                    .templates
                    .iter()
                    .map(|(info, _)| info.path.clone())
                    .find(|path| !had.contains(path))
                    .ok_or("no new template on the shelf")?;
                Ok(())
            })
        })
        .needs(Need::Project),
        check("delete that template", "", 10, |app, vars| {
            ensure(!vars.template.is_empty(), || {
                "blocked: no template was saved".to_owned()
            })?;
            app.global::<Editor>()
                .invoke_library_delete_template(vars.template.as_str().into());
            expect(|studio, vars| {
                ensure(
                    studio
                        .templates
                        .iter()
                        .all(|(info, _)| info.path != vars.template),
                    || "it is still there".to_owned(),
                )
            })
        })
        .needs(Need::Nothing),
        check("close the project", "", 20, |app, vars| {
            let (path, clips) = with(|studio| {
                Ok::<_, String>((
                    studio
                        .session
                        .as_ref()
                        .map(|session| session.path().to_owned())
                        .ok_or("no project is open")?,
                    count(studio)?,
                ))
            })??;
            vars.project = path;
            vars.count = clips;
            app.invoke_app_menu_selected("close-project".into());
            expect(|studio, _| {
                ensure(studio.session.is_none() && studio.on_start, || {
                    "the project is still open".to_owned()
                })
            })
        })
        .needs(Need::Project),
        check("a screenshot of the launch screen", "", 20, |_, _| {
            shot("launch")
        })
        .needs(Need::Nothing),
        check(
            "reopen it from the recents",
            "proj-list",
            30,
            |app, vars| {
                ensure(with(|studio| studio.session.is_none())?, || {
                    "blocked: the project was not closed".to_owned()
                })?;
                app.invoke_start_open_recent(vars.project.as_str().into());
                expect(|studio, vars| {
                    let now = count(studio)?;
                    ensure(now == vars.count, || {
                        format!("{now} clips, {} before", vars.count)
                    })
                })
            },
        )
        .needs(Need::Nothing),
    ]);
    all
}

/// The subtitle files in `folder`; none when there is no such folder.
fn srt_files(folder: &Path) -> Vec<PathBuf> {
    let Ok(entries) = std::fs::read_dir(folder) else {
        return Vec::new();
    };
    entries
        .flatten()
        .map(|entry| entry.path())
        .filter(|path| path.extension().is_some_and(|ext| ext == "srt"))
        .collect()
}

/// The first of the pack's sounds in one category of the Audio page, added
/// as its Add button does.
fn add_sound(app: &App, category: i32) -> Result<Expect, String> {
    let sounds = app.global::<Sounds>();
    sounds.invoke_concat_category_changed(category);
    let first = sounds
        .get_concat()
        .row_data(0)
        .ok_or("skip: no pack sounds here")?;
    let had = with(|studio| count(studio))??;
    sounds.invoke_add(first.id);
    expect(move |studio, _| {
        let now = count(studio)?;
        let audio = clips(studio)?
            .iter()
            .filter(|clip| clip.kind == ClipKind::Audio)
            .count();
        ensure(now == had + 1 && audio > 0, || {
            format!("{now} clips, {had} before")
        })
    })
}

/// Holds still long enough for whoever is watching the output to photograph
/// the screen.
fn shot(name: &'static str) -> Result<Expect, String> {
    log::info!("exercise: shot {name}");
    let until = Instant::now() + Duration::from_secs(5);
    expect(move |_, _| ensure(Instant::now() >= until, || "holding".to_owned()))
}

// ── running it ──

/// The check in hand: waiting for what it needs, or for what it did.
struct Job {
    check: Check,
    expect: Expect,
    until: Instant,
    preparing: bool,
}

struct Running {
    left: VecDeque<Check>,
    now: Option<Job>,
    vars: Vars,
    lines: Vec<String>,
    passed: usize,
    failed: usize,
    skipped: usize,
}

impl Running {
    fn say(&mut self, line: String) {
        log::info!("exercise: {line}");
        self.lines.push(line);
        // Written as it goes: a check that takes the app down leaves the
        // ones before it.
        let _ = std::fs::write(self.vars.file("results.txt"), self.lines.join("\n") + "\n");
    }

    fn settle(&mut self, check: &Check, outcome: Result<(), String>) {
        let ids = if check.ids.is_empty() {
            String::new()
        } else {
            format!(" [{}]", check.ids)
        };
        let Err(why) = outcome else {
            self.passed += 1;
            self.say(format!("ok   {}{ids}", check.name));
            return;
        };
        // "blocked" is a check whose needs another's failure left unmet.
        if why.starts_with("skip: ") || why.starts_with("blocked: ") {
            let reason = why.strip_prefix("skip: ").unwrap_or(&why);
            self.skipped += 1;
            self.say(format!("skip {}{ids}: {reason}", check.name));
            return;
        }
        self.failed += 1;
        let why = why.strip_prefix("final: ").unwrap_or(&why);
        let notice = with(|studio| {
            if studio.toast.failed {
                format!(" (notice: {})", studio.toast.message)
            } else {
                String::new()
            }
        })
        .unwrap_or_default();
        self.say(format!("FAIL {}{ids}: {why}{notice}", check.name));
    }

    /// One turn: asks the check in hand whether it is done, or starts the
    /// next. True when there is nothing left.
    fn turn(&mut self, app: &App) -> bool {
        if let Some(mut job) = self.now.take() {
            let vars = &mut self.vars;
            match with(|studio| (job.expect)(studio, vars)).and_then(|outcome| outcome) {
                Ok(()) if job.preparing => self.begin(app, job.check),
                Ok(()) => self.settle(&job.check, Ok(())),
                Err(why)
                    if why.starts_with("final: ")
                        || why.starts_with("skip: ")
                        || Instant::now() >= job.until =>
                {
                    let why = if job.preparing {
                        format!("blocked: {why}")
                    } else {
                        why
                    };
                    self.settle(&job.check, Err(why));
                }
                Err(_) => self.now = Some(job),
            }
            return false;
        }
        let Some(check) = self.left.pop_front() else {
            return true;
        };
        log::info!("exercise: .... {}", check.name);
        reset(app);
        self.begin(app, check);
        false
    }

    /// Makes what `check` needs, then has it act.
    fn begin(&mut self, app: &App, check: Check) {
        // Nothing of the studio is borrowed here: the callbacks borrow it.
        let (outcome, preparing) = match prepare(check.need, app, &mut self.vars) {
            Ok(Some(expect)) => (Ok(expect), true),
            Ok(None) => ((check.act)(app, &mut self.vars), false),
            Err(why) => (Err(format!("blocked: {why}")), false),
        };
        match outcome {
            Ok(expect) => {
                let seconds = if preparing { 20 } else { check.seconds };
                self.now = Some(Job {
                    check,
                    expect,
                    until: Instant::now() + Duration::from_secs(seconds),
                    preparing,
                });
            }
            Err(why) => self.settle(&check, Err(why)),
        }
    }
}

/// Starts the script on the window `app`, writing its material and results
/// into `out`. The timer returned has to be kept for the script to run.
pub(crate) fn start(app: &App, out: &Path) -> slint::Timer {
    let out = std::path::absolute(out).unwrap_or_else(|_| out.to_path_buf());
    if let Err(error) = material(&out) {
        log::error!("exercise: could not make its material: {error}");
        crate::leave(1);
    }
    if let Ok(mut script) = SCRIPT.lock() {
        *script = Some(Script {
            open: VecDeque::new(),
            save: VecDeque::new(),
        });
    }
    let mut running = Running {
        left: checks().into(),
        now: None,
        vars: Vars {
            out,
            ..Vars::default()
        },
        lines: Vec::new(),
        passed: 0,
        failed: 0,
        skipped: 0,
    };
    let app = app.as_weak();
    let mut wait = 20;
    let timer = slint::Timer::default();
    timer.start(
        slint::TimerMode::Repeated,
        Duration::from_millis(100),
        move || {
            // Two seconds for the window to come up.
            if wait > 0 {
                wait -= 1;
                return;
            }
            let Some(app) = app.upgrade() else {
                return;
            };
            if running.turn(&app) {
                let tally = format!(
                    "done: {} passed, {} failed, {} skipped",
                    running.passed, running.failed, running.skipped
                );
                running.say(tally);
                crate::leave(i32::from(running.failed > 0));
            }
        },
    );
    timer
}
