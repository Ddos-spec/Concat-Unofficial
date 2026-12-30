// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Ddos-spec and Concat contributors

//! Word-by-word motion: a title painted once and taken apart into one cell a
//! word, which are then put back each frame as the preset has them. The
//! layout is the still title's own, so a word that has finished arriving sits
//! exactly where the still has it. The monitor and the exporter both ask
//! [`Animation::frame`], so what is seen is what is written.

use tiny_skia::{
    Color, FillRule, FilterQuality, Paint, PathBuilder, Pixmap, PixmapPaint, Rect, Transform,
};

use crate::karaoke::TimedWord;
use crate::kinetic::{self, Preset, Sample};
use crate::{
    Error, Fonts, Layers, TitleRun, TitleStyle, WordRect, blur, colour, paint, push_rounded_rect,
    straight_rgba,
};

/// The colour karaoke fills a sung word with.
const SUNG: &str = "#ffd400";
/// The same, for a title that is already that yellow.
const SUNG_OTHERWISE: &str = "#00e5ff";
/// The plate behind the word being said.
const MARKED: &str = "#7c3aed";

/// One word's picture and where it lies on the canvas.
struct Cell {
    art: Pixmap,
    /// The same pixels of the title in the sung colour, for karaoke.
    sung: Option<Pixmap>,
    x: i32,
    y: i32,
    word: WordRect,
}

/// A title ready to be drawn at any instant of its clip.
pub struct Animation {
    width: u32,
    height: u32,
    em: f32,
    /// The background plate, cut to its ink, and where it goes.
    plate: Option<(Pixmap, i32, i32)>,
    cells: Vec<Cell>,
    times: Vec<TimedWord>,
    preset: Preset,
    glow: Color,
}

impl Animation {
    /// Paints `style` for a `width` by `height` frame and takes it apart.
    /// `heard` is when each word was said, where a transcriber heard them,
    /// and `duration` how long the title is on screen, both in seconds.
    pub fn new(
        fonts: &Fonts,
        style: &TitleStyle,
        width: u32,
        height: u32,
        preset: Preset,
        heard: &[(f64, f64, &str)],
        duration: f64,
    ) -> Result<Animation, Error> {
        let (ink, _, words) = paint(fonts, style, width, height, Layers::Ink)?;
        let plate = if colour(&style.background).is_some() {
            inked(&paint(fonts, style, width, height, Layers::Plate)?.0)
        } else {
            None
        };
        // Karaoke's second colour: the fill alone, over the same layout.
        let sung = if preset == Preset::Karaoke {
            let fill = if style.color.eq_ignore_ascii_case(SUNG) {
                SUNG_OTHERWISE
            } else {
                SUNG
            };
            let style = TitleStyle {
                color: fill.to_owned(),
                stroke_width: 0.0,
                shadow: false,
                runs: style
                    .runs
                    .iter()
                    .map(|run| TitleRun {
                        color: None,
                        ..run.clone()
                    })
                    .collect(),
                ..style.clone()
            };
            Some(paint(fonts, &style, width, height, Layers::Ink)?.0)
        } else {
            None
        };
        let em = (style.font_size.clamp(0.005, 1.0) as f32) * height as f32;
        let reach = em * 0.5 + style.stroke_width.max(0.0) as f32 * height as f32;
        let cells = words
            .iter()
            .zip(bounds_of(&words, reach, ink.width(), ink.height()))
            .filter_map(|(word, (x, y, w, h))| {
                // Without its outline and shadow the sung canvas can be the
                // smaller one; both are centred on the frame.
                let sung = sung.as_ref().and_then(|sung| {
                    let dx = (ink.width() as i32 - sung.width() as i32) / 2;
                    let dy = (ink.height() as i32 - sung.height() as i32) / 2;
                    crop(sung, x - dx, y - dy, w, h)
                });
                Some(Cell {
                    art: crop(&ink, x, y, w, h)?,
                    sung,
                    x,
                    y,
                    word: *word,
                })
            })
            .collect();
        Ok(Animation {
            width: ink.width(),
            height: ink.height(),
            em,
            plate,
            cells,
            times: kinetic::word_times(preset, &style.content, heard, duration),
            preset,
            glow: colour(&style.color).unwrap_or(Color::WHITE),
        })
    }

