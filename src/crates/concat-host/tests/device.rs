// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 CipCit contributors

//! What every machine the engine is built for has to be able to do, a
//! phone included: draw every picture package on its GPU, and export a
//! timeline through its own encoders and read it back.
//!
//! Run on a desktop with the other tests, and on the iOS Simulator by
//! `scripts/ci/sim-test.sh`, which is the only place the engine's iOS
//! build is exercised rather than merely compiled.

use std::path::{Path, PathBuf};
use std::sync::atomic::AtomicBool;
use std::time::Duration;

use concat_core::frame::Frame;
use concat_core::time::FrameRate;
use concat_effects::Catalogue;
use concat_host::dirs::AppDirs;
use concat_host::export::{self, ExportSpec, WgpuCompositor};
use concat_host::session::Session;
use concat_host::titles::Titles;
use concat_host::{media, pack, projects};
use concat_media::{
    AudioDecoder, AudioOptions, DecodeOptions, Decoder, EncodeOptions, Encoder, FrameSink,
    FrameSource, RateMode, SampleFormat, VideoCodec,
};
use concat_project::commands::{ClipMove, ClipPatch, Command, TrimEdge};
use concat_project::model::{TextStyle, Transition};

const WIDTH: u32 = 640;
const HEIGHT: u32 = 360;
const RATE: u32 = 48_000;
const RED: [u8; 3] = [220, 30, 30];
const BLUE: [u8; 3] = [30, 30, 220];

/// Every picture package here - the built-ins, and the asset pack's where
/// `CIPCIT_PACK` names one - drawn on this machine's GPU: effects and
/// filters with every knob at its default, least and most, transitions
/// half way through.
#[test]
fn every_picture_package_draws_here() {
    let required = std::env::var_os("CONCAT_REQUIRE_GPU").is_some();
    let Some(mut gpu) = WgpuCompositor::new() else {
        assert!(!required, "CONCAT_REQUIRE_GPU is set and there is no GPU");
        return;
    };
    if gpu.on_software_adapter() && !required {
        eprintln!("a software adapter only, and CONCAT_REQUIRE_GPU is not set; skipping");
        return;
    }
    let scratch = tempfile::tempdir().expect("a scratch folder");
    let pack = std::env::var_os(pack::ENV).map(PathBuf::from);
    if let Some(root) = &pack {
        Catalogue::add_shipped_dir(pack::effects_dir(root));
        let errors = Catalogue::install(&scratch.path().join("no-user-packages"));
        assert!(errors.is_empty(), "the pack did not load: {errors:?}");
    }

    let catalogue = Catalogue::builtin();
    let (mut drawn, mut packed) = (0, 0);
    let mut failures = Vec::new();
    for package in catalogue.packages() {
        let before = drawn;
        for pass in package.trial_passes() {
            drawn += 1;
            if let Err(why) = gpu.trial_at(&pass, 64, Duration::from_secs(20)) {
                failures.push(format!("{}: {why}", package.id()));
                break;
            }
        }
        if let Some(cut) = catalogue.transition_pass(package.id(), &Default::default(), 0.5) {
            drawn += 1;
            let got =
                gpu.probe_transition(&cut, [0.5, 0.2, 0.1, 1.0], [0.1, 0.2, 0.5, 1.0], 16, 0.0);
            if got.is_none() {
                failures.push(format!("{}: the transition drew nothing", package.id()));
            }
        }
        if package.folder.is_some() && drawn > before {
            packed += 1;
        }
    }
    eprintln!("{drawn} passes drawn, {packed} of the packages from the pack");
    assert!(failures.is_empty(), "\n{}", failures.join("\n"));
    assert!(drawn > 100, "only {drawn} passes");
    if pack.is_some() {
        assert!(packed > 200, "only {packed} packages from the pack drew");
    }
}

/// A clip of `frames` pictures, each painted by `paint`.
fn footage(path: &Path, frames: u32, mut paint: impl FnMut(u32, &mut Frame)) {
    let options = EncodeOptions {
        codec: VideoCodec::H264,
        preset: "ultrafast".to_owned(),
        crf: 12,
        rate_mode: RateMode::Vbr,
        bitrate_kbps: 0,
        ten_bit: false,
        color_range: concat_media::ColorRange::Limited,
        hardware: false,
        threads: 0,
        software_only: false,
    };
    let mut encoder = Encoder::create(path, WIDTH, HEIGHT, FrameRate::THIRTY, &options)
        .expect("this build has an H.264 encoder");
    let mut frame = Frame::black(WIDTH, HEIGHT);
    for index in 0..frames {
        paint(index, &mut frame);
        encoder.write_frame(&frame).expect("writes a frame");
    }
    encoder.finish().expect("finishes the clip");
}

