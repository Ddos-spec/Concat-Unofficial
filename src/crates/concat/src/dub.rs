// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah and Concat contributors

//! Dub to English. The transcriber puts a clip's speech into English, a
//! voice model reads it a line at a time, and the lines land on a new track
//! over the clip, which is turned down while either voice is talking. All
//! of it runs on the device.
//!
//! What it does not do: move anyone's lips, or write any language but
//! English, the one whisper translates into. With a cloning voice model the
//! English is read in a likeness of the speaker taken from a few seconds of
//! the clip; with any other it is a stock voice.

use concat_host::media::MediaSummary;
use concat_host::playback::ducking_keys;
use concat_project::Command;
use concat_project::model::{KeyEase, KeyProperty, MediaOrigin};
use concat_speech::transcribe::Segment;
use concat_speech::tts::{
    CHATTERBOX_CLONE, Family, POCKET_CLONE, family_of, voice_family,
};

use crate::studio::Studio;

/// The most a line is sped up to fit the time the original took. Past this
/// speech stops being easy to follow, so the next line waits instead.
const MAX_FASTER: f64 = 1.5;
/// How far the original is turned down under the dub: its voice is all but
/// gone and the room behind it is still there.
const DUCK_DB: f64 = -24.0;
/// The silence kept between two dubbed lines, in seconds.
const BREATH: f64 = 0.02;
/// Kokoro's English speakers are the ids below this.
const ENGLISH_KOKORO: i32 = 28;
/// The stock voices: Kokoro's `af_heart` and Pocket's `bria`.
const KOKORO_VOICE: i32 = 3;
const POCKET_VOICE: i32 = 1000;

/// One line to be read: where in the source file it was said, in seconds,
/// and what it says in English.
#[derive(Clone, Debug, PartialEq)]
pub struct Line {
    pub from: f64,
    pub to: f64,
    pub text: String,
}

/// A line and the recording of it being read.
#[derive(Clone, Debug)]
pub struct Take {
    pub line: Line,
    pub sound: MediaSummary,
}

/// What laying a dub did.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct Laid {
    pub lines: usize,
    /// The original was turned down. Not when it is muted or silent
    /// already, sits on a locked track, or has volume keys of its own,
    /// which are left as they are.
    pub ducked: bool,
}

/// The words of a segment without the transcriber's notes about the sound,
/// "[Music]" or "(laughs)"; `None` when nothing is said.
fn spoken(text: &str) -> Option<String> {
    let mut kept = String::new();
    let mut depth = 0usize;
    for c in text.chars() {
        match c {
            '[' | '(' => depth += 1,
            ']' | ')' => depth = depth.saturating_sub(1),
            '♪' | '♫' => {}
            c if depth == 0 => kept.push(c),
            _ => {}
        }
    }
    let kept = kept.split_whitespace().collect::<Vec<_>>().join(" ");
    kept.chars().any(char::is_alphanumeric).then_some(kept)
}

/// The lines to read, from a transcript of the source that began at
/// `source_start`.
pub(crate) fn lines(segments: &[Segment], source_start: f64) -> Vec<Line> {
    segments
        .iter()
        .filter_map(|segment| {
            let from = source_start + segment.start.max(0.0);
            let to = source_start + segment.end;
            (to > from).then_some(Line {
                from,
                to,
                text: spoken(&segment.text)?,
            })
        })
        .collect()
}

/// Where each recording starts on the timeline and how fast it plays.
/// `said` is when each line was said there, `lengths` how long its reading
/// runs, `end` where the clip ends. A reading longer than the room before
/// the next line is sped up, to [`MAX_FASTER`] at most; one still too long
/// pushes the next back, so two voices never talk at once.
pub(crate) fn schedule(said: &[(f64, f64)], lengths: &[f64], end: f64) -> Vec<(f64, f64)> {
    let mut free = 0.0_f64;
    said.iter()
        .zip(lengths)
        .enumerate()
        .map(|(index, (&(at, until), &length))| {
            let start = at.max(free);
            let next = said
                .get(index + 1)
                .map_or(end.max(until), |&(next, _)| next);
            let speed = (length / (next - start).max(0.1)).clamp(1.0, MAX_FASTER);
            free = start + length / speed + BREATH;
            (start, speed)
        })
        .collect()
}

