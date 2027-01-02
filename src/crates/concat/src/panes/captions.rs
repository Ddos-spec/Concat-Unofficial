// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah and Concat contributors

//! The captions sheet: the tray's Captions tool, as a form and then as a
//! progress report.
//!
//! One switch says what it captions: "Use Sample Voice", on, takes
//! the words from a clip with sound, chosen in the sheet from the clips on
//! the timeline that have any; off, from a script typed in it. It opens on
//! when a clip with sound is selected, or when a clip's menu opened it on
//! that clip, and off otherwise. Either lands as one batch of title clips,
//! one undo step.
//! The transcriber runs on a worker and reports as
//! [`CaptionsMsg::Progress`], ending as [`CaptionsMsg::Finished`].
//!
//! The sheet also reads a SubRip file in as captions, with the same look,
//! and writes the timeline's captions out as one.

use std::path::{Path, PathBuf};
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering};

use concat_project::Command;
use concat_project::commands::ClipPatch;
use concat_project::model::{ClipKind, SpokenWord, TextStyle};
use concat_project::srt;
use concat_speech::JobStage;
use concat_speech::transcribe::Segment;

use crate::host::{on_ui_in_project, spawn_in_project};
use crate::i18n::{t, tf};
use crate::panes::Msg;
use crate::panes::pace::{Pace, Stage, Timings};
use crate::panes::settings::installed;
use crate::studio::Studio;
use crate::ui::CaptionsSheetData;

/// Where a caption sits, by the sheet's row: a frame-height fraction from
/// the centre, positive down. Bottom, centre, top.
const CAPTION_OFFSETS: [f64; 3] = [0.35, 0.0, -0.35];
/// A caption's cap height by the sheet's row, as a fraction of the frame.
const CAPTION_SIZES: [f64; 3] = [0.04, 0.05, 0.065];
/// A rough speaking rate, for a script's timing and the speech sheet's
/// estimate.
pub const CHARS_PER_SECOND: f32 = 14.0;

/// Everything that can happen to the captions sheet.
#[derive(Clone, Debug)]
pub enum CaptionsMsg {
    /// The tray's Captions tool: the selected clip's voice when it has
    /// sound, the script otherwise.
    Open,
    /// A clip's menu: the sheet on that clip's voice.
    OpenOnClip(String),
    Close,
    /// The "Use Sample Voice" switch.
    VoiceToggled(bool),
    /// Row in the list of clips with sound.
    SourceChanged(i32),
    TextEdited(String),
    /// The "Dub to English" button.
    Dub,
    /// A dub reads the speaker's likeness.
    KeepVoiceToggled(bool),
    /// Every line of the dub read, or why not.
    Dubbed(Result<Vec<crate::dub::Take>, String>),
    ModelChanged(i32),
    PlacementChanged(i32),
    SizeChanged(i32),
    /// Run the pass the sheet describes.
    Begin,
    Cancel,
    /// The transcriber's worker reporting the stage it is in.
    Progress(JobStage),
    /// The transcriber's worker is done: what was said, or why not.
    Finished(Result<Heard, String>),
    /// The "English translation" switch.
    TranslateToggled(bool),
    /// The "Lyrics" switch.
    LyricsToggled(bool),
    /// Asks for a SubRip file to read in.
    ImportSrt,
    /// The SubRip file chosen: its cues as captions.
    ImportSrtFrom(PathBuf),
    /// Asks where to write the captions as SubRip.
    ExportSrt,
    /// Where they go.
    ExportSrtTo(PathBuf),
    /// Row in the list of caption templates.
    TemplateChanged(i32),
    /// The chosen template on every caption at once.
    ApplyTemplate,
}

/// What a run heard: the words as they were said and, when the English was
/// asked for, the same sound put into English.
#[derive(Clone, Debug, Default)]
pub struct Heard {
    said: Vec<Segment>,
    english: Vec<Segment>,
}

impl Heard {
    /// How many lines were heard, as they were said.
    pub fn lines(&self) -> usize {
        self.said.len()
    }
}

/// The clip a transcription is running over, as the finished segments
/// need it: where it starts on the timeline and how fast it plays.
#[derive(Clone, Debug)]
struct Subject {
    start: f64,
    speed: f64,
    /// The look chosen when the run began.
    look: (f64, f64),
    /// The transcriber model, and the thirty-second windows whisper reads
    /// the sound in: what the run's timing is kept by.
    model: String,
    windows: f32,
    /// Cut as song lines, lit word by word.
    lyrics: bool,
}

/// Seconds whisper takes over one thirty-second window, per megabyte of
/// model, before a run on the model has been timed: about a second for
/// base and ten for medium on eight cores of a recent CPU.
const WINDOW_SECONDS_PER_MB: f32 = 1.0 / 160.0;

/// The captions sheet's state.
#[derive(Default)]
pub struct CaptionsPane {
    pub open: bool,
    /// "Use Sample Voice": the words come from [`Self::clip`]'s sound
    /// when on, from [`Self::text`] when off.
    pub from_voice: bool,
    /// The clip whose voice is transcribed: one with sound, chosen from the
    /// timeline's. Kept while the switch is off, so turning it back on
    /// returns to the same clip. The panel floats over a live editor, so
    /// a clip with sound selected since is the one shown and run instead;
    /// see [`Self::subject_clip`].
    pub clip: Option<String>,
    /// The sole selection when [`Self::clip`] was chosen - opened on, or
    /// picked from the list - so a later selection can be told from it.
    chosen_with: Option<String>,
    /// The script's words.
    pub text: String,
    /// Row in the installed transcriber list.
    pub model: usize,
    /// 0 bottom, 1 centre, 2 top.
    pub placement: usize,
    /// 0 small, 1 medium, 2 large.
    pub size: usize,
    /// Row in the list of caption templates.
    pub template: usize,
    /// A second line in English under each caption.
    pub translate: bool,
    /// The sound is a song: short lines, each word lit as it is sung.
    pub lyrics: bool,
    pub running: bool,
    /// A per-run token guards preflight and suppresses stale UI callbacks.
    active_cancel: Option<Arc<AtomicBool>>,
    /// How far the running transcription looks.
    pub pace: Pace,
    /// Why the last run failed, when it did.
    pub message: String,
    /// The clip under the running transcription.
    subject: Option<Subject>,
    /// A dub reads the speaker's likeness, not a stock voice.
    pub keep_voice: bool,
    /// The clip the running dub is of.
    dubbing: Option<String>,
    /// The line the dub is reading, and how many there are.
    speaking: Option<(usize, usize)>,
    /// How long each model took this session, for the next run's bar.
    timings: Timings,
}

impl CaptionsPane {
    fn accepts_callback(&self, token: &Arc<AtomicBool>) -> bool {
        !token.load(Ordering::SeqCst)
            && self
                .active_cancel
                .as_ref()
                .is_some_and(|active| Arc::ptr_eq(active, token))
    }

