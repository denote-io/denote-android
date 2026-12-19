//! Vault file operations for the Android app. Every path is validated with
//! the same rules the desktop application uses, and every mutation holds the
//! lock the sync engine takes while it applies remote changes.

use std::{
    fs,
    io::Write,
    path::{Path, PathBuf},
    sync::{Mutex, PoisonError},
    time::UNIX_EPOCH,
};

use denote_core::{
    crypto, db,
    error::{AppError, AppResult},
    sync::engine::VaultLock,
    vault_fs,
};
use serde::Serialize;
use sha2::{Digest, Sha256};
use uuid::Uuid;
use walkdir::WalkDir;

const MAX_NOTE_BYTES: u64 = 10 * 1024 * 1024;
const MAX_ENTRIES: usize = 25_000;
const MAX_SEARCH_HITS: usize = 200;
const MAX_SNIPPET_CHARS: usize = 160;
const DAILY_FOLDER: &str = "Daily";

/// Serializes vault mutations in this process with the sync engine.
#[derive(Default)]
pub struct VaultGate(Mutex<()>);

impl VaultGate {
    fn hold(&self) -> std::sync::MutexGuard<'_, ()> {
        self.0.lock().unwrap_or_else(PoisonError::into_inner)
    }
}

impl VaultLock for VaultGate {
    fn with_vault_lock(&self, operation: &mut dyn FnMut() -> AppResult<()>) -> AppResult<()> {
        let _held = self.hold();
        operation()
    }
}

#[derive(Debug, Serialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct VaultInfo {
    pub scope_id: String,
    pub name: String,
    pub path: String,
    pub encrypted: bool,
}

#[derive(Debug, Serialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct Entry {
    pub path: String,
    pub name: String,
    pub is_folder: bool,
    pub modified_ms: i64,
    pub size: u64,
}

#[derive(Debug, Serialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct Note {
    pub path: String,
    pub content: String,
    /// SHA-256 of the bytes on disk. A save sends it back so a file that sync
    /// replaced in the meantime is never overwritten silently.
    pub revision: String,
}

#[derive(Debug, Serialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct SearchHit {
    pub path: String,
    /// 1-based line of the match, or 0 when only the file name matched.
    pub line: usize,
    pub snippet: String,
}

pub struct Vaults {
    app_db: PathBuf,
    vaults_dir: PathBuf,
    gate: std::sync::Arc<VaultGate>,
}

impl Vaults {
    pub fn new(app_db: PathBuf, vaults_dir: PathBuf, gate: std::sync::Arc<VaultGate>) -> Self {
        Self {
            app_db,
            vaults_dir,
            gate,
        }
    }

    pub fn vaults_dir(&self) -> &Path {
        &self.vaults_dir
    }

    pub fn list(&self) -> AppResult<Vec<VaultInfo>> {
        let connection = db::open(&self.app_db)?;
        let mut vaults = Vec::new();
        for record in db::list_all_known_vaults(&connection)? {
            let root = Path::new(&record.path);
            if !root.is_dir() {
                continue;
            }
            vaults.push(VaultInfo {
                scope_id: db::plugin_scope_id(&connection, record.id)?,
                name: record.name,
                encrypted: is_encrypted(root),
                path: record.path,
            });
        }
        vaults.sort_by_key(|vault| vault.name.to_lowercase());
        Ok(vaults)
    }

    /// Creates an empty vault in the app's private storage.
    pub fn create(&self, name: &str) -> AppResult<VaultInfo> {
        let name = valid_name(name)?;
        fs::create_dir_all(&self.vaults_dir)?;
        let root = self.vaults_dir.join(name);
        fs::create_dir(&root).map_err(|error| match error.kind() {
            std::io::ErrorKind::AlreadyExists => {
                AppError::Conflict(format!("A vault named {name} already exists"))
            }
            _ => error.into(),
        })?;
        fs::create_dir(root.join(".denote"))?;
        let root = fs::canonicalize(root)?;
        let path = root.to_string_lossy().into_owned();
        let connection = db::open(&self.app_db)?;
        let id = db::ensure_vault(&connection, &path, name)?;
        Ok(VaultInfo {
            scope_id: db::plugin_scope_id(&connection, id)?,
            name: name.to_string(),
            path,
            encrypted: false,
        })
    }

