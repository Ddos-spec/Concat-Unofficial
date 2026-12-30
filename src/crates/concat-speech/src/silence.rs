//! Deterministic candidates for silence and filler removal, in source seconds.
use concat_media::{AudioDecoder, AudioOptions, SampleFormat};

use crate::transcribe::{Segment, Word};

/// Below this level a stretch of sound counts as a pause.
const PAUSE_DB: f64 = -35.0;
/// A pause shorter than this is part of the way someone talks.
const PAUSE_SECONDS: f64 = 0.5;
/// Room tone left on each side of a pause that is cut.
const PAUSE_PADDING: f64 = 0.1;

/// Words that carry nothing, in the languages that write them down. Words
/// that mean something in one of them ("er", "eh") are left out.
const FILLERS: &[&str] = &[
    "um", "umm", "uh", "uhh", "uhm", "erm", "hmm", "hm", "mm", "mmm", "mhm", "äh", "ähm", "euh",
    "eee", "eeh", "emm", "ehm",
];

/// The pauses in the stretch `from..to` of `path`'s sound, in the file's own
/// seconds. Reads the sound, so it belongs on a background worker.
pub fn pauses_in(
    path: &str,
    from: f64,
    to: f64,
    stream: Option<u32>,
) -> Result<Vec<CutRange>, String> {
    if !from.is_finite() || !to.is_finite() || from < 0.0 || to <= from {
        return Err("invalid stretch of sound".to_owned());
    }
    let mut decoder = AudioDecoder::open(
        path,
        &AudioOptions {
            start: Some(from),
            duration: Some(to - from),
            filters: Vec::new(),
            rate: 16_000,
            channels: 1,
            format: SampleFormat::F32,
            stream: stream.map(|index| index as usize),
        },
    )
    .map_err(|error| error.to_string())?;
    let pcm = decoder.collect_f32().map_err(|error| error.to_string())?;
    if pcm.is_empty() {
        return Err("no sound in that clip".to_owned());
    }
    let found = silence_ranges(&pcm, 16_000, PAUSE_DB, PAUSE_SECONDS, PAUSE_PADDING)?;
    Ok(found
        .into_iter()
        .map(|range| CutRange {
            start: range.start + from,
            end: range.end + from,
        })
        .collect())
}

/// How loud each second of the stretch `from..to` of `path`'s sound is: its
/// RMS, `0..=1`. Reads the sound, so it belongs on a background worker.
pub fn loudness_per_second(
    path: &str,
    from: f64,
    to: f64,
    stream: Option<u32>,
) -> Result<Vec<f32>, String> {
    if !from.is_finite() || !to.is_finite() || from < 0.0 || to <= from {
        return Err("invalid stretch of sound".to_owned());
    }
    let mut decoder = AudioDecoder::open(
        path,
        &AudioOptions {
            start: Some(from),
            duration: Some(to - from),
            filters: Vec::new(),
            rate: 16_000,
            channels: 1,
            format: SampleFormat::F32,
            stream: stream.map(|index| index as usize),
        },
    )
    .map_err(|error| error.to_string())?;
    let pcm = decoder.collect_f32().map_err(|error| error.to_string())?;
    Ok(pcm
        .chunks(16_000)
        .map(|second| {
            let power: f32 = second.iter().map(|sample| sample * sample).sum();
            (power / second.len() as f32).sqrt()
        })
        .collect())
}

/// The filler words in a transcript of a window `window` seconds long, in the
/// window's seconds. Words the model timed outside it are held to it.
pub fn fillers_heard(segments: &[Segment], window: f64) -> Result<Vec<CutRange>, &'static str> {
    let mut words: Vec<Word> = segments
        .iter()
        .flat_map(|segment| segment.words.iter())
        .map(|word| Word {
            start: word.start.clamp(0.0, window.max(0.0)),
            end: word.end.clamp(0.0, window.max(0.0)),
            text: word.text.clone(),
        })
        .filter(|word| word.end > word.start)
        .collect();
    words.sort_by(|a, b| a.start.total_cmp(&b.start));
    filler_ranges(&words, FILLERS, false, window)
}

/// Whether `word` is one of the sounds that carry nothing ("um", "uh"),
/// whatever punctuation the transcriber set around it.
pub fn is_filler(word: &str) -> bool {
    let token = word
        .trim_matches(|c: char| !c.is_alphanumeric())
        .to_lowercase();
    FILLERS.contains(&token.as_str())
}

