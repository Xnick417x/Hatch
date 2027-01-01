// What the app asks of the engine, answered as JSON.

use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicI64, Ordering};
use std::sync::{Arc, LazyLock, Mutex, MutexGuard};

use anyhow::{Result, anyhow, bail};
use hatchzip_core::archive::edit;
use hatchzip_core::archive::names::NameEncoding;
use hatchzip_core::archive::storage::Reads;
use hatchzip_core::archive::{Damaged, Kind, PasswordNeeded, Unsupported, WrongPassword};
use hatchzip_core::engine::nested::Options;
use hatchzip_core::engine::{Activity, InPlaceLimit, Job};
use hatchzip_core::journal::{Journal, Paths};
use hatchzip_core::replace::Choices;
use hatchzip_core::session::{self, Output, SpacePlan, State};
use hatchzip_driver::{Counters, Detail, Held, Request, Update, sentence};
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};

use crate::tree::{Entry, Tree};

static NEXT_ID: AtomicI64 = AtomicI64::new(1);

fn next_id() -> i64 {
    NEXT_ID.fetch_add(1, Ordering::Relaxed)
}

struct Opened {
    // None once only the clean up is left.
    job: Mutex<Option<Job>>,
    tree: Tree,
    resuming: bool,
    // A RAR read with openrar where the engine has no RAR support.
    #[cfg(all(feature = "openrar", not(feature = "rar")))]
    rar: Option<Mutex<crate::openrar_read::Reader>>,
}

type Table<T> = LazyLock<Mutex<HashMap<i64, Arc<T>>>>;

static ARCHIVES: Table<Opened> = LazyLock::new(Default::default);
static READS: Table<Reads> = LazyLock::new(Default::default);
static TASKS: Table<TaskState> = LazyLock::new(Default::default);

pub struct TaskState {
    pub counters: Arc<Counters>,
    pub running: AtomicBool,
}

fn lock<T>(m: &Mutex<T>) -> MutexGuard<'_, T> {
    // A poisoned table is still consistent.
    m.lock().unwrap_or_else(|e| e.into_inner())
}

pub fn ok(value: impl Serialize) -> String {
    json!({ "ok": value }).to_string()
}

pub fn error(e: &anyhow::Error) -> String {
    let kind = if e.is::<PasswordNeeded>() {
        "password_needed"
    } else if e.is::<WrongPassword>() {
        "wrong_password"
    } else if e.is::<Unsupported>() {
        "unsupported"
    } else if e.is::<Damaged>() {
        "damaged"
    } else {
        "failed"
    };
    let detail = detail_json(Detail::of(e).as_ref());
    json!({ "error": { "kind": kind, "message": sentence(&format!("{e:#}")), "detail": detail } })
        .to_string()
}

// {"code": "noSpace", "more": 123} and so on; null when there is none.
pub fn detail_json(d: Option<&Detail>) -> Value {
    match d {
        None => Value::Null,
        Some(Detail::NoSpace(more)) => json!({ "code": "noSpace", "more": more }),
        Some(Detail::PasswordNeeded) => json!({ "code": "passwordNeeded" }),
        Some(Detail::WrongPassword) => json!({ "code": "wrongPassword" }),
        Some(Detail::MissingPart(name)) => json!({ "code": "missingPart", "name": name }),
        Some(Detail::CutShort) => json!({ "code": "cutShort" }),
        Some(Detail::Damaged) => json!({ "code": "damaged" }),
        Some(Detail::RefusedName) => json!({ "code": "refusedName" }),
        Some(Detail::Unsupported) => json!({ "code": "unsupported" }),
        Some(Detail::OutputMissing(false)) => json!({ "code": "outputMissing" }),
        Some(Detail::OutputMissing(true)) => json!({ "code": "restoreInterrupted" }),
        Some(Detail::CaseClash) => json!({ "code": "caseClash" }),
    }
}

pub fn reply<T: Serialize>(r: Result<T>) -> String {
    match r {
        Ok(v) => ok(v),
        Err(e) => error(&e),
    }
}

