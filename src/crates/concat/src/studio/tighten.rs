// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah and Concat contributors

//! Tightening a talking clip: its pauses, or its filler words, cut out of it
//! with the gaps closed, as one undo step.

use concat_project::commands::SourceRange;
use concat_speech::silence::{self, CutRange};
use concat_speech::transcribe::TranscribeRequest;

use super::*;

/// What is being taken out of a clip.
#[derive(Clone, Copy)]
pub(super) enum Tighten {
    /// Stretches where nothing is heard.
    Pauses,
    /// "Um", "uh" and their kind, as a transcriber heard them.
    Fillers,
}

impl Studio {
    /// Cuts the pauses, or the filler words, out of clip `id`. The sound is
    /// read (and for words, transcribed) on a worker, and the cuts are made
    /// only if the clip is still as it was.
    pub(super) fn tighten_clip(&mut self, id: &str, what: Tighten) {
        self.flush_commit();
        let Some(clip) = self.clip(id).cloned() else {
            return;
        };
        if self.locked(&clip.track_id) || !self.clip_has_sound(&clip) {
            return;
        }
        let Some(path) = self
            .project()
            .media_by_id(&clip.media_id)
            .map(|media| media.path.clone())
        else {
            return;
        };
        let model = match what {
            Tighten::Pauses => None,
            Tighten::Fillers => {
                let models = installed(&self.settings.transcribers);
                let Some(model) = models
                    .iter()
                    .find(|model| model.active)
                    .or_else(|| models.first())
                    .map(|model| model.id.clone())
                else {
                    self.notify(&t("captions.downloadTranscriberModelFirst"), true);
                    return;
                };
                Some(model)
            }
        };
        let from = clip.source_start;
        let window = clip.duration * clip.speed.max(0.0625);
        let stream = clip.audio_stream;
        let dirs = self.host.dirs.clone();
        let transcriber = Arc::clone(&self.host.transcriber);
        let timeline_id = self.project().active_timeline_id.clone();
        let id = id.to_owned();
        let working = match what {
            Tighten::Pauses => t("studio.findingPauses"),
            Tighten::Fillers => t("studio.findingFillers"),
        };
        self.notify(&working, false);
        spawn_in_project(
            move || -> Result<Vec<CutRange>, String> {
                let Some(model_id) = model else {
                    return silence::pauses_in(&path, from, from + window, stream);
                };
                let request = TranscribeRequest {
                    path,
                    audio_stream: stream,
                    source_start: from,
                    window,
                    model_id,
                    translate: false,
                };
                let segments = transcriber.transcribe(&dirs, &request, |_| {})?;
                Ok(silence::fillers_heard(&segments, window)?
                    .into_iter()
                    .map(|range| CutRange {
                        start: range.start + from,
                        end: range.end + from,
                    })
                    .collect())
            },
            move |studio, _, _, result| {
                let cuts = match result {
                    Ok(cuts) => cuts,
                    Err(error) => {
                        studio.notify(&error, true);
                        return;
                    }
                };
                let Some(current) = studio.clip(&id) else {
                    return;
                };
                if studio.project().active_timeline_id != timeline_id
                    || current.media_id != clip.media_id
                    || current.source_start != clip.source_start
                    || current.duration != clip.duration
                    || current.speed != clip.speed
                    || current.audio_stream != clip.audio_stream
                    || studio.locked(&current.track_id)
                {
                    studio.notify(&t("studio.clipChangedWhileFinding"), true);
                    return;
                }
                if cuts.is_empty() {
                    studio.notify(&t("studio.nothingToCut"), false);
                    return;
                }
                let seconds: f64 = cuts.iter().map(|cut| cut.end - cut.start).sum();
                // A clip that is all pause is not one to delete unasked.
                if seconds >= window - 0.25 {
                    studio.notify(&t("studio.cutWholeClip"), true);
                    return;
                }
                let count = cuts.len();
                let taken = format!("{:.1}", seconds / clip.speed.max(0.0625));
                studio.flush_commit();
                studio.apply(Command::CutRanges {
                    clip_id: id,
                    cuts: cuts
                        .into_iter()
                        .map(|cut| SourceRange {
                            start: cut.start,
                            end: cut.end,
                        })
                        .collect(),
                });
                studio.notify(&tf("studio.removedStretches", &[&count, &taken]), false);
            },
        );
    }
}
