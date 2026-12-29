//! Bounded content-addressed storage for completed inference results.
use sha2::{Digest, Sha256};
use std::{
    fs,
    io::{self, Read, Write},
    path::{Path, PathBuf},
    sync::Mutex,
    time::SystemTime,
};

/// Default disk budget (2 GiB).
pub const DEFAULT_CAP: u64 = 2 * 1024 * 1024 * 1024;
const HEADER: u64 = 32;
/// A SHA-256 request identity; only hexadecimal names reach the filesystem.
#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub struct CacheKey([u8; 32]);

impl CacheKey {
    /// Hash length-delimited task, provider, model, canonical JSON and input hash.
    pub fn new(
        task: &str,
        provider: &str,
        model: &str,
        params: &serde_json::Value,
        input: &[u8; 32],
    ) -> Self {
        fn canonical(v: &serde_json::Value) -> serde_json::Value {
            match v {
                serde_json::Value::Object(m) => {
                    let sorted: std::collections::BTreeMap<_, _> =
                        m.iter().map(|(k, v)| (k.clone(), canonical(v))).collect();
                    serde_json::Value::Object(sorted.into_iter().collect())
                }
                serde_json::Value::Array(a) => {
                    serde_json::Value::Array(a.iter().map(canonical).collect())
                }
                _ => v.clone(),
            }
        }
        let json = canonical(params).to_string();
        let mut h = Sha256::new();
        h.update(b"concat-ai-cache-v1");
        for part in [
            task.as_bytes(),
            provider.as_bytes(),
            model.as_bytes(),
            json.as_bytes(),
            input.as_slice(),
        ] {
            h.update((part.len() as u64).to_be_bytes());
            h.update(part);
        }
        Self(h.finalize().into())
    }

    fn name(self) -> String {
        self.0
            .iter()
            .map(|b| format!("{b:02x}"))
            .collect::<Vec<_>>()
            .concat()
    }
}

/// Private cache directory, serialized within this instance.
/// The caller must share one instance per cache directory in its process.
pub struct ResultCache {
    root: PathBuf,
    cap: u64,
    gate: Mutex<()>,
}

impl ResultCache {
    /// Create/open a dedicated application-private directory.
    pub fn open(root: &Path, cap: u64) -> io::Result<Self> {
        if cap <= HEADER {
            return Err(io::Error::new(
                io::ErrorKind::InvalidInput,
                "cache capacity too small",
            ));
        }
        fs::create_dir_all(root)?;
        Ok(Self {
            root: root.canonicalize()?,
            cap,
            gate: Mutex::new(()),
        })
    }

    /// Retrieve a verified result up to the caller's memory ceiling.
    /// Corrupt entries are removed; oversized results are rejected.
    pub fn get(&self, key: CacheKey, max_bytes: usize) -> io::Result<Option<Vec<u8>>> {
        let _guard = self
            .gate
            .lock()
            .map_err(|_| io::Error::other("cache lock poisoned"))?;
        self.read_entry(key, max_bytes)
    }

    fn read_entry(&self, key: CacheKey, max_bytes: usize) -> io::Result<Option<Vec<u8>>> {
        let path = self.root.join(key.name());
        let meta = match fs::symlink_metadata(&path) {
            Ok(m) if m.is_file() && !m.file_type().is_symlink() => m,
            Ok(_) => return Err(io::Error::other("unsafe cache entry")),
            Err(e) if e.kind() == io::ErrorKind::NotFound => return Ok(None),
            Err(e) => return Err(e),
        };
        if meta.len() < HEADER {
            fs::remove_file(path)?;
            return Ok(None);
        }
        let max = (max_bytes as u64).min(self.cap - HEADER);
        if meta.len() - HEADER > max {
            return Err(io::Error::other("cache result exceeds read budget"));
        }
        let mut file = fs::OpenOptions::new().read(true).write(true).open(&path)?;
        let mut expected = [0u8; 32];
        file.read_exact(&mut expected)?;
        let mut data = Vec::new();
        Read::by_ref(&mut file)
            .take(max.saturating_add(1))
            .read_to_end(&mut data)?;
        if data.len() as u64 > max || <[u8; 32]>::from(Sha256::digest(&data)) != expected {
            drop(file);
            fs::remove_file(path)?;
            return Ok(None);
        }
        // Modification time records last successful hit for LRU.
        file.set_modified(SystemTime::now())?;
        Ok(Some(data))
    }

