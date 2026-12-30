// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 CipCit contributors

//! Colour scopes of one frame: the histogram, the luma waveform and the
//! vectorscope, each drawn here into a small RGBA picture.

/// The histogram's picture, in pixels.
pub const HISTOGRAM: (u32, u32) = (256, 128);
/// The waveform's picture, in pixels.
pub const WAVEFORM: (u32, u32) = (256, 128);
/// The vectorscope's picture, in pixels.
pub const VECTORSCOPE: (u32, u32) = (128, 128);

/// The ground every scope is drawn on.
const GROUND: [u8; 4] = [14, 14, 16, 255];
/// The graticule's lines.
const LINE: [u8; 4] = [70, 70, 78, 255];

/// One frame's three scopes, as RGBA bytes of the sizes above.
pub struct Scopes {
    /// Red, green and blue counts by value, laid over one another.
    pub histogram: Vec<u8>,
    /// Luma by column: the picture's left is the scope's left, white at the
    /// top.
    pub waveform: Vec<u8>,
    /// Chroma: BT.709 Cb to the right and Cr upwards, grey in the middle.
    pub vectorscope: Vec<u8>,
}

fn ground((width, height): (u32, u32)) -> Vec<u8> {
    GROUND.repeat((width * height) as usize)
}

fn put(picture: &mut [u8], width: u32, x: u32, y: u32, colour: [u8; 4]) {
    let at = ((y * width + x) * 4) as usize;
    if let Some(pixel) = picture.get_mut(at..at + 4) {
        pixel.copy_from_slice(&colour);
    }
}

/// BT.709 luma of an RGB pixel, `0..=255`.
fn luma(r: u8, g: u8, b: u8) -> f32 {
    0.2126 * f32::from(r) + 0.7152 * f32::from(g) + 0.0722 * f32::from(b)
}

fn histogram(rgba: &[u8]) -> Vec<u8> {
    let (width, height) = HISTOGRAM;
    let mut counts = [[0u32; 256]; 3];
    for pixel in rgba.chunks_exact(4) {
        for (channel, count) in counts.iter_mut().enumerate() {
            count[usize::from(pixel[channel])] += 1;
        }
    }
    let most = counts.iter().flatten().copied().max().unwrap_or(0).max(1);
    let mut picture = ground(HISTOGRAM);
    for x in 0..width {
        // The square root lifts the thin ends of the range into sight.
        let tall = |channel: usize| {
            ((counts[channel][x as usize] as f32 / most as f32).sqrt() * height as f32).round()
                as u32
        };
        let bars = [tall(0), tall(1), tall(2)];
        for y in 0..height {
            let from_floor = height - y;
            let on = bars.map(|bar| from_floor <= bar);
            if on.contains(&true) {
                let value = on.map(|lit| if lit { 220 } else { 30 });
                put(
                    &mut picture,
                    width,
                    x,
                    y,
                    [value[0], value[1], value[2], 255],
                );
            }
        }
    }
    picture
}

fn waveform(rgba: &[u8], frame_width: usize) -> Vec<u8> {
    let (width, height) = WAVEFORM;
    let mut counts = vec![0u32; (width * height) as usize];
    let frame_width = frame_width.max(1);
    for (at, pixel) in rgba.chunks_exact(4).enumerate() {
        let x = ((at % frame_width) * width as usize / frame_width) as u32;
        let level = luma(pixel[0], pixel[1], pixel[2]) / 255.0;
        let y = height - 1 - (level * (height - 1) as f32).round() as u32;
        counts[(y * width + x.min(width - 1)) as usize] += 1;
    }
    // How many pixels feed one column: a twelfth of them on one level is
    // already full brightness.
    let per_column = (rgba.len() / 4) as f32 / width as f32;
    let mut picture = ground(WAVEFORM);
    for level in [0, height / 4, height / 2, 3 * height / 4, height - 1] {
        for x in 0..width {
            put(&mut picture, width, x, level, LINE);
        }
    }
    for y in 0..height {
        for x in 0..width {
            let count = counts[(y * width + x) as usize];
            if count > 0 {
                let strength = (count as f32 * 12.0 / per_column.max(1.0)).clamp(0.25, 1.0);
                let lit = (strength * 255.0) as u8;
                put(&mut picture, width, x, y, [lit / 2, lit, lit / 2, 255]);
            }
        }
    }
    picture
}