/// A 1 kHz tone of `seconds`, as a stereo 16-bit WAV.
fn tone(path: &Path, seconds: u32) {
    let count = seconds * RATE;
    let mut data = Vec::with_capacity(count as usize * 4);
    for index in 0..count {
        let t = f64::from(index) / f64::from(RATE);
        let value = (0.5 * (2.0 * std::f64::consts::PI * 1000.0 * t).sin() * 32767.0) as i16;
        data.extend_from_slice(&value.to_le_bytes());
        data.extend_from_slice(&value.to_le_bytes());
    }
    let mut bytes = Vec::with_capacity(44 + data.len());
    bytes.extend_from_slice(b"RIFF");
    bytes.extend_from_slice(&(36 + data.len() as u32).to_le_bytes());
    bytes.extend_from_slice(b"WAVEfmt ");
    bytes.extend_from_slice(&16u32.to_le_bytes());
    bytes.extend_from_slice(&1u16.to_le_bytes());
    bytes.extend_from_slice(&2u16.to_le_bytes());
    bytes.extend_from_slice(&RATE.to_le_bytes());
    bytes.extend_from_slice(&(RATE * 4).to_le_bytes());
    bytes.extend_from_slice(&4u16.to_le_bytes());
    bytes.extend_from_slice(&16u16.to_le_bytes());
    bytes.extend_from_slice(b"data");
    bytes.extend_from_slice(&(data.len() as u32).to_le_bytes());
    bytes.extend_from_slice(&data);
    std::fs::write(path, bytes).expect("writes the tone");
}

/// A project on disk and its open session.
fn project(root: &Path, name: &str) -> Session {
    let info = projects::create(
        root.to_str().expect("utf-8"),
        name,
        WIDTH,
        HEIGHT,
        30,
        1,
        [0, 0, 0, 255],
    )
    .expect("creates the project");
    Session::open_info(&info).expect("opens the project")
}

/// Applies an edit the model has no reason to refuse.
fn apply(session: &mut Session, command: Command) -> Option<String> {
    let what = format!("{command:?}");
    session
        .apply(command)
        .unwrap_or_else(|error| panic!("{what}: {error}"))
        .created_id
}

/// Imports a file as the window does and puts it at `start`.
fn place(session: &mut Session, path: &Path, start: f64) -> String {
    let summary = media::probe(path.to_str().expect("utf-8"))
        .unwrap_or_else(|error| panic!("{}: {error}", path.display()));
    let media_id = apply(
        session,
        Command::AddMedia {
            item: summary.to_new_media(),
        },
    )
    .expect("media has an id");
    apply(session, Command::AddClipAtFirstFree { media_id, start }).expect("the clip has an id")
}

/// Exports the session as the window does, titles and all, and returns the
/// file's frames and its sound.
fn render(session: &Session, root: &Path, name: &str, crf: u8) -> (PathBuf, Vec<Frame>, Vec<f32>) {
    let output = root.join(format!("{name}.mp4"));
    let spec = ExportSpec {
        output: output.to_string_lossy().into_owned(),
        crf,
        preset: "ultrafast".to_owned(),
        codec: VideoCodec::H264,
        ten_bit: false,
        rate_mode: RateMode::Vbr,
        bitrate_kbps: 0,
        color_range: concat_media::ColorRange::Limited,
        hdr: false,
    };
    let titles = Titles::new(&AppDirs::under(&root.join("app")))
        .clips(session.project(), WIDTH, HEIGHT)
        .into_iter()
        .map(|title| title.clip)
        .collect();
    let request = export::request(session, &spec, titles);
    export::run(&request, &AtomicBool::new(false), |_| {})
        .unwrap_or_else(|error| panic!("{name}: the export failed: {error}"));

    let mut decoder = Decoder::open(&output, &DecodeOptions::default())
        .unwrap_or_else(|error| panic!("{name}: the export does not open: {error}"));
    let mut frames = Vec::new();
    while let Some(frame) = decoder.next_frame().expect("the export decodes") {
        frames.push(frame);
    }
    let options = AudioOptions {
        rate: RATE,
        channels: 2,
        format: SampleFormat::F32,
        ..AudioOptions::default()
    };
    let sound = AudioDecoder::open(&output, &options)
        .ok()
        .and_then(|mut decoder| decoder.collect_f32().ok())
        .unwrap_or_default();
    (output, frames, sound)
}

/// The colour at a fraction of the way across and down the frame.
fn at(frame: &Frame, x: f64, y: f64) -> [u8; 3] {
    let column = ((f64::from(WIDTH) * x) as usize).min(WIDTH as usize - 1);
    let row = ((f64::from(HEIGHT) * y) as usize).min(HEIGHT as usize - 1);
    let start = (row * WIDTH as usize + column) * 4;
    let pixel = &frame.pixels()[start..start + 3];
    [pixel[0], pixel[1], pixel[2]]
}

fn close(got: [u8; 3], want: [u8; 3]) -> bool {
    got.iter()
        .zip(want)
        .all(|(got, want)| got.abs_diff(want) <= 32)
}

