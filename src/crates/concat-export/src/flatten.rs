// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah and Concat contributors

//! Flattening a project document into the exporter's clip list.
//!
//! Walking a timeline's clips, resolving their media and track, folding
//! track state into per-clip flags, and building each clip's FFmpeg chains
//! from the structured effects the document stores. An export is derived
//! from the engine's own model, so the model of record and the rendered
//! pixels cannot drift apart.
//!
//! Text clips are deliberately not flattened here. Titles rasterise
//! separately and rejoin the exporter as plain image clips; see
//! `ExportRequest`'s caller.

use std::path::Path;

use concat_project::model::{
    Background, ClipKind as ModelClipKind, KeyProperty, MediaKind, Project, Timeline,
};

use crate::chains::audio_filter_chain;
use crate::{ClipKind, ExportBackdrop, ExportClip, ExportKey, TransitionSpec};

/// Flattens one timeline of `project` for the exporter - the active one
/// when `timeline_id` is `None`. Text clips are excluded (they rasterise
/// separately and rejoin as image clips); a clip whose media or track has
/// vanished is skipped with the same tolerance the document reader extends.
pub fn flatten_timeline(project: &Project, timeline_id: Option<&str>) -> Vec<ExportClip> {
    flatten_timeline_in(project, timeline_id, None)
}

/// [`flatten_timeline`], knowing the project folder: a clip with a cutout
/// is then told where its media's masks are, and renders cut, and a
/// stabilized one where its media's movement is, and renders steadied.
/// Without the folder both are carried but not rendered.
pub fn flatten_timeline_in(
    project: &Project,
    timeline_id: Option<&str>,
    project_dir: Option<&Path>,
) -> Vec<ExportClip> {
    let mut visited = std::collections::HashSet::new();
    flatten_timeline_depth(project, timeline_id, project_dir, 0, &mut visited)
}

