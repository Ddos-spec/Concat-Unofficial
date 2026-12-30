// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah and Concat contributors

//! "Paste attributes": one clip wearing another's look and sound, and
//! keeping what it is - its file, its place, its length, its speed and its
//! words.

use crate::model::{Clip, ClipKey, ClipKind, KeyProperty};

/// A clip that has a place in the frame to be moved about.
fn placed(kind: ClipKind) -> bool {
    matches!(
        kind,
        ClipKind::Video | ClipKind::Image | ClipKind::Text | ClipKind::Shape | ClipKind::Compound
    )
}

/// A clip that changes what is seen: a placed one, or a picture layer.
fn seen(kind: ClipKind) -> bool {
    placed(kind) || kind == ClipKind::Layer
}

/// A clip with sound of its own.
fn heard(kind: ClipKind) -> bool {
    matches!(
        kind,
        ClipKind::Video | ClipKind::Audio | ClipKind::Compound
    )
}

/// `target` as it is once `source`'s attributes are pasted on it. Only what
/// both kinds of clip have is taken: a song takes a video's volume and
/// fades but not its crop, and a title takes another title's style but
/// keeps its own words. Where the source has keyframes on something taken,
/// they come with it, as they are what is seen.
pub fn with_attributes(target: &Clip, source: &Clip) -> Clip {
    let mut out = target.clone();
    let both = |test: fn(ClipKind) -> bool| test(source.kind) && test(target.kind);
    let mut taken: Vec<KeyProperty> = Vec::new();

    if both(placed) {
        out.scale = source.scale;
        out.offset_x = source.offset_x;
        out.offset_y = source.offset_y;
        out.rotation = source.rotation;
        out.stretch_x = source.stretch_x;
        out.stretch_y = source.stretch_y;
        out.flip_h = source.flip_h;
        out.flip_v = source.flip_v;
        out.blend = source.blend.clone();
        out.crop = source.crop;
        out.mask = source.mask;
        out.background = source.background.clone();
        out.animation_in = source.animation_in.clone();
        out.animation_out = source.animation_out.clone();
        out.animation_combo = source.animation_combo.clone();
        taken.extend([
            KeyProperty::Scale,
            KeyProperty::OffsetX,
            KeyProperty::OffsetY,
            KeyProperty::Rotation,
            KeyProperty::MaskX,
            KeyProperty::MaskY,
            KeyProperty::MaskWidth,
            KeyProperty::MaskHeight,
            KeyProperty::MaskRotation,
            KeyProperty::MaskRoundness,
            KeyProperty::MaskFeather,
        ]);
    }
    if both(seen) {
        out.video_effects = source.video_effects.clone();
        out.opacity = source.opacity;
        taken.push(KeyProperty::Opacity);
    }
    if both(heard) {
        out.volume = source.volume;
        out.preserve_pitch = source.preserve_pitch;
        out.filters = source.filters.clone();
        taken.push(KeyProperty::Volume);
    }
    let layers = source.kind == target.kind
        && matches!(target.kind, ClipKind::Layer | ClipKind::SoundLayer);
    if both(heard) || layers {
        // No ramp may be longer than the clip it ramps.
        out.fade_in = source.fade_in.min(target.duration);
        out.fade_out = source.fade_out.min(target.duration);
    }
    if source.kind == ClipKind::SoundLayer && target.kind == ClipKind::SoundLayer {
        out.filters = source.filters.clone();
        out.opacity = source.opacity;
        taken.push(KeyProperty::Opacity);
    }
    if let (Some(style), Some(own)) = (&source.text, &target.text) {
        let mut style = style.clone();
        style.content = own.content.clone();
        style.runs = own.runs.clone();
        style.spoken = own.spoken.clone();
        out.text = Some(style);
    }
    if let (Some(shape), Some(own)) = (&source.shape, &target.shape) {
        let mut shape = shape.clone();
        shape.kind = own.kind;
        out.shape = Some(shape);
    }

    let mut keys: Vec<ClipKey> = target
        .keys
        .iter()
        .filter(|key| !taken.contains(&key.property))
        .chain(
            source
                .keys
                .iter()
                .filter(|key| taken.contains(&key.property)),
        )
        .copied()
        .collect();
    keys.sort_by(|a, b| {
        (a.property as u8)
            .cmp(&(b.property as u8))
            .then(a.at.total_cmp(&b.at))
    });
    out.keys = keys;
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn clip(id: &str, kind: ClipKind) -> Clip {
        Clip::blank(
            id.to_owned(),
            "t1".to_owned(),
            kind,
            id.to_owned(),
            0.0,
            2.0,
        )
    }

    fn key(property: KeyProperty, at: f64, value: f64) -> ClipKey {
        ClipKey {
            property,
            at,
            value,
            ease: Default::default(),
        }
    }

    #[test]
    fn a_video_gives_another_its_look_and_keeps_the_others_place() {
        let mut source = clip("a", ClipKind::Video);
        source.scale = 2.0;
        source.volume = 0.5;
        source.fade_in = 5.0;
        source.blend = "screen".to_owned();
        source.keys = vec![key(KeyProperty::Scale, 0.0, 1.0)];
        let mut target = clip("b", ClipKind::Video);
        target.start = 7.0;
        target.media_id = "m2".to_owned();
        target.keys = vec![
            key(KeyProperty::Scale, 0.5, 3.0),
            key(KeyProperty::Volume, 0.5, 0.2),
        ];
        let out = with_attributes(&target, &source);
        assert_eq!((out.id.as_str(), out.start), ("b", 7.0));
        assert_eq!(out.media_id, "m2");
        assert_eq!((out.scale, out.volume, out.fade_in), (2.0, 0.5, 2.0));
        assert_eq!(out.blend, "screen");
        // Both keyed properties are the source's now: its scale key, and no
        // volume key because it has none.
        assert_eq!(out.keys, vec![key(KeyProperty::Scale, 0.0, 1.0)]);
    }

    #[test]
    fn a_song_takes_only_the_sound_from_a_video() {
        let mut source = clip("a", ClipKind::Video);
        source.scale = 2.0;
        source.volume = 0.25;
        let out = with_attributes(&clip("b", ClipKind::Audio), &source);
        assert_eq!((out.scale, out.volume), (1.0, 0.25));
    }
}
