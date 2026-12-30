// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah and Concat contributors

//! The source preview: a file from the library seen and heard on its own,
//! before it is anywhere near the timeline (#197).
//!
//! A click on a video or a still in the bin shows it on the monitor,
//! paused at its start, with a chip that names it; Play and Space play it,
//! the monitor's timecode moves through it. A click on a sound plays it at
//! once, with a line moving across its card; a second click pauses it.
//! The timeline is not touched: the monitor and the speakers are lent a
//! scratch copy of the project holding the one clip, and given back the
//! moment the person clicks the timeline or the chip's cross.

use std::sync::Arc;

use concat_project::Command;
use concat_project::commands::{self, IdMint};
use concat_project::model::{MediaKind, Project};

use crate::studio::Studio;
use crate::ui::SourcePreview;
use slint::{ComponentHandle, SharedString};

/// The file lent to the monitor and the speakers.
pub struct Source {
    pub media_id: String,
    pub name: String,
    pub kind: MediaKind,
    /// The bin's row for the file, for its card to show the playing line;
    /// -1 for a sound from the Audio page.
    pub row: i32,
    /// The Audio page's card for the file, or empty for one in the bin.
    pub card: String,
    /// The scratch project flattened, as the monitor draws it.
    pub clips: Arc<Vec<concat_export::ExportClip>>,
    pub duration: f64,
    pub time: f64,
    pub playing: bool,
    /// Follows the speakers' clock while it plays.
    timer: slint::Timer,
    /// The stretch marked for placing: the whole file until it is marked.
    pub mark_in: f64,
    pub mark_out: f64,
}

/// The least a marked stretch may be, in seconds.
const MIN_MARKED: f64 = 0.1;

/// The marks after one of them is set at `time`, in a file `duration` long:
/// `out` sets the end, otherwise the start. A mark set past the other one
/// lets the other go back to its end of the file.
fn marked(marks: (f64, f64), time: f64, duration: f64, out: bool) -> (f64, f64) {
    let (mut from, mut to) = marks;
    if out {
        to = time.clamp(MIN_MARKED.min(duration), duration);
        if from > to - MIN_MARKED {
            from = 0.0;
        }
    } else {
        from = time.clamp(0.0, (duration - MIN_MARKED).max(0.0));
        if to < from + MIN_MARKED {
            to = duration;
        }
    }
    (from, to)
}

/// A mark as minutes, seconds and tenths.
fn mark_time(seconds: f64) -> String {
    let tenths = (seconds.max(0.0) * 10.0).round() as u64;
    format!(
        "{}:{:02}.{}",
        tenths / 600,
        (tenths / 10) % 60,
        tenths % 10
    )
}

/// The project as it is, with its active timeline holding only `media_id`
/// from zero: what the source preview draws and plays.
fn scratch(project: &Project, media_id: &str) -> Option<Project> {
    let mut scratch = project.clone();
    let timeline = scratch.active_mut();
    timeline.clips.clear();
    let track_id = timeline.tracks.first()?.id.clone();
    commands::apply(
        &mut scratch,
        &mut IdMint::default(),
        Command::AddClip {
            media_id: media_id.to_owned(),
            track_id,
            start: 0.0,
            ripple: false,
        },
    )
    .ok()?;
    Some(scratch)
}

