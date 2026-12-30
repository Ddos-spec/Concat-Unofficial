// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer and Concat contributors

//! Animation presets: the named ways a clip comes in, goes out, or moves
//! for its whole length, as keys the engine can play.
//!
//! The document stores a name and a length per slot, not keys: a preset
//! re-materialises for the clip's current length every time it is asked
//! for, so trimming a clip keeps its half-second fade a half-second.
//! `concat_export::flatten::export_keys` lays these under the user's own
//! keys, so the monitor and the export play the same motion. The
//! shapes are relative to the clip's own placement (see the engine's
//! `animate` module), so a preset never has to know where the clip sits.

use concat_core::animate::{Animation, Ease, Key, Track};

use crate::model::{AnimationSlot, Clip, ClipAnimation};

/// One shape: what it is called, and its keys over the slot as `(property,
/// at-within-slot, value, ease)`.
struct Shape {
    name: &'static str,
    keys: &'static [(Prop, f64, f64, Ease)],
}

#[derive(Clone, Copy)]
enum Prop {
    Scale,
    X,
    Y,
    Rotation,
    Opacity,
}

use Prop::{Opacity, Rotation, Scale, X, Y};

/// The In shapes, in the order a menu lists them.
const IN: &[Shape] = &[
    Shape {
        name: "Fade",
        keys: &[
            (Opacity, 0.0, 0.0, Ease::LINEAR),
            (Opacity, 1.0, 1.0, Ease::OUT),
        ],
    },
    Shape {
        name: "Zoom In",
        keys: &[
            (Scale, 0.0, 0.5, Ease::LINEAR),
            (Scale, 1.0, 1.0, Ease::OUT),
            (Opacity, 0.0, 0.0, Ease::LINEAR),
            (Opacity, 1.0, 1.0, Ease::OUT),
        ],
    },
    Shape {
        name: "Zoom Out",
        keys: &[
            (Scale, 0.0, 1.6, Ease::LINEAR),
            (Scale, 1.0, 1.0, Ease::OUT),
            (Opacity, 0.0, 0.0, Ease::LINEAR),
            (Opacity, 1.0, 1.0, Ease::OUT),
        ],
    },
    Shape {
        name: "Slide Up",
        keys: &[(Y, 0.0, 0.6, Ease::LINEAR), (Y, 1.0, 0.0, Ease::OUT)],
    },
    Shape {
        name: "Slide Down",
        keys: &[(Y, 0.0, -0.6, Ease::LINEAR), (Y, 1.0, 0.0, Ease::OUT)],
    },
    Shape {
        name: "Slide Left",
        keys: &[(X, 0.0, 0.6, Ease::LINEAR), (X, 1.0, 0.0, Ease::OUT)],
    },
    Shape {
        name: "Slide Right",
        keys: &[(X, 0.0, -0.6, Ease::LINEAR), (X, 1.0, 0.0, Ease::OUT)],
    },
    Shape {
        name: "Spin",
        keys: &[
            (Rotation, 0.0, -180.0, Ease::LINEAR),
            (Rotation, 1.0, 0.0, Ease::OUT),
            (Scale, 0.0, 0.3, Ease::LINEAR),
            (Scale, 1.0, 1.0, Ease::OUT),
            (Opacity, 0.0, 0.0, Ease::LINEAR),
            (Opacity, 1.0, 1.0, Ease::OUT),
        ],
    },
    Shape {
        name: "Bounce In",
        keys: &[
            (Scale, 0.0, 0.3, Ease::LINEAR),
            (Scale, 0.6, 1.12, Ease::OUT),
            (Scale, 0.8, 0.96, Ease::IN_OUT),
            (Scale, 1.0, 1.0, Ease::OUT),
            (Opacity, 0.0, 0.0, Ease::LINEAR),
            (Opacity, 0.3, 1.0, Ease::OUT),
        ],
    },
    Shape {
        name: "Pop",
        keys: &[
            (Scale, 0.0, 0.0, Ease::LINEAR),
            (Scale, 0.15, 1.15, Ease::OUT),
            (Scale, 0.25, 1.0, Ease::IN_OUT),
            (Opacity, 0.0, 0.0, Ease::LINEAR),
            (Opacity, 0.15, 1.0, Ease::OUT),
        ],
    },
    Shape {
        name: "Roll In",
        keys: &[
            (Rotation, 0.0, -120.0, Ease::LINEAR),
            (Rotation, 1.0, 0.0, Ease::OUT),
            (X, 0.0, -0.7, Ease::LINEAR),
            (X, 1.0, 0.0, Ease::OUT),
            (Opacity, 0.0, 0.0, Ease::LINEAR),
            (Opacity, 0.3, 1.0, Ease::OUT),
        ],
    },
    Shape {
        name: "Drop In",
        keys: &[
            (Y, 0.0, -0.8, Ease::LINEAR),
            (Y, 0.7, 0.05, Ease::OUT),
            (Y, 1.0, 0.0, Ease::IN_OUT),
            (Opacity, 0.0, 0.0, Ease::LINEAR),
            (Opacity, 0.2, 1.0, Ease::OUT),
        ],
    },
    Shape {
        name: "Float Up",
        keys: &[
            (Y, 0.0, 0.25, Ease::LINEAR),
            (Y, 1.0, 0.0, Ease::OUT),
            (Opacity, 0.0, 0.0, Ease::LINEAR),
            (Opacity, 1.0, 1.0, Ease::OUT),
        ],
    },
    Shape {
        name: "Flicker In",
        keys: &[
            (Opacity, 0.0, 0.0, Ease::LINEAR),
            (Opacity, 0.15, 1.0, Ease::LINEAR),
            (Opacity, 0.25, 0.2, Ease::LINEAR),
            (Opacity, 0.4, 1.0, Ease::LINEAR),
            (Opacity, 0.5, 0.4, Ease::LINEAR),
            (Opacity, 0.65, 1.0, Ease::LINEAR),
            (Opacity, 1.0, 1.0, Ease::OUT),
        ],
    },
    Shape {
        name: "Elastic In",
        keys: &[
            (Scale, 0.0, 0.0, Ease::LINEAR),
            (Scale, 0.4, 1.2, Ease::OUT),
            (Scale, 0.6, 0.92, Ease::IN_OUT),
            (Scale, 0.8, 1.06, Ease::IN_OUT),
            (Scale, 1.0, 1.0, Ease::IN_OUT),
            (Opacity, 0.0, 0.0, Ease::LINEAR),
            (Opacity, 0.2, 1.0, Ease::OUT),
        ],
    },
    Shape {
        name: "Swing In",
        keys: &[
            (Rotation, 0.0, -25.0, Ease::LINEAR),
            (Rotation, 0.35, 12.0, Ease::IN_OUT),
            (Rotation, 0.6, -6.0, Ease::IN_OUT),
            (Rotation, 0.8, 3.0, Ease::IN_OUT),
            (Rotation, 1.0, 0.0, Ease::IN_OUT),
            (Opacity, 0.0, 0.0, Ease::LINEAR),
            (Opacity, 0.15, 1.0, Ease::OUT),
        ],
    },
];