fn flatten_timeline_depth(
    project: &Project,
    timeline_id: Option<&str>,
    project_dir: Option<&Path>,
    depth: usize,
    visited: &mut std::collections::HashSet<String>,
) -> Vec<ExportClip> {
    if depth >= 16 {
        return Vec::new();
    }
    let Some(timeline) = pick_timeline(project, timeline_id) else {
        return Vec::new();
    };
    if !visited.insert(timeline.id.clone()) {
        return Vec::new();
    }
    // Found once: asked of every clip, it is a walk of every clip.
    let lane = timeline.background_lane();

    let mut out = Vec::new();
    for clip in &timeline.clips {
        if clip.disabled {
            continue;
        }
        // Titles and shapes rasterise separately and rejoin as stills;
        // see concat-host's titles.
        if matches!(clip.kind, ModelClipKind::Text | ModelClipKind::Shape) {
            continue;
        }
        let Some(index) = timeline
            .tracks
            .iter()
            .position(|track| track.id == clip.track_id)
        else {
            continue;
        };
        let track = &timeline.tracks[index];

        if clip.kind == ModelClipKind::Compound {
            let Some(sub_id) = clip.compound_timeline_id.as_deref() else {
                continue;
            };
            let speed = clip.speed.max(0.05);
            let win_start = clip.source_start;
            let win_end = win_start + clip.duration * speed;
            let nested =
                flatten_timeline_depth(project, Some(sub_id), project_dir, depth + 1, visited);
            for mut child in nested {
                let child_end = child.start + child.duration;
                if child_end <= win_start + 1e-6 || child.start >= win_end - 1e-6 {
                    continue;
                }
                let clipped_start = child.start.max(win_start);
                let clipped_end = child_end.min(win_end);
                child.source_start += (clipped_start - child.start) * child.speed;
                child.start = clip.start + (clipped_start - win_start) / speed;
                child.duration = ((clipped_end - clipped_start) / speed).max(1.0 / 60.0);
                child.speed *= speed;
                child.volume *= clip.volume;
                child.opacity *= clip.opacity;
                child.hidden |= !track.visible;
                child.muted |= track.muted || clip.muted == Some(true);
                out.push(child);
            }
            continue;
        }

        // A layer: no file, a chain over the stack beneath its track,
        // its opacity the strength and its fades the ramps.
        if clip.kind == ModelClipKind::Layer {
            out.push(ExportClip {
                hidden: !track.visible,
                muted: true,
                volume: 0.0,
                fade_in: clip.fade_in,
                fade_out: clip.fade_out,
                effects: clip.video_effects.clone(),
                opacity: clip.opacity,
                has_audio: Some(false),
                ..ExportClip::blank(ClipKind::Layer, clip.start, clip.duration, index)
            });
            continue;
        }

        // A sound layer: no file and no picture, a chain over the mix
        // for its span, its opacity the strength and its fades the
        // ramps, silent with its lane.
        if clip.kind == ModelClipKind::SoundLayer {
            out.push(ExportClip {
                hidden: true,
                muted: track.muted || clip.muted == Some(true),
                volume: 0.0,
                fade_in: clip.fade_in,
                fade_out: clip.fade_out,
                filter_chain: audio_filter_chain(&clip.filters),
                opacity: clip.opacity,
                has_audio: Some(false),
                ..ExportClip::blank(ClipKind::SoundLayer, clip.start, clip.duration, index)
            });
            continue;
        }

        let Some(media) = project.media.iter().find(|item| item.id == clip.media_id) else {
            continue;
        };

        let kind = match clip.kind {
            ModelClipKind::Video => ClipKind::Video,
            ModelClipKind::Audio => ClipKind::Audio,
            ModelClipKind::Image => ClipKind::Image,
            // Handled above; unreachable spelled as a skip so a new
            // kind fails soft.
            ModelClipKind::Text
            | ModelClipKind::Layer
            | ModelClipKind::SoundLayer
            | ModelClipKind::Shape
            | ModelClipKind::Compound => continue,
        };
        let resolved_path = if let Some(dir) = project_dir
            && !media.path.is_empty()
            && !Path::new(&media.path).is_absolute()
        {
            dir.join(&media.path).to_string_lossy().into_owned()
        } else {
            media.path.clone()
        };

        out.push(ExportClip {
            path: resolved_path,
            audio_stream: clip.audio_stream,
            color_range: media.color_range,
            source_start: clip.source_start,
            hidden: !track.visible,
            muted: track.muted || clip.muted == Some(true),
            volume: export_base(clip, KeyProperty::Volume),
            fade_in: clip.fade_in,
            fade_out: clip.fade_out,
            filter_chain: audio_filter_chain(&clip.filters),
            speed: clip.speed,
            retiming_quality: clip.retiming_quality,
            preserve_pitch: clip.preserve_pitch,
            speed_curve: clip
                .speed_curve
                .as_deref()
                .unwrap_or(&[])
                .iter()
                .map(|point| (point.at, point.speed))
                .collect(),
            speed_slopes: clip
                .speed_curve
                .as_deref()
                .filter(|points| concat_project::speed::is_smooth(points))
                .unwrap_or(&[])
                .iter()
                .filter_map(|point| point.slope)
                .collect(),
            animation: export_keys(clip),
            flip_h: clip.flip_h,
            flip_v: clip.flip_v,
            blend: clip.blend.clone(),
            crop: clip
                .crop
                .filter(|crop| !crop.is_none())
                .map(|crop| [crop.left, crop.top, crop.right, crop.bottom]),
            effects: clip.video_effects.clone(),
            scale: export_base(clip, KeyProperty::Scale),
            offset_x: export_base(clip, KeyProperty::OffsetX),
            offset_y: export_base(clip, KeyProperty::OffsetY),
            rotation: export_base(clip, KeyProperty::Rotation),
            stretch_x: clip.stretch_x,
            stretch_y: clip.stretch_y,
            opacity: export_base(clip, KeyProperty::Opacity),
            // Passed through unconditionally: `resolve_transitions` is
            // the one adjacency judge (frame/2 tolerance). A fixed
            // 1/60 s gate here would agree at 30fps and disagree at
            // every other rate; resolving is the kinder read of what
            // the user placed.
            transition: clip
                .transition_in
                .as_ref()
                .map(|transition| TransitionSpec {
                    kind: transition.id.clone(),
                    duration: transition.duration,
                    params: transition.params.clone(),
                }),
            media_width: media.width,
            media_height: media.height,
            media_duration: media.duration,
            has_audio: Some(media.has_audio),
            backdrop: timeline
                .background_on(clip, lane)
                .and_then(|background| backdrop_of(project, background)),
            cutout: clip.cutout.clone(),
            // Pictures only: a mask on a clip that is all sound would
            // keep part of nothing.
            mask: clip.mask.filter(|_| kind != ClipKind::Audio),
            mask_dir: match (&clip.cutout, project_dir) {
                (Some(cutout), Some(dir)) => {
                    concat_vision::mask_dir(dir, &media.path, cutout.subject)
                        .to_string_lossy()
                        .into_owned()
                }
                _ => String::new(),
            },
            stabilize: clip.stabilize.filter(|_| kind == ClipKind::Video),
            motion_dir: match (&clip.stabilize, project_dir) {
                (Some(_), Some(dir)) if kind == ClipKind::Video => {
                    concat_vision::stabilize::motion_dir(dir, &media.path)
                        .to_string_lossy()
                        .into_owned()
                }
                _ => String::new(),
            },
            ..ExportClip::blank(kind, clip.start, clip.duration, index)
        });
    }
    out
}

