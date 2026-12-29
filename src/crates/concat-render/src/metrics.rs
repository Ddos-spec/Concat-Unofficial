// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah and Concat contributors

//! How alike two frames are, as a number: what the parity suite holds the
//! GPU to, and what a benchmark reports.
//!
//! [`ssim`] is the structural similarity index over the luminance, on
//! 8×8 windows, the usual constants: one for identical pictures, near
//! zero for unrelated ones. It forgives a rounding and a resampling's
//! blur and does not forgive a missing layer, a wrong placement or a
//! shader that did something else, which is the distinction a parity
//! check needs.

use concat_core::frame::{BYTES_PER_PIXEL, Frame};

/// The window the index is averaged over, a side.
const WINDOW: usize = 8;

/// The structural similarity of `a` and `b`, `0..=1`; zero when their
/// sizes differ, one when they are the same picture.
pub fn ssim(a: &Frame, b: &Frame) -> f64 {
    if a.width() != b.width() || a.height() != b.height() || a.width() == 0 || a.height() == 0 {
        return 0.0;
    }
    let (width, height) = (a.width() as usize, a.height() as usize);
    let luma = |frame: &Frame| -> Vec<f64> {
        frame
            .pixels()
            .chunks_exact(BYTES_PER_PIXEL)
            .map(|px| {
                0.2126 * f64::from(px[0]) + 0.7152 * f64::from(px[1]) + 0.0722 * f64::from(px[2])
            })
            .collect()
    };
    let (la, lb) = (luma(a), luma(b));
    let (c1, c2) = ((0.01f64 * 255.0).powi(2), (0.03f64 * 255.0).powi(2));
    let mut total = 0.0;
    let mut windows = 0.0;
    let step = WINDOW.min(width).min(height).max(1);
    for y in (0..height).step_by(step) {
        for x in (0..width).step_by(step) {
            let (w, h) = (step.min(width - x), step.min(height - y));
            let n = (w * h) as f64;
            let (mut ma, mut mb) = (0.0, 0.0);
            for row in y..y + h {
                for col in x..x + w {
                    ma += la[row * width + col];
                    mb += lb[row * width + col];
                }
            }
            ma /= n;
            mb /= n;
            let (mut va, mut vb, mut cov) = (0.0, 0.0, 0.0);
            for row in y..y + h {
                for col in x..x + w {
                    let (da, db) = (la[row * width + col] - ma, lb[row * width + col] - mb);
                    va += da * da;
                    vb += db * db;
                    cov += da * db;
                }
            }
            let denominator = if n > 1.0 { n - 1.0 } else { 1.0 };
            va /= denominator;
            vb /= denominator;
            cov /= denominator;
            total += ((2.0 * ma * mb + c1) * (2.0 * cov + c2))
                / ((ma * ma + mb * mb + c1) * (va + vb + c2));
            windows += 1.0;
        }
    }
    (total / windows).clamp(0.0, 1.0)
}

/// Display-space color scope counts, bounded independently of source dimensions.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ColorScopes {
    /// RGB histograms, 256 bins per channel.
    pub histogram: [[u32; 256]; 3],
    /// 128 horizontal positions by 256 luma bins (low values at index 0).
    pub waveform: Vec<u32>,
    /// 128 x 128 chroma plane (Cb horizontal, Cr vertical).
    pub vectorscope: Vec<u32>,
    /// Number of sampled nontransparent pixels.
    pub samples: u32,
}

