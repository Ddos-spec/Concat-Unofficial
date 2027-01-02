// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Ddos-spec and Concat contributors

//! The questions an editor asks of a clip's pictures, answered on this machine:
//! where does the shot change, how is it graded, where did that thing go.
//!
//! Each reads the media small (the answers do not need full size and a long
//! clip is read in a fraction of its running time) and hands the frames to the
//! matching piece of `concat-vision`. None of them needs a model or a network.

use concat_core::frame::Frame;
use concat_core::time::Rational;
use concat_media::{DecodeOptions, Decoder, FrameSource};
use concat_vision::colormatch::{Stats, Transfer};
use concat_vision::follow::Follower;
use concat_vision::scene::{Detector, Settings};

/// The longest side the analysis reads a picture at.
const SIDE: u32 = 256;

fn open(path: &str, from: f64) -> Result<Decoder, String> {
    let probe = Decoder::open(path, &DecodeOptions::default().limited_to(1))
        .map_err(|error| format!("{path}: {error}"))?;
    let (w, h) = (probe.width().max(1), probe.height().max(1));
    let scale = (SIDE as f64 / w.max(h) as f64).min(1.0);
    let (w, h) = (
        ((w as f64 * scale).round() as u32).max(2) & !1,
        ((h as f64 * scale).round() as u32).max(2) & !1,
    );
    let options = DecodeOptions::default()
        .starting_at(Rational::approximate(from.max(0.0)).unwrap_or(Rational::ZERO))
        .scaled_to(w, h);
    Decoder::open(path, &options).map_err(|error| format!("{path}: {error}"))
}

fn at(decoder: &Decoder, fallback: f64) -> f64 {
    decoder
        .position()
        .map(|position| position.as_f64())
        .unwrap_or(fallback)
}

/// The times, in seconds into `path`, at which a new shot begins.
pub fn scenes(path: &str, settings: Settings) -> Result<Vec<f64>, String> {
    scenes_between(path, 0.0, f64::INFINITY, settings)
}

/// [`scenes`] over only the stretch `from..to` seconds of `path`: what a clip
/// that shows part of its media needs.
pub fn scenes_between(
    path: &str,
    from: f64,
    to: f64,
    settings: Settings,
) -> Result<Vec<f64>, String> {
    let mut decoder = open(path, from)?;
    let mut detector = Detector::new(settings);
    let mut cuts = Vec::new();
    let mut clock = from.max(0.0);
    while clock < to {
        let Some(frame) = decoder.next_frame().map_err(|error| error.to_string())? else {
            break;
        };
        clock = at(&decoder, clock + 1.0 / 30.0);
        if detector.push(&frame).is_some() && clock < to {
            cuts.push(clock);
        }
    }
    Ok(cuts)
}

/// [`scenes`] with the two knobs as plain numbers: how far the colours must
/// move for a cut (`0.0..=1.0`) and the fewest frames a shot may last.
pub fn scene_cuts(path: &str, threshold: f32, min_shot: usize) -> Result<Vec<f64>, String> {
    scenes(
        path,
        Settings {
            threshold: threshold.clamp(0.05, 0.95),
            min_shot: min_shot.max(1),
        },
    )
}

/// Beat sets in source-media seconds, measured from the selected audio stream.
#[derive(Clone, Debug)]
pub struct BeatSets {
    /// The main onsets (Beat 1).
    pub primary: Vec<concat_media::beat_sync::BeatMarker>,
    /// The additional onsets between them (Beat 2).
    pub secondary: Vec<concat_media::beat_sync::BeatMarker>,
}

/// The sample rate [`mono_window`] decodes at: enough to tell when sounds
/// start, which is all that lining recordings up needs.
pub const SYNC_RATE: u32 = 8_000;

