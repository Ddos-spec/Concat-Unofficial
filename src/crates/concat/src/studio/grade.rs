// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah and Concat contributors

//! A clip's colour grade: set from its own picture, kept, and put on other
//! clips. The grade is the Adjust panel and the looks; other effects stay
//! with the clip that has them.

use super::*;

/// Whether `id` is part of a colour grade.
fn grading(id: &str) -> bool {
    Catalogue::builtin()
        .get(id)
        .is_some_and(|package| package.manifest.effect.kind == PackageKind::Filter)
}

/// The colour links of `chain`, in order.
fn grade_of(chain: &[AppliedFilter]) -> Vec<AppliedFilter> {
    chain
        .iter()
        .filter(|link| grading(&link.id))
        .cloned()
        .collect()
}

/// `chain` with its grade replaced by `grade`: colour first, then whatever
/// else the clip had.
fn regraded(chain: &[AppliedFilter], grade: &[AppliedFilter]) -> Vec<AppliedFilter> {
    grade
        .iter()
        .cloned()
        .chain(chain.iter().filter(|link| !grading(&link.id)).cloned())
        .collect()
}

/// Whether a clip is a picture a grade can be put on.
pub(super) fn takes_grade(kind: model::ClipKind) -> bool {
    matches!(
        kind,
        model::ClipKind::Video | model::ClipKind::Image | model::ClipKind::Compound
    )
}

impl Studio {
    /// Sets clip `id`'s Adjust panel from its own picture.
    pub(super) fn auto_adjust_clip(&mut self, id: &str) {
        self.flush_commit();
        let Some(clip) = self.clip(id).cloned() else {
            return;
        };
        let still = clip.kind == model::ClipKind::Image;
        if self.locked(&clip.track_id) || !(still || clip.kind == model::ClipKind::Video) {
            return;
        }
        let Some(path) = self
            .project()
            .media_by_id(&clip.media_id)
            .map(|media| media.path.clone())
        else {
            return;
        };
        let span = clip.duration * clip.speed.max(0.0625);
        let times: Vec<f64> = if still {
            vec![0.0]
        } else {
            [0.15, 0.5, 0.85]
                .iter()
                .map(|at| clip.source_start + span * at)
                .collect()
        };
        let id = id.to_owned();
        spawn_in_project(
            move || concat_host::analyse::auto_adjust(&path, &times),
            move |studio, _, _, result| {
                let settings = match result {
                    Ok(settings) => settings,
                    Err(error) => {
                        studio.notify(&error, true);
                        return;
                    }
                };
                let Some(current) = studio.clip(&id) else {
                    return;
                };
                if studio.locked(&current.track_id) {
                    return;
                }
                let mut chain = current.video_effects.clone();
                let entry = match chain.iter().position(|link| link.id == ADJUST_ID) {
                    Some(entry) => entry,
                    None => {
                        chain.insert(0, AppliedFilter::new(ADJUST_ID));
                        0
                    }
                };
                chain[entry].enabled = true;
                for (key, value) in settings {
                    chain[entry].params.insert(key.to_owned(), value);
                }
                studio.flush_commit();
                studio.apply(Command::UpdateClip {
                    clip_id: id,
                    patch: ClipPatch {
                        video_effects: Some(chain),
                        ..ClipPatch::default()
                    },
                });
                studio.notify(&t("studio.autoAdjustDone"), false);
            },
        );
    }

    /// Keeps clip `id`'s grade for later, across projects and launches.
    pub(super) fn save_grade(&mut self, id: &str) {
        self.flush_commit();
        let Some(grade) = self.clip(id).map(|clip| grade_of(&clip.video_effects)) else {
            return;
        };
        if grade.is_empty() {
            return;
        }
        self.prefs.saved_grade = grade;
        self.prefs.save(&self.host.dirs);
        self.notify(&t("studio.gradeSaved"), false);
    }

    /// Puts `grade` on every picture clip among `ids`, as one step.
    pub(super) fn put_grade(&mut self, ids: &[String], grade: &[AppliedFilter]) {
        self.flush_commit();
        let commands: Vec<Command> = ids
            .iter()
            .filter_map(|id| self.clip(id))
            .filter(|clip| takes_grade(clip.kind) && !self.locked(&clip.track_id))
            .map(|clip| Command::UpdateClip {
                clip_id: clip.id.clone(),
                patch: ClipPatch {
                    video_effects: Some(regraded(&clip.video_effects, grade)),
                    ..ClipPatch::default()
                },
            })
            .collect();
        if commands.is_empty() {
            return;
        }
        let count = commands.len();
        self.apply(Command::Batch { commands });
        self.notify(&tf("studio.gradeApplied", &[&count]), false);
    }

    /// Puts clip `id`'s grade on every other picture on the timeline.
    pub(super) fn grade_every_clip(&mut self, id: &str) {
        self.flush_commit();
        let Some(grade) = self.clip(id).map(|clip| grade_of(&clip.video_effects)) else {
            return;
        };
        let others: Vec<String> = self
            .timeline()
            .clips
            .iter()
            .filter(|clip| clip.id != id)
            .map(|clip| clip.id.clone())
            .collect();
        self.put_grade(&others, &grade);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_grade_replaces_the_looks_and_leaves_other_effects() {
        let effect = Catalogue::builtin()
            .packages()
            .find(|package| package.manifest.effect.kind == PackageKind::Effect)
            .expect("an effect")
            .id()
            .to_owned();
        let old = vec![AppliedFilter::new(&effect), AppliedFilter::new(ADJUST_ID)];
        let mut adjust = AppliedFilter::new(ADJUST_ID);
        adjust.params.insert("contrast".to_owned(), 20.0);
        let grade = vec![adjust.clone()];
        let out = regraded(&old, &grade);
        assert_eq!(out, vec![adjust.clone(), AppliedFilter::new(&effect)]);
        assert_eq!(grade_of(&out), vec![adjust]);
    }
}