/// The Out shapes: the In shapes run backwards, and eased in rather than
/// out, which is what leaving looks like.
const OUT: &[Shape] = &[
    Shape {
        name: "Fade",
        keys: &[
            (Opacity, 0.0, 1.0, Ease::LINEAR),
            (Opacity, 1.0, 0.0, Ease::IN),
        ],
    },
    Shape {
        name: "Zoom In",
        keys: &[
            (Scale, 0.0, 1.0, Ease::LINEAR),
            (Scale, 1.0, 1.6, Ease::IN),
            (Opacity, 0.0, 1.0, Ease::LINEAR),
            (Opacity, 1.0, 0.0, Ease::IN),
        ],
    },
    Shape {
        name: "Zoom Out",
        keys: &[
            (Scale, 0.0, 1.0, Ease::LINEAR),
            (Scale, 1.0, 0.5, Ease::IN),
            (Opacity, 0.0, 1.0, Ease::LINEAR),
            (Opacity, 1.0, 0.0, Ease::IN),
        ],
    },
    Shape {
        name: "Slide Up",
        keys: &[(Y, 0.0, 0.0, Ease::LINEAR), (Y, 1.0, -0.6, Ease::IN)],
    },
    Shape {
        name: "Slide Down",
        keys: &[(Y, 0.0, 0.0, Ease::LINEAR), (Y, 1.0, 0.6, Ease::IN)],
    },
    Shape {
        name: "Slide Left",
        keys: &[(X, 0.0, 0.0, Ease::LINEAR), (X, 1.0, -0.6, Ease::IN)],
    },
    Shape {
        name: "Slide Right",
        keys: &[(X, 0.0, 0.0, Ease::LINEAR), (X, 1.0, 0.6, Ease::IN)],
    },
    Shape {
        name: "Spin",
        keys: &[
            (Rotation, 0.0, 0.0, Ease::LINEAR),
            (Rotation, 1.0, 180.0, Ease::IN),
            (Scale, 0.0, 1.0, Ease::LINEAR),
            (Scale, 1.0, 0.3, Ease::IN),
            (Opacity, 0.0, 1.0, Ease::LINEAR),
            (Opacity, 1.0, 0.0, Ease::IN),
        ],
    },
    Shape {
        name: "Bounce In",
        keys: &[
            (Scale, 0.0, 1.0, Ease::LINEAR),
            (Scale, 0.2, 1.12, Ease::IN_OUT),
            (Scale, 1.0, 0.3, Ease::IN),
            (Opacity, 0.0, 1.0, Ease::LINEAR),
            (Opacity, 0.7, 1.0, Ease::LINEAR),
            (Opacity, 1.0, 0.0, Ease::IN),
        ],
    },
    Shape {
        name: "Pop",
        keys: &[
            (Scale, 0.0, 1.0, Ease::LINEAR),
            (Scale, 0.85, 1.0, Ease::LINEAR),
            (Scale, 1.0, 0.0, Ease::IN),
            (Opacity, 0.0, 1.0, Ease::LINEAR),
            (Opacity, 0.85, 1.0, Ease::LINEAR),
            (Opacity, 1.0, 0.0, Ease::IN),
        ],
    },
    Shape {
        name: "Roll In",
        keys: &[
            (Rotation, 0.0, 0.0, Ease::LINEAR),
            (Rotation, 1.0, 120.0, Ease::IN),
            (X, 0.0, 0.0, Ease::LINEAR),
            (X, 1.0, 0.7, Ease::IN),
            (Opacity, 0.0, 1.0, Ease::LINEAR),
            (Opacity, 0.7, 1.0, Ease::LINEAR),
            (Opacity, 1.0, 0.0, Ease::IN),
        ],
    },
    Shape {
        name: "Drop In",
        keys: &[
            (Y, 0.0, 0.0, Ease::LINEAR),
            (Y, 1.0, 0.8, Ease::IN),
            (Opacity, 0.0, 1.0, Ease::LINEAR),
            (Opacity, 0.6, 1.0, Ease::LINEAR),
            (Opacity, 1.0, 0.0, Ease::IN),
        ],
    },
    Shape {
        name: "Float Up",
        keys: &[
            (Y, 0.0, 0.0, Ease::LINEAR),
            (Y, 1.0, -0.25, Ease::IN),
            (Opacity, 0.0, 1.0, Ease::LINEAR),
            (Opacity, 1.0, 0.0, Ease::IN),
        ],
    },
    Shape {
        name: "Flicker Out",
        keys: &[
            (Opacity, 0.0, 1.0, Ease::LINEAR),
            (Opacity, 0.35, 1.0, Ease::LINEAR),
            (Opacity, 0.5, 0.4, Ease::LINEAR),
            (Opacity, 0.6, 1.0, Ease::LINEAR),
            (Opacity, 0.75, 0.2, Ease::LINEAR),
            (Opacity, 0.85, 1.0, Ease::LINEAR),
            (Opacity, 1.0, 0.0, Ease::IN),
        ],
    },
    Shape {
        name: "Elastic Out",
        keys: &[
            (Scale, 0.0, 1.0, Ease::LINEAR),
            (Scale, 0.2, 1.06, Ease::IN_OUT),
            (Scale, 0.4, 0.92, Ease::IN_OUT),
            (Scale, 0.6, 1.2, Ease::IN),
            (Scale, 1.0, 0.0, Ease::IN),
            (Opacity, 0.0, 1.0, Ease::LINEAR),
            (Opacity, 0.8, 1.0, Ease::LINEAR),
            (Opacity, 1.0, 0.0, Ease::IN),
        ],
    },
    Shape {
        name: "Swing Out",
        keys: &[
            (Rotation, 0.0, 0.0, Ease::LINEAR),
            (Rotation, 0.2, -3.0, Ease::IN_OUT),
            (Rotation, 0.4, 6.0, Ease::IN_OUT),
            (Rotation, 0.65, -12.0, Ease::IN_OUT),
            (Rotation, 1.0, 25.0, Ease::IN),
            (Opacity, 0.0, 1.0, Ease::LINEAR),
            (Opacity, 0.85, 1.0, Ease::LINEAR),
            (Opacity, 1.0, 0.0, Ease::IN),
        ],
    },
];

