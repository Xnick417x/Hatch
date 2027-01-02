// A front end's worker: extract and test, reported as updates.

use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex, OnceLock};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};

use anyhow::{Context, Result, bail};
use hatchzip_core::archive::storage::Reads;
use hatchzip_core::archive::names::NameEncoding;
use hatchzip_core::archive::{PasswordNeeded, Unit, WrongPassword};
use hatchzip_core::engine::{self, Job, Outcome, Progress, Run};
use hatchzip_core::journal::{Journal, Paths};
use hatchzip_core::session::{self, Output, SpacePlan, State};

#[derive(Default)]
pub struct Counters {
    pub done: AtomicU64,
    pub total: AtomicU64,
    // Archive left on disk; zero while testing.
    pub archive: AtomicU64,
    pub stop: AtomicBool,
    // How far opening has read, while checking.
    pub reading: Arc<Reads>,
    // The run's files in the order written, counted against `done`.
    pub files: Mutex<FileWalk>,
    // What the run is doing; empty for runs that don't report it.
    pub activity: OnceLock<engine::ActivityMonitor>,
}

// Files counted as `done` passes their ends; only grows within a run.
#[derive(Default)]
pub struct FileWalk {
    sizes: Vec<u64>,
    start: u64,
    next: usize,
    bytes: u64,
    passed: u64,
}

impl FileWalk {
    fn of(job: &Job, start: u64) -> Self {
        let files = job.units.iter().flat_map(|u| &u.items);
        let sizes = files.filter(|i| i.kind == hatchzip_core::archive::Kind::File);
        Self {
            sizes: sizes.map(|i| i.size).collect(),
            start,
            ..Self::default()
        }
    }

    // Counts from the start again, for a `done` that went down.
    fn recount(&mut self) {
        (self.next, self.bytes, self.passed) = (0, 0, 0);
    }

    // Files left when the run began, and how many of them are out.
    pub fn count(&mut self, done: u64) -> (u64, u64) {
        let mut at = self.start.saturating_add(self.bytes);
        while let Some(&size) = self.sizes.get(self.next) {
            if at.saturating_add(size) > done {
                break;
            }
            at = at.saturating_add(size);
            self.bytes = self.bytes.saturating_add(size);
            self.passed += 1;
            self.next += 1;
        }
        (self.sizes.len() as u64, self.passed)
    }
}

impl Counters {
    pub fn reset(&self) {
        self.done.store(0, Ordering::Relaxed);
        self.total.store(0, Ordering::Relaxed);
        self.archive.store(0, Ordering::Relaxed);
        self.stop.store(false, Ordering::Relaxed);
        self.reading.reset();
        *self.files.lock().unwrap_or_else(|e| e.into_inner()) = FileWalk::default();
    }
}

// An archive another app handed over open, with no path of its own.
#[derive(Clone)]
pub struct Held {
    pub file: Arc<std::fs::File>,
    // What it is called in messages and the journal; nothing opens it.
    pub name: PathBuf,
    // A folder of the app's own for this archive's progress files.
    pub run_dir: PathBuf,
    // Writable, and where file numbers last, so it may shrink as it goes.
    pub in_place: bool,
}

impl Held {
    pub fn paths(&self) -> Paths {
        Paths::held(&self.name, &self.run_dir)
    }
}

// No Debug: a request can carry a password.
#[derive(Clone)]
pub enum Request {
    Extract {
        archive: PathBuf,
        // None keeps what the journal or name says.
        output: Option<PathBuf>,
        keep_free: u64,
        verify_first: bool,
        // Keep the archive; a half-extracted one follows its journal.
        keep_archive: bool,
        password: Option<String>,
        // Extract here: beside the archive if it has one top item.
        here: bool,
        // When the disk fills, wait for space and go on instead of failing.
        wait_for_space: bool,
        // How a ZIP's names not marked UTF-8 are read; None detects.
        names: Option<NameEncoding>,
        // Read from this open file instead of the path; the archive is kept.
        held: Option<Held>,
        // One of several archives for the same folder: equal files are kept once.
        merge: bool,
    },
    Test {
        archive: PathBuf,
        password: Option<String>,
    },
    // Turns a half-extracted archive back into a normal one.
    Restore {
        archive: PathBuf,
        // Only a RAR with encrypted names needs one.
        password: Option<String>,
        held: Option<Held>,
    },
}

impl Request {
    pub fn archive(&self) -> &Path {
        match self {
            Self::Extract { archive, .. }
            | Self::Test { archive, .. }
            | Self::Restore { archive, .. } => archive,
        }
    }

    // Where its progress is kept: beside the archive, or a held run's folder.
    pub fn progress(&self) -> Option<Paths> {
        match self {
            Self::Extract { held: Some(h), .. } | Self::Restore { held: Some(h), .. } => {
                Some(h.paths())
            }
            _ => session::locate(self.archive()).ok().map(|(_, paths)| paths),
        }
    }

    pub fn password(&self) -> Option<&str> {
        match self {
            Self::Extract { password, .. }
            | Self::Test { password, .. }
            | Self::Restore { password, .. } => password.as_deref(),
        }
    }

    // Remembers a working password for this process.
    pub fn set_password(&mut self, p: String) {
        match self {
            Self::Extract { password, .. }
            | Self::Test { password, .. }
            | Self::Restore { password, .. } => *password = Some(p),
        }
    }
}

// The flag says the last one was wrong; None gives up.
pub type Ask<'a> = &'a mut dyn FnMut(bool) -> Option<String>;

// Asked before anything is touched; None gives up.
pub type Confirm<'a> =
    &'a mut dyn FnMut(&[PathBuf], &Path, bool) -> Option<hatchzip_core::replace::Choices>;

pub enum Update {
    // Opening the archive and checking the space.
    Checking,
    // A typed password opened the archive.
    Unlocked(String),
    // It fits; shown while the run starts.
    Planned(SpacePlan),
    NoSpace(SpacePlan),
    // Reading every file to check it.
    Verifying,
    // Extracting into this folder.
    Working {
        output: PathBuf,
        keep: bool,
        // Largest solid block a pause would redo; 0 if none.
        block: u64,
    },
    Paused,
    // The disk filled: these bytes must be freed before it goes on by itself.
    WaitingForSpace(u64),
    Extracted {
        output: PathBuf,
        keep: bool,
    },
    Tested(usize),
    // Whole again; kept means only progress was dropped.
    Restored {
        entries: usize,
        output: PathBuf,
        kept: bool,
        set_aside: usize,
        // Files left as they are: changed after the run, or not checkable.
        left: Left,
    },
    Failed(Failure),
}

