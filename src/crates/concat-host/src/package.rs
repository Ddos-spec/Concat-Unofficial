// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah and Concat contributors

//! A project as one file, to take to another device.
//!
//! The file is a tar archive: the document as `concat.json`, and under
//! `media/` every file the project uses, which the document names by paths
//! relative to the archive. It is not compressed, since video, sound and
//! pictures already are.

use std::collections::HashMap;
use std::fs::File;
use std::io::{BufReader, BufWriter, Write};
use std::path::{Component, Path, PathBuf};

use concat_project::{DocumentSettings, Project};
use serde_json::Value;

use crate::projects;

/// The extension a project file is saved under.
pub const EXTENSION: &str = "cipcit";

const MANIFEST: &str = "concat.json";
const FILES: &str = "media";

/// The archive of `project` and its files, written to `part`.
fn write(mut project: Project, settings: &DocumentSettings, part: &Path) -> Result<(), String> {
    let failed = |error: std::io::Error| format!("could not write the project file: {error}");
    let file = File::create(part).map_err(failed)?;
    let mut archive = tar::Builder::new(BufWriter::new(file));
    // A file two items share goes in once.
    let mut packed: HashMap<String, String> = HashMap::new();
    let mut pack =
        |archive: &mut tar::Builder<BufWriter<File>>, source: &str| -> Result<String, String> {
            if let Some(name) = packed.get(source) {
                return Ok(name.clone());
            }
            let base = Path::new(source)
                .file_name()
                .and_then(|name| name.to_str())
                .map(projects::folder_name)
                .unwrap_or_else(|| "file".to_owned());
            let name = format!("{FILES}/{}-{base}", packed.len());
            archive
                .append_path_with_name(source, &name)
                .map_err(|error| format!("could not pack {source}: {error}"))?;
            packed.insert(source.to_owned(), name.clone());
            Ok(name)
        };
    for item in &mut project.media {
        // A template's empty slot has no file to carry.
        if !item.path.is_empty() {
            item.path = pack(&mut archive, &item.path)?;
        }
    }
    for font in &mut project.fonts {
        if !font.path.is_empty() {
            font.path = pack(&mut archive, &font.path)?;
        }
    }

    let encoded = serde_json::to_vec_pretty(&concat_project::to_document(settings, &project))
        .map_err(|error| format!("could not encode the project: {error}"))?;
    let mut header = tar::Header::new_gnu();
    header.set_size(encoded.len() as u64);
    header.set_mode(0o644);
    archive
        .append_data(&mut header, MANIFEST, encoded.as_slice())
        .map_err(failed)?;
    archive
        .into_inner()
        .and_then(|mut writer| writer.flush())
        .map_err(failed)
}

/// Writes `document`, with every file it uses, to `destination`. A file the
/// project names that is not there fails the export: a project that arrives
/// without its footage has not been moved.
pub fn export(
    document: &Value,
    settings: &DocumentSettings,
    destination: &Path,
) -> Result<(), String> {
    let Some(project) = concat_project::from_document(document) else {
        return Err("the open project is not a document this build can read".to_owned());
    };
    if let Some(parent) = destination.parent() {
        std::fs::create_dir_all(parent)
            .map_err(|error| format!("could not create {}: {error}", parent.display()))?;
    }
    let mut part = destination.as_os_str().to_owned();
    part.push(".part");
    let part = PathBuf::from(part);

    let written = write(project, settings, &part).and_then(|()| {
        std::fs::rename(&part, destination)
            .map_err(|error| format!("could not write the project file: {error}"))
    });
    if written.is_err() {
        let _ = std::fs::remove_file(&part);
    }
    written
}

/// Where an archive entry goes under `root`: the manifest, or a file
/// directly inside `media/`. Anything else, `..` and absolute paths
/// included, is not part of a project file and is left out.
fn target(root: &Path, entry: &Path) -> Option<PathBuf> {
    let parts: Vec<Component> = entry.components().collect();
    match parts.as_slice() {
        [Component::Normal(name)] if *name == MANIFEST => Some(root.join(MANIFEST)),
        [Component::Normal(folder), Component::Normal(name)] if *folder == FILES => {
            Some(root.join(FILES).join(name))
        }
        _ => None,
    }
}

/// `location/name`, or `name 2`, `name 3`... until nothing is there.
fn free_folder(location: &Path, name: &str) -> PathBuf {
    let name = projects::folder_name(name);
    let mut folder = location.join(&name);
    let mut number = 2;
    while folder.exists() {
        folder = location.join(format!("{name} {number}"));
        number += 1;
    }
    folder
}

fn unpack(package: &Path, root: &Path) -> Result<(), String> {
    let failed = |error: std::io::Error| format!("could not read {}: {error}", package.display());
    let file = File::open(package).map_err(failed)?;
    let mut archive = tar::Archive::new(BufReader::new(file));
    std::fs::create_dir_all(root.join(FILES))
        .map_err(|error| format!("could not create {}: {error}", root.display()))?;
    for entry in archive.entries().map_err(failed)? {
        let mut entry = entry.map_err(failed)?;
        // Plain files only: a link could point anywhere on this machine.
        if !entry.header().entry_type().is_file() {
            continue;
        }
        let Some(to) = target(root, &entry.path().map_err(failed)?) else {
            continue;
        };
        entry.unpack(&to).map_err(failed)?;
    }
    Ok(())
}

