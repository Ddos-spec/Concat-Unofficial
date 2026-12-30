//! Deterministic word animation samples on caption-local time.
use crate::karaoke::{self, TimedWord};

/// Animation preset; callers use the same word timing for preview and export.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Preset {
    /// Overshooting entrance scale.
    Pop,
    /// Damped spring entrance.
    Spring,
    /// Reveal characters in temporal order.
    Typewriter,
    /// Sinusoidal vertical movement.
    Wave,
    /// Progressive foreground sweep.
    Karaoke,
    /// Highlight plate opacity.
    Highlight,
    /// Pulsating glow.
    Neon,
    /// Vertical entrance.
    Slide,
    /// Blur reduction on entrance.
    Blur,
    /// Deterministic frame-index flicker.
    Glitch,
    /// Fast zoom with overshoot.
    Zoom,
    /// Per-word fade.
    Fade,
}

impl Preset {
    /// Every preset, in the order a picker shows them.
    pub const ALL: [Preset; 12] = [
        Preset::Pop,
        Preset::Spring,
        Preset::Typewriter,
        Preset::Wave,
        Preset::Karaoke,
        Preset::Highlight,
        Preset::Neon,
        Preset::Slide,
        Preset::Blur,
        Preset::Glitch,
        Preset::Zoom,
        Preset::Fade,
    ];

    /// The name a project document keeps the preset under.
    pub fn id(self) -> &'static str {
        match self {
            Preset::Pop => "pop",
            Preset::Spring => "spring",
            Preset::Typewriter => "typewriter",
            Preset::Wave => "wave",
            Preset::Karaoke => "karaoke",
            Preset::Highlight => "highlight",
            Preset::Neon => "neon",
            Preset::Slide => "slide",
            Preset::Blur => "blur",
            Preset::Glitch => "glitch",
            Preset::Zoom => "zoom",
            Preset::Fade => "fade",
        }
    }

    /// The preset kept under `id`; none for no animation, or for a name
    /// this build has never heard of.
    pub fn from_id(id: &str) -> Option<Preset> {
        Preset::ALL.into_iter().find(|preset| preset.id() == id)
    }

    /// Whether the preset marks the word being said, so the words are on
    /// screen before it reaches them and the timing runs the whole title.
    pub fn follows_speech(self) -> bool {
        matches!(self, Preset::Karaoke | Preset::Highlight)
    }
}

/// When each word of a title moves, on the title's own clock. Words a
/// transcriber heard keep their times. Otherwise they are spread by their
/// length: over the whole title for a preset that follows speech, and over
/// a quick run at the start for an entrance, so a long title is not still
/// arriving when it ends.
pub fn word_times(
    preset: Preset,
    text: &str,
    heard: &[(f64, f64, &str)],
    duration: f64,
) -> Vec<TimedWord> {
    if !heard.is_empty() {
        return karaoke::align(text, heard);
    }
    let words = text.split_whitespace().count() as f64;
    let span = if preset.follows_speech() {
        duration
    } else {
        duration.min(0.3 * words + 0.2)
    };
    karaoke::spread(text, 0.0, span)
}

/// Values are relative to the caller's em size, in normalized units.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Sample {
    /// Glyph opacity.
    pub alpha: f64,
    /// Uniform glyph scale.
    pub scale: f64,
    /// Vertical displacement in em.
    pub y: f64,
    /// Fraction of characters or foreground revealed.
    pub reveal: f64,
    /// Background plate opacity.
    pub plate: f64,
    /// Glow strength.
    pub glow: f64,
    /// Blur radius in em.
    pub blur: f64,
}