pub struct Failure {
    pub message: String,
    // A journal exists, so a rerun continues.
    pub resumable: bool,
    // What kind of failure, for the app's own words.
    pub detail: Option<Detail>,
}

// A failure the app can say in its own language; message stays the English.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Detail {
    // The bytes still missing, when the stop knows.
    NoSpace(Option<u64>),
    PasswordNeeded,
    WrongPassword,
    // The file name of the part that is not there.
    MissingPart(String),
    // Ends early: a cut download or a split set missing its later parts.
    CutShort,
    Damaged,
    RefusedName,
    Unsupported,
    // The output folder of a run with progress is gone; true while restoring.
    OutputMissing(bool),
    // Two names differ only in case and the storage can't keep both.
    CaseClash,
}

// `T` as a context layer or anywhere in the error's source chain.
fn find<T: std::error::Error + Send + Sync + 'static>(e: &anyhow::Error) -> Option<&T> {
    e.downcast_ref::<T>()
        .or_else(|| e.chain().find_map(|c| c.downcast_ref::<T>()))
}

impl Detail {
    pub fn of(e: &anyhow::Error) -> Option<Self> {
        use hatchzip_core::archive;
        if let Some(n) = find::<engine::NoRoom>(e) {
            return Some(Self::NoSpace(n.more));
        }
        if find::<PasswordNeeded>(e).is_some() {
            return Some(Self::PasswordNeeded);
        }
        if find::<WrongPassword>(e).is_some() {
            return Some(Self::WrongPassword);
        }
        if let Some(m) = find::<archive::MissingVolume>(e) {
            let name = m.expected.file_name().unwrap_or(m.expected.as_os_str());
            return Some(Self::MissingPart(name.to_string_lossy().into_owned()));
        }
        if find::<archive::NameRefused>(e).is_some() {
            return Some(Self::RefusedName);
        }
        if find::<archive::Unsupported>(e).is_some() {
            return Some(Self::Unsupported);
        }
        if find::<engine::CaseClash>(e).is_some() {
            return Some(Self::CaseClash);
        }
        if let Some(m) = find::<hatchzip_core::session::OutputMissing>(e) {
            return Some(Self::OutputMissing(m.restoring));
        }
        if archive::reads_cut_short(e) {
            return Some(Self::CutShort);
        }
        if find::<archive::Damaged>(e).is_some() || find::<archive::DamagedData>(e).is_some() {
            return Some(Self::Damaged);
        }
        None
    }
}

// Runs to an end, pause or error, reported as an update.
pub fn run(
    request: &Request,
    counters: &Arc<Counters>,
    send: &dyn Fn(Update),
    ask: Ask,
    replace: Confirm,
) {
    let mut request = request.clone();
    let out = std::cell::RefCell::new(None::<PathBuf>);
    let result = loop {
        let unlocked = std::cell::RefCell::new(None);
        // A resumed run that no longer fits waits like one that filled the disk.
        let short = std::cell::RefCell::new(None::<u64>);
        let waits = matches!(request, Request::Extract { wait_for_space: true, .. })
            && request.progress().is_some_and(|paths| paths.exists());
        let watch = |u: Update| {
            match &u {
                Update::Working { output, .. } => *out.borrow_mut() = Some(output.clone()),
                Update::Unlocked(p) => *unlocked.borrow_mut() = Some(p.clone()),
                Update::NoSpace(plan) if waits => {
                    let want = plan.needed.saturating_add(plan.keep_free);
                    *short.borrow_mut() = Some(want.saturating_sub(plan.free));
                    return;
                }
                _ => {}
            }
            send(u)
        };
        let result = once(&request, counters, &watch, &mut *ask, &mut *replace);
        // A rerun after the wait must not ask for the password again.
        if let Some(p) = unlocked.into_inner() {
            request.set_password(p);
        }
        let more = match (&result, short.into_inner()) {
            (Ok(()), Some(short)) => Some(short),
            (Ok(()), None) => break result,
            (Err(e), _) => match find::<engine::NoRoom>(e) {
                Some(room) if waits => room.more,
                _ => break result,
            },
        };
        // The pre-check stops before Working, so its folder comes from the journal.
        let journaled = || Some(Journal::load(&request.progress()?).ok()?.0.output);
        let Some(dir) = out.borrow().clone().or_else(journaled) else {
            break result;
        };
        let stop = || counters.stop.load(Ordering::Relaxed);
        let mut missing = |m| send(Update::WaitingForSpace(m));
        match session::wait_for_space(&dir, more, None, &stop, &mut missing) {
            Ok(session::Waited::Freed) => {}
            Ok(session::Waited::Stopped) => {
                send(Update::Paused);
                break Ok(());
            }
            Ok(session::Waited::GaveUp) => break result,
            Err(w) => break Err(w),
        }
    };
    let request = &request;
    if let Err(e) = result {
        let resumable = matches!(request, Request::Extract { .. })
            && request.progress().is_some_and(|paths| paths.exists());
        let detail = Detail::of(&e);
        let message = if e.is::<PasswordNeeded>() || e.is::<WrongPassword>() {
            // Only reached when the person closed the password prompt.
            match request {
                Request::Test { .. } => "Test cancelled. The archive was not modified.",
                Request::Restore { .. } => "Restore cancelled. The archive was not modified.",
                _ => "Extraction cancelled. The archive was not modified.",
            }
            .to_string()
        } else {
            sentence(&format!("{e:#}"))
        };
        send(Update::Failed(Failure {
            message,
            resumable,
            detail,
        }));
    }
}

// One run of the request; `run` repeats it after waiting for space.
fn once(
    request: &Request,
    counters: &Arc<Counters>,
    send: &dyn Fn(Update),
    ask: Ask,
    replace: Confirm,
) -> Result<()> {
    match request {
        Request::Extract {
            archive,
            output,
            keep_free,
            verify_first,
            keep_archive,
            password,
            here,
            names,
            held,
            merge,
            ..
        } => extract(
            archive,
            output.clone(),
            Choices {
                keep_free: *keep_free,
                verify_first: *verify_first,
                keep_archive: *keep_archive,
                here: *here,
                names: *names,
                held: held.clone(),
                merge: *merge,
            },
            Secret {
                password: password.clone(),
                ask,
            },
            replace,
            counters,
            send,
        ),
        Request::Test { archive, password } => test(
            archive,
            Secret {
                password: password.clone(),
                ask,
            },
            counters,
            send,
        ),
        Request::Restore {
            archive,
            password,
            held,
        } => restore(
            archive,
            held.as_ref(),
            Secret {
                password: password.clone(),
                ask,
            },
            send,
        ),
    }
}

