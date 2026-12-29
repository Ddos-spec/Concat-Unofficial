// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Ddos-spec and Concat contributors

//! Motion tracking: follow a point on a moving subject so a title, a sticker
//! or a blur can ride along with it.
//!
//! The same pyramidal Lucas-Kanade flow that stabilisation measures camera
//! motion with, pointed at one spot instead of a field of corners. No model
//! and no network: it needs only that the spot has some texture to hold on to.
//! When the flow loses the point (it leaves the frame, is covered, or sits on
//! a flat patch) the follower says so rather than guessing, and the caller
//! decides whether to stop the track there or to start a new one.

use concat_core::frame::Frame;

use crate::stabilize::track::{Gray, Pyramid};

/// Follows one point from frame to frame.
pub struct Follower {
    last: Pyramid,
    at: (f32, f32),
}

impl Follower {
    /// Starts following `at` (full-size pixels) on `first`.
    pub fn start(first: &Frame, at: (f32, f32)) -> Follower {
        Follower {
            last: Pyramid::of(Gray::of_frame(first)),
            at,
        }
    }

    /// Where the point is now.
    pub fn position(&self) -> (f32, f32) {
        self.at
    }

    /// Advances to `next`. `None` when the point was lost; the follower keeps
    /// its last position and the frame it was on, so a later frame may still
    /// be tried.
    pub fn advance(&mut self, next: &Frame) -> Option<(f32, f32)> {
        let pyramid = Pyramid::of(Gray::of_frame(next));
        let moved = self.last.flow(&pyramid, self.at)?;
        let base = pyramid.base();
        let inside = moved.0 >= 0.0
            && moved.1 >= 0.0
            && moved.0 <= (base.width - 1) as f32
            && moved.1 <= (base.height - 1) as f32;
        if !inside {
            return None;
        }
        self.last = pyramid;
        self.at = moved;
        Some(moved)
    }
}

/// The path of `start` across `frames`, the first of which it starts on. One
/// entry per frame; `None` from the frame the point was lost onward.
pub fn follow(frames: &[Frame], start: (f32, f32)) -> Vec<Option<(f32, f32)>> {
    let Some(first) = frames.first() else {
        return Vec::new();
    };
    let mut follower = Follower::start(first, start);
    let mut path = vec![Some(start)];
    let mut lost = false;
    for frame in &frames[1..] {
        if lost {
            path.push(None);
            continue;
        }
        match follower.advance(frame) {
            Some(p) => path.push(Some(p)),
            None => {
                lost = true;
                path.push(None);
            }
        }
    }
    path
}

/// Similarity tracking of a textured rectangular region, with bounded recovery.
/// Coordinates and translation are in source pixels; angle is in radians.
pub struct RegionFollower {
    last: Pyramid,
    points: Vec<(f32, f32)>,
    origin: (f32, f32),
    half: f32,
    cumulative: crate::stabilize::fit::Similarity,
    missed: u8,
}

impl RegionFollower {
    /// Start a grid of textured points around the target centre. The half
    /// extent is clamped to the picture; a textureless region is rejected.
    pub fn start(first: &Frame, centre: (f32, f32), half: f32) -> Option<Self> {
        let w = first.width() as f32;
        let h = first.height() as f32;
        if !centre.0.is_finite()
            || !centre.1.is_finite()
            || !half.is_finite()
            || w < 32.0
            || h < 32.0
            || centre.0 < 0.0
            || centre.1 < 0.0
            || centre.0 >= w
            || centre.1 >= h
        {
            return None;
        }
        let last = Pyramid::of(Gray::of_frame(first));
        let half = half.clamp(12.0, w.min(h) * 0.45);
        let points = Self::points(&last, centre, half);
        if points.len() < 4 {
            return None;
        }
        Some(Self {
            last,
            points,
            origin: centre,
            half,
            cumulative: crate::stabilize::fit::Similarity::IDENTITY,
            missed: 0,
        })
    }