/// The sound of one window of a file's source seconds, mono at
/// [`SYNC_RATE`]. Blocks while decoding.
pub fn mono_window(
    path: &str,
    from: f64,
    to: f64,
    stream: Option<u32>,
) -> Result<Vec<f32>, String> {
    use concat_media::{AudioDecoder, AudioOptions, SampleFormat};
    if !from.is_finite() || !to.is_finite() || from < 0.0 || to <= from {
        return Err("Invalid sound window".to_owned());
    }
    let mut decoder = AudioDecoder::open(
        path,
        &AudioOptions {
            start: Some(from),
            duration: Some(to - from),
            filters: Vec::new(),
            rate: SYNC_RATE,
            channels: 1,
            format: SampleFormat::F32,
            stream: stream.map(|index| index as usize),
        },
    )
    .map_err(|error| error.to_string())?;
    decoder.collect_f32().map_err(|error| error.to_string())
}

/// Read only the requested source window as mono PCM and analyse it off the UI thread.
/// The returned times are source positions, so clips can be moved or trimmed.
pub fn beats_between(
    path: &str,
    from: f64,
    to: f64,
    stream: Option<u32>,
) -> Result<BeatSets, String> {
    use concat_media::beat_sync::{BeatPreset, detect_audio_beats};
    use concat_media::{AudioDecoder, AudioOptions, SampleFormat};
    if !from.is_finite() || !to.is_finite() || from < 0.0 || to <= from {
        return Err("Invalid beat analysis window".to_owned());
    }
    let mut decoder = AudioDecoder::open(
        path,
        &AudioOptions {
            start: Some(from),
            duration: Some(to - from),
            filters: Vec::new(),
            rate: 16_000,
            channels: 1,
            format: SampleFormat::F32,
            stream: stream.map(|index| index as usize),
        },
    )
    .map_err(|error| error.to_string())?;
    let samples = decoder.collect_f32().map_err(|error| error.to_string())?;
    if samples.is_empty() {
        return Err("No audio in the selected clip".to_owned());
    }
    let detect = |preset| {
        detect_audio_beats(&samples, 16_000, preset)
            .into_iter()
            .map(|mut beat| {
                beat.time_sec += from;
                beat
            })
            .collect()
    };
    Ok(BeatSets {
        primary: detect(BeatPreset::MainBeats),
        secondary: detect(BeatPreset::FastRhythm),
    })
}

/// Build a reframing trajectory from the same real person masks used by cutout.
/// This blocks while inference runs and belongs on a background worker.
pub fn reframe_person(
    cutouts: &crate::Cutouts,
    request: &crate::AnalyseRequest,
    target_aspect: f32,
    responsiveness: f32,
) -> Result<Vec<(f64, concat_vision::reframe::ReframeWindow)>, String> {
    use concat_project::model::Subject;
    use concat_vision::{MaskStore, mask_dir};
    if request.still || request.subject != Subject::Person || request.ranges.len() != 1 {
        return Err("Auto reframe requires one video range and a person mask".to_owned());
    }
    let (from, to) = request.ranges[0];
    let (width, height) = request.media_size;
    if !from.is_finite()
        || !to.is_finite()
        || from < 0.0
        || to <= from
        || width == 0
        || height == 0
        || !target_aspect.is_finite()
        || target_aspect <= 0.0
        || !responsiveness.is_finite()
    {
        return Err("Invalid auto reframe inputs".to_owned());
    }
    cutouts.analyse(request, &mut |_| {})?;
    let store = MaskStore::open(&mask_dir(
        &request.project,
        &request.media_path,
        Subject::Person,
    ));
    reframe_from_store(
        &store,
        from,
        to,
        width as f32 / height as f32,
        target_aspect,
        responsiveness,
    )
}

fn reframe_from_store(
    store: &concat_vision::MaskStore,
    from: f64,
    to: f64,
    source_aspect: f32,
    target_aspect: f32,
    responsiveness: f32,
) -> Result<Vec<(f64, concat_vision::reframe::ReframeWindow)>, String> {
    // Half-second samples are sufficient for a smooth edit path while bounding
    // retained masks independently of the model's denser analysis grid.
    let count = (((to - from) * 2.0).ceil() as usize).clamp(1, 400);
    let mut masks = Vec::with_capacity(count + 1);
    for index in 0..=count {
        let time = from + (to - from) * index as f64 / count as f64;
        let mask = store
            .mask_at(time.min((to - 0.001).max(from)))
            .ok_or_else(|| format!("Missing subject mask at {time:.2}s"))?;
        masks.push((time, mask));
    }
    if masks.iter().all(|(_, mask)| mask.is_blank()) {
        return Err("No person was detected in the selected clip".to_owned());
    }
    let borrowed: Vec<_> = masks
        .iter()
        .map(|(time, mask)| (*time, mask.as_ref()))
        .collect();
    Ok(concat_vision::reframe::compute_reframe_trajectory(
        &borrowed,
        source_aspect,
        target_aspect,
        responsiveness,
    ))
}