    /// Applies one message. The studio is the rest of the window; while
    /// this runs the studio's copy of the pane is a blank it must not read.
    pub fn update(&mut self, msg: CaptionsMsg, studio: &mut Studio) {
        match msg {
            // A run in progress is shown as it is, however the panel is
            // asked for again: closing it never stopped the run.
            CaptionsMsg::Open | CaptionsMsg::OpenOnClip(_) if self.running => self.open = true,
            CaptionsMsg::Open => {
                let selected = studio.sole_selection();
                self.open_on(studio, selected, false);
            }
            CaptionsMsg::OpenOnClip(id) => self.open_on(studio, Some(id), true),
            CaptionsMsg::Close => self.open = false,
            CaptionsMsg::TranslateToggled(on) => self.translate = on,
            CaptionsMsg::LyricsToggled(on) => self.lyrics = on,
            CaptionsMsg::VoiceToggled(on) => {
                self.from_voice = on;
                self.message.clear();
                let sources = sources(studio);
                if on
                    && !self
                        .clip
                        .as_ref()
                        .is_some_and(|id| sources.iter().any(|s| &s.id == id))
                {
                    self.clip = sources.first().map(|source| source.id.clone());
                    self.chosen_with = studio.sole_selection();
                }
            }
            CaptionsMsg::SourceChanged(index) => {
                if let Some(source) = usize::try_from(index)
                    .ok()
                    .and_then(|index| sources(studio).into_iter().nth(index))
                {
                    self.clip = Some(source.id);
                    self.chosen_with = studio.sole_selection();
                    self.message.clear();
                }
            }
            CaptionsMsg::TextEdited(text) => self.text = text,
            CaptionsMsg::ModelChanged(index) => self.model = index.max(0) as usize,
            CaptionsMsg::PlacementChanged(index) => {
                self.placement = (index.max(0) as usize).min(2);
            }
            CaptionsMsg::SizeChanged(index) => self.size = (index.max(0) as usize).min(2),
            CaptionsMsg::Begin | CaptionsMsg::Dub if self.running => {}
            CaptionsMsg::Dub => self.run_dub(studio),
            CaptionsMsg::KeepVoiceToggled(on) => self.keep_voice = on,
            CaptionsMsg::Dubbed(result) => self.dubbed(studio, result),
            CaptionsMsg::Begin => {
                if self.from_voice {
                    self.run_sound(studio);
                } else {
                    self.run_script(studio);
                }
            }
            CaptionsMsg::Cancel => {
                if let Some(cancel) = self.active_cancel.take() {
                    cancel.store(true, Ordering::SeqCst);
                }
                studio.host.transcriber.cancel();
                // The voice is this sheet's to stop only while it dubs.
                if self.dubbing.take().is_some() {
                    studio.host.speech.cancel();
                }
                self.speaking = None;
                self.running = false;
                self.open = false;
            }
            CaptionsMsg::Progress(stage) => self.pace.report(stage),
            CaptionsMsg::Finished(result) => {
                self.active_cancel = None;
                self.running = false;
                let subject = self.subject.take();
                if let (Ok(_), Some(subject)) = (&result, &subject) {
                    self.timings
                        .keep(&subject.model, self.pace.learned(subject.windows));
                }
                match result {
                    Ok(mut heard) => {
                        let Some(subject) = subject else {
                            return;
                        };
                        let mut base = studio.prefs.title_style.clone();
                        if subject.lyrics {
                            heard.said = lyric_lines(&heard.said);
                            base = Some(lyric_look(base));
                        }
                        let count = heard
                            .said
                            .iter()
                            .filter(|segment| !segment.text.trim().is_empty())
                            .count();
                        let commands = heard_captions(heard, &subject, base.as_ref());
                        self.open = false;
                        if count == 0 {
                            studio.notify(&t("captions.nothingSaidClip"), true);
                        } else {
                            studio.apply(Command::Batch { commands });
                            studio.notify(&tf("captions.addedCaptions", &[&count]), false);
                        }
                    }
                    // Asked for: the sheet is already on its way down.
                    Err(error) if error.contains("cancel") => self.open = false,
                    // Closed while it ran: the panel is not there to say
                    // it, so the notice does, and the panel too next time.
                    Err(error) => {
                        if !self.open {
                            studio.notify(&error, true);
                        }
                        self.message = error;
                    }
                }
            }
            // Asked with the studio unborrowed, on a turn of its own; see
            // `host::after_dialog`.
            CaptionsMsg::ImportSrt => crate::host::pick_files_then(
                t("captions.importSrt"),
                Some((t("captions.subRipSubtitles"), &["srt"])),
                |studio, _, _, paths| {
                    if let Some(path) = paths.into_iter().next() {
                        studio.handle(Msg::Captions(CaptionsMsg::ImportSrtFrom(path)));
                    }
                },
            ),
            CaptionsMsg::ImportSrtFrom(path) => self.import_srt(studio, &path),
            CaptionsMsg::ExportSrt => self.ask_export_srt(studio),
            CaptionsMsg::ExportSrtTo(path) => self.export_srt(studio, &path),
            CaptionsMsg::TemplateChanged(index) => self.template = index.max(0) as usize,
            CaptionsMsg::ApplyTemplate => self.apply_template(studio),
        }
    }

    /// A SubRip file's cues as captions where the file times them, with
    /// the sheet's look: one batch, one undo step. A file that is not
    /// UTF-8 is read as best it can be.
    fn import_srt(&mut self, studio: &mut Studio, path: &Path) {
        let cues = std::fs::read(path)
            .map_err(|error| error.to_string())
            .and_then(|bytes| {
                srt::parse(&String::from_utf8_lossy(&bytes)).map_err(|error| error.to_string())
            });
        let cues = match cues {
            Ok(cues) => cues,
            Err(error) => {
                log::warn!("captions: could not read {}: {error}", path.display());
                self.message = tf("captions.couldNotReadSubtitles", &[&error]);
                return;
            }
        };
        let look = self.look();
        let base = studio.prefs.title_style.clone();
        let commands = srt_commands(cues, look, base.as_ref());
        if commands.is_empty() {
            self.message = t("captions.noSubtitlesInFile");
            return;
        }
        let count = commands.len();
        self.open = false;
        studio.apply(Command::Batch { commands });
        studio.notify(&tf("captions.addedCaptions", &[&count]), false);
    }

    /// Puts the chosen template's look on every caption, as one undo step:
    /// every title on the captions' lane (see [`export_lane`]) and every
    /// title a transcriber timed, wherever it was moved to. Words, timing,
    /// size and place stay each caption's own.
    fn apply_template(&mut self, studio: &mut Studio) {
        let Some(preset) = studio
            .text_presets
            .iter()
            .filter(|preset| preset.caption)
            .nth(self.template)
        else {
            return;
        };
        let look = preset.style.clone();
        let font = crate::presets::install_font(&studio.host.dirs, preset);
        let lane = export_lane(studio).map(|lane| lane.track_id);
        let mut commands: Vec<Command> = studio
            .timeline()
            .clips
            .iter()
            .filter(|clip| clip.kind == ClipKind::Text)
            .filter_map(|clip| {
                let current = clip.text.as_ref()?;
                (lane.as_deref() == Some(clip.track_id.as_str()) || !current.spoken.is_empty())
                    .then(|| Command::UpdateClip {
                        clip_id: clip.id.clone(),
                        patch: ClipPatch {
                            text: Some(Some(restyled(&look, current))),
                            ..ClipPatch::default()
                        },
                    })
            })
            .collect();
        if commands.is_empty() {
            self.message = t("captions.noCaptionsToStyle");
            return;
        }
        let count = commands.len();
        if let Some((family, path)) = font {
            commands.insert(0, Command::AddFont { family, path });
        }
        studio.apply(Command::Batch { commands });
        studio.notify(&tf("captions.styledCaptions", &[&count]), false);
    }

    /// Asks where to write the captions, offering the project's folder
    /// and its name. A phone has no such dialog: the file is written
    /// beside the project under a name nothing there has, and handed to
    /// the phone to put where its file manager shows it.
    fn ask_export_srt(&mut self, studio: &mut Studio) {
        if export_lane(studio).is_none() {
            self.message = t("captions.noCaptionsToExport");
            return;
        }
        let name = format!("{}.srt", file_stem(studio));
        // No project, no project folder: Documents, as anywhere else a
        // file is written with nothing better to offer.
        let folder = studio
            .session
            .as_ref()
            .map(|session| PathBuf::from(session.path()))
            .unwrap_or_else(|| PathBuf::from(crate::studio::home_folder("Documents")));
        if cfg!(any(target_os = "android", target_os = "ios")) {
            let path = unique_path(&folder, &name);
            self.export_srt(studio, &path);
            return;
        }
        let title = t("captions.exportSrt");
        let family = t("captions.subRipSubtitles");
        crate::host::after_dialog(
            move || {
                let chosen = crate::platform::save_file(
                    &title,
                    &folder,
                    &name,
                    (family.as_str(), &["srt"]),
                )?;
                Some(
                    if chosen
                        .extension()
                        .is_some_and(|ext| ext.eq_ignore_ascii_case("srt"))
                    {
                        chosen
                    } else {
                        chosen.with_extension("srt")
                    },
                )
            },
            |studio, _, _, path| studio.handle(Msg::Captions(CaptionsMsg::ExportSrtTo(path))),
        );
    }

