// SPDX-License-Identifier: AGPL-3.0-or-later

//! Local bridge for scanning installed CapCut Desktop assets and draft projects
//! without bundling proprietary ByteDance media in the repository.

use std::path::{Path, PathBuf};

use serde_json::Value;

use crate::{projects, templates};

/// Official CapCut Desktop download page offered when no local installation exists.
pub const CAPCUT_DESKTOP_DOWNLOAD_URL: &str = "https://www.capcut.com/tools/desktop-video-editor";

/// Summary of one CapCut Desktop local draft project usable as a template source.
#[derive(Clone, Debug, PartialEq)]
pub struct CapCutDraftSummary {
    /// Human-readable draft title.
    pub name: String,
    /// Draft folder path on disk.
    pub dir: PathBuf,
    /// Output width from draft canvas config (defaults to 1080).
    pub width: u32,
    /// Output height from draft canvas config (defaults to 1920).
    pub height: u32,
    /// Output frame rate (defaults to 30.0).
    pub fps: f64,
    /// Optional poster image inside the draft folder.
    pub poster: Option<PathBuf>,
}

/// Discovered local CapCut Desktop drafts and reusable media assets.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct CapCutInventory {
    /// Root `User Data` directory on this machine.
    pub root: PathBuf,
    /// Draft folders found under `Projects/com.lveditor.draft`.
    pub drafts: Vec<CapCutDraftSummary>,
    /// Local audio/SFX files (`.wav`, `.mp3`, `.m4a`, `.aac`, `.ogg`).
    pub audio_files: Vec<PathBuf>,
    /// Local 3D LUT files (`.cube`, `.3dl`).
    pub lut_files: Vec<PathBuf>,
    /// Local font files (`.ttf`, `.otf`).
    pub font_files: Vec<PathBuf>,
    /// Count of local shader resources (`.frag`, `.vert`, `.xshader`).
    pub shader_count: usize,
}

/// Returns the local CapCut Desktop `User Data` folder if installed on this machine.
pub fn detect_user_data_dir() -> Option<PathBuf> {
    if let Ok(override_dir) = std::env::var("CONCAT_CAPCUT_DIR") {
        let p = PathBuf::from(override_dir);
        if p.is_dir() {
            return Some(p);
        }
    }
    #[cfg(windows)]
    {
        if let Ok(local_app_data) = std::env::var("LOCALAPPDATA") {
            let p = PathBuf::from(local_app_data)
                .join("CapCut")
                .join("User Data");
            if p.is_dir() {
                return Some(p);
            }
        }
    }
    #[cfg(target_os = "macos")]
    {
        if let Ok(home) = std::env::var("HOME") {
            let p = PathBuf::from(home)
                .join("Movies")
                .join("CapCut")
                .join("User Data");
            if p.is_dir() {
                return Some(p);
            }
        }
    }
    None
}

/// Scans a CapCut `User Data` directory cleanly with bounded depth and file caps.
pub fn scan_capcut_root(root: &Path) -> CapCutInventory {
    let mut inv = CapCutInventory {
        root: root.to_path_buf(),
        ..CapCutInventory::default()
    };

    let draft_parent = root.join("Projects").join("com.lveditor.draft");
    if let Ok(entries) = std::fs::read_dir(&draft_parent) {
        for entry in entries.flatten().take(100) {
            let dir = entry.path();
            if !dir.is_dir() {
                continue;
            }
            if let Some(summary) = read_draft_summary(&dir) {
                inv.drafts.push(summary);
            }
        }
        inv.drafts
            .sort_by(|a, b| a.name.to_lowercase().cmp(&b.name.to_lowercase()));
    }

    for sub in ["Resources", "Presets", "Download"] {
        let dir = root.join(sub);
        if dir.is_dir() {
            collect_assets(&dir, 0, &mut inv);
        }
    }

    inv
}

fn read_draft_summary(dir: &Path) -> Option<CapCutDraftSummary> {
    let content_path = ["draft_content.json", "draft_info.json"]
        .into_iter()
        .map(|name| dir.join(name))
        .find(|p| p.is_file())?;

    let bytes = std::fs::read(&content_path).ok()?;
    let doc: Value = serde_json::from_slice(&bytes).ok()?;
    let width = doc
        .get("canvas_config")
        .and_then(|c| c.get("width"))
        .and_then(Value::as_u64)
        .and_then(|v| u32::try_from(v).ok())
        .filter(|v| *v > 0)
        .unwrap_or(1080);
    let height = doc
        .get("canvas_config")
        .and_then(|c| c.get("height"))
        .and_then(Value::as_u64)
        .and_then(|v| u32::try_from(v).ok())
        .filter(|v| *v > 0)
        .unwrap_or(1920);
    let fps = doc
        .get("fps")
        .and_then(Value::as_f64)
        .filter(|v| *v > 0.0 && *v <= 240.0)
        .unwrap_or(30.0);

    let meta_name = std::fs::read(dir.join("draft_meta_info.json"))
        .ok()
        .and_then(|b| serde_json::from_slice::<Value>(&b).ok())
        .and_then(|m| {
            m.get("draft_name")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(str::to_owned)
        });
    let name = meta_name.unwrap_or_else(|| {
        dir.file_name()
            .and_then(|n| n.to_str())
            .unwrap_or("CapCut Draft")
            .to_owned()
    });
    let poster = ["draft_cover.jpg", "cover.jpg", "draft_cover.png"]
        .into_iter()
        .map(|n| dir.join(n))
        .find(|p| p.is_file());

    Some(CapCutDraftSummary {
        name,
        dir: dir.to_path_buf(),
        width,
        height,
        fps,
        poster,
    })
}