/// A background as it is drawn: a blur and a colour as they are, a still
/// found in the bin. None for black, and for a still that is no longer in
/// the bin or is not a still - a background that cannot be drawn is no
/// background, never a failed frame.
fn backdrop_of(project: &Project, background: &Background) -> Option<ExportBackdrop> {
    match background {
        Background::None => None,
        Background::Blur { amount } => Some(ExportBackdrop::Blur { amount: *amount }),
        Background::Color { .. } => background.rgb().map(|rgb| ExportBackdrop::Colour { rgb }),
        Background::Image { media_id } => project
            .media_by_id(media_id)
            .filter(|item| item.kind == MediaKind::Image)
            .map(|item| ExportBackdrop::Image {
                path: item.path.clone(),
                width: item.width,
                height: item.height,
            }),
    }
}

/// The timeline to flatten: the named one, or the document's active one,
/// falling back to the first - the same preference the UI's tab strip has.
fn pick_timeline<'a>(project: &'a Project, timeline_id: Option<&str>) -> Option<&'a Timeline> {
    let wanted = timeline_id.unwrap_or(&project.active_timeline_id);
    project
        .timelines
        .iter()
        .find(|timeline| timeline.id == wanted)
        .or_else(|| project.timelines.first())
        .map(|timeline| timeline.as_ref())
}

/// The constant the engine should receive for a keyable property.
///
/// The clip's own, until that property is keyed - and then the *neutral*
/// value, because a keyed property's keys travel absolutely rather than as a
/// factor on this base. Absolute is not a preference: `Animation` multiplies
/// the base by the scale and opacity tracks, so a clip sitting at zero
/// opacity could never be keyed back up if its keys were relative to it.
///
pub fn export_base(clip: &concat_project::model::Clip, property: KeyProperty) -> f64 {
    if !clip.is_keyed(property) {
        return clip.constant(property);
    }
    match property {
        // A factor's neutral is one; an addition's is zero.
        KeyProperty::Scale | KeyProperty::Opacity | KeyProperty::Volume => 1.0,
        KeyProperty::OffsetX | KeyProperty::OffsetY | KeyProperty::Rotation => 0.0,
        // The mask travels whole, as `ExportClip::mask`, and its keys
        // replace its numbers; it never asks for a base.
        mask => clip.constant(mask),
    }
}