    /// Writes the captions to `path` as SubRip, and says how many and
    /// where - on a phone, once the phone has put the file where it shows
    /// it.
    fn export_srt(&mut self, studio: &mut Studio, path: &Path) {
        let Some(lane) = export_lane(studio) else {
            self.message = t("captions.noCaptionsToExport");
            return;
        };
        let cues = srt::title_cues(studio.timeline(), Some(&lane.track_id));
        if let Err(error) = std::fs::write(path, srt::write(&cues)) {
            log::warn!("captions: could not write {}: {error}", path.display());
            self.message = tf("captions.couldNotWriteSubtitles", &[&error]);
            return;
        }
        log::info!(
            "captions: wrote {} cue(s) to {}",
            cues.len(),
            path.display()
        );
        self.open = false;
        let count = cues.len();
        // Which lane was written goes without saying when it was the
        // selected title's, or the only lane with titles; otherwise the
        // notice says it was the busiest, and how to pick another.
        let busiest = lane.busiest && srt::title_lanes(studio.timeline()) > 1;
        let say = move |studio: &mut Studio, place: &str| {
            // Each key spelled out where it is used: scripts/locales.py
            // finds the strings the source asks for by reading it.
            let said = if busiest {
                tf("captions.exportedBusiestLane", &[&count, &place])
            } else {
                tf("captions.exportedCaptions", &[&count, &place])
            };
            studio.notify(&said, false);
        };
        let written = path.to_path_buf();
        let handed = crate::platform::publish_document(
            path.to_path_buf(),
            "application/x-subrip",
            move |result| {
                crate::host::on_ui(move |studio, _, _| match result {
                    Ok(place) => say(studio, &place),
                    Err(error) => {
                        log::warn!("captions: could not publish {}: {error}", written.display());
                        studio.notify(
                            &tf(
                                "captions.couldNotPublishSubtitles",
                                &[&written.display(), &error],
                            ),
                            true,
                        );
                    }
                });
            },
        );
        if !handed {
            say(studio, &path.display().to_string());
        }
    }

    /// The sheet opened afresh. `clip` is the clip it was opened on, if
    /// any: the switch starts on when that clip has sound, or when a clip's
    /// menu asked for its voice (`voice`), in which case a clip without
    /// sound falls to the first clip that has some.
    fn open_on(&mut self, studio: &Studio, clip: Option<String>, voice: bool) {
        let installed = installed(&studio.settings.transcribers);
        let model = installed.iter().position(|model| model.active).unwrap_or(0);
        let sources = sources(studio);
        let sounding = clip.filter(|id| sources.iter().any(|source| &source.id == id));
        let from_voice = voice || sounding.is_some();
        let clip = sounding.or_else(|| {
            from_voice
                .then(|| sources.first().map(|source| source.id.clone()))
                .flatten()
        });
        *self = CaptionsPane {
            open: true,
            from_voice,
            clip,
            chosen_with: studio.sole_selection(),
            model,
            placement: 0,
            size: 1,
            timings: std::mem::take(&mut self.timings),
            ..CaptionsPane::default()
        };
    }

    /// The clip the panel transcribes, and the one its list shows - the
    /// same answer for both, so it never runs a clip it is not showing.
    /// The editor stays live under the panel: a clip with sound selected
    /// since the panel's clip was chosen is the one meant now, and is
    /// taken. Otherwise the chosen clip while it is still on the timeline
    /// with sound, and none - nothing to run - when it is not.
    fn subject_clip(&self, studio: &Studio, sources: &[Source]) -> Option<String> {
        follow_selection(
            studio.sole_selection(),
            self.chosen_with.as_deref(),
            self.clip.as_deref(),
            |id| sources.iter().any(|source| source.id == id),
        )
    }

    /// A caption's look, by the sheet's rows: where it sits and its size.
    fn look(&self) -> (f64, f64) {
        (
            CAPTION_OFFSETS[self.placement.min(2)],
            CAPTION_SIZES[self.size.min(2)],
        )
    }

    /// The script as titles, one after another from the playhead.
    fn run_script(&mut self, studio: &mut Studio) {
        let lines = script_captions(&self.text);
        if lines.is_empty() {
            self.message = t("captions.nothingToCaptionYet");
            return;
        }
        let look = self.look();
        let mut at = f64::from(studio.playhead);
        let base = studio.prefs.title_style.clone();
        let commands: Vec<Command> = lines
            .into_iter()
            .map(|(text, seconds)| {
                let command = caption_clip(text, at, seconds, look, base.as_ref(), Vec::new());
                at += seconds;
                command
            })
            .collect();
        let count = commands.len();
        self.open = false;
        studio.apply(Command::Batch { commands });
        studio.notify(&tf("captions.addedCaptions", &[&count]), false);
    }

    /// The sheet's clip through the transcriber on a worker, reporting into
    /// the sheet as it goes.
    fn run_sound(&mut self, studio: &mut Studio) {
        // The clip the panel shows, and no other: see `subject_clip`.
        let Some(clip) = self
            .subject_clip(studio, &sources(studio))
            .and_then(|id| studio.clip(&id))
            .cloned()
        else {
            self.message = t("captions.clipNoLongerTimeline");
            return;
        };
        let Some(media) = studio.project().media_by_id(&clip.media_id).cloned() else {
            self.message = t("captions.clipHasNoFile");
            return;
        };
        let Some((model, megabytes)) = installed(&studio.settings.transcribers)
            .get(self.model)
            .map(|model| (model.id.clone(), model.megabytes))
        else {
            self.message = t("captions.downloadTranscriberModelFirst");
            return;
        };
        let request = concat_speech::transcribe::TranscribeRequest {
            path: media.path.clone(),
            audio_stream: clip.audio_stream,
            source_start: clip.source_start,
            window: clip.duration * clip.speed,
            model_id: model.clone(),
            translate: false,
        };
        // The English is a second pass over the same sound.
        let translate = self.translate && can_translate(&model);
        let passes = if translate { 2.0 } else { 1.0 };
        let dirs = studio.host.dirs.clone();
        let transcriber = Arc::clone(&studio.host.transcriber);
        // The run as the bar lays it out: the sound read in at a few
        // hundred times its length, the model loaded unless it still is,
        // and whisper a window at a time - at the pace the last run on
        // this model measured, or the estimate by its size.
        let windows = (request.window / 30.0).ceil().max(1.0) as f32;
        let learned = self.timings.get(&model);
        let loaded = studio.host.transcriber.loaded_model().as_deref() == Some(model.as_str());
        let load = if loaded {
            0.0
        } else {
            learned.load.unwrap_or(0.5 + megabytes / 400.0)
        };
        let per_window = learned
            .per_unit
            .unwrap_or(0.3 + megabytes * WINDOW_SECONDS_PER_MB);
        self.pace = Pace::new(vec![
            (Stage::Reading, 0.2 + request.window as f32 / 400.0),
            (Stage::Loading, load),
            (Stage::Working, windows * per_window * passes),
        ]);
        self.subject = Some(Subject {
            start: clip.start,
            speed: clip.speed,
            look: self.look(),
            model,
            windows: windows * passes,
            lyrics: self.lyrics,
        });
        self.running = true;
        self.message.clear();
        let epoch = crate::host::project_epoch();
        let cancel = Arc::new(AtomicBool::new(false));
        self.active_cancel = Some(Arc::clone(&cancel));
        let worker_cancel = Arc::clone(&cancel);
        let progress_cancel = Arc::clone(&cancel);
        let finished_cancel = Arc::clone(&cancel);
        spawn_in_project(
            move || {
                let prepare_dirs = dirs.data.clone();
                let model_id = request.model_id.clone();
                let again = Arc::clone(&worker_cancel);
                let again_progress = Arc::clone(&progress_cancel);
                let said = transcriber.transcribe_cancellable(
                    &dirs,
                    &request,
                    worker_cancel,
                    move || {
                        // The transcriber owns its cancellation gate before probing hardware.
                        let collected = std::panic::catch_unwind(|| {
                            pollster::block_on(concat_ai_router::HardwareProfile::collect_with_gpu(
                                &prepare_dirs,
                            ))
                        })
                        .unwrap_or_else(|_| {
                            concat_ai_router::HardwareProfile::collect(&prepare_dirs)
                        });
                        match collected {
                            Ok(profile) => {
                                let models = concat_ai_router::RuntimeModels {
                                    local: vec![(
                                        concat_ai_router::AiTaskKind::Transcribe,
                                        model_id,
                                    )],
                                    ..Default::default()
                                };
                                let route = models
                                    .resolve(
                                        concat_ai_router::AiTaskKind::Transcribe,
                                        concat_ai_router::RoutingMode::Auto,
                                        &profile,
                                        concat_ai_router::CloudKeys::default(),
                                    )
                                    .map_err(|error| {
                                        format!("Cannot select transcription model: {error:?}")
                                    })?;
                                if route.provider != concat_ai_router::Provider::LocalWhisper {
                                    return Err(
                                        "The selected transcription provider is not available"
                                            .to_owned(),
                                    );
                                }
                            }
                            Err(error) => log::warn!("AI hardware telemetry unavailable: {error}"),
                        }
                        Ok(())
                    },
                    move |stage| {
                        let stage = match stage {
                            JobStage::Working { done, next } if translate => JobStage::Working {
                                done: done / 2.0,
                                next: next / 2.0,
                            },
                            stage => stage,
                        };
                        report(epoch, &progress_cancel, stage);
                    },
                )?;
                let english = if translate {
                    let request = concat_speech::transcribe::TranscribeRequest {
                        translate: true,
                        ..request
                    };
                    transcriber.transcribe_cancellable(
                        &dirs,
                        &request,
                        again,
                        || Ok(()),
                        move |stage| {
                            // Reading and loading were the first pass's.
                            if let JobStage::Working { done, next } = stage {
                                let stage = JobStage::Working {
                                    done: 0.5 + done / 2.0,
                                    next: 0.5 + next / 2.0,
                                };
                                report(epoch, &again_progress, stage);
                            }
                        },
                    )?
                } else {
                    Vec::new()
                };
                Ok(Heard { said, english })
            },
            move |studio, _, _, result| {
                if studio.captions.accepts_callback(&finished_cancel) {
                    studio.handle(Msg::Captions(CaptionsMsg::Finished(result)));
                }
            },
        );
    }

