// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah and Concat contributors

//! Openly licensed music and sound, searched and fetched from this device:
//! the Internet Archive for music, Wikimedia Commons for sounds. Nothing
//! goes through a server of this app's.
//!
//! Only CC0, public domain and CC BY are listed: the licences that allow
//! use in an edit that is then published, CC BY on condition of a credit.
//! Every file that is downloaded keeps that credit line beside it, as
//! `<file>.credit`, so an export can list what it owes.

use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::Duration;

use serde_json::Value;

use crate::AppDirs;

/// The largest file taken: a song or an effect, not an archive of a concert.
pub const MAX_BYTES: u64 = 30 * 1024 * 1024;
const MAX_ANSWER: u64 = 6 * 1024 * 1024;
/// Who is asking; Wikimedia refuses the default names of HTTP libraries.
const AGENT: &str = "CipCit/1.0 (video editor)";
const ARCHIVE: &str = "https://archive.org";
const COMMONS: &str = "https://commons.wikimedia.org/w/api.php";
const TYPES: [&str; 5] = ["mp3", "wav", "ogg", "oga", "flac"];

/// Which of the two catalogues is searched.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum Shelf {
    /// Music, on the Internet Archive.
    #[default]
    Music,
    /// Sounds, on Wikimedia Commons.
    Sounds,
}

/// One thing a search found, with a licence that allows its use.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Found {
    /// Where it was found.
    pub shelf: Shelf,
    /// The Internet Archive's item name; empty for a Commons file.
    pub identifier: String,
    /// What it is called.
    pub title: String,
    /// Who made it; empty when the catalogue does not say.
    pub author: String,
    /// The licence in a few words: `CC0`, `public domain`, `CC BY 3.0`.
    pub license: String,
    /// The page a person can read about it on.
    pub page: String,
    /// The file itself. Empty for an Archive item until it is looked up.
    pub url: String,
    /// The file type the download arrives as.
    pub extension: String,
    /// The size in bytes, or 0 when the search does not say.
    pub bytes: u64,
}

impl Found {
    /// A name for this find that stays the same from one search to the next.
    pub fn key(&self) -> String {
        format!("{:016x}", crate::media::fnv1a(self.page.as_bytes()))
    }

    /// The line to credit it with.
    pub fn credit(&self) -> String {
        let author = if self.author.is_empty() {
            "unknown author"
        } else {
            &self.author
        };
        format!(
            "\"{}\" by {author} - {} - {}",
            self.title, self.license, self.page
        )
    }

    /// The downloaded file's name, safe on every platform.
    pub fn file_name(&self) -> String {
        let mut stem: String = words(&self.title).chars().take(48).collect();
        stem = stem.trim().to_owned();
        if stem.is_empty() {
            stem = "audio".to_owned();
        } else if reserved(&stem) {
            stem = format!("audio {stem}");
        }
        format!("{stem}.{}", self.extension)
    }
}

/// Whether Windows keeps `name` for a device, so no file may have it.
fn reserved(name: &str) -> bool {
    let name = name.to_ascii_lowercase();
    matches!(name.as_str(), "con" | "prn" | "aux" | "nul")
        || (name.len() == 4
            && (name.starts_with("com") || name.starts_with("lpt"))
            && name.ends_with(|c: char| c.is_ascii_digit()))
}

/// A query as plain words: nothing left that either catalogue reads as an
/// operator, and nothing that cannot be part of a file name.
pub fn words(query: &str) -> String {
    let plain: String = query
        .chars()
        .map(|c| if c.is_alphanumeric() { c } else { ' ' })
        .collect();
    plain.split_whitespace().collect::<Vec<_>>().join(" ")
}

/// Percent-encoding for a query value or a path segment.
fn encode(text: &str) -> String {
    let mut out = String::with_capacity(text.len());
    for byte in text.bytes() {
        if byte.is_ascii_alphanumeric() || matches!(byte, b'-' | b'.' | b'_' | b'~') {
            out.push(char::from(byte));
        } else {
            out.push_str(&format!("%{byte:02X}"));
        }
    }
    out
}