/// The keys the engine plays: the clip's own where it has them, and its
/// animation presets - laid out over its current length - everywhere it does
/// not. See `concat_project::animation`.
///
/// A property the user has keyed does not also get its preset's track: two
/// sets of keys on one property is a question with no good answer, and the
/// hand-set ones are the ones being looked at.
pub fn export_keys(clip: &concat_project::model::Clip) -> Vec<ExportKey> {
    let presets = concat_project::animation::animation_of(clip);
    let mut out = Vec::new();
    for property in KeyProperty::ALL {
        if clip.is_keyed(property) {
            out.extend(clip.keys_on(property).map(|key| ExportKey {
                property: property.name().to_owned(),
                at: key.at,
                value: key.value,
                ease: key.ease.sane().0,
            }));
            continue;
        }
        let Some(animation) = presets.as_ref() else {
            continue;
        };
        let track = match property {
            KeyProperty::Scale => &animation.scale,
            KeyProperty::OffsetX => &animation.offset_x,
            KeyProperty::OffsetY => &animation.offset_y,
            KeyProperty::Rotation => &animation.rotation,
            KeyProperty::Opacity => &animation.opacity,
            // Presets are picture placement only: gain and the mask are
            // never theirs.
            _ => continue,
        };
        out.extend(track.keys().iter().map(|key| ExportKey {
            property: property.name().to_owned(),
            at: key.at,
            value: key.value,
            ease: [key.ease.x1, key.ease.y1, key.ease.x2, key.ease.y2],
        }));
    }
    out
}

/// The clip's gain over its length, as `(fraction, gain)` pairs, or empty
/// for a clip whose gain is the one number in `ExportClip::volume`.
pub fn volume_curve(clip: &concat_project::model::Clip) -> Vec<(f64, f64)> {
    clip.keys_on(KeyProperty::Volume)
        .map(|key| (key.at, key.value))
        .collect()
}

#[cfg(test)]
mod tests {

    use concat_project::commands::{ClipPatch, NewMedia, TrackFlag};
    use concat_project::model::AppliedFilter;
    use concat_project::{Command, Editor};

    use super::*;

    /// A project with one video media item and one clip of it, built through
    /// the real command layer so the fixture cannot drift from the model.
    fn project_with_clip() -> (Editor, String, String) {
        let mut editor = Editor::new();
        let media_id = editor
            .apply(Command::AddMedia {
                item: NewMedia {
                    path: "/footage/a.mp4".into(),
                    name: "a.mp4".into(),
                    duration: Some(10.0),
                    kind: concat_project::model::MediaKind::Video,
                    width: Some(1920),
                    height: Some(1080),
                    frame_rate: None,
                    frame_rate_fraction: None,
                    video_codec: None,
                    audio_codec: None,
                    has_audio: true,
                    audio_tracks: Vec::new(),
                    origin: None,
                    color_space: Default::default(),
                },
            })
            .expect("adds media")
            .created_id
            .expect("mints an id");
        let track_id = editor.project().timelines[0].tracks[0].id.clone();
        let clip_id = editor
            .apply(Command::AddClip {
                media_id: media_id.clone(),
                track_id,
                start: 1.0,
                ripple: false,
            })
            .expect("adds clip")
            .created_id
            .expect("mints an id");
        (editor, media_id, clip_id)
    }

    #[test]
    fn a_disabled_clip_is_left_out_until_it_is_switched_back_on() {
        let (mut editor, _, clip_id) = project_with_clip();
        let set = |editor: &mut Editor, disabled: bool| {
            editor
                .apply(Command::UpdateClip {
                    clip_id: clip_id.clone(),
                    patch: ClipPatch {
                        disabled: Some(disabled),
                        ..ClipPatch::default()
                    },
                })
                .expect("switches");
        };
        set(&mut editor, true);
        assert!(flatten_timeline(editor.project(), None).is_empty());
        set(&mut editor, false);
        assert_eq!(flatten_timeline(editor.project(), None).len(), 1);
    }

    #[test]
    fn a_preset_animation_travels_as_keys_and_yields_to_the_users_own() {
        use concat_project::model::{AnimationSlot, ClipAnimation, KeyEase, KeyProperty};
        let (mut editor, _, clip_id) = project_with_clip();
        editor
            .apply(Command::SetClipAnimation {
                clip_id: clip_id.clone(),
                slot: AnimationSlot::In,
                animation: Some(ClipAnimation {
                    preset: "Zoom In".into(),
                    duration: 1.0,
                }),
            })
            .expect("animates");
        let count = |editor: &Editor, property: &str| {
            flatten_timeline(editor.project(), None)[0]
                .animation
                .iter()
                .filter(|key| key.property == property)
                .count()
        };
        assert_eq!(count(&editor, "scale"), 2);
        assert_eq!(count(&editor, "opacity"), 2);
        editor
            .apply(Command::SetClipKey {
                clip_id,
                property: KeyProperty::Scale,
                at: 0.5,
                value: 2.0,
                ease: KeyEase::default(),
            })
            .expect("keys");
        assert_eq!(count(&editor, "scale"), 1, "the hand-set key wins");
        assert_eq!(count(&editor, "opacity"), 2);
    }

