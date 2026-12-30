// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 CipCit contributors

//! Drawing over the picture: strokes made on a board of the frame's shape,
//! drawn into a see-through PNG in the project's `drawings` folder and laid
//! over the video as a picture clip.

use std::fmt::Write as _;
use std::path::PathBuf;
use std::rc::Rc;

use slint::{Model as _, VecModel};

use super::*;
use crate::panes::stickers::lane_above;
use crate::ui::DoodleStrokeData;

/// The pen's colours.
const COLOURS: [[u8; 3]; 8] = [
    [255, 255, 255],
    [20, 20, 22],
    [255, 59, 48],
    [255, 149, 0],
    [255, 214, 10],
    [48, 209, 88],
    [10, 132, 255],
    [255, 55, 145],
];
/// The pen's widths, as shares of the picture's longer side.
const WIDTHS: [f32; 3] = [0.006, 0.015, 0.035];
/// The longest side a drawing is saved at.
const LONG_SIDE: u32 = 1920;

/// One stroke of the pen.
#[derive(Clone, Debug, PartialEq)]
pub struct Stroke {
    /// Where it went, as shares of the board's width and height.
    points: Vec<(f32, f32)>,
    colour: [u8; 3],
    /// As a share of the longer side.
    width: f32,
}

/// The drawing sheet's state.
#[derive(Default)]
pub struct DoodlePanel {
    open: bool,
    drawing: bool,
    strokes: Vec<Stroke>,
    colour: usize,
    size: usize,
    /// The board's width over its height.
    aspect: f32,
    /// The frame the board shows under the pen.
    backdrop: slint::Image,
    /// The window's copy of the strokes, changed a row at a time so the
    /// pen stays quick.
    shown: Rc<VecModel<DoodleStrokeData>>,
}

/// A stroke as path commands on a board 1000 high and `aspect` times wide.
fn commands(stroke: &Stroke, aspect: f32) -> String {
    let mut path = String::new();
    for (index, (x, y)) in stroke.points.iter().enumerate() {
        let verb = if index == 0 { 'M' } else { 'L' };
        let _ = write!(path, "{verb} {:.1} {:.1} ", x * aspect * 1000.0, y * 1000.0);
    }
    // A tap is a dot: a line of next to no length, with round ends.
    if let [(x, y)] = stroke.points[..] {
        let _ = write!(path, "L {:.1} {:.1}", x * aspect * 1000.0 + 0.1, y * 1000.0);
    }
    path
}

fn colour_of([r, g, b]: [u8; 3]) -> slint::Color {
    slint::Color::from_rgb_u8(r, g, b)
}

impl DoodlePanel {
    fn row(&self, stroke: &Stroke) -> DoodleStrokeData {
        DoodleStrokeData {
            path: commands(stroke, self.aspect).into(),
            colour: colour_of(stroke.colour),
            width: stroke.width,
        }
    }

    fn press(&mut self, x: f32, y: f32) {
        if !self.open {
            return;
        }
        self.drawing = true;
        self.strokes.push(Stroke {
            points: vec![(x.clamp(0.0, 1.0), y.clamp(0.0, 1.0))],
            colour: COLOURS[self.colour.min(COLOURS.len() - 1)],
            width: WIDTHS[self.size.min(WIDTHS.len() - 1)],
        });
        if let Some(stroke) = self.strokes.last() {
            self.shown.push(self.row(stroke));
        }
    }

    fn draw_to(&mut self, x: f32, y: f32) {
        if !self.drawing {
            return;
        }
        let at = (x.clamp(0.0, 1.0), y.clamp(0.0, 1.0));
        let Some(stroke) = self.strokes.last_mut() else {
            return;
        };
        // A point on top of the last one adds nothing but length to the path.
        if stroke
            .points
            .last()
            .is_some_and(|last| (last.0 - at.0).abs() + (last.1 - at.1).abs() < 0.002)
        {
            return;
        }
        stroke.points.push(at);
        let index = self.strokes.len() - 1;
        let row = self.row(&self.strokes[index]);
        if index < self.shown.row_count() {
            self.shown.set_row_data(index, row);
        }
    }

    fn undo(&mut self) {
        self.drawing = false;
        if self.strokes.pop().is_some() && self.shown.row_count() > 0 {
            self.shown.remove(self.shown.row_count() - 1);
        }
    }

    fn clear(&mut self) {
        self.drawing = false;
        self.strokes.clear();
        self.shown.set_vec(Vec::new());
    }

    /// What the window shows of the sheet.
    pub fn publish(&self, app: &App) {
        let sheet = app.global::<crate::ui::Doodle>();
        sheet.set_open(self.open);
        if !self.open {
            return;
        }
        sheet.set_strokes(self.shown.clone().into());
        sheet.set_aspect(self.aspect);
        sheet.set_backdrop(self.backdrop.clone());
        sheet.set_colour(self.colour as i32);
        sheet.set_size(self.size as i32);
        let colours: Vec<slint::Color> = COLOURS.iter().copied().map(colour_of).collect();
        sheet.set_colours(Rc::new(VecModel::from(colours)).into());
    }
}