impl ColorScopes {
    /// Compute scopes from an SDR eight-bit composited frame.
    /// Deep/HDR frames must first be mapped to the intended display signal.
    pub fn from_frame(frame: &Frame) -> Option<Self> {
        if frame.depth() != concat_core::frame::Depth::Eight
            || frame.width() == 0
            || frame.height() == 0
        {
            return None;
        }
        let mut out = Self {
            histogram: [[0; 256]; 3],
            waveform: vec![0; 128 * 256],
            vectorscope: vec![0; 128 * 128],
            samples: 0,
        };
        let width = frame.width() as usize;
        let height = frame.height() as usize;
        let sx = width.div_ceil(512).max(1);
        let sy = height.div_ceil(288).max(1);
        let pixels = frame.pixels();
        for y in (0..height).step_by(sy) {
            for x in (0..width).step_by(sx) {
                let p = (y * width + x) * BYTES_PER_PIXEL;
                let pixel = pixels.get(p..p + 4)?;
                if pixel[3] == 0 {
                    continue;
                }
                for (channel, &value) in pixel[..3].iter().enumerate() {
                    out.histogram[channel][value as usize] += 1;
                }
                let [r, g, b] = [
                    f64::from(pixel[0]),
                    f64::from(pixel[1]),
                    f64::from(pixel[2]),
                ];
                let luma = 0.2126 * r + 0.7152 * g + 0.0722 * b;
                let x_bin = x * 128 / width;
                let y_bin = luma.round().clamp(0.0, 255.0) as usize;
                out.waveform[y_bin * 128 + x_bin] += 1;
                let cb = ((b - luma) / 1.8556 / 255.0 + 0.5) * 127.0;
                let cr = ((r - luma) / 1.5748 / 255.0 + 0.5) * 127.0;
                let u = cb.round().clamp(0.0, 127.0) as usize;
                let v = cr.round().clamp(0.0, 127.0) as usize;
                out.vectorscope[v * 128 + u] += 1;
                out.samples += 1;
            }
        }
        Some(out)
    }
}

#[cfg(test)]
mod scope_tests {
    use super::*;
    #[test]
    fn histogram_and_scopes_conserve_samples() {
        let mut f = Frame::black(4, 2);
        f.fill([255, 0, 0, 255]);
        f.set_pixel(0, 0, [0, 0, 0, 0]);
        let scope = ColorScopes::from_frame(&f).unwrap();
        assert_eq!(scope.samples, 7);
        assert_eq!(scope.histogram[0][255], 7);
        assert_eq!(scope.histogram[1][0], 7);
        assert_eq!(scope.waveform.iter().sum::<u32>(), 7);
        assert_eq!(scope.vectorscope.iter().sum::<u32>(), 7);
        let max = scope.vectorscope.iter().position(|&n| n == 7).unwrap();
        assert!(max / 128 > 100 && max % 128 < 64);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn gradient(width: u32, height: u32, seed: u8) -> Frame {
        let mut frame = Frame::black(width, height);
        for y in 0..height {
            for x in 0..width {
                let v = (x * 7 + y * 3 + u32::from(seed)) % 256;
                frame.set_pixel(x, y, [v as u8, (v / 2) as u8, 255 - v as u8, 255]);
            }
        }
        frame
    }

    #[test]
    fn the_same_picture_is_one_and_a_different_size_is_zero() {
        let a = gradient(32, 24, 0);
        assert!((ssim(&a, &a) - 1.0).abs() < 1e-9);
        assert_eq!(ssim(&a, &gradient(16, 24, 0)), 0.0);
        assert_eq!(ssim(&Frame::black(0, 0), &Frame::black(0, 0)), 0.0);
    }

    #[test]
    fn a_rounding_is_forgiven_and_a_missing_layer_is_not() {
        let a = gradient(32, 32, 0);
        let mut rounded = a.clone();
        for px in rounded.pixels_mut().chunks_exact_mut(4) {
            px[0] = px[0].saturating_add(1);
        }
        assert!(ssim(&a, &rounded) > 0.99, "{}", ssim(&a, &rounded));
        assert!(ssim(&a, &Frame::black(32, 32)) < 0.5);
        let mut flat = Frame::black(32, 32);
        flat.fill([128, 128, 128, 255]);
        assert!(ssim(&a, &flat) < 0.9);
        // A window smaller than eight a side still counts.
        let tiny = gradient(3, 5, 0);
        assert!((ssim(&tiny, &tiny) - 1.0).abs() < 1e-9);
    }
}