struct Secret<'a> {
    password: Option<String>,
    ask: Ask<'a>,
}

// How an archive is opened, besides where it goes.
struct How<'a> {
    writable: bool,
    names: Option<NameEncoding>,
    held: Option<&'a Held>,
}

// Reports a typed password so a rerun can use it.
fn open(
    primary: &Path,
    paths: &Paths,
    output: Output,
    how: How,
    secret: Secret,
    counters: &Counters,
    send: &dyn Fn(Update),
) -> Result<State> {
    let How {
        writable,
        names,
        held,
    } = how;
    let given = secret.password.clone();
    if let Some(h) = held {
        let mut password = secret.password;
        let state = loop {
            let tried = open_held(h, paths, output.clone(), writable, password.as_deref(), counters);
            match tried {
                Err(e) if find::<PasswordNeeded>(&e).is_some() || find::<WrongPassword>(&e).is_some() => {
                    match (secret.ask)(password.is_some()) {
                        Some(p) => password = Some(p),
                        None => return Err(e),
                    }
                }
                other => break other?,
            }
        };
        counters.reading.reset();
        if let Some(p) = password
            && Some(&p) != given.as_ref()
        {
            send(Update::Unlocked(p));
        }
        return Ok(state);
    }
    let opened = session::open_encrypted_noting(
        primary,
        paths,
        output,
        None,
        writable,
        secret.password,
        names,
        Default::default(),
        &counters.reading,
        secret.ask,
        |_, _| {},
    );
    // Extraction reads through the same counter.
    counters.reading.reset();
    let (state, used) = opened?;
    if let Some(p) = used
        && Some(&p) != given.as_ref()
    {
        send(Update::Unlocked(p));
    }
    Ok(state)
}

// A held archive, its password checked before anything is written.
fn open_held(
    h: &Held,
    paths: &Paths,
    output: Output,
    writable: bool,
    password: Option<&str>,
    counters: &Counters,
) -> Result<State> {
    let state = session::open_held(
        &h.file,
        &h.name,
        paths,
        output,
        None,
        writable,
        password,
        &counters.reading,
    )?;
    if let State::Fresh(job, _) | State::Resume(job, _) = &state
        && job.encrypted()
    {
        job.check_password()?;
    }
    Ok(state)
}

// Largest solid block done in one piece: not half done, and fits `room`.
fn whole_block(units: &[Unit], half_done: Option<u64>, room: u64) -> u64 {
    units
        .iter()
        .filter(|u| u.items.len() > 1 && Some(u.start) != half_done)
        .map(Unit::size)
        .filter(|&size| size <= room)
        .max()
        .unwrap_or(0)
}

// What the person chose, besides where it goes.
struct Choices {
    keep_free: u64,
    verify_first: bool,
    keep_archive: bool,
    here: bool,
    names: Option<NameEncoding>,
    held: Option<Held>,
    merge: bool,
}