/// How far `point` is from the line between `from` and `to`.
fn distance(point: (f32, f32), from: (f32, f32), to: (f32, f32)) -> f32 {
    let (dx, dy) = (to.0 - from.0, to.1 - from.1);
    let length = dx * dx + dy * dy;
    let along = if length > 0.0 {
        (((point.0 - from.0) * dx + (point.1 - from.1) * dy) / length).clamp(0.0, 1.0)
    } else {
        0.0
    };
    (point.0 - from.0 - along * dx).hypot(point.1 - from.1 - along * dy)
}

/// The strokes on a see-through picture of `width` by `height`, as straight
/// RGBA: round pens, their edges softened over one pixel.
pub fn rasterize(strokes: &[Stroke], width: u32, height: u32) -> Vec<u8> {
    let (w, h) = (width as usize, height as usize);
    let mut picture = vec![0u8; w * h * 4];
    // One stroke's cover at a time, so a stroke crossing itself is not
    // painted twice.
    let mut cover = vec![0.0f32; w * h];
    let long = width.max(height) as f32;
    for stroke in strokes {
        let radius = (stroke.width * long / 2.0).max(0.5);
        let at = |(x, y): (f32, f32)| (x * width as f32, y * height as f32);
        let mut bounds: Option<(usize, usize, usize, usize)> = None;
        // A tap is one point: a segment of no length.
        let dot = stroke
            .points
            .first()
            .filter(|_| stroke.points.len() == 1)
            .map(|&point| (point, point));
        let segments = stroke
            .points
            .windows(2)
            .map(|pair| (pair[0], pair[1]))
            .chain(dot);
        for (from, to) in segments {
            let (from, to) = (at(from), at(to));
            let reach = radius + 1.0;
            let left = (from.0.min(to.0) - reach).max(0.0) as usize;
            let top = (from.1.min(to.1) - reach).max(0.0) as usize;
            let right = ((from.0.max(to.0) + reach).ceil().max(0.0) as usize).min(w);
            let bottom = ((from.1.max(to.1) + reach).ceil().max(0.0) as usize).min(h);
            for y in top..bottom {
                for x in left..right {
                    let centre = (x as f32 + 0.5, y as f32 + 0.5);
                    let inside = (radius + 0.5 - distance(centre, from, to)).clamp(0.0, 1.0);
                    let held = &mut cover[y * w + x];
                    *held = held.max(inside);
                }
            }
            bounds = Some(bounds.map_or((left, top, right, bottom), |b| {
                (b.0.min(left), b.1.min(top), b.2.max(right), b.3.max(bottom))
            }));
        }
        let Some((left, top, right, bottom)) = bounds else {
            continue;
        };
        for y in top..bottom {
            for x in left..right {
                let ink = std::mem::take(&mut cover[y * w + x]);
                if ink <= 0.0 {
                    continue;
                }
                let pixel = &mut picture[(y * w + x) * 4..(y * w + x) * 4 + 4];
                let under = f32::from(pixel[3]) / 255.0;
                let out = ink + under * (1.0 - ink);
                for (value, pen) in pixel.iter_mut().zip(stroke.colour) {
                    let mixed =
                        (f32::from(pen) * ink + f32::from(*value) * under * (1.0 - ink)) / out;
                    *value = mixed.round() as u8;
                }
                pixel[3] = (out * 255.0).round() as u8;
            }
        }
    }
    picture
}

/// The size a drawing over a `width` by `height` picture is saved at.
fn drawing_size((width, height): (u32, u32)) -> (u32, u32) {
    let long = width.max(height).max(1);
    let held = long.min(LONG_SIDE);
    let side = |side: u32| ((u64::from(side) * u64::from(held) / u64::from(long)) as u32).max(1);
    (side(width), side(height))
}

impl Studio {
    /// Opens the drawing sheet over the frame under the playhead.
    pub fn doodle_open(&mut self) {
        if self.session.is_none() {
            return;
        }
        if self.playing {
            self.pause();
        }
        self.close_source();
        let (width, height) = self.output_size();
        self.doodle.clear();
        self.doodle.aspect = width.max(1) as f32 / height.max(1) as f32;
        self.doodle.open = true;
        self.doodle.backdrop = self.monitor.image.clone();
    }

    /// Takes the drawing sheet down, leaving nothing behind.
    pub fn doodle_close(&mut self) {
        self.doodle.open = false;
        self.doodle.clear();
    }

    /// The pen put to the board.
    pub fn doodle_press(&mut self, x: f32, y: f32) {
        self.doodle.press(x, y);
    }

    /// The pen drawn on.
    pub fn doodle_move(&mut self, x: f32, y: f32) {
        self.doodle.draw_to(x, y);
    }

    /// The pen lifted.
    pub fn doodle_release(&mut self) {
        self.doodle.drawing = false;
    }

    /// Takes the last stroke back.
    pub fn doodle_undo(&mut self) {
        self.doodle.undo();
    }

