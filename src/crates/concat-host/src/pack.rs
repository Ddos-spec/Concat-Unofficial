// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 CipCit contributors

//! The asset pack: sounds, stickers, looks, title styles and fonts that ship
//! beside the app rather than inside it.
//!
//! `scripts/assets/build_pack.py` writes it and `assets/cipcit-pack/` records
//! its licences. The app reads it from the first of these that holds a
//! `pack.json`: the folder `CIPCIT_PACK` names, `<data>/pack`, and
//! `cipcit-pack` beside the executable. With none, every shelf is as it was.

use std::path::{Component, Path, PathBuf};

use serde::Deserialize;

use crate::AppDirs;
use crate::sounds::{Catalogue, Listed};

/// The environment variable that names a pack folder.
pub const ENV: &str = "CIPCIT_PACK";

/// The pack's folder on this machine, when there is one.
pub fn locate(dirs: &AppDirs) -> Option<PathBuf> {
    let exe = std::env::current_exe().ok();
    let folder = exe.as_deref().and_then(Path::parent);
    let beside = folder.map(|folder| folder.join("cipcit-pack"));
    // A macOS bundle keeps data in Contents/Resources, not beside the program,
    // where a signature would treat it as code.
    let bundled = folder
        .and_then(Path::parent)
        .map(|contents| contents.join("Resources").join("cipcit-pack"));
    first_pack(
        std::env::var_os(ENV)
            .map(PathBuf::from)
            .into_iter()
            .chain([dirs.data.join("pack")])
            .chain(beside)
            .chain(bundled),
    )
}

/// The first of `candidates` that is a pack.
fn first_pack(candidates: impl IntoIterator<Item = PathBuf>) -> Option<PathBuf> {
    candidates
        .into_iter()
        .find(|folder| folder.join("pack.json").is_file())
}

/// The effect, filter and transition packages of the pack at `root`.
pub fn effects_dir(root: &Path) -> PathBuf {
    root.join("effects")
}

/// The title style presets of the pack at `root`.
pub fn text_presets_dir(root: &Path) -> PathBuf {
    root.join("text-presets")
}

/// The font files of the pack at `root`.
pub fn fonts_dir(root: &Path) -> PathBuf {
    root.join("fonts")
}

/// A path the pack's manifest names, kept inside `folder`: plain components
/// only, so nothing climbs out or names a root.
fn inside(folder: &Path, relative: &str) -> Option<PathBuf> {
    let path = Path::new(relative);
    let plain = !relative.is_empty()
        && !relative.contains(['\\', ':'])
        && path
            .components()
            .all(|part| matches!(part, Component::Normal(_)));
    plain.then(|| folder.join(path))
}

/// The pack's sounds, each pointing at its file on disk. Entries the shelf
/// would not offer, and entries whose file is missing, are left out.
pub fn sounds(root: &Path) -> Vec<Listed> {
    let folder = root.join("audio");
    let Ok(bytes) = std::fs::read(folder.join("manifest.json")) else {
        return Vec::new();
    };
    let catalogue = match Catalogue::parse(&bytes) {
        Ok(catalogue) => catalogue,
        Err(error) => {
            log::warn!("pack: {error}");
            return Vec::new();
        }
    };
    catalogue
        .sounds
        .into_iter()
        .filter_map(|mut sound| {
            let path = inside(&folder, &sound.file)?;
            path.is_file().then(|| {
                sound.local = Some(path);
                sound
            })
        })
        .collect()
}

/// One picture of the pack's sticker shelf.
#[derive(Clone, Debug, Default, PartialEq, Deserialize)]
pub struct Sticker {
    /// `[a-z0-9-]`, unique within the pack.
    pub id: String,
    /// What the card says.
    pub name: String,
    /// The shelf it sits on.
    pub category: String,
    /// Its SVG or PNG, relative to the pack's `stickers` folder.
    pub file: String,
    /// The SPDX name of its licence.
    #[serde(default)]
    pub license: String,
    /// Where it is on this disk; filled in by [`stickers`].
    #[serde(skip)]
    pub path: PathBuf,
}

#[derive(Deserialize)]
struct Stickers {
    #[serde(default)]
    stickers: Vec<Sticker>,
}

/// The pack's stickers that are on disk, in the manifest's order.
pub fn stickers(root: &Path) -> Vec<Sticker> {
    let folder = root.join("stickers");
    let Some(listed) = std::fs::read(folder.join("manifest.json"))
        .ok()
        .and_then(|bytes| serde_json::from_slice::<Stickers>(&bytes).ok())
    else {
        return Vec::new();
    };
    listed
        .stickers
        .into_iter()
        .filter_map(|mut sticker| {
            sticker.path = inside(&folder, &sticker.file)?;
            sticker.path.is_file().then_some(sticker)
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn scratch(name: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!("cipcit-pack-{name}-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        dir
    }

    #[test]
    fn only_a_folder_with_a_manifest_is_a_pack() {
        let empty = scratch("empty");
        let full = scratch("full");
        std::fs::write(full.join("pack.json"), b"{}").unwrap();
        assert_eq!(
            first_pack([empty.clone(), full.clone()]),
            Some(full.clone())
        );
        assert_eq!(first_pack([empty.clone()]), None);
        let _ = std::fs::remove_dir_all(&empty);
        let _ = std::fs::remove_dir_all(&full);
    }

    #[test]
    fn a_manifest_path_stays_inside_the_pack() {
        let folder = Path::new("pack");
        assert!(inside(folder, "a/b.svg").is_some());
        for bad in ["", "../x", "a/../../x", "/etc/x", "C:x", "a\\b"] {
            assert!(inside(folder, bad).is_none(), "{bad}");
        }
    }

    #[test]
    fn sounds_and_stickers_are_listed_only_when_their_files_exist() {
        let root = scratch("listed");
        std::fs::create_dir_all(root.join("audio")).unwrap();
        std::fs::create_dir_all(root.join("stickers/stars")).unwrap();
        let digest = "a".repeat(64);
        std::fs::write(
            root.join("audio/manifest.json"),
            format!(
                r#"{{"version":1,"sounds":[
                    {{"id":"here","name":"Here","file":"here.ogg","license":"CC0-1.0","sha256":"{digest}"}},
                    {{"id":"gone","name":"Gone","file":"gone.ogg","license":"CC0-1.0","sha256":"{digest}"}}
                ]}}"#
            ),
        )
        .unwrap();
        std::fs::write(root.join("audio/here.ogg"), b"ogg").unwrap();
        std::fs::write(
            root.join("stickers/manifest.json"),
            br#"{"version":1,"stickers":[
                {"id":"star","name":"Star","category":"Stars","file":"stars/star.svg"},
                {"id":"up","name":"Up","category":"Stars","file":"../up.svg"}
            ]}"#,
        )
        .unwrap();
        std::fs::write(root.join("stickers/stars/star.svg"), b"<svg/>").unwrap();

        let sounds = sounds(&root);
        assert_eq!(sounds.len(), 1);
        assert_eq!(sounds[0].local, Some(root.join("audio/here.ogg")));
        let stickers = stickers(&root);
        assert_eq!(stickers.len(), 1);
        assert_eq!(stickers[0].path, root.join("stickers/stars/star.svg"));
        let _ = std::fs::remove_dir_all(&root);
    }
}
