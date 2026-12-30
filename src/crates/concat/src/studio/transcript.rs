// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 CipCit contributors

//! Editing a video by its words: what a clip says, written out, and the
//! words picked there cut out of the clip with the gaps closed, as one undo
//! step. The words come from the transcriber on this machine; see
//! `ui/dialogs/transcript.slint`.

use std::cell::Cell;
use std::collections::BTreeSet;

use concat_project::commands::SourceRange;
use concat_speech::silence;
use concat_speech::transcribe::{TranscribeRequest, Word};

use super::*;

/// The most letters and the most words one line of the transcript holds:
/// what a phone held upright shows without scrolling sideways.
const LINE_CHARS: usize = 26;
const LINE_WORDS: usize = 6;
/// A pause this long, in seconds, starts a new line.
const LINE_PAUSE: f64 = 0.8;

/// The clip as it was when its sound was read: the words' times hold only
/// while these do.
#[derive(Clone, PartialEq)]
struct Read {
    timeline_id: String,
    media_id: String,
    source_start: f64,
    duration: f64,
    speed: f64,
    audio_stream: Option<u32>,
}

/// The transcript sheet's state.
#[derive(Default)]
pub(crate) struct TranscriptPanel {
    pub open: bool,
    busy: bool,
    message: String,
    clip_id: String,
    read: Option<Read>,
    /// In seconds from the start of the clip's stretch of its file.
    words: Vec<Word>,
    picked: BTreeSet<usize>,
    /// Which run a worker's answer belongs to; a later open makes an
    /// earlier one stale.
    run: u64,
    /// Set by every change, so the window is only sent what moved.
    stale: Cell<bool>,
}

/// The words in lines: the rows of `words` each line holds.
fn lines(words: &[Word]) -> Vec<std::ops::Range<usize>> {
    let mut lines = Vec::new();
    let mut from = 0;
    let mut letters = 0;
    for (row, word) in words.iter().enumerate() {
        let length = word.text.chars().count();
        if row > from {
            let before = &words[row - 1];
            let full = row - from >= LINE_WORDS || letters + length > LINE_CHARS;
            let paused = word.start - before.end >= LINE_PAUSE;
            let ended = before.text.ends_with(['.', '?', '!', '。', '？', '！']);
            if full || paused || ended {
                lines.push(from..row);
                from = row;
                letters = 0;
            }
        }
        letters += length + 1;
    }
    if from < words.len() {
        lines.push(from..words.len());
    }
    lines
}

impl TranscriptPanel {
    fn touch(&mut self) {
        self.stale.set(true);
    }

    /// The sheet as Slint shows it, when it has changed since last asked.
    pub fn publish(&self, app: &App) {
        if !self.stale.replace(false) {
            return;
        }
        let shown: Vec<crate::ui::TranscriptLineData> = lines(&self.words)
            .into_iter()
            .map(|rows| {
                let seconds = self.words[rows.start].start.max(0.0) as u64;
                let words: Vec<crate::ui::TranscriptWordData> = rows
                    .map(|row| crate::ui::TranscriptWordData {
                        row: row as i32,
                        text: self.words[row].text.as_str().into(),
                        picked: self.picked.contains(&row),
                        filler: silence::is_filler(&self.words[row].text),
                    })
                    .collect();
                crate::ui::TranscriptLineData {
                    time: format!("{}:{:02}", seconds / 60, seconds % 60).into(),
                    words: Rc::new(slint::VecModel::from(words)).into(),
                }
            })
            .collect();
        let sheet = app.global::<crate::ui::Transcript>();
        sheet.set_lines(Rc::new(slint::VecModel::from(shown)).into());
        sheet.set_picked_count(self.picked.len() as i32);
        sheet.set_busy(self.busy);
        sheet.set_message(self.message.as_str().into());
        sheet.set_open(self.open);
    }
}