    /// The canvas's size: the still title's.
    pub fn size(&self) -> (u32, u32) {
        (self.width, self.height)
    }

    /// The title `time` seconds into its clip, as straight-alpha RGBA.
    pub fn frame(&self, time: f64) -> Vec<u8> {
        let Some(mut canvas) = Pixmap::new(self.width, self.height) else {
            return Vec::new();
        };
        if let Some((plate, x, y)) = &self.plate {
            stamp(&mut canvas, plate, (*x, *y), Transform::identity(), 1.0);
        }
        let boxes = self.cells.len();
        for (index, cell) in self.cells.iter().enumerate() {
            // A box the line breaker cut out of a longer word shares that
            // word's time.
            let timed = self.times.get(index * self.times.len() / boxes.max(1));
            self.draw(&mut canvas, cell, timed, time);
        }
        straight_rgba(&canvas)
    }

    fn draw(&self, canvas: &mut Pixmap, cell: &Cell, word: Option<&TimedWord>, time: f64) {
        let follows = self.preset.follows_speech();
        let sample = word
            .filter(|word| !follows || time >= word.start)
            .and_then(|word| kinetic::sample(self.preset, word, time));
        let Some(sample) = sample else {
            // Not timed, or waiting to be said: the word as the still has it.
            stamp(
                canvas,
                &cell.art,
                (cell.x, cell.y),
                Transform::identity(),
                1.0,
            );
            return;
        };
        let alpha = sample.alpha as f32;
        if alpha <= 0.0 || (sample.reveal <= 0.0 && !follows) {
            return;
        }
        let place = place_of(cell, &sample, self.em);
        if sample.plate > 0.0 {
            self.mark(canvas, cell, sample.plate as f32);
        }
        if sample.glow > 0.0 {
            let radius = (self.em * 0.12).round().max(1.0) as usize;
            if let Some((halo, pad)) = softened(&cell.art, radius, Some(self.glow)) {
                let at = (cell.x - pad, cell.y - pad);
                let strength = sample.glow as f32;
                // Twice over, so a thin stroke still glows.
                stamp(canvas, &halo, at, place, strength);
                stamp(canvas, &halo, at, place, strength);
            }
        }
        let radius = (sample.blur as f32 * self.em).round() as usize;
        if radius > 0
            && let Some((soft, pad)) = softened(&cell.art, radius, None)
        {
            stamp(canvas, &soft, (cell.x - pad, cell.y - pad), place, alpha);
        } else if self.preset == Preset::Typewriter && sample.reveal < 1.0 {
            if let Some(part) = revealed(&cell.art, cell, sample.reveal) {
                stamp(canvas, &part, (cell.x, cell.y), place, alpha);
            }
        } else {
            stamp(canvas, &cell.art, (cell.x, cell.y), place, alpha);
        }
        if let Some(sung) = &cell.sung
            && let Some(part) = revealed(sung, cell, sample.reveal)
        {
            stamp(canvas, &part, (cell.x, cell.y), place, alpha);
        }
    }

    /// The highlight behind a word.
    fn mark(&self, canvas: &mut Pixmap, cell: &Cell, strength: f32) {
        let air = self.em * 0.12;
        let word = cell.word;
        let Some(rect) = Rect::from_xywh(
            word.x as f32 - air,
            word.y as f32,
            word.width as f32 + 2.0 * air,
            word.height as f32,
        ) else {
            return;
        };
        let Some(mut fill) = colour(MARKED) else {
            return;
        };
        fill.apply_opacity(strength.clamp(0.0, 1.0));
        let mut ink = Paint {
            anti_alias: true,
            ..Paint::default()
        };
        ink.set_color(fill);
        let mut path = PathBuilder::new();
        push_rounded_rect(&mut path, rect, air * 1.5);
        if let Some(path) = path.finish() {
            canvas.fill_path(&path, &ink, FillRule::Winding, Transform::identity(), None);
        }
    }
}