    fn points(p: &Pyramid, centre: (f32, f32), half: f32) -> Vec<(f32, f32)> {
        let g = p.base();
        let mut points = Vec::new();
        // Bounded 7x7 grid; choose the most textured point in each cell.
        for iy in -3..=3 {
            for ix in -3..=3 {
                let x = centre.0 + ix as f32 * half / 3.0;
                let y = centre.1 + iy as f32 * half / 3.0;
                if x < 12.0 || y < 12.0 || x + 12.0 >= g.width as f32 || y + 12.0 >= g.height as f32
                {
                    continue;
                }
                let mut best = (0.0, (x, y));
                for dy in -2..=2 {
                    for dx in -2..=2 {
                        let (u, v) = (x + dx as f32, y + dy as f32);
                        let (mut a, mut b, mut c) = (0.0, 0.0, 0.0);
                        for j in -2..=2 {
                            for i in -2..=2 {
                                let (s, t) = (u + i as f32, v + j as f32);
                                let gx = g.sample(s + 1.0, t) - g.sample(s - 1.0, t);
                                let gy = g.sample(s, t + 1.0) - g.sample(s, t - 1.0);
                                a += gx * gx;
                                b += gx * gy;
                                c += gy * gy;
                            }
                        }
                        let score = (a + c - ((a - c) * (a - c) + 4.0 * b * b).sqrt()) * 0.5;
                        if score > best.0 {
                            best = (score, (u, v));
                        }
                    }
                }
                if best.0 > 20.0
                    && points
                        .iter()
                        .all(|&(u, v): &(f32, f32)| (u - best.1.0).hypot(v - best.1.1) > 3.0)
                {
                    points.push(best.1);
                }
            }
        }
        points
    }

    /// Last accepted transform from the first frame into the current frame.
    pub fn transform(&self) -> crate::stabilize::fit::Similarity {
        self.cumulative
    }

    /// True once the bounded recovery window is exhausted.
    pub fn exhausted(&self) -> bool {
        self.missed > 5
    }

