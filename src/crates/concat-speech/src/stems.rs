// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah and Concat contributors

//! Vocal / accompaniment stem separation for audio clips.

/// Which stem to keep when isolating audio.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum StemKind {
    /// Keep isolated voice / lead vocal energy.
    Vocals,
    /// Keep instrumental / backing accompaniment.
    Accompaniment,
}

/// Separated mono stems at `sample_rate` Hz.
#[derive(Clone, Debug)]
pub struct StemResult {
    /// Isolated vocal track samples in `[-1.0, 1.0]`.
    pub vocals_pcm: Vec<f32>,
    /// Isolated accompaniment track samples in `[-1.0, 1.0]`.
    pub accompaniment_pcm: Vec<f32>,
    /// Sample rate in Hz.
    pub sample_rate: u32,
}

/// Separates stereo `(left, right)` PCM into vocal and accompaniment stems
/// using center-channel mid/side decomposition combined with vocal presence
/// band filtering (250 Hz .. 4.2 kHz).
pub fn separate_stems_stereo(left: &[f32], right: &[f32], sample_rate: u32) -> StemResult {
    let n = left.len().min(right.len());
    if n == 0 || sample_rate == 0 {
        return StemResult {
            vocals_pcm: Vec::new(),
            accompaniment_pcm: Vec::new(),
            sample_rate,
        };
    }

    let sr = sample_rate as f32;
    let alpha_hp = 1.0 / (1.0 + 2.0 * std::f32::consts::PI * 240.0 / sr);
    let alpha_lp = (2.0 * std::f32::consts::PI * 4200.0 / sr)
        / (1.0 + 2.0 * std::f32::consts::PI * 4200.0 / sr);

    let mut vocals_pcm = Vec::with_capacity(n);
    let mut accompaniment_pcm = Vec::with_capacity(n);

    let mut prev_mid = 0.0_f32;
    let mut hp_state = 0.0_f32;
    let mut lp_state = 0.0_f32;

    for i in 0..n {
        let l = left[i];
        let r = right[i];
        let mid = 0.5 * (l + r);
        let side = 0.5 * (l - r);

        hp_state = alpha_hp * (hp_state + mid - prev_mid);
        prev_mid = mid;
        lp_state += alpha_lp * (hp_state - lp_state);

        // Suppress vocal band where stereo width (`|side|`) dominates center.
        let center_ratio = if mid.abs() + side.abs() > 1e-6 {
            (mid.abs() / (mid.abs() + side.abs())).clamp(0.0, 1.0)
        } else {
            0.5
        };
        let vocal = (lp_state * center_ratio).clamp(-1.0, 1.0);
        let accomp = (mid - vocal + side * 0.5).clamp(-1.0, 1.0);

        vocals_pcm.push(vocal);
        accompaniment_pcm.push(accomp);
    }

    StemResult {
        vocals_pcm,
        accompaniment_pcm,
        sample_rate,
    }
}

/// Separates a mono PCM buffer into vocal-band and accompaniment residual stems.
pub fn separate_stems_mono(samples: &[f32], sample_rate: u32) -> StemResult {
    separate_stems_stereo(samples, samples, sample_rate)
}

/// Writes mono normalized `[-1.0, 1.0]` samples as a standard 16-bit PCM WAV file.
pub fn write_mono_wav_i16(
    path: &std::path::Path,
    samples: &[f32],
    sample_rate: u32,
) -> std::io::Result<()> {
    use std::io::Write;
    if let Some(parent) = path.parent()
        && !parent.as_os_str().is_empty()
    {
        std::fs::create_dir_all(parent)?;
    }
    let sr = sample_rate.max(8_000);
    let data_bytes = (samples.len() as u32).saturating_mul(2);
    let riff_size = 36u32.saturating_add(data_bytes);
    let mut out = std::fs::File::create(path)?;
    out.write_all(b"RIFF")?;
    out.write_all(&riff_size.to_le_bytes())?;
    out.write_all(b"WAVE")?;
    out.write_all(b"fmt ")?;
    out.write_all(&16u32.to_le_bytes())?;
    out.write_all(&1u16.to_le_bytes())?;
    out.write_all(&1u16.to_le_bytes())?;
    out.write_all(&sr.to_le_bytes())?;
    out.write_all(&(sr * 2).to_le_bytes())?;
    out.write_all(&2u16.to_le_bytes())?;
    out.write_all(&16u16.to_le_bytes())?;
    out.write_all(b"data")?;
    out.write_all(&data_bytes.to_le_bytes())?;
    for &s in samples {
        let clamped = if s.is_finite() {
            s.clamp(-1.0, 1.0)
        } else {
            0.0
        };
        let q = (clamped * i16::MAX as f32).round() as i16;
        out.write_all(&q.to_le_bytes())?;
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn rms(xs: &[f32]) -> f32 {
        if xs.is_empty() {
            return 0.0;
        }
        let sum: f32 = xs.iter().map(|v| v * v).sum();
        (sum / xs.len() as f32).sqrt()
    }

    #[test]
    fn isolates_center_vocal_and_rejects_antiphase_accompaniment() {
        let sr = 48_000u32;
        let n = 4800usize;
        let center_tone: Vec<f32> = (0..n)
            .map(|i| 0.5 * (2.0 * std::f32::consts::PI * 1000.0 * i as f32 / sr as f32).sin())
            .collect();
        let res_center = separate_stems_stereo(&center_tone, &center_tone, sr);
        assert!(rms(&res_center.vocals_pcm) > rms(&res_center.accompaniment_pcm));

        let side_l = center_tone.clone();
        let side_r: Vec<f32> = center_tone.iter().map(|v| -*v).collect();
        let res_side = separate_stems_stereo(&side_l, &side_r, sr);
        assert!(rms(&res_side.vocals_pcm) < 1e-4);
        assert!(rms(&res_side.accompaniment_pcm) > 0.1);
    }

    #[test]
    fn writes_valid_16bit_mono_wav_header_and_samples() {
        let dir = std::env::temp_dir().join("concat-stems-wav-test");
        let wav = dir.join("vocal.wav");
        write_mono_wav_i16(&wav, &[0.0, 0.5, -0.5, 1.0], 48_000).expect("writes wav");
        let bytes = std::fs::read(&wav).expect("reads wav");
        assert_eq!(&bytes[0..4], b"RIFF");
        assert_eq!(&bytes[8..12], b"WAVE");
        assert_eq!(&bytes[36..40], b"data");
        assert_eq!(bytes.len(), 44 + 8);
        let _ = std::fs::remove_dir_all(&dir);
    }
}