/// Estimates human pose landmarks at each of `at_seconds` of one file from
/// the cutout's person masks, analysing it once. A moment with no person to
/// be found is `None`.
pub fn detect_person_poses(
    cutouts: &crate::Cutouts,
    request: &crate::AnalyseRequest,
    at_seconds: &[f64],
) -> Result<Vec<Option<concat_vision::pose::BodySkeleton>>, String> {
    use concat_project::model::Subject;
    use concat_vision::{MaskStore, mask_dir};
    if request.still || request.subject != Subject::Person {
        return Err("Pose detection requires a person subject on video".to_owned());
    }
    cutouts.analyse(request, &mut |_| {})?;
    let store = MaskStore::open(&mask_dir(
        &request.project,
        &request.media_path,
        Subject::Person,
    ));
    let found: Vec<_> = at_seconds
        .iter()
        .map(|at| detect_pose_from_store(&store, *at).ok())
        .collect();
    if found.iter().all(Option::is_none) {
        return Err("No human silhouette detected in this clip".to_owned());
    }
    Ok(found)
}

fn detect_pose_from_store(
    store: &concat_vision::MaskStore,
    at_seconds: f64,
) -> Result<concat_vision::pose::BodySkeleton, String> {
    let mask = store
        .mask_at(at_seconds.max(0.0))
        .ok_or_else(|| format!("Missing person mask at {at_seconds:.2}s"))?;
    concat_vision::pose::detect_pose_from_silhouette(mask.bytes(), mask.width(), mask.height())
        .ok_or_else(|| "No human silhouette detected at this frame".to_owned())
}

/// Convert a clamped source crop to the editor's scale and canvas-relative offset.
pub fn reframe_transform(
    window: concat_vision::reframe::ReframeWindow,
    source: (u32, u32),
    target: (u32, u32),
) -> Result<(f64, f64, f64), String> {
    use concat_project::model::{Framing, framing_scale};
    let (sw, sh) = (source.0 as f64, source.1 as f64);
    let (tw, th) = (target.0 as f64, target.1 as f64);
    if sw <= 0.0
        || sh <= 0.0
        || tw <= 0.0
        || th <= 0.0
        || !window.center_x.is_finite()
        || !window.center_y.is_finite()
    {
        return Err("Invalid reframe geometry".to_owned());
    }
    let fit = (tw / sw).min(th / sh);
    let scale = (framing_scale(Framing::Fill, (sw, sh), (tw, th), 0.0)
        .ok_or_else(|| "Cannot fit the source to the canvas".to_owned())?
        + 0.000_01)
        .min(concat_project::model::ranges::MAX_SCALE);
    let drawn_w = sw * fit * scale / tw;
    let drawn_h = sh * fit * scale / th;
    if drawn_w < 1.0 || drawn_h < 1.0 {
        return Err("Video aspect exceeds the supported scale range".to_owned());
    }
    // Clamp in output coordinates as a final guard against rounding or inputs
    // that could otherwise expose a thin black strip at the frame edge.
    let x = ((0.5 - f64::from(window.center_x)) * drawn_w).clamp(
        -(drawn_w - 1.0).max(0.0) / 2.0,
        (drawn_w - 1.0).max(0.0) / 2.0,
    );
    let y = ((0.5 - f64::from(window.center_y)) * drawn_h).clamp(
        -(drawn_h - 1.0).max(0.0) / 2.0,
        (drawn_h - 1.0).max(0.0) / 2.0,
    );
    Ok((x, y, scale))
}

/// The mean and spread of `path`'s picture at `seconds`, in Lab.
pub fn colour_numbers(path: &str, seconds: f64) -> Result<([f32; 3], [f32; 3]), String> {
    let stats = colour_of(path, seconds)?;
    Ok((stats.mean, stats.spread))
}