/// A gap between words shorter than this goes with the word cut before it,
/// so a removed word does not leave its breath behind.
const WORD_GAP: f64 = 0.25;

/// The stretches to cut for the words picked out of a transcript, by their
/// row in `words`: what editing a video by its text takes out. Words picked
/// side by side are one cut, pause between them and all. In the words' own
/// seconds, held to `0..window`.
pub fn word_cuts(
    words: &[Word],
    picked: &std::collections::BTreeSet<usize>,
    window: f64,
) -> Vec<CutRange> {
    let window = window.max(0.0);
    let mut cuts = Vec::new();
    let mut rows = picked
        .iter()
        .copied()
        .filter(|&row| row < words.len())
        .peekable();
    while let Some(first) = rows.next() {
        let mut last = first;
        while rows.peek() == Some(&(last + 1)) {
            last += 1;
            rows.next();
        }
        let start = words[first].start.clamp(0.0, window);
        let mut end = words[last].end;
        if let Some(next) = words.get(last + 1)
            && next.start >= end
            && next.start - end <= WORD_GAP
        {
            end = next.start;
        }
        let end = end.clamp(0.0, window);
        if end > start {
            cuts.push(CutRange { start, end });
        }
    }
    merge_ranges(cuts)
}

/// A nonempty source interval proposed for removal.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct CutRange {
    /// Inclusive start in seconds.
    pub start: f64,
    /// Exclusive end in seconds.
    pub end: f64,
}

/// Detect low-RMS runs in mono PCM with 10 ms windows.
/// `padding` retains room tone on both sides of every candidate.
/// Non-finite samples fail rather than being mistaken for silence.
pub fn silence_ranges(
    pcm: &[f32],
    sample_rate: u32,
    threshold_db: f64,
    min_seconds: f64,
    padding: f64,
) -> Result<Vec<CutRange>, &'static str> {
    if sample_rate == 0
        || sample_rate > 384_000
        || !threshold_db.is_finite()
        || !(-120.0..=0.0).contains(&threshold_db)
        || !min_seconds.is_finite()
        || min_seconds <= 0.0
        || !padding.is_finite()
        || padding < 0.0
    {
        return Err("invalid silence detection settings");
    }
    let rate = f64::from(sample_rate);
    let window = (sample_rate as usize / 100).max(1);
    let power = 10.0_f64.powf(threshold_db / 10.0);
    let mut start = None;
    let mut result = Vec::new();
    let mut offset = 0usize;
    let emit = |result: &mut Vec<CutRange>, a: usize, b: usize| {
        let begin = a as f64 / rate;
        let end = b as f64 / rate;
        if end - begin >= min_seconds && end - begin > 2.0 * padding {
            result.push(CutRange {
                start: begin + padding,
                end: end - padding,
            });
        }
    };
    for chunk in pcm.chunks(window) {
        let mut sum = 0.0;
        for &sample in chunk {
            if !sample.is_finite() {
                return Err("non-finite PCM sample");
            }
            sum += f64::from(sample).powi(2);
        }
        if sum / chunk.len() as f64 <= power {
            start.get_or_insert(offset);
        } else if let Some(a) = start.take() {
            emit(&mut result, a, offset);
        }
        offset += chunk.len();
    }
    if let Some(a) = start {
        emit(&mut result, a, offset);
    }
    Ok(result)
}

/// Find explicit dictionary fillers and immediate repeated words.
/// Repeated words are only candidates for review, not automatic deletions.
pub fn filler_ranges(
    words: &[Word],
    dictionary: &[&str],
    repeated: bool,
    duration: f64,
) -> Result<Vec<CutRange>, &'static str> {
    if !duration.is_finite() || duration < 0.0 {
        return Err("invalid source duration");
    }
    let normalize = |s: &str| {
        s.trim_matches(|c: char| !c.is_alphanumeric())
            .to_lowercase()
    };
    let dictionary: std::collections::HashSet<_> = dictionary
        .iter()
        .map(|s| normalize(s))
        .filter(|s| !s.is_empty())
        .collect();
    let mut previous: Option<(String, f64, f64)> = None;
    let mut cuts = Vec::new();
    for word in words {
        if !word.start.is_finite()
            || !word.end.is_finite()
            || word.start < 0.0
            || word.end <= word.start
            || word.end > duration
        {
            return Err("invalid word interval");
        }
        if previous
            .as_ref()
            .is_some_and(|(_, start, _)| word.start < *start)
        {
            return Err("non-monotonic word timestamps");
        }
        let token = normalize(&word.text);
        let repeat = repeated
            && !token.is_empty()
            && previous.as_ref().is_some_and(|(last, _, end)| {
                *last == token && word.start - *end <= 0.35 && word.start >= *end
            });
        if dictionary.contains(&token) || repeat {
            cuts.push(CutRange {
                start: word.start,
                end: word.end,
            });
        }
        previous = Some((token, word.start, word.end));
    }
    Ok(merge_ranges(cuts))
}