fn text(p: &Path) -> String {
    p.to_string_lossy().into_owned()
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Info {
    pub version: &'static str,
    pub rar: bool,
}

// Progress folders of archives other apps handed over open, one per link.
static HELD_DIR: Mutex<Option<PathBuf>> = Mutex::new(None);

// Called once at app start with its files folder.
pub fn init(state_dir: &str) -> Info {
    if !state_dir.is_empty() {
        session::set_state_dir(PathBuf::from(state_dir));
        *lock(&HELD_DIR) = Some(Path::new(state_dir).join("held"));
        // The app deletes another app's archive once a run has emptied it.
        session::front_end_deletes_archives();
    }
    Info {
        version: env!("CARGO_PKG_VERSION"),
        rar: cfg!(feature = "rar"),
    }
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Located {
    pub primary: String,
    pub has_progress: bool,
    pub journal: String,
    pub default_output: String,
}

// Finds the first volume and progress file without opening.
pub fn locate(path: &str) -> Result<Located> {
    let (primary, paths) = session::locate(Path::new(path))?;
    Ok(Located {
        default_output: text(&session::default_output(&primary)),
        has_progress: paths.exists(),
        journal: text(&paths.journal),
        primary: text(&primary),
    })
}

// Polled while open reads a compressed tar in full.
pub fn reads_new() -> i64 {
    let id = next_id();
    lock(&READS).insert(id, Arc::new(Reads::default()));
    id
}

pub fn reads_get(id: i64) -> [i64; 2] {
    match lock(&READS).get(&id) {
        Some(r) => [
            r.done.load(Ordering::Relaxed) as i64,
            r.total.load(Ordering::Relaxed) as i64,
        ],
        None => [0, 0],
    }
}

// Ends the open that counts into `id`; it fails with an error.
pub fn reads_stop(id: i64) {
    if let Some(r) = lock(&READS).get(&id) {
        r.stop();
    }
}

pub fn reads_free(id: i64) {
    lock(&READS).remove(&id);
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Opening {
    pub handle: i64,
    pub primary: String,
    // Like game.7z.001 (+4 more parts) for a split archive.
    pub name: String,
    pub parts: Vec<String>,
    pub format: String,
    // fresh, resume or orphan (only clean up left).
    pub state: &'static str,
    pub encrypted: bool,
    // So extracting needn't ask for it again.
    pub password: Option<String>,
    // A kept half-extracted archive stays kept.
    pub keeps_archive: bool,
    // Archive-named folder, or where an earlier run was going.
    pub output: String,
    // Beside the archive if it has one top item.
    pub here_output: String,
    pub single_root: bool,
    pub archive_size: u64,
    pub total_size: u64,
    pub remaining_size: u64,
    pub item_count: u64,
    pub file_count: u64,
    // Such as a solid RAR, which can't go in place.
    pub in_place_refusal: Option<String>,
    // Names the refusal for the app's own translated text.
    pub in_place_cause: Option<&'static str>,
    // How names not marked UTF-8 were read, e.g. "cp932"; None when all are.
    pub name_encoding: Option<&'static str>,
}

// Opens read-only; a password problem is its own error kind.
pub fn open(path: &str, password: Option<String>, reads: i64) -> Result<Opening> {
    open_named(path, password, None, reads)
}

// `names` reads a ZIP's non-UTF-8 names that way, e.g. "cp932"; None detects.
pub fn open_named(
    path: &str,
    password: Option<String>,
    names: Option<&str>,
    reads: i64,
) -> Result<Opening> {
    #[cfg(all(feature = "openrar", not(feature = "rar")))]
    if crate::foss_rar::is_rar(Path::new(path)) {
        return open_rar(path, password);
    }
    let names = names.map(encoding).transpose()?;
    let reads = lock(&READS)
        .get(&reads)
        .cloned()
        .unwrap_or_else(|| Arc::new(Reads::default()));
    let (primary, paths) = session::locate(Path::new(path))?;
    let given = password.clone();
    let (state, used) = session::open_encrypted_noting(
        &primary,
        &paths,
        Output::Default,
        None,
        false,
        password,
        names,
        Default::default(),
        &reads,
        |_| None,
        |_, _| {},
    )?;
    let default = session::default_output(&primary);
    let (job, journal, output, state_name) = match state {
        State::Fresh(job, out) => (Some(job), None, out, "fresh"),
        State::Resume(job, journal) => {
            let out = journal.output.clone();
            (Some(job), Some(journal), out, "resume")
        }
        State::Orphan(journal) => {
            let out = journal.output.clone();
            (None, Some(journal), out, "orphan")
        }
    };
    let tree = Tree::new(job.as_ref());
    let single_root = journal.is_none() && job.as_ref().is_some_and(session::single_root);
    let here_output = match default.parent() {
        Some(next_to) if single_root => next_to.to_path_buf(),
        _ => output.clone(),
    };
    let parts = match &job {
        Some(j) => j.storage.parts().iter().map(|p| text(&p.path)).collect(),
        None => journal
            .as_ref()
            .map(|j| j.parts.iter().map(|p| text(&p.0)).collect())
            .unwrap_or_default(),
    };
    let limit = job.as_ref().and_then(Job::in_place_limit);
    let opening = Opening {
        handle: next_id(),
        primary: text(&primary),
        name: match &job {
            Some(j) => session::display_name(j),
            None => primary
                .file_name()
                .map(|n| n.to_string_lossy().into_owned())
                .unwrap_or_default(),
        },
        parts,
        format: match (&job, &journal) {
            (Some(j), _) => j.format_name.to_string(),
            (None, Some(j)) => j.format.to_string(),
            _ => String::new(),
        },
        state: state_name,
        encrypted: job.as_ref().is_some_and(Job::encrypted),
        password: used.or(given),
        keeps_archive: journal.as_ref().is_some_and(|j| j.keep),
        output: text(&output),
        here_output: text(&here_output),
        single_root,
        archive_size: job.as_ref().map_or(0, |j| j.storage.original_len()),
        total_size: match &journal {
            Some(j) => j.total_size,
            None => job.as_ref().map_or(0, Job::remaining_size),
        },
        remaining_size: job.as_ref().map_or(0, Job::remaining_size),
        item_count: job.as_ref().map_or(0, |j| j.item_count() as u64),
        file_count: tree.files(),
        in_place_refusal: limit.as_ref().map(|(_, why)| why.clone()),
        in_place_cause: limit.as_ref().and_then(|(cause, _)| cause_name(cause)),
        name_encoding: job.as_ref().and_then(Job::name_encoding).map(|e| e.name()),
    };
    lock(&ARCHIVES).insert(
        opening.handle,
        Arc::new(Opened {
            job: Mutex::new(job),
            tree,
            resuming: journal.is_some(),
            #[cfg(all(feature = "openrar", not(feature = "rar")))]
            rar: None,
        }),
    );
    Ok(opening)
}

// None where the app has no text of its own and shows the English one.
fn cause_name(cause: &InPlaceLimit) -> Option<&'static str> {
    Some(match cause {
        InPlaceLimit::Volumes => "parts",
        InPlaceLimit::HardLink => "hardLink",
        InPlaceLimit::AmbiguousZipIndex => "zipIndex",
        InPlaceLimit::Format("rar") => "rar",
        InPlaceLimit::Format("tar") => "tar",
        InPlaceLimit::Format("rpm") => "rpm",
        InPlaceLimit::Format("iso" | "dmg") => "disk",
        InPlaceLimit::Format("zip") => "zip",
        InPlaceLimit::Format("tar.xz" | "xz" | "tar.zst" | "zst") => "stream",
        InPlaceLimit::Format(_) | InPlaceLimit::Held => return None,
    })
}

// A RAR archive opened with openrar: browsed and extracted with the archive kept.
#[cfg(all(feature = "openrar", not(feature = "rar")))]
fn open_rar(path: &str, password: Option<String>) -> Result<Opening> {
    use crate::foss_rar;
    let (primary, parts) = foss_rar::volumes(Path::new(path));
    let reader = crate::openrar_read::Reader::open(&primary, password.as_deref())?;
    let entries = reader.entries();
    let tree = Tree::from_items(entries.iter().map(|e| (e.path.as_str(), e.dir, e.link.is_some(), e.size, e.mtime)));
    let single_root = tree.list("").is_some_and(|top| top.len() == 1);
    let output = foss_rar::default_output(&primary);
    let here_output = match primary.parent() {
        Some(next_to) if single_root => next_to.to_path_buf(),
        _ => output.clone(),
    };
    let total: u64 = entries.iter().filter(|e| !e.dir).map(|e| e.size).sum();
    let first = primary.file_name().map(|n| n.to_string_lossy().into_owned()).unwrap_or_default();
    let opening = Opening {
        handle: next_id(),
        primary: text(&primary),
        name: match parts.len() {
            1 => first,
            n => format!("{first} (+{} more parts)", n - 1),
        },
        parts: parts.iter().map(|p| text(p)).collect(),
        format: "rar".into(),
        state: "fresh",
        encrypted: password.is_some() || entries.iter().any(|e| e.encrypted),
        password,
        keeps_archive: false,
        output: text(&output),
        here_output: text(&here_output),
        single_root,
        archive_size: parts.iter().filter_map(|p| std::fs::metadata(p).ok()).map(|m| m.len()).sum(),
        total_size: total,
        remaining_size: total,
        item_count: entries.len() as u64,
        file_count: tree.files(),
        in_place_refusal: Some(foss_rar::KEEP_ONLY.to_string()),
        in_place_cause: None,
        name_encoding: None,
    };
    lock(&ARCHIVES).insert(
        opening.handle,
        Arc::new(Opened {
            job: Mutex::new(None),
            tree,
            resuming: false,
            rar: Some(Mutex::new(reader)),
        }),
    );
    Ok(opening)
}

fn opened(handle: i64) -> Result<Arc<Opened>> {
    lock(&ARCHIVES)
        .get(&handle)
        .cloned()
        .ok_or_else(|| anyhow!("the archive was closed; open it again"))
}

pub fn list(handle: i64, dir: &str) -> Result<Vec<Entry>> {
    opened(handle)?
        .tree
        .list(dir)
        .ok_or_else(|| anyhow!("the archive has no folder {dir}"))
}

pub fn search(handle: i64, query: &str, limit: usize) -> Result<Vec<Entry>> {
    Ok(opened(handle)?.tree.search(query, limit))
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Inside {
    pub items: Vec<InsideItem>,
    // Why it was not read, in English.
    pub skipped: Option<String>,
}

#[derive(Serialize)]
pub struct InsideItem {
    // Archives further in are joined with "!/".
    pub path: String,
    pub dir: bool,
    pub size: u64,
}

// Archives inside archives are read this deep.
const INSIDE_DEPTH: u8 = 4;

// What an archive inside this one holds; nothing is written. At most 30 seconds.
pub fn look_inside(handle: i64, entry_path: &str) -> Result<Inside> {
    let opened = opened(handle)?;
    let guard = lock(&opened.job);
    let job = guard
        .as_ref()
        .ok_or_else(|| anyhow!("this archive can't be searched for archives inside it"))?;
    let rows = job.list_nested(Path::new(""), Options { depth: INSIDE_DEPTH, all: false })?;
    let own = format!("!/{entry_path}");
    let below = format!("{own}!/");
    let mut inside = Inside { items: Vec::new(), skipped: None };
    for row in rows {
        let path = text(&row.item.path);
        if path == own {
            inside.skipped = row.skipped;
        } else if let Some(rest) = path.strip_prefix(&below) {
            inside.items.push(InsideItem {
                path: rest.to_string(),
                dir: row.item.kind == Kind::Dir,
                size: row.item.size,
            });
        }
    }
    Ok(inside)
}

// Extracts one file without changing the archive.
pub fn extract_entry(handle: i64, entry_path: &str, dest_path: &str) -> Result<String> {
    let opened = opened(handle)?;
    #[cfg(all(feature = "openrar", not(feature = "rar")))]
    if let Some(rar) = &opened.rar {
        crate::foss_rar::extract_entry(&lock(rar), entry_path, Path::new(dest_path))?;
        return Ok(dest_path.to_string());
    }
    let guard = lock(&opened.job);
    let job = guard
        .as_ref()
        .ok_or_else(|| anyhow!("this archive has no remaining entries to extract"))?;
    job.extract_entry(entry_path, Path::new(dest_path))?;
    Ok(dest_path.to_string())
}

#[derive(Deserialize)]
struct Pick {
    path: String,
    dest: PathBuf,
}

// Extracts several files and folders in one pass; picks is JSON `[{path, dest}]`.
pub fn extract_selected(handle: i64, picks: &str, op_id: i64) -> Result<u64> {
    let op = crate::compress::state_for(op_id);
    let picks: Vec<Pick> = serde_json::from_str(picks)?;
    let picks: Vec<(String, PathBuf)> = picks.into_iter().map(|p| (p.path, p.dest)).collect();
    let opened = opened(handle)?;
    #[cfg(all(feature = "openrar", not(feature = "rar")))]
    if let Some(rar) = &opened.rar {
        return crate::foss_rar::extract_selected(&lock(rar), &picks, &|n| op.advance(n));
    }
    let guard = lock(&opened.job);
    let job = guard
        .as_ref()
        .ok_or_else(|| anyhow!("this archive has no remaining entries to extract"))?;
    job.extract_selected(&picks, &|n| op.advance(n))
}

// Closes the archive's files before an extract.
pub fn close(handle: i64) {
    lock(&ARCHIVES).remove(&handle);
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Plan {
    pub free: u64,
    pub needed: u64,
    pub keep_free: u64,
    pub fits: bool,
    pub free_after: u64,
    pub keep_archive: bool,
    pub normal_needs: u64,
    pub in_place_needs: u64,
    pub normal_fits: bool,
    pub in_place_fits: bool,
    // The in-place figure is worked out, not measured (one-frame tar.zst).
    pub in_place_estimated: bool,
    pub either: bool,
    pub reclaims: bool,
    pub solid_block_bound: bool,
    pub archive_kept_whole: bool,
    // One file holds the space until all of it is out: its size and parts.
    pub file_bound_size: Option<u64>,
    pub file_bound_parts: usize,
    // Why this mode can't be used; fits is false then.
    pub refusal: Option<String>,
    // Up to 200 files already at the output's paths.
    pub existing: Vec<String>,
    pub existing_count: u64,
}

impl From<&SpacePlan> for Plan {
    fn from(p: &SpacePlan) -> Self {
        Self {
            free: p.free,
            needed: p.needed,
            keep_free: p.keep_free,
            fits: p.fits,
            free_after: p.free_after,
            keep_archive: p.keep_archive,
            normal_needs: p.normal_needs,
            in_place_needs: p.in_place_needs,
            normal_fits: p.normal_fits(),
            in_place_fits: p.in_place_fits(),
            in_place_estimated: p.in_place_estimated,
            either: p.either,
            reclaims: p.reclaims,
            solid_block_bound: p.solid_block_bound,
            archive_kept_whole: p.archive_kept_whole,
            file_bound_size: p.file_bound.as_ref().map(|b| b.size),
            file_bound_parts: p.file_bound.as_ref().map_or(0, |b| b.parts),
            refusal: None,
            existing: Vec::new(),
            existing_count: 0,
        }
    }
}

// Space needed, with or without the archive.
pub fn plan(handle: i64, output: &str, keep_archive: bool, keep_free: u64) -> Result<Plan> {
    let opened = opened(handle)?;
    #[cfg(all(feature = "openrar", not(feature = "rar")))]
    if let Some(rar) = &opened.rar {
        return plan_rar(&lock(rar), &std::path::absolute(output)?, keep_archive, keep_free);
    }
    let job = lock(&opened.job);
    let Some(job) = job.as_ref() else {
        bail!("everything in this archive is already extracted")
    };
    let out = std::path::absolute(output)?;
    let mut plan = Plan::from(&session::plan(
        job,
        &out,
        opened.resuming,
        keep_free,
        keep_archive,
    )?);
    if !keep_archive && let Some(why) = job.in_place_refusal() {
        plan.fits = false;
        plan.refusal = Some(sentence(&format!(
            "{why}. Turn on \"Keep the archive\" to extract it"
        )));
    }
    if !opened.resuming {
        let found = session::existing(job, &out)?;
        plan.existing_count = found.len() as u64;
        plan.existing = found.iter().take(200).map(|p| text(p)).collect();
    }
    Ok(plan)
}

#[derive(Deserialize)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum TaskRequest {
    #[serde(rename_all = "camelCase")]
    Extract {
        archive: String,
        output: Option<String>,
        keep_free: u64,
        #[serde(default)]
        verify_first: bool,
        #[serde(default)]
        keep_archive: bool,
        password: Option<String>,
        #[serde(default)]
        here: bool,
        #[serde(default)]
        wait_for_space: bool,
        #[serde(default)]
        name_encoding: Option<String>,
        // A content:// archive: a file number the app gives up, and its name.
        #[serde(default)]
        held_fd: Option<i32>,
        #[serde(default)]
        held_name: Option<String>,
        // Number names that differ only in case instead of refusing them.
        #[serde(default)]
        keep_case_twins: bool,
        // One of several archives going into the same folder.
        #[serde(default)]
        merge: bool,
    },
    Test {
        archive: String,
        password: Option<String>,
    },
    #[serde(rename_all = "camelCase")]
    Restore {
        archive: String,
        #[serde(default)]
        password: Option<String>,
        #[serde(default)]
        held_fd: Option<i32>,
        #[serde(default)]
        held_name: Option<String>,
    },
}

impl From<TaskRequest> for Request {
    fn from(r: TaskRequest) -> Self {
        match r {
            TaskRequest::Extract {
                archive,
                output,
                keep_free,
                verify_first,
                keep_archive,
                password,
                here,
                wait_for_space,
                name_encoding,
                merge,
                ..
            } => Request::Extract {
                archive: archive.into(),
                output: output.map(PathBuf::from),
                keep_free,
                verify_first,
                keep_archive,
                password,
                here,
                wait_for_space,
                names: name_encoding.and_then(|n| n.parse().ok()),
                held: None,
                merge,
            },
            TaskRequest::Test { archive, password } => Request::Test {
                archive: archive.into(),
                password,
            },
            TaskRequest::Restore {
                archive, password, ..
            } => Request::Restore {
                archive: archive.into(),
                password,
                held: None,
            },
        }
    }
}

// The space a kept-archive RAR extract needs; in place is refused.
#[cfg(all(feature = "openrar", not(feature = "rar")))]
fn plan_rar(reader: &crate::openrar_read::Reader, out: &Path, keep_archive: bool, keep_free: u64) -> Result<Plan> {
    let (needed, existing) = crate::foss_rar::needed_and_existing(reader, out);
    let free = crate::foss_rar::free_space(out)?;
    let normal_fits = free >= needed.saturating_add(keep_free);
    Ok(Plan {
        free,
        needed,
        keep_free,
        fits: normal_fits && keep_archive,
        free_after: free.saturating_sub(needed),
        keep_archive,
        normal_needs: needed,
        in_place_needs: needed,
        normal_fits,
        in_place_fits: false,
        in_place_estimated: false,
        either: false,
        reclaims: false,
        solid_block_bound: false,
        archive_kept_whole: true,
        file_bound_size: None,
        file_bound_parts: 0,
        refusal: (!keep_archive).then(|| {
            sentence(&format!("{}. Turn on \"Keep the archive\" to extract it", crate::foss_rar::KEEP_ONLY))
        }),
        existing_count: existing.len() as u64,
        existing: existing.iter().take(200).map(|p| text(p)).collect(),
    })
}

pub fn parse_request(json: &str) -> Result<Request> {
    parse_task(json).map(|(request, _)| request)
}

// The app gave this file number up, so an unread request must still close it.
fn close_stray_fd(json: &str) {
    let fd = serde_json::from_str::<serde_json::Value>(json)
        .ok()
        .and_then(|v| v.get("heldFd")?.as_i64())
        .and_then(|fd| i32::try_from(fd).ok())
        .filter(|fd| *fd > 2);
    if let Some(fd) = fd {
        // SAFETY: the app detached this number for the engine, which now owns it.
        drop(unsafe { <std::fs::File as std::os::fd::FromRawFd>::from_raw_fd(fd) });
    }
}

// A request and whether it keeps names that differ only in case.
pub fn parse_task(json: &str) -> Result<(Request, bool)> {
    let r: TaskRequest = serde_json::from_str(json).map_err(|e| {
        close_stray_fd(json);
        anyhow!("the app sent a request the engine can't read: {e}")
    })?;
    let twins = matches!(r, TaskRequest::Extract { keep_case_twins: true, .. });
    let given = match &r {
        TaskRequest::Extract {
            archive,
            held_fd: Some(fd),
            held_name,
            ..
        }
        | TaskRequest::Restore {
            archive,
            held_fd: Some(fd),
            held_name,
            ..
        } => Some((archive.clone(), *fd, held_name.clone())),
        _ => None,
    };
    let mut request: Request = r.into();
    if let Some((link, fd, name)) = given {
        // SAFETY: the app detached this number for the engine, which now owns it.
        let file = unsafe { <std::fs::File as std::os::fd::FromRawFd>::from_raw_fd(fd) };
        let held = held(&link, file, name.as_deref())?;
        match &mut request {
            Request::Extract { held: h, .. } | Request::Restore { held: h, .. } => {
                *h = Some(held)
            }
            Request::Test { .. } => {}
        }
    }
    Ok((request, twins))
}

fn held(link: &str, file: std::fs::File, name: Option<&str>) -> Result<Held> {
    if !file.metadata()?.is_file() {
        bail!("this file is not on this phone. Copy the archive to this phone first");
    }
    let own = held_dir(link)?;
    // A share under a new link finds the run paused on this same file.
    let run_dir = if began(&own).is_some() { own.clone() } else { run_of_file(&own, &file).unwrap_or(own) };
    // A run under way keeps the name it began with, which its journal records.
    let name = match began(&run_dir) {
        Some(began) => began,
        None => name.filter(|n| !n.is_empty()).unwrap_or("archive").to_string(),
    };
    std::fs::create_dir_all(&run_dir)?;
    std::fs::write(run_dir.join(HELD_NAME), &name)?;
    let in_place = cuttable(&file);
    Ok(Held {
        file: Arc::new(file),
        name: PathBuf::from(name),
        run_dir,
        in_place,
    })
}

// Writable, on ext4 or f2fs, where file numbers last; the engine asks too.
fn cuttable(file: &std::fs::File) -> bool {
    use std::os::fd::AsRawFd;
    // SAFETY: F_GETFL only reads the flags of a descriptor `file` owns.
    let flags = unsafe { libc::fcntl(file.as_raw_fd(), libc::F_GETFL) };
    if flags < 0 || flags & libc::O_ACCMODE != libc::O_RDWR || flags & libc::O_APPEND != 0 {
        return false;
    }
    let mut fs: libc::statfs = unsafe { std::mem::zeroed() };
    // SAFETY: fstatfs fills `fs` for a descriptor `file` owns.
    let typed = unsafe { libc::fstatfs(file.as_raw_fd(), &mut fs) } == 0;
    typed && matches!(fs.f_type as i64, 0xEF53 | 0xF2F5_2010)
}

const HELD_NAME: &str = "name";

// The name a run in `run_dir` began with, while its journal is there.
fn began(run_dir: &Path) -> Option<String> {
    let name = std::fs::read_to_string(run_dir.join(HELD_NAME)).ok()?;
    Paths::held(Path::new(&name), run_dir).exists().then_some(name)
}

// Another link's paused run on `file`, by the inode its identity records.
fn run_of_file(own: &Path, file: &std::fs::File) -> Option<PathBuf> {
    use std::os::unix::fs::MetadataExt;
    let ino = file.metadata().ok()?.ino();
    std::fs::read_dir(own.parent()?).ok()?.flatten().map(|e| e.path()).find(|dir| {
        let recorded = std::fs::read(dir.join("identity")).ok().and_then(|b| serde_json::from_slice::<Value>(&b).ok());
        let Some(recorded) = recorded.filter(|v| dir != own && v["file"].as_u64() == Some(ino)) else { return false };
        began(dir).is_some_and(|name| holds_sample(file, &recorded, &Paths::held(Path::new(&name), dir)))
    })
}

// File numbers are used again, so the bytes the run left alone must still be there too.
fn holds_sample(file: &std::fs::File, recorded: &Value, paths: &Paths) -> bool {
    use sha2::Digest;
    use std::os::unix::fs::FileExt;
    let Some(near) = recorded.get("near") else { return true };
    let (Some(at), Some(len)) = (near["at"].as_u64(), near["len"].as_u64()) else { return true };
    // Larger than any sample the engine takes.
    if len > 1 << 20 {
        return true;
    }
    let mut bytes = vec![0; len as usize];
    if file.read_exact_at(&mut bytes, at).is_err() {
        // Only a run that got to the end cuts these bytes away.
        let head = std::fs::read(&paths.journal).ok();
        let journal = head.and_then(|b| serde_json::Deserializer::from_slice(&b).into_iter::<Value>().next()?.ok());
        return journal.is_some_and(|j| j["done"] == json!(true));
    }
    near["sha256"] == json!(sha2::Sha256::digest(&bytes).to_vec())
}

// The progress folder of the archive at `link`, named after it.
fn held_dir(link: &str) -> Result<PathBuf> {
    let Some(dir) = lock(&HELD_DIR).clone() else {
        bail!("the engine has no folder for its progress files");
    };
    let mut h: u64 = 0xcbf2_9ce4_8422_2325;
    for b in link.bytes() {
        h ^= u64::from(b);
        h = h.wrapping_mul(0x0100_0000_01b3);
    }
    Ok(dir.join(format!("{h:016x}")))
}

// Working, for a run that keeps no progress to continue from.
fn working_unsaved(output: &Path) -> Value {
    let mut v = update_json(&Update::Working { output: output.to_path_buf(), keep: true, block: 0 });
    v["saves"] = json!(false);
    v
}

// An update as the app reads it.
pub fn update_json(u: &Update) -> Value {
    match u {
        Update::Checking => json!({ "type": "checking" }),
        Update::Unlocked(p) => json!({ "type": "unlocked", "password": p }),
        Update::Planned(p) => json!({ "type": "planned", "plan": Plan::from(p) }),
        Update::NoSpace(p) => json!({ "type": "no_space", "plan": Plan::from(p) }),
        Update::Verifying => json!({ "type": "verifying" }),
        Update::Working { output, keep, block } => {
            json!({ "type": "working", "output": text(output), "keep": keep, "block": block })
        }
        Update::Paused => json!({ "type": "paused" }),
        Update::WaitingForSpace(missing) => json!({ "type": "waitingForSpace", "missing": missing }),
        Update::Extracted { output, keep } => {
            json!({ "type": "extracted", "output": text(output), "keep": keep })
        }
        Update::Tested(n) => json!({ "type": "tested", "entries": n }),
        Update::Restored {
            entries,
            output,
            kept,
            set_aside,
            left,
        } => json!({
            "type": "restored",
            "entries": entries,
            "output": text(output),
            "kept": kept,
            "setAside": set_aside,
            "changed": left.changed,
            "unchecked": left.unchecked,
            "leftNames": left.names,
        }),
        Update::Failed(f) => json!({
            "type": "failed",
            "message": f.message,
            "resumable": f.resumable,
            "detail": detail_json(f.detail.as_ref()),
        }),
    }
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct ReplaceQuestion {
    existing: Vec<String>,
    output: String,
    removes_archive: bool,
}

#[derive(Deserialize, Default)]
struct ReplaceAnswer {
    #[serde(default)]
    keep: Vec<String>,
    #[serde(default)]
    both: Vec<String>,
}

pub fn replace_question(existing: &[PathBuf], output: &Path, removes_archive: bool) -> String {
    serde_json::to_string(&ReplaceQuestion {
        existing: existing.iter().map(|p| text(p)).collect(),
        output: text(output),
        removes_archive,
    })
    .unwrap_or_default()
}

// Unlisted files are replaced; None cancels.
pub fn replace_answer(json: &str) -> Option<Choices> {
    let a: ReplaceAnswer = serde_json::from_str(json).ok()?;
    Some(Choices {
        keep: a.keep.into_iter().map(PathBuf::from).collect(),
        both: a.both.into_iter().map(PathBuf::from).collect(),
    })
}

// Task callbacks: JNI in lib.rs, a recorder in tests.
pub trait Listener {
    fn update(&mut self, json: &str);
    fn ask_password(&mut self, wrong: bool) -> Option<String>;
    fn confirm_replace(&mut self, question: &str) -> Option<String>;
}

pub fn task_new() -> (i64, Arc<TaskState>) {
    let state = Arc::new(TaskState {
        counters: Arc::new(Counters::default()),
        running: AtomicBool::new(true),
    });
    let id = next_id();
    lock(&TASKS).insert(id, state.clone());
    (id, state)
}

// Runs a request to its end on this thread.
pub fn task_run(request: &Request, state: &TaskState, listener: &mut dyn Listener) {
    task_run_with(request, false, state, listener)
}

// [`task_run`], numbering names that differ only in case when `twins` is set.
pub fn task_run_with(request: &Request, twins: bool, state: &TaskState, listener: &mut dyn Listener) {
    if twins {
        return hatchzip_core::renames::keep_case_twins(|| task_run_inner(request, state, listener));
    }
    task_run_inner(request, state, listener)
}

fn task_run_inner(request: &Request, state: &TaskState, listener: &mut dyn Listener) {
    #[cfg(all(feature = "openrar", not(feature = "rar")))]
    if let Request::Extract { archive, held: None, .. } | Request::Test { archive, .. } = request
        && crate::foss_rar::is_rar(archive)
    {
        run_rar(request, state, listener);
        state.running.store(false, Ordering::Release);
        return;
    }
    // The callbacks share the listener on this thread via RefCell.
    let listener = std::cell::RefCell::new(listener);
    let fallback_failed: std::cell::RefCell<Option<Update>> = std::cell::RefCell::new(None);
    // Fallback only for archives the engine can't open.
    let got_past_open = std::cell::Cell::new(false);
    let can_fallback = matches!(request, Request::Extract { archive, held: None, .. } if crate::compress::is_compressed_tar(archive));
    let send = |u: Update| {
        if matches!(
            &u,
            Update::Unlocked(_)
                | Update::Planned(_)
                | Update::NoSpace(_)
                | Update::Verifying
                | Update::Working { .. }
        ) {
            got_past_open.set(true);
        }
        if can_fallback && !got_past_open.get() && matches!(&u, Update::Failed(f) if !f.resumable) {
            *fallback_failed.borrow_mut() = Some(u);
            return;
        }
        listener.borrow_mut().update(&update_json(&u).to_string());
    };
    let mut ask = |wrong: bool| {
        got_past_open.set(true);
        listener.borrow_mut().ask_password(wrong)
    };
    let mut confirm = |found: &[PathBuf], out: &Path, removes: bool| {
        got_past_open.set(true);
        let q = replace_question(found, out, removes);
        listener
            .borrow_mut()
            .confirm_replace(&q)
            .and_then(|a| replace_answer(&a))
    };
    hatchzip_driver::run(request, &state.counters, &send, &mut ask, &mut confirm);
    // A held run that ended keeps nothing in its progress folder.
    if let Request::Extract { held: Some(h), .. } | Request::Restore { held: Some(h), .. } = request
        && !h.paths().exists()
    {
        let _ = std::fs::remove_dir_all(&h.run_dir);
    }
    match (fallback_failed.into_inner(), request) {
        (Some(original_fail), Request::Extract { archive, output, here, .. }) => {
            let dest = output.clone().unwrap_or_else(|| {
                if *here {
                    archive
                        .parent()
                        .unwrap_or_else(|| Path::new("."))
                        .to_path_buf()
                } else {
                    session::default_output(archive)
                }
            });
            listener.borrow_mut().update(&working_unsaved(&dest).to_string());
            match crate::compress::extract_compressed_tar_fallback(archive, &dest, &state.counters)
            {
                Ok(true) => listener.borrow_mut().update(
                    &update_json(&Update::Extracted {
                        output: dest,
                        keep: true,
                    })
                    .to_string(),
                ),
                Ok(false) => listener
                    .borrow_mut()
                    .update(&update_json(&Update::Paused).to_string()),
                Err(_) => listener
                    .borrow_mut()
                    .update(&update_json(&original_fail).to_string()),
            }
        }
        (Some(original_fail), _) => {
            listener
                .borrow_mut()
                .update(&update_json(&original_fail).to_string());
        }
        (None, _) => {}
    }
    state.running.store(false, Ordering::Release);
}

// A RAR extract or test with openrar: the archive is kept whatever was asked, updates as the engine sends them.
#[cfg(all(feature = "openrar", not(feature = "rar")))]
fn run_rar(request: &Request, state: &TaskState, listener: &mut dyn Listener) {
    use hatchzip_driver::{Detail, Failure};
    let (Request::Extract { archive, password, .. } | Request::Test { archive, password }) = request else { return };
    let send = |listener: &mut dyn Listener, u: Update| listener.update(&update_json(&u).to_string());
    let fail = |listener: &mut dyn Listener, message: String, detail: Option<Detail>| {
        send(listener, Update::Failed(Failure { message, resumable: false, detail }))
    };
    let what = if matches!(request, Request::Test { .. }) { "Test" } else { "Extraction" };
    let cancelled = format!("{what} cancelled. The archive was not modified.");
    send(listener, Update::Checking);
    let (primary, _) = crate::foss_rar::volumes(archive);
    let mut typed = password.clone();
    let mut asked = false;
    let reader = loop {
        match crate::openrar_read::Reader::open(&primary, typed.as_deref()) {
            Ok(r) => break r,
            Err(e) => match Detail::of(&e) {
                Some(Detail::PasswordNeeded | Detail::WrongPassword) => {
                    let wrong = typed.is_some();
                    match listener.ask_password(wrong) {
                        Some(p) => {
                            typed = Some(p);
                            asked = true;
                        }
                        None => return fail(listener, cancelled, Detail::of(&e)),
                    }
                }
                detail => return fail(listener, sentence(&format!("{e:#}")), detail),
            },
        }
    };
    if asked && let Some(p) = &typed {
        send(listener, Update::Unlocked(p.clone()));
    }
    let counters = &state.counters;
    let on_bytes = |n: u64| {
        if counters.stop.load(Ordering::Relaxed) {
            return Err(std::io::Error::other("Cancelled"));
        }
        counters.done.fetch_add(n, Ordering::Relaxed);
        Ok(())
    };
    let Request::Extract { output, keep_free, here, .. } = request else {
        counters.total.store(reader.entries().iter().map(|e| e.size).sum(), Ordering::Relaxed);
        counters.done.store(0, Ordering::Relaxed);
        send(listener, Update::Verifying);
        return match crate::foss_rar::test_all(&reader, &on_bytes) {
            Ok(()) => send(listener, Update::Tested(reader.entries().len())),
            Err(_) if counters.stop.load(Ordering::Relaxed) => send(listener, Update::Paused),
            Err(e) => fail(listener, sentence(&format!("{e:#}")), Detail::of(&e)),
        };
    };
    let single_root = Tree::from_items(reader.entries().iter().map(|e| (e.path.as_str(), e.dir, false, 0, None)))
        .list("")
        .is_some_and(|top| top.len() == 1);
    let out = match output {
        Some(o) => o.clone(),
        None => match primary.parent() {
            Some(p) if *here && single_root => p.to_path_buf(),
            _ => crate::foss_rar::default_output(&primary),
        },
    };
    let (needed, found) = crate::foss_rar::needed_and_existing(&reader, &out);
    let free = crate::foss_rar::free_space(&out).unwrap_or(u64::MAX);
    if free < needed.saturating_add(*keep_free) {
        let more = needed.saturating_add(*keep_free) - free;
        let message = format!("Not enough space: {more} more bytes are needed");
        return fail(listener, sentence(&message), Some(Detail::NoSpace(Some(more))));
    }
    let choices = if found.is_empty() {
        Default::default()
    } else {
        match listener.confirm_replace(&replace_question(&found, &out, false)).and_then(|a| replace_answer(&a)) {
            Some(c) => c,
            None => return fail(listener, cancelled, None),
        }
    };
    counters.total.store(needed, Ordering::Relaxed);
    counters.done.store(0, Ordering::Relaxed);
    counters.archive.store(0, Ordering::Relaxed);
    listener.update(&working_unsaved(&out).to_string());
    match crate::foss_rar::extract_all(&reader, &out, &choices, &on_bytes) {
        Ok((_, refused)) => match crate::foss_rar::left_out(&refused) {
            Some(why) => fail(listener, sentence(&why), None),
            None => send(listener, Update::Extracted { output: out, keep: true }),
        },
        Err(_) if counters.stop.load(Ordering::Relaxed) => send(listener, Update::Paused),
        Err(e) => fail(listener, sentence(&format!("{e:#}")), Detail::of(&e)),
    }
}

// EngineStep in TaskRepository.kt counts from 1 in this order; 0 shows nothing.
fn step_code(activity: Activity) -> i64 {
    match activity {
        Activity::Preparing => 1,
        Activity::CheckingStream => 2,
        Activity::DecodingAndWriting | Activity::Flushing => 3,
        Activity::CheckingFiles | Activity::ReadingBack => 4,
        Activity::SavingProgress => 5,
        Activity::FreeingSpace => 6,
        Activity::RollingBack => 7,
        Activity::MakingLinks | Activity::SettingFolders | Activity::Finishing => 8,
    }
}

// done, total, archive left, read, read total, running, files, files out, step.
pub fn task_progress(id: i64) -> [i64; 9] {
    let Some(t) = lock(&TASKS).get(&id).cloned() else {
        return [0; 9];
    };
    let c = &t.counters;
    let done = c.done.load(Ordering::Relaxed);
    let (files_left, files_out) = lock(&c.files).count(done);
    [
        c.done.load(Ordering::Relaxed) as i64,
        c.total.load(Ordering::Relaxed) as i64,
        c.archive.load(Ordering::Relaxed) as i64,
        c.reading.done.load(Ordering::Relaxed) as i64,
        c.reading.total.load(Ordering::Relaxed) as i64,
        i64::from(t.running.load(Ordering::Acquire)),
        files_left as i64,
        files_out as i64,
        c.activity.get().map_or(0, |a| step_code(a.current())),
    ]
}

// Stops at the next safe point; the journal keeps progress.
pub fn task_stop(id: i64) {
    if let Some(t) = lock(&TASKS).get(&id) {
        t.counters.stop.store(true, Ordering::Relaxed);
    }
}

pub fn task_free(id: i64) {
    lock(&TASKS).remove(&id);
}

// Output bytes out, by the share of the archive committed or streamed past.
fn journal_done(journal: &Journal) -> u64 {
    let full: u64 = journal.parts.iter().map(|(_, len)| len).sum();
    if full == 0 || journal.done {
        return journal.total_size;
    }
    let streamed = journal
        .resume
        .as_ref()
        .map_or(0, |r| (r.bit / 8).saturating_sub(r.unit));
    let past = full
        .saturating_sub(journal.committed_len)
        .saturating_add(streamed)
        .min(full);
    (u128::from(journal.total_size) * u128::from(past) / u128::from(full)) as u64
}

// What a half-extracted run recorded; null if none.
pub fn progress_of(path: &str) -> Result<Value> {
    let paths = if path.starts_with("content://") {
        let dir = held_dir(path)?;
        let name = std::fs::read_to_string(dir.join(HELD_NAME)).unwrap_or_default();
        Paths::held(Path::new(&name), &dir)
    } else {
        session::locate(Path::new(path))?.1
    };
    if !paths.exists() {
        return Ok(Value::Null);
    }
    let (journal, _) = Journal::load(&paths)?;
    // A new journal starts at the archive's full length.
    let full: u64 = journal.parts.iter().map(|(_, len)| len).sum();
    let saved = journal.done || journal.resume.is_some() || journal.committed_len < full;
    Ok(json!({
        "output": text(&journal.output),
        "keep": journal.keep,
        "totalSize": journal.total_size,
        "format": journal.format,
        "saved": saved,
        "bytesDone": journal_done(&journal),
    }))
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Recovered {
    pub output: String,
    pub files: u64,
    pub bytes: u64,
    pub folders: u64,
    // Already there from an earlier recovery, with the same size and CRC-32.
    pub already: u64,
    // One line each: what could not be recovered and why, in English.
    pub lost: Vec<String>,
    // False when the archive ends before its index, so later entries are gone.
    pub index_reached: bool,
}

// The complete entries of a cut-off or damaged ZIP; the archive is only read.
pub fn salvage_zip(archive: &str, output: &str, op_id: i64) -> Result<Recovered> {
    let state = crate::compress::state_for(op_id);
    let out = (!output.is_empty()).then(|| Path::new(output));
    let done = hatchzip_core::salvage::salvage_zip_until(Path::new(archive), out, 0, &|| state.stop.load(std::sync::atomic::Ordering::Relaxed))?;
    Ok(Recovered {
        output: text(&done.output),
        files: done.files,
        bytes: done.bytes,
        folders: done.folders,
        already: done.already,
        lost: done.lost.iter().map(|l| l.line()).collect(),
        index_reached: done.index_reached,
    })
}

#[derive(Deserialize, Default)]
#[serde(default)]
pub struct ZipChanges {
    pub remove: Vec<String>,
    // The path now and the path wanted; a folder takes what it holds along.
    pub rename: Option<(String, String)>,
    // Files and folders on the phone, put into the folder `into`.
    pub add: Vec<String>,
    pub into: String,
}

// Rewrites a ZIP beside itself, checks the copy and then replaces the original.
pub fn edit_zip(archive: &str, password: Option<&str>, changes: &str, op_id: i64) -> Result<bool> {
    let path = Path::new(archive);
    let changes: ZipChanges = serde_json::from_str(changes)?;
    let mut add = Vec::new();
    for source in &changes.add {
        files_to_add(Path::new(source), &changes.into, &mut add)?;
    }
    // Clears only what an interrupted edit of this ZIP left behind.
    let _ = edit::cleanup(path);
    let state = crate::compress::state_for(op_id);
    edit::edit(
        path,
        password,
        0,
        &state.stop,
        |entries| {
            let mut names: Vec<_> = entries.iter().map(|n| Some(n.to_string())).collect();
            for item in &changes.remove {
                let mut found = false;
                for (name, entry) in names.iter_mut().zip(entries) {
                    if below(entry, item).is_some() {
                        *name = None;
                        found = true;
                    }
                }
                anyhow::ensure!(found, "'{item}' is not in this archive");
            }
            if let Some((from, to)) = &changes.rename {
                let mut found = false;
                for (name, entry) in names.iter_mut().zip(entries) {
                    if let Some(rest) = below(entry, from) {
                        *name = Some(format!("{to}{rest}"));
                        found = true;
                    }
                }
                anyhow::ensure!(found, "'{from}' is not in this archive");
            }
            Ok(edit::Changes { names, add })
        },
        || Ok(true),
    )?;
    Ok(true)
}

// What follows `item` in `entry` when it is that item or lies in it.
fn below<'a>(entry: &'a str, item: &str) -> Option<&'a str> {
    entry.strip_prefix(item).filter(|rest| rest.is_empty() || rest.starts_with('/'))
}

fn files_to_add(source: &Path, into: &str, add: &mut Vec<(PathBuf, String)>) -> Result<()> {
    let name = source.file_name().and_then(|n| n.to_str()).ok_or_else(|| anyhow!("{} has no usable name", source.display()))?;
    let name = if into.is_empty() { name.to_string() } else { format!("{into}/{name}") };
    if source.symlink_metadata()?.is_dir() {
        for entry in std::fs::read_dir(source)? {
            files_to_add(&entry?.path(), &name, add)?;
        }
    } else {
        add.push((source.to_path_buf(), name));
    }
    Ok(())
}

fn encoding(name: &str) -> Result<NameEncoding> {
    name.parse().map_err(anyhow::Error::msg)
}