fn extract(
    archive: &Path,
    output: Option<PathBuf>,
    choices: Choices,
    secret: Secret,
    replace: Confirm,
    counters: &Arc<Counters>,
    send: &dyn Fn(Update),
) -> Result<()> {
    let Choices {
        keep_free,
        verify_first,
        keep_archive,
        here,
        names,
        held,
        merge,
    } = choices;
    send(Update::Checking);
    let (primary, paths) = match &held {
        Some(h) => (h.name.clone(), h.paths()),
        None => session::locate(archive)?,
    };
    // Another app's file is kept unless it may be cut where it is.
    let keep_archive = keep_archive || held.as_ref().is_some_and(|h| !h.in_place);
    // Refused before the writable open finishes a pending cut.
    if keep_archive && paths.exists() {
        session::keeps_archive(&Journal::load(&paths)?.0, true)?;
    }
    // Extract here starts in the named folder, then moves beside.
    let output = if here {
        Output::Default
    } else {
        output.map_or(Output::Default, Output::Named)
    };
    let how = How {
        writable: true,
        names,
        held: held.as_ref(),
    };
    let opened = open(&primary, &paths, output, how, secret, counters, send)?;
    let (mut job, journal, room) = match opened {
        State::Orphan(mut journal) => {
            let _warning = engine::finish_orphaned(&mut journal, &paths)?;
            send(Update::Extracted {
                output: journal.output,
                keep: journal.keep,
            });
            return Ok(());
        }
        State::Resume(job, journal) => {
            let keep = session::keeps_archive(&journal, keep_archive)?;
            let plan = session::plan(&job, &journal.output, true, keep_free, keep)?;
            if !plan.fits {
                send(Update::NoSpace(plan));
                return Ok(());
            }
            let room = plan.free.saturating_sub(plan.keep_free);
            send(Update::Planned(plan));
            let cleared = session::clear_uncommitted(&job, &journal.output, Some(&counters.stop));
            if cleared.is_err() && counters.stop.load(Ordering::Relaxed) {
                send(Update::Paused);
                return Ok(());
            }
            cleared?;
            (job, journal, room)
        }
        State::Fresh(mut job, out) => {
            let out = match out.parent() {
                Some(next_to) if here && session::single_root(&job) => {
                    session::retarget(&job, next_to)?
                }
                _ => out,
            };
            let keep_archive = keep_archive || job.in_place_refusal().is_some();
            let found = session::existing(&job, &out)?;
            let merge = merge && held.is_none() && !here && !found.is_empty();
            let same = merge && session::differing(&job, &out, &found)?.is_empty();
            let choices = if found.is_empty() {
                None
            } else if same {
                Some(hatchzip_core::replace::Choices { keep: Vec::new(), both: found.clone() })
            } else {
                let Some(c) = replace(&found, &out, !keep_archive) else {
                    bail!("extraction cancelled. The archive was not modified");
                };
                Some(c)
            };
            // Keeping every copy merges; replacing or skipping runs as before.
            let merge = merge
                && choices.as_ref().is_some_and(|c| c.keep.is_empty() && found.iter().all(|f| c.both.contains(f)));
            if merge {
                job.plan_merge();
            }
            let plan = session::plan(&job, &out, false, keep_free, keep_archive)?;
            if !plan.fits {
                send(Update::NoSpace(plan));
                return Ok(());
            }
            let room = plan.free.saturating_sub(plan.keep_free);
            send(Update::Planned(plan));
            let sfv = session::check_sfv(&job.storage, &|| counters.stop.load(Ordering::Relaxed));
            if sfv.is_err() && counters.stop.load(Ordering::Relaxed) {
                send(Update::Paused);
                return Ok(());
            }
            sfv?;
            if verify_first {
                verify(&job, counters, send)
                    .context("the archive is damaged; no files were extracted")?;
                if counters.stop.load(Ordering::Relaxed) {
                    send(Update::Paused);
                    return Ok(());
                }
            }
            // In place, a held file is emptied and the app deletes it.
            let journal = if held.is_some() && !keep_archive {
                session::begin_leaving_archive(&job, &paths, out, choices.as_ref())?
            } else if let (true, Some(c)) = (merge, &choices) {
                session::begin_merge(&job, &paths, out, keep_archive, c.both.clone())?
            } else {
                session::begin(&job, &paths, out, keep_archive, choices.as_ref())?
            };
            (job, journal, room)
        }
    };

    let output = journal.output.clone();
    let keep = journal.keep;
    counters.total.store(journal.total_size, Ordering::Relaxed);
    counters.done.store(
        journal.total_size.saturating_sub(job.remaining_size()),
        Ordering::Relaxed,
    );
    // Bytes before the units' start: the files of earlier runs.
    let units: u64 = job.units.iter().map(|u| u.size()).sum();
    *counters.files.lock().unwrap_or_else(|e| e.into_inner()) =
        FileWalk::of(&job, journal.total_size.saturating_sub(units));
    // A kept archive never shrinks, so there is nothing to count down.
    if !keep {
        counters
            .archive
            .store(journal.committed_len, Ordering::Relaxed);
    }
    // A compressed tar always saves its progress as it goes.
    let block = if job.is_stream() {
        0
    } else {
        whole_block(&job.units, journal.resume.as_ref().map(|r| r.unit), room)
    };
    send(Update::Working {
        output: output.clone(),
        keep,
        block,
    });

    let stream = job.is_stream();
    let units: Vec<(u64, u64)> = job.units.iter().map(|u| (u.start, u.size())).collect();
    // The journal's progress: a pause shows only this.
    let saved = Arc::new(AtomicU64::new(counters.done.load(Ordering::Relaxed)));
    job.monitor(counters.activity.get_or_init(Default::default).clone());
    let (c1, c2, s2) = (counters.clone(), counters.clone(), saved.clone());
    let run = Run {
        job,
        journal,
        paths,
        stop: &counters.stop,
        progress: Progress {
            on_bytes: Box::new(move |n| {
                c1.done.fetch_add(n, Ordering::Relaxed);
            }),
            on_commit: Box::new(move |len| {
                c2.archive.store(len, Ordering::Relaxed);
                s2.store(c2.done.load(Ordering::Relaxed), Ordering::Relaxed);
            }),
        },
        keep_free,
    };
    match run.execute()? {
        Outcome::Finished(_warning) => {
            counters.archive.store(0, Ordering::Relaxed);
            if let Some(h) = &held
                && !keep
            {
                engine::finish_emptied_held(&h.paths(), &h.file)?;
            }
            send(Update::Extracted { output, keep });
        }
        Outcome::Paused => {
            let paths = match &held {
                Some(h) => h.paths(),
                None => session::locate(archive)?.1,
            };
            let journal = Journal::load(&paths).ok().map(|(journal, _)| journal);
            // Part of a batch may be saved, with files past it already counted.
            if let Some(j) = journal.filter(|j| !stream && j.resume.is_none()) {
                let left = units.iter().filter(|(start, _)| *start < j.committed_len);
                let left: u64 = left.map(|(_, size)| size).sum();
                counters.done.store(j.total_size.saturating_sub(left), Ordering::Relaxed);
            } else if !keep {
                counters.done.store(saved.load(Ordering::Relaxed), Ordering::Relaxed);
            }
            counters.files.lock().unwrap_or_else(|e| e.into_inner()).recount();
            send(Update::Paused);
        }
    }
    Ok(())
}

fn test(
    archive: &Path,
    secret: Secret,
    counters: &Arc<Counters>,
    send: &dyn Fn(Update),
) -> Result<()> {
    send(Update::Checking);
    let (primary, paths) = session::locate(archive)?;
    let how = How {
        writable: false,
        names: None,
        held: None,
    };
    let job = match open(&primary, &paths, Output::Default, how, secret, counters, send)? {
        State::Fresh(job, _) => job,
        _ => bail!(
            "this archive is partially extracted and cannot be tested. Resume or restore it first"
        ),
    };
    let sfv = session::check_sfv(&job.storage, &|| counters.stop.load(Ordering::Relaxed));
    if sfv.is_err() && counters.stop.load(Ordering::Relaxed) {
        send(Update::Paused);
        return Ok(());
    }
    sfv?;
    verify(&job, counters, send).context("the archive is damaged")?;
    send(Update::Tested(job.item_count()));
    Ok(())
}

// The files a restore left as they are, with the first few of their names.
#[derive(Debug, Default, Clone, PartialEq, Eq)]
pub struct Left {
    pub changed: usize,
    pub unchecked: usize,
    pub names: Vec<String>,
}

impl Left {
    fn of(r: &hatchzip_core::restore::Restored) -> Self {
        let names = r.changed.iter().chain(&r.unchecked).take(5);
        Self {
            changed: r.changed.len(),
            unchecked: r.unchecked.len(),
            names: names.map(|p| p.to_string_lossy().into_owned()).collect(),
        }
    }
}

fn restore(archive: &Path, held: Option<&Held>, secret: Secret, send: &dyn Fn(Update)) -> Result<()> {
    send(Update::Checking);
    // A held archive was kept, so only its progress goes.
    if let Some(h) = held {
        let r = hatchzip_core::restore::restore_held(&h.file, &h.name, &h.paths())?;
        send(Update::Restored {
            left: Left::of(&r),
            entries: r.entries,
            output: r.output,
            kept: r.kept,
            set_aside: r.set_aside,
        });
        return Ok(());
    }
    let given = secret.password.clone();
    let mut password = secret.password;
    // A wrong or missing password is refused before anything is written.
    let r = loop {
        match hatchzip_core::restore::restore_with_password(archive, None, password.as_deref()) {
            Err(e) if find::<PasswordNeeded>(&e).is_some() || find::<WrongPassword>(&e).is_some() => {
                let wrong = password.is_some();
                match (secret.ask)(wrong) {
                    Some(p) => password = Some(p),
                    None => return Err(e),
                }
            }
            other => break other?,
        }
    };
    if let Some(p) = password
        && Some(&p) != given.as_ref()
    {
        send(Update::Unlocked(p));
    }
    send(Update::Restored {
        left: Left::of(&r),
        entries: r.entries,
        output: r.output,
        kept: r.kept,
        set_aside: r.set_aside,
    });
    Ok(())
}

