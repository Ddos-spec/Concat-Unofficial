// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah and Concat contributors

//! Text bubbles: the shape a title's background takes when it is not a plain
//! rounded box. Each is drawn here from the box the words sit in, so it fits
//! whatever is written, at any size, in the background's colour.

use tiny_skia::{Path, PathBuilder, Rect};

use super::push_rounded_rect;

/// The bubbles on offer, by the name a document holds, in the order the
/// inspector lists them.
pub const BUBBLES: [&str; 6] = ["speech", "thought", "shout", "ribbon", "tag", "pill"];

/// The outline of bubble `name` round `words`, or `None` for a name this
/// build does not know, which then wears the plain box.
///
/// Every part is wound the same way, clockwise on screen, so that filling
/// with the winding rule makes one solid shape where parts overlap.
pub(crate) fn outline(name: &str, words: Rect) -> Option<Path> {
    let (l, t, r, b) = (words.left(), words.top(), words.right(), words.bottom());
    let (w, h) = (words.width(), words.height());
    let (cx, cy) = (l + w / 2.0, t + h / 2.0);
    let mut path = PathBuilder::new();
    match name {
        "speech" => {
            let grow = h * 0.06;
            let body = Rect::from_ltrb(l - grow, t - grow, r + grow, b + grow)?;
            push_rounded_rect(&mut path, body, h * 0.35);
            // The tail, rooted just inside the bottom edge.
            path.move_to(l + w * 0.18, b);
            path.line_to(l + w * 0.34, b);
            path.line_to(l + w * 0.13, b + h * 0.42);
            path.close();
        }
        "thought" => {
            let body = Rect::from_ltrb(l, t, r, b)?;
            push_rounded_rect(&mut path, body, h * 0.45);
            // The cloud's puffs, along the top and bottom and at each end.
            let puff = h * 0.24;
            let across = (w / (puff * 1.5)).round().clamp(3.0, 24.0) as usize;
            for step in 0..across {
                let x = l + puff + (w - 2.0 * puff) * step as f32 / (across - 1) as f32;
                circle(&mut path, x, t + puff * 0.25, puff);
                circle(&mut path, x, b - puff * 0.25, puff);
            }
            circle(&mut path, l + puff * 0.4, cy, h * 0.3);
            circle(&mut path, r - puff * 0.4, cy, h * 0.3);
            // The thought itself, trailing down to the left.
            circle(&mut path, l + w * 0.14, b + h * 0.46, h * 0.12);
            circle(&mut path, l + w * 0.07, b + h * 0.7, h * 0.07);
        }
        "shout" => {
            const SPIKES: usize = 16;
            let (across, down) = (w / 2.0 * 1.2, h / 2.0 * 1.4);
            for point in 0..2 * SPIKES {
                let angle = point as f32 * std::f32::consts::PI / SPIKES as f32;
                // Tips and valleys in turn, every other tip a little longer.
                let reach = match point % 4 {
                    0 => 1.34,
                    2 => 1.2,
                    _ => 1.0,
                };
                let x = cx + angle.cos() * across * reach;
                let y = cy + angle.sin() * down * reach;
                if point == 0 {
                    path.move_to(x, y);
                } else {
                    path.line_to(x, y);
                }
            }
            path.close();
        }
        "ribbon" => {
            let (out, notch) = (h * 0.6, h * 0.3);
            path.move_to(l - out, t);
            path.line_to(r + out, t);
            path.line_to(r + out - notch, cy);
            path.line_to(r + out, b);
            path.line_to(l - out, b);
            path.line_to(l - out + notch, cy);
            path.close();
        }
        "tag" => {
            let grow = h * 0.12;
            path.move_to(l, t);
            path.line_to(r + grow, t);
            path.line_to(r + grow, b);
            path.line_to(l, b);
            path.line_to(l - h * 0.55, cy);
            path.close();
        }
        "pill" => {
            let body = Rect::from_ltrb(l - h * 0.3, t, r + h * 0.3, b)?;
            push_rounded_rect(&mut path, body, h / 2.0);
        }
        _ => return None,
    }
    path.finish()
}

/// A circle wound as [`push_rounded_rect`] winds.
fn circle(path: &mut PathBuilder, x: f32, y: f32, radius: f32) {
    if let Some(square) = Rect::from_xywh(x - radius, y - radius, 2.0 * radius, 2.0 * radius) {
        push_rounded_rect(path, square, radius);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn every_bubble_holds_the_words_and_an_unknown_one_is_no_shape() {
        let words = Rect::from_xywh(100.0, 100.0, 300.0, 80.0).expect("a box");
        for name in BUBBLES {
            let bounds = outline(name, words).expect(name).bounds();
            assert!(bounds.left() <= words.left(), "{name}");
            assert!(bounds.top() <= words.top(), "{name}");
            assert!(bounds.right() >= words.right(), "{name}");
            assert!(bounds.bottom() >= words.bottom(), "{name}");
        }
        assert!(outline("balloon animal", words).is_none());
    }
}
