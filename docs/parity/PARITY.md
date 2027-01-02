# CapCut parity inventory

Audited at `cipcit` / commit `65938a25`. Another session was editing the working tree (a CipCit rename) while this ran; those uncommitted changes are not scored. Data: [inventory.json](inventory.json). Scores: `python docs/parity/score.py --areas`.

## Rescored 2027-01-02

Statuses below the baseline tables were updated in [inventory.json](inventory.json) from the code and the cipcit-verify runs; the tables and gap list further down still describe the `65938a25` audit.

| Platform | All 140 | Priority 1 | Proven by a run (verified) |
|---|---|---|---|
| Desktop | 89.8% | 98.2% | 78.8% |
| Android | 90.0% | 91.8% | 85.4% |
| iOS | 85.1% | 97.8% | 65.0% |

"Blocked" features (server-side or licensed) are left out of these percentages: 87.9% / 88.1% / 83.3% when counted as missing. A feature connected in code and built in CI, but not exercised on screen, counts as "wired" (0.7), not "verified". The latest proof is cipcit-verify run 53266508921. Android: the emulator walk passed 182 of 182 checks, and 322 of 324 unit tests (two text-editor tests failed on the simulated window size). Desktop: `cipcit --exercise` pressed the app's own actions on Linux, 90 passed, 0 failed, 1 skipped (no sound device). iOS: the same script on the Simulator passed 91 of 92; the SRT export check looked in the wrong folder, so that job is marked failed and `cc-srt` is not counted on iOS. The script calls the callbacks the buttons call and checks the project, the picture or the exported file; nothing is clicked or tapped, so it does not prove a button is reachable.

## Baseline scores (65938a25)

verified = 1, wired = 0.7, partial = 0.35, missing = 0. 140 entries; 8 are blocked and left out of "score".

| Platform | All features | With blocked as 0 | Priority 1 only | Verified / wired / partial / missing |
|---|---|---|---|---|
| Desktop | **65.5%** | 61.7% | 75.4% | 64 / 23 / 18 / 27 |
| Android (`android-native`) | **25.5%** | 24.1% | 39.7% | 19 / 8 / 26 / 79 |
| iOS (Slint phone shell) | **45.9% on paper, nothing proven to run** | 43.2% | 54.4% | 0 / 81 / 11 / 40 |

**iOS does not compile at `65938a25`.** `panes/export.rs` called `dirs::video_dir()` behind the runtime macro `cfg!(target_os = "windows")`, while `dirs` is a desktop-only dependency. All four jobs of "Build for phones" (run 47423551713) failed with this error, and later commits only touch README files. A fix (`windows_videos()` behind `#[cfg]`) is now in the working tree, uncommitted and unbuilt. Until an iOS build passes, treat every iOS status as source-reading only.

## What the statuses rest on

- **Verified** means a test or CI step that passed on this commit exercises the feature. Most are engine-level tests, not clicks in the UI. The only UI-driven proofs are the desktop clip-menu actions (split by scenes, karaoke, match colour, follow point) and a few screenshot checks.
- **Desktop and Android** tests passed in the "Verify desktop" workflow, which also runs the `android-native` job. The separate `CI` workflow is red on this commit (`cargo fmt`, `clippy`, locale check, one Windows network test).
- **Wired** means I read the control and its handler in source. I ran nothing on a device or desktop.
- **CapCut side:** the desktop 9.6.0 screenshots plus two video transcripts (`9645qxmMQ94` desktop, `Xsh4S8SuZV0` mobile). `en_strings.json` was not mined feature by feature, so CapCut features may be missing from the list.
- The percentages are unweighted counts. Priority and the way features are split are my judgement.

## Asset libraries

| Category | CapCut (observed) | Desktop | Android | iOS |
|---|---|---|---|---|
| Music | large categorised online catalogue | **0** | 0 | 0 |
| Sound effects | many categories | **0** | 3 synthetic beeps | 0 |
| Stickers | dozens of categories | 7 shapes | 6 vector stickers | 0 reachable |
| Text styles / templates | many categories | 32 static | 1 | 32 static |
| Fonts | thousands (mobile video) | 38 families + system + import | 0 selectable | 38 + import |
| Video effects | hundreds | 33 packages (several are colour tools) | 5 + mono | 33 |
| Body effects | own tab | 8 | 0 | 8 |
| Transitions | hundreds | 22 | 1 (cross-dissolve) | 22 |
| Filters | hundreds to thousands | 58 | 7 | 58 |
| Audio effects | voice changer | 26 | 0 | 26 |
| Templates | very large marketplace | 3 built-in + own | public capcut.com feed (cut timing only) | 0 |

CapCut sizes are what the screenshots and videos show, not an exact count. Desktop and iOS have no music or SFX because the manifest the app downloads (`github.com/concatapp/assets`, `audio/manifest.json`) returned HTTP 404.

## Top 40 gaps, biggest "feels like CapCut" wins first