fn verify(job: &Job, counters: &Arc<Counters>, send: &dyn Fn(Update)) -> Result<()> {
    counters
        .total
        .store(job.remaining_size(), Ordering::Relaxed);
    counters.done.store(0, Ordering::Relaxed);
    send(Update::Verifying);
    job.verify(&|n| {
        counters.done.fetch_add(n, Ordering::Relaxed);
    })
}

// Engine errors follow error:, so alone they get a capital.
pub fn sentence(message: &str) -> String {
    let mut chars = message.trim_end().chars();
    let mut out: String = match chars.next() {
        Some(first) => first.to_uppercase().chain(chars).collect(),
        None => return String::new(),
    };
    if out.ends_with(|c: char| c.is_alphanumeric() || c == ')') {
        out.push('.');
    }
    out
}

#[cfg(test)]
mod tests {
    use std::io::Write;
    use std::sync::Mutex;

    use super::*;

    #[test]
    fn only_blocks_done_in_one_piece_lose_work() {
        use hatchzip_core::archive::{Item, Kind};
        let unit = |start, files: usize, size| Unit {
            start,
            key: 0,
            items: (0..files)
                .map(|i| Item {
                    path: format!("{start}/{i}").into(),
                    size,
                    kind: Kind::File,
                    mode: None,
                    mtime: None,
                })
                .collect(),
            encrypted: false,
        };
        let units = [unit(0, 2, 100), unit(10, 2, 300), unit(20, 1, 900)];
        assert_eq!(whole_block(&units, None, 1000), 600);
        assert_eq!(whole_block(&units, None, 599), 200);
        assert_eq!(whole_block(&units, Some(10), 1000), 200);
        assert_eq!(whole_block(&units[2..], None, 1000), 0);
    }

    #[test]
    fn cancelled_sfv_does_not_start_extraction() {
        let dir = tempfile::tempdir().unwrap();
        let archive = make_zip(dir.path(), None);
        let before = std::fs::read(&archive).unwrap();
        // A cancellation must be observed before even a wrong checksum is read.
        std::fs::write(dir.path().join("game.sfv"), "game.zip 00000000\n").unwrap();
        let counters = Arc::new(Counters::default());
        counters.stop.store(true, Ordering::Relaxed);
        let request = extract(&archive, Some(dir.path().join("out")), false);
        let updates = collect(&request, &counters);
        assert_eq!(updates, ["checking", "planned", "paused"]);
        assert!(!session::locate(&archive).unwrap().1.exists());
        assert_eq!(std::fs::read(&archive).unwrap(), before);
        assert!(!dir.path().join("out").exists());
    }

    #[test]
    fn cancelled_sfv_test_pauses_without_reporting_failure_or_success() {
        let dir = tempfile::tempdir().unwrap();
        let archive = make_zip(dir.path(), None);
        let before = std::fs::read(&archive).unwrap();
        std::fs::write(dir.path().join("game.sfv"), "game.zip 00000000\n").unwrap();
        let counters = Arc::new(Counters::default());
        counters.stop.store(true, Ordering::Relaxed);
        let request = Request::Test {
            archive: archive.clone(),
            password: None,
        };
        assert_eq!(collect(&request, &counters), ["checking", "paused"]);
        assert!(!session::locate(&archive).unwrap().1.exists());
        assert_eq!(std::fs::read(&archive).unwrap(), before);
    }

    #[test]
    fn errors_read_as_sentences() {
        assert_eq!(sentence("not a zip"), "Not a zip.");
        assert_eq!(
            sentence("pick another folder; or not."),
            "Pick another folder; or not."
        );
        assert_eq!(sentence(""), "");
    }

    fn make_zip(dir: &Path, password: Option<&str>) -> PathBuf {
        let path = dir.join("game.zip");
        let mut w = zip::ZipWriter::new(std::fs::File::create(&path).unwrap());
        let mut opts = zip::write::SimpleFileOptions::default();
        if let Some(p) = password {
            opts = opts.with_aes_encryption(zip::AesMode::Aes256, p);
        }
        w.add_directory("data/", zip::write::SimpleFileOptions::default())
            .unwrap();
        for i in 0..20 {
            w.start_file(format!("data/file{i}.bin"), opts).unwrap();
            w.write_all(&vec![i as u8; 10_000 + i * 100]).unwrap();
        }
        w.finish().unwrap();
        path
    }

    fn name(u: Update) -> String {
        match u {
            Update::Checking => "checking".to_string(),
            Update::Unlocked(p) => format!("unlocked {p}"),
            Update::Planned(_) => "planned".to_string(),
            Update::NoSpace(_) => "no space".to_string(),
            Update::Verifying => "verifying".to_string(),
            Update::Working { keep: false, .. } => "working".to_string(),
            Update::Working { keep: true, .. } => "working, keeping the archive".to_string(),
            Update::Paused => "paused".to_string(),
            Update::WaitingForSpace(_) => "waiting for space".to_string(),
            Update::Extracted { keep: false, .. } => "extracted".to_string(),
            Update::Extracted { keep: true, .. } => "extracted, archive kept".to_string(),
            Update::Tested(n) => format!("tested {n}"),
            Update::Restored { entries, left, .. } if left.changed + left.unchecked > 0 => format!(
                "restored {entries}, left {} changed {} unchecked: {}",
                left.changed,
                left.unchecked,
                left.names.join(",")
            ),
            Update::Restored {
                entries,
                kept: false,
                set_aside: 0,
                ..
            } => format!("restored {entries}"),
            Update::Restored {
                entries,
                kept: false,
                set_aside,
                ..
            } => format!("restored {entries}, {set_aside} set aside"),
            Update::Restored { kept: true, .. } => "progress discarded".to_string(),
            Update::Failed(f) => format!("failed: {}", f.message),
        }
    }

