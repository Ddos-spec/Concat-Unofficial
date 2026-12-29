// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah and Concat contributors

//! Human body keypoint and skeleton estimation for Body Effects.
//!
//! Derives normalized `[0, 1]` anatomical landmarks (eyes, nose, shoulders,
//! elbows, wrists, hips, knees, ankles) from foreground person silhouettes
//! (`cutout-person` / RVM) so Body Effects (`Laser Eyes`, `Head Halo`,
//! `Body Aura`, `Electric Arc`, etc.) can anchor deterministically without
//! requiring an unbundled runtime model.

/// A single 2D anatomical landmark in normalized image coordinates `[0, 1]`.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct PoseKeypoint {
    /// Horizontal position in `[0.0, 1.0]` (left to right).
    pub x: f32,
    /// Vertical position in `[0.0, 1.0]` (top to bottom).
    pub y: f32,
    /// Detection confidence in `[0.0, 1.0]`.
    pub confidence: f32,
}

impl PoseKeypoint {
    /// Constructs a new keypoint clamped to `[0.0, 1.0]`.
    pub fn new(x: f32, y: f32, confidence: f32) -> Self {
        Self {
            x: x.clamp(0.0, 1.0),
            y: y.clamp(0.0, 1.0),
            confidence: confidence.clamp(0.0, 1.0),
        }
    }
}

/// Full 15-point body skeleton extracted from a person mask.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct BodySkeleton {
    /// Nose tip landmark.
    pub nose: PoseKeypoint,
    /// Subject's left eye landmark.
    pub left_eye: PoseKeypoint,
    /// Subject's right eye landmark.
    pub right_eye: PoseKeypoint,
    /// Left shoulder joint.
    pub left_shoulder: PoseKeypoint,
    /// Right shoulder joint.
    pub right_shoulder: PoseKeypoint,
    /// Left elbow joint.
    pub left_elbow: PoseKeypoint,
    /// Right elbow joint.
    pub right_elbow: PoseKeypoint,
    /// Left wrist joint.
    pub left_wrist: PoseKeypoint,
    /// Right wrist joint.
    pub right_wrist: PoseKeypoint,
    /// Left hip joint.
    pub left_hip: PoseKeypoint,
    /// Right hip joint.
    pub right_hip: PoseKeypoint,
    /// Left knee joint.
    pub left_knee: PoseKeypoint,
    /// Right knee joint.
    pub right_knee: PoseKeypoint,
    /// Left ankle joint.
    pub left_ankle: PoseKeypoint,
    /// Right ankle joint.
    pub right_ankle: PoseKeypoint,
    /// Tight foreground bounding box `[min_x, min_y, max_x, max_y]`.
    pub bounds: [f32; 4],
}