impl Studio {
    /// Opens the transcript of clip `id` and reads its words on a worker.
    pub fn open_transcript(&mut self, id: &str) {
        self.flush_commit();
        let Some(clip) = self.clip(id).cloned() else {
            return;
        };
        if self.locked(&clip.track_id) || !self.clip_has_sound(&clip) {
            self.notify(&t("transcript.needsSound"), true);
            return;
        }
        if clip.speed_curve.is_some()
            || clip.extra.get("reverse").and_then(|v| v.as_bool()) == Some(true)
        {
            self.notify(&t("transcript.steadyOnly"), true);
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
        let read = Read {
            timeline_id: self.project().active_timeline_id.clone(),
            media_id: clip.media_id.clone(),
            source_start: clip.source_start,
            duration: clip.duration,
            speed: clip.speed,
            audio_stream: clip.audio_stream,
        };
        let window = clip.duration * clip.speed.max(0.0625);
        let run = self.transcript.run + 1;
        self.transcript = TranscriptPanel {
            open: true,
            busy: true,
            clip_id: id.to_owned(),
            read: Some(read),
            run,
            ..TranscriptPanel::default()
        };
        self.transcript.touch();
        let request = TranscribeRequest {
            path,
            audio_stream: clip.audio_stream,
            source_start: clip.source_start,
            window,
            model_id,
            translate: false,
        };
        let dirs = self.host.dirs.clone();
        let transcriber = Arc::clone(&self.host.transcriber);
        spawn_in_project(
            move || transcriber.transcribe(&dirs, &request, |_| {}),
            move |studio, _, _, result| {
                let panel = &mut studio.transcript;
                if panel.run != run || !panel.open {
                    return;
                }
                panel.busy = false;
                match result {
                    Ok(segments) => {
                        panel.words = segments
                            .into_iter()
                            .flat_map(|segment| segment.words)
                            .filter(|word| word.start < window && word.end > word.start)
                            .collect();
                        panel
                            .words
                            .sort_by(|a, b| a.start.total_cmp(&b.start));
                        if panel.words.is_empty() {
                            panel.message = t("captions.nothingSaidClip");
                        }
                    }
                    Err(error) => panel.message = error,
                }
                panel.touch();
            },
        );
    }

    /// Picks word `row` or lets it go, and shows where it is said.
    pub fn transcript_toggle(&mut self, row: usize) {
        let Some(word) = self.transcript.words.get(row) else {
            return;
        };
        let at = word.start;
        if !self.transcript.picked.remove(&row) {
            self.transcript.picked.insert(row);
        }
        self.transcript.touch();
        if let Some(clip) = self.clip(&self.transcript.clip_id.clone()) {
            let seconds = clip.start + at / clip.speed.max(0.0625);
            self.pause();
            self.seek(seconds as f32);
        }
    }

    /// Picks every "um" and its kind, on top of what is picked.
    pub fn transcript_pick_fillers(&mut self) {
        let found: Vec<usize> = self
            .transcript
            .words
            .iter()
            .enumerate()
            .filter(|(_, word)| silence::is_filler(&word.text))
            .map(|(row, _)| row)
            .collect();
        if found.is_empty() {
            self.notify(&t("studio.nothingToCut"), false);
            return;
        }
        self.transcript.picked.extend(found);
        self.transcript.touch();
    }

    /// Lets every picked word go.
    pub fn transcript_clear(&mut self) {
        self.transcript.picked.clear();
        self.transcript.touch();
    }

    /// Takes the sheet down.
    pub fn transcript_close(&mut self) {
        self.transcript.open = false;
        self.transcript.touch();
    }

    /// Cuts the picked words out of the clip, if it is still as it was read.
    pub fn transcript_cut(&mut self) {
        self.flush_commit();
        let id = self.transcript.clip_id.clone();
        let Some(read) = self.transcript.read.clone() else {
            return;
        };
        let same = self.clip(&id).is_some_and(|clip| {
            self.project().active_timeline_id == read.timeline_id
                && clip.media_id == read.media_id
                && clip.source_start == read.source_start
                && clip.duration == read.duration
                && clip.speed == read.speed
                && clip.audio_stream == read.audio_stream
                && !self.locked(&clip.track_id)
        });
        if !same {
            self.notify(&t("studio.clipChangedWhileFinding"), true);
            self.transcript_close();
            return;
        }
        let window = read.duration * read.speed.max(0.0625);
        let cuts = silence::word_cuts(&self.transcript.words, &self.transcript.picked, window);
        if cuts.is_empty() {
            return;
        }
        let seconds: f64 = cuts.iter().map(|cut| cut.end - cut.start).sum();
        if seconds >= window - 0.25 {
            self.notify(&t("studio.cutWholeClip"), true);
            return;
        }
        let count = cuts.len();
        let taken = format!("{:.1}", seconds / read.speed.max(0.0625));
        self.apply(Command::CutRanges {
            clip_id: id,
            cuts: cuts
                .into_iter()
                .map(|cut| SourceRange {
                    start: cut.start + read.source_start,
                    end: cut.end + read.source_start,
                })
                .collect(),
        });
        self.transcript_close();
        self.notify(&tf("studio.removedStretches", &[&count, &taken]), false);
    }
}

#[cfg(test)]
mod tests {
    use super::{Word, lines};

    fn word(start: f64, text: &str) -> Word {
        Word {
            start,
            end: start + 0.2,
            text: text.to_owned(),
        }
    }

    #[test]
    fn a_line_ends_at_a_sentence_a_pause_or_when_full() {
        let words = [
            word(0.0, "Hello."),
            word(0.3, "This"),
            word(0.6, "is"),
            word(3.0, "later"),
        ];
        assert_eq!(lines(&words), [0..1, 1..3, 3..4]);
        let many: Vec<Word> = (0..8).map(|n| word(f64::from(n) * 0.3, "a")).collect();
        assert_eq!(lines(&many), [0..6, 6..8]);
        assert!(lines(&[]).is_empty());
    }
}