/// Where a colour falls on the vectorscope.
fn chroma_point(r: u8, g: u8, b: u8) -> (u32, u32) {
    let (r, g, b) = (f32::from(r), f32::from(g), f32::from(b));
    let cb = -0.114_572 * r - 0.385_428 * g + 0.5 * b;
    let cr = 0.5 * r - 0.454_153 * g - 0.045_847 * b;
    let (width, height) = VECTORSCOPE;
    let half = (width / 2) as f32;
    let x = (half + cb / 127.5 * (half - 1.0)).round();
    let y = ((height / 2) as f32 - cr / 127.5 * (half - 1.0)).round();
    (
        (x.max(0.0) as u32).min(width - 1),
        (y.max(0.0) as u32).min(height - 1),
    )
}

fn vectorscope(rgba: &[u8]) -> Vec<u8> {
    let (width, height) = VECTORSCOPE;
    let mut counts = vec![0u32; (width * height) as usize];
    for pixel in rgba.chunks_exact(4) {
        let (x, y) = chroma_point(pixel[0], pixel[1], pixel[2]);
        counts[(y * width + x) as usize] += 1;
    }
    let mut picture = ground(VECTORSCOPE);
    for at in 0..width {
        put(&mut picture, width, at, height / 2, LINE);
        put(&mut picture, width, width / 2, at, LINE);
    }
    let most = counts.iter().copied().max().unwrap_or(0).max(1);
    for y in 0..height {
        for x in 0..width {
            let count = counts[(y * width + x) as usize];
            if count > 0 {
                // Logarithmic: one pixel of a colour still shows.
                let strength = (f64::from(count).ln_1p() / f64::from(most).ln_1p()) as f32;
                let lit = 90 + (strength * 165.0) as u8;
                put(&mut picture, width, x, y, [lit, lit, lit, 255]);
            }
        }
    }
    picture
}

/// The scopes of a frame of `frame_width` pixels a row, as RGBA bytes.
pub fn read(rgba: &[u8], frame_width: u32) -> Scopes {
    Scopes {
        histogram: histogram(rgba),
        waveform: waveform(rgba, frame_width as usize),
        vectorscope: vectorscope(rgba),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn pixel(picture: &[u8], width: u32, x: u32, y: u32) -> [u8; 4] {
        let at = ((y * width + x) * 4) as usize;
        picture[at..at + 4].try_into().unwrap()
    }

    fn flat(colour: [u8; 3]) -> Vec<u8> {
        [colour[0], colour[1], colour[2], 255].repeat(64 * 32)
    }

    #[test]
    fn a_red_frame_counts_red_at_the_top_of_its_range() {
        let scopes = read(&flat([255, 0, 0]), 64);
        let (width, height) = HISTOGRAM;
        let floor = height - 1;
        assert_eq!(
            pixel(&scopes.histogram, width, 255, floor),
            [220, 30, 30, 255]
        );
        assert_eq!(
            pixel(&scopes.histogram, width, 0, floor),
            [30, 220, 220, 255]
        );
        assert_eq!(pixel(&scopes.histogram, width, 128, floor), GROUND);
        // Red sits above the middle of the vectorscope, grey in it.
        let (x, y) = chroma_point(255, 0, 0);
        assert!(y < VECTORSCOPE.1 / 2 && x < VECTORSCOPE.0 / 2);
        assert_eq!(chroma_point(128, 128, 128), (64, 64));
        assert_ne!(pixel(&scopes.vectorscope, VECTORSCOPE.0, x, y), GROUND);
    }

    #[test]
    fn the_waveform_puts_white_at_the_top_and_black_at_the_floor() {
        let mut frame = flat([0, 0, 0]);
        // The right half white.
        for (at, pixel) in frame.chunks_exact_mut(4).enumerate() {
            if at % 64 >= 32 {
                pixel[..3].fill(255);
            }
        }
        let scopes = read(&frame, 64);
        let (width, height) = WAVEFORM;
        let lit = |x, y| pixel(&scopes.waveform, width, x, y)[1] > 200;
        assert!(lit(0, height - 1), "black on the left is at the floor");
        assert!(lit(128, 0), "white on the right is at the top");
        assert!(!lit(0, 0) && !lit(128, height - 1));
    }
}