impl Studio {
    /// A card was clicked. A sound plays, or pauses when it is the one
    /// playing; a picture goes on the monitor, paused at its start.
    pub fn preview_media(&mut self, media_id: &str, row: i32) {
        if let Some(source) = self.source.as_ref()
            && source.media_id == media_id
            && source.card.is_empty()
        {
            if source.kind == MediaKind::Audio {
                self.source_toggle();
            }
            return;
        }
        let Some(media) = self.project().media_by_id(media_id).cloned() else {
            return;
        };
        let Some(project_dir) = self
            .session
            .as_ref()
            .map(|session| std::path::PathBuf::from(session.path()))
        else {
            return;
        };
        let Some(scratch) = scratch(self.project(), media_id) else {
            return;
        };
        // The timeline stops: the speakers and the monitor are the
        // source's now.
        self.pause();
        if let Some(old) = self.source.take() {
            old.timer.stop();
        }
        let clips = Arc::new(concat_export::flatten::flatten_timeline_in(
            &scratch,
            None,
            Some(&project_dir),
        ));
        let duration = scratch
            .active()
            .clips
            .first()
            .map_or(0.0, |clip| clip.duration);
        self.host
            .playback
            .set_clips(project_dir, crate::studio::audio_specs(&clips));
        self.host.playback.seek(0.0);
        self.source = Some(Source {
            media_id: media_id.to_owned(),
            name: media.name.clone(),
            kind: media.kind,
            row,
            card: String::new(),
            clips,
            duration,
            time: 0.0,
            playing: false,
            timer: slint::Timer::default(),
            mark_in: 0.0,
            mark_out: duration,
        });
        if media.kind == MediaKind::Audio {
            self.source_toggle();
        }
        self.request_preview();
    }

    /// A card on the Audio page was clicked: its sound plays through the
    /// speakers as a sound from the bin does, without being in the bin, or
    /// pauses when it is the one playing. `card` names it for its card's
    /// playing line.
    pub fn preview_file(&mut self, card: &str, name: &str, path: &std::path::Path) {
        if let Some(source) = self.source.as_ref()
            && source.card == card
        {
            self.source_toggle();
            return;
        }
        let Some(project_dir) = self
            .session
            .as_ref()
            .map(|session| std::path::PathBuf::from(session.path()))
        else {
            return;
        };
        let summary = match concat_host::media::probe(&path.to_string_lossy()) {
            Ok(summary) => summary,
            Err(error) => {
                self.notify(&crate::host::probe_error(&error), true);
                return;
            }
        };
        // The scratch project with the file in its bin, under an id no
        // real item has, and the one clip cut from it.
        let mut scratch = self.project().clone();
        scratch.media.retain(|item| item.path != summary.path);
        let mut mint = IdMint::default();
        mint.adopt_project(&scratch);
        let Ok(Some(media_id)) = commands::apply(
            &mut scratch,
            &mut mint,
            Command::AddMedia {
                item: summary.to_new_media(),
            },
        )
        .map(|outcome| outcome.created_id) else {
            return;
        };
        let Some(scratch) = self::scratch(&scratch, &media_id) else {
            return;
        };
        self.pause();
        if let Some(old) = self.source.take() {
            old.timer.stop();
        }
        let clips = Arc::new(concat_export::flatten::flatten_timeline_in(
            &scratch,
            None,
            Some(&project_dir),
        ));
        let duration = scratch
            .active()
            .clips
            .first()
            .map_or(0.0, |clip| clip.duration);
        self.host
            .playback
            .set_clips(project_dir, crate::studio::audio_specs(&clips));
        self.host.playback.seek(0.0);
        self.source = Some(Source {
            media_id,
            name: name.to_owned(),
            kind: MediaKind::Audio,
            row: -1,
            card: card.to_owned(),
            clips,
            duration,
            time: 0.0,
            playing: false,
            timer: slint::Timer::default(),
            mark_in: 0.0,
            mark_out: duration,
        });
        self.source_toggle();
        self.request_preview();
    }

    /// Back to the timeline: its picture on the monitor, its sound in the
    /// speakers, the transport where the playhead was.
    pub fn close_source(&mut self) {
        let Some(source) = self.source.take() else {
            return;
        };
        source.timer.stop();
        self.host.playback.pause();
        self.sync_audio();
        self.host.playback.seek(f64::from(self.playhead));
        self.request_preview();
    }

