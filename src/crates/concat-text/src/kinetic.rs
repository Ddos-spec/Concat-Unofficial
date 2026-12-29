//! Deterministic word animation samples on caption-local time.
use crate::karaoke::TimedWord;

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
            s.alpha = if p < 1.0 && hash % 5 == 0 { 0.25 } else { 1.0 };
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