/// The address a search for `query` on `shelf` asks.
pub fn search_url(shelf: Shelf, query: &str) -> String {
    let plain = words(query);
    match shelf {
        Shelf::Music => {
            let plain = if plain.is_empty() {
                "instrumental"
            } else {
                &plain
            };
            let ask = format!(
                "mediatype:audio AND (licenseurl:*licenses\\/by\\/* OR \
                 licenseurl:*publicdomain*) AND ({plain})"
            );
            format!(
                "{ARCHIVE}/advancedsearch.php?q={}&fl%5B%5D=identifier&fl%5B%5D=title\
                 &fl%5B%5D=creator&fl%5B%5D=licenseurl&rows=25\
                 &sort%5B%5D=downloads+desc&output=json",
                encode(&ask)
            )
        }
        Shelf::Sounds => {
            let plain = if plain.is_empty() { "applause" } else { &plain };
            format!(
                "{COMMONS}?action=query&format=json&generator=search&gsrnamespace=6\
                 &gsrlimit=30&prop=imageinfo&iiprop=url%7Cmime%7Csize%7Cextmetadata\
                 &gsrsearch={}",
                encode(&format!("{plain} filetype:audio"))
            )
        }
    }
}

/// Sounds whose title starts with the words: a lighter lookup on Commons that
/// stays up when its full-text search turns shared addresses away as too busy.
/// The pages come in the same shape; [`parse`] leaves out what is not audio.
fn title_url(query: &str) -> String {
    let plain = words(query);
    let plain = if plain.is_empty() { "applause" } else { &plain };
    format!(
        "{COMMONS}?action=query&format=json&generator=prefixsearch&gpsnamespace=6\
         &gpslimit=100&prop=imageinfo&iiprop=url%7Cmime%7Csize%7Cextmetadata\
         &gpssearch={}",
        encode(plain)
    )
}

/// An Archive item's licence address as a licence, or `None` for one that
/// does not allow the use.
fn archive_license(address: &str) -> Option<String> {
    if address.contains("publicdomain/zero") {
        return Some("CC0".to_owned());
    }
    if address.contains("publicdomain") {
        return Some("public domain".to_owned());
    }
    let (_, rest) = address.split_once("/licenses/by/")?;
    let version = rest.split('/').next().unwrap_or_default();
    Some(format!("CC BY {version}").trim().to_owned())
}

/// A Commons file's short licence name, or `None` for one that does not
/// allow the use. ShareAlike and the rest are left out.
fn commons_license(name: &str) -> Option<String> {
    if name == "CC0" {
        return Some("CC0".to_owned());
    }
    if name.eq_ignore_ascii_case("public domain") {
        return Some("public domain".to_owned());
    }
    let rest = name.strip_prefix("CC BY ")?;
    let (version, region) = match rest.split_once(' ') {
        Some((version, region)) => (version, Some(region)),
        None => (rest, None),
    };
    let digits = |part: &str| part.len() == 1 && part.bytes().all(|b| b.is_ascii_digit());
    let version_ok = match version.split_once('.') {
        Some((major, minor)) => digits(major) && digits(minor),
        None => digits(version),
    };
    let region_ok =
        region.is_none_or(|r| r.len() == 2 && r.bytes().all(|b| b.is_ascii_lowercase()));
    (version_ok && region_ok).then(|| name.to_owned())
}

/// HTML as plain text on one line, cut to `limit` characters.
fn plain_text(html: &str, limit: usize) -> String {
    let mut out = String::new();
    let mut inside = false;
    for c in html.chars() {
        match c {
            '<' => inside = true,
            '>' if inside => inside = false,
            _ if !inside => out.push(c),
            _ => {}
        }
    }
    let joined = out.split_whitespace().collect::<Vec<_>>().join(" ");
    joined.chars().take(limit).collect()
}

/// A field that the Archive gives as one string or as several.
fn joined(value: &Value) -> String {
    match value {
        Value::String(text) => text.clone(),
        Value::Array(items) => items
            .iter()
            .filter_map(Value::as_str)
            .collect::<Vec<_>>()
            .join(", "),
        _ => String::new(),
    }
}

