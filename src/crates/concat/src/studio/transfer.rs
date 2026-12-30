// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah and Concat contributors

//! The open project written out as one file, to take to another device.
//! Reading one back is the launch screen's; see `panes/start.rs`.

use std::path::PathBuf;

use concat_host::{package, projects};

use super::*;

/// `name.cipcit` in `folder`, or `name (2).cipcit`... where one is there: a
/// phone asks nothing before writing, so it overwrites nothing either.
fn unused(folder: &std::path::Path, name: &str) -> PathBuf {
    let mut file = folder.join(format!("{name}.{}", package::EXTENSION));
    let mut number = 2;
    while file.exists() {
        file = folder.join(format!("{name} ({number}).{}", package::EXTENSION));
        number += 1;
    }
    file
}

impl Studio {
    /// Writes the open project and every file it uses to one file: asked
    /// where on a desk, into the app's Exports on a phone.
    pub fn export_project_file(&mut self) {
        self.flush_commit();
        let Some(session) = self.session.as_ref() else {
            return;
        };
        let document = session.document();
        let settings = session.settings();
        let beside = PathBuf::from(session.path())
            .parent()
            .map(std::path::Path::to_path_buf)
            .unwrap_or_default();
        let name = projects::folder_name(&self.project_name);
        let title = t("studio.exportProjectFile");
        let family = t("start.projectFile");
        crate::host::after_dialog(
            move || {
                if cfg!(any(target_os = "android", target_os = "ios")) {
                    let exports = PathBuf::from(home_folder("Documents/Exports"));
                    return Some(unused(&exports, &name));
                }
                let chosen = crate::platform::save_file(
                    &title,
                    &beside,
                    &format!("{name}.{}", package::EXTENSION),
                    (family.as_str(), &[package::EXTENSION]),
                )?;
                Some(
                    if chosen
                        .extension()
                        .is_some_and(|ext| ext.eq_ignore_ascii_case(package::EXTENSION))
                    {
                        chosen
                    } else {
                        chosen.with_extension(package::EXTENSION)
                    },
                )
            },
            move |studio, _, _, file: PathBuf| {
                studio.notify(&t("studio.packingProject"), false);
                spawn(
                    move || package::export(&document, &settings, &file).map(|()| file),
                    |studio, _, _, result| match result {
                        Ok(file) => studio.notify(
                            &tf("studio.projectFileSaved", &[&file.display()]),
                            false,
                        ),
                        Err(error) => studio.notify(&error, true),
                    },
                );
            },
        );
    }
}