    /// Where a vault downloaded from sync is stored.
    pub fn download_path(&self, name: &str) -> AppResult<String> {
        let name = valid_name(name)?;
        fs::create_dir_all(&self.vaults_dir)?;
        Ok(self.vaults_dir.join(name).to_string_lossy().into_owned())
    }

    /// The canonical root of a registered, readable vault.
    fn root(&self, vault_path: &str) -> AppResult<PathBuf> {
        let root = vault_fs::canonical_vault(vault_path)?;
        let connection = db::open(&self.app_db)?;
        let known = db::list_all_known_vaults(&connection)?
            .iter()
            .any(|record| fs::canonicalize(&record.path).is_ok_and(|path| path == root));
        if !known {
            return Err(AppError::NotFound(
                "That vault is not on this device".into(),
            ));
        }
        if is_encrypted(&root) {
            return Err(AppError::UnsupportedFile(
                "Encrypted vaults cannot be opened on Android yet. They still sync.".into(),
            ));
        }
        Ok(root)
    }

    pub fn entries(&self, vault_path: &str) -> AppResult<Vec<Entry>> {
        let root = self.root(vault_path)?;
        let mut entries = Vec::new();
        let walker = WalkDir::new(&root)
            .min_depth(1)
            .follow_links(false)
            .into_iter()
            .filter_entry(|entry| !is_hidden(entry.file_name()));
        for entry in walker {
            let entry = entry.map_err(|error| AppError::State(error.to_string()))?;
            let kind = entry.file_type();
            if kind.is_symlink() || !(kind.is_dir() || kind.is_file()) {
                continue;
            }
            if entries.len() == MAX_ENTRIES {
                return Err(AppError::InvalidData(format!(
                    "This vault has more than {MAX_ENTRIES} files"
                )));
            }
            let metadata = fs::symlink_metadata(entry.path())?;
            entries.push(Entry {
                path: vault_fs::relative_internal_string(&root, entry.path())?,
                name: entry.file_name().to_string_lossy().into_owned(),
                is_folder: kind.is_dir(),
                modified_ms: modified_ms(&metadata),
                size: metadata.len(),
            });
        }
        entries.sort_by(|left, right| left.path.to_lowercase().cmp(&right.path.to_lowercase()));
        Ok(entries)
    }

    pub fn read(&self, vault_path: &str, relative: &str) -> AppResult<Note> {
        let root = self.root(vault_path)?;
        let (content, revision) = read_text(&vault_fs::existing_entry(&root, relative)?)?;
        Ok(Note {
            path: relative.to_string(),
            content,
            revision,
        })
    }

    /// Replaces a note. `expected_revision` is the revision the editor loaded;
    /// when the file changed since, the save is refused instead of overwriting.
    pub fn write(
        &self,
        vault_path: &str,
        relative: &str,
        content: &str,
        expected_revision: Option<&str>,
    ) -> AppResult<Note> {
        let root = self.root(vault_path)?;
        let _held = self.gate.hold();
        let _lock = vault_fs::acquire_vault_control_lock(&root)?;
        let target = vault_fs::existing_entry(&root, relative)?;
        if !target.is_file() {
            return Err(AppError::InvalidPath(format!("{relative} is not a file")));
        }
        if let Some(expected) = expected_revision
            && revision_of(&fs::read(&target)?) != expected
        {
            return Err(AppError::Conflict(format!(
                "{relative} changed on this device since it was opened"
            )));
        }
        let temporary = temporary_beside(&target, "denote-tmp")?;
        write_new(&temporary, content.as_bytes())?;
        if let Err(error) = fs::rename(&temporary, &target) {
            let _ = fs::remove_file(&temporary);
            return Err(error.into());
        }
        Ok(Note {
            path: relative.to_string(),
            content: content.to_string(),
            revision: revision_of(content.as_bytes()),
        })
    }

    /// Creates a note, never replacing an existing file.
    pub fn create_note(&self, vault_path: &str, relative: &str, content: &str) -> AppResult<Note> {
        let root = self.root(vault_path)?;
        let _held = self.gate.hold();
        let _lock = vault_fs::acquire_vault_control_lock(&root)?;
        self.create_note_locked(&root, relative, content)
    }