/// The Combo shapes that repeat: one turn of each takes twice the slot's
/// seconds, and as many whole turns as fit run over the clip. The other
/// Combos run once from the clip's head to its tail.
pub const LOOPS: [&str; 4] = ["Float", "Throb", "Swing", "Turn"];

/// The Combo shapes: over the whole clip.
const COMBO: &[Shape] = &[
    Shape {
        name: "Pulse",
        keys: &[
            (Scale, 0.0, 1.0, Ease::LINEAR),
            (Scale, 0.5, 1.08, Ease::IN_OUT),
            (Scale, 1.0, 1.0, Ease::IN_OUT),
        ],
    },
    Shape {
        name: "Shake",
        keys: &[
            (X, 0.0, 0.0, Ease::LINEAR),
            (X, 0.1, 0.02, Ease::LINEAR),
            (X, 0.2, -0.02, Ease::LINEAR),
            (X, 0.3, 0.02, Ease::LINEAR),
            (X, 0.4, -0.02, Ease::LINEAR),
            (X, 0.5, 0.02, Ease::LINEAR),
            (X, 0.6, -0.02, Ease::LINEAR),
            (X, 0.7, 0.02, Ease::LINEAR),
            (X, 0.8, -0.02, Ease::LINEAR),
            (X, 0.9, 0.02, Ease::LINEAR),
            (X, 1.0, 0.0, Ease::LINEAR),
        ],
    },
    Shape {
        name: "Spin",
        keys: &[
            (Rotation, 0.0, 0.0, Ease::LINEAR),
            (Rotation, 1.0, 360.0, Ease::LINEAR),
        ],
    },
    Shape {
        name: "Bounce",
        keys: &[
            (Y, 0.0, 0.0, Ease::LINEAR),
            (Y, 0.25, -0.06, Ease::OUT),
            (Y, 0.5, 0.0, Ease::IN),
            (Y, 0.75, -0.03, Ease::OUT),
            (Y, 1.0, 0.0, Ease::IN),
        ],
    },
    Shape {
        name: "Drift",
        keys: &[
            (Scale, 0.0, 1.0, Ease::LINEAR),
            (Scale, 1.0, 1.12, Ease::LINEAR),
        ],
    },
    Shape {
        name: "Sway",
        keys: &[
            (X, 0.0, 0.0, Ease::IN_OUT),
            (X, 0.25, 0.08, Ease::IN_OUT),
            (X, 0.5, 0.0, Ease::IN_OUT),
            (X, 0.75, -0.08, Ease::IN_OUT),
            (X, 1.0, 0.0, Ease::IN_OUT),
        ],
    },
    Shape {
        name: "Wave",
        keys: &[
            (Y, 0.0, 0.0, Ease::IN_OUT),
            (Y, 0.25, -0.05, Ease::IN_OUT),
            (Y, 0.5, 0.0, Ease::IN_OUT),
            (Y, 0.75, 0.05, Ease::IN_OUT),
            (Y, 1.0, 0.0, Ease::IN_OUT),
        ],
    },
    Shape {
        name: "Heartbeat",
        keys: &[
            (Scale, 0.0, 1.0, Ease::LINEAR),
            (Scale, 0.15, 1.12, Ease::OUT),
            (Scale, 0.3, 1.0, Ease::IN),
            (Scale, 0.45, 1.08, Ease::OUT),
            (Scale, 0.6, 1.0, Ease::IN),
            (Scale, 1.0, 1.0, Ease::LINEAR),
        ],
    },
    Shape {
        name: "Breathe",
        keys: &[
            (Scale, 0.0, 1.0, Ease::IN_OUT),
            (Scale, 0.5, 1.05, Ease::IN_OUT),
            (Scale, 1.0, 1.0, Ease::IN_OUT),
            (Opacity, 0.0, 1.0, Ease::IN_OUT),
            (Opacity, 0.5, 0.85, Ease::IN_OUT),
            (Opacity, 1.0, 1.0, Ease::IN_OUT),
        ],
    },
    Shape {
        name: "Wobble",
        keys: &[
            (Rotation, 0.0, 0.0, Ease::IN_OUT),
            (Rotation, 0.25, 8.0, Ease::IN_OUT),
            (Rotation, 0.5, 0.0, Ease::IN_OUT),
            (Rotation, 0.75, -8.0, Ease::IN_OUT),
            (Rotation, 1.0, 0.0, Ease::IN_OUT),
        ],
    },
    Shape {
        name: "Jelly",
        keys: &[
            (Scale, 0.0, 1.0, Ease::IN_OUT),
            (Scale, 0.125, 1.06, Ease::IN_OUT),
            (Scale, 0.25, 0.97, Ease::IN_OUT),
            (Scale, 0.375, 1.03, Ease::IN_OUT),
            (Scale, 0.5, 0.99, Ease::IN_OUT),
            (Scale, 0.625, 1.02, Ease::IN_OUT),
            (Scale, 0.75, 0.995, Ease::IN_OUT),
            (Scale, 1.0, 1.0, Ease::IN_OUT),
        ],
    },
    Shape {
        name: "Flutter",
        keys: &[
            (Rotation, 0.0, 0.0, Ease::LINEAR),
            (Rotation, 0.125, 3.0, Ease::LINEAR),
            (Rotation, 0.25, -3.0, Ease::LINEAR),
            (Rotation, 0.375, 3.0, Ease::LINEAR),
            (Rotation, 0.5, -3.0, Ease::LINEAR),
            (Rotation, 0.625, 3.0, Ease::LINEAR),
            (Rotation, 0.75, -3.0, Ease::LINEAR),
            (Rotation, 0.875, 3.0, Ease::LINEAR),
            (Rotation, 1.0, 0.0, Ease::LINEAR),
            (Scale, 0.0, 1.0, Ease::LINEAR),
            (Scale, 0.5, 0.97, Ease::LINEAR),
            (Scale, 1.0, 1.0, Ease::LINEAR),
        ],
    },
    Shape {
        name: "Float",
        keys: &[
            (Y, 0.0, 0.0, Ease::LINEAR),
            (Y, 0.5, -0.03, Ease::IN_OUT),
            (Y, 1.0, 0.0, Ease::IN_OUT),
        ],
    },
    Shape {
        name: "Throb",
        keys: &[
            (Scale, 0.0, 1.0, Ease::LINEAR),
            (Scale, 0.5, 1.12, Ease::IN_OUT),
            (Scale, 1.0, 1.0, Ease::IN_OUT),
        ],
    },
    Shape {
        name: "Swing",
        keys: &[
            (Rotation, 0.0, 0.0, Ease::LINEAR),
            (Rotation, 0.25, 10.0, Ease::IN_OUT),
            (Rotation, 0.75, -10.0, Ease::IN_OUT),
            (Rotation, 1.0, 0.0, Ease::IN_OUT),
        ],
    },
    Shape {
        name: "Turn",
        keys: &[
            (Rotation, 0.0, 0.0, Ease::LINEAR),
            (Rotation, 1.0, 360.0, Ease::LINEAR),
        ],
    },
];