/// The finds in a search's answer, those with a usable licence only. An
/// answer that carries an error is one, never an empty result: Commons sends
/// its "search is too busy" with HTTP 200.
pub fn parse(shelf: Shelf, body: &[u8]) -> Result<Vec<Found>, String> {
    let answer: Value = serde_json::from_slice(body)
        .map_err(|error| format!("the search answer could not be read: {error}"))?;
    if let Some(error) = answer.get("error").filter(|error| !error.is_null()) {
        let why = error["info"]
            .as_str()
            .or_else(|| error.as_str())
            .unwrap_or("no reason given");
        return Err(format!("the search was refused: {why}"));
    }
    Ok(match shelf {
        Shelf::Music => parse_music(&answer),
        Shelf::Sounds => parse_sounds(&answer),
    })
}

fn parse_music(answer: &Value) -> Vec<Found> {
    let Some(docs) = answer["response"]["docs"].as_array() else {
        return Vec::new();
    };
    docs.iter()
        .filter_map(|doc| {
            let identifier = doc["identifier"].as_str()?.to_owned();
            let license = archive_license(&joined(&doc["licenseurl"]))?;
            let title = joined(&doc["title"]);
            Some(Found {
                shelf: Shelf::Music,
                title: if title.is_empty() {
                    identifier.clone()
                } else {
                    title
                },
                author: joined(&doc["creator"]),
                license,
                page: format!("{ARCHIVE}/details/{}", encode(&identifier)),
                url: String::new(),
                extension: "mp3".to_owned(),
                bytes: 0,
                identifier,
            })
        })
        .collect()
}

fn parse_sounds(answer: &Value) -> Vec<Found> {
    let Some(pages) = answer["query"]["pages"].as_object() else {
        return Vec::new();
    };
    let mut pages: Vec<&Value> = pages.values().collect();
    pages.sort_by_key(|page| page["index"].as_i64().unwrap_or(i64::MAX));
    pages
        .into_iter()
        .filter_map(|page| {
            let info = page["imageinfo"].get(0)?;
            let meta = &info["extmetadata"];
            let license = commons_license(meta["LicenseShortName"]["value"].as_str()?)?;
            let url = info["url"].as_str()?.to_owned();
            let bytes = info["size"].as_u64().unwrap_or(0);
            if !url.starts_with("https://") || bytes == 0 || bytes > MAX_BYTES {
                return None;
            }
            let path = url.split('?').next().unwrap_or_default();
            let extension = path.rsplit('.').next()?.to_ascii_lowercase();
            if !TYPES.contains(&extension.as_str()) {
                return None;
            }
            // `.oga` is an Ogg file under a name the media bin does not know.
            let extension = if extension == "oga" {
                "ogg".to_owned()
            } else {
                extension
            };
            let title = page["title"].as_str()?;
            let title = title.strip_prefix("File:").unwrap_or(title);
            let title = title.rsplit_once('.').map_or(title, |(stem, _)| stem);
            Some(Found {
                shelf: Shelf::Sounds,
                identifier: String::new(),
                title: title.to_owned(),
                author: plain_text(meta["Artist"]["value"].as_str().unwrap_or_default(), 80),
                license,
                page: info["descriptionurl"].as_str().unwrap_or(&url).to_owned(),
                url,
                extension,
                bytes,
            })
        })
        .collect()
}

/// A GET that says who is asking, refused over plain HTTP.
fn ask(url: &str) -> Result<ureq::Response, String> {
    if !url.starts_with("https://") {
        return Err("only secure addresses are fetched".to_owned());
    }
    crate::net::get(
        url,
        Duration::from_secs(20),
        Duration::from_secs(30),
        crate::net::Trust::System,
        &|request| request.set("User-Agent", AGENT),
    )
    .map_err(|failure| failure.cause.describe())
}

/// The body of a catalogue's answer, up to [`MAX_ANSWER`].
fn answer(url: &str) -> Result<Vec<u8>, String> {
    let mut body = Vec::new();
    ask(url)?
        .into_reader()
        .take(MAX_ANSWER + 1)
        .read_to_end(&mut body)
        .map_err(|error| error.to_string())?;
    if body.len() as u64 > MAX_ANSWER {
        return Err("the answer is too large".to_owned());
    }
    Ok(body)
}