    /// The sheet's clip dubbed to English on a worker: its speech put into
    /// English by the transcriber, then each line read by a voice model.
    /// Laid on the timeline when all of it is read; see [`crate::dub`].
    fn run_dub(&mut self, studio: &mut Studio) {
        let Some(clip) = self
            .subject_clip(studio, &sources(studio))
            .and_then(|id| studio.clip(&id))
            .cloned()
        else {
            self.message = t("captions.clipNoLongerTimeline");
            return;
        };
        if clip.speed <= 0.0 || clip.extra.get("reverse").and_then(|v| v.as_bool()) == Some(true) {
            self.message = t("captions.dubNeedsForward");
            return;
        }
        let Some(media) = studio.project().media_by_id(&clip.media_id).cloned() else {
            self.message = t("captions.clipHasNoFile");
            return;
        };
        let Some((model, megabytes)) = installed(&studio.settings.transcribers)
            .get(self.model)
            .map(|model| (model.id.clone(), model.megabytes))
        else {
            self.message = t("captions.downloadTranscriberModelFirst");
            return;
        };
        if !can_translate(&model) {
            self.message = t("captions.dubNeedsMultilingual");
            return;
        }
        let voices: Vec<&str> = installed(&studio.settings.voices)
            .iter()
            .map(|model| model.id.as_str())
            .collect();
        let Some((voice_model, voice, cloned)) =
            crate::dub::voice_for(&voices, self.keep_voice, studio.prefs.tts_voice)
        else {
            self.message = t("speech.downloadVoiceModelFirst");
            return;
        };
        let Some(project) = studio
            .session
            .as_ref()
            .map(|session| session.path().to_owned())
        else {
            return;
        };
        let request = concat_speech::transcribe::TranscribeRequest {
            path: media.path.clone(),
            audio_stream: clip.audio_stream,
            source_start: clip.source_start,
            window: clip.duration * clip.speed,
            model_id: model.clone(),
            translate: true,
        };
        let windows = (request.window / 30.0).ceil().max(1.0) as f32;
        let loaded = studio.host.transcriber.loaded_model().as_deref() == Some(model.as_str());
        let load = if loaded {
            0.0
        } else {
            0.5 + megabytes / 400.0
        };
        let per_window = 0.3 + megabytes * WINDOW_SECONDS_PER_MB;
        // Half the work is hearing it, half reading it out.
        self.pace = Pace::new(vec![
            (Stage::Reading, 0.2 + request.window as f32 / 400.0),
            (Stage::Loading, load),
            (Stage::Working, windows * per_window * 2.0),
        ]);
        self.subject = None;
        self.dubbing = Some(clip.id.clone());
        self.speaking = None;
        self.running = true;
        self.message.clear();
        let dirs = studio.host.dirs.clone();
        let transcriber = Arc::clone(&studio.host.transcriber);
        let speech = Arc::clone(&studio.host.speech);
        let epoch = crate::host::project_epoch();
        let cancel = Arc::new(AtomicBool::new(false));
        self.active_cancel = Some(Arc::clone(&cancel));
        let worker_cancel = Arc::clone(&cancel);
        let progress_cancel = Arc::clone(&cancel);
        let finished_cancel = Arc::clone(&cancel);
        spawn_in_project(
            move || {
                let heard_cancel = Arc::clone(&progress_cancel);
                let said = transcriber.transcribe_cancellable(
                    &dirs,
                    &request,
                    Arc::clone(&worker_cancel),
                    || Ok(()),
                    move |stage| {
                        let stage = match stage {
                            JobStage::Working { done, next } => JobStage::Working {
                                done: done / 2.0,
                                next: next / 2.0,
                            },
                            stage => stage,
                        };
                        report(epoch, &heard_cancel, stage);
                    },
                )?;
                let lines = crate::dub::lines(&said, request.source_start);
                let Some(first) = lines.first() else {
                    return Ok(Vec::new());
                };
                // The likeness is taken where the speaking starts.
                let reference = cloned.then(|| concat_speech::tts::Reference {
                    path: request.path.clone(),
                    start: first.from,
                });
                let count = lines.len();
                let mut takes = Vec::with_capacity(count);
                for (index, line) in lines.into_iter().enumerate() {
                    if worker_cancel.load(Ordering::SeqCst) {
                        return Err("dubbing cancelled".to_owned());
                    }
                    let token = Arc::clone(&progress_cancel);
                    on_ui_in_project(epoch, move |studio, _, _| {
                        if studio.captions.accepts_callback(&token) {
                            studio.captions.speaking = Some((index + 1, count));
                        }
                    });
                    report(
                        epoch,
                        &progress_cancel,
                        JobStage::Working {
                            done: 0.5 + 0.5 * index as f32 / count as f32,
                            next: 0.5 + 0.5 * (index + 1) as f32 / count as f32,
                        },
                    );
                    let spoken = speech.speak(
                        &dirs,
                        &concat_speech::tts::SpeakRequest {
                            model_id: voice_model.clone(),
                            voice,
                            reference: reference.clone(),
                            text: line.text.clone(),
                            speed: 1.0,
                            pauses: None,
                            steps: None,
                            project: project.clone(),
                        },
                        |_| {},
                    )?;
                    takes.push(crate::dub::Take {
                        line,
                        sound: concat_host::media::probe(&spoken.path)?,
                    });
                }
                Ok(takes)
            },
            move |studio, _, _, result| {
                if studio.captions.accepts_callback(&finished_cancel) {
                    studio.handle(Msg::Captions(CaptionsMsg::Dubbed(result)));
                }
            },
        );
    }