    #[cfg(feature = "rar")]
    #[test]
    fn a_rar_with_encrypted_names_is_restored_with_its_password() {
        let dir = tempfile::tempdir().unwrap();
        let fixtures = Path::new(env!("CARGO_MANIFEST_DIR")).join("../cli/tests/fixtures/rar/rar5-hp-set");
        for part in ["set.part1.rar", "set.part2.rar", "set.part3.rar"] {
            std::fs::copy(fixtures.join(part), dir.path().join(part)).unwrap();
        }
        let archive = dir.path().join("set.part1.rar");
        let counters = Arc::new(Counters::default());
        let mut request = extract(&archive, Some(dir.path().join("out")), false);
        request.set_password("secret".into());
        counters.stop.store(true, Ordering::Relaxed);
        collect(&request, &counters);
        assert!(session::locate(&archive).unwrap().1.exists());
        counters.reset();
        let restore = Request::Restore {
            archive: archive.clone(),
            password: None,
            held: None,
        };
        let (seen, asked) = collect_asking(&restore, &counters, &[Some("nope"), Some("secret")]);
        assert_eq!(asked, [false, true], "{seen:?}");
        assert_eq!(seen.first().map(String::as_str), Some("checking"));
        assert!(seen.iter().any(|s| s == "unlocked secret"), "{seen:?}");
        assert!(seen.last().unwrap().starts_with("restored"), "{seen:?}");
        assert!(!session::locate(&archive).unwrap().1.exists());
    }

    // A file counts once `done` passes its end, after earlier runs' bytes.
    #[test]
    fn files_count_as_done_passes_their_ends() {
        let mut walk = FileWalk {
            sizes: vec![10, 20, 30],
            start: 100,
            ..FileWalk::default()
        };
        assert_eq!(walk.count(100), (3, 0));
        assert_eq!(walk.count(110), (3, 1));
        assert_eq!(walk.count(159), (3, 2));
        assert_eq!(walk.count(160), (3, 3));
    }

    // A whole run counts every file of the archive.
    #[test]
    fn a_finished_run_counts_every_file() {
        let dir = tempfile::tempdir().unwrap();
        let archive = make_zip(dir.path(), None);
        let counters = Arc::new(Counters::default());
        collect(&extract(&archive, Some(dir.path().join("out")), false), &counters);
        let done = counters.done.load(Ordering::Relaxed);
        assert_eq!(counters.files.lock().unwrap().count(done), (20, 20));
    }

    // A pause inside a batch counts only what its journal kept.
    #[test]
    fn a_pause_inside_a_batch_counts_only_what_is_saved() {
        const FILES: u64 = 120;
        const SIZE: u64 = 500_000;
        for kept in [false, true] {
            let dir = tempfile::tempdir().unwrap();
            let archive = dir.path().join("game.zip");
            let mut w = zip::ZipWriter::new(std::fs::File::create(&archive).unwrap());
            let opts = zip::write::SimpleFileOptions::default()
                .compression_method(zip::CompressionMethod::Stored);
            for i in 0..FILES {
                w.start_file(format!("{i}.bin"), opts).unwrap();
                w.write_all(&vec![i as u8; SIZE as usize]).unwrap();
            }
            w.finish().unwrap();
            let counters = Arc::new(Counters::default());
            let out = Some(dir.path().join("out"));
            let request = if kept { keep(&archive, out) } else { extract(&archive, out, false) };
            let c = counters.clone();
            let stopper = std::thread::spawn(move || {
                while c.done.load(Ordering::Relaxed) < FILES * SIZE / 3 {
                    std::hint::spin_loop();
                }
                c.stop.store(true, Ordering::Relaxed);
            });
            let updates = collect(&request, &counters);
            stopper.join().unwrap();
            assert_eq!(updates.last().unwrap(), "paused", "kept {kept}");

            let paths = session::locate(&archive).unwrap().1;
            let journal = Journal::load(&paths).unwrap().0;
            // Entries of one size: as many are left as fit before the saved length.
            let left = journal.committed_len / SIZE;
            let done = counters.done.load(Ordering::Relaxed);
            assert!(done > 0 && left > 0, "kept {kept}: {done} out, {left} files left");
            assert_eq!(done, (FILES - left) * SIZE, "kept {kept}");
            let files = counters.files.lock().unwrap().count(done);
            assert_eq!(files, (FILES, FILES - left), "kept {kept}");
        }
    }

    // A file put where an entry not yet out goes is left, and named.
    #[test]
    fn a_restore_leaves_a_file_put_where_an_entry_goes() {
        let dir = tempfile::tempdir().unwrap();
        let archive = make_zip(dir.path(), None);
        let counters = Arc::new(Counters::default());
        let out = dir.path().join("out");
        let request = extract(&archive, Some(out.clone()), false);
        counters.stop.store(true, Ordering::Relaxed);
        collect(&request, &counters);
        std::fs::create_dir_all(out.join("data")).unwrap();
        std::fs::write(out.join("data/file3.bin"), b"mine").unwrap();

        let restore = Request::Restore {
            archive: archive.clone(),
            password: None,
            held: None,
        };
        let seen = collect(&restore, &counters);
        assert_eq!(
            seen.last().unwrap(),
            "restored 21, left 1 changed 0 unchecked: data/file3.bin",
            "{seen:?}"
        );
        assert_eq!(std::fs::read(out.join("data/file3.bin")).unwrap(), b"mine");
    }

    #[test]
    fn a_paused_run_gives_the_archive_back() {
        let dir = tempfile::tempdir().unwrap();
        let archive = make_zip(dir.path(), None);
        let counters = Arc::new(Counters::default());
        // Paused before the first batch, but the journal exists.
        let request = extract(&archive, Some(dir.path().join("out")), false);
        counters.stop.store(true, Ordering::Relaxed);
        collect(&request, &counters);
        assert!(session::locate(&archive).unwrap().1.exists());

        let restore = Request::Restore {
            archive: archive.clone(),
            password: None,
            held: None,
        };
        assert_eq!(collect(&restore, &counters), ["checking", "restored 21"]);
        assert!(!session::locate(&archive).unwrap().1.exists());
        // A normal archive again: testing it needs no journal.
        counters.reset();
        let test = Request::Test {
            archive,
            password: None,
        };
        assert_eq!(
            collect(&test, &counters),
            ["checking", "verifying", "tested 21"]
        );
    }

    // Answers password prompts in order.
    fn collect_asking(
        request: &Request,
        counters: &Arc<Counters>,
        answers: &[Option<&str>],
    ) -> (Vec<String>, Vec<bool>) {
        let seen = Mutex::new(Vec::new());
        let mut asked = Vec::new();
        let mut answers = answers.iter();
        run(
            request,
            counters,
            &|u| seen.lock().unwrap().push(name(u)),
            &mut |wrong| {
                asked.push(wrong);
                answers.next().copied().flatten().map(str::to_string)
            },
            &mut |found, _, _| panic!("asked to replace {} files", found.len()),
        );
        (seen.into_inner().unwrap(), asked)
    }