/// Two clips overlapped by a wipe, a title over the first and a tone under
/// them, exported and read back: this machine's decoder, compositor, title
/// painter, mixer and encoder, one after another.
#[test]
fn a_timeline_exports_and_reads_back_here() {
    let scratch = tempfile::tempdir().expect("a scratch folder");
    let root = scratch.path();
    let (red_file, blue_file) = (root.join("red.mp4"), root.join("blue.mp4"));
    footage(&red_file, 90, |_, frame| {
        frame.fill([RED[0], RED[1], RED[2], 255])
    });
    footage(&blue_file, 90, |_, frame| {
        frame.fill([BLUE[0], BLUE[1], BLUE[2], 255]);
    });
    let tone_file = root.join("tone.wav");
    tone(&tone_file, 4);

    let mut session = project(root, "Device");
    let red = place(&mut session, &red_file, 0.0);
    let blue = place(&mut session, &blue_file, 3.0);
    let lane = session.project().active().tracks[0].id.clone();
    // A second of handle each side of the cut for the wipe to overlap.
    apply(
        &mut session,
        Command::TrimClip {
            clip_id: blue.clone(),
            edge: TrimEdge::Start,
            delta: 1.0,
            ripple: false,
        },
    );
    apply(
        &mut session,
        Command::TrimClip {
            clip_id: red,
            edge: TrimEdge::End,
            delta: -1.0,
            ripple: false,
        },
    );
    apply(
        &mut session,
        Command::MoveClips {
            moves: vec![ClipMove {
                clip_id: blue.clone(),
                start: 2.0,
                track_id: lane,
            }],
        },
    );
    apply(
        &mut session,
        Command::UpdateClip {
            clip_id: blue,
            patch: ClipPatch {
                transition_in: Some(Some(Transition {
                    id: "wipe-left".to_owned(),
                    duration: 1.0,
                    params: Default::default(),
                })),
                ..ClipPatch::default()
            },
        },
    );
    apply(
        &mut session,
        Command::AddTextClip {
            above: true,
            track_id: None,
            start: 0.0,
            style: Some(TextStyle {
                content: "WWWW".to_owned(),
                ..TextStyle::default()
            }),
            duration: Some(1.0),
            offset_y: None,
        },
    );
    place(&mut session, &tone_file, 0.0);

    let (_, frames, sound) = render(&session, root, "timeline", 18);
    assert_eq!(frames.len(), 120, "four seconds at thirty frames a second");

    let white = |frame: &Frame| {
        frame
            .pixels()
            .chunks_exact(4)
            .filter(|pixel| pixel[..3].iter().all(|channel| *channel > 190))
            .count()
    };
    assert!(white(&frames[15]) > 40, "the title is not in the picture");
    assert!(white(&frames[45]) < 40, "the title outstays its clip");
    let corner = at(&frames[15], 0.05, 0.05);
    assert!(close(corner, RED), "the first clip reads {corner:?}");
    let (left, right) = (at(&frames[60], 0.2, 0.5), at(&frames[60], 0.8, 0.5));
    assert!(close(left, RED), "left of the wipe reads {left:?}");
    assert!(close(right, BLUE), "right of the wipe reads {right:?}");
    let last = at(&frames[105], 0.5, 0.5);
    assert!(close(last, BLUE), "the second clip reads {last:?}");

    let loudness =
        sound.iter().map(|sample| sample * sample).sum::<f32>() / sound.len().max(1) as f32;
    assert!(loudness > 0.01, "the export is silent: {loudness}");
}

/// The export's quality setting reaches the encoder: on a picture that is
/// hard to compress, a lower CRF makes a clearly bigger file. A phone's
/// encoder is steered by a bitrate worked out from the CRF, and one that
/// ignored it would write the same file for both.
#[test]
fn the_export_quality_reaches_the_encoder_here() {
    let scratch = tempfile::tempdir().expect("a scratch folder");
    let root = scratch.path();
    let noise = root.join("noise.mp4");
    let mut state = 0x2545_f491_u32;
    footage(&noise, 60, |_, frame| {
        for pixel in frame.pixels_mut().chunks_exact_mut(4) {
            state ^= state << 13;
            state ^= state >> 17;
            state ^= state << 5;
            let [r, g, b, _] = state.to_le_bytes();
            // Fine grain around grey: a coarse encode can throw it away
            // and a fine one has to pay for it. Full-range noise does
            // neither, a hardware encoder's quantiser stops too soon.
            pixel.copy_from_slice(&[112 + (r >> 3), 112 + (g >> 3), 112 + (b >> 3), 255]);
        }
    });
    let mut session = project(root, "Quality");
    place(&mut session, &noise, 0.0);
    let size = |name: &str, crf: u8| {
        let (file, frames, _) = render(&session, root, name, crf);
        assert_eq!(frames.len(), 60);
        std::fs::metadata(file).expect("the export is there").len()
    };
    let (fine, coarse) = (size("fine", 16), size("coarse", 34));
    assert!(
        fine * 2 > coarse * 3,
        "CRF 16 wrote {fine} bytes and CRF 34 wrote {coarse}"
    );
}
