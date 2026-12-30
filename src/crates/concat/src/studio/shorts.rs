// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah and Concat contributors

//! Shorts from a long video: the clip is heard twice, once by the
//! transcriber for what is said and once for how loud it is, the liveliest
//! stretches that begin and end with a sentence are picked, and each is laid
//! on a vertical timeline of its own with its words on it. Nothing leaves
//! the machine, and the timeline that was open is left as it was.

use std::sync::Arc;

use concat_project::Command;
use concat_project::model::{ClipKind, Framing};
use concat_speech::silence;
use concat_speech::transcribe::{Segment, TranscribeRequest};

use super::Studio;
use crate::host::spawn_in_project;
use crate::i18n::{t, tf};
use crate::panes::settings::installed;

/// How many shorts one run makes at most.
const SHORTS: usize = 3;
/// How long a short runs, at least and at most, and what suits one best.
const SHORTEST: f64 = 15.0;
const LONGEST: f64 = 60.0;
const BEST: f64 = 35.0;

/// Whether what `segment` says ends a sentence.
fn ends_sentence(segment: &Segment) -> bool {
    segment
        .text
        .trim_end()
        .ends_with(['.', '?', '!', '…', '。', '？', '！'])
}

/// The stretches of a recording worth a short of their own: up to `count`
/// of them, none over another, in the order they come. `segments` is what
/// was said, `loudness` how loud each second was.
///
/// A stretch is scored by how much is said in it and how loud it is beside
/// the rest, with a little for each question or exclamation. It begins where
/// a sentence does and ends where one does; speech the transcriber gave no
/// punctuation to, and that never pauses, is cut at any line instead.
fn highlights(segments: &[Segment], loudness: &[f32], count: usize) -> Vec<(f64, f64)> {
    let said: Vec<&Segment> = segments
        .iter()
        .filter(|segment| !segment.text.trim().is_empty())
        .collect();
    let mean = |levels: &[f32]| -> f64 {
        levels.iter().map(|&level| f64::from(level)).sum::<f64>() / levels.len().max(1) as f64
    };
    let usual = mean(loudness).max(1e-6);
    let candidates = |strict: bool| -> Vec<(f64, f64, f64)> {
        let breaks = |at: usize| {
            !strict
                || at + 1 == said.len()
                || ends_sentence(said[at])
                || said[at + 1].start - said[at].end > 1.0
        };
        let mut found = Vec::new();
        for first in 0..said.len() {
            if first > 0 && !breaks(first - 1) {
                continue;
            }
            let start = said[first].start;
            let (mut words, mut marks) = (0usize, 0usize);
            for last in first..said.len() {
                let end = said[last].end;
                let length = end - start;
                if length > LONGEST {
                    break;
                }
                words += said[last].text.split_whitespace().count();
                marks += said[last].text.matches(['?', '!']).count();
                if length < SHORTEST || !breaks(last) {
                    continue;
                }
                let from = (start.max(0.0) as usize).min(loudness.len());
                let to = (end.ceil().max(0.0) as usize).clamp(from, loudness.len());
                let level = if from < to {
                    mean(&loudness[from..to]) / usual
                } else {
                    1.0
                };
                let score = words as f64 / length * level + 0.2 * marks as f64
                    - (length - BEST).abs() / 200.0;
                found.push((score, start, end));
            }
        }
        found
    };
    let mut found = candidates(true);
    if found.is_empty() {
        found = candidates(false);
    }
    found.sort_by(|a, b| b.0.total_cmp(&a.0).then(a.1.total_cmp(&b.1)));
    let mut picked: Vec<(f64, f64)> = Vec::new();
    for (_, start, end) in found {
        if picked.len() == count {
            break;
        }
        if picked.iter().all(|&(from, to)| end <= from || start >= to) {
            picked.push((start, end));
        }
    }
    picked.sort_by(|a, b| a.0.total_cmp(&b.0));
    picked
}

impl Studio {
    /// Makes shorts of clip `id`: see the module. The clip needs sound and a
    /// transcriber model, and must play straight.
    pub fn make_shorts(&mut self, id: &str) {
        self.flush_commit();
        let Some(clip) = self.clip(id).cloned() else {
            return;
        };
        if clip.kind != ClipKind::Video || !self.clip_has_sound(&clip) {
            self.notify(&t("transcript.needsSound"), true);
            return;
        }
        if clip.speed_curve.is_some()
            || clip.extra.get("reverse").and_then(|v| v.as_bool()) == Some(true)
        {
            self.notify(&t("transcript.steadyOnly"), true);
            return;
        }
        let window = clip.duration * clip.speed.max(0.0625);
        if window < SHORTEST * 2.0 {
            self.notify(&t("shorts.tooShort"), true);
            return;
        }
        let Some(path) = self
            .project()
            .media_by_id(&clip.media_id)
            .map(|media| media.path.clone())
        else {
            return;
        };
        let models = installed(&self.settings.transcribers);
        let Some(model_id) = models
            .iter()
            .find(|model| model.active)
            .or_else(|| models.first())
            .map(|model| model.id.clone())
        else {
            self.notify(&t("captions.downloadTranscriberModelFirst"), true);
            return;
        };
        let from = clip.source_start;
        let stream = clip.audio_stream;
        let media_id = clip.media_id.clone();
        let timeline_id = self.project().active_timeline_id.clone();
        let dirs = self.host.dirs.clone();
        let transcriber = Arc::clone(&self.host.transcriber);
        self.notify(&t("shorts.looking"), false);
        spawn_in_project(
            move || -> Result<(Vec<Segment>, Vec<(f64, f64)>), String> {
                let loudness = silence::loudness_per_second(&path, from, from + window, stream)?;
                let request = TranscribeRequest {
                    path,
                    audio_stream: stream,
                    source_start: from,
                    window,
                    model_id,
                    translate: false,
                };
                let segments = transcriber.transcribe(&dirs, &request, |_| {})?;
                let picked = highlights(&segments, &loudness, SHORTS);
                Ok((segments, picked))
            },
            move |studio, _, _, result| match result {
                Ok((segments, picked)) => {
                    // The words are the file's: still good if the clip was
                    // moved, not if the tab or the project was changed.
                    if studio.project().active_timeline_id != timeline_id {
                        studio.notify(&t("studio.clipChangedWhileFinding"), true);
                        return;
                    }
                    studio.lay_shorts(&media_id, from, &segments, &picked);
                }
                Err(error) => studio.notify(&error, true),
            },
        );
    }