    // Answers the replace prompt with yes.
    fn collect_replacing(
        request: &Request,
        counters: &Arc<Counters>,
        yes: bool,
    ) -> (Vec<String>, Vec<usize>) {
        let seen = Mutex::new(Vec::new());
        let mut asked = Vec::new();
        run(
            request,
            counters,
            &|u| seen.lock().unwrap().push(name(u)),
            &mut |_| None,
            &mut |found, _, _| {
                asked.push(found.len());
                yes.then(Default::default)
            },
        );
        (seen.into_inner().unwrap(), asked)
    }

    fn collect(request: &Request, counters: &Arc<Counters>) -> Vec<String> {
        let (updates, asked) = collect_asking(request, counters, &[]);
        assert!(asked.is_empty(), "a plain archive never asks");
        updates
    }

    fn extract(archive: &Path, out: Option<PathBuf>, verify_first: bool) -> Request {
        Request::Extract {
            archive: archive.to_path_buf(),
            output: out,
            keep_free: 0,
            verify_first,
            keep_archive: false,
            password: None,
            here: false,
            wait_for_space: false,
            names: None,
            held: None,
            merge: false,
        }
    }

    fn keep(archive: &Path, out: Option<PathBuf>) -> Request {
        Request::Extract {
            archive: archive.to_path_buf(),
            output: out,
            keep_free: 0,
            verify_first: false,
            keep_archive: true,
            password: None,
            here: false,
            wait_for_space: false,
            names: None,
            held: None,
            merge: false,
        }
    }

    // Two parts of an export: a file both hold is kept once, without asking.
    #[test]
    fn archives_for_one_folder_merge_equal_files() {
        let dir = tempfile::tempdir().unwrap();
        let out = dir.path().join("out");
        for (name, other) in [("one.zip", "a.txt"), ("two.zip", "b.txt")] {
            let path = dir.path().join(name);
            let mut w = zip::ZipWriter::new(std::fs::File::create(&path).unwrap());
            for file in ["Takeout/index.html", &format!("Takeout/{other}")] {
                w.start_file(file, zip::write::SimpleFileOptions::default()).unwrap();
                w.write_all(file.as_bytes()).unwrap();
            }
            w.finish().unwrap();
            let mut request = extract(&path, Some(out.clone()), false);
            if let Request::Extract { merge, .. } = &mut request {
                *merge = true;
            }
            let updates = collect(&request, &Arc::new(Counters::default()));
            assert_eq!(updates.last().map(String::as_str), Some("extracted"), "{name}: {updates:?}");
            assert!(!path.exists());
        }
        let mut names: Vec<_> = std::fs::read_dir(out.join("Takeout")).unwrap().map(|e| e.unwrap().file_name()).collect();
        names.sort();
        assert_eq!(names, ["a.txt", "b.txt", "index.html"]);
    }

    // Keeping the archive pauses and resumes the same way.
    #[test]
    fn a_kept_archive_pauses_resumes_and_stays_as_it_was() {
        let dir = tempfile::tempdir().unwrap();
        let archive = make_zip(dir.path(), None);
        let before = std::fs::read(&archive).unwrap();
        let out = dir.path().join("out");
        let counters = Arc::new(Counters::default());

        counters.stop.store(true, Ordering::Relaxed);
        assert_eq!(
            collect(&keep(&archive, Some(out.clone())), &counters),
            [
                "checking",
                "planned",
                "working, keeping the archive",
                "paused"
            ]
        );
        assert!(session::locate(&archive).unwrap().1.exists());

        // Resumed without asking to keep it: the journal decides.
        counters.reset();
        assert_eq!(
            collect(&extract(&archive, None, false), &counters),
            [
                "checking",
                "planned",
                "working, keeping the archive",
                "extracted, archive kept"
            ]
        );
        assert_eq!(std::fs::read(&archive).unwrap(), before);
        assert_eq!(counters.archive.load(Ordering::Relaxed), 0);
        assert_eq!(std::fs::read_dir(out.join("data")).unwrap().count(), 20);
        assert!(!session::locate(&archive).unwrap().1.exists());
    }

    // Paused while keeping, then stopped: only progress goes.
    #[test]
    fn giving_up_on_a_kept_archive_discards_the_progress() {
        let dir = tempfile::tempdir().unwrap();
        let archive = make_zip(dir.path(), None);
        let before = std::fs::read(&archive).unwrap();
        let counters = Arc::new(Counters::default());
        counters.stop.store(true, Ordering::Relaxed);
        collect(&keep(&archive, Some(dir.path().join("out"))), &counters);

        let restore = Request::Restore {
            archive: archive.clone(),
            password: None,
            held: None,
        };
        assert_eq!(
            collect(&restore, &counters),
            ["checking", "progress discarded"]
        );
        assert_eq!(std::fs::read(&archive).unwrap(), before);
        assert!(!session::locate(&archive).unwrap().1.exists());
    }

    #[test]
    fn test_then_extract_a_real_archive() {
        let dir = tempfile::tempdir().unwrap();
        let archive = make_zip(dir.path(), None);
        let counters = Arc::new(Counters::default());

        let updates = collect(
            &Request::Test {
                archive: archive.clone(),
                password: None,
            },
            &counters,
        );
        assert_eq!(updates, ["checking", "verifying", "tested 21"]);
        assert_eq!(
            counters.done.load(Ordering::Relaxed),
            counters.total.load(Ordering::Relaxed)
        );

        counters.reset();
        let out = dir.path().join("out");
        let updates = collect(&extract(&archive, Some(out.clone()), true), &counters);
        assert_eq!(
            updates,
            ["checking", "planned", "verifying", "working", "extracted"]
        );
        assert!(!archive.exists());
        assert_eq!(
            std::fs::read(out.join("data/file3.bin")).unwrap(),
            vec![3u8; 10_300]
        );
        assert_eq!(
            counters.done.load(Ordering::Relaxed),
            counters.total.load(Ordering::Relaxed)
        );
    }