/// Asks `shelf`'s catalogue for `query`. Blocks on the network.
pub fn search(shelf: Shelf, query: &str) -> Result<Vec<Found>, String> {
    search_through(shelf, query, &answer)
}

/// [`search`], fetching answers with `fetch`. A sound search that fails is
/// asked again by title; see [`title_url`]. Titles that match nothing leave
/// the failure standing: the full search might well have found something.
fn search_through(
    shelf: Shelf,
    query: &str,
    fetch: &dyn Fn(&str) -> Result<Vec<u8>, String>,
) -> Result<Vec<Found>, String> {
    let once = |url: &str| -> Result<Vec<Found>, String> { parse(shelf, &fetch(url)?) };
    let full = once(&search_url(shelf, query));
    match shelf {
        Shelf::Music => full,
        Shelf::Sounds => full.or_else(|error| {
            log::warn!("sound search failed, matching titles instead: {error}");
            match once(&title_url(query)) {
                Ok(found) if found.is_empty() => Err(error),
                by_title => by_title,
            }
        }),
    }
}

/// The address of the first MP3 of a fitting size in an Archive item.
fn archive_file(identifier: &str, metadata: &[u8]) -> Result<String, String> {
    let item: Value = serde_json::from_slice(metadata)
        .map_err(|error| format!("the item could not be read: {error}"))?;
    let name = item["files"]
        .as_array()
        .into_iter()
        .flatten()
        .find_map(|file| {
            let name = file["name"].as_str()?;
            let size: u64 = file["size"].as_str()?.parse().ok()?;
            (name.to_ascii_lowercase().ends_with(".mp3") && size > 0 && size <= MAX_BYTES)
                .then_some(name)
        })
        .ok_or_else(|| "this item has no MP3 small enough to use".to_owned())?;
    let path = name.split('/').map(encode).collect::<Vec<_>>().join("/");
    Ok(format!("{ARCHIVE}/download/{}/{path}", encode(identifier)))
}

/// Where downloads are kept: beside the user's own sounds, not in a cache
/// the system may empty, because an edit may still point into it.
pub fn folder(dirs: &AppDirs) -> PathBuf {
    dirs.library().join("openlib")
}

/// Where `found` is, or will be, on this device.
pub fn cached_file(dirs: &AppDirs, found: &Found) -> PathBuf {
    folder(dirs).join(found.key()).join(found.file_name())
}

/// The file beside `file` that holds its credit line.
pub fn credit_path(file: &Path) -> PathBuf {
    let mut name = file.as_os_str().to_owned();
    name.push(".credit");
    PathBuf::from(name)
}

/// The credit lines owed for `files`: each once, in the order first met.
/// A file with none - the user's own, or one of CipCit's - owes nothing.
pub fn credits<'a>(files: impl IntoIterator<Item = &'a Path>) -> Vec<String> {
    let mut lines: Vec<String> = Vec::new();
    for file in files {
        let Ok(text) = std::fs::read_to_string(credit_path(file)) else {
            continue;
        };
        // A file rendered from several free sounds keeps a line for each.
        for line in text.lines().map(str::trim) {
            if !line.is_empty() && !lines.iter().any(|held| held == line) {
                lines.push(line.to_owned());
            }
        }
    }
    lines
}

/// The credit lines a render of `clips` owes: those of the files that are
/// seen or heard in it.
pub fn clip_credits(clips: &[concat_export::ExportClip]) -> Vec<String> {
    credits(
        clips
            .iter()
            // A title has no file, and an empty path would look for a
            // `.credit` in whatever folder the app was started from.
            .filter(|clip| !clip.path.is_empty() && !(clip.hidden && clip.muted))
            .map(|clip| Path::new(&clip.path)),
    )
}

/// Writes `lines` beside `file`, so that a file rendered from free sounds
/// owes what they did. Writes nothing when there are none.
pub fn keep_credits(file: &Path, lines: &[String]) -> std::io::Result<()> {
    if lines.is_empty() {
        return Ok(());
    }
    std::fs::write(credit_path(file), lines.join("\n"))
}

