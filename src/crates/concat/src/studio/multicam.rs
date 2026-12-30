// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah and Concat contributors

//! Cutting between camera angles. The angles are video clips on lanes of
//! their own, lined up in time (see `sync`); choosing one at the playhead
//! cuts every angle there and, from that cut to the next, switches the
//! chosen one on and the others off. A clip switched off is neither seen
//! nor heard, so the sound follows the picture.

use concat_project::Command;
use concat_project::commands::ClipPatch;
use concat_project::model::ClipKind;

use super::{MIN_DURATION, Studio};
use crate::i18n::t;

/// One video clip running under the playhead.
struct Angle {
    id: String,
    track: String,
    disabled: bool,
    /// Whether the playhead is far enough inside it to cut it there.
    cuttable: bool,
}

/// What to switch so that only the angle on lane `chosen` shows: each clip
/// that has to change, and whether it goes off.
fn switching<'a>(
    angles: impl Iterator<Item = (&'a str, &'a str, bool)>,
    chosen: &str,
) -> Vec<(String, bool)> {
    angles
        .filter_map(|(id, track, disabled)| {
            let off = track != chosen;
            (off != disabled).then(|| (id.to_owned(), off))
        })
        .collect()
}

impl Studio {
    /// The video clips on unlocked lanes that run at `at`.
    fn angles_at(&self, at: f64) -> Vec<Angle> {
        let edge = f64::from(MIN_DURATION);
        self.timeline()
            .clips
            .iter()
            .filter(|clip| {
                clip.kind == ClipKind::Video
                    && clip.start <= at + edge
                    && at < clip.start + clip.duration - edge
                    && !self.locked(&clip.track_id)
            })
            .map(|clip| Angle {
                id: clip.id.clone(),
                track: clip.track_id.clone(),
                disabled: clip.disabled,
                cuttable: clip.start + edge < at,
            })
            .collect()
    }

    /// Whether clip `id` can be switched to at the playhead: it runs there,
    /// and so does another angle.
    pub(crate) fn can_cut_to(&self, id: &str) -> bool {
        let angles = self.angles_at(f64::from(self.playhead));
        angles.iter().any(|angle| angle.id == id)
            && angles.iter().any(|angle| angle.id != id)
    }

    /// Shows the angle clip `id` is, from the playhead on, as one step.
    pub fn cut_to_angle(&mut self, id: &str) {
        self.flush_commit();
        if !self.can_cut_to(id) {
            self.notify(&t("angle.needsTwo"), true);
            return;
        }
        let at = f64::from(self.playhead);
        let Some(chosen) = self.clip(id).map(|clip| clip.track_id.clone()) else {
            return;
        };
        let cut: Vec<String> = self
            .angles_at(at)
            .into_iter()
            .filter(|angle| angle.cuttable)
            .map(|angle| angle.id)
            .collect();
        if !cut.is_empty() {
            self.apply_within(
                "angle",
                Command::SplitClips {
                    clip_ids: cut,
                    time: at,
                },
            );
        }
        // Read again: what runs from here on is the pieces after the cut.
        let angles = self.angles_at(at);
        let commands: Vec<Command> = switching(
            angles
                .iter()
                .map(|angle| (angle.id.as_str(), angle.track.as_str(), angle.disabled)),
            &chosen,
        )
        .into_iter()
        .map(|(clip_id, off)| Command::UpdateClip {
            clip_id,
            patch: ClipPatch {
                disabled: Some(off),
                ..ClipPatch::default()
            },
        })
        .collect();
        if !commands.is_empty() {
            self.apply_within("angle", Command::Batch { commands });
        }
        // The chosen angle's piece from here is the one to look at next.
        self.selection = self
            .angles_at(at)
            .into_iter()
            .filter(|angle| angle.track == chosen)
            .map(|angle| angle.id)
            .collect();
        if let Some(session) = self.session.as_mut() {
            session.end_gesture();
        }
        self.request_preview();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_the_chosen_angle_stays_on() {
        let angles = [("a", "t1", false), ("b", "t2", false), ("c", "t3", true)];
        assert_eq!(
            switching(angles.into_iter(), "t2"),
            [("a".to_owned(), true)]
        );
        assert_eq!(
            switching(angles.into_iter(), "t3"),
            [
                ("a".to_owned(), true),
                ("b".to_owned(), true),
                ("c".to_owned(), false)
            ]
        );
    }
}