/// Sample one word using observed timestamps, not wall time. Before the
/// word, its animation is hidden; after its entrance it remains visible.
pub fn sample(preset: Preset, word: &TimedWord, time: f64) -> Option<Sample> {
    if !time.is_finite()
        || !word.start.is_finite()
        || !word.end.is_finite()
        || word.end <= word.start
        || word.last <= word.first
    {
        return None;
    }
    let elapsed = time - word.start;
    let p = (elapsed / (word.end - word.start).min(0.5)).clamp(0.0, 1.0);
    let smooth = p * p * (3.0 - 2.0 * p);
    let mut s = Sample {
        alpha: if elapsed < 0.0 { 0.0 } else { 1.0 },
        scale: 1.0,
        y: 0.0,
        reveal: 1.0,
        plate: 0.0,
        glow: 0.0,
        blur: 0.0,
    };
    if elapsed < 0.0 {
        s.reveal = 0.0;
        return Some(s);
    }
    match preset {
        Preset::Pop => s.scale = 0.65 + 0.35 * smooth + 0.20 * (p * std::f64::consts::PI).sin(),
        Preset::Spring => s.scale = 1.0 - 0.5 * (-5.0 * p).exp() * (12.0 * p).cos() * (1.0 - p),
        Preset::Typewriter => {
            let n = (word.last - word.first) as f64;
            s.reveal = (p * n).floor() / n;
        }
        Preset::Wave => s.y = 0.18 * (elapsed * 8.0 + word.first as f64 * 0.35).sin(),
        Preset::Karaoke => s.reveal = (elapsed / (word.end - word.start)).clamp(0.0, 1.0),
        Preset::Highlight => s.plate = if time <= word.end { smooth } else { 0.0 },
        Preset::Neon => s.glow = 0.3 + 0.7 * (elapsed * 8.0).sin().powi(2),
        Preset::Slide => {
            s.y = 0.6 * (1.0 - smooth);
            s.alpha = smooth;
        }
        Preset::Blur => {
            s.blur = 0.35 * (1.0 - smooth);
            s.alpha = smooth;
        }
        Preset::Glitch => {
            let frame = (elapsed * 30.0).floor() as u64;
            let hash = frame
                .wrapping_mul(0x9e3779b97f4a7c15)
                .wrapping_add(word.first as u64);
            s.alpha = if p < 1.0 && hash.is_multiple_of(5) {
                0.25
            } else {
                1.0
            };
        }
        Preset::Zoom => {
            s.scale = 0.4 + 0.6 * smooth + 0.35 * (p * std::f64::consts::PI).sin().powi(2)
        }
        Preset::Fade => s.alpha = smooth,
    }
    Some(s)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn ids_round_trip_and_unknown_is_none() {
        for preset in Preset::ALL {
            assert_eq!(Preset::from_id(preset.id()), Some(preset));
        }
        assert_eq!(Preset::from_id(""), None);
        assert_eq!(Preset::from_id("bounce"), None);
    }
    #[test]
    fn entrances_run_quickly_and_karaoke_runs_the_whole_title() {
        let quick = word_times(Preset::Pop, "one two", &[], 10.0);
        let sung = word_times(Preset::Karaoke, "one two", &[], 10.0);
        assert!((quick[1].end - 0.8).abs() < 1e-9);
        assert!((sung[1].end - 10.0).abs() < 1e-9);
        let heard = word_times(Preset::Pop, "one two", &[(2.0, 3.0, "one")], 10.0);
        assert_eq!(heard[0].start, 2.0);
    }
    #[test]
    fn all_twelve_presets_change_and_remain_finite() {
        let w = TimedWord {
            start: 0.0,
            end: 1.0,
            first: 0,
            last: 8,
        };
        for preset in [
            Preset::Pop,
            Preset::Spring,
            Preset::Typewriter,
            Preset::Wave,
            Preset::Karaoke,
            Preset::Highlight,
            Preset::Neon,
            Preset::Slide,
            Preset::Blur,
            Preset::Glitch,
            Preset::Zoom,
            Preset::Fade,
        ] {
            let a = sample(preset, &w, -0.01).unwrap();
            let b = sample(preset, &w, 0.2).unwrap();
            let c = sample(preset, &w, 0.8).unwrap();
            assert_eq!(a.alpha, 0.0);
            assert!(b != a || c != a);
            assert!(b.scale.is_finite());
            assert!((0.0..=1.0).contains(&b.alpha));
        }
    }
}