    /// The dub's lines are read: laid on the timeline, and said so.
    fn dubbed(&mut self, studio: &mut Studio, result: Result<Vec<crate::dub::Take>, String>) {
        self.active_cancel = None;
        self.running = false;
        self.speaking = None;
        let Some(clip) = self.dubbing.take() else {
            return;
        };
        match result {
            Ok(takes) if takes.is_empty() => {
                self.open = false;
                studio.notify(&t("captions.nothingSaidClip"), true);
            }
            Ok(takes) => {
                self.open = false;
                match studio.lay_dub(&clip, &takes) {
                    Some(laid) if laid.ducked => {
                        studio.notify(&tf("captions.dubbedLines", &[&laid.lines]), false);
                    }
                    Some(laid) => {
                        studio.notify(&tf("captions.dubbedNotDucked", &[&laid.lines]), false);
                    }
                    None => studio.notify(&t("captions.clipNoLongerTimeline"), true),
                }
            }
            // Asked for: the sheet is already on its way down.
            Err(error) if error.contains("cancel") => self.open = false,
            Err(error) => {
                if !self.open {
                    studio.notify(&error, true);
                }
                self.message = error;
            }
        }
    }

    /// The sheet as Slint shows it.
    pub fn data(&self, studio: &Studio) -> CaptionsSheetData {
        let sources = if self.open {
            sources(studio)
        } else {
            Vec::new()
        };
        let source = self
            .subject_clip(studio, &sources)
            .and_then(|id| sources.iter().position(|source| source.id == id))
            .map_or(-1, |index| index as i32);
        let labels: Vec<slint::SharedString> = sources
            .into_iter()
            .map(|source| source.label.into())
            .collect();
        let templates: Vec<slint::SharedString> = studio
            .text_presets
            .iter()
            .filter(|preset| preset.caption)
            .map(|preset| preset.name.as_str().into())
            .collect();
        CaptionsSheetData {
            templates: std::rc::Rc::new(slint::VecModel::from(templates)).into(),
            template: self.template as i32,
            captioned: self.open && export_lane(studio).is_some(),
            open: self.open,
            from_voice: self.from_voice,
            sources: std::rc::Rc::new(slint::VecModel::from(labels)).into(),
            source,
            text: self.text.as_str().into(),
            model: self.model as i32,
            placement: self.placement as i32,
            size: self.size as i32,
            running: self.running,
            progress: self.pace.floor,
            ceiling: self.pace.ceiling,
            step: self.pace.step,
            left: self.pace.left,
            stage: match (self.speaking, self.pace.stage()) {
                (Some((line, count)), _) => tf("captions.speakingLine", &[&line, &count]),
                (None, Some(Stage::Loading)) => t("captions.loadingTheModel"),
                (None, Some(Stage::Working)) => t("captions.transcribing"),
                (None, _) => t("captions.readingTheSound"),
            }
            .into(),
            dub_ready: !installed(&studio.settings.voices).is_empty(),
            can_clone: crate::dub::can_clone(
                &installed(&studio.settings.voices)
                    .iter()
                    .map(|model| model.id.as_str())
                    .collect::<Vec<_>>(),
            ),
            keep_voice: self.keep_voice,
            ready: !installed(&studio.settings.transcribers).is_empty(),
            translate: self.translate,
            lyrics: self.lyrics,
            can_translate: installed(&studio.settings.transcribers)
                .get(self.model)
                .is_some_and(|model| can_translate(&model.id)),
            message: self.message.as_str().into(),
        }
    }
}

/// `current` in the look of `template`: the face, colours, plate and motion
/// are the template's; the words, their timing, their size and the box they
/// wrap in stay the caption's. Words coloured one by one are recoloured
/// with the rest.
fn restyled(template: &TextStyle, current: &TextStyle) -> TextStyle {
    TextStyle {
        content: current.content.clone(),
        spoken: current.spoken.clone(),
        font_size: current.font_size,
        align: current.align,
        max_width: current.max_width,
        max_height: current.max_height,
        runs: Vec::new(),
        ..template.clone()
    }
}

/// Imported cues keep the file's timing, including captions shorter than
/// generated speech segments. The title command applies the engine's minimum
/// clip duration where needed.
fn srt_commands(cues: Vec<srt::Cue>, look: (f64, f64), base: Option<&TextStyle>) -> Vec<Command> {
    cues.into_iter()
        .filter(|cue| !cue.text.trim().is_empty())
        .map(|cue| {
            caption_clip(
                cue.text.trim().to_owned(),
                cue.start,
                cue.end - cue.start,
                look,
                base,
                Vec::new(),
            )
        })
        .collect()
}

/// The lane an SRT export writes out.
struct ExportLane {
    track_id: String,
    /// Chosen as the lane with the most titles, not by a selected title.
    busiest: bool,
}

/// The lane whose titles are written out as captions: the selected
/// title's; or with no title selected, the lane with the most titles -
/// captions come many to a lane, a title card one or two, and nothing
/// else in the document tells them apart (see `srt::busiest_title_lane`).
/// None when the timeline has no title.
fn export_lane(studio: &Studio) -> Option<ExportLane> {
    let selected = studio
        .sole_selection()
        .and_then(|id| studio.clip(&id))
        .filter(|clip| clip.kind == ClipKind::Text)
        .map(|clip| clip.track_id.clone());
    match selected {
        Some(track_id) => Some(ExportLane {
            track_id,
            busiest: false,
        }),
        None => srt::busiest_title_lane(studio.timeline()).map(|track_id| ExportLane {
            track_id,
            busiest: true,
        }),
    }
}

/// The name an export is offered under: the project's, as one file name,
/// or "captions" with no project or no usable name.
fn file_stem(studio: &Studio) -> String {
    let name = studio
        .session
        .as_ref()
        .map(|session| session.settings().name)
        .unwrap_or_default();
    let stem: String = name
        .trim()
        .chars()
        .map(|c| {
            if matches!(c, '/' | '\\' | ':' | '*' | '?' | '"' | '<' | '>' | '|') || c.is_control() {
                '_'
            } else {
                c
            }
        })
        .collect();
    let stem = stem.trim_matches(|c: char| c == '.' || c.is_whitespace());
    if stem.is_empty() {
        "captions".to_owned()
    } else {
        stem.to_owned()
    }
}

/// `name` in `dir`, or `name (2)`, `name (3)`... until nothing there is
/// written over.
fn unique_path(dir: &Path, name: &str) -> PathBuf {
    let first = dir.join(name);
    if !first.exists() {
        return first;
    }
    let (stem, ext) = match name.rfind('.') {
        Some(dot) if dot > 0 => (&name[..dot], &name[dot..]),
        _ => (name, ""),
    };
    (2..)
        .map(|n| dir.join(format!("{stem} ({n}){ext}")))
        .find(|path| !path.exists())
        .unwrap_or(first)
}

/// [`CaptionsPane::subject_clip`] with the studio taken out: `selected`
/// the sole selection, `chosen_with` the selection when `clip` was chosen,
/// and `sounds` whether a clip is on the timeline with sound.
fn follow_selection(
    selected: Option<String>,
    chosen_with: Option<&str>,
    clip: Option<&str>,
    sounds: impl Fn(&str) -> bool,
) -> Option<String> {
    if let Some(selected) = selected.filter(|id| sounds(id))
        && Some(selected.as_str()) != chosen_with
    {
        return Some(selected);
    }
    clip.filter(|id| sounds(id)).map(str::to_owned)
}

/// A clip on the timeline whose voice can be captioned, as the sheet's
/// list shows it.
struct Source {
    id: String,
    label: String,
}

/// The clips on the current timeline that have sound, in the order they
/// play: an audio clip, or a video whose file has an audio stream.
fn sources(studio: &Studio) -> Vec<Source> {
    let project = studio.project();
    let mut clips: Vec<_> = studio
        .timeline()
        .clips
        .iter()
        .filter(|clip| studio.clip_has_sound(clip))
        .map(|clip| {
            let name = project
                .media_by_id(&clip.media_id)
                .map_or(clip.name.as_str(), |media| media.name.as_str());
            (clip.start, clip.id.clone(), name.to_owned())
        })
        .collect();
    clips.sort_by(|a, b| a.0.total_cmp(&b.0).then_with(|| a.1.cmp(&b.1)));
    clips
        .into_iter()
        .map(|(start, id, name)| Source {
            id,
            label: source_label(&name, start),
        })
        .collect()
}