    /// Play or pause the source, from where it stands; from its start
    /// again once it has played to the end.
    pub fn source_toggle(&mut self) {
        let Some(source) = self.source.as_mut() else {
            return;
        };
        if source.playing {
            source.playing = false;
            source.timer.stop();
            self.host.playback.pause();
            return;
        }
        if source.time >= source.duration - 1e-3 {
            source.time = 0.0;
        }
        source.playing = true;
        self.host.playback.play(source.time);
        source.timer.start(
            slint::TimerMode::Repeated,
            std::time::Duration::from_millis(16),
            || {
                crate::host::Shell::with(|shell, app| {
                    let mut studio = shell.studio.borrow_mut();
                    let position = studio.host.playback.position_now();
                    let Some(source) = studio.source.as_mut() else {
                        return;
                    };
                    source.time = position.min(source.duration);
                    let ended = source.time >= source.duration;
                    if ended {
                        source.playing = false;
                        source.timer.stop();
                    }
                    if ended {
                        studio.host.playback.pause();
                    }
                    studio.request_preview();
                    studio.publish_source(&app);
                });
            },
        );
        self.wake_meters();
    }

    /// The monitor's timecode moved through the source.
    pub fn source_seek(&mut self, seconds: f64) {
        let Some(source) = self.source.as_mut() else {
            return;
        };
        source.time = seconds.clamp(0.0, source.duration);
        let time = source.time;
        if source.playing {
            self.host.playback.play(time);
        } else {
            self.host.playback.seek(time);
        }
        self.request_preview();
    }

    /// Set the start of the stretch to place, or its end with `out`, where
    /// the source stands.
    pub fn source_mark(&mut self, out: bool) {
        let Some(source) = self.source.as_mut() else {
            return;
        };
        (source.mark_in, source.mark_out) = marked(
            (source.mark_in, source.mark_out),
            source.time,
            source.duration,
            out,
        );
    }

    /// Place the marked stretch at the playhead, and give the monitor back
    /// to the timeline.
    pub fn source_place(&mut self) {
        let Some(source) = self.source.as_ref().filter(|source| source.card.is_empty()) else {
            return;
        };
        let (media_id, from, length) = (
            source.media_id.clone(),
            source.mark_in,
            source.mark_out - source.mark_in,
        );
        self.close_source();
        let start = f64::from(self.playhead.max(0.0));
        if let Some(id) = self.apply(Command::AddMediaRange {
            media_id,
            start,
            from,
            length,
        }) {
            self.select_clip(&id);
        }
    }

    /// What the window shows of the source: the chip, the card's line, the
    /// monitor's readout.
    pub fn publish_source(&self, app: &crate::ui::App) {
        let preview = app.global::<SourcePreview>();
        match self.source.as_ref() {
            Some(source) => {
                preview.set_open(true);
                preview.set_name(source.name.as_str().into());
                preview.set_row(source.row);
                preview.set_card(source.card.as_str().into());
                preview.set_time(source.time as f32);
                preview.set_duration(source.duration as f32);
                preview.set_playing(source.playing);
                // A still has no time to mark, and a card's sound is not in
                // the bin to be placed from.
                preview.set_trimmable(source.card.is_empty() && source.kind != MediaKind::Image);
                preview.set_marks(
                    format!(
                        "{} – {}",
                        mark_time(source.mark_in),
                        mark_time(source.mark_out)
                    )
                    .into(),
                );
                preview.set_progress(if source.duration > 0.0 {
                    (source.time / source.duration) as f32
                } else {
                    0.0
                });
            }
            None => {
                preview.set_open(false);
                preview.set_row(-1);
                preview.set_card(SharedString::new());
                preview.set_playing(false);
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn marks_stay_in_order_inside_the_file() {
        let whole = (0.0, 10.0);
        let cut = marked(whole, 3.0, 10.0, false);
        assert_eq!(cut, (3.0, 10.0));
        assert_eq!(marked(cut, 7.0, 10.0, true), (3.0, 7.0));
        // An end set before the start frees the start, and the other way.
        assert_eq!(marked((3.0, 7.0), 2.0, 10.0, true), (0.0, 2.0));
        assert_eq!(marked((3.0, 7.0), 8.0, 10.0, false), (8.0, 10.0));
        assert_eq!(mark_time(63.44), "1:03.4");
    }
}