fn merge_ranges(mut ranges: Vec<CutRange>) -> Vec<CutRange> {
    ranges.sort_by(|a, b| a.start.total_cmp(&b.start));
    let mut merged: Vec<CutRange> = Vec::new();
    for range in ranges {
        if let Some(last) = merged.last_mut().filter(|last| range.start <= last.end) {
            last.end = last.end.max(range.end);
        } else {
            merged.push(range);
        }
    }
    merged
}

/// Invert `cuts` within `[0, duration]` to produce the kept intervals for
/// ripple deletion. Overlapping or adjacent cuts are merged first.
pub fn kept_intervals(cuts: &[CutRange], duration: f64) -> Result<Vec<CutRange>, &'static str> {
    if !duration.is_finite() || duration < 0.0 {
        return Err("invalid source duration");
    }
    for cut in cuts {
        if !cut.start.is_finite()
            || !cut.end.is_finite()
            || cut.start < 0.0
            || cut.end <= cut.start
            || cut.end > duration
        {
            return Err("invalid cut interval");
        }
    }
    let merged = merge_ranges(cuts.to_vec());
    let mut kept = Vec::new();
    let mut cursor = 0.0;
    for cut in merged {
        if cut.start > cursor {
            kept.push(CutRange {
                start: cursor,
                end: cut.start,
            });
        }
        cursor = cursor.max(cut.end);
    }
    if duration > cursor {
        kept.push(CutRange {
            start: cursor,
            end: duration,
        });
    }
    Ok(kept)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn only_fillers_are_picked_out_of_a_transcript() {
        let word = |start: f64, end: f64, text: &str| Word {
            start,
            end,
            text: text.to_owned(),
        };
        let segments = [Segment {
            start: 0.0,
            end: 3.0,
            text: "Um, so er um".to_owned(),
            words: vec![
                word(0.0, 0.4, "Um,"),
                word(0.5, 0.8, "so"),
                word(1.0, 1.4, "er"),
                word(2.6, 3.5, "um"),
            ],
        }];
        let cuts = fillers_heard(&segments, 3.0).expect("words");
        assert_eq!(
            cuts,
            [
                CutRange {
                    start: 0.0,
                    end: 0.4
                },
                CutRange {
                    start: 2.6,
                    end: 3.0
                }
            ]
        );
    }

    #[test]
    fn words_picked_in_a_transcript_become_cuts() {
        let word = |start: f64, end: f64, text: &str| Word {
            start,
            end,
            text: text.to_owned(),
        };
        let words = [
            word(0.0, 0.4, "Um,"),
            word(0.5, 0.8, "this"),
            word(0.9, 1.2, "is"),
            word(2.0, 2.5, "it"),
        ];
        assert!(is_filler("Um,") && !is_filler("this"));
        // Two words side by side are one cut, running on to the next word
        // when it follows closely.
        let picked = [0, 1].into_iter().collect();
        assert_eq!(
            word_cuts(&words, &picked, 3.0),
            [CutRange {
                start: 0.0,
                end: 0.9
            }]
        );
        // A long pause after a word stays, and a row past the end is nothing.
        let picked = [2, 9].into_iter().collect();
        assert_eq!(
            word_cuts(&words, &picked, 3.0),
            [CutRange {
                start: 0.9,
                end: 1.2
            }]
        );
        assert!(word_cuts(&words, &Default::default(), 3.0).is_empty());
    }

    #[test]
    fn finds_two_seconds_and_retains_padding() {
        let rate = 16_000;
        let mut pcm = vec![0.5; rate as usize];
        pcm.extend(vec![0.0; rate as usize * 2]);
        pcm.extend(vec![0.5; rate as usize]);
        let cuts = silence_ranges(&pcm, rate, -40.0, 0.5, 0.1).unwrap();
        assert_eq!(
            cuts,
            vec![CutRange {
                start: 1.1,
                end: 2.9
            }]
        );
        assert!(silence_ranges(&[f32::NAN], rate, -40.0, 0.5, 0.1).is_err());
    }
    #[test]
    fn filler_and_repeat_candidates() {
        let words = [
            ("hello", 0.0, 0.2),
            ("Um,", 0.3, 0.5),
            ("yes", 0.6, 0.8),
            ("yes", 0.9, 1.1),
        ]
        .map(|(text, start, end)| Word {
            text: text.into(),
            start,
            end,
        });
        assert_eq!(
            filler_ranges(&words, &["um", "anu"], true, 2.0).unwrap(),
            vec![
                CutRange {
                    start: 0.3,
                    end: 0.5
                },
                CutRange {
                    start: 0.9,
                    end: 1.1
                }
            ]
        );
    }

    #[test]
    fn silence_ranges_edges_and_validation() {
        let rate = 16_000;
        assert!(
            silence_ranges(&[], rate, -40.0, 0.5, 0.1)
                .unwrap()
                .is_empty()
        );
        // Trailing silence with padding.
        let mut pcm = vec![0.5; rate as usize];
        pcm.extend(vec![0.0; rate as usize]);
        assert_eq!(
            silence_ranges(&pcm, rate, -40.0, 0.5, 0.1).unwrap(),
            vec![CutRange {
                start: 1.1,
                end: 1.9
            }]
        );
        // Silence shorter than 2 * padding is not emitted.
        let short = vec![0.0; rate as usize / 2];
        assert!(
            silence_ranges(&short, rate, -40.0, 0.1, 0.3)
                .unwrap()
                .is_empty()
        );
        // Invalid settings and infinite samples fail.
        assert!(silence_ranges(&[0.0], 0, -40.0, 0.5, 0.1).is_err());
        assert!(silence_ranges(&[0.0], rate, 5.0, 0.5, 0.1).is_err());
        assert!(silence_ranges(&[0.0], rate, -40.0, 0.0, 0.1).is_err());
        assert!(silence_ranges(&[0.0], rate, -40.0, 0.5, -0.1).is_err());
        assert!(silence_ranges(&[f32::INFINITY], rate, -40.0, 0.5, 0.1).is_err());
    }

    #[test]
    fn filler_ranges_respects_flags_gaps_and_validation() {
        let words = [
            ("yes", 0.0, 0.2),
            ("yes", 0.3, 0.5), // repeat within 0.35s
            ("yes", 1.0, 1.2), // gap > 0.35s, not a repeat
        ]
        .map(|(text, start, end)| Word {
            text: text.into(),
            start,
            end,
        });
        assert!(filler_ranges(&words, &[], false, 2.0).unwrap().is_empty());
        assert_eq!(
            filler_ranges(&words, &[], true, 2.0).unwrap(),
            vec![CutRange {
                start: 0.3,
                end: 0.5
            }]
        );
        assert!(filler_ranges(&words, &[], true, -1.0).is_err());
        assert!(filler_ranges(&words, &[], true, 1.0).is_err());
        let non_mono = [("a", 0.5, 0.7), ("b", 0.4, 0.6)].map(|(text, start, end)| Word {
            text: text.into(),
            start,
            end,
        });
        assert!(filler_ranges(&non_mono, &[], false, 2.0).is_err());
    }

    #[test]
    fn kept_intervals_computes_ripple_segments() {
        assert_eq!(
            kept_intervals(&[], 5.0).unwrap(),
            vec![CutRange {
                start: 0.0,
                end: 5.0
            }]
        );
        assert_eq!(kept_intervals(&[], 0.0).unwrap(), Vec::<CutRange>::new());
        let cuts = [
            CutRange {
                start: 1.0,
                end: 2.0,
            },
            CutRange {
                start: 1.5,
                end: 2.5,
            },
            CutRange {
                start: 4.0,
                end: 5.0,
            },
        ];
        assert_eq!(
            kept_intervals(&cuts, 5.0).unwrap(),
            vec![
                CutRange {
                    start: 0.0,
                    end: 1.0
                },
                CutRange {
                    start: 2.5,
                    end: 4.0
                },
            ]
        );
        assert!(
            kept_intervals(
                &[CutRange {
                    start: 2.0,
                    end: 2.0
                }],
                5.0
            )
            .is_err()
        );
        assert!(
            kept_intervals(
                &[CutRange {
                    start: 1.0,
                    end: 6.0
                }],
                5.0
            )
            .is_err()
        );
        assert!(kept_intervals(&[], f64::NAN).is_err());
    }
}