    fn create_note_locked(&self, root: &Path, relative: &str, content: &str) -> AppResult<Note> {
        let target = new_entry(root, relative)?;
        if let Some(parent) = target.parent() {
            fs::create_dir_all(parent)?;
        }
        let temporary = temporary_beside(&target, "denote-create")?;
        write_new(&temporary, content.as_bytes())?;
        if let Err(error) = vault_fs::rename_no_replace(&temporary, &target) {
            let _ = fs::remove_file(&temporary);
            return Err(already_exists(error, relative));
        }
        Ok(Note {
            path: relative.to_string(),
            content: content.to_string(),
            revision: revision_of(content.as_bytes()),
        })
    }

    pub fn create_folder(&self, vault_path: &str, relative: &str) -> AppResult<()> {
        let root = self.root(vault_path)?;
        let _held = self.gate.hold();
        let _lock = vault_fs::acquire_vault_control_lock(&root)?;
        let target = new_entry(&root, relative)?;
        if let Some(parent) = target.parent() {
            fs::create_dir_all(parent)?;
        }
        fs::create_dir(&target).map_err(|error| already_exists(error, relative))
    }

    pub fn rename(&self, vault_path: &str, from: &str, to: &str) -> AppResult<()> {
        let root = self.root(vault_path)?;
        let _held = self.gate.hold();
        let _lock = vault_fs::acquire_vault_control_lock(&root)?;
        let source = vault_fs::existing_entry(&root, from)?;
        let target = new_entry(&root, to)?;
        if let Some(parent) = target.parent() {
            fs::create_dir_all(parent)?;
        }
        vault_fs::rename_entry_path(&source, &target).map_err(|error| already_exists(error, to))
    }

    /// Moves an entry to the vault's trash, where the desktop app can restore it.
    pub fn trash(&self, vault_path: &str, relative: &str) -> AppResult<()> {
        let root = self.root(vault_path)?;
        let _held = self.gate.hold();
        let _lock = vault_fs::acquire_vault_control_lock(&root)?;
        vault_fs::trash_entry_locked(&self.app_db, &root, relative).map(|_| ())
    }

    /// Case-insensitive search over file names and the text of Markdown and
    /// plain-text notes.
    pub fn search(&self, vault_path: &str, query: &str) -> AppResult<Vec<SearchHit>> {
        let needle = query.trim().to_lowercase();
        if needle.is_empty() {
            return Ok(Vec::new());
        }
        let root = self.root(vault_path)?;
        let mut hits = Vec::new();
        for entry in self.entries(vault_path)? {
            if entry.is_folder {
                continue;
            }
            if entry.name.to_lowercase().contains(&needle) {
                hits.push(SearchHit {
                    path: entry.path.clone(),
                    line: 0,
                    snippet: entry.name.clone(),
                });
            }
            if is_text_name(&entry.name) && entry.size <= MAX_NOTE_BYTES {
                let Ok(text) = fs::read_to_string(root.join(&entry.path)) else {
                    continue;
                };
                for (index, line) in text.lines().enumerate() {
                    if line.to_lowercase().contains(&needle) {
                        hits.push(SearchHit {
                            path: entry.path.clone(),
                            line: index + 1,
                            snippet: line.trim().chars().take(MAX_SNIPPET_CHARS).collect(),
                        });
                        if hits.len() >= MAX_SEARCH_HITS {
                            return Ok(hits);
                        }
                    }
                }
            }
            if hits.len() >= MAX_SEARCH_HITS {
                break;
            }
        }
        Ok(hits)
    }

    /// Appends `text` to the daily note for `date` (`YYYY-MM-DD`), creating it
    /// with the frontmatter the calendar plugin writes when it is missing.
    pub fn append_daily(&self, vault_path: &str, date: &str, text: &str) -> AppResult<Note> {
        if !is_iso_date(date) {
            return Err(AppError::InvalidData("Enter a date as YYYY-MM-DD".into()));
        }
        let text = text.trim_end();
        if text.trim().is_empty() {
            return Err(AppError::InvalidData("Nothing to capture".into()));
        }
        let root = self.root(vault_path)?;
        let relative = format!("{DAILY_FOLDER}/{date}.md");
        let _held = self.gate.hold();
        let _lock = vault_fs::acquire_vault_control_lock(&root)?;
        let target = new_entry(&root, &relative)?;
        if !target.exists() {
            let content = format!("---\ntype: daily\ndate: {date}\n---\n\n{text}\n");
            return self.create_note_locked(&root, &relative, &content);
        }
        let (mut content, _) = read_text(&vault_fs::existing_entry(&root, &relative)?)?;
        if !content.is_empty() && !content.ends_with('\n') {
            content.push('\n');
        }
        content.push_str(text);
        content.push('\n');
        let temporary = temporary_beside(&target, "denote-tmp")?;
        write_new(&temporary, content.as_bytes())?;
        if let Err(error) = fs::rename(&temporary, &target) {
            let _ = fs::remove_file(&temporary);
            return Err(error.into());
        }
        Ok(Note {
            path: relative,
            revision: revision_of(content.as_bytes()),
            content,
        })
    }
}

