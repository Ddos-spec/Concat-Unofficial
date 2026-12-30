// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah and Concat contributors

//! Words behind the subject, in one step: the picture under a title is laid
//! again on a lane above it with its background taken off, so the person
//! stands in front of the words. Ordinary clips from then on - the copy can
//! be moved, retouched or deleted like any other.

use super::*;

/// The picture `title` sits over: the video or still on the highest lane
/// under the title's that shares some of its time, the one sharing most
/// where a lane has several. `tracks` are bottom first, as stored.
fn subject_under<'a>(
    tracks: &[&str],
    clips: &'a [std::sync::Arc<Clip>],
    title: &Clip,
) -> Option<&'a Clip> {
    let row = |id: &str| tracks.iter().position(|track| *track == id);
    let own = row(&title.track_id)?;
    let shared = |clip: &Clip| {
        (clip.start + clip.duration).min(title.start + title.duration) - clip.start.max(title.start)
    };
    clips
        .iter()
        .filter(|clip| {
            matches!(clip.kind, model::ClipKind::Video | model::ClipKind::Image) && !clip.disabled
        })
        .filter_map(|clip| Some((row(&clip.track_id)?, shared(clip), clip)))
        .filter(|(below, time, _)| *below < own && *time > 1e-6)
        .max_by(|a, b| a.0.cmp(&b.0).then_with(|| a.1.total_cmp(&b.1)))
        .map(|(_, _, clip)| &**clip)
}

/// The copy that goes in front: cut out, and silent - the original is still
/// there to be heard.
fn front_of(subject: &Clip) -> Clip {
    let mut front = subject.clone();
    front.cutout = Some(front.cutout.unwrap_or_else(model::Cutout::auto));
    front.muted = Some(true);
    front.transition_in = None;
    front
}

impl Studio {
    /// The picture the title `id` could stand behind, if there is one.
    pub(super) fn subject_behind(&self, id: &str) -> Option<Clip> {
        let title = self.clip(id)?;
        let tracks: Vec<&str> = self
            .timeline()
            .tracks
            .iter()
            .map(|track| track.id.as_str())
            .collect();
        subject_under(&tracks, &self.timeline().clips, title).cloned()
    }

    /// Puts title `id` behind the subject of the picture under it.
    pub fn title_behind_subject(&mut self, id: &str) {
        self.flush_commit();
        let Some(subject) = self.subject_behind(id) else {
            return;
        };
        let gesture = format!("behind:{id}");
        let Some(track_id) = self.apply_within(&gesture, Command::AddTrack { bottom: false })
        else {
            return;
        };
        let front = front_of(&subject);
        if self
            .place_copy(&front, &track_id, front.start, Some(&gesture))
            .is_some()
        {
            self.selection = vec![id.to_owned()];
            self.notify(&t("studio.textBehindDone"), false);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn clip(id: &str, track: &str, kind: model::ClipKind, start: f64, length: f64) -> Clip {
        Clip::blank(id, track, kind, id, start, length)
    }

    fn shared(clip: Clip) -> std::sync::Arc<Clip> {
        std::sync::Arc::new(clip)
    }

    #[test]
    fn a_title_stands_behind_the_nearest_picture_under_it() {
        use model::ClipKind::{Image, Text, Video};
        let tracks = ["low", "mid", "title", "high"];
        let title = clip("t", "title", Text, 2.0, 4.0);
        let clips = vec![
            shared(clip("floor", "low", Video, 0.0, 10.0)),
            shared(clip("brief", "mid", Video, 1.0, 2.0)),
            shared(clip("most", "mid", Image, 3.0, 5.0)),
            shared(clip("above", "high", Video, 0.0, 10.0)),
            shared(clip("later", "mid", Video, 8.0, 2.0)),
        ];
        assert_eq!(
            subject_under(&tracks, &clips, &title).map(|c| c.id.as_str()),
            Some("most")
        );
        assert!(subject_under(&tracks, &clips[3..], &title).is_none());
        let front = front_of(&clips[0]);
        assert!(front.cutout.is_some());
        assert_eq!(front.muted, Some(true));
    }
}