/// The voice a dub is read in, from the voice models on disk: its model,
/// its id, and whether it takes its likeness from the clip. A likeness is
/// asked for with `keep`, and given when a cloning model is there; the
/// stock voice is `preferred` when that is an English Kokoro one.
pub(crate) fn voice_for(
    models: &[&str],
    keep: bool,
    preferred: Option<i32>,
) -> Option<(String, i32, bool)> {
    let of = |family: Family| models.iter().find(|id| family_of(id) == family);
    let cloned = || {
        of(Family::Pocket)
            .map(|id| (id.to_string(), POCKET_CLONE, true))
            .or_else(|| of(Family::Chatterbox).map(|id| (id.to_string(), CHATTERBOX_CLONE, true)))
    };
    let stock = || {
        of(Family::Kokoro)
            .map(|id| {
                let voice = preferred
                    .filter(|voice| {
                        *voice < ENGLISH_KOKORO && voice_family(*voice) == Some(Family::Kokoro)
                    })
                    .unwrap_or(KOKORO_VOICE);
                (id.to_string(), voice, false)
            })
            .or_else(|| of(Family::Pocket).map(|id| (id.to_string(), POCKET_VOICE, false)))
    };
    // Chatterbox alone has no stock voice of its own: it reads a likeness.
    if keep {
        cloned().or_else(stock)
    } else {
        stock().or_else(cloned)
    }
}

/// Whether any of the voice models can take a likeness from a recording.
pub(crate) fn can_clone(models: &[&str]) -> bool {
    models.iter().any(|id| family_of(id) != Family::Kokoro)
}

impl Studio {
    /// Lays a dub of clip `id` on a new track and turns the clip down under
    /// it, as one undo step. Lines said outside what the clip now shows are
    /// left out. `None` when the clip is gone or nothing of it was dubbed.
    pub(crate) fn lay_dub(&mut self, id: &str, takes: &[Take]) -> Option<Laid> {
        self.flush_commit();
        let clip = self.clip(id)?.clone();
        if clip.speed <= 0.0 {
            return None;
        }
        let end = clip.start + clip.duration;
        let held: Vec<(&Take, (f64, f64))> = takes
            .iter()
            .filter_map(|take| {
                let at = clip.start + (take.line.from - clip.source_start) / clip.speed;
                let until = clip.start + (take.line.to - clip.source_start) / clip.speed;
                let (at, until) = (at.max(clip.start), until.min(end));
                let length = take.sound.duration.unwrap_or(0.0);
                (until > at && length > 0.0).then_some((take, (at, until)))
            })
            .collect();
        if held.is_empty() {
            return None;
        }
        let said: Vec<(f64, f64)> = held.iter().map(|(_, said)| *said).collect();
        let lengths: Vec<f64> = held
            .iter()
            .map(|(take, _)| take.sound.duration.unwrap_or(0.0))
            .collect();
        let placed = schedule(&said, &lengths, end);

        const GESTURE: &str = "dub";
        self.session.as_mut()?.end_gesture();
        let track_id = self.apply_within(GESTURE, Command::AddTrack { bottom: false })?;
        let mut laid = 0;
        // What the original is turned down under, as the clip counts time.
        let mut under: Vec<(f64, f64)> = Vec::new();
        for ((&(take, said), &(start, speed)), &length) in held.iter().zip(&placed).zip(&lengths) {
            let mut item = take.sound.to_new_media();
            item.origin = Some(MediaOrigin::Speech);
            let media_id = self
                .apply_within(GESTURE, Command::AddMedia { item })
                .or_else(|| {
                    self.project()
                        .media
                        .iter()
                        .find(|media| media.path == take.sound.path)
                        .map(|media| media.id.clone())
                });
            let Some(media_id) = media_id else {
                continue;
            };
            let Some(line) = self.apply_within(
                GESTURE,
                Command::AddClip {
                    media_id,
                    track_id: track_id.clone(),
                    start,
                    ripple: false,
                },
            ) else {
                continue;
            };
            if speed > 1.001 {
                self.apply_within(
                    GESTURE,
                    Command::SetClipSpeed {
                        clip_id: line,
                        speed,
                        ripple: false,
                    },
                );
            }
            under.push((said.0 - clip.start, said.1 - clip.start));
            under.push((start - clip.start, start + length / speed - clip.start));
            laid += 1;
        }
        let ducked = !self.locked(&clip.track_id)
            && clip.muted != Some(true)
            && clip.volume > 0.0
            && clip.keys_on(KeyProperty::Volume).next().is_none()
            && match ducking_keys(clip.duration, &under, clip.volume, DUCK_DB, 0.12, 0.25) {
                Ok(keys) => {
                    for key in keys {
                        self.apply_within(
                            GESTURE,
                            Command::SetClipKey {
                                clip_id: clip.id.clone(),
                                property: KeyProperty::Volume,
                                at: key.at,
                                value: key.gain,
                                ease: KeyEase(key.ease),
                            },
                        );
                    }
                    true
                }
                Err(error) => {
                    log::warn!("dub: the original stays as loud: {error}");
                    false
                }
            };
        self.session.as_mut()?.end_gesture();
        Some(Laid {
            lines: laid,
            ducked,
        })
    }
}