/// A clip as the list names it: its file and where it starts on the
/// timeline, so two clips of one file are told apart.
fn source_label(name: &str, start: f64) -> String {
    let seconds = start.max(0.0).floor() as u64;
    let (hours, minutes, seconds) = (seconds / 3600, seconds / 60 % 60, seconds % 60);
    if hours > 0 {
        format!("{name} · {hours}:{minutes:02}:{seconds:02}")
    } else {
        format!("{name} · {minutes}:{seconds:02}")
    }
}

/// Tells the sheet how far a run has got, unless it has been called off.
fn report(epoch: u64, token: &Arc<AtomicBool>, stage: JobStage) {
    let token = Arc::clone(token);
    on_ui_in_project(epoch, move |studio, _, _| {
        if studio.captions.accepts_callback(&token) {
            studio.handle(Msg::Captions(CaptionsMsg::Progress(stage)));
        }
    });
}

/// Whether a transcriber model hears more than English, and so can put
/// what it hears into English. The English-only ones say so in their names.
fn can_translate(model: &str) -> bool {
    !model.contains(".en")
}

/// The most a lyric line holds, in characters and in words, and the breath
/// after which the next word starts a new line.
const LYRIC_CHARS: usize = 32;
const LYRIC_WORDS: usize = 6;
const LYRIC_PAUSE: f64 = 0.6;

/// What was heard in a song, cut as lyrics are: short lines that break at a
/// breath or a full stop, without the transcriber's notes about the music.
/// A segment the model gave no word times for stays a line of its own.
fn lyric_lines(segments: &[Segment]) -> Vec<Segment> {
    let mut lines: Vec<Segment> = Vec::new();
    let mut held: Vec<concat_speech::transcribe::Word> = Vec::new();
    fn flush(held: &mut Vec<concat_speech::transcribe::Word>, lines: &mut Vec<Segment>) {
        let (Some(first), Some(last)) = (held.first(), held.last()) else {
            return;
        };
        let text: Vec<&str> = held.iter().map(|word| word.text.as_str()).collect();
        lines.push(Segment {
            start: first.start,
            end: last.end,
            text: text.join(" "),
            words: std::mem::take(held),
        });
    }
    // Inside "[Music]" or "(applause)", which may run over several words.
    let mut aside: Option<char> = None;
    let mut sung = |text: &str| -> Option<String> {
        let text = text.trim_matches(|c: char| c == '♪' || c == '♫' || c.is_whitespace());
        if aside.is_none() {
            aside = match text.chars().next() {
                Some('[') => Some(']'),
                Some('(') => Some(')'),
                _ => None,
            };
        }
        if let Some(closing) = aside {
            if text.ends_with(closing) {
                aside = None;
            }
            return None;
        }
        text.chars()
            .any(char::is_alphanumeric)
            .then(|| text.to_owned())
    };
    for segment in segments {
        if segment.words.is_empty() {
            flush(&mut held, &mut lines);
            let text: Vec<String> = segment
                .text
                .split_whitespace()
                .filter_map(&mut sung)
                .collect();
            if !text.is_empty() {
                lines.push(Segment {
                    text: text.join(" "),
                    ..segment.clone()
                });
            }
            continue;
        }
        for word in &segment.words {
            let Some(text) = sung(&word.text) else {
                continue;
            };
            let full = held.last().is_some_and(|last| {
                let length: usize = held.iter().map(|w| w.text.chars().count() + 1).sum();
                word.start - last.end > LYRIC_PAUSE
                    || held.len() >= LYRIC_WORDS
                    || length + text.chars().count() > LYRIC_CHARS
                    || last.text.ends_with(['.', '?', '!'])
            });
            if full {
                flush(&mut held, &mut lines);
            }
            held.push(concat_speech::transcribe::Word {
                text,
                ..word.clone()
            });
        }
    }
    flush(&mut held, &mut lines);
    lines
}

/// The look lyrics go on in: the kept title look, or the bundled face, each
/// word lit as it is sung.
fn lyric_look(base: Option<TextStyle>) -> TextStyle {
    let base = base.unwrap_or_else(|| TextStyle {
        font_family: "Hanken Grotesk".to_owned(),
        font_weight: 700.0,
        ..TextStyle::default()
    });
    TextStyle {
        word_animation: Some("karaoke".to_owned()),
        ..base
    }
}

/// For each caption of `said`, its English: every translated segment goes
/// to the caption it shares the most time with, or the nearest one when it
/// shares none. Empty where there is nothing to add - no translation fell
/// there, or it only repeats what was said.
fn pair_translation(said: &[Segment], english: &[Segment]) -> Vec<String> {
    let mut lines = vec![String::new(); said.len()];
    for segment in english {
        let text = segment.text.trim();
        if text.is_empty() {
            continue;
        }
        let middle = (segment.start + segment.end) / 2.0;
        let shared = |other: &Segment| segment.end.min(other.end) - segment.start.max(other.start);
        let away = |other: &Segment| ((other.start + other.end) / 2.0 - middle).abs();
        let best = (0..said.len()).max_by(|&a, &b| {
            shared(&said[a])
                .max(0.0)
                .total_cmp(&shared(&said[b]).max(0.0))
                .then_with(|| away(&said[b]).total_cmp(&away(&said[a])))
        });
        if let Some(best) = best {
            if !lines[best].is_empty() {
                lines[best].push(' ');
            }
            lines[best].push_str(text);
        }
    }
    let plain = |text: &str| -> String {
        text.chars()
            .filter(|c| c.is_alphanumeric())
            .flat_map(char::to_lowercase)
            .collect()
    };
    for (line, original) in lines.iter_mut().zip(said) {
        if plain(line) == plain(&original.text) {
            line.clear();
        }
    }
    lines
}

/// How far a translated pair sits apart, as a fraction of the frame: the
/// said line rises by under half of it and the English sits the rest below.
const TRANSLATION_GAP: f64 = 0.1;
/// The English line's size beside the said one's.
const TRANSLATION_SIZE: f64 = 0.8;

/// A run's captions: one title for each thing said, and under it, when
/// there is one, another for its English with the same timing.
fn heard_captions(heard: Heard, subject: &Subject, base: Option<&TextStyle>) -> Vec<Command> {
    let english = pair_translation(&heard.said, &heard.english);
    let (offset_y, font_size) = subject.look;
    let mut commands = Vec::new();
    for (segment, english) in heard.said.into_iter().zip(english) {
        let start = subject.start + segment.start / subject.speed;
        let duration = ((segment.end - segment.start) / subject.speed).max(0.2);
        let mut raised = subject.clone();
        if !english.is_empty() {
            raised.look.0 = offset_y - TRANSLATION_GAP * 0.45;
        }
        let Some(said) = segment_caption(segment, &raised, base) else {
            continue;
        };
        commands.push(said);
        if !english.is_empty() {
            let look = (
                offset_y + TRANSLATION_GAP * 0.55,
                font_size * TRANSLATION_SIZE,
            );
            commands.push(caption_clip(
                english,
                start,
                duration,
                look,
                base,
                Vec::new(),
            ));
        }
    }
    commands
}

/// The words said in `start..end` of a transcript, as lit lyric-style
/// captions on a timeline that begins at `start`: what a short carries.
pub(crate) fn window_captions(
    segments: &[Segment],
    start: f64,
    end: f64,
    base: Option<TextStyle>,
) -> Vec<Command> {
    let shifted: Vec<Segment> = segments
        .iter()
        .filter(|segment| segment.end > start && segment.start < end)
        .map(|segment| {
            let held = |at: f64| (at.min(end) - start).max(0.0);
            Segment {
                start: held(segment.start),
                end: held(segment.end),
                text: segment.text.clone(),
                words: segment
                    .words
                    .iter()
                    .filter(|word| word.end > start && word.start < end)
                    .map(|word| concat_speech::transcribe::Word {
                        start: held(word.start),
                        end: held(word.end),
                        text: word.text.clone(),
                    })
                    .collect(),
            }
        })
        .collect();
    // Small enough that a line of thirty letters fits a tall frame.
    let subject = Subject {
        start: 0.0,
        speed: 1.0,
        look: (0.2, 0.03),
        model: String::new(),
        windows: 0.0,
        lyrics: true,
    };
    heard_captions(
        Heard {
            said: lyric_lines(&shifted),
            english: Vec::new(),
        },
        &subject,
        Some(&lyric_look(base)),
    )
}