    /// Fit a robust similarity from grid LK tracks, preserving the last good
    /// pyramid on a miss. After at most five missed frames, stop rather than
    /// extrapolating invented positions.
    pub fn advance(&mut self, frame: &Frame) -> Option<crate::stabilize::fit::Similarity> {
        use crate::stabilize::fit::{Pair, ransac};
        if self.exhausted() {
            return None;
        }
        if frame.width() as usize != self.last.base().width
            || frame.height() as usize != self.last.base().height
        {
            self.missed = 6;
            return None;
        }
        let next = Pyramid::of(Gray::of_frame(frame));
        let pairs: Vec<Pair> = self
            .points
            .iter()
            .filter_map(|&p| {
                let q = self.last.flow(&next, p)?;
                Some((
                    (f64::from(p.0), f64::from(p.1)),
                    (f64::from(q.0), f64::from(q.1)),
                ))
            })
            .collect();
        let min_inliers = 4.max(self.points.len().div_ceil(3));
        let fit = ransac(&pairs, 2.5, min_inliers).map(|r| r.similarity);
        if let Some(step) = fit.filter(|s| {
            s.is_finite() && (0.65..=1.5).contains(&s.scale()) && s.angle().abs() < 0.75
        }) {
            let total = self.cumulative.then(&step);
            let (x, y) = total.apply((f64::from(self.origin.0), f64::from(self.origin.1)));
            if total.is_finite()
                && (0.1..=10.0).contains(&total.scale())
                && x >= 0.0
                && y >= 0.0
                && x < f64::from(frame.width())
                && y < f64::from(frame.height())
            {
                let points = Self::points(
                    &next,
                    (x as f32, y as f32),
                    (self.half * total.scale() as f32)
                        .clamp(12.0, frame.width().min(frame.height()) as f32 * 0.45),
                );
                if points.len() >= 4 {
                    self.points = points;
                    self.last = next;
                    self.cumulative = total;
                    self.missed = 0;
                    return Some(total);
                }
            }
        }
        self.missed = self.missed.saturating_add(1);
        None
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A smooth, textured picture shifted by `(dx, dy)`.
    fn scene(dx: f32, dy: f32) -> Frame {
        let (w, h) = (160u32, 120u32);
        let mut px = Vec::with_capacity((w * h * 4) as usize);
        for y in 0..h {
            for x in 0..w {
                let (u, v) = (x as f32 - dx, y as f32 - dy);
                let value = 128.0
                    + 50.0 * (u * 0.21).sin() * (v * 0.17).cos()
                    + 40.0 * (u * 0.07 + v * 0.11).sin();
                let g = value.clamp(0.0, 255.0) as u8;
                px.extend_from_slice(&[g, g, g, 255]);
            }
        }
        Frame::from_rgba(w, h, px).expect("sized")
    }

    #[test]
    fn a_point_rides_a_steady_drift() {
        let frames: Vec<Frame> = (0..6)
            .map(|i| scene(i as f32 * 2.0, i as f32 * 1.0))
            .collect();
        let path = follow(&frames, (80.0, 60.0));
        let last = path[5].expect("kept hold");
        assert!((last.0 - 90.0).abs() < 1.0, "x {}", last.0);
        assert!((last.1 - 65.0).abs() < 1.0, "y {}", last.1);
    }

    #[test]
    fn a_point_that_leaves_the_frame_is_reported_lost() {
        let frames: Vec<Frame> = (0..12).map(|i| scene(i as f32 * 8.0, 0.0)).collect();
        let path = follow(&frames, (140.0, 60.0));
        assert!(path.iter().any(|p| p.is_none()), "never reported lost");
        let first_lost = path.iter().position(|p| p.is_none()).unwrap();
        assert!(path[first_lost..].iter().all(|p| p.is_none()));
    }

    #[test]
    fn no_frames_no_path() {
        assert!(follow(&[], (0.0, 0.0)).is_empty());
    }
    #[test]
    fn region_holds_last_good_frame_across_five_occlusions() {
        let first = scene(0.0, 0.0);
        let mut tracker = RegionFollower::start(&first, (80.0, 60.0), 30.0).expect("texture");
        let blank = Frame::from_rgba(160, 120, vec![0; 160 * 120 * 4]).unwrap();
        for _ in 0..5 {
            assert!(tracker.advance(&blank).is_none());
        }
        let recovered = tracker.advance(&scene(2.0, 1.0)).expect("reacquired");
        let (x, y) = recovered.apply((80.0, 60.0));
        assert!((x - 82.0).abs() < 1.5 && (y - 61.0).abs() < 1.5);
    }
    #[test]
    fn region_reports_loss_after_six_misses() {
        let mut tracker = RegionFollower::start(&scene(0.0, 0.0), (80.0, 60.0), 30.0).unwrap();
        let blank = Frame::from_rgba(160, 120, vec![0; 160 * 120 * 4]).unwrap();
        for _ in 0..6 {
            assert!(tracker.advance(&blank).is_none());
        }
        assert!(tracker.exhausted());
        assert!(tracker.advance(&scene(0.0, 0.0)).is_none());
    }

    /// A smooth, textured picture transformed around `centre` by `scale`,
    /// `angle` (radians), and shifted by `(dx, dy)`.
    fn transformed_scene(centre: (f32, f32), scale: f32, angle: f32, dx: f32, dy: f32) -> Frame {
        let (w, h) = (160u32, 120u32);
        let (sin, cos) = angle.sin_cos();
        let mut px = Vec::with_capacity((w * h * 4) as usize);
        for y in 0..h {
            for x in 0..w {
                let rx = (x as f32 - (centre.0 + dx)) / scale;
                let ry = (y as f32 - (centre.1 + dy)) / scale;
                let u = centre.0 + rx * cos + ry * sin;
                let v = centre.1 - rx * sin + ry * cos;
                let value = 128.0
                    + 50.0 * (u * 0.21).sin() * (v * 0.17).cos()
                    + 40.0 * (u * 0.07 + v * 0.11).sin();
                let g = value.clamp(0.0, 255.0) as u8;
                px.extend_from_slice(&[g, g, g, 255]);
            }
        }
        Frame::from_rgba(w, h, px).expect("sized")
    }

    #[test]
    fn region_tracks_translation_scale_and_rotation() {
        let centre = (80.0, 60.0);
        let first = transformed_scene(centre, 1.0, 0.0, 0.0, 0.0);
        let mut tracker = RegionFollower::start(&first, centre, 30.0).expect("texture");
        let next = transformed_scene(centre, 1.12, 0.12, 3.0, -2.0);
        let sim = tracker.advance(&next).expect("similarity fit");
        let (x, y) = sim.apply((f64::from(centre.0), f64::from(centre.1)));
        assert!((x - 83.0).abs() < 1.5, "x={x}");
        assert!((y - 58.0).abs() < 1.5, "y={y}");
        assert!((sim.scale() - 1.12).abs() < 0.06, "scale={}", sim.scale());
        assert!((sim.angle() - 0.12).abs() < 0.06, "angle={}", sim.angle());
    }

    #[test]
    fn region_rejects_flat_or_out_of_bounds_start() {
        let flat = Frame::from_rgba(160, 120, vec![128; 160 * 120 * 4]).unwrap();
        assert!(RegionFollower::start(&flat, (80.0, 60.0), 30.0).is_none());
        let textured = scene(0.0, 0.0);
        assert!(RegionFollower::start(&textured, (-1.0, 60.0), 30.0).is_none());
        assert!(RegionFollower::start(&textured, (160.0, 60.0), 30.0).is_none());
    }

    #[test]
    fn region_exhausts_on_dimension_mismatch() {
        let mut tracker = RegionFollower::start(&scene(0.0, 0.0), (80.0, 60.0), 30.0).unwrap();
        let resized = Frame::from_rgba(64, 64, vec![128; 64 * 64 * 4]).unwrap();
        assert!(tracker.advance(&resized).is_none());
        assert!(tracker.exhausted());
    }
}