    /// Wipes the board.
    pub fn doodle_clear(&mut self) {
        self.doodle.clear();
    }

    /// Picks the pen's colour.
    pub fn doodle_colour(&mut self, index: usize) {
        self.doodle.colour = index.min(COLOURS.len() - 1);
    }

    /// Picks the pen's width.
    pub fn doodle_size(&mut self, index: usize) {
        self.doodle.size = index.min(WIDTHS.len() - 1);
    }

    /// Saves the drawing and lays it over the picture at the playhead.
    pub fn doodle_add(&mut self) {
        if self.doodle.strokes.is_empty() {
            return;
        }
        match self.save_drawing() {
            Ok(media_id) => {
                self.lay_drawing(media_id);
                self.doodle_close();
            }
            Err(error) => self.notify(&error, true),
        }
    }

    /// The drawing as a PNG in the project's folder, imported into the bin.
    fn save_drawing(&mut self) -> Result<String, String> {
        let project = self
            .session
            .as_ref()
            .map(|session| PathBuf::from(session.path()))
            .ok_or_else(|| t("sounds.openProjectFirst"))?;
        let folder = project.join("drawings");
        std::fs::create_dir_all(&folder).map_err(|error| error.to_string())?;
        let target = (1u32..)
            .map(|n| folder.join(format!("drawing-{n}.png")))
            .find(|path| !path.exists())
            .ok_or_else(|| "no free name for the drawing".to_owned())?;
        let (width, height) = drawing_size(self.output_size());
        let pixels = rasterize(&self.doodle.strokes, width, height);
        image::RgbaImage::from_raw(width, height, pixels)
            .ok_or_else(|| "the drawing came out the wrong size".to_owned())?
            .save(&target)
            .map_err(|error| error.to_string())?;
        let target = target.to_string_lossy().into_owned();
        let item = concat_host::media::probe(&target)?.to_new_media();
        let created = self.apply(Command::AddMedia { item });
        created
            .or_else(|| {
                self.project()
                    .media
                    .iter()
                    .find(|item| item.path == target)
                    .map(|item| item.id.clone())
            })
            .ok_or_else(|| "the drawing could not be imported".to_owned())
    }

    fn lay_drawing(&mut self, media_id: String) {
        let start = f64::from(self.playhead.max(0.0));
        let lane = lane_above(self.project().active(), start);
        let track_id =
            lane.or_else(|| self.apply_within("drawing", Command::AddTrack { bottom: false }));
        let created = track_id.and_then(|track_id| {
            self.apply_within(
                "drawing",
                Command::AddClip {
                    media_id,
                    track_id,
                    start,
                    ripple: false,
                },
            )
        });
        if let Some(clip_id) = created {
            self.selection = vec![clip_id];
        }
        if let Some(session) = self.session.as_mut() {
            session.end_gesture();
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn stroke(points: &[(f32, f32)], colour: [u8; 3], width: f32) -> Stroke {
        Stroke {
            points: points.to_vec(),
            colour,
            width,
        }
    }

    #[test]
    fn strokes_are_drawn_on_a_clear_picture_with_the_last_on_top() {
        let red = stroke(&[(0.1, 0.5), (0.9, 0.5)], [255, 0, 0], 0.1);
        let dot = stroke(&[(0.5, 0.5)], [0, 0, 255], 0.1);
        let picture = rasterize(&[red, dot], 100, 100);
        let at = |x: usize, y: usize| -> [u8; 4] {
            picture[(y * 100 + x) * 4..(y * 100 + x) * 4 + 4]
                .try_into()
                .unwrap()
        };
        assert_eq!(at(20, 50), [255, 0, 0, 255]);
        assert_eq!(at(50, 50), [0, 0, 255, 255], "the dot covers the line");
        assert_eq!(at(20, 20), [0, 0, 0, 0], "untouched is clear");
        assert_eq!(at(98, 50), [0, 0, 0, 0], "past the round end");
    }

    #[test]
    fn a_tap_still_makes_a_path_and_a_big_frame_is_held_to_its_side() {
        let dot = stroke(&[(0.5, 0.5)], [0, 0, 0], 0.01);
        assert_eq!(commands(&dot, 2.0), "M 1000.0 500.0 L 1000.1 500.0");
        assert_eq!(drawing_size((3840, 2160)), (1920, 1080));
        assert_eq!(drawing_size((1080, 1920)), (1080, 1920));
    }

    #[test]
    fn undo_takes_back_one_stroke() {
        let mut panel = DoodlePanel {
            open: true,
            aspect: 1.0,
            ..DoodlePanel::default()
        };
        panel.press(0.1, 0.1);
        panel.draw_to(0.2, 0.2);
        panel.press(0.5, 0.5);
        assert_eq!((panel.strokes.len(), panel.shown.row_count()), (2, 2));
        panel.undo();
        assert_eq!((panel.strokes.len(), panel.shown.row_count()), (1, 1));
        panel.draw_to(0.9, 0.9);
        assert_eq!(panel.strokes[0].points.len(), 2, "the pen is up");
    }
}