fn collect_assets(dir: &Path, depth: usize, inv: &mut CapCutInventory) {
    const MAX_DEPTH: usize = 5;
    const MAX_PER_KIND: usize = 500;
    if depth > MAX_DEPTH {
        return;
    }
    let Ok(entries) = std::fs::read_dir(dir) else {
        return;
    };
    for entry in entries.flatten().take(400) {
        let path = entry.path();
        if path.is_dir() {
            collect_assets(&path, depth + 1, inv);
            continue;
        }
        let Some(ext) = path.extension().and_then(|e| e.to_str()) else {
            continue;
        };
        let lower = ext.to_ascii_lowercase();
        match lower.as_str() {
            "wav" | "mp3" | "m4a" | "aac" | "ogg" if inv.audio_files.len() < MAX_PER_KIND => {
                inv.audio_files.push(path);
            }
            "cube" | "3dl" if inv.lut_files.len() < MAX_PER_KIND => {
                inv.lut_files.push(path);
            }
            "ttf" | "otf" if inv.font_files.len() < MAX_PER_KIND => {
                inv.font_files.push(path);
            }
            "frag" | "vert" | "xshader" => {
                inv.shader_count += 1;
            }
            _ => {}
        }
    }
}

/// Converts a local CapCut Desktop draft into a Concat template manifest inside `config_dir/templates/`.
pub fn import_draft_as_template(
    draft_dir: &Path,
    config_dir: &Path,
) -> Result<templates::TemplateInfo, String> {
    let summary = read_draft_summary(draft_dir).ok_or_else(|| {
        format!(
            "No readable CapCut draft manifest in {}",
            draft_dir.display()
        )
    })?;
    let slug = projects::folder_name(&summary.name);
    let folder = if slug.is_empty() {
        "capcut-draft".to_owned()
    } else {
        format!("capcut-{slug}")
    };
    let target = templates::templates_dir(config_dir).join(folder);
    std::fs::create_dir_all(&target)
        .map_err(|e| format!("could not create template folder {}: {e}", target.display()))?;

    let manifest = serde_json::json!({
        "name": summary.name,
        "video": {
            "width": summary.width,
            "height": summary.height,
            "rateNum": summary.fps.round() as u32,
            "rateDen": 1
        },
        "source": "capcut-desktop-bridge",
        "slots": 1
    });
    let manifest_bytes = serde_json::to_vec_pretty(&manifest)
        .map_err(|e| format!("failed to serialize template manifest: {e}"))?;
    std::fs::write(target.join("concat-template.json"), manifest_bytes)
        .map_err(|e| format!("failed to write template manifest: {e}"))?;

    if let Some(poster) = summary
        .poster
        .filter(|p| p.extension().and_then(|e| e.to_str()) == Some("jpg"))
    {
        let _ = std::fs::copy(poster, target.join("poster.jpg"));
    }

    Ok(templates::TemplateInfo {
        path: target.to_string_lossy().into_owned(),
        name: summary.name,
        width: summary.width,
        height: summary.height,
        rate_num: summary.fps.round() as i64,
        rate_den: 1,
        slots: Vec::new(),
        has_poster: target.join("poster.jpg").is_file(),
    })
}

/// Cached once-per-process inventory of an installed CapCut Desktop instance.
pub fn cached_inventory() -> Option<&'static CapCutInventory> {
    static CACHE: std::sync::OnceLock<Option<CapCutInventory>> = std::sync::OnceLock::new();
    CACHE
        .get_or_init(|| detect_user_data_dir().map(|dir| scan_capcut_root(&dir)))
        .as_ref()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn scan_capcut_root_reads_drafts_audio_luts_and_fonts() {
        let root = std::env::temp_dir().join(format!("concat-cc-bridge-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&root);
        let draft = root
            .join("Projects")
            .join("com.lveditor.draft")
            .join("MyVlog");
        std::fs::create_dir_all(&draft).unwrap();
        std::fs::write(
            draft.join("draft_content.json"),
            r#"{"canvas_config":{"width":1080,"height":1920},"fps":60.0}"#,
        )
        .unwrap();
        std::fs::write(
            draft.join("draft_meta_info.json"),
            r#"{"draft_name":"Summer Vlog"}"#,
        )
        .unwrap();

        let res = root.join("Resources");
        std::fs::create_dir_all(&res).unwrap();
        std::fs::write(res.join("whoosh.wav"), b"RIFF").unwrap();
        std::fs::write(res.join("cine.cube"), b"LUT_3D_SIZE 17").unwrap();
        std::fs::write(res.join("display.ttf"), b"font").unwrap();
        std::fs::write(res.join("glow.frag"), b"void main(){}").unwrap();

        let inv = scan_capcut_root(&root);
        assert_eq!(inv.drafts.len(), 1);
        assert_eq!(inv.drafts[0].name, "Summer Vlog");
        assert_eq!(inv.drafts[0].width, 1080);
        assert_eq!(inv.drafts[0].height, 1920);
        assert_eq!(inv.audio_files.len(), 1);
        assert_eq!(inv.lut_files.len(), 1);
        assert_eq!(inv.font_files.len(), 1);
        assert_eq!(inv.shader_count, 1);

        let cfg = root.join("cfg");
        let imported = import_draft_as_template(&draft, &cfg).unwrap();
        assert_eq!(imported.name, "Summer Vlog");
        assert_eq!(imported.rate_num, 60);
        assert!(
            std::path::Path::new(&imported.path)
                .join("concat-template.json")
                .is_file()
        );

        let _ = std::fs::remove_dir_all(&root);
    }
}
