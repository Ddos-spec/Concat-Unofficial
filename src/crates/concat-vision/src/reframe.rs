// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Ddos-spec and Concat contributors

//! 1:1 CapCut AI Smart Auto-Reframe (16:9 to 9:16 Vertical Speaker Tracking).
//!
//! Computes the probability-weighted subject centroid from `Mask` frames and
//! applies zero-lag forward-backward smoothing so horizontal footage crops
//! smoothly around the active speaker or moving subject without jitter.

use crate::mask::Mask;

/// A normalized crop window inside the source frame (`0.0..=1.0`).
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct ReframeWindow {
    /// Horizontal center of the crop window in source fractions (`0.0..=1.0`).
    pub center_x: f32,
    /// Vertical center of the crop window in source fractions (`0.0..=1.0`).
    pub center_y: f32,
    /// Width of the crop window as a fraction of source width (`0.0..=1.0`).
    pub width: f32,
    /// Height of the crop window as a fraction of source height (`0.0..=1.0`).
    pub height: f32,
}

/// Computes the probability-weighted center of mass `(cx, cy)` in `0.0..=1.0`
/// for the foreground subject in `mask`. Returns `(0.5, 0.5)` when empty.
pub fn subject_centroid(mask: &Mask) -> (f32, f32) {
    observed_centroid(mask).unwrap_or((0.5, 0.5))
}

// A missing observation is different from a genuinely centred subject.
fn observed_centroid(mask: &Mask) -> Option<(f32, f32)> {
    let w = mask.width();
    let h = mask.height();
    if w == 0 || h == 0 {
        return None;
    }

    let mut sum_x = 0.0_f64;
    let mut sum_y = 0.0_f64;
    let mut total_weight = 0.0_f64;

    for y in 0..h {
        let ny = (y as f64 + 0.5) / (h as f64);
        for x in 0..w {
            let p = mask.get(x, y) as f64 / 255.0;
            if p > 0.25 {
                let nx = (x as f64 + 0.5) / (w as f64);
                sum_x += nx * p;
                sum_y += ny * p;
                total_weight += p;
            }
        }
    }

    if total_weight <= 1e-5 {
        None
    } else {
        Some((
            (sum_x / total_weight).clamp(0.0, 1.0) as f32,
            (sum_y / total_weight).clamp(0.0, 1.0) as f32,
        ))
    }
}