    /// Atomically publish a complete result, evicting least recently used entries.
    pub fn put(&self, key: CacheKey, data: &[u8]) -> io::Result<()> {
        let _guard = self
            .gate
            .lock()
            .map_err(|_| io::Error::other("cache lock poisoned"))?;
        let size = (data.len() as u64)
            .checked_add(HEADER)
            .ok_or_else(|| io::Error::other("size overflow"))?;
        if size > self.cap {
            return Err(io::Error::other("result exceeds cache capacity"));
        }
        let path = self.root.join(key.name());
        if let Ok(meta) = fs::symlink_metadata(&path) {
            if !meta.is_file() || meta.file_type().is_symlink() {
                return Err(io::Error::other("unsafe cache entry"));
            }
        }
        let mut entries = Vec::new();
        let mut used = 0u64;
        for entry in fs::read_dir(&self.root)? {
            let entry = entry?;
            let name = entry.file_name();
            let name = name.to_string_lossy();
            if name.len() != 64
                || !name.bytes().all(|b| b.is_ascii_hexdigit())
                || entry.path() == path
            {
                continue;
            }
            let meta = fs::symlink_metadata(entry.path())?;
            if !meta.is_file() || meta.file_type().is_symlink() {
                continue;
            }
            used = used.saturating_add(meta.len());
            entries.push((
                meta.modified().unwrap_or(std::time::UNIX_EPOCH),
                entry.path(),
                meta.len(),
            ));
        }
        entries.sort_by(|a, b| a.0.cmp(&b.0).then_with(|| a.1.cmp(&b.1)));
        for (_, victim, bytes) in entries {
            if used <= self.cap - size {
                break;
            }
            fs::remove_file(victim)?;
            used = used.saturating_sub(bytes);
        }
        let mut temp = tempfile::NamedTempFile::new_in(&self.root)?;
        temp.write_all(&Sha256::digest(data))?;
        temp.write_all(data)?;
        temp.as_file().sync_all()?;
        temp.persist(path).map_err(|e| e.error)?;
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn canonical_identity_and_corruption() {
        let dir = tempfile::tempdir().unwrap();
        let cache = ResultCache::open(dir.path(), 200).unwrap();
        let a = CacheKey::new(
            "tts",
            "local",
            "v1",
            &serde_json::json!({"b":2,"a":1}),
            &[0; 32],
        );
        let b = CacheKey::new(
            "tts",
            "local",
            "v1",
            &serde_json::json!({"a":1,"b":2}),
            &[0; 32],
        );
        assert_eq!(a, b);
        assert_ne!(
            a,
            CacheKey::new(
                "tts",
                "local",
                "v2",
                &serde_json::json!({"a":1,"b":2}),
                &[0; 32]
            )
        );
        assert_eq!(cache.get(a, 20).unwrap(), None);
        cache.put(a, b"audio").unwrap();
        assert_eq!(cache.get(b, 20).unwrap().unwrap(), b"audio");
        fs::write(dir.path().join(a.name()), [0u8; 40]).unwrap();
        assert_eq!(cache.get(a, 20).unwrap(), None);
    }

    #[test]
    fn cap_evicts_older_entries() {
        let dir = tempfile::tempdir().unwrap();
        let cache = ResultCache::open(dir.path(), 80).unwrap();
        let key = |n| CacheKey::new("x", "y", "z", &serde_json::json!(n), &[0; 32]);
        cache.put(key(1), &[1; 16]).unwrap();
        cache.put(key(2), &[2; 16]).unwrap();
        assert!(cache.get(key(1), 20).unwrap().is_none());
        assert_eq!(cache.get(key(2), 20).unwrap().unwrap(), vec![2; 16]);
        assert!(cache.put(key(3), &[0; 80]).is_err());
    }
}
