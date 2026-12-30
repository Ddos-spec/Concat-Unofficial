// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 CipCit contributors

//! Lining two recordings of one moment up by their sound.
//!
//! Each is reduced to how sharply it gets louder, a hundred times a second,
//! which two microphones in one room agree on even when their levels and
//! their colour differ. The two series are then slid over one another: first
//! in tenth-of-a-second steps over the whole range, then finely about the
//! best places.

/// Steps per second of the fine search.
const FINE: usize = 100;
/// Fine steps in one coarse step.
const COARSE: usize = 10;
/// How many coarse places are searched again finely.
const CANDIDATES: usize = 5;
/// The least agreement taken for the same sound; unrelated recordings stay
/// well below it, and two microphones on one event well above.
const ENOUGH: f32 = 0.25;

/// Where one recording falls in another.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Lag {
    /// The other recording's time `t` is heard at the reference's
    /// `t + seconds`: it starts that much later, or earlier when negative.
    pub seconds: f64,
    /// How alike the two are there, `0..=1`.
    pub score: f32,
}

/// The rises in loudness of mono `samples` at `rate`, one a fine step, with
/// their mean taken away.
fn onsets(samples: &[f32], rate: u32) -> Vec<f32> {
    let hop = (rate as usize / FINE).max(1);
    let mut before = None;
    let mut rises: Vec<f32> = samples
        .chunks_exact(hop)
        .map(|chunk| {
            let mean = chunk.iter().map(|s| s * s).sum::<f32>() / chunk.len() as f32;
            let level = (mean.sqrt() + 1e-3).ln();
            let rise = before.map_or(0.0, |last: f32| (level - last).max(0.0));
            before = Some(level);
            rise
        })
        .collect();
    let mean = rises.iter().sum::<f32>() / rises.len().max(1) as f32;
    for rise in &mut rises {
        *rise -= mean;
    }
    rises
}

/// How alike `reference[j + lag]` and `other[j]` are over where they
/// overlap, or None where they overlap for less than `least` steps.
fn likeness(reference: &[f32], other: &[f32], lag: i64, least: usize) -> Option<f32> {
    let (from_reference, from_other) = if lag >= 0 {
        (lag as usize, 0)
    } else {
        (0, lag.unsigned_abs() as usize)
    };
    let reference = reference.get(from_reference..)?;
    let other = other.get(from_other..)?;
    let overlap = reference.len().min(other.len());
    if overlap < least.max(1) {
        return None;
    }
    let (mut both, mut a, mut b) = (0.0f32, 0.0f32, 0.0f32);
    for (x, y) in reference.iter().zip(other) {
        both += x * y;
        a += x * x;
        b += y * y;
    }
    (a > 0.0 && b > 0.0).then(|| both / (a * b).sqrt())
}

/// Finds where `other` falls in `reference`, both mono at `rate`, no further
/// than `max_lag` seconds either way. None when nothing is alike enough to
/// trust, or either is too short to tell.
pub fn sound_lag(reference: &[f32], other: &[f32], rate: u32, max_lag: f64) -> Option<Lag> {
    let reference = onsets(reference, rate);
    let other = onsets(other, rate);
    let shorter = reference.len().min(other.len());
    // Two seconds of each, and a quarter of the shorter one in common.
    if shorter < 2 * FINE {
        return None;
    }
    let least = (shorter / 4).max(2 * FINE);
    let limit = (max_lag.max(0.0) * FINE as f64) as i64;

    let binned = |series: &[f32]| -> Vec<f32> {
        series
            .chunks(COARSE)
            .map(|bin| bin.iter().sum())
            .collect()
    };
    let (rough_reference, rough_other) = (binned(&reference), binned(&other));
    let rough_limit = limit / COARSE as i64;
    let mut rough: Vec<(f32, i64)> = (-rough_limit..=rough_limit)
        .filter_map(|lag| {
            likeness(&rough_reference, &rough_other, lag, least / COARSE)
                .map(|score| (score, lag))
        })
        .collect();
    rough.sort_by(|a, b| b.0.total_cmp(&a.0));

    let step = COARSE as i64;
    let (score, lag) = rough
        .into_iter()
        .take(CANDIDATES)
        .flat_map(|(_, at)| (at * step - step)..=(at * step + step))
        .filter(|lag| lag.abs() <= limit)
        .filter_map(|lag| likeness(&reference, &other, lag, least).map(|score| (score, lag)))
        .max_by(|a, b| a.0.total_cmp(&b.0))?;
    (score >= ENOUGH).then(|| Lag {
        seconds: lag as f64 / FINE as f64,
        score,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    const RATE: u32 = 8_000;

    /// `seconds` of quiet with claps at uneven times, from a seed.
    fn claps(seed: u64, seconds: usize) -> Vec<f32> {
        let mut state = seed;
        let mut next = move || {
            state = state
                .wrapping_mul(6_364_136_223_846_793_005)
                .wrapping_add(1_442_695_040_888_963_407);
            (state >> 33) as usize
        };
        let mut samples = vec![0.0f32; seconds * RATE as usize];
        let mut at = next() % 3_000;
        while at + 800 < samples.len() {
            for (index, sample) in samples[at..at + 800].iter_mut().enumerate() {
                *sample = if index % 2 == 0 { 0.6 } else { -0.6 };
            }
            at += 1_200 + next() % 9_000;
        }
        samples
    }

    #[test]
    fn a_later_and_quieter_recording_is_placed_where_it_was() {
        let room = claps(7, 30);
        // The second camera starts 2.37 s in and hears everything softer.
        let skip = (2.37 * f64::from(RATE)) as usize;
        let second: Vec<f32> = room[skip..].iter().map(|s| s * 0.3).collect();
        let lag = sound_lag(&room, &second, RATE, 60.0).expect("found");
        assert!((lag.seconds - 2.37).abs() < 0.011, "{lag:?}");
        assert!(lag.score > 0.8, "{lag:?}");
        // The other way round it is that much earlier.
        let back = sound_lag(&second, &room, RATE, 60.0).expect("found");
        assert!((back.seconds + 2.37).abs() < 0.011, "{back:?}");
    }

    #[test]
    fn different_sounds_and_scraps_are_not_matched() {
        assert_eq!(sound_lag(&claps(1, 30), &claps(99, 30), RATE, 20.0), None);
        let silence = vec![0.0f32; 10 * RATE as usize];
        assert_eq!(sound_lag(&silence, &silence, RATE, 5.0), None);
        let scrap = claps(3, 1);
        assert_eq!(sound_lag(&scrap, &scrap, RATE, 5.0), None);
    }
}
