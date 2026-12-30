// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 CipCit contributors

//! Sync by sound: clips of one moment, from cameras and recorders that did
//! not start together, moved so what they heard happens at the same time.
//!
//! With several clips selected the others are moved to the one the command
//! was asked on. With one, it is moved to the clip on another lane it lies
//! over most. See `concat_media::sync` for how the sounds are compared.

use concat_media::sync::sound_lag;
use concat_project::commands::ClipMove;

use super::*;

/// The most of one clip that is listened to, in seconds.
const LISTEN: f64 = 600.0;
/// How far apart two clips' starts may be found to be, in seconds.
const MAX_LAG: f64 = 300.0;

/// A clip's place: its lane, start and length.
#[derive(Clone, Debug, PartialEq)]
struct Span {
    id: String,
    track: String,
    start: f64,
    length: f64,
}

impl Span {
    fn of(clip: &Clip) -> Span {
        Span {
            id: clip.id.clone(),
            track: clip.track_id.clone(),
            start: clip.start,
            length: clip.duration,
        }
    }

    fn end(&self) -> f64 {
        self.start + self.length
    }

    /// The seconds two spans are both under way.
    fn together(&self, other: &Span) -> f64 {
        (self.end().min(other.end()) - self.start.max(other.start)).max(0.0)
    }
}

/// Where a moved clip goes: its start, and its lane, or None for a new one.
#[derive(Clone, Debug, PartialEq)]
struct Placed {
    id: String,
    start: f64,
    track: Option<String>,
}

/// Lays the clips found to belong at `wanted` starts. Should one fall before
/// the timeline's start, the reference and all of them move later together.
/// A clip keeps its lane where that lane is free, else takes the first free
/// one of `lanes`, else a new one. `others` are the clips that stay put.
fn lay(reference: &Span, wanted: &[Span], others: &[Span], lanes: &[String]) -> Vec<Placed> {
    let later = wanted.iter().map(|span| -span.start).fold(0.0, f64::max);
    let mut taken: Vec<Span> = others.to_vec();
    let mut anchor = reference.clone();
    anchor.start += later;
    let mut placed = Vec::new();
    if later > 0.0 {
        placed.push(Placed {
            id: anchor.id.clone(),
            start: anchor.start,
            track: Some(anchor.track.clone()),
        });
    }
    taken.push(anchor);
    for span in wanted {
        let mut span = span.clone();
        span.start += later;
        let free = |lane: &str| {
            !taken
                .iter()
                .any(|held| held.track == lane && held.together(&span) > 1e-6)
        };
        let lane = std::iter::once(&span.track)
            .chain(lanes)
            .find(|lane| lanes.contains(lane) && free(lane))
            .cloned();
        placed.push(Placed {
            id: span.id.clone(),
            start: span.start,
            track: lane.clone(),
        });
        // A new lane holds only its own clip.
        span.track = lane.unwrap_or_default();
        taken.push(span);
    }
    placed
}

impl Studio {
    /// Whether a clip's sound runs at the timeline's own pace, forwards, on
    /// a lane that can be changed: what lining up by sound needs.
    fn can_sync(&self, clip: &Clip) -> bool {
        self.clip_has_sound(clip)
            && !self.locked(&clip.track_id)
            && (clip.speed - 1.0).abs() < 1e-9
            && clip.speed_curve.is_none()
            && clip.extra.get("reverse").and_then(|v| v.as_bool()) != Some(true)
    }

    /// The clip the others are lined up with, and the clips to move.
    fn sync_parts(&self, id: &str) -> Option<(Clip, Vec<Clip>)> {
        let asked = self.clip(id).filter(|clip| self.can_sync(clip))?.clone();
        if self.selection.len() > 1 && self.selection.iter().any(|held| held == id) {
            let others: Vec<Clip> = self
                .selection
                .iter()
                .filter(|held| *held != id)
                .filter_map(|held| self.clip(held))
                .filter(|clip| self.can_sync(clip))
                .cloned()
                .collect();
            return (!others.is_empty()).then_some((asked, others));
        }
        // One clip: the angle it lies over most, or else the longest, on
        // another lane.
        let here = Span::of(&asked);
        let reference = self
            .timeline()
            .clips
            .iter()
            .filter(|clip| clip.track_id != asked.track_id && self.can_sync(clip))
            .max_by(|a, b| {
                let (a, b) = (Span::of(a), Span::of(b));
                a.together(&here)
                    .total_cmp(&b.together(&here))
                    .then(a.length.total_cmp(&b.length))
            })
            .map(|clip| Clip::clone(clip))?;
        Some((reference, vec![asked]))
    }