/// Scale about the word's middle, then lift or drop it.
fn place_of(cell: &Cell, sample: &Sample, em: f32) -> Transform {
    let scale = sample.scale as f32;
    let cx = cell.word.x as f32 + cell.word.width as f32 / 2.0;
    let cy = cell.word.y as f32 + cell.word.height as f32 / 2.0;
    Transform::from_row(
        scale,
        0.0,
        0.0,
        scale,
        cx - scale * cx,
        cy - scale * cy + sample.y as f32 * em,
    )
}

fn stamp(canvas: &mut Pixmap, art: &Pixmap, at: (i32, i32), place: Transform, opacity: f32) {
    let quality = if place == Transform::identity() {
        FilterQuality::Nearest
    } else {
        FilterQuality::Bilinear
    };
    let how = PixmapPaint {
        opacity: opacity.clamp(0.0, 1.0),
        quality,
        ..PixmapPaint::default()
    };
    canvas.draw_pixmap(at.0, at.1, art.as_ref(), &how, place, None);
}

/// The cell from its left edge up to `reveal` of the way across its word.
fn revealed(art: &Pixmap, cell: &Cell, reveal: f64) -> Option<Pixmap> {
    if reveal >= 1.0 {
        return Some(art.clone());
    }
    if reveal <= 0.0 {
        return None;
    }
    let edge = cell.word.x - cell.x + (cell.word.width as f64 * reveal).round() as i32;
    let edge = edge.clamp(0, art.width() as i32) as usize;
    let mut part = art.clone();
    let width = part.width() as usize;
    for row in part.data_mut().chunks_exact_mut(width * 4) {
        row[edge * 4..].fill(0);
    }
    Some(part)
}

/// A blurred copy with room round it for the blur, recoloured when a colour
/// is given; returns the room added on each side.
fn softened(art: &Pixmap, radius: usize, tint: Option<Color>) -> Option<(Pixmap, i32)> {
    let pad = 2 * radius as u32;
    let mut out = Pixmap::new(art.width() + 2 * pad, art.height() + 2 * pad)?;
    stamp(
        &mut out,
        art,
        (pad as i32, pad as i32),
        Transform::identity(),
        1.0,
    );
    if let Some(tint) = tint {
        let tint = tint.to_color_u8();
        for pixel in out.data_mut().chunks_exact_mut(4) {
            let alpha = u16::from(pixel[3]);
            // Premultiplied, as the canvas is.
            let over = |channel: u8| (u16::from(channel) * alpha / 255) as u8;
            pixel[0] = over(tint.red());
            pixel[1] = over(tint.green());
            pixel[2] = over(tint.blue());
        }
    }
    blur(&mut out, radius);
    Some((out, pad as i32))
}

/// `art` cut to the pixels that show, and where the cut was; none when it
/// is clear all over. A title's plate is a small part of a frame.
fn inked(art: &Pixmap) -> Option<(Pixmap, i32, i32)> {
    let width = art.width() as usize;
    let mut edges: Option<(usize, usize, usize, usize)> = None;
    for (at, pixel) in art.data().chunks_exact(4).enumerate() {
        if pixel[3] > 0 {
            let (x, y) = (at % width, at / width);
            let (l, t, r, b) = edges.unwrap_or((x, y, x, y));
            edges = Some((l.min(x), t.min(y), r.max(x), b.max(y)));
        }
    }
    let (l, t, r, b) = edges?;
    let cut = crop(
        art,
        l as i32,
        t as i32,
        (r - l + 1) as u32,
        (b - t + 1) as u32,
    )?;
    Some((cut, l as i32, t as i32))
}

/// A `width` by `height` copy of `art` from `(x, y)`; what lies outside
/// `art` is transparent.
fn crop(art: &Pixmap, x: i32, y: i32, width: u32, height: u32) -> Option<Pixmap> {
    let mut out = Pixmap::new(width, height)?;
    let (art_w, art_h) = (art.width() as i32, art.height() as i32);
    let from = x.max(0);
    let to = (x + width as i32).min(art_w);
    if from >= to {
        return Some(out);
    }
    let length = (to - from) as usize * 4;
    for row in y.max(0)..(y + height as i32).min(art_h) {
        let source = (row * art_w + from) as usize * 4;
        let target = ((row - y) * width as i32 + from - x) as usize * 4;
        out.data_mut()[target..target + length]
            .copy_from_slice(&art.data()[source..source + length]);
    }
    Some(out)
}