Path prefixes: `AK` = `android-native/app/src/main/java/org/standalones/concat/spike`, `AE` = `android-native/app/src/main/java/uniffi/concat_mobile`, `C` = `src/crates/concat`. Size is a rough relative estimate (S / M / L).

| # | Gap | Platforms | Size | Files to change |
|---|---|---|---|---|
| 1 | Commit the pending iOS compile fix and prove it with an iOS build and simulator smoke | iOS | S | `C/src/panes/export.rs` (fix already in working tree), `.github/workflows/mobile.yml` |
| 2 | Pinch-zoom the timeline (scale is fixed at 48 dp/s) | Android | M | `AK/ui/EditorScreen.kt`, `AK/TimelineClipStrip.kt` |
| 3 | Drag clip edges to trim, replacing the ±0.25 s buttons | Android | M | `AK/TimelineClipStrip.kt`, `AK/EditorSubPanels.kt`, `AE/EditOps.kt` |
| 4 | Long-press to drag and reorder clips (`moveClip` has no UI caller) | Android | M | `AK/TimelineClipStrip.kt`, `AK/ui/EditorScreen.kt`, `AE/concat_mobile.kt`, `AE/EditOps.kt` |
| 5 | Drag, pinch and rotate text, stickers and video on the preview | Android | L | `AK/ui/EditorScreen.kt`, `AE/EditOps.kt`, `AE/SoftwareText.kt`, `AE/HardwareExporter.kt`, `AE/TimelineExporter.kt` |
| 6 | Ship a CC0 music and SFX library with categories | All | M | publish `audio/manifest.json` (see `docs/AUDIO_LIBRARY.md`), `src/crates/concat-host/src/models.rs`, `C/src/panes/sounds.rs`, `AE/ConcatStudio.kt`, `AK/EditorSubPanels.kt` |
| 7 | Clip In / Out / Combo animations with duration (desktop removed them) | Desktop, iOS; Android partial | L | `src/crates/concat-project/src/{model.rs,editor.rs,commands/clips.rs}`, `src/crates/concat-export/src/flatten.rs`, `C/ui/inspector/clip-inspector.slint`, `C/ui/phone/editor.slint`, `AE/ClipAnimation.kt` |
| 8 | Text In / Out / Loop animations: 12 presets are written but never called | All | M | `src/crates/concat-text/src/kinetic.rs`, `src/crates/concat-export/src/flatten.rs`, `C/ui/inspector/text-panel.slint`, `AE/SoftwareText.kt`, `AE/HardwareExporter.kt`, `AK/EditorSubPanels.kt` |
| 9 | Replace clip, keeping trim length, effects and keyframes | All | S–M | `C/src/studio.rs` (use `ReplaceClipMedia` from the clip menu), `AE/EditOps.kt`, `AK/ui/EditorScreen.kt` |
| 10 | Import several videos and photos at once; photos on the timeline | Android | M | `AK/ui/AppRoot.kt`, `AE/concat_mobile.kt`, `AE/HardwareExporter.kt`, `AE/TimelineExporter.kt` |
| 11 | Real text editor: font, size, stroke, shadow, background, colour picker | Android | L | `AK/EditorSubPanels.kt`, `AE/SoftwareText.kt`, `AE/EditOps.kt`, font files under `android-native/app/src/main/assets` |
| 12 | Thumbnail cards for filters, effects and transitions, plus filter intensity | Android | M | `AK/EditorSubPanels.kt`, `AK/ClipTransitionPanel.kt`, `AE/HardwareExporter.kt` |
| 13 | More transitions, live in preview, with a button on every cut | Android | L | `AK/ClipTransitionPanel.kt`, `AK/ui/EditorScreen.kt`, `AE/GlShaderEffects.kt`, `AE/VideoPreviewPlayer.kt`, `AE/TimelineExporter.kt` |
| 14 | Overlay / picture-in-picture tracks | Android (and a phone "Add overlay" button on iOS) | L | `AK/ui/EditorScreen.kt`, `AE/EditOps.kt`, `AE/HardwareExporter.kt`, `AE/TimelineExporter.kt`, `C/ui/phone/editor.slint` |
| 15 | Keep hardware export when a timeline has transitions, speed, fades or animation | Android | L | `AE/HardwareExporter.kt` (`supports()`), `AE/TimelineExporter.kt` |
| 16 | Export progress percentage and cancel | Android | S | `AK/ui/ExportSheet.kt`, `AK/ui/AppRoot.kt`, `AE/concat_mobile.kt` |
| 17 | Effects as timeline layers with strength and speed | Android | L | `AK/EditorSubPanels.kt`, `AE/EditOps.kt`, `AE/GlShaderEffects.kt`, `AK/ui/EditorScreen.kt` |
| 18 | Full Adjust panel (exposure, temperature, sharpen, highlights, shadows, vignette) | Android | M | `AK/EditorSubPanels.kt`, `AE/EditOps.kt`, `AE/GlShaderEffects.kt`, `AE/HardwareExporter.kt` |
| 19 | Sticker library with search, and a sticker sheet on the phone | All | L | `C/ui/workspace/media-pane.slint`, `C/ui/phone/editor.slint`, `src/crates/concat-project/src/model.rs`, `AE/StickerAssets.kt` |
| 20 | Caption style templates applied to all captions | All | M | `C/ui/dialogs/captions.slint`, `C/src/panes/captions.rs`, `C/text-presets`, `AK/LocalCaptionPanel.kt`, `AE/SoftwareText.kt` |
| 21 | Edit video from the transcript; remove fillers and pauses | All | L | `src/crates/concat-speech/src/silence.rs`, `C/src/panes/captions.rs`, `C/ui/dialogs/captions.slint` |
| 22 | Keyframes on position, scale, rotation and opacity | Android | L | `AK/ui/EditorScreen.kt`, `AE/EditOps.kt`, `AE/HardwareExporter.kt`, `AE/TimelineExporter.kt` |
| 23 | Edit audio bars: move, trim, split | Android | M | `AK/ui/EditorScreen.kt`, `AE/EditOps.kt` (`trimAudio` exists, no UI) |
| 24 | Several saved projects with a drafts list | Android | M | `AK/ProjectDraftStore.kt`, `AK/ui/HomeScreen.kt`, `AK/ui/AppRoot.kt` |
| 25 | Template gallery with real, licensed or own templates, on phone too | All | L | `src/crates/concat-effects/src/templates_capcut.rs`, `C/src/studio.rs`, `C/ui/phone/editor.slint`, `AK/CapCutFeed.kt` (replace the capcut.com scrape: third-party content) |
| 26 | Canvas background: blur, colour, image | Android | M | `AK/EditorSubPanels.kt`, `AE/EditOps.kt`, both exporters |
| 27 | Crop and free position / scale | Android | M | `AK/EditorSubPanels.kt`, `AE/EditOps.kt`, both exporters |
| 28 | Apply transition to all; copy/paste attributes; save grade preset; apply to all | All | M | `C/src/studio.rs`, `src/crates/concat-project/src/commands/properties.rs`, `C/ui/inspector/clip-inspector.slint`, `AK/EditorSubPanels.kt` |
| 29 | Connect the teleprompter screen, which nothing opens | Android | S | `AK/ui/HomeScreen.kt`, `AK/ui/AppRoot.kt` |
| 30 | Mask shapes with handles, chroma key and blend modes | Android | M | `AK/EditorSubPanels.kt`, `AE/GlShaderEffects.kt`, `AE/EditOps.kt` |
| 31 | Custom speed-curve editor; freeze frame that inserts a still | Android | M | `AK/EditorSubPanels.kt`, `AE/EditOps.kt` |
| 32 | Many more effects, filters and transitions | All | L | `src/crates/concat-effects/packages/*`, `C/cards/*`, `AE/GlShaderEffects.kt` |
| 33 | More bundled OFL fonts and a font picker | All | M | `src/crates/concat-text/fonts`, `C/ui/inspector/font-picker.slint`, `AK/EditorSubPanels.kt` |
| 34 | Auto adjust / colour correction | All | M | `src/crates/concat-vision/src/colormatch.rs`, `C/src/studio.rs`, `C/ui/inspector/clip-inspector.slint`, `AE/EditOps.kt` |
| 35 | Face retouch beyond skin smoothing | All | L | `src/crates/concat-effects/packages/concat.face-retouch`, `src/crates/concat-vision`, `AE/GlShaderEffects.kt` |
| 36 | Karaoke highlight and SRT import/export | Android | M | `AK/LocalCaptionPanel.kt`, `AE/SoftwareText.kt`, `AE/concat_mobile.kt` |
| 37 | Bilingual / translated captions (translation logic has no UI) | All | M | `C/src/panes/captions.rs`, `AK/ai/AiInferenceRouter.kt`, `AK/LocalCaptionPanel.kt` |
| 38 | Remove background, stabilize and auto reframe | Android | L | new code under `AE/`, `AK/EditorSubPanels.kt` (desktop logic in `src/crates/concat-vision` is the reference) |
| 39 | Velocity effects: speed ramps generated from beats | All | M | `src/crates/concat-host/src/analyse.rs`, `C/src/speed_ramp.rs`, `AE/EditOps.kt` |
| 40 | Manual markers, deactivate clip, safe-zone guides | Desktop, iOS | S–M | `src/crates/concat-project/src/commands/clips.rs`, `C/ui/timeline/lanes.slint`, `C/ui/workspace/preview-pane.slint` |

## Server features run on the device (decided 2026-12-30)

What CapCut does on its servers, CipCit does on the user's own device, or not at all. AI image generation, AI video, avatars, dubbing and moving projects between devices are counted as missing work, not as blocked. Weak machines will not run the generation models. With these counted, "score" is: desktop 67.7%, Android 35.8%, iOS 47.5%.

## Blocked (licensed content or a rights database)

Commercial chart music; CapCut's creator templates and premium assets; music copyright check. CipCit carries its own and openly licensed assets instead, and takes the user's own files.