    #[test]
    fn extracts_next_to_other_files_and_over_them_only_when_asked() {
        let dir = tempfile::tempdir().unwrap();
        let archive = make_zip(dir.path(), None);
        std::fs::write(dir.path().join("notes.txt"), b"mine").unwrap();
        let counters = Arc::new(Counters::default());
        // The folder holds the archive and a file of its own: extract here.
        let here = extract(&archive, Some(dir.path().to_path_buf()), false);
        assert_eq!(
            collect(&here, &counters),
            ["checking", "planned", "working", "extracted"]
        );
        assert_eq!(
            std::fs::read(dir.path().join("notes.txt")).unwrap(),
            b"mine"
        );
        assert!(dir.path().join("data/file19.bin").exists());

        // Asked again with the real count; no changes nothing.
        std::fs::write(dir.path().join("data/file3.bin"), b"old").unwrap();
        let again = make_zip(dir.path(), None);
        let request = extract(&again, Some(dir.path().to_path_buf()), false);
        counters.reset();
        let (updates, asked) = collect_replacing(&request, &counters, false);
        assert_eq!(asked, [20]);
        assert_eq!(
            updates,
            [
                "checking",
                "failed: Extraction cancelled. The archive was not modified."
            ]
        );
        assert!(again.exists(), "a refused run leaves the archive alone");
        assert_eq!(
            std::fs::read(dir.path().join("data/file3.bin")).unwrap(),
            b"old"
        );

        counters.reset();
        let (updates, asked) = collect_replacing(&request, &counters, true);
        assert_eq!(asked, [20]);
        assert_eq!(updates, ["checking", "planned", "working", "extracted"]);
        assert!(!again.exists());
        assert_eq!(
            std::fs::read(dir.path().join("data/file3.bin")).unwrap(),
            vec![3u8; 10_300]
        );
        assert!(!hatchzip_core::replace::folder(dir.path()).exists());
    }

    // Moved-aside files go back, and no second prompt.
    #[test]
    fn a_paused_replacing_run_resumes_without_asking_or_gives_the_files_back() {
        for give_back in [false, true] {
            let dir = tempfile::tempdir().unwrap();
            let archive = make_zip(dir.path(), None);
            let out = dir.path().join("out");
            std::fs::create_dir_all(out.join("data")).unwrap();
            std::fs::write(out.join("data/file7.bin"), b"old").unwrap();
            let request = extract(&archive, Some(out.clone()), false);
            let counters = Arc::new(Counters::default());

            counters.stop.store(true, Ordering::Relaxed);
            let (updates, asked) = collect_replacing(&request, &counters, true);
            assert_eq!(asked, [1]);
            assert_eq!(updates, ["checking", "planned", "working", "paused"]);
            assert!(!out.join("data/file7.bin").exists(), "moved aside");

            counters.reset();
            if give_back {
                let restore = Request::Restore {
                    archive,
                    password: None,
                    held: None,
                };
                assert_eq!(collect(&restore, &counters), ["checking", "restored 21"]);
                assert_eq!(std::fs::read(out.join("data/file7.bin")).unwrap(), b"old");
            } else {
                let (updates, asked) = collect_replacing(&request, &counters, false);
                assert!(asked.is_empty(), "the journal decides");
                assert_eq!(updates, ["checking", "planned", "working", "extracted"]);
                assert_eq!(
                    std::fs::read(out.join("data/file7.bin")).unwrap(),
                    vec![7u8; 10_700]
                );
            }
            assert!(!hatchzip_core::replace::folder(&out).exists());
        }
    }

    #[test]
    fn a_stop_before_the_first_batch_pauses_and_resumes() {
        let dir = tempfile::tempdir().unwrap();
        let archive = make_zip(dir.path(), None);
        let out = dir.path().join("out");
        let counters = Arc::new(Counters::default());
        let request = extract(&archive, Some(out.clone()), false);

        counters.stop.store(true, Ordering::Relaxed);
        assert_eq!(
            collect(&request, &counters),
            ["checking", "planned", "working", "paused"]
        );
        // Paused before anything was cut: the journal is there to continue from.
        assert!(archive.exists());
        assert!(session::locate(&archive).unwrap().1.exists());

        counters.reset();
        assert_eq!(
            collect(&request, &counters),
            ["checking", "planned", "working", "extracted"]
        );
        assert!(!archive.exists());
        assert_eq!(std::fs::read_dir(out.join("data")).unwrap().count(), 20);
    }

    #[test]
    fn not_enough_space_changes_nothing() {
        let dir = tempfile::tempdir().unwrap();
        let archive = make_zip(dir.path(), None);
        let counters = Arc::new(Counters::default());
        let request = Request::Extract {
            archive: archive.clone(),
            output: None,
            keep_free: u64::MAX / 4,
            verify_first: false,
            keep_archive: false,
            password: None,
            here: false,
            wait_for_space: false,
            names: None,
            held: None,
            merge: false,
        };
        assert_eq!(collect(&request, &counters), ["checking", "no space"]);
        assert!(!session::locate(&archive).unwrap().1.exists());
    }

    #[test]
    fn failures_say_what_happened() {
        let dir = tempfile::tempdir().unwrap();
        let bogus = dir.path().join("notes.zip");
        std::fs::write(&bogus, b"not an archive").unwrap();
        let counters = Arc::new(Counters::default());
        let request = Request::Test {
            archive: bogus,
            password: None,
        };
        let updates = collect(&request, &counters);
        assert_eq!(updates.len(), 2);
        assert!(updates[1].starts_with("failed: "), "{updates:?}");
    }

    #[test]
    fn asks_for_a_password_until_it_is_right() {
        let dir = tempfile::tempdir().unwrap();
        let archive = make_zip(dir.path(), Some("hunter2"));
        let counters = Arc::new(Counters::default());
        let test = Request::Test {
            archive: archive.clone(),
            password: None,
        };
        let (updates, asked) = collect_asking(&test, &counters, &[Some("nope"), Some("hunter2")]);
        assert_eq!(asked, [false, true], "first needed, then wrong");
        assert_eq!(
            updates,
            ["checking", "unlocked hunter2", "verifying", "tested 21"]
        );

        // Closing the prompt gives up without touching anything.
        let mut request = extract(&archive, Some(dir.path().join("out")), false);
        let (updates, _) = collect_asking(&request, &counters, &[None]);
        assert_eq!(
            updates,
            [
                "checking",
                "failed: Extraction cancelled. The archive was not modified."
            ]
        );
        assert!(archive.exists());

        // A remembered password isn't asked for again.
        request.set_password("hunter2".into());
        counters.reset();
        let (updates, asked) = collect_asking(&request, &counters, &[]);
        assert!(asked.is_empty());
        assert_eq!(updates, ["checking", "planned", "working", "extracted"]);
        assert_eq!(
            std::fs::read(dir.path().join("out/data/file7.bin")).unwrap(),
            vec![7u8; 10_700]
        );
    }
}