#[cfg(test)]
mod tests {
    use super::{Line, can_clone, lines, schedule, spoken, voice_for};
    use concat_speech::transcribe::Segment;
    use concat_speech::tts::{CHATTERBOX_CLONE, POCKET_CLONE, POCKET_ID};

    fn segment(start: f64, end: f64, text: &str) -> Segment {
        Segment {
            start,
            end,
            text: text.to_owned(),
            words: Vec::new(),
        }
    }

    #[test]
    fn notes_about_the_sound_are_not_read_aloud() {
        assert_eq!(spoken(" [Music] "), None);
        assert_eq!(spoken("♪ ♪"), None);
        assert_eq!(
            spoken("(laughs) Good morning."),
            Some("Good morning.".to_owned())
        );
        let read = lines(
            &[
                segment(0.0, 2.0, "[Music]"),
                segment(2.0, 3.5, "Hello."),
                segment(4.0, 4.0, "Nothing."),
            ],
            10.0,
        );
        assert_eq!(
            read,
            vec![Line {
                from: 12.0,
                to: 13.5,
                text: "Hello.".to_owned()
            }]
        );
    }

    #[test]
    fn a_long_reading_speeds_up_and_then_pushes_the_next_back() {
        // Fits: starts where it was said, at its own pace.
        let placed = schedule(&[(0.0, 2.0), (3.0, 4.0)], &[2.5, 0.5], 10.0);
        assert_eq!(placed, vec![(0.0, 1.0), (3.0, 1.0)]);
        // A quarter too long for the three seconds: a quarter faster.
        let placed = schedule(&[(0.0, 2.0), (3.0, 4.0)], &[3.75, 0.5], 10.0);
        assert_eq!(placed[0], (0.0, 1.25));
        assert!(placed[1].0 > 3.0, "the second waits: {placed:?}");
        // Twice too long: as fast as it goes, and the next starts after it.
        let placed = schedule(&[(0.0, 2.0), (3.0, 4.0)], &[6.0, 0.5], 10.0);
        assert_eq!(placed[0], (0.0, 1.5));
        assert!((placed[1].0 - 4.02).abs() < 1e-9, "{placed:?}");
    }

    #[test]
    fn a_likeness_needs_a_cloning_model() {
        let kokoro = "kokoro-int8-multi-lang-v1_0";
        assert_eq!(
            voice_for(&[POCKET_ID, kokoro], true, None),
            Some((POCKET_ID.to_owned(), POCKET_CLONE, true))
        );
        assert_eq!(
            voice_for(&[POCKET_ID, kokoro], false, Some(11)),
            Some((kokoro.to_owned(), 11, false))
        );
        // A Chinese speaker is no voice for English.
        assert_eq!(
            voice_for(&[kokoro], true, Some(45)),
            Some((kokoro.to_owned(), 3, false))
        );
        assert_eq!(
            voice_for(&["chatterbox-turbo"], false, None),
            Some(("chatterbox-turbo".to_owned(), CHATTERBOX_CLONE, true))
        );
        assert_eq!(voice_for(&[], true, None), None);
        assert!(can_clone(&[kokoro, POCKET_ID]));
        assert!(!can_clone(&[kokoro]));
    }
}
