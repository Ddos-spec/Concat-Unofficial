// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 CipCit contributors

//! The Stickers page's library: the asset pack's pictures, by category.
//!
//! A sticker is an ordinary picture clip. Placing one copies its file into
//! the project's `stickers` folder, imports it into the bin and lays it at
//! the playhead at a third of the frame, so the project owns its copy and
//! opens the same with or without the pack.
//!
//! Only the category on screen has its pictures loaded.

use std::path::PathBuf;

use concat_host::pack::{self, Sticker};
use concat_project::Command;
use concat_project::animation::LOOPS;
use concat_project::model::{AnimationSlot, ClipAnimation, Timeline};

use crate::i18n::{t, tf};
use crate::studio::Studio;
use crate::ui::PackStickerData;

/// How large a placed sticker is, as the clip's scale.
const SCALE: f64 = 0.35;

/// How long a still lands on the timeline, in seconds.
const STILL: f64 = 5.0;

/// The first lane above every lane with a clip in the sticker's span, or
/// none when the topmost is one of those. Lanes are stored bottom first.
pub(crate) fn lane_above(timeline: &Timeline, start: f64) -> Option<String> {
    let above = timeline
        .tracks
        .iter()
        .rposition(|track| {
            timeline.clips.iter().any(|clip| {
                clip.track_id == track.id
                    && clip.start < start + STILL
                    && start < clip.start + clip.duration
            })
        })
        .map_or(0, |row| row + 1);
    timeline.tracks.get(above).map(|track| track.id.clone())
}

/// The page's state.
#[derive(Default)]
pub struct StickerShelf {
    stickers: Vec<Sticker>,
    /// The categories, in the manifest's order; empty without a pack.
    pub groups: Vec<String>,
    /// The category picked, an index into `groups`.
    pub group: usize,
    /// The picked category's cards, or what the search found.
    pub rows: Vec<PackStickerData>,
    /// What the search field holds; empty shows the picked category.
    query: String,
}

/// The most cards a search shows: each one is a picture loaded.
const FOUND: usize = 96;

/// Whether every word of `query` is in the sticker's name, id or category,
/// ignoring case.
fn matches(sticker: &Sticker, query: &str) -> bool {
    let text = format!("{} {} {}", sticker.name, sticker.id, sticker.category).to_lowercase();
    query
        .split_whitespace()
        .all(|word| text.contains(&word.to_lowercase()))
}

impl StickerShelf {
    /// The pack's stickers on this machine.
    pub fn open(dirs: &concat_host::AppDirs) -> StickerShelf {
        StickerShelf::of(
            pack::locate(dirs)
                .map(|root| pack::stickers(&root))
                .unwrap_or_default(),
        )
    }

    fn of(stickers: Vec<Sticker>) -> StickerShelf {
        let mut groups: Vec<String> = Vec::new();
        for sticker in &stickers {
            if !groups.contains(&sticker.category) {
                groups.push(sticker.category.clone());
            }
        }
        StickerShelf {
            stickers,
            groups,
            ..StickerShelf::default()
        }
    }

    /// Shows a category, loading its pictures.
    pub fn pick(&mut self, group: usize) {
        self.group = group.min(self.groups.len().saturating_sub(1));
        self.fill();
    }

    /// Shows the stickers of every category that `query` names, or with an
    /// empty one the picked category again.
    pub fn search(&mut self, query: &str) {
        self.query = query.trim().to_owned();
        self.fill();
    }

    /// The stickers the page is showing: a search's or a category's.
    fn shown(&self) -> Vec<&Sticker> {
        if !self.query.is_empty() {
            return self
                .stickers
                .iter()
                .filter(|sticker| matches(sticker, &self.query))
                .take(FOUND)
                .collect();
        }
        let wanted = self.groups.get(self.group);
        self.stickers
            .iter()
            .filter(|sticker| Some(&sticker.category) == wanted)
            .collect()
    }

    fn fill(&mut self) {
        self.rows = self
            .shown()
            .into_iter()
            .filter_map(|sticker| {
                Some(PackStickerData {
                    id: sticker.id.as_str().into(),
                    label: sticker.name.as_str().into(),
                    art: slint::Image::load_from_path(&sticker.path).ok()?,
                })
            })
            .collect();
    }

    fn get(&self, id: &str) -> Option<&Sticker> {
        self.stickers.iter().find(|sticker| sticker.id == id)
    }
}