    /// Each stretch of `picked`, in seconds from `from` into `media_id`'s
    /// file, on a vertical timeline of its own with its words: one step to
    /// undo.
    fn lay_shorts(
        &mut self,
        media_id: &str,
        from: f64,
        segments: &[Segment],
        picked: &[(f64, f64)],
    ) {
        if picked.is_empty() {
            self.notify(&t("shorts.nothingFound"), true);
            return;
        }
        let base = self.prefs.title_style.clone();
        let mut first = None;
        let mut made = 0usize;
        for &(start, end) in picked {
            let mut video = self.project().active().video;
            video.width = 1080;
            video.height = 1920;
            let Some(timeline_id) = self.apply_within("shorts", Command::AddTimeline) else {
                break;
            };
            made += 1;
            self.apply_within(
                "shorts",
                Command::SetTimelineVideo {
                    timeline_id: timeline_id.clone(),
                    video,
                },
            );
            self.apply_within(
                "shorts",
                Command::RenameTimeline {
                    timeline_id: timeline_id.clone(),
                    name: tf("shorts.name", &[&made]),
                },
            );
            first.get_or_insert(timeline_id);
            let clip = self.apply_within(
                "shorts",
                Command::AddMediaRange {
                    media_id: media_id.to_owned(),
                    start: 0.0,
                    from: from + start,
                    length: end - start,
                },
            );
            if let Some(clip_id) = clip {
                // A wide picture covers the tall frame, centred.
                self.apply_within(
                    "shorts",
                    Command::FrameClip {
                        clip_id,
                        framing: Framing::Fill,
                        at: 0.0,
                    },
                );
            }
            let commands =
                crate::panes::captions::window_captions(segments, start, end, base.clone());
            if !commands.is_empty() {
                self.apply_within("shorts", Command::Batch { commands });
            }
        }
        if let Some(timeline_id) = first {
            self.selection.clear();
            self.playhead = 0.0;
            self.apply_within("shorts", Command::SelectTimeline { timeline_id });
        }
        if let Some(session) = self.session.as_mut() {
            session.end_gesture();
        }
        self.request_preview();
        if made > 0 {
            self.notify(&tf("shorts.made", &[&made]), false);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn line(start: f64, end: f64, text: &str) -> Segment {
        Segment {
            start,
            end,
            text: text.to_owned(),
            words: Vec::new(),
        }
    }

    #[test]
    fn the_lively_stretches_are_picked_whole_sentences_apart() {
        // Four stretches of twenty seconds: slow, lively and loud, slow,
        // and lively again with a question.
        let mut segments = Vec::new();
        let mut loudness = vec![0.1f32; 80];
        for (at, words, last) in [
            (0, 8, "so."),
            (20, 60, "yes."),
            (40, 8, "so."),
            (60, 50, "why?"),
        ] {
            let start = f64::from(at);
            segments.push(line(start, start + 10.0, &"word ".repeat(words / 2)));
            segments.push(line(
                start + 10.0,
                start + 20.0,
                &format!("{}{last}", "word ".repeat(words / 2)),
            ));
        }
        loudness[20..40].fill(0.3);
        let picked = highlights(&segments, &loudness, 2);
        assert_eq!(picked, [(20.0, 40.0), (60.0, 80.0)]);
    }

    #[test]
    fn speech_without_punctuation_is_still_cut() {
        let segments: Vec<Segment> = (0..24)
            .map(|at| line(f64::from(at) * 5.0, f64::from(at) * 5.0 + 5.0, "on and on"))
            .collect();
        let picked = highlights(&segments, &[], 3);
        assert!(!picked.is_empty());
        for pair in picked.windows(2) {
            assert!(pair[0].1 <= pair[1].0, "{picked:?}");
        }
        assert!(
            picked
                .iter()
                .all(|(a, b)| (SHORTEST..=LONGEST).contains(&(b - a)))
        );
        assert!(highlights(&segments[..2], &[], 3).is_empty(), "too short");
    }
}