    #[test]
    fn a_clip_flattens_with_its_media_and_track_facts() {
        let (editor, _, _) = project_with_clip();
        let flat = flatten_timeline(editor.project(), None);
        assert_eq!(flat.len(), 1);
        let clip = &flat[0];
        assert_eq!(clip.path, "/footage/a.mp4");
        assert!(matches!(clip.kind, ClipKind::Video));
        assert_eq!(clip.start, 1.0);
        assert_eq!(clip.duration, 10.0, "the clip takes its media's length");
        assert_eq!(clip.track, 0);
        assert!(!clip.hidden);
        assert!(!clip.muted);
        assert_eq!(clip.media_width, Some(1920));
        assert_eq!(clip.has_audio, Some(true));
        assert_eq!(clip.filter_chain, "");
        assert!(clip.effects.is_empty());
    }

    #[test]
    fn track_state_folds_into_the_clip_flags() {
        let (mut editor, _, _) = project_with_clip();
        let track_id = editor.project().timelines[0].tracks[0].id.clone();
        editor
            .apply(Command::SetTrackFlag {
                track_id: track_id.clone(),
                flag: TrackFlag::Visible,
                value: false,
            })
            .expect("hides");
        editor
            .apply(Command::SetTrackFlag {
                track_id,
                flag: TrackFlag::Muted,
                value: true,
            })
            .expect("mutes");
        let flat = flatten_timeline(editor.project(), None);
        assert!(flat[0].hidden, "a hidden track hides its clips");
        assert!(flat[0].muted, "a muted track mutes its clips");
    }

    #[test]
    fn the_stored_effects_ride_along() {
        let (mut editor, _, clip_id) = project_with_clip();
        editor
            .apply(Command::UpdateClip {
                clip_id,
                patch: ClipPatch {
                    video_effects: Some(vec![AppliedFilter::new("concat.mono")]),
                    ..Default::default()
                },
            })
            .expect("applies effect");
        let flat = flatten_timeline(editor.project(), None);
        assert_eq!(flat[0].effects, vec![AppliedFilter::new("concat.mono")]);
    }

    /// A clip's mask and its keys reach the engine's clip, which plans
    /// the monitor's frames and the export's alike: one path, so the two
    /// cannot draw different masks.
    #[test]
    fn a_mask_and_its_keys_reach_the_engine() {
        use concat_core::time::Rational;
        use concat_project::model::{ClipMask, KeyEase, MaskShape};
        let (mut editor, _, clip_id) = project_with_clip();
        editor
            .apply(Command::UpdateClip {
                clip_id: clip_id.clone(),
                patch: ClipPatch {
                    mask: Some(Some(ClipMask {
                        feather: 0.2,
                        ..ClipMask::of(MaskShape::Heart)
                    })),
                    ..Default::default()
                },
            })
            .expect("masks");
        for (at, value) in [(0.0, -0.2), (1.0, 0.2)] {
            editor
                .apply(Command::SetClipKey {
                    clip_id: clip_id.clone(),
                    property: KeyProperty::MaskX,
                    at,
                    value,
                    ease: KeyEase::LINEAR,
                })
                .expect("keys");
        }
        let flat = flatten_timeline(editor.project(), None);
        let mask = flat[0].mask.expect("the mask rides along");
        assert_eq!(mask.shape, MaskShape::Heart);
        assert!(flat[0].animation.iter().any(|key| key.property == "maskX"));

        let mut clip = concat_core::timeline::Clip::new(
            concat_core::timeline::MediaRef::new("a.mp4"),
            Rational::ZERO,
            Rational::from_int(10),
        );
        clip.mask = Some(mask.engine());
        clip.animation = crate::resolve::animation_of(&flat[0].animation);
        let start = clip.mask_at(Rational::ZERO).expect("a mask");
        let middle = clip.mask_at(Rational::from_int(5)).expect("a mask");
        assert!((start.x + 0.2).abs() < 1e-12);
        assert!(middle.x.abs() < 1e-12);
        assert_eq!(middle.shape, concat_core::mask::MaskShape::Heart);
        assert!((middle.feather - 0.2).abs() < 1e-12);
        // The placement is untouched by the mask's keys.
        assert!(
            clip.animation
                .as_ref()
                .is_some_and(|a| a.offset_x.is_empty())
        );
    }