impl Studio {
    /// Lays the sticker `id` at the playhead, over the picture, moving with
    /// the looping animation `motion` picks: 0 is none, and the rest count
    /// through [`LOOPS`].
    pub fn place_sticker(&mut self, id: &str, motion: usize) {
        let Some(sticker) = self.stickers.get(id).cloned() else {
            return;
        };
        let start = f64::from(self.playhead.max(0.0));
        let media_id = match self.adopt_sticker(&sticker) {
            Ok(id) => id,
            Err(error) => {
                self.notify(&error, true);
                return;
            }
        };
        // Onto the timeline: the monitor and the speakers go back to it.
        self.close_source();
        // Over the picture, so on a lane above every one occupied here: the
        // lowest free lane could be underneath the video.
        let lane = lane_above(self.project().active(), start);
        let track_id =
            lane.or_else(|| self.apply_within("sticker", Command::AddTrack { bottom: false }));
        let created = track_id.and_then(|track_id| {
            self.apply_within(
                "sticker",
                Command::AddClip {
                    media_id,
                    track_id,
                    start,
                    ripple: false,
                },
            )
        });
        if let Some(clip_id) = created {
            self.apply_within(
                "sticker",
                Command::SetClipTransform {
                    clip_id: clip_id.clone(),
                    scale: Some(SCALE),
                    offset_x: None,
                    offset_y: None,
                    rotation: None,
                    stretch_x: None,
                    stretch_y: None,
                },
            );
            if let Some(preset) = motion.checked_sub(1).and_then(|at| LOOPS.get(at)) {
                self.apply_within(
                    "sticker",
                    Command::SetClipAnimation {
                        clip_id: clip_id.clone(),
                        slot: AnimationSlot::Combo,
                        animation: Some(ClipAnimation {
                            preset: (*preset).to_owned(),
                            duration: 0.6,
                        }),
                    },
                );
            }
            self.selection = vec![clip_id];
        }
        if let Some(session) = self.session.as_mut() {
            session.end_gesture();
        }
    }

    /// The bin's id for a pack sticker in this project: its copy in the
    /// project's `stickers` folder, made and imported when not there yet.
    fn adopt_sticker(&mut self, sticker: &Sticker) -> Result<String, String> {
        let project = self
            .session
            .as_ref()
            .map(|session| PathBuf::from(session.path()))
            .ok_or_else(|| t("sounds.openProjectFirst"))?;
        let extension = sticker
            .path
            .extension()
            .map(|extension| extension.to_string_lossy().into_owned())
            .unwrap_or_else(|| "svg".to_owned());
        let folder = project.join("stickers");
        let target = folder.join(format!("{}.{extension}", sticker.id));
        let target_text = target.to_string_lossy().into_owned();
        let held = |studio: &Studio| {
            studio
                .project()
                .media
                .iter()
                .find(|item| item.path == target_text)
                .map(|item| item.id.clone())
        };
        if let Some(id) = held(self) {
            return Ok(id);
        }
        if !target.exists() {
            std::fs::create_dir_all(&folder)
                .and_then(|()| std::fs::copy(&sticker.path, &target).map(drop))
                .map_err(|error| tf("sounds.couldNotCopy", &[&sticker.name, &error]))?;
        }
        let mut item = concat_host::media::probe(&target_text)?.to_new_media();
        item.name = sticker.name.clone();
        let created = self.apply(Command::AddMedia { item });
        created
            .or_else(|| held(self))
            .ok_or_else(|| tf("sounds.couldNotCopy", &[&sticker.name, &"?"]))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sticker(id: &str, category: &str) -> Sticker {
        Sticker {
            id: id.into(),
            category: category.into(),
            ..Sticker::default()
        }
    }

    #[test]
    fn categories_come_in_the_manifest_order_each_once() {
        let shelf = StickerShelf::of(vec![
            sticker("a", "Words"),
            sticker("b", "Stars"),
            sticker("c", "Words"),
        ]);
        assert_eq!(shelf.groups, ["Words", "Stars"]);
        assert!(shelf.rows.is_empty(), "nothing is loaded until asked for");
        assert!(StickerShelf::default().groups.is_empty());
    }

    #[test]
    fn a_search_looks_through_every_category() {
        let mut shelf = StickerShelf::of(vec![
            sticker("red-heart", "Love"),
            sticker("gold-star", "Stars"),
            sticker("blue-heart", "Stars"),
        ]);
        let shown = |shelf: &StickerShelf| -> Vec<String> {
            shelf.shown().iter().map(|s| s.id.clone()).collect()
        };
        assert_eq!(shown(&shelf), ["red-heart"], "the first category");
        shelf.query = "HEART".into();
        assert_eq!(shown(&shelf), ["red-heart", "blue-heart"]);
        shelf.query = "star heart".into();
        assert_eq!(shown(&shelf), ["blue-heart"]);
    }
}