/// Unpacks `package` into `aside` and, when it is a project, moves it to a
/// folder of its own name under `location`.
fn settle(
    package: &Path,
    aside: &Path,
    location: &Path,
    stem: &str,
) -> Result<projects::ProjectInfo, String> {
    unpack(package, aside)?;
    let not_one = || format!("{} is not a CipCit project file", package.display());
    let bytes = std::fs::read(aside.join(MANIFEST)).map_err(|_| not_one())?;
    let mut document: Value = serde_json::from_slice(&bytes).map_err(|_| not_one())?;
    concat_project::from_document(&document).ok_or_else(not_one)?;

    let name = document
        .get("name")
        .and_then(Value::as_str)
        .filter(|name| !name.trim().is_empty())
        .unwrap_or(stem)
        .to_owned();
    let root = free_folder(location, &name);
    std::fs::rename(aside, &root)
        .map_err(|error| format!("could not create {}: {error}", root.display()))?;
    // The document's paths become this folder's. One that names
    // anywhere else is from no file of ours, and is pointed inside,
    // where it reads as missing.
    for section in ["media", "fonts"] {
        let Some(items) = document.get_mut(section).and_then(Value::as_array_mut) else {
            continue;
        };
        for item in items {
            let Some(path) = item.get("path").and_then(Value::as_str) else {
                continue;
            };
            if path.is_empty() {
                continue;
            }
            let file = path.rsplit(['/', '\\']).next().unwrap_or(path);
            let inside = root.join(FILES).join(projects::folder_name(file));
            item["path"] = Value::String(inside.to_string_lossy().into_owned());
        }
    }
    let root = root.to_string_lossy().into_owned();
    projects::save(&root, &document)?;
    projects::open(&root)
}

/// Unpacks the project file at `package` into a new project folder under
/// `location`, ready to open.
pub fn import(package: &Path, location: &str) -> Result<projects::ProjectInfo, String> {
    let location = Path::new(location);
    std::fs::create_dir_all(location)
        .map_err(|error| format!("could not create {}: {error}", location.display()))?;
    // Unpacked aside first: a file that is not a project leaves no folder.
    let stem = package
        .file_stem()
        .map(|stem| stem.to_string_lossy().into_owned())
        .unwrap_or_else(|| "Project".to_owned());
    let aside = free_folder(location, &format!("{stem}.importing"));
    let moved = settle(package, &aside, location, &stem);
    if moved.is_err() {
        let _ = std::fs::remove_dir_all(&aside);
    }
    moved
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    fn settings() -> DocumentSettings {
        DocumentSettings {
            name: "Trip".to_owned(),
            width: 1920,
            height: 1080,
            rate_num: 30,
            rate_den: 1,
            canvas: [0, 0, 0, 255],
        }
    }

    fn document(media: &Path) -> Value {
        json!({
            "concat": "0.1.0", "version": 1, "name": "Trip",
            "video": { "width": 1920, "height": 1080, "rateNum": 30, "rateDen": 1 },
            "media": [
                { "id": "m1", "path": media.to_string_lossy(), "name": "clip.mp4",
                  "duration": 4.0, "kind": "video", "hasAudio": true }
            ],
            "tracks": [{ "id": "T1", "name": "Track 1", "visible": true, "muted": false }],
            "clips": []
        })
    }

    #[test]
    fn a_project_file_carries_the_project_and_its_footage() {
        let scratch = tempfile::tempdir().expect("scratch");
        let footage = scratch.path().join("clip.mp4");
        std::fs::write(&footage, b"not really a film").expect("writes");
        let file = scratch.path().join("out").join("Trip.cipcit");
        export(&document(&footage), &settings(), &file).expect("exports");
        // The original is not needed any more.
        std::fs::remove_file(&footage).expect("removes");

        let location = scratch.path().join("projects");
        let location = location.to_string_lossy().into_owned();
        let project = import(&file, &location).expect("imports");
        assert_eq!(project.name, "Trip");
        let document = projects::read_document(&project.path)
            .expect("reads")
            .expect("there");
        let path = document["media"][0]["path"].as_str().expect("path");
        assert!(Path::new(path).starts_with(&project.path));
        assert_eq!(std::fs::read(path).expect("footage"), b"not really a film");

        // A second import is a second project, not an overwrite.
        let again = import(&file, &location).expect("imports again");
        assert_ne!(again.path, project.path);
    }

    #[test]
    fn missing_footage_fails_and_leaves_nothing() {
        let scratch = tempfile::tempdir().expect("scratch");
        let file = scratch.path().join("Trip.cipcit");
        let missing = scratch.path().join("gone.mp4");
        assert!(export(&document(&missing), &settings(), &file).is_err());
        assert!(!file.exists());
    }

    #[test]
    fn a_file_that_is_no_project_is_refused() {
        let scratch = tempfile::tempdir().expect("scratch");
        let file = scratch.path().join("noise.cipcit");
        std::fs::write(&file, b"noise").expect("writes");
        let location = scratch.path().join("projects");
        assert!(import(&file, &location.to_string_lossy()).is_err());
        assert_eq!(std::fs::read_dir(&location).expect("reads").count(), 0);
    }

    #[test]
    fn entries_cannot_leave_the_project() {
        let root = Path::new("root");
        assert!(target(root, Path::new("concat.json")).is_some());
        assert!(target(root, Path::new("media/a.mp4")).is_some());
        for bad in ["../x", "media/../x", "/etc/passwd", "other/a", "media/a/b"] {
            assert!(target(root, Path::new(bad)).is_none(), "{bad}");
        }
    }
}