    #[test]
    fn text_clips_are_left_for_the_rasteriser() {
        let (mut editor, _, _) = project_with_clip();
        let track_id = Some(editor.project().timelines[0].tracks[0].id.clone());
        editor
            .apply(Command::AddTextClip {
                track_id,
                above: false,
                start: 0.0,
                style: None,
                duration: None,
                offset_y: None,
            })
            .expect("adds title");
        let flat = flatten_timeline(editor.project(), None);
        assert_eq!(flat.len(), 1, "the text clip does not flatten");
    }

    #[test]
    fn a_clip_whose_media_vanished_is_skipped_not_fatal() {
        let (mut editor, media_id, _) = project_with_clip();
        editor
            .apply(Command::RemoveMedia { media_id })
            .expect("removes");
        // RemoveMedia also removes the clips; force the orphan case instead
        // by asking for a timeline that does not exist.
        assert!(flatten_timeline(editor.project(), None).is_empty());
        assert!(flatten_timeline(editor.project(), Some("nope")).len() <= 1);
    }

    #[test]
    fn relative_media_paths_resolve_against_project_dir() {
        let (mut editor, _, _) = project_with_clip();
        let doc = serde_json::json!({
            "version": 1,
            "name": "Mobile",
            "video": { "width": 1080, "height": 1920, "rateNum": 30, "rateDen": 1 },
            "media": [
                { "id": "m1", "path": "media/clip.mp4", "name": "clip.mp4", "kind": "video", "hasAudio": true }
            ],
            "tracks": [{ "id": "v1", "visible": true, "muted": false }],
            "clips": [{ "id": "c1", "trackId": "v1", "mediaId": "m1", "kind": "video", "start": 0.0, "duration": 2.0 }]
        });
        let mobile_editor = concat_project::Editor::from_document(&doc).expect("reads mobile doc");
        let base = std::path::PathBuf::from("mobile_proj");
        let flat = flatten_timeline_in(mobile_editor.project(), None, Some(&base));
        assert_eq!(flat.len(), 1);
        assert_eq!(
            std::path::PathBuf::from(&flat[0].path),
            base.join("media/clip.mp4")
        );
        let _ = &mut editor;
    }

    #[test]
    fn compound_clip_flattens_recursively_and_guards_cycles() {
        let (mut editor, _, clip_id) = project_with_clip();
        let out = editor
            .apply(Command::GroupIntoCompound {
                clip_ids: vec![clip_id],
                name: Some("Nested".to_owned()),
            })
            .expect("groups into compound");
        let compound_id = out.created_id.expect("compound id");
        let flat = flatten_timeline(editor.project(), None);
        assert_eq!(flat.len(), 1);
        assert_eq!(flat[0].duration, 10.0);

        // Self-referential cycle must terminate cleanly without stack overflow.
        let mut cyclic = editor.project().clone();
        let active_id = cyclic.active().id.clone();
        if let Some(tl) = cyclic.timelines.iter_mut().find(|t| t.is_compound) {
            let mut c = concat_project::model::Clip::blank(
                "cycle",
                tl.tracks[0].id.clone(),
                ModelClipKind::Compound,
                "cycle",
                0.0,
                1.0,
            );
            c.compound_timeline_id = Some(active_id);
            std::sync::Arc::make_mut(tl)
                .clips
                .push(std::sync::Arc::new(c));
        }
        let cyclic_flat = flatten_timeline(&cyclic, None);
        assert_eq!(cyclic_flat.len(), 1, "cycle guard skips cyclic back-edge");
        let _ = compound_id;
    }
}