/// Computes a smooth virtual-cameraman crop trajectory converting `source_aspect`
/// (e.g. `16.0 / 9.0`) to `target_aspect` (e.g. `9.0 / 16.0`) across timed masks.
///
/// Missing observations between detections are interpolated in source time;
/// leading and trailing gaps hold the nearest detection. A wholly empty
/// sequence of masks stays centred. Invalid geometry, non-finite inputs or
/// negative or non-increasing timestamps return an empty trajectory.
pub fn compute_reframe_trajectory(
    timed_masks: &[(f64, &Mask)],
    source_aspect: f32,
    target_aspect: f32,
    responsiveness: f32,
) -> Vec<(f64, ReframeWindow)> {
    if timed_masks.is_empty()
        || !source_aspect.is_finite()
        || !target_aspect.is_finite()
        || !responsiveness.is_finite()
        || source_aspect <= 0.0
        || target_aspect <= 0.0
        || timed_masks
            .iter()
            .any(|(time, _)| !time.is_finite() || *time < 0.0)
        || timed_masks.windows(2).any(|pair| {
            let delta = pair[1].0 - pair[0].0;
            !delta.is_finite() || delta <= 0.0
        })
    {
        return Vec::new();
    }

    let (crop_w, crop_h) = if target_aspect < source_aspect {
        (target_aspect / source_aspect, 1.0_f32)
    } else {
        (1.0_f32, source_aspect / target_aspect)
    };
    if crop_w <= 0.0 || crop_h <= 0.0 {
        return Vec::new();
    }

    let half_w = crop_w * 0.5;
    let half_h = crop_h * 0.5;

    let observations: Vec<Option<(f32, f32)>> = timed_masks
        .iter()
        .map(|(_, mask)| {
            observed_centroid(mask).map(|(cx, cy)| {
                (
                    cx.clamp(half_w, 1.0 - half_w),
                    cy.clamp(half_h, 1.0 - half_h),
                )
            })
        })
        .collect();

    let mut raw_centers = vec![(0.5, 0.5); observations.len()];
    let mut previous: Option<(usize, (f32, f32))> = None;
    for (index, observation) in observations.into_iter().enumerate() {
        let Some(center) = observation else { continue };
        if let Some((left, from)) = previous {
            let span = timed_masks[index].0 - timed_masks[left].0;
            // Use the real sample times rather than the number of missing
            // frames, so an irregular analysis grid does not bias the crop.
            for i in left + 1..index {
                let t = ((timed_masks[i].0 - timed_masks[left].0) / span).clamp(0.0, 1.0) as f32;
                raw_centers[i] = (
                    from.0 + (center.0 - from.0) * t,
                    from.1 + (center.1 - from.1) * t,
                );
            }
        } else {
            raw_centers[..index].fill(center);
        }
        raw_centers[index] = center;
        previous = Some((index, center));
    }
    if let Some((left, center)) = previous {
        raw_centers[left + 1..].fill(center);
    }

    let alpha = responsiveness.clamp(0.02, 0.85);
    let mut forward = raw_centers.clone();
    for i in 1..forward.len() {
        forward[i].0 = forward[i - 1].0 + alpha * (raw_centers[i].0 - forward[i - 1].0);
        forward[i].1 = forward[i - 1].1 + alpha * (raw_centers[i].1 - forward[i - 1].1);
    }

    // Backward pass for zero phase lag
    let mut smoothed = forward;
    for i in (0..smoothed.len().saturating_sub(1)).rev() {
        smoothed[i].0 = smoothed[i + 1].0 + alpha * (smoothed[i].0 - smoothed[i + 1].0);
        smoothed[i].1 = smoothed[i + 1].1 + alpha * (smoothed[i].1 - smoothed[i + 1].1);
    }

    timed_masks
        .iter()
        .zip(smoothed)
        .map(|((t, _), (cx, cy))| {
            (
                *t,
                ReframeWindow {
                    center_x: cx.clamp(half_w, 1.0 - half_w),
                    center_y: cy.clamp(half_h, 1.0 - half_h),
                    width: crop_w,
                    height: crop_h,
                },
            )
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn empty_mask_returns_center_centroid() {
        let mask = Mask::filled(32, 18, 0);
        let (cx, cy) = subject_centroid(&mask);
        assert!((cx - 0.5).abs() < 1e-4);
        assert!((cy - 0.5).abs() < 1e-4);
    }

    #[test]
    fn reframe_tracks_subject_and_clamps_crop_window() {
        let mut m1 = Mask::filled(160, 90, 0);
        let mut m2 = Mask::filled(160, 90, 0);
        for y in 30..60 {
            for x in 10..30 {
                m1.bytes_mut()[y * 160 + x] = 255;
            }
            for x in 130..150 {
                m2.bytes_mut()[y * 160 + x] = 255;
            }
        }
        let timed = vec![(0.0, &m1), (0.5, &m1), (1.0, &m2), (1.5, &m2)];
        let traj = compute_reframe_trajectory(&timed, 16.0 / 9.0, 9.0 / 16.0, 0.5);
        assert_eq!(traj.len(), 4);
        assert!(traj[0].1.center_x < traj[3].1.center_x);
        for (_, win) in &traj {
            let half_w = win.width * 0.5;
            assert!(win.center_x >= half_w - 1e-4 && win.center_x <= 1.0 - half_w + 1e-4);
        }
    }

    #[test]
    fn missing_masks_hold_a_stationary_off_centre_subject() {
        let mut subject = Mask::filled(160, 90, 0);
        for y in 30..60 {
            for x in 24..40 {
                subject.bytes_mut()[y * 160 + x] = 255;
            }
        }
        let blank = Mask::filled(160, 90, 0);
        // Low confidence is also a missing observation at the centroid threshold.
        let weak = Mask::filled(160, 90, 32);
        let timed = [
            (0.0, &blank),
            (0.5, &subject),
            (1.0, &weak),
            (2.0, &subject),
            (2.5, &blank),
        ];
        let path = compute_reframe_trajectory(&timed, 16.0 / 9.0, 9.0 / 16.0, 0.7);
        assert_eq!(path.len(), timed.len());
        for (time, window) in path {
            assert!(time.is_finite());
            assert!((window.center_x - 0.2).abs() < 1e-5);
            assert!((window.center_y - 0.5).abs() < 1e-5);
        }
    }

    #[test]
    fn supported_aspects_remain_exact_and_inside_source() {
        let mask = Mask::filled(32, 18, 0);
        for source in [16.0 / 9.0, 9.0 / 16.0, 32.0] {
            for target in [9.0 / 16.0, 1.0, 4.0 / 5.0, 3.0 / 4.0] {
                let path = compute_reframe_trajectory(&[(0.0, &mask)], source, target, 0.35);
                let window = path[0].1;
                assert!((source * window.width / window.height - target).abs() < 1e-5);
                assert_eq!((window.center_x, window.center_y), (0.5, 0.5));
            }
        }
    }

    #[test]
    fn invalid_inputs_do_not_generate_keyframes() {
        let mask = Mask::filled(8, 8, 255);
        let timed = [(0.0, &mask), (1.0, &mask)];
        for (source, target, response) in [
            (0.0, 1.0, 0.5),
            (1.0, f32::INFINITY, 0.5),
            (f32::NAN, 1.0, 0.5),
            (1.0, 1.0, f32::NAN),
        ] {
            assert!(compute_reframe_trajectory(&timed, source, target, response).is_empty());
        }
        for times in [[0.0, 0.0], [1.0, 0.0], [0.0, f64::NAN], [-1.0, 0.0]] {
            let timed = [(times[0], &mask), (times[1], &mask)];
            assert!(compute_reframe_trajectory(&timed, 1.0, 1.0, 0.5).is_empty());
        }
    }
}