fn shapes(slot: AnimationSlot) -> &'static [Shape] {
    match slot {
        AnimationSlot::In => IN,
        AnimationSlot::Out => OUT,
        AnimationSlot::Combo => COMBO,
    }
}

impl AnimationSlot {
    /// Every slot, in the order the inspector shows them.
    pub const ALL: [AnimationSlot; 3] =
        [AnimationSlot::In, AnimationSlot::Out, AnimationSlot::Combo];
}

/// The names a slot offers, in menu order.
pub fn names(slot: AnimationSlot) -> Vec<&'static str> {
    shapes(slot).iter().map(|shape| shape.name).collect()
}

/// Where a name sits in its slot's menu, or None for a name the slot does
/// not know.
pub fn index_of(slot: AnimationSlot, name: &str) -> Option<usize> {
    shapes(slot).iter().position(|shape| shape.name == name)
}

/// The engine's keys for everything set on `clip`, over its current
/// length, or None when nothing is set. In and Out keys are placed over
/// their slot's seconds at the head and tail; a Combo runs the whole clip.
/// A slot longer than the clip is squeezed to it, and a head and tail that
/// would overlap share the clip in half.
pub fn animation_of(clip: &Clip) -> Option<Animation> {
    let duration = clip.duration.max(1e-6);
    let mut tracks: [Vec<Key>; 5] = Default::default();
    let mut any = false;

    let mut lay =
        |slot: AnimationSlot, set: &Option<ClipAnimation>, other: &Option<ClipAnimation>| {
            let Some(set) = set else { return };
            let Some(shape) = shapes(slot).iter().find(|shape| shape.name == set.preset) else {
                return;
            };
            // The slot's share of the clip, as a fraction of its length.
            let mut span = (set.duration.max(0.05) / duration).min(1.0);
            if let Some(other) = other {
                let both = span + (other.duration.max(0.05) / duration).min(1.0);
                if both > 1.0 {
                    span /= both;
                }
            }
            let (from, to) = match slot {
                AnimationSlot::In => (0.0, span),
                AnimationSlot::Out => (1.0 - span, 1.0),
                AnimationSlot::Combo => (0.0, 1.0),
            };
            let turns = if slot == AnimationSlot::Combo && LOOPS.contains(&shape.name) {
                let turn = 2.0 * set.duration.max(0.1);
                (duration / turn).round().clamp(1.0, 600.0) as u32
            } else {
                1
            };
            for turn in 0..turns {
                for &(prop, at, value, ease) in shape.keys {
                    let at = (f64::from(turn) + at) / f64::from(turns);
                    let key = Key {
                        at: from + (to - from) * at,
                        value,
                        ease,
                    };
                    tracks[match prop {
                        Scale => 0,
                        X => 1,
                        Y => 2,
                        Rotation => 3,
                        Opacity => 4,
                    }]
                    .push(key);
                    any = true;
                }
            }
        };
    lay(AnimationSlot::In, &clip.animation_in, &clip.animation_out);
    lay(AnimationSlot::Out, &clip.animation_out, &clip.animation_in);
    lay(AnimationSlot::Combo, &clip.animation_combo, &None);
    if !any {
        return None;
    }
    let [scale, x, y, rotation, opacity] = tracks;
    Some(Animation {
        scale: Track::new(scale),
        offset_x: Track::new(x),
        offset_y: Track::new(y),
        rotation: Track::new(rotation),
        opacity: Track::new(opacity),
        // Presets are picture only: no shape in the catalogue touches gain
        // or the mask. A keyed volume or mask comes from the clip's own
        // keys - see `concat_export::flatten::export_keys`.
        ..Animation::default()
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{Command, Editor};

    fn title(seconds: f64) -> (Editor, String) {
        let mut editor = Editor::new();
        let id = editor
            .apply(Command::AddTextClip {
                above: false,
                track_id: None,
                start: 0.0,
                style: None,
                duration: Some(seconds),
                offset_y: None,
            })
            .expect("adds")
            .created_id
            .expect("id");
        (editor, id)
    }

    fn set(
        editor: &mut Editor,
        id: &str,
        slot: AnimationSlot,
        preset: &str,
        duration: f64,
    ) -> bool {
        editor
            .apply(Command::SetClipAnimation {
                clip_id: id.to_owned(),
                slot,
                animation: Some(ClipAnimation {
                    preset: preset.to_owned(),
                    duration,
                }),
            })
            .expect("applies")
            .applied
    }

    #[test]
    fn every_slot_names_its_shapes_and_finds_them_again() {
        for slot in AnimationSlot::ALL {
            let names = names(slot);
            assert!(!names.is_empty());
            for (index, name) in names.iter().enumerate() {
                assert_eq!(index_of(slot, name), Some(index));
            }
            assert_eq!(index_of(slot, "Nothing"), None);
        }
    }

    #[test]
    fn a_fade_in_lands_over_its_seconds_at_the_head() {
        let (mut editor, id) = title(4.0);
        assert!(set(&mut editor, &id, AnimationSlot::In, "Fade", 1.0));
        let clip = editor.project().active().clip(&id).expect("clip");
        let animation = animation_of(clip).expect("a fade is set");
        assert!(animation.opacity_at(1.0, 0.0).abs() < 1e-6);
        assert!((animation.opacity_at(1.0, 0.25) - 1.0).abs() < 1e-6);
        assert!((animation.opacity_at(1.0, 0.9) - 1.0).abs() < 1e-6);
    }

    #[test]
    fn an_unknown_preset_is_refused_and_none_takes_it_off() {
        let (mut editor, id) = title(4.0);
        assert!(!set(&mut editor, &id, AnimationSlot::Out, "Nothing", 1.0));
        assert!(set(&mut editor, &id, AnimationSlot::Out, "Pop", 99.0));
        let clip = editor.project().active().clip(&id).expect("clip");
        let out = clip.animation_out.as_ref().expect("set");
        assert_eq!(out.duration, crate::model::ranges::MAX_ANIMATION);
        let off = editor
            .apply(Command::SetClipAnimation {
                clip_id: id.clone(),
                slot: AnimationSlot::Out,
                animation: None,
            })
            .expect("applies");
        assert!(off.applied);
        let clip = editor.project().active().clip(&id).expect("clip");
        assert!(animation_of(clip).is_none());
    }

    #[test]
    fn a_looping_combo_turns_over_the_whole_clip() {
        let (mut editor, id) = title(4.0);
        assert!(set(&mut editor, &id, AnimationSlot::Combo, "Throb", 0.5));
        let clip = editor.project().active().clip(&id).expect("clip");
        let animation = animation_of(clip).expect("set");
        // A turn a second: at rest on each, largest half way through it.
        assert_eq!(animation.scale.keys().len(), 12);
        for turn in 0..4 {
            let start = f64::from(turn) / 4.0;
            assert!((animation.scale.value_at(start, 1.0) - 1.0).abs() < 1e-9);
            assert!((animation.scale.value_at(start + 0.125, 1.0) - 1.12).abs() < 1e-9);
        }
        assert!(
            LOOPS
                .iter()
                .all(|name| names(AnimationSlot::Combo).contains(name))
        );
    }

    #[test]
    fn a_combo_and_an_end_do_not_stack() {
        let (mut editor, id) = title(4.0);
        assert!(set(&mut editor, &id, AnimationSlot::In, "Fade", 1.0));
        assert!(set(&mut editor, &id, AnimationSlot::Combo, "Pulse", 1.0));
        let clip = editor.project().active().clip(&id).expect("clip");
        assert!(clip.animation_in.is_none() && clip.animation_combo.is_some());
        assert!(set(&mut editor, &id, AnimationSlot::Out, "Fade", 1.0));
        let clip = editor.project().active().clip(&id).expect("clip");
        assert!(clip.animation_out.is_some() && clip.animation_combo.is_none());
    }

    #[test]
    fn an_in_and_an_out_longer_than_the_clip_share_it() {
        let (mut editor, id) = title(1.0);
        assert!(set(&mut editor, &id, AnimationSlot::In, "Fade", 2.0));
        assert!(set(&mut editor, &id, AnimationSlot::Out, "Fade", 2.0));
        let clip = editor.project().active().clip(&id).expect("clip");
        let animation = animation_of(clip).expect("set");
        assert!((animation.opacity_at(1.0, 0.5) - 1.0).abs() < 1e-6);
        assert!(animation.opacity_at(1.0, 0.25) < 1.0);
        assert!(animation.opacity_at(1.0, 0.75) < 1.0);
    }
}