/// Downloads `found` with its credit line beside it, unless it is already
/// here. Blocks; `progress` hears (received, total), total 0 when unknown,
/// and `cancel` stops it with the error `cancelled`.
pub fn download(
    dirs: &AppDirs,
    found: &Found,
    cancel: &AtomicBool,
    progress: &mut dyn FnMut(u64, u64),
) -> Result<PathBuf, String> {
    let target = cached_file(dirs, found);
    if target.is_file() {
        return Ok(target);
    }
    let url = if found.url.is_empty() {
        let metadata = answer(&format!("{ARCHIVE}/metadata/{}", encode(&found.identifier)))?;
        archive_file(&found.identifier, &metadata)?
    } else {
        found.url.clone()
    };
    let parent = folder(dirs).join(found.key());
    std::fs::create_dir_all(&parent)
        .map_err(|error| format!("could not create {}: {error}", parent.display()))?;
    let response = ask(&url)?;
    let total = response
        .header("Content-Length")
        .and_then(|value| value.parse().ok())
        .unwrap_or(found.bytes);
    let partial = target.with_extension("partial");
    let written = take(
        &mut response.into_reader(),
        &partial,
        total,
        cancel,
        progress,
    );
    if let Err(error) = written {
        let _ = std::fs::remove_file(&partial);
        return Err(error);
    }
    std::fs::write(credit_path(&target), found.credit())
        .map_err(|error| format!("could not keep the credit line: {error}"))?;
    std::fs::rename(&partial, &target)
        .map_err(|error| format!("could not keep {}: {error}", target.display()))?;
    Ok(target)
}