    /// Moves clips so their sound lines up with another's; see the module.
    pub fn sync_by_sound(&mut self, id: &str) {
        self.flush_commit();
        let Some((reference, moving)) = self.sync_parts(id) else {
            self.notify(&t("sync.needsTwo"), true);
            return;
        };
        let window = |studio: &Studio, clip: &Clip| {
            let path = studio.project().media_by_id(&clip.media_id)?.path.clone();
            let from = clip.source_start;
            Some((
                path,
                from,
                from + clip.duration.min(LISTEN),
                clip.audio_stream,
            ))
        };
        let Some(anchor) = window(self, &reference) else {
            return;
        };
        let heard: Vec<_> = moving
            .iter()
            .filter_map(|clip| window(self, clip).map(|window| (clip.clone(), window)))
            .collect();
        let timeline_id = self.project().active_timeline_id.clone();
        self.notify(&t("sync.listening"), false);
        spawn_in_project(
            move || {
                use concat_host::analyse::{SYNC_RATE, mono_window};
                let (path, from, to, stream) = anchor;
                let sound = mono_window(&path, from, to, stream)?;
                let mut found = Vec::new();
                for (clip, (path, from, to, stream)) in heard {
                    let other = mono_window(&path, from, to, stream)?;
                    let lag = sound_lag(&sound, &other, SYNC_RATE, MAX_LAG);
                    found.push((clip, lag));
                }
                Ok::<_, String>(found)
            },
            move |studio, _, _, result| {
                let found = match result {
                    Ok(found) => found,
                    Err(error) => {
                        studio.notify(&error, true);
                        return;
                    }
                };
                let unmoved = |studio: &Studio, was: &Clip| {
                    studio.clip(&was.id).is_some_and(|now| {
                        now.start == was.start
                            && now.duration == was.duration
                            && now.source_start == was.source_start
                            && now.track_id == was.track_id
                    })
                };
                if studio.project().active_timeline_id != timeline_id
                    || !unmoved(studio, &reference)
                    || !found.iter().all(|(clip, _)| unmoved(studio, clip))
                {
                    studio.notify(&t("sync.changed"), true);
                    return;
                }
                let wanted: Vec<Span> = found
                    .iter()
                    .filter_map(|(clip, lag)| {
                        let lag = (*lag)?;
                        Some(Span {
                            start: reference.start + lag.seconds,
                            ..Span::of(clip)
                        })
                    })
                    .collect();
                if wanted.is_empty() {
                    studio.notify(&t("sync.noMatch"), true);
                    return;
                }
                studio.apply_sync(&reference, &wanted);
            },
        );
    }

    /// Lands a sync's moves as one undo step.
    fn apply_sync(&mut self, reference: &Clip, wanted: &[Span]) {
        let moved: Vec<&str> = wanted.iter().map(|span| span.id.as_str()).collect();
        let timeline = self.timeline();
        let others: Vec<Span> = timeline
            .clips
            .iter()
            .filter(|clip| clip.id != reference.id && !moved.contains(&clip.id.as_str()))
            .map(|clip| Span::of(clip))
            .collect();
        let lanes: Vec<String> = timeline
            .tracks
            .iter()
            .map(|track| track.id.clone())
            .filter(|track| !self.locked(track))
            .collect();
        let placed = lay(&Span::of(reference), wanted, &others, &lanes);
        let mut moves = Vec::new();
        for place in placed {
            let track = place
                .track
                .or_else(|| self.apply_within("sync", Command::AddTrack { bottom: false }));
            if let Some(track_id) = track {
                moves.push(ClipMove {
                    clip_id: place.id,
                    start: place.start,
                    track_id,
                });
            }
        }
        self.apply_within("sync", Command::MoveClips { moves });
        if let Some(session) = self.session.as_mut() {
            session.end_gesture();
        }
        self.notify(&tf("sync.done", &[&wanted.len()]), false);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn span(id: &str, track: &str, start: f64, length: f64) -> Span {
        Span {
            id: id.into(),
            track: track.into(),
            start,
            length,
        }
    }

    fn placed(id: &str, start: f64, track: Option<&str>) -> Placed {
        Placed {
            id: id.into(),
            start,
            track: track.map(str::to_owned),
        }
    }

    #[test]
    fn a_synced_clip_keeps_its_lane_or_takes_a_free_one() {
        let lanes = ["low".to_owned(), "mid".to_owned()];
        let reference = span("a", "low", 10.0, 20.0);
        // Its own lane is free.
        assert_eq!(
            lay(&reference, &[span("b", "mid", 12.0, 20.0)], &[], &lanes),
            [placed("b", 12.0, Some("mid"))]
        );
        // On the reference's lane it would cover it: the next one up.
        assert_eq!(
            lay(&reference, &[span("b", "low", 12.0, 5.0)], &[], &lanes),
            [placed("b", 12.0, Some("mid"))]
        );
        // Every lane taken: a new one.
        let others = [span("x", "mid", 0.0, 60.0)];
        assert_eq!(
            lay(&reference, &[span("b", "low", 12.0, 5.0)], &others, &lanes),
            [placed("b", 12.0, None)]
        );
    }

    #[test]
    fn a_start_before_the_timeline_moves_everything_later() {
        let lanes = ["low".to_owned(), "mid".to_owned()];
        let reference = span("a", "low", 1.0, 20.0);
        assert_eq!(
            lay(&reference, &[span("b", "mid", -2.5, 20.0)], &[], &lanes),
            [placed("a", 3.5, Some("low")), placed("b", 0.0, Some("mid"))]
        );
    }
}