/// Convert a Whisper segment to the same undoable title command used by the
/// captions pane. Word offsets are relative to the caption on timeline time.
fn segment_caption(
    segment: Segment,
    subject: &Subject,
    base: Option<&TextStyle>,
) -> Option<Command> {
    let text = segment.text.trim().to_owned();
    if text.is_empty() {
        return None;
    }
    let spoken = segment
        .words
        .iter()
        .map(|word| SpokenWord {
            start: ((word.start - segment.start) / subject.speed).max(0.0),
            end: ((word.end - segment.start) / subject.speed).max(0.0),
            text: word.text.clone(),
        })
        .collect();
    Some(caption_clip(
        text,
        subject.start + segment.start / subject.speed,
        ((segment.end - segment.start) / subject.speed).max(0.2),
        subject.look,
        base,
        spoken,
    ))
}

/// One caption as a title clip: its words, when and for how long, and
/// its look.
fn caption_clip(
    text: String,
    start: f64,
    duration: f64,
    look: (f64, f64),
    base: Option<&TextStyle>,
    spoken: Vec<SpokenWord>,
) -> Command {
    let (offset_y, font_size) = look;
    // The kept look where there is one - family, weight, colours, stroke,
    // shadow, background - at the caption's own size and place; the
    // bundled face otherwise.
    let style = match base {
        Some(base) => TextStyle {
            content: text,
            font_size,
            max_width: 0.0,
            max_height: 0.0,
            // Runs are some words' looks, and these are other words.
            runs: Vec::new(),
            spoken,
            ..base.clone()
        },
        None => TextStyle {
            content: text,
            font_family: "Hanken Grotesk".to_owned(),
            font_size,
            font_weight: 600.0,
            spoken,
            ..TextStyle::default()
        },
    };
    Command::AddTextClip {
        track_id: None,
        above: true,
        start,
        style: Some(style),
        duration: Some(duration),
        offset_y: Some(offset_y),
    }
}

/// Longest a caption line gets before it is wrapped: about what two lines
/// of broadcast subtitle hold, and what a reader takes in at a glance.
const CAPTION_CHARS: usize = 42;

/// A script as caption lines, each with how long it stays up: a line's
/// reading time at [`CHARS_PER_SECOND`], held to one second at least so
/// a short word is not a flicker, and seven at most so a long line does
/// not hang. A line break in the script is a break the author asked for;
/// within a paragraph a sentence is a caption, and a long sentence wraps
/// at its words.
fn script_captions(text: &str) -> Vec<(String, f64)> {
    text.lines()
        .flat_map(sentences)
        .flat_map(|sentence| wrap_caption(&sentence))
        .map(|line| {
            let seconds =
                (line.chars().count() as f64 / f64::from(CHARS_PER_SECOND)).clamp(1.0, 7.0);
            (line, seconds)
        })
        .collect()
}

/// A paragraph's sentences. A full stop, question or exclamation mark ends
/// one when it is followed by space or by the end - so "3.5" and "e.g." hold
/// together - and the CJK marks end one on their own.
fn sentences(paragraph: &str) -> Vec<String> {
    let mut out = Vec::new();
    let mut current = String::new();
    let mut chars = paragraph.chars().peekable();
    while let Some(ch) = chars.next() {
        current.push(ch);
        let ends = match ch {
            '。' | '！' | '？' => true,
            '.' | '!' | '?' => chars.peek().is_none_or(|next| next.is_whitespace()),
            _ => false,
        };
        if ends {
            let sentence = current.trim();
            if !sentence.is_empty() {
                out.push(sentence.to_owned());
            }
            current.clear();
        }
    }
    let rest = current.trim();
    if !rest.is_empty() {
        out.push(rest.to_owned());
    }
    out
}

/// A sentence in lines of at most [`CAPTION_CHARS`], broken between words;
/// a word longer than a line, or a run of CJK with no spaces, is broken
/// where it must be.
fn wrap_caption(sentence: &str) -> Vec<String> {
    let mut lines = Vec::new();
    let mut line = String::new();
    let mut line_chars = 0;
    for word in sentence.split_whitespace() {
        let word_chars = word.chars().count();
        if line_chars > 0 && line_chars + 1 + word_chars > CAPTION_CHARS {
            lines.push(std::mem::take(&mut line));
            line_chars = 0;
        }
        if word_chars > CAPTION_CHARS {
            let mut piece = String::new();
            for ch in word.chars() {
                piece.push(ch);
                if piece.chars().count() == CAPTION_CHARS {
                    lines.push(std::mem::take(&mut piece));
                }
            }
            line = piece;
            line_chars = line.chars().count();
            continue;
        }
        if line_chars > 0 {
            line.push(' ');
            line_chars += 1;
        }
        line.push_str(word);
        line_chars += word_chars;
    }
    if !line.is_empty() {
        lines.push(line);
    }
    lines
}

#[cfg(test)]
mod tests {
    use super::{
        Segment, TextStyle, lyric_lines, lyric_look, restyled, script_captions, source_label,
    };

    #[test]
    fn a_song_is_cut_into_short_lines_without_the_music_notes() {
        let word = |start: f64, text: &str| concat_speech::transcribe::Word {
            start,
            end: start + 0.3,
            text: text.to_owned(),
        };
        let segment = |words: Vec<concat_speech::transcribe::Word>| Segment {
            start: words.first().map_or(0.0, |w| w.start),
            end: words.last().map_or(0.0, |w| w.end),
            text: String::new(),
            words,
        };
        let heard = [
            segment(vec![word(0.0, "[Music]")]),
            segment(vec![
                word(1.0, "♪"),
                word(1.1, "we"),
                word(1.5, "are"),
                word(1.9, "here"),
                // A breath: a new line.
                word(4.0, "(soft"),
                word(4.2, "drums)"),
                word(4.4, "again"),
            ]),
        ];
        let lines = lyric_lines(&heard);
        let text: Vec<&str> = lines.iter().map(|line| line.text.as_str()).collect();
        assert_eq!(text, ["we are here", "again"]);
        assert!((lines[0].start - 1.1).abs() < 1e-9 && lines[0].words.len() == 3);
        assert_eq!(lyric_look(None).word_animation.as_deref(), Some("karaoke"));
    }

    #[test]
    fn a_template_changes_the_look_and_keeps_the_caption() {
        let template = TextStyle {
            content: "Template".into(),
            color: "#ff0000".into(),
            font_size: 0.2,
            word_animation: Some("pop".into()),
            ..TextStyle::default()
        };
        let caption = TextStyle {
            content: "what was said".into(),
            font_size: 0.04,
            max_width: 0.8,
            ..TextStyle::default()
        };
        let styled = restyled(&template, &caption);
        assert_eq!(styled.content, "what was said");
        assert_eq!((styled.font_size, styled.max_width), (0.04, 0.8));
        assert_eq!(styled.color, "#ff0000");
        assert_eq!(styled.word_animation.as_deref(), Some("pop"));
    }