/// The Adjust panel settings that bring `path`'s picture, measured at each
/// of `times`, towards an ordinary exposure, contrast and white.
pub fn auto_adjust(path: &str, times: &[f64]) -> Result<[(&'static str, f64); 5], String> {
    let mut mean = [0f32; 3];
    let mut spread = [0f32; 3];
    let mut measured = 0f32;
    let mut failure = format!("{path}: no picture to measure");
    // A time past the end of the file is skipped, not fatal.
    for &seconds in times {
        match colour_of(path, seconds) {
            Ok(stats) => {
                for c in 0..3 {
                    mean[c] += stats.mean[c];
                    spread[c] += stats.spread[c];
                }
                measured += 1.0;
            }
            Err(error) => failure = error,
        }
    }
    if measured == 0.0 {
        return Err(failure);
    }
    Ok(auto_params(
        mean.map(|sum| sum / measured),
        spread.map(|sum| sum / measured),
    ))
}

/// The settings for a picture with this Lab mean and spread, as Adjust panel
/// keys and values. Deliberately gentle: a sunset is meant to be warm, so
/// only the excess of a cast is taken out, and a good picture is left alone.
pub fn auto_params(mean: [f32; 3], spread: [f32; 3]) -> [(&'static str, f64); 5] {
    let [light, green_magenta, blue_yellow] = mean.map(f64::from);
    // What lies beyond `slack` on either side of zero.
    let excess = |value: f64, slack: f64| value.signum() * (value.abs() - slack).max(0.0);
    let brightness = (excess(52.0 - light, 6.0) * 1.2).clamp(-30.0, 30.0);
    let flatness = f64::from(spread[0]);
    let contrast = if flatness > 1.0 {
        ((20.0 / flatness - 1.0) * 60.0).clamp(0.0, 30.0)
    } else {
        0.0
    };
    let chroma = f64::from(spread[1].hypot(spread[2]));
    // Under 2 is a black and white picture, which stays one.
    let saturation = if chroma > 2.0 {
        ((11.0 / chroma - 1.0) * 40.0).clamp(0.0, 20.0)
    } else {
        0.0
    };
    // A higher temperature in the panel cools the picture.
    let kelvin = (6500.0 + excess(blue_yellow, 8.0) * 50.0).clamp(5500.0, 8000.0);
    let tint = (-excess(green_magenta, 4.0)).clamp(-12.0, 12.0);
    [
        ("brightness", brightness.round()),
        ("contrast", contrast.round()),
        ("saturation", saturation.round()),
        ("temperature", (kelvin / 50.0).round() * 50.0),
        ("tint", tint.round()),
    ]
}

/// How the picture at `seconds` into `path` is graded.
pub fn colour_of(path: &str, seconds: f64) -> Result<Stats, String> {
    let mut decoder = open(path, seconds)?;
    let frame = decoder
        .next_frame()
        .map_err(|error| error.to_string())?
        .ok_or_else(|| format!("{path}: no picture at {seconds}s"))?;
    Stats::of(&frame).ok_or_else(|| format!("{path}: the picture could not be measured"))
}

/// The grade that makes the clip at `source` look like `reference`, each read
/// at the given time.
pub fn colour_match(source: (&str, f64), reference: (&str, f64)) -> Result<Transfer, String> {
    Ok(Transfer::between(
        &colour_of(source.0, source.1)?,
        &colour_of(reference.0, reference.1)?,
    ))
}

/// One step of a followed point.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Fix {
    /// Seconds into the media.
    pub seconds: f64,
    /// Where the point is, `0.0..=1.0` across and down the picture.
    pub x: f32,
    /// See `x`.
    pub y: f32,
}

/// Follows the point `start` (`0.0..=1.0` across and down) from `from` to `to`
/// seconds. The path ends where the point was lost.
pub fn follow(path: &str, from: f64, to: f64, start: (f32, f32)) -> Result<Vec<Fix>, String> {
    let mut decoder = open(path, from)?;
    let (w, h) = (decoder.width() as f32, decoder.height() as f32);
    let Some(first) = decoder.next_frame().map_err(|error| error.to_string())? else {
        return Ok(Vec::new());
    };
    let mut clock = at(&decoder, from);
    let mut follower = Follower::start(&first, (start.0 * w, start.1 * h));
    let mut path_out = vec![Fix {
        seconds: clock,
        x: start.0,
        y: start.1,
    }];
    while clock < to {
        let Some(frame): Option<Frame> = decoder.next_frame().map_err(|error| error.to_string())?
        else {
            break;
        };
        clock = at(&decoder, clock + 1.0 / 30.0);
        match follower.advance(&frame) {
            Some((x, y)) => path_out.push(Fix {
                seconds: clock,
                x: x / w,
                y: y / h,
            }),
            None => break,
        }
    }
    Ok(path_out)
}

/// One observed pose of a tracked region, measured relative to its first frame.
#[derive(Clone, Copy, Debug)]
pub struct RegionFix {
    /// Media time in seconds.
    pub seconds: f64,
    /// Normalized centre across the source.
    pub x: f64,
    /// Normalized centre down the source.
    pub y: f64,
    /// Relative uniform scale.
    pub scale: f64,
    /// Relative rotation in degrees (clockwise).
    pub rotation: f64,
}

/// Track a region without manufacturing observations for occluded frames.
/// Bound work to 3600 decoded frames and report an error instead of silently
/// accepting a truncated track. Uses the same decoder clock as point tracking.
pub fn follow_region(
    path: &str,
    from: f64,
    to: f64,
    start: (f32, f32),
) -> Result<Vec<RegionFix>, String> {
    use concat_vision::follow::RegionFollower;
    if !from.is_finite() || !to.is_finite() || from < 0.0 || to <= from {
        return Err("Invalid tracking span".into());
    }
    let mut decoder = open(path, from)?;
    let Some(first) = decoder.next_frame().map_err(|e| e.to_string())? else {
        return Err("No frame to track".into());
    };
    let (w, h) = (first.width() as f64, first.height() as f64);
    let centre = (f64::from(start.0) * w, f64::from(start.1) * h);
    let mut follower = RegionFollower::start(
        &first,
        (centre.0 as f32, centre.1 as f32),
        (w.min(h) * 0.12) as f32,
    )
    .ok_or_else(|| "Tracking region has insufficient texture".to_owned())?;
    let mut clock = at(&decoder, from);
    let mut result = vec![RegionFix {
        seconds: clock,
        x: f64::from(start.0),
        y: f64::from(start.1),
        scale: 1.0,
        rotation: 0.0,
    }];
    for _ in 0..3600 {
        if clock >= to || follower.exhausted() {
            return Ok(result);
        }
        let Some(frame) = decoder.next_frame().map_err(|e| e.to_string())? else {
            return Ok(result);
        };
        clock = at(&decoder, clock + 1.0 / 30.0);
        if clock > to {
            return Ok(result);
        }
        if let Some(transform) = follower.advance(&frame) {
            let (x, y) = transform.apply(centre);
            let mut rotation = transform.angle().to_degrees();
            let previous = result.last().map_or(0.0, |fix| fix.rotation);
            while rotation - previous > 180.0 {
                rotation -= 360.0;
            }
            while rotation - previous < -180.0 {
                rotation += 360.0;
            }
            result.push(RegionFix {
                seconds: clock,
                x: x / w,
                y: y / h,
                scale: transform.scale(),
                rotation,
            });
        }
    }
    Err("Tracking exceeds the 3600 frame analysis limit; shorten the clip".into())
}

#[cfg(test)]
mod auto_tests {
    use super::auto_params;

    #[test]
    fn a_good_picture_is_left_alone() {
        let settings = auto_params([52.0, 1.0, 5.0], [24.0, 9.0, 12.0]);
        assert_eq!(
            settings,
            [
                ("brightness", 0.0),
                ("contrast", 0.0),
                ("saturation", 0.0),
                ("temperature", 6500.0),
                ("tint", 0.0),
            ]
        );
    }

    #[test]
    fn a_dark_flat_warm_picture_is_lifted_and_cooled() {
        let settings = auto_params([25.0, 2.0, 20.0], [10.0, 4.0, 4.0]);
        let value = |key: &str| {
            settings
                .iter()
                .find(|(name, _)| *name == key)
                .expect("key")
                .1
        };
        assert!(value("brightness") > 10.0);
        assert!(value("contrast") > 10.0);
        assert!(value("saturation") > 0.0);
        assert!(value("temperature") > 6500.0);
    }
}

#[cfg(test)]
mod beat_tests {
    use super::*;
    use std::io::Write;

    #[test]
    fn pcm_wav_yields_source_relative_120_bpm_beats() {
        let mut wav = tempfile::NamedTempFile::new().unwrap();
        let sr = 16_000u32;
        let mut pcm = vec![0i16; sr as usize * 4];
        for beat in 1..8 {
            let start = beat * sr as usize / 2;
            for sample in &mut pcm[start..start + 320] {
                *sample = 28_000;
            }
        }
        let size = (pcm.len() * 2) as u32;
        wav.write_all(b"RIFF").unwrap();
        wav.write_all(&(36 + size).to_le_bytes()).unwrap();
        wav.write_all(b"WAVEfmt ").unwrap();
        wav.write_all(&16u32.to_le_bytes()).unwrap();
        wav.write_all(&1u16.to_le_bytes()).unwrap();
        wav.write_all(&1u16.to_le_bytes()).unwrap();
        wav.write_all(&sr.to_le_bytes()).unwrap();
        wav.write_all(&(sr * 2).to_le_bytes()).unwrap();
        wav.write_all(&2u16.to_le_bytes()).unwrap();
        wav.write_all(&16u16.to_le_bytes()).unwrap();
        wav.write_all(b"data").unwrap();
        wav.write_all(&size.to_le_bytes()).unwrap();
        for sample in pcm {
            wav.write_all(&sample.to_le_bytes()).unwrap();
        }
        wav.flush().unwrap();
        let beats = beats_between(wav.path().to_str().unwrap(), 0.0, 4.0, None).unwrap();
        assert_eq!(beats.primary.len(), 7, "{:?}", beats.primary);
        for (index, beat) in beats.primary.iter().enumerate() {
            assert!(
                (beat.time_sec - (index + 1) as f64 * 0.5).abs() <= 0.025,
                "{beat:?}"
            );
        }
        assert!(beats.secondary.len() >= beats.primary.len());
        // Exercise the edit command and the actual on-disk document, not just the detector.
        use concat_project::commands::{ClipPatch, NewMedia};
        use concat_project::model::{BeatMarker, ColorSpace, MediaKind};
        use concat_project::{Command, DocumentSettings, Editor};
        let mut editor = Editor::new();
        let media_id = editor
            .apply(Command::AddMedia {
                item: NewMedia {
                    path: wav.path().to_string_lossy().into_owned(),
                    name: "120 bpm.wav".to_owned(),
                    duration: Some(4.0),
                    kind: MediaKind::Audio,
                    width: None,
                    height: None,
                    frame_rate: None,
                    frame_rate_fraction: None,
                    video_codec: None,
                    audio_codec: Some("pcm_s16le".to_owned()),
                    has_audio: true,
                    audio_tracks: Vec::new(),
                    origin: None,
                    color_space: ColorSpace::default(),
                },
            })
            .unwrap()
            .created_id
            .unwrap();
        let track_id = editor.project().active().tracks[0].id.clone();
        let clip_id = editor
            .apply(Command::AddClip {
                media_id,
                track_id,
                start: 0.0,
                ripple: false,
            })
            .unwrap()
            .created_id
            .unwrap();
        let markers: Vec<BeatMarker> = beats
            .primary
            .iter()
            .map(|b| BeatMarker {
                source_seconds: b.time_sec,
                strength: b.strength,
                primary: true,
            })
            .collect();
        editor
            .apply(Command::UpdateClip {
                clip_id,
                patch: ClipPatch {
                    beat_markers: Some(markers),
                    ..Default::default()
                },
            })
            .unwrap();
        let settings = DocumentSettings {
            name: "Beats".to_owned(),
            width: 1920,
            height: 1080,
            rate_num: 30,
            rate_den: 1,
            canvas: [0, 0, 0, 255],
        };
        let dir = tempfile::tempdir().unwrap();
        let document_path = dir.path().join("concat.json");
        std::fs::write(
            &document_path,
            serde_json::to_vec(&editor.to_document(&settings)).unwrap(),
        )
        .unwrap();
        let document: serde_json::Value =
            serde_json::from_slice(&std::fs::read(document_path).unwrap()).unwrap();
        let stored = document["timelines"][0]["clips"][0]["beatMarkers"]
            .as_array()
            .unwrap();
        assert_eq!(stored.len(), 7);
        for (index, marker) in stored.iter().enumerate() {
            assert!(
                (marker["sourceSeconds"].as_f64().unwrap() - (index + 1) as f64 * 0.5).abs()
                    <= 0.025
            );
        }
    }
}

#[cfg(test)]
mod reframe_tests {
    use super::*;
    use concat_vision::{Mask, MaskStore};

    #[test]
    fn moving_subject_yields_smooth_keys_inside_a_vertical_canvas() {
        use concat_project::commands::NewMedia;
        use concat_project::model::{ColorSpace, KeyEase, KeyProperty, MediaKind, VideoSettings};
        use concat_project::{Command, DocumentSettings, Editor};
        let dir = tempfile::tempdir().unwrap();
        let mut store = MaskStore::open(dir.path());
        store.set_model("fixture").unwrap();
        for i in 0..=4 {
            let mut mask = Mask::filled(160, 90, 0);
            for y in 25..65 {
                for x in (10 + i * 25)..(30 + i * 25) {
                    mask.bytes_mut()[y * 160 + x] = 255;
                }
            }
            store.put(i as u64 * 500, &mask).unwrap();
        }
        let trajectory =
            reframe_from_store(&store, 0.0, 2.0, 16.0 / 9.0, 9.0 / 16.0, 0.35).unwrap();
        assert_eq!(trajectory.len(), 5);
        assert!(trajectory.first().unwrap().1.center_x < trajectory.last().unwrap().1.center_x);
        let mut editor = Editor::new();
        let media_id = editor
            .apply(Command::AddMedia {
                item: NewMedia {
                    path: "/moving-subject.mp4".to_owned(),
                    name: "Moving subject".to_owned(),
                    duration: Some(2.0),
                    kind: MediaKind::Video,
                    width: Some(1920),
                    height: Some(1080),
                    frame_rate: Some(30.0),
                    frame_rate_fraction: None,
                    video_codec: Some("h264".to_owned()),
                    audio_codec: None,
                    has_audio: false,
                    audio_tracks: Vec::new(),
                    origin: None,
                    color_space: ColorSpace::Sdr,
                },
            })
            .unwrap()
            .created_id
            .unwrap();
        let track_id = editor.project().active().tracks[0].id.clone();
        let clip_id = editor
            .apply(Command::AddClip {
                media_id,
                track_id,
                start: 0.0,
                ripple: false,
            })
            .unwrap()
            .created_id
            .unwrap();
        let timeline_id = editor.project().active_timeline_id.clone();
        let video = VideoSettings {
            width: 1080,
            height: 1920,
            ..editor.project().active().video
        };
        let mut commands = vec![Command::SetTimelineVideo { timeline_id, video }];
        for (time, window) in trajectory {
            let (x, y, scale) = reframe_transform(window, (1920, 1080), (1080, 1920)).unwrap();
            let fit = (1080.0_f64 / 1920.0).min(1920.0_f64 / 1080.0);
            let drawn_w = 1920.0 * fit * scale / 1080.0;
            let drawn_h = 1080.0 * fit * scale / 1920.0;
            assert!(x.abs() <= (drawn_w - 1.0) / 2.0 + 1e-6);
            assert!(y.abs() <= (drawn_h - 1.0) / 2.0 + 1e-6);
            for (property, value) in [
                (KeyProperty::OffsetX, x),
                (KeyProperty::OffsetY, y),
                (KeyProperty::Scale, scale),
            ] {
                commands.push(Command::SetClipKey {
                    clip_id: clip_id.clone(),
                    property,
                    at: time / 2.0,
                    value,
                    ease: KeyEase::default(),
                });
            }
        }
        editor.apply(Command::Batch { commands }).unwrap();
        let settings = DocumentSettings {
            name: "Reframe".to_owned(),
            width: 1080,
            height: 1920,
            rate_num: 30,
            rate_den: 1,
            canvas: [0, 0, 0, 255],
        };
        let file = dir.path().join("concat.json");
        std::fs::write(
            &file,
            serde_json::to_vec(&editor.to_document(&settings)).unwrap(),
        )
        .unwrap();
        let doc: serde_json::Value = serde_json::from_slice(&std::fs::read(file).unwrap()).unwrap();
        let keys = doc["timelines"][0]["clips"][0]["keys"].as_array().unwrap();
        assert!(
            keys.iter()
                .filter(|key| key["property"] == "offsetX")
                .count()
                >= 2
        );
        assert!(editor.undo());
        assert!(editor.project().active().clips[0].keys.is_empty());
    }

    #[test]
    fn detect_pose_from_store_extracts_human_skeleton() {
        let dir = tempfile::tempdir().unwrap();
        let mut store = MaskStore::open(dir.path());
        store.set_model("fixture").unwrap();
        let mut mask = Mask::filled(128, 128, 0);
        let bytes = mask.bytes_mut();
        for y in 12..28 {
            for x in 56..72 {
                bytes[y * 128 + x] = 255;
            }
        }
        for y in 30..70 {
            for x in 42..86 {
                bytes[y * 128 + x] = 255;
            }
        }
        for y in 70..118 {
            for x in 48..80 {
                bytes[y * 128 + x] = 255;
            }
        }
        store.put(500, &mask).unwrap();
        let skel = detect_pose_from_store(&store, 0.5).expect("pose");
        assert!(skel.left_eye.x < skel.right_eye.x);
        assert!(skel.nose.y < skel.left_hip.y);
    }
}

/// Find active audio intervals using 20 ms RMS windows on decoded mono PCM.
/// This is an energy gate, not a speech classifier: callers must choose a
/// dialogue source. Returned times are relative to the requested source span.
pub fn rms_activity(
    path: &str,
    from: f64,
    duration: f64,
    stream: Option<u32>,
    threshold_db: f64,
) -> Result<Vec<(f64, f64)>, String> {
    use concat_media::{AudioDecoder, AudioOptions, SampleFormat};
    if !from.is_finite()
        || from < 0.0
        || !duration.is_finite()
        || !(0.0..=1800.0).contains(&duration)
        || duration == 0.0
        || !threshold_db.is_finite()
        || !(-90.0..=0.0).contains(&threshold_db)
    {
        return Err("Invalid dialogue analysis window".into());
    }
    let mut decoder = AudioDecoder::open(
        path,
        &AudioOptions {
            start: Some(from),
            duration: Some(duration),
            filters: Vec::new(),
            rate: 16_000,
            channels: 1,
            format: SampleFormat::F32,
            stream: stream.map(|v| v as usize),
        },
    )
    .map_err(|error| error.to_string())?;
    let limit = (duration * 16_000.0).ceil() as usize;
    let threshold = 10f64.powf(threshold_db / 10.0);
    let mut intervals = Vec::new();
    let mut n = 0usize;
    let mut sum = 0.0;
    let mut count = 0usize;
    let mut active = None;
    while n < limit {
        let Some(samples) = decoder.next_f32().map_err(|e| e.to_string())? else {
            break;
        };
        for sample in samples.into_iter().take(limit - n) {
            if !sample.is_finite() {
                return Err("Non-finite dialogue audio".into());
            }
            sum += f64::from(sample).powi(2);
            count += 1;
            n += 1;
            if count == 320 {
                let start = (n - count) as f64 / 16_000.0;
                if sum / count as f64 >= threshold {
                    if active.is_none() {
                        active = Some(start);
                    }
                } else if let Some(a) = active.take() {
                    intervals.push((a, start));
                }
                sum = 0.0;
                count = 0;
            }
        }
    }
    if n == 0 {
        return Err("No dialogue audio decoded".into());
    }
    if let Some(a) = active {
        intervals.push((a, (n as f64 / 16_000.0).min(duration)));
    }
    Ok(intervals)
}