/// Estimates a [`BodySkeleton`] from a single-channel `width x height`
/// foreground alpha mask (`0..=255`). Returns `None` if fewer than 16
/// foreground pixels are present.
pub fn detect_pose_from_silhouette(mask: &[u8], width: u32, height: u32) -> Option<BodySkeleton> {
    let w = width as usize;
    let h = height as usize;
    if w == 0 || h == 0 || mask.len() < w.saturating_mul(h) {
        return None;
    }

    let mut min_x = w;
    let mut max_x = 0usize;
    let mut min_y = h;
    let mut max_y = 0usize;
    let mut fg_count = 0usize;

    for y in 0..h {
        let row = &mask[y * w..(y + 1) * w];
        for (x, &alpha) in row.iter().enumerate() {
            if alpha >= 64 {
                fg_count += 1;
                min_x = min_x.min(x);
                max_x = max_x.max(x);
                min_y = min_y.min(y);
                max_y = max_y.max(y);
            }
        }
    }

    if fg_count < 16 || max_x <= min_x || max_y <= min_y {
        return None;
    }

    let span_y = (max_y - min_y) as f32;
    let span_x = (max_x - min_x) as f32;
    let wf = w as f32;
    let hf = h as f32;

    let slice_stats = |frac_top: f32, frac_bot: f32| -> (f32, f32, f32, f32) {
        let y0 = (min_y as f32 + span_y * frac_top).floor().max(0.0) as usize;
        let y1 = (min_y as f32 + span_y * frac_bot)
            .ceil()
            .min((h - 1) as f32) as usize;
        let mut sx_min = w;
        let mut sx_max = 0usize;
        let mut sum_x = 0.0_f64;
        let mut weight = 0.0_f64;
        for y in y0..=y1 {
            let row = &mask[y * w..(y + 1) * w];
            for (x, &alpha) in row.iter().enumerate() {
                if alpha >= 64 {
                    sx_min = sx_min.min(x);
                    sx_max = sx_max.max(x);
                    let a = f64::from(alpha);
                    sum_x += f64::from(x as u32) * a;
                    weight += a;
                }
            }
        }
        if weight > 0.0 && sx_max >= sx_min {
            let cx = (sum_x / weight) as f32 / wf;
            let lx = sx_min as f32 / wf;
            let rx = sx_max as f32 / wf;
            let cy = (y0 as f32 + y1 as f32) * 0.5 / hf;
            (cx, lx, rx, cy)
        } else {
            let cx = (min_x as f32 + span_x * 0.5) / wf;
            let cy = (min_y as f32 + span_y * (frac_top + frac_bot) * 0.5) / hf;
            (cx, cx - span_x * 0.15 / wf, cx + span_x * 0.15 / wf, cy)
        }
    };

    let (head_cx, head_lx, head_rx, head_cy) = slice_stats(0.02, 0.14);
    let head_half = ((head_rx - head_lx) * 0.28).max(0.01);
    let (_, sh_lx, sh_rx, sh_y) = slice_stats(0.18, 0.28);
    let (_, el_lx, el_rx, el_y) = slice_stats(0.30, 0.40);
    let (_, wr_lx, wr_rx, wr_y) = slice_stats(0.42, 0.52);
    let (hip_cx, hip_lx, hip_rx, hip_y) = slice_stats(0.48, 0.58);
    let (_, kn_lx, kn_rx, kn_y) = slice_stats(0.68, 0.78);
    let (_, an_lx, an_rx, an_y) = slice_stats(0.88, 0.98);

    let sh_in_l = sh_lx + (sh_rx - sh_lx) * 0.18;
    let sh_in_r = sh_rx - (sh_rx - sh_lx) * 0.18;
    let hip_in_l = hip_lx + (hip_rx - hip_lx) * 0.24;
    let hip_in_r = hip_rx - (hip_rx - hip_lx) * 0.24;

    Some(BodySkeleton {
        nose: PoseKeypoint::new(head_cx, head_cy + 0.01, 0.92),
        left_eye: PoseKeypoint::new(head_cx - head_half, head_cy - 0.01, 0.90),
        right_eye: PoseKeypoint::new(head_cx + head_half, head_cy - 0.01, 0.90),
        left_shoulder: PoseKeypoint::new(sh_in_l, sh_y, 0.88),
        right_shoulder: PoseKeypoint::new(sh_in_r, sh_y, 0.88),
        left_elbow: PoseKeypoint::new(el_lx + (hip_cx - el_lx) * 0.12, el_y, 0.82),
        right_elbow: PoseKeypoint::new(el_rx - (el_rx - hip_cx) * 0.12, el_y, 0.82),
        left_wrist: PoseKeypoint::new(wr_lx, wr_y, 0.78),
        right_wrist: PoseKeypoint::new(wr_rx, wr_y, 0.78),
        left_hip: PoseKeypoint::new(hip_in_l, hip_y, 0.86),
        right_hip: PoseKeypoint::new(hip_in_r, hip_y, 0.86),
        left_knee: PoseKeypoint::new((kn_lx + hip_cx) * 0.5, kn_y, 0.82),
        right_knee: PoseKeypoint::new((kn_rx + hip_cx) * 0.5, kn_y, 0.82),
        left_ankle: PoseKeypoint::new((an_lx + hip_cx) * 0.5, an_y, 0.80),
        right_ankle: PoseKeypoint::new((an_rx + hip_cx) * 0.5, an_y, 0.80),
        bounds: [
            min_x as f32 / wf,
            min_y as f32 / hf,
            max_x as f32 / wf,
            max_y as f32 / hf,
        ],
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn pose_detects_valid_keypoints_on_human_silhouette() {
        let (w, h) = (128u32, 128u32);
        let mut mask = vec![0u8; (w * h) as usize];
        let mut fill_rect = |x0: u32, y0: u32, x1: u32, y1: u32| {
            for y in y0..y1 {
                for x in x0..x1 {
                    mask[(y * w + x) as usize] = 255;
                }
            }
        };
        // Head, shoulders/torso, arms, legs
        fill_rect(56, 12, 72, 28);
        fill_rect(42, 30, 86, 68);
        fill_rect(34, 34, 42, 66);
        fill_rect(86, 34, 94, 66);
        fill_rect(48, 68, 60, 118);
        fill_rect(68, 68, 80, 118);

        let skel = detect_pose_from_silhouette(&mask, w, h).expect("detects skeleton");
        assert!(skel.nose.confidence > 0.8);
        assert!(skel.left_eye.x < skel.nose.x);
        assert!(skel.nose.x < skel.right_eye.x);
        assert!(skel.nose.y < skel.left_shoulder.y);
        assert!(skel.left_shoulder.y < skel.left_hip.y);
        assert!(skel.left_hip.y < skel.left_ankle.y);
    }
}