/// Streams `from` into `partial`, refusing more than [`MAX_BYTES`].
fn take(
    from: &mut dyn Read,
    partial: &Path,
    total: u64,
    cancel: &AtomicBool,
    progress: &mut dyn FnMut(u64, u64),
) -> Result<(), String> {
    let mut file = std::fs::File::create(partial)
        .map_err(|error| format!("could not create {}: {error}", partial.display()))?;
    let mut buffer = vec![0u8; 64 * 1024];
    let (mut received, mut said) = (0u64, 0u64);
    loop {
        if cancel.load(Ordering::Relaxed) {
            return Err("cancelled".to_owned());
        }
        let count = from.read(&mut buffer).map_err(|error| error.to_string())?;
        if count == 0 {
            break;
        }
        received += count as u64;
        if received > MAX_BYTES {
            return Err("the file is too large".to_owned());
        }
        file.write_all(&buffer[..count])
            .map_err(|error| error.to_string())?;
        if received - said >= 256 * 1024 {
            said = received;
            progress(received, total);
        }
    }
    if received == 0 {
        return Err("the download was empty".to_owned());
    }
    file.flush().map_err(|error| error.to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_search_asks_only_for_usable_licences() {
        let music = search_url(Shelf::Music, "lo-fi (beats)");
        assert!(music.starts_with("https://archive.org/advancedsearch.php?q="));
        assert!(music.contains("publicdomain"));
        assert!(music.contains("lo%20fi%20beats"));
        assert!(search_url(Shelf::Music, "  ").contains("instrumental"));
        let sounds = search_url(Shelf::Sounds, "rain");
        assert!(sounds.starts_with("https://commons.wikimedia.org/w/api.php?"));
        assert!(sounds.ends_with("gsrsearch=rain%20filetype%3Aaudio"));
    }

    const BUSY: &[u8] = br#"{"error":{"code":"cirrussearch-too-busy-error",
        "info":"Search is currently too busy. Please try again later."}}"#;

    #[test]
    fn a_refused_search_is_an_error_not_an_empty_shelf() {
        for shelf in [Shelf::Music, Shelf::Sounds] {
            let error = parse(shelf, BUSY).expect_err("refused");
            assert!(error.contains("too busy"), "{error}");
        }
    }

    #[test]
    fn a_busy_sound_search_is_asked_again_by_title() {
        let asked = std::cell::RefCell::new(Vec::new());
        let fetch = |url: &str| -> Result<Vec<u8>, String> {
            asked.borrow_mut().push(url.to_owned());
            if url.contains("generator=prefixsearch") {
                Ok(
                    br#"{"query":{"pages":{"1":{"index":1,"title":"File:Door bell.ogg",
                    "imageinfo":[{"size":5,"url":"https://upload.wikimedia.org/d.ogg",
                    "extmetadata":{"LicenseShortName":{"value":"CC0"}}}]}}}}"#
                        .to_vec(),
                )
            } else {
                Ok(BUSY.to_vec())
            }
        };
        let found = search_through(Shelf::Sounds, "door bell!", &fetch).expect("found");
        assert_eq!(found[0].title, "Door bell");
        assert_eq!(asked.borrow().len(), 2);
        assert!(asked.borrow()[1].ends_with("gpssearch=door%20bell"));
        // Music has no second way in: its failure is the answer.
        asked.borrow_mut().clear();
        assert!(search_through(Shelf::Music, "door", &fetch).is_err());
        assert_eq!(asked.borrow().len(), 1);
    }

    #[test]
    fn titles_that_match_nothing_leave_the_search_refused() {
        let fetch = |url: &str| -> Result<Vec<u8>, String> {
            if url.contains("generator=prefixsearch") {
                Ok(br#"{"batchcomplete":""}"#.to_vec())
            } else {
                Ok(BUSY.to_vec())
            }
        };
        let error = search_through(Shelf::Sounds, "door", &fetch).expect_err("refused");
        assert!(error.contains("too busy"), "{error}");
    }

    #[test]
    fn a_sound_search_that_fails_both_ways_says_so() {
        let fetch = |_: &str| -> Result<Vec<u8>, String> { Err("offline".to_owned()) };
        let found = search_through(Shelf::Sounds, "rain", &fetch);
        assert_eq!(found, Err("offline".to_owned()));
    }

    #[test]
    fn licences_that_forbid_use_are_left_out() {
        assert_eq!(
            archive_license("http://creativecommons.org/publicdomain/zero/1.0/").as_deref(),
            Some("CC0")
        );
        assert_eq!(
            archive_license("http://creativecommons.org/licenses/by/3.0/").as_deref(),
            Some("CC BY 3.0")
        );
        assert_eq!(
            archive_license("http://creativecommons.org/licenses/by-nc/3.0/"),
            None
        );
        assert_eq!(commons_license("CC0").as_deref(), Some("CC0"));
        assert_eq!(commons_license("CC BY 4.0").as_deref(), Some("CC BY 4.0"));
        assert_eq!(
            commons_license("CC BY 2.0 de").as_deref(),
            Some("CC BY 2.0 de")
        );
        assert_eq!(commons_license("CC BY-SA 4.0"), None);
        assert_eq!(commons_license("CC BY-NC 4.0"), None);
        assert_eq!(commons_license("GFDL"), None);
    }

    #[test]
    fn music_answers_are_read_and_filtered() {
        let body = br#"{"response":{"docs":[
            {"identifier":"one","title":["A","B"],"creator":"Ann",
             "licenseurl":"http://creativecommons.org/licenses/by/4.0/"},
            {"identifier":"two","title":"No","licenseurl":"http://example.org/own"}
        ]}}"#;
        let found = parse(Shelf::Music, body).expect("parsed");
        assert_eq!(found.len(), 1);
        assert_eq!(found[0].title, "A, B");
        assert_eq!(
            found[0].credit(),
            "\"A, B\" by Ann - CC BY 4.0 - https://archive.org/details/one"
        );
        assert_eq!(found[0].file_name(), "A B.mp3");
        let mut device = found[0].clone();
        device.title = "CON".to_owned();
        assert_eq!(device.file_name(), "audio CON.mp3");
    }

    #[test]
    fn sound_answers_keep_search_order_and_usable_files() {
        let body = br#"{"query":{"pages":{
          "9":{"index":2,"title":"File:Second.oga","imageinfo":[{"size":10,
            "url":"https://upload.wikimedia.org/s.oga",
            "extmetadata":{"LicenseShortName":{"value":"CC0"}}}]},
          "4":{"index":1,"title":"File:First rain.wav","imageinfo":[{"size":20,
            "url":"https://upload.wikimedia.org/f.wav",
            "descriptionurl":"https://commons.wikimedia.org/wiki/File:F",
            "extmetadata":{"LicenseShortName":{"value":"Public domain"},
              "Artist":{"value":"<a href=\"x\">Bo  Lee</a>"}}}]},
          "5":{"index":3,"title":"File:Huge.wav","imageinfo":[{"size":99999999999,
            "url":"https://upload.wikimedia.org/h.wav",
            "extmetadata":{"LicenseShortName":{"value":"CC0"}}}]},
          "6":{"index":4,"title":"File:Shared.ogg","imageinfo":[{"size":5,
            "url":"https://upload.wikimedia.org/x.ogg",
            "extmetadata":{"LicenseShortName":{"value":"CC BY-SA 3.0"}}}]}
        }}}"#;
        let found = parse(Shelf::Sounds, body).expect("parsed");
        assert_eq!(
            found.iter().map(|f| f.title.as_str()).collect::<Vec<_>>(),
            ["First rain", "Second"]
        );
        assert_eq!(found[0].author, "Bo Lee");
        assert_eq!(found[1].extension, "ogg");
    }

    #[test]
    fn an_item_gives_its_first_fitting_mp3() {
        let metadata = br#"{"files":[
            {"name":"cover.jpg","size":"10"},
            {"name":"huge.mp3","size":"999999999"},
            {"name":"disc 1/a song.mp3","size":"1000"}
        ]}"#;
        assert_eq!(
            archive_file("item", metadata).expect("found"),
            "https://archive.org/download/item/disc%201/a%20song.mp3"
        );
        assert!(archive_file("item", br#"{"files":[]}"#).is_err());
    }

    #[test]
    fn credits_are_read_once_each_from_beside_the_files() {
        let dir = tempfile::tempdir().expect("temp dir");
        let one = dir.path().join("one.mp3");
        let two = dir.path().join("two.mp3");
        std::fs::write(credit_path(&one), "\"One\" by A - CC0 - x\n").expect("write");
        std::fs::write(credit_path(&two), "\"One\" by A - CC0 - x").expect("write");
        let none = dir.path().join("own.mp3");
        assert_eq!(
            credits([one.as_path(), none.as_path(), two.as_path()]),
            ["\"One\" by A - CC0 - x"]
        );
        assert!(credit_path(&one).ends_with("one.mp3.credit"));
    }

    #[test]
    fn a_render_owes_for_what_is_seen_or_heard_and_passes_it_on() {
        let dir = tempfile::tempdir().expect("temp dir");
        let clip = |name: &str, muted: bool| {
            let path = dir.path().join(name);
            std::fs::write(credit_path(&path), format!("{name} line")).expect("write");
            let mut clip =
                concat_export::ExportClip::blank(concat_export::ClipKind::Audio, 0.0, 1.0, 0);
            clip.path = path.to_string_lossy().into_owned();
            clip.hidden = muted;
            clip.muted = muted;
            clip
        };
        let lines = clip_credits(&[clip("a.mp3", false), clip("b.mp3", true)]);
        assert_eq!(lines, ["a.mp3 line"]);
        let merged = dir.path().join("merged.mp4");
        keep_credits(&merged, &["one".to_owned(), "two".to_owned()]).expect("kept");
        assert_eq!(credits([merged.as_path()]), ["one", "two"]);
    }

    #[test]
    fn a_download_stops_at_the_limit_and_on_cancel() {
        let dir = tempfile::tempdir().expect("temp dir");
        let partial = dir.path().join("p");
        let cancel = AtomicBool::new(false);
        let mut endless = std::io::repeat(0);
        assert!(take(&mut endless, &partial, 0, &cancel, &mut |_, _| {}).is_err());
        assert!(take(&mut &b"abc"[..], &partial, 3, &cancel, &mut |_, _| {}).is_ok());
        cancel.store(true, Ordering::Relaxed);
        let stopped = take(&mut &b"abc"[..], &partial, 3, &cancel, &mut |_, _| {});
        assert_eq!(stopped, Err("cancelled".to_owned()));
    }
}