fn is_encrypted(root: &Path) -> bool {
    !matches!(crypto::load_manifest(root), Ok(None))
}

fn is_hidden(name: &std::ffi::OsStr) -> bool {
    name.to_string_lossy().starts_with('.')
}

fn is_text_name(name: &str) -> bool {
    let lower = name.to_lowercase();
    [".md", ".markdown", ".txt"]
        .iter()
        .any(|extension| lower.ends_with(extension))
}

fn is_iso_date(date: &str) -> bool {
    let bytes = date.as_bytes();
    bytes.len() == 10
        && bytes.iter().enumerate().all(|(index, byte)| match index {
            4 | 7 => *byte == b'-',
            _ => byte.is_ascii_digit(),
        })
}

fn valid_name(name: &str) -> AppResult<&str> {
    let name = name.trim();
    if name.is_empty()
        || name.len() > 120
        || name.starts_with('.')
        || name
            .chars()
            .any(|character| character.is_control() || "/\\:*?\"<>|".contains(character))
    {
        return Err(AppError::InvalidData("Enter a valid vault name".into()));
    }
    Ok(name)
}

/// A validated path for an entry that may not exist yet. Hidden names are
/// refused so the app never creates files the desktop treats as internal.
fn new_entry(root: &Path, relative: &str) -> AppResult<PathBuf> {
    let normalized = vault_fs::normalized_relative(relative, false)?;
    if normalized
        .components()
        .any(|component| is_hidden(component.as_os_str()))
    {
        return Err(AppError::InvalidPath(relative.to_string()));
    }
    let target = root.join(normalized);
    vault_fs::ensure_no_symlinks(root, &target, true)?;
    Ok(target)
}

fn temporary_beside(target: &Path, suffix: &str) -> AppResult<PathBuf> {
    let name = target
        .file_name()
        .and_then(|name| name.to_str())
        .ok_or_else(|| AppError::InvalidPath("Invalid file name".into()))?;
    Ok(target.with_file_name(format!(".{name}.{}.{suffix}", Uuid::new_v4())))
}

fn write_new(path: &Path, bytes: &[u8]) -> AppResult<()> {
    let written = (|| -> std::io::Result<()> {
        let mut file = fs::OpenOptions::new()
            .write(true)
            .create_new(true)
            .open(path)?;
        file.write_all(bytes)?;
        file.sync_all()
    })();
    if written.is_err() {
        let _ = fs::remove_file(path);
    }
    Ok(written?)
}

fn read_text(path: &Path) -> AppResult<(String, String)> {
    let metadata = fs::metadata(path)?;
    if !metadata.is_file() {
        return Err(AppError::InvalidPath("That is not a file".into()));
    }
    if metadata.len() > MAX_NOTE_BYTES {
        return Err(AppError::UnsupportedFile(
            "This file is too large to edit on a phone".into(),
        ));
    }
    let bytes = fs::read(path)?;
    let revision = revision_of(&bytes);
    let content = String::from_utf8(bytes)
        .map_err(|_| AppError::UnsupportedFile("This file is not text".into()))?;
    Ok((content, revision))
}

fn revision_of(bytes: &[u8]) -> String {
    hex::encode(Sha256::digest(bytes))
}

fn modified_ms(metadata: &fs::Metadata) -> i64 {
    metadata
        .modified()
        .ok()
        .and_then(|time| time.duration_since(UNIX_EPOCH).ok())
        .map_or(0, |elapsed| elapsed.as_millis() as i64)
}

fn already_exists(error: std::io::Error, relative: &str) -> AppError {
    if error.kind() == std::io::ErrorKind::AlreadyExists {
        AppError::Conflict(format!("{relative} already exists"))
    } else {
        error.into()
    }
}