    #[test]
    fn whisper_segment_words_survive_caption_project_serialization() {
        use super::{Subject, segment_caption};
        use concat_project::{Editor, Project};
        use concat_speech::transcribe::{Segment, Word};

        let subject = Subject {
            start: 10.0,
            speed: 2.0,
            look: (0.35, 0.05),
            model: "tiny.en".into(),
            windows: 1.0,
            lyrics: false,
        };
        let segment = Segment {
            start: 2.0,
            end: 4.0,
            text: "hello world".into(),
            words: vec![
                Word {
                    start: 2.2,
                    end: 2.8,
                    text: "hello".into(),
                },
                Word {
                    start: 3.2,
                    end: 3.8,
                    text: "world".into(),
                },
            ],
        };
        let mut editor = Editor::new();
        let id = editor
            .apply(segment_caption(segment, &subject, None).unwrap())
            .unwrap()
            .created_id
            .unwrap();
        let saved = serde_json::to_vec(editor.project()).unwrap();
        let restored: Project = serde_json::from_slice(&saved).unwrap();
        let clip = restored.active().clip(&id).unwrap();
        assert!((clip.start - 11.0).abs() < 1e-6);
        assert!((clip.duration - 1.0).abs() < 1e-6);
        let spoken = &clip.text.as_ref().unwrap().spoken;
        assert_eq!(spoken.len(), 2);
        assert_eq!(spoken[0].text, "hello");
        assert!((spoken[0].start - 0.1).abs() < 1e-6);
        assert!((spoken[0].end - 0.4).abs() < 1e-6);
        assert_eq!(spoken[1].text, "world");
        assert!((spoken[1].start - 0.6).abs() < 1e-6);
        assert!((spoken[1].end - 0.9).abs() < 1e-6);
    }

    #[test]
    fn each_caption_gets_its_english_under_it_with_the_same_timing() {
        use super::{Heard, Subject, can_translate, heard_captions, pair_translation};
        use concat_speech::transcribe::Segment;

        let line = |start: f64, end: f64, text: &str| Segment {
            start,
            end,
            text: text.into(),
            words: Vec::new(),
        };
        let said = vec![
            line(0.0, 2.0, "selamat pagi"),
            line(2.0, 5.0, "apa kabar"),
            line(6.0, 7.0, "OK!"),
        ];
        let english = vec![
            line(0.0, 1.8, "Good morning."),
            line(1.8, 3.0, "How are"),
            line(3.0, 4.6, "you?"),
            line(6.0, 7.0, "Ok"),
        ];
        // What only repeats the original adds no line.
        assert_eq!(
            pair_translation(&said, &english),
            ["Good morning.", "How are you?", ""]
        );
        assert!(pair_translation(&[], &english).is_empty());

        let subject = Subject {
            start: 10.0,
            speed: 1.0,
            look: (0.35, 0.05),
            model: "base".into(),
            windows: 2.0,
            lyrics: false,
        };
        let commands = heard_captions(Heard { said, english }, &subject, None);
        assert_eq!(commands.len(), 5);
        let mut editor = concat_project::Editor::new();
        editor
            .apply(concat_project::Command::Batch { commands })
            .unwrap();
        let clips = &editor.project().active().clips;
        let of = |words: &str| {
            clips
                .iter()
                .find(|clip| clip.text.as_ref().is_some_and(|t| t.content == words))
                .unwrap()
        };
        let (said, english) = (of("selamat pagi"), of("Good morning."));
        assert_eq!(
            (said.start, said.duration),
            (english.start, english.duration)
        );
        assert_ne!(said.track_id, english.track_id);
        assert!(english.offset_y > said.offset_y);
        assert!(can_translate("base") && !can_translate("tiny.en"));
    }

    #[test]
    fn callbacks_from_cancelled_or_finished_runs_are_ignored() {
        use std::sync::{
            Arc,
            atomic::{AtomicBool, Ordering},
        };
        let old = Arc::new(AtomicBool::new(false));
        let new = Arc::new(AtomicBool::new(false));
        let mut pane = super::CaptionsPane::default();
        pane.active_cancel = Some(Arc::clone(&old));
        assert!(pane.accepts_callback(&old));
        old.store(true, Ordering::SeqCst);
        assert!(!pane.accepts_callback(&old));
        pane.active_cancel = Some(Arc::clone(&new));
        assert!(!pane.accepts_callback(&old));
        assert!(pane.accepts_callback(&new));
        pane.active_cancel = None;
        assert!(!pane.accepts_callback(&new));
    }

    #[test]
    fn imported_srt_preserves_short_cues_and_multiline_text() {
        let cues = concat_project::srt::parse(
            "1\n00:00:01,000 --> 00:00:01,100\nOlá\nAção\n\n2\n00:00:02,000 --> 00:00:03,000\nFim\n",
        ).unwrap();
        let commands = super::srt_commands(cues.clone(), (0.35, 0.04), None);
        let mut editor = concat_project::Editor::new();
        editor
            .apply(concat_project::Command::Batch { commands })
            .unwrap();
        let exported = concat_project::srt::write(&concat_project::srt::title_cues(
            editor.project().active(),
            None,
        ));
        assert_eq!(concat_project::srt::parse(&exported).unwrap(), cues);
        assert!(editor.undo());
        assert!(editor.project().active().clips.is_empty());
        assert!(editor.redo());
        assert_eq!(
            concat_project::srt::title_cues(editor.project().active(), None).len(),
            2
        );
    }

    /// The panel floats over a live editor: a clip with sound selected
    /// since the panel's clip was chosen is the one it shows and runs; a
    /// pick from its list holds until the selection moves again; and a
    /// chosen clip gone from the timeline is not run unseen.
    #[test]
    fn the_captioned_clip_follows_a_new_selection_of_a_clip_with_sound() {
        let sounds = |id: &str| ["a", "b", "c"].contains(&id);
        let follow = |selected: Option<&str>, chosen_with: Option<&str>, clip: Option<&str>| {
            super::follow_selection(selected.map(str::to_owned), chosen_with, clip, sounds)
        };
        // Opened on A, A still selected: A.
        assert_eq!(
            follow(Some("a"), Some("a"), Some("a")).as_deref(),
            Some("a")
        );
        // B selected on the timeline since: B.
        assert_eq!(
            follow(Some("b"), Some("a"), Some("a")).as_deref(),
            Some("b")
        );
        // C picked from the list with B selected: C, until the selection moves.
        assert_eq!(
            follow(Some("b"), Some("b"), Some("c")).as_deref(),
            Some("c")
        );
        // A title selected - no sound - leaves the choice alone.
        assert_eq!(
            follow(Some("t"), Some("b"), Some("c")).as_deref(),
            Some("c")
        );
        // The chosen clip deleted: nothing to run, rather than a clip unseen.
        assert_eq!(follow(None, None, Some("gone")), None);
    }

    #[test]
    fn imported_srt_ignores_empty_captions() {
        let cues = vec![concat_project::srt::Cue {
            start: 0.0,
            end: 1.0,
            text: "  ".into(),
        }];
        assert!(super::srt_commands(cues, (0.35, 0.04), None).is_empty());
    }

    /// A clip in the voice list is its file and where it starts, in
    /// minutes and seconds, with hours once there are any.
    #[test]
    fn a_voice_is_named_by_its_file_and_where_it_starts() {
        assert_eq!(source_label("Interview.mp4", 0.0), "Interview.mp4 · 0:00");
        assert_eq!(source_label("Interview.mp4", 72.9), "Interview.mp4 · 1:12");
        assert_eq!(source_label("Talk.wav", 3_725.0), "Talk.wav · 1:02:05");
        assert_eq!(source_label("Talk.wav", -1.0), "Talk.wav · 0:00");
    }

    /// A script becomes one caption per sentence, a hand line break is
    /// kept, a long sentence wraps at its words, and each line is held for
    /// its reading time within one to seven seconds.
    #[test]
    fn a_script_is_cut_into_readable_lines() {
        let lines = script_captions(
            "Hello there. This is version 3.5, mind!\n\nA sentence that runs on for far \
             longer than a caption line has any business running on for. Ok?",
        );
        let text: Vec<&str> = lines.iter().map(|(line, _)| line.as_str()).collect();
        assert_eq!(
            text,
            [
                "Hello there.",
                "This is version 3.5, mind!",
                "A sentence that runs on for far longer",
                "than a caption line has any business",
                "running on for.",
                "Ok?",
            ]
        );
        assert!(
            lines
                .iter()
                .all(|(_, seconds)| (1.0..=7.0).contains(seconds))
        );
        assert_eq!(lines[0].1, 1.0);
        assert!(lines[2].1 > lines[0].1);
        assert!(script_captions("  \n ").is_empty());
        assert_eq!(script_captions("你好。再见！").len(), 2);
    }
}