/// Each word's cell as `(x, y, width, height)`: its box, out to `reach`, but
/// never past the middle of the gap to a neighbour, so no pixel is in two.
fn bounds_of(words: &[WordRect], reach: f32, width: u32, height: u32) -> Vec<(i32, i32, u32, u32)> {
    let reach = reach.ceil() as i32;
    let right = |word: &WordRect| word.x + word.width as i32;
    let bottom = |word: &WordRect| word.y + word.height as i32;
    words
        .iter()
        .map(|word| {
            let mut left = (word.x - reach).max(0);
            let mut end = (right(word) + reach).min(width as i32);
            let mut top = (word.y - reach).max(0);
            let mut foot = (bottom(word) + reach).min(height as i32);
            for other in words {
                if other.y == word.y {
                    if other.x < word.x {
                        left = left.max((right(other) + word.x) / 2);
                    } else if other.x > word.x {
                        end = end.min((right(word) + other.x) / 2);
                    }
                } else if other.y < word.y {
                    top = top.max((bottom(other) + word.y) / 2);
                } else {
                    foot = foot.min((bottom(word) + other.y) / 2);
                }
            }
            (
                left,
                top,
                (end - left).max(1) as u32,
                (foot - top).max(1) as u32,
            )
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn style(content: &str) -> TitleStyle {
        TitleStyle {
            content: content.to_owned(),
            font_family: crate::BUNDLED_FAMILY.to_owned(),
            font_size: 0.12,
            font_weight: 700.0,
            italic: false,
            underline: false,
            strikethrough: false,
            color: "#ffffff".to_owned(),
            align: crate::Align::Center,
            stroke_width: 0.004,
            stroke_color: "#000000".to_owned(),
            shadow: true,
            glow: String::new(),
            curve: 0.0,
            bubble: String::new(),
            background: "#20408080".to_owned(),
            background_radius: 0.01,
            background_padding_x: 0.03,
            background_padding_y: 0.02,
            line_height: 1.2,
            max_width: 0.0,
            max_height: 0.0,
            tracking: 0.0,
            runs: Vec::new(),
        }
    }

    #[test]
    fn cells_never_overlap() {
        let word = |x, y| WordRect {
            x,
            y,
            width: 40,
            height: 20,
        };
        let cells = bounds_of(&[word(10, 10), word(60, 10), word(10, 34)], 16.0, 200, 100);
        for (i, a) in cells.iter().enumerate() {
            for b in &cells[i + 1..] {
                let apart = a.0 + a.2 as i32 <= b.0
                    || b.0 + b.2 as i32 <= a.0
                    || a.1 + a.3 as i32 <= b.1
                    || b.1 + b.3 as i32 <= a.1;
                assert!(apart, "{a:?} {b:?}");
            }
        }
    }

    #[test]
    fn every_preset_ends_near_or_over_the_still_and_moves_before_that() {
        let fonts = Fonts::new();
        let style = style("two words");
        let still = crate::render_frame(&fonts, &style, 320, 180).expect("paints");
        for preset in Preset::ALL {
            let animation =
                Animation::new(&fonts, &style, 320, 180, preset, &[], 4.0).expect("takes apart");
            assert_eq!(animation.size(), (still.width, still.height));
            assert_eq!(animation.frame(0.05).len(), still.rgba.len());
            let moves = [0.05, 0.3]
                .iter()
                .any(|time| animation.frame(*time) != still.rgba);
            assert!(moves, "{preset:?} moves");
        }
        let done = Animation::new(&fonts, &style, 320, 180, Preset::Fade, &[], 4.0)
            .expect("takes apart")
            .frame(3.0);
        let off = done
            .iter()
            .zip(&still.rgba)
            .filter(|(a, b)| a.abs_diff(**b) > 3)
            .count();
        assert!(off * 100 < done.len(), "{off} of {} differ", done.len());
    }
}
