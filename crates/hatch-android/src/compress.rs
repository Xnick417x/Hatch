// Multi-format native archive compression and single-stream/LZ4 extraction.

use std::cell::Cell;
use std::collections::HashMap;
use std::fs::{self, File};
use std::io::{self, BufRead, BufReader, BufWriter, Cursor, Read, Seek, SeekFrom, Write};
use std::num::NonZeroU64;
use std::path::{Component, Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicI64, AtomicU64, Ordering};
use std::sync::{Arc, LazyLock, Mutex};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use anyhow::{Context, Result, anyhow, bail};
use serde::Deserialize;
use zip::unstable::write::FileOptionsExt;

use crate::split::{self, PartWriter};

static NEXT_OP_ID: AtomicI64 = AtomicI64::new(1);
const IO_BUF_SIZE: usize = 256 * 1024;
const ZIP64_BYTES_THRESHOLD: u64 = 3_800_000_000;
const ZIP64_ENTRIES_THRESHOLD: usize = 65_000;

fn should_use_zip64(total_bytes: u64, entry_count: usize) -> bool {
    total_bytes >= ZIP64_BYTES_THRESHOLD || entry_count >= ZIP64_ENTRIES_THRESHOLD
}

fn worker_threads() -> u32 {
    std::thread::available_parallelism()
        .map(|n| n.get().clamp(1, 4) as u32)
        .unwrap_or(2)
}

fn copy_buffered<R: Read, W: Write>(reader: &mut R, writer: &mut W, buf: &mut [u8]) -> io::Result<u64> {
    let mut total = 0u64;
    loop {
        let n = reader.read(buf)?;
        if n == 0 {
            return Ok(total);
        }
        writer.write_all(&buf[..n])?;
        total += n as u64;
    }
}

pub struct CompressState {
    pub done: AtomicU64,
    pub total: AtomicU64,
    pub stop: AtomicBool,
    // Files a finished pack left out or did not delete, each with why.
    pub notes: Mutex<Vec<String>>,
}

impl CompressState {
    // Counts bytes written; an error once the operation was stopped.
    pub(crate) fn advance(&self, n: u64) -> io::Result<()> {
        check_stop(self)?;
        self.done.fetch_add(n, Ordering::Relaxed);
        Ok(())
    }
}

static OPS: LazyLock<Mutex<HashMap<i64, Arc<CompressState>>>> = LazyLock::new(Default::default);

pub fn op_new() -> i64 {
    let id = NEXT_OP_ID.fetch_add(1, Ordering::Relaxed);
    let state = Arc::new(CompressState {
        done: AtomicU64::new(0),
        total: AtomicU64::new(0),
        stop: AtomicBool::new(false),
        notes: Mutex::default(),
    });
    OPS.lock().unwrap_or_else(|e| e.into_inner()).insert(id, state);
    id
}

pub fn op_progress(id: i64) -> [i64; 2] {
    match OPS.lock().unwrap_or_else(|e| e.into_inner()).get(&id) {
        Some(s) => [
            s.done.load(Ordering::Relaxed) as i64,
            s.total.load(Ordering::Relaxed) as i64,
        ],
        None => [0, 0],
    }
}

pub fn op_stop(id: i64) {
    if let Some(s) = OPS.lock().unwrap_or_else(|e| e.into_inner()).get(&id) {
        s.stop.store(true, Ordering::Relaxed);
    }
}

pub fn op_notes(id: i64) -> Vec<String> {
    std::mem::take(&mut *state_for(id).notes.lock().unwrap_or_else(|e| e.into_inner()))
}

pub fn op_free(id: i64) {
    OPS.lock().unwrap_or_else(|e| e.into_inner()).remove(&id);
}

pub(crate) fn state_for(id: i64) -> Arc<CompressState> {
    OPS.lock()
        .unwrap_or_else(|e| e.into_inner())
        .get(&id)
        .cloned()
        .unwrap_or_else(|| {
            Arc::new(CompressState {
                done: AtomicU64::new(0),
                total: AtomicU64::new(0),
                stop: AtomicBool::new(false),
                notes: Mutex::default(),
            })
        })
}

// Never Interrupted: io::copy retries that forever.
fn cancelled() -> io::Error {
    io::Error::other("Cancelled")
}

fn check_stop(state: &CompressState) -> io::Result<()> {
    if state.stop.load(Ordering::Relaxed) {
        return Err(cancelled());
    }
    Ok(())
}

struct ProgressReader<R> {
    inner: R,
    state: Arc<CompressState>,
}

impl<R: Read> ProgressReader<R> {
    fn new(inner: R, state: Arc<CompressState>) -> Self {
        Self { inner, state }
    }
}

impl<R: Read> Read for ProgressReader<R> {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        check_stop(&self.state)?;
        let n = self.inner.read(buf)?;
        if n > 0 {
            self.state.done.fetch_add(n as u64, Ordering::Relaxed);
        }
        Ok(n)
    }
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CompressRequest {
    pub sources: Vec<String>,
    pub output: String,
    pub format: String,
    #[serde(default = "default_level")]
    pub level: i32,
    pub password: Option<String>,
    #[serde(default)]
    pub encryption: Option<String>,
    #[serde(default)]
    pub overwrite: bool,
    // Part size in bytes when the archive is split into name.001, name.002 and on.
    #[serde(default)]
    pub split: Option<u64>,
    // Deletes files once they are in the ZIP: items of one folder, no password or split.
    #[serde(default)]
    pub remove_sources: bool,
    // The app deletes the sources afterwards, so what changed meanwhile must not be lost.
    #[serde(default)]
    pub delete_source: bool,
    // RAR only: all files in one compressed stream.
    #[serde(default)]
    pub solid: bool,
    // For a ZIP whose pack stopped: "continue", "finish" as it is, or "restore" its files.
    #[serde(default)]
    pub resume: Option<String>,
}

fn default_level() -> i32 {
    6
}

struct InputEntry {
    disk_path: PathBuf,
    archive_path: String,
    is_dir: bool,
    // A file's size and date when it was listed.
    seen: Option<(u64, Option<SystemTime>)>,
}

fn collect_entries(sources: &[PathBuf], output: &Path, state: &CompressState) -> Result<(Vec<InputEntry>, u64)> {
    let mut out = Vec::new();
    let mut total = 0u64;
    let mut used = std::collections::HashSet::new();
    for src in sources {
        let name = src
            .file_name()
            .ok_or_else(|| anyhow!("invalid source path {}", src.display()))?
            .to_string_lossy()
            .into_owned();
        // Two sources with one name would share a path, so the later is numbered.
        let name = (1..)
            .map(|n| numbered(&name, n))
            .find(|n| used.insert(n.clone()))
            .unwrap_or(name);
        walk_source(src, &name, output, state, &mut out, &mut total)?;
    }
    if out.is_empty() {
        bail!("nothing to compress: links and the archive itself are left out");
    }
    Ok((out, total))
}

// Stops before the sources are deleted if one changed or appeared since they were listed.
fn check_unchanged(before: &[InputEntry], sources: &[PathBuf], output: &Path, state: &CompressState) -> Result<()> {
    let (now, _) = collect_entries(sources, output, state)?;
    let was: HashMap<&Path, _> = before.iter().map(|e| (e.disk_path.as_path(), e.seen)).collect();
    if let Some(e) = now.iter().find(|e| was.get(e.disk_path.as_path()) != Some(&e.seen)) {
        bail!("{} changed while it was compressed, so nothing was deleted. Compress it again", e.disk_path.display());
    }
    Ok(())
}

// The archive being written, its temp file or one of its parts.
fn is_own_output(path: &Path, output: &Path) -> bool {
    let (Some(dir), Some(name)) = (output.parent(), output.file_name()) else {
        return false;
    };
    let same_dir = path.parent().is_some_and(|p| {
        p == dir || matches!((fs::canonicalize(p), fs::canonicalize(dir)), (Ok(a), Ok(b)) if a == b)
    });
    if !same_dir {
        return false;
    }
    let name = name.to_string_lossy();
    let file = path.file_name().unwrap_or_default().to_string_lossy();
    let part = file
        .strip_prefix(&format!("{name}."))
        .is_some_and(|r| r.len() == 3 && r.bytes().all(|b| b.is_ascii_digit()));
    file == name || part || file.starts_with(&format!(".{name}.hatch-compress"))
}

fn walk_source(
    path: &Path,
    rel: &str,
    output: &Path,
    state: &CompressState,
    out: &mut Vec<InputEntry>,
    total: &mut u64,
) -> Result<()> {
    check_stop(state)?;
    let meta = fs::symlink_metadata(path)
        .with_context(|| format!("reading metadata for {}", path.display()))?;
    // A picked source stays in; only a walked folder skips the archive.
    let walked = rel.contains('/');
    if meta.file_type().is_symlink() || (walked && is_own_output(path, output)) {
        return Ok(());
    }
    if meta.is_dir() {
        out.push(InputEntry {
            disk_path: path.to_path_buf(),
            archive_path: rel.to_string(),
            is_dir: true,
            seen: None,
        });
        let mut children: Vec<PathBuf> = fs::read_dir(path)
            .with_context(|| format!("reading folder {}", path.display()))?
            .filter_map(|e| e.ok().map(|d| d.path()))
            .collect();
        children.sort();
        for child in children {
            let child_name = child.file_name().unwrap_or_default().to_string_lossy();
            let child_rel = format!("{rel}/{child_name}");
            walk_source(&child, &child_rel, output, state, out, total)?;
        }
    } else if meta.is_file() {
        *total = total.saturating_add(meta.len());
        out.push(InputEntry {
            disk_path: path.to_path_buf(),
            archive_path: rel.to_string(),
            is_dir: false,
            seen: Some((meta.len(), meta.modified().ok())),
        });
    }
    Ok(())
}

fn zstd_level_for(level: i32) -> i32 {
    match level {
        ..=1 => 1,
        2..=3 => 3,
        4..=6 => 6,
        7..=8 => 12,
        _ => 19,
    }
}

fn append_tar<W: Write>(
    builder: &mut tar::Builder<W>,
    entries: &[InputEntry],
    state: &Arc<CompressState>,
) -> Result<()> {
    for entry in entries {
        check_stop(state)?;
        let mut header = tar::Header::new_gnu();
        if entry.is_dir {
            header.set_entry_type(tar::EntryType::Directory);
            header.set_mode(0o755);
            header.set_size(0);
            builder.append_data(&mut header, &entry.archive_path, io::empty())?;
        } else {
            let file = File::open(&entry.disk_path)
                .with_context(|| format!("opening {}", entry.disk_path.display()))?;
            let meta = file.metadata()?;
            header.set_entry_type(tar::EntryType::Regular);
            header.set_mode(0o644);
            header.set_size(meta.len());
            if let Ok(mtime) = meta
                .modified()
                .and_then(|t| t.duration_since(std::time::UNIX_EPOCH).map_err(io::Error::other))
            {
                header.set_mtime(mtime.as_secs());
            }
            // Exactly the size in the header, or the rest of the tar can't be read.
            let mut reader = ProgressReader::new(BufReader::with_capacity(IO_BUF_SIZE, file), state.clone()).take(meta.len());
            builder.append_data(&mut header, &entry.archive_path, &mut reader)?;
            if reader.limit() > 0 {
                bail!("{} became shorter while it was compressed. Compress it again", entry.disk_path.display());
            }
        }
    }
    Ok(())
}

fn write_zip(
    tmp: &Path,
    entries: &[InputEntry],
    total_bytes: u64,
    req: &CompressRequest,
    state: &Arc<CompressState>,
) -> Result<()> {
    let file = PartWriter::create(tmp, req.split)?;
    let mut writer = zip::ZipWriter::new(BufWriter::with_capacity(IO_BUF_SIZE, file));
    let method = if req.level <= 0 {
        zip::CompressionMethod::Stored
    } else {
        zip::CompressionMethod::Deflated
    };
    let large_file = should_use_zip64(total_bytes, entries.len());
    let dir_opts = zip::write::SimpleFileOptions::default().large_file(large_file);
    let mut file_opts = zip::write::SimpleFileOptions::default()
        .compression_method(method)
        .large_file(large_file);
    if req.level > 0 {
        file_opts = file_opts.compression_level(Some(i64::from(req.level.clamp(1, 9))));
    }
    if let Some(pw) = req.password.as_deref().filter(|p| !p.is_empty()) {
        file_opts = match req.encryption.as_deref().unwrap_or("aes256") {
            "aes128" => file_opts.with_aes_encryption(zip::AesMode::Aes128, pw),
            "zipcrypto" => file_opts
                .with_deprecated_encryption(pw.as_bytes())
                .map_err(|e| anyhow!("configuring ZipCrypto encryption: {e}"))?,
            _ => file_opts.with_aes_encryption(zip::AesMode::Aes256, pw),
        };
    }
    let mut buf = vec![0u8; IO_BUF_SIZE];
    for entry in entries {
        check_stop(state)?;
        if entry.is_dir {
            writer.add_directory(format!("{}/", entry.archive_path), dir_opts)?;
        } else {
            let src = File::open(&entry.disk_path)?;
            let entry_len = src.metadata().map(|m| m.len()).unwrap_or(0);
            let opts = if !large_file && entry_len >= ZIP64_BYTES_THRESHOLD {
                file_opts.large_file(true)
            } else {
                file_opts
            };
            writer.start_file(&entry.archive_path, opts)?;
            let mut reader = ProgressReader::new(BufReader::with_capacity(IO_BUF_SIZE, src), state.clone());
            copy_buffered(&mut reader, &mut writer, &mut buf)?;
        }
    }
    writer.finish()?;
    Ok(())
}

fn write_7z(tmp: &Path, entries: &[InputEntry], req: &CompressRequest, state: &Arc<CompressState>) -> Result<()> {
    let out = BufWriter::with_capacity(IO_BUF_SIZE, PartWriter::create(tmp, req.split)?);
    let mut writer = sevenz_rust2::ArchiveWriter::new(out)
        .map_err(|e| anyhow!("creating 7z archive: {e}"))?;
    let codec: sevenz_rust2::EncoderConfiguration = if req.level <= 0 {
        sevenz_rust2::EncoderMethod::COPY.into()
    } else {
        sevenz_rust2::encoder_options::Lzma2Options::from_level_mt(
            req.level.clamp(1, 9) as u32,
            worker_threads(),
            4 << 20,
        )
        .into()
    };
    if let Some(pw) = req.password.as_deref().filter(|p| !p.is_empty()) {
        writer.set_content_methods(vec![
            sevenz_rust2::encoder_options::AesEncoderOptions::new(sevenz_rust2::Password::new(pw)).into(),
            codec,
        ]);
        writer.set_encrypt_header(req.encryption.as_deref() != Some("aes256_no_headers"));
    } else {
        writer.set_content_methods(vec![codec]);
    }
    for entry in entries {
        check_stop(state)?;
        if entry.is_dir {
            writer
                .push_archive_entry::<&[u8]>(
                    sevenz_rust2::ArchiveEntry::new_directory(&entry.archive_path),
                    None,
                )
                .map_err(|e| anyhow!("adding folder {}: {e}", entry.archive_path))?;
        } else {
            let src = File::open(&entry.disk_path)?;
            let reader = ProgressReader::new(BufReader::with_capacity(IO_BUF_SIZE, src), state.clone());
            writer
                .push_archive_entry(
                    sevenz_rust2::ArchiveEntry::new_file(&entry.archive_path),
                    Some(reader),
                )
                .map_err(|e| anyhow!("adding file {}: {e}", entry.archive_path))?;
        }
    }
    writer.finish().map_err(|e| anyhow!("finishing 7z archive: {e}"))?;
    Ok(())
}

// openrar writes whole files itself, so a split RAR is cut into parts afterwards.
#[cfg(feature = "openrar")]
fn write_rar(tmp: &Path, entries: &[InputEntry], req: &CompressRequest, state: &Arc<CompressState>) -> Result<()> {
    let whole = if req.split.is_some() { tmp.with_extension("hatch-rar") } else { tmp.to_path_buf() };
    let list: Vec<(PathBuf, String)> = entries.iter().map(|e| (e.disk_path.clone(), e.archive_path.clone())).collect();
    let opts = crate::openrar::Options {
        method: crate::openrar::method_for(req.level),
        password: req.password.as_deref(),
        encrypt_names: req.encryption.as_deref() != Some("aes256_no_headers"),
        solid: req.solid,
        threads: worker_threads(),
    };
    let mut progress = |done: u64, total: u64| {
        state.done.store(done, Ordering::Relaxed);
        state.total.store(total, Ordering::Relaxed);
    };
    let stopped = || state.stop.load(Ordering::Relaxed);
    crate::openrar::create(&whole, &list, &opts, &mut progress, &stopped)?;
    if req.split.is_some() {
        let copied = (|| -> io::Result<()> {
            let mut out = BufWriter::with_capacity(IO_BUF_SIZE, PartWriter::create(tmp, req.split)?);
            copy_buffered(&mut File::open(&whole)?, &mut out, &mut vec![0u8; IO_BUF_SIZE])?;
            out.flush()
        })();
        let _ = fs::remove_file(&whole);
        copied?;
    }
    Ok(())
}

fn write_single_stream(
    tmp: &Path,
    sources: &[PathBuf],
    format: &str,
    level: i32,
    split: Option<u64>,
    state: &Arc<CompressState>,
) -> Result<()> {
    if sources.len() != 1 || !sources[0].is_file() {
        bail!("format {format} only supports compressing a single file");
    }
    let src = File::open(&sources[0])?;
    state.total.store(src.metadata()?.len(), Ordering::Relaxed);
    let mut reader = ProgressReader::new(BufReader::with_capacity(IO_BUF_SIZE, src), state.clone());
    let out = BufWriter::with_capacity(IO_BUF_SIZE, PartWriter::create(tmp, split)?);
    let mut buf = vec![0u8; IO_BUF_SIZE];
    match format {
        "gz" => {
            let mut enc = flate2::write::GzEncoder::new(out, flate2::Compression::new(level.clamp(0, 9) as u32));
            copy_buffered(&mut reader, &mut enc, &mut buf)?;
            enc.finish()?;
        }
        "bz2" => {
            let mut enc = bzip2::write::BzEncoder::new(out, bzip2::Compression::new(level.clamp(1, 9) as u32));
            copy_buffered(&mut reader, &mut enc, &mut buf)?;
            enc.finish()?;
        }
        "xz" => {
            let mut opts = lzma_rust2::XzOptions::with_preset(level.clamp(0, 9) as u32);
            opts.set_block_size(NonZeroU64::new(4 << 20));
            let mut enc = lzma_rust2::XzWriterMt::new(out, opts, worker_threads())?;
            copy_buffered(&mut reader, &mut enc, &mut buf)?;
            enc.finish()?;
        }
        "zst" => {
            let mut enc = zstd::stream::write::Encoder::new(out, zstd_level_for(level))?;
            enc.set_parameter(zstd::zstd_safe::CParameter::ChecksumFlag(true))?;
            let _ = enc.multithread(worker_threads());
            copy_buffered(&mut reader, &mut enc, &mut buf)?;
            enc.finish()?;
        }
        "lz4" => {
            let mut enc = lz4_flex::frame::FrameEncoder::new(out);
            copy_buffered(&mut reader, &mut enc, &mut buf)?;
            enc.finish()?;
        }
        other => bail!("unsupported format: {other}"),
    }
    Ok(())
}

// The folder the picked items share, and their names in it.
fn items_of(sources: &[String]) -> Result<(PathBuf, Vec<String>)> {
    let mut folder: Option<&Path> = None;
    let mut items = Vec::with_capacity(sources.len());
    for source in sources {
        let path = Path::new(source);
        let (Some(parent), Some(name)) = (path.parent(), path.file_name()) else { bail!("{source} is not in a folder") };
        if folder.is_some_and(|f| f != parent) {
            bail!("deleting files as they are added needs items from one folder");
        }
        folder = Some(parent);
        items.push(name.to_str().ok_or_else(|| anyhow!("{source}: the name is not valid Unicode"))?.to_owned());
    }
    Ok((folder.ok_or_else(|| anyhow!("no source files provided"))?.to_path_buf(), items))
}

// The folder and items of the stopped pack into `output`, from its journal's first line.
fn stopped_pack(output: &Path) -> Result<Option<(PathBuf, Option<Vec<String>>)>> {
    use hatchzip_core::pack::remove::JOURNAL_SUFFIX;
    #[derive(Deserialize)]
    struct Head {
        source: PathBuf,
        items: Option<Vec<String>>,
    }
    let mut journal = output.as_os_str().to_owned();
    journal.push(JOURNAL_SUFFIX);
    let file = match File::open(&journal) {
        Ok(f) => f,
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => return Ok(None),
        Err(e) => return Err(e).context("reading the progress of this ZIP"),
    };
    let head = serde_json::Deserializer::from_reader(BufReader::new(file)).into_iter::<Head>().next();
    let head = head.ok_or_else(|| anyhow!("the progress of this ZIP is empty"))?.context("reading the progress of this ZIP")?;
    Ok(Some((head.source, head.items)))
}

const PACK_KEEP_FREE: u64 = 256 << 20;

// Goes on with a stopped pack, ends it as a normal ZIP, or puts its files back.
fn resume_pack(output: &Path, how: &str, state: &Arc<CompressState>) -> Result<bool> {
    use hatchzip_core::pack::{Method, remove};
    let Some((source, items)) = stopped_pack(output)? else {
        bail!("{} has no unfinished compression to go on with", output.display())
    };
    let known = |e: anyhow::Error| {
        if format!("{e:#}").contains("has no record") {
            return anyhow!("Hatch has no record of starting this ZIP. \"Finish as it is\" still makes a normal ZIP of the files in it");
        }
        e
    };
    match how {
        "continue" => {
            // The method is only for a new pack; this one keeps its own.
            let opts = remove::Options { method: Method::Store, encrypt: false, keep_free: PACK_KEEP_FREE, keep_hard_links: false, drop_metadata: false, allow_sparse: false };
            let plan = match items {
                Some(items) => remove::plan_items(&source, &items, output, &opts),
                None => remove::plan(&source, output, &opts),
            };
            run_pack(plan.map_err(known)?, state)
        }
        "finish" => remove::finish(output, None, &state.stop).map(|_| true),
        "restore" => {
            let mut work = output.as_os_str().to_owned();
            work.push(remove::WORK_SUFFIX);
            state.total.store(std::fs::metadata(&work).map_or(0, |m| m.len()), Ordering::Relaxed);
            let mut progress = || {
                let state = state.clone();
                hatchzip_core::engine::Progress {
                    on_bytes: Box::new(move |n| {
                        state.done.fetch_add(n, Ordering::Relaxed);
                    }),
                    on_commit: Box::new(|_| {}),
                }
            };
            match remove::restore(output, None, None, PACK_KEEP_FREE, &state.stop, &mut progress).map_err(known)? {
                remove::RestoreOutcome::Finished(done) => {
                    state.notes.lock().unwrap_or_else(|e| e.into_inner()).extend(done.warning);
                    Ok(true)
                }
                remove::RestoreOutcome::Paused => bail!("Stopped. Put the files back again to go on"),
            }
        }
        other => bail!("unknown way to go on with a ZIP: {other}"),
    }
}

// Upstream's pack: each batch is written, flushed and read back before its files go.
fn pack_removing(req: &CompressRequest, output: &Path, state: &CompressState) -> Result<bool> {
    use hatchzip_core::pack::{Method, remove};
    if !req.format.eq_ignore_ascii_case("zip") || req.password.is_some() || req.split.is_some() {
        bail!("deleting files as they are added needs a plain ZIP");
    }
    let method = match req.level { l if l <= 0 => Method::Store, l => Method::Deflate(l.clamp(1, 9) as u32) };
    let opts = remove::Options { method, encrypt: false, keep_free: PACK_KEEP_FREE, keep_hard_links: false, drop_metadata: false, allow_sparse: false };
    let plan = match req.sources.as_slice() {
        [source] if Path::new(source).is_dir() => remove::plan(Path::new(source), output, &opts)?,
        sources => {
            let (folder, items) = items_of(sources)?;
            if stopped_pack(output)?.is_some_and(|(_, packed)| packed.as_ref() != Some(&items)) {
                let name = output.file_name().unwrap_or_default().to_string_lossy();
                bail!("An unfinished ZIP with this name is here. Tap {name}{} in Files to continue it or put its files back", remove::WORK_SUFFIX);
            }
            remove::plan_items(&folder, &items, output, &opts)?
        }
    };
    run_pack(plan, state)
}

fn run_pack(plan: hatchzip_core::pack::remove::Plan, state: &CompressState) -> Result<bool> {
    use hatchzip_core::pack::remove;
    state.total.store(plan.bytes, Ordering::Relaxed);
    let mut read = |n: u64| {
        state.done.fetch_add(n, Ordering::Relaxed);
    };
    let mut committed = |_: u64| {};
    let mut progress = remove::Progress { read: &mut read, committed: &mut committed };
    match remove::run(plan, None, &state.stop, &mut progress)? {
        remove::Outcome::Finished(report) => {
            let left = report.left.iter().map(|(name, why)| format!("{name} is not in the ZIP: {why}"));
            let kept = report.kept.iter().map(|(name, why)| format!("{name} was not deleted: {why}"));
            state.notes.lock().unwrap_or_else(|e| e.into_inner()).extend(left.chain(kept));
            Ok(true)
        }
        remove::Outcome::Paused => bail!("Stopped. Tap the unfinished ZIP in Files to go on"),
    }
}

pub fn compress_run(request_json: &str, op_id: i64) -> Result<bool> {
    let req: CompressRequest =
        serde_json::from_str(request_json).context("invalid compression request")?;
    let output = PathBuf::from(&req.output);
    if let Some(how) = &req.resume {
        return resume_pack(&output, how, &state_for(op_id));
    }
    if req.sources.is_empty() {
        bail!("no source files provided");
    }
    if req.remove_sources {
        return pack_removing(&req, &output, &state_for(op_id));
    }
    if output.is_dir() {
        bail!("{} is a folder", output.display());
    }
    // A split set starts at name.001, so that is the name that must be free too.
    let first_part = split::final_part(&output, 0);
    if (output.exists() || (req.split.is_some() && first_part.exists())) && !req.overwrite {
        bail!("{} already exists", if output.exists() { output.display() } else { first_part.display() });
    }
    let parent = output.parent().ok_or_else(|| anyhow!("invalid output path"))?;
    let name = output.file_name().unwrap_or_default().to_string_lossy();
    let tmp = parent.join(format!(".{name}.hatch-compress"));
    let state = state_for(op_id);
    let sources: Vec<PathBuf> = req.sources.iter().map(PathBuf::from).collect();
    let fmt = req.format.to_ascii_lowercase();

    let res = (|| -> Result<()> {
        if matches!(fmt.as_str(), "gz" | "bz2" | "xz" | "zst" | "lz4") {
            let entries = if req.delete_source { collect_entries(&sources, &output, &state)?.0 } else { Vec::new() };
            write_single_stream(&tmp, &sources, &fmt, req.level, req.split, &state)?;
            return if req.delete_source { check_unchanged(&entries, &sources, &output, &state) } else { Ok(()) };
        }
        let (entries, total) = collect_entries(&sources, &output, &state)?;
        state.total.store(total, Ordering::Relaxed);
        match fmt.as_str() {
            "zip" => write_zip(&tmp, &entries, total, &req, &state)?,
            "7z" => write_7z(&tmp, &entries, &req, &state)?,
            #[cfg(feature = "openrar")]
            "rar" => write_rar(&tmp, &entries, &req, &state)?,
            "tar" => {
                let mut builder = tar::Builder::new(BufWriter::with_capacity(IO_BUF_SIZE, PartWriter::create(&tmp, req.split)?));
                append_tar(&mut builder, &entries, &state)?;
                builder.finish()?;
            }
            "tar.gz" => {
                let enc = flate2::write::GzEncoder::new(
                    BufWriter::with_capacity(IO_BUF_SIZE, PartWriter::create(&tmp, req.split)?),
                    flate2::Compression::new(req.level.clamp(0, 9) as u32),
                );
                let mut builder = tar::Builder::new(enc);
                append_tar(&mut builder, &entries, &state)?;
                builder.into_inner()?.finish()?;
            }
            "tar.bz2" => {
                let enc = bzip2::write::BzEncoder::new(
                    BufWriter::with_capacity(IO_BUF_SIZE, PartWriter::create(&tmp, req.split)?),
                    bzip2::Compression::new(req.level.clamp(1, 9) as u32),
                );
                let mut builder = tar::Builder::new(enc);
                append_tar(&mut builder, &entries, &state)?;
                builder.into_inner()?.finish()?;
            }
            "tar.xz" => {
                let mut opts = lzma_rust2::XzOptions::with_preset(req.level.clamp(0, 9) as u32);
                opts.set_block_size(NonZeroU64::new(4 << 20));
                let enc = lzma_rust2::XzWriterMt::new(
                    BufWriter::with_capacity(IO_BUF_SIZE, PartWriter::create(&tmp, req.split)?),
                    opts,
                    worker_threads(),
                )?;
                let mut builder = tar::Builder::new(enc);
                append_tar(&mut builder, &entries, &state)?;
                builder.into_inner()?.finish()?;
            }
            "tar.zst" => {
                let mut enc = zstd::stream::write::Encoder::new(
                    BufWriter::with_capacity(IO_BUF_SIZE, PartWriter::create(&tmp, req.split)?),
                    zstd_level_for(req.level),
                )?;
                enc.set_parameter(zstd::zstd_safe::CParameter::ChecksumFlag(true))?;
                let _ = enc.multithread(worker_threads());
                let mut builder = tar::Builder::new(enc);
                append_tar(&mut builder, &entries, &state)?;
                builder.into_inner()?.finish()?;
            }
            "tar.lz4" => {
                let enc = lz4_flex::frame::FrameEncoder::new(BufWriter::with_capacity(IO_BUF_SIZE, PartWriter::create(&tmp, req.split)?));
                let mut builder = tar::Builder::new(enc);
                append_tar(&mut builder, &entries, &state)?;
                builder.into_inner()?.finish()?;
            }
            other => bail!("unsupported format: {other}"),
        }
        if req.delete_source {
            check_unchanged(&entries, &sources, &output, &state)?;
        }
        Ok(())
    })();

    if let Err(e) = res {
        split::remove_parts(&tmp, 0);
        return Err(e);
    }
    if state.stop.load(Ordering::Relaxed) {
        split::remove_parts(&tmp, 0);
        bail!("Cancelled");
    }
    let made = split::finish(&tmp, &output)?;
    // A replaced archive leaves no old single file or old parts behind.
    if req.overwrite {
        if made == output {
            for i in 0.. {
                if fs::remove_file(split::final_part(&output, i)).is_err() {
                    break;
                }
            }
        } else {
            let _ = fs::remove_file(&output);
        }
    }
    Ok(true)
}

fn safe_rel_path(raw: &Path) -> Result<PathBuf> {
    let mut clean = PathBuf::new();
    for comp in raw.components() {
        match comp {
            Component::Normal(p) => clean.push(p),
            Component::CurDir => {}
            _ => bail!("unsafe archive path {}", raw.display()),
        }
    }
    if clean.as_os_str().is_empty() {
        bail!("empty archive path");
    }
    Ok(clean)
}

fn unpack_tar_stream<R: Read>(
    reader: R,
    out_dir: &Path,
    stop: &AtomicBool,
) -> Result<()> {
    fs::create_dir_all(out_dir)?;
    let read = Cell::new(0);
    let mut reader = Counted { inner: reader, read: &read };
    let mut buf = vec![0u8; IO_BUF_SIZE];
    let mut made = Made::default();
    loop {
        if stop.load(Ordering::Relaxed) {
            return Err(cancelled().into());
        }
        // One entry per Archive, which would skip data that is not there.
        let (start, stored) = {
            let mut archive = tar::Archive::new(&mut reader);
            let Some(entry) = archive.entries()?.next() else {
                // Last, since each file made in a folder changes its date.
                for (folder, time) in made.folders.iter().rev() {
                    set_time(folder, *time);
                }
                return Ok(());
            };
            let mut entry = entry?;
            let start = read.get();
            let stored = stored_size(&mut entry)?;
            unpack_tar_entry(&mut entry, out_dir, stop, &mut buf, &mut made)?;
            (start, stored)
        };
        let left = stored
            .checked_next_multiple_of(512)
            .and_then(|end| end.checked_sub(read.get() - start))
            .ok_or_else(|| anyhow!("a size in the tar is invalid"))?;
        if io::copy(&mut reader.by_ref().take(left), &mut io::sink())? != left {
            bail!("the tar ends inside an entry, so it was cut off");
        }
    }
}

// What a tar has made so far: files by their name in it, and folders to date.
#[derive(Default)]
struct Made {
    files: HashMap<PathBuf, PathBuf>,
    folders: Vec<(PathBuf, Option<SystemTime>)>,
}

struct Counted<'a, R> {
    inner: R,
    read: &'a Cell<u64>,
}

impl<R: Read> Read for Counted<'_, R> {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        let n = self.inner.read(buf)?;
        self.read.set(self.read.get() + n as u64);
        Ok(n)
    }
}

// Links and folders have no data, whatever size they claim; a pax link may.
fn stored_size<R: Read>(entry: &mut tar::Entry<'_, R>) -> Result<u64> {
    let etype = entry.header().entry_type();
    if etype.is_dir()
        || etype.is_symlink()
        || (etype.is_hard_link() && entry.pax_extensions()?.is_none())
    {
        return Ok(0);
    }
    // A sparse entry's size() counts its holes too.
    Ok(if etype.is_gnu_sparse() { entry.header().entry_size()? } else { entry.size() })
}

fn unpack_tar_entry<R: Read>(
    entry: &mut tar::Entry<'_, R>,
    out_dir: &Path,
    stop: &AtomicBool,
    buf: &mut [u8],
    made: &mut Made,
) -> Result<()> {
    let sparse = pax_sparse(entry)?;
    let time = entry_time(entry)?;
    let path = match &sparse {
        Some((name, _)) => name.clone(),
        None => entry.path()?.into_owned(),
    };
    let Ok(rel) = safe_rel_path(&path) else {
        return Ok(());
    };
    let target = out_dir.join(storage_path(&rel));
    let etype = entry.header().entry_type();
    let is_file = etype.is_file() || etype.is_contiguous() || etype.is_gnu_sparse();
    // V7 tars end a folder's name with a slash; GNU's incremental ones use D.
    let slash = is_file && sparse.is_none() && entry.path_bytes().ends_with(b"/");
    if etype.is_dir() || etype.as_byte() == b'D' || slash {
        if !target.exists() {
            made.folders.push((target.clone(), time));
        }
        fs::create_dir_all(&target)?;
    } else if is_file {
        let target = free_target(&target)?;
        let mut out = File::create_new(&target)?;
        let res = match sparse {
            Some((_, size)) => write_pax_sparse(entry, &mut out, size, stop, buf),
            None if etype.is_gnu_sparse() => write_with_holes(entry, &mut out, stop, buf),
            None => copy_until_stopped(entry, &mut out, stop, buf).map(|_| ()),
        };
        if let Err(e) = res {
            let _ = fs::remove_file(&target);
            return Err(e);
        }
        set_time(&target, time);
        made.files.insert(rel, target);
    } else if etype.is_symlink() || etype.is_hard_link() {
        let Some(link) = entry.link_name()? else {
            return Ok(());
        };
        let target = free_target(&target)?;
        let linked = safe_rel_path(&link).ok().and_then(|l| made.files.get(&l));
        match linked.filter(|_| etype.is_hard_link()) {
            Some(file) => {
                copy_linked(file, &target, stop, buf)?;
                set_time(&target, time);
            }
            None => write_link(&target, &link)?,
        }
        made.files.insert(rel, target);
    }
    Ok(())
}

// The entry's date: the pax one with its fraction, else the header's.
fn entry_time<R: Read>(entry: &mut tar::Entry<'_, R>) -> Result<Option<SystemTime>> {
    let mut pax = None;
    for record in entry.pax_extensions()?.into_iter().flatten() {
        let record = record?;
        if record.key_bytes() == b"mtime" {
            pax = record.value().ok().and_then(pax_time);
        }
    }
    Ok(pax.or_else(|| at_seconds(entry.header().mtime().ok()? as i64)))
}

fn at_seconds(seconds: i64) -> Option<SystemTime> {
    let by = Duration::from_secs(seconds.unsigned_abs());
    if seconds < 0 { UNIX_EPOCH.checked_sub(by) } else { UNIX_EPOCH.checked_add(by) }
}

fn pax_time(text: &str) -> Option<SystemTime> {
    let (whole, part) = text.split_once('.').unwrap_or((text, ""));
    let nanos: u32 = format!("{part:0<9}").get(..9)?.parse().ok()?;
    let base = at_seconds(whole.parse().ok()?)?;
    let part = Duration::from_nanos(nanos.into());
    // -1.25 is a quarter second before -1, not after it.
    if whole.starts_with('-') { base.checked_sub(part) } else { base.checked_add(part) }
}

// Best effort: a file without its date is still the whole file.
fn set_time(path: &Path, time: Option<SystemTime>) {
    if let (Some(time), Ok(file)) = (time, File::open(path)) {
        let _ = file.set_modified(time);
    }
}

// The path with every name shared storage refuses changed, as the engine does.
fn storage_path(rel: &Path) -> PathBuf {
    rel.iter()
        .map(|part| {
            let name = part.to_string_lossy();
            hatchzip_core::name_problem(&name)
                .and_then(|_| hatchzip_core::safe_name(&name, 1))
                .map_or_else(|| part.to_owned(), Into::into)
        })
        .collect()
}

// A hard link is its file again, copied since shared storage has no hard links.
fn copy_linked(file: &Path, target: &Path, stop: &AtomicBool, buf: &mut [u8]) -> Result<()> {
    if fs::symlink_metadata(file)?.is_symlink() {
        return write_link(target, &fs::read_link(file)?);
    }
    let mut out = File::create_new(target)?;
    if let Err(e) = write_with_holes(&mut File::open(file)?, &mut out, stop, buf) {
        let _ = fs::remove_file(target);
        return Err(e);
    }
    Ok(())
}

fn copy_until_stopped<R: Read>(
    from: &mut R,
    out: &mut File,
    stop: &AtomicBool,
    buf: &mut [u8],
) -> Result<u64> {
    let mut out = BufWriter::with_capacity(IO_BUF_SIZE, out);
    let mut total = 0;
    loop {
        if stop.load(Ordering::Relaxed) {
            return Err(cancelled().into());
        }
        let n = from.read(buf)?;
        if n == 0 {
            out.flush()?;
            return Ok(total);
        }
        out.write_all(&buf[..n])?;
        total += n as u64;
    }
}

// Zeros are skipped over, so the holes of a sparse file take no space.
fn write_with_holes<R: Read>(
    from: &mut R,
    out: &mut File,
    stop: &AtomicBool,
    buf: &mut [u8],
) -> Result<()> {
    let mut at = 0;
    loop {
        if stop.load(Ordering::Relaxed) {
            return Err(cancelled().into());
        }
        let n = from.read(buf)?;
        if n == 0 {
            return Ok(out.set_len(at)?);
        }
        if buf[..n].iter().any(|&b| b != 0) {
            out.seek(SeekFrom::Start(at))?;
            out.write_all(&buf[..n])?;
        }
        at += n as u64;
    }
}

// The real name and size of a pax 1.0 sparse file, as bsdtar and GNU tar write it.
fn pax_sparse<R: Read>(entry: &mut tar::Entry<'_, R>) -> Result<Option<(PathBuf, u64)>> {
    use std::os::unix::ffi::OsStrExt;
    let (mut found, mut version, mut name, mut size) = (false, [None, None], None, None);
    for record in entry.pax_extensions()?.into_iter().flatten() {
        let record = record?;
        let Some(key) = record.key_bytes().strip_prefix(b"GNU.sparse.") else {
            continue;
        };
        found = true;
        let number = || std::str::from_utf8(record.value_bytes()).ok()?.parse::<u64>().ok();
        match key {
            b"major" => version[0] = number(),
            b"minor" => version[1] = number(),
            b"realsize" => size = number(),
            b"name" => name = Some(PathBuf::from(std::ffi::OsStr::from_bytes(record.value_bytes()))),
            _ => {}
        }
    }
    match (version, name, size) {
        _ if !found => Ok(None),
        ([Some(1), Some(0)], Some(name), Some(size)) => Ok(Some((name, size))),
        _ => bail!("'{}' is a sparse file in an old form Hatch can't extract", entry.path()?.display()),
    }
}

// The data starts with a text map of the pieces, padded to 512 bytes.
fn write_pax_sparse<R: Read>(
    entry: &mut R,
    out: &mut File,
    size: u64,
    stop: &AtomicBool,
    buf: &mut [u8],
) -> Result<()> {
    let mut at = 0;
    for (offset, len) in sparse_map(entry)? {
        let end = offset.checked_add(len).filter(|&end| offset >= at && end <= size);
        at = end.ok_or_else(|| anyhow!("the map of a sparse file is damaged"))?;
        out.seek(SeekFrom::Start(offset))?;
        if copy_until_stopped(&mut entry.by_ref().take(len), out, stop, buf)? != len {
            bail!("the tar ends inside a sparse file, so it was cut off");
        }
    }
    Ok(out.set_len(size)?)
}

fn sparse_map<R: Read>(from: &mut R) -> Result<Vec<(u64, u64)>> {
    let mut block = [0u8; 512];
    let mut at = block.len();
    let mut number = || -> Result<u64> {
        let mut n = 0u64;
        loop {
            if at == block.len() {
                from.read_exact(&mut block)?;
                at = 0;
            }
            let c = block[at];
            at += 1;
            if c == b'\n' {
                return Ok(n);
            }
            n = Some(c)
                .filter(u8::is_ascii_digit)
                .and_then(|c| n.checked_mul(10)?.checked_add(u64::from(c - b'0')))
                .ok_or_else(|| anyhow!("the map of a sparse file is damaged"))?;
        }
    };
    let pieces = number()?;
    (0..pieces).map(|_| Ok((number()?, number()?))).collect()
}

// A free name beside `target`, so nothing already there is replaced.
fn free_target(target: &Path) -> Result<PathBuf> {
    let dir = target.parent().ok_or_else(|| anyhow!("no folder for {}", target.display()))?;
    fs::create_dir_all(dir)?;
    let name = target.file_name().map(|n| n.to_string_lossy().into_owned()).unwrap_or_default();
    Ok(free_name(dir, &name))
}

// A real link where storage allows it, else a text file holding its target.
fn write_link(path: &Path, link: &Path) -> Result<()> {
    use std::os::unix::ffi::OsStrExt;
    if std::os::unix::fs::symlink(link, path).is_ok() {
        return Ok(());
    }
    let mut out = File::create_new(path)?;
    out.write_all(link.as_os_str().as_bytes())?;
    Ok(())
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum StreamCodec {
    Gz,
    Bz2,
    Xz,
    Zst,
    Lz4,
}

fn detect_stream_magic(head: &[u8]) -> Option<StreamCodec> {
    if head.len() >= 6 && head.starts_with(b"\xFD7zXZ\x00") {
        return Some(StreamCodec::Xz);
    }
    if head.len() >= 2 && head.starts_with(b"\x1F\x8B") {
        return Some(StreamCodec::Gz);
    }
    if head.len() >= 3 && head.starts_with(b"BZh") {
        return Some(StreamCodec::Bz2);
    }
    if head.len() >= 4 {
        let magic = u32::from_le_bytes([head[0], head[1], head[2], head[3]]);
        if magic == 0xFD2F_B528 || (magic & 0xFFFF_FFF0) == 0x184D_2A50 {
            return Some(StreamCodec::Zst);
        }
        if magic == 0x184D_2204 {
            return Some(StreamCodec::Lz4);
        }
    }
    None
}

fn codec_from_name(lower: &str) -> Option<(StreamCodec, &'static str, bool)> {
    for (ext, codec) in [
        (".tar.xz", StreamCodec::Xz),
        (".txz", StreamCodec::Xz),
        (".tar.gz", StreamCodec::Gz),
        (".tgz", StreamCodec::Gz),
        (".taz", StreamCodec::Gz),
        (".tar.bz2", StreamCodec::Bz2),
        (".tbz2", StreamCodec::Bz2),
        (".tbz", StreamCodec::Bz2),
        (".tar.zst", StreamCodec::Zst),
        (".tzst", StreamCodec::Zst),
        (".tar.lz4", StreamCodec::Lz4),
        (".tlz4", StreamCodec::Lz4),
    ] {
        if lower.ends_with(ext) {
            return Some((codec, ext, true));
        }
    }
    for (ext, codec) in [
        (".xz", StreamCodec::Xz),
        (".gz", StreamCodec::Gz),
        (".bz2", StreamCodec::Bz2),
        (".zst", StreamCodec::Zst),
        (".lz4", StreamCodec::Lz4),
    ] {
        if lower.ends_with(ext) {
            return Some((codec, ext, false));
        }
    }
    None
}

// Reads every stream joined in one file; zeros after the last are padding.
struct Joined<D, R> {
    current: Option<D>,
    start: fn(R) -> D,
    finish: fn(D) -> R,
}

impl<D: Read, R: BufRead> Joined<D, R> {
    fn new(input: R, start: fn(R) -> D, finish: fn(D) -> R) -> Self {
        Self { current: Some(start(input)), start, finish }
    }
}

impl<D: Read, R: BufRead> Read for Joined<D, R> {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        while let Some(current) = self.current.as_mut() {
            let n = current.read(buf)?;
            if n > 0 || buf.is_empty() {
                return Ok(n);
            }
            let Some(done) = self.current.take() else { break };
            let mut input = (self.finish)(done);
            match input.fill_buf()?.first() {
                None => {}
                Some(0) => skip_padding(input)?,
                Some(_) => self.current = Some((self.start)(input)),
            }
        }
        Ok(0)
    }
}

fn skip_padding(mut input: impl BufRead) -> io::Result<()> {
    loop {
        let data = input.fill_buf()?;
        if data.iter().any(|&b| b != 0) {
            return Err(io::Error::new(io::ErrorKind::InvalidData, "data after the zero padding"));
        }
        let n = data.len();
        if n == 0 {
            return Ok(());
        }
        input.consume(n);
    }
}

fn wrap_stream_decoder<'a>(
    codec: StreamCodec,
    reader: Box<dyn Read + 'a>,
) -> Result<Box<dyn Read + 'a>> {
    Ok(match codec {
        StreamCodec::Gz => Box::new(Joined::new(
            BufReader::with_capacity(IO_BUF_SIZE, reader),
            flate2::bufread::GzDecoder::new,
            flate2::bufread::GzDecoder::into_inner,
        )),
        StreamCodec::Bz2 => Box::new(Joined::new(
            BufReader::with_capacity(IO_BUF_SIZE, reader),
            bzip2::bufread::BzDecoder::new,
            bzip2::bufread::BzDecoder::into_inner,
        )),
        StreamCodec::Xz => Box::new(lzma_rust2::XzReader::new(reader, true)),
        StreamCodec::Zst => Box::new(zstd::stream::read::Decoder::new(reader)?),
        StreamCodec::Lz4 => Box::new(Joined::new(
            BufReader::with_capacity(IO_BUF_SIZE, reader),
            lz4_flex::frame::FrameDecoder::new,
            lz4_flex::frame::FrameDecoder::into_inner,
        )),
    })
}

fn read_up_to(r: &mut dyn Read, buf: &mut [u8]) -> io::Result<usize> {
    let mut n = 0;
    while n < buf.len() {
        match r.read(&mut buf[n..])? {
            0 => break,
            k => n += k,
        }
    }
    Ok(n)
}

fn looks_like_tar(head: &[u8]) -> bool {
    if head.len() < 512 || head[0] == 0 {
        return false;
    }
    if &head[257..262] == b"ustar" {
        return true;
    }
    let chk_field = &head[148..156];
    let chk_str = std::str::from_utf8(chk_field)
        .unwrap_or("")
        .trim_matches(|c: char| c == '\0' || c.is_ascii_whitespace());
    let Ok(expected) = u32::from_str_radix(chk_str, 8) else {
        return false;
    };
    let sum: u32 = head
        .iter()
        .enumerate()
        .map(|(i, &b)| if (148..156).contains(&i) { 32u32 } else { u32::from(b) })
        .sum();
    sum == expected
}

pub fn is_compressed_tar(path: &Path) -> bool {
    let lower = path
        .file_name()
        .map(|n| n.to_string_lossy().to_ascii_lowercase())
        .unwrap_or_default();
    codec_from_name(&lower).is_some_and(|(_, _, is_tar)| is_tar)
}

fn extract_stream_reader<'a>(
    mut stream: Box<dyn Read + 'a>,
    name: &str,
    out_dir: &Path,
    stop: &AtomicBool,
    initial_codec: StreamCodec,
    suffix: &str,
    name_is_tar: bool,
) -> Result<String> {
    stream = wrap_stream_decoder(initial_codec, stream)?;
    let mut head = vec![0u8; 512];
    let mut n = read_up_to(&mut *stream, &mut head)?;
    head.truncate(n);

    // Unwraps nested stream layers, up to three deep.
    for _ in 0..3 {
        if let Some(inner_codec) = detect_stream_magic(&head) {
            let chained: Box<dyn Read + 'a> = Box::new(Cursor::new(head).chain(stream));
            stream = wrap_stream_decoder(inner_codec, chained)?;
            head = vec![0u8; 512];
            n = read_up_to(&mut *stream, &mut head)?;
            head.truncate(n);
        } else {
            break;
        }
    }

    let is_tar = name_is_tar || looks_like_tar(&head);
    let chained = Cursor::new(head).chain(stream);
    if is_tar {
        unpack_tar_stream(chained, out_dir, stop)?;
        return Ok(out_dir.to_string_lossy().into_owned());
    }

    let out_name = name
        .get(..name.len().saturating_sub(suffix.len()))
        .filter(|s| !s.is_empty())
        .unwrap_or("extracted");
    fs::create_dir_all(out_dir)?;
    // Never over an existing file, the archive itself included.
    let target = free_name(out_dir, out_name);
    let tmp = out_dir.join(format!(".{out_name}.hatch-extract"));
    let res = (|| -> Result<()> {
        let mut out = BufWriter::with_capacity(IO_BUF_SIZE, File::create(&tmp)?);
        let mut chained = chained;
        let mut buf = vec![0u8; IO_BUF_SIZE];
        loop {
            if stop.load(Ordering::Relaxed) {
                return Err(cancelled().into());
            }
            let read = chained.read(&mut buf)?;
            if read == 0 {
                break;
            }
            out.write_all(&buf[..read])?;
        }
        out.flush()?;
        Ok(())
    })();
    if let Err(e) = res {
        let _ = fs::remove_file(&tmp);
        return Err(e);
    }
    if stop.load(Ordering::Relaxed) {
        let _ = fs::remove_file(&tmp);
        bail!("Cancelled");
    }
    rename_no_replace(&tmp, &target)?;
    Ok(target.to_string_lossy().into_owned())
}

pub fn extract_extra(archive_path: &str, output_dir: &str, op_id: i64, layer: bool) -> Result<String> {
    let archive = PathBuf::from(archive_path);
    let out_dir = PathBuf::from(output_dir);
    let state = state_for(op_id);
    let mut file = File::open(&archive).with_context(|| format!("opening {}", archive.display()))?;
    state.total.store(file.metadata()?.len(), Ordering::Relaxed);
    let name = archive
        .file_name()
        .ok_or_else(|| anyhow!("invalid archive name"))?
        .to_string_lossy()
        .to_string();
    let lower = name.to_ascii_lowercase();
    let mut head = [0u8; 8];
    let n = read_up_to(&mut file, &mut head)?;
    let magic = detect_stream_magic(&head[..n]);
    let file = File::open(&archive)?;
    // One compressed file takes the archive's date, as the engine gives it.
    let packed = file.metadata()?.modified().ok();
    let reader: Box<dyn Read> = Box::new(ProgressReader::new(BufReader::with_capacity(IO_BUF_SIZE, file), state.clone()));
    if layer {
        let codec = magic.ok_or_else(|| anyhow!("{name} is not a compressed file"))?;
        let made = extract_layer(reader, codec, &layer_name(&name), &out_dir, &state.stop)?;
        set_time(Path::new(&made), packed);
        return Ok(made);
    }
    // The name decides when it says; renamed files go by their contents.
    let (codec, suffix, name_is_tar) = codec_from_name(&lower)
        .or_else(|| magic.map(|c| (c, "", false)))
        .ok_or_else(|| anyhow!("unsupported compressed file: {name}"))?;
    let made = extract_stream_reader(reader, &name, &out_dir, &state.stop, codec, suffix, name_is_tar)?;
    if Path::new(&made).is_file() {
        set_time(Path::new(&made), packed);
    }
    Ok(made)
}

// One decompressed layer, written whole as `out_name`.
fn extract_layer(
    reader: Box<dyn Read + '_>,
    codec: StreamCodec,
    out_name: &str,
    out_dir: &Path,
    stop: &AtomicBool,
) -> Result<String> {
    let mut stream = wrap_stream_decoder(codec, reader)?;
    fs::create_dir_all(out_dir)?;
    let target = free_name(out_dir, out_name);
    let tmp = out_dir.join(format!(".{out_name}.hatch-extract"));
    let res = (|| -> Result<()> {
        let mut out = BufWriter::with_capacity(IO_BUF_SIZE, File::create_new(&tmp)?);
        let mut buf = vec![0u8; IO_BUF_SIZE];
        loop {
            if stop.load(Ordering::Relaxed) {
                return Err(cancelled().into());
            }
            let read = stream.read(&mut buf)?;
            if read == 0 {
                break;
            }
            out.write_all(&buf[..read])?;
        }
        out.flush()?;
        Ok(())
    })();
    if let Err(e) = res {
        let _ = fs::remove_file(&tmp);
        return Err(e);
    }
    if stop.load(Ordering::Relaxed) {
        let _ = fs::remove_file(&tmp);
        bail!("Cancelled");
    }
    rename_no_replace(&tmp, &target)?;
    Ok(target.to_string_lossy().into_owned())
}

// `name`, or `name (2)`, `name (3)`... when that is taken.
fn free_name(dir: &Path, name: &str) -> PathBuf {
    (1..)
        .map(|n| dir.join(numbered(name, n)))
        .find(|p| fs::symlink_metadata(p).is_err())
        .unwrap_or_else(|| dir.join(name))
}

// `name` for 1, else `stem (n).ext`.
fn numbered(name: &str, n: u32) -> String {
    if n == 1 {
        return name.to_string();
    }
    // Only a real extension stays last: `Dxvk-3.2.1-gplasync` has none.
    let (stem, ext) = match name.rfind('.') {
        Some(i)
            if i > 0
                && (2..=6).contains(&(name.len() - i))
                && name[i + 1..].chars().all(|c| c.is_ascii_alphanumeric())
                && !name[i + 1..].chars().all(|c| c.is_ascii_digit()) =>
        {
            (&name[..i], &name[i..])
        }
        _ => (name, ""),
    };
    format!("{stem} ({n}){ext}")
}

// Never replaces a file that appeared while the layer was written.
fn rename_no_replace(from: &Path, to: &Path) -> Result<()> {
    if fs::symlink_metadata(to).is_ok() {
        let _ = fs::remove_file(from);
        bail!("{} already exists", to.display());
    }
    fs::rename(from, to)?;
    Ok(())
}

// The file inside a compressed one: `x.tar.xz` holds `x.tar`, `x.wcp` holds `x`.
pub fn layer_name(name: &str) -> String {
    let lower = name.to_ascii_lowercase();
    for short in [".tgz", ".taz", ".txz", ".tbz2", ".tbz", ".tzst", ".tlz4"] {
        if lower.ends_with(short) {
            return format!("{}.tar", &name[..name.len() - short.len()]);
        }
    }
    match name.rfind('.') {
        Some(i) if i > 0 => name[..i].to_string(),
        _ => format!("{name}.out"),
    }
}

// What a compressed file holds, told by its contents, not its name.
#[derive(serde::Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Layer {
    pub format: &'static str,
    pub inner_name: String,
    pub inner_is_tar: bool,
}

pub fn sniff_layer(path: &str) -> Result<Option<Layer>> {
    let path = Path::new(path);
    let mut file = File::open(path).with_context(|| format!("opening {}", path.display()))?;
    let mut head = [0u8; 8];
    let n = read_up_to(&mut file, &mut head)?;
    let Some(codec) = detect_stream_magic(&head[..n]) else {
        return Ok(None);
    };
    let format = match codec {
        StreamCodec::Gz => "GZ",
        StreamCodec::Bz2 => "BZ2",
        StreamCodec::Xz => "XZ",
        StreamCodec::Zst => "ZST",
        StreamCodec::Lz4 => "LZ4",
    };
    let file = File::open(path)?;
    let mut stream = wrap_stream_decoder(codec, Box::new(BufReader::new(file)))?;
    let mut inner = vec![0u8; 512];
    // A broken stream still shows its layer; extracting it reports why.
    let got = read_up_to(&mut *stream, &mut inner).unwrap_or(0);
    let name = path.file_name().map(|n| n.to_string_lossy().into_owned()).unwrap_or_default();
    Ok(Some(Layer {
        format,
        inner_name: layer_name(&name),
        inner_is_tar: looks_like_tar(&inner[..got]),
    }))
}

// Whether a file opens as an archive, told by its contents, not its name.
pub fn holds_archive(path: &str) -> Result<bool> {
    Ok(hatchzip_core::archive::detect(Path::new(path)).is_some() || sniff_layer(path)?.is_some())
}

struct CounterReader<R> {
    inner: R,
    counters: Arc<hatchzip_driver::Counters>,
}

impl<R: Read> Read for CounterReader<R> {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        if self.counters.stop.load(Ordering::Relaxed) {
            return Err(cancelled());
        }
        let n = self.inner.read(buf)?;
        if n > 0 {
            self.counters.done.fetch_add(n as u64, Ordering::Relaxed);
        }
        Ok(n)
    }
}

// Streams compressed tars the engine refuses.
pub fn extract_compressed_tar_fallback(
    archive: &Path,
    out_dir: &Path,
    counters: &Arc<hatchzip_driver::Counters>,
) -> Result<bool> {
    let file = File::open(archive).with_context(|| format!("opening {}", archive.display()))?;
    let len = file.metadata()?.len();
    counters.total.store(len, Ordering::Relaxed);
    counters.done.store(0, Ordering::Relaxed);
    counters.archive.store(0, Ordering::Relaxed);
    let name = archive
        .file_name()
        .ok_or_else(|| anyhow!("invalid archive name"))?
        .to_string_lossy()
        .to_string();
    let lower = name.to_ascii_lowercase();
    let (codec, suffix, name_is_tar) = codec_from_name(&lower)
        .ok_or_else(|| anyhow!("unsupported compressed file: {name}"))?;
    let reader: Box<dyn Read> = Box::new(CounterReader {
        inner: BufReader::with_capacity(IO_BUF_SIZE, file),
        counters: counters.clone(),
    });
    match extract_stream_reader(reader, &name, out_dir, &counters.stop, codec, suffix, name_is_tar) {
        Ok(_) => Ok(true),
        Err(_) if counters.stop.load(Ordering::Relaxed) => Ok(false),
        Err(e) => Err(e),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn hatchzip_state() {
        static STATE: std::sync::Once = std::sync::Once::new();
        STATE.call_once(|| {
            let state = tempfile::tempdir().unwrap().keep();
            hatchzip_core::session::set_state_dir(state);
        });
    }

    // 600 picked files packed with removal, stopped after the first batch of 512.
    fn stopped_pack_in(dir: &Path) -> PathBuf {
        use hatchzip_core::pack::{Method, remove};
        hatchzip_state();
        let names: Vec<String> = (0..600).map(|i| format!("{i:03}.txt")).collect();
        for name in &names {
            std::fs::write(dir.join(name), name).unwrap();
        }
        let out = dir.join("out.zip");
        let opts = remove::Options { method: Method::Store, encrypt: false, keep_free: 0, keep_hard_links: false, drop_metadata: false, allow_sparse: false };
        let plan = remove::plan_items(dir, &names, &out, &opts).unwrap();
        let stop = AtomicBool::new(false);
        let mut read = |_: u64| {};
        let mut committed = |_: u64| stop.store(true, Ordering::Relaxed);
        let mut progress = remove::Progress { read: &mut read, committed: &mut committed };
        assert!(matches!(remove::run(plan, None, &stop, &mut progress).unwrap(), remove::Outcome::Paused));
        out
    }

    fn resume(out: &Path, how: &str) -> Result<bool> {
        compress_run(&serde_json::json!({ "sources": [], "output": out, "format": "zip", "resume": how }).to_string(), -1)
    }

    #[test]
    fn a_stopped_pack_goes_on_ends_or_is_put_back() {
        for how in ["continue", "finish", "restore"] {
            let dir = tempfile::tempdir().unwrap();
            let out = stopped_pack_in(dir.path());
            let loose = || std::fs::read_dir(dir.path()).unwrap().flatten().filter(|e| e.path().extension().is_some_and(|x| x == "txt")).count();
            let before = loose();
            assert!(before > 0 && before < 600, "{before} left");
            resume(&out, how).unwrap();
            assert!(!dir.path().join("out.zip.hatchzip-packing").exists() && !dir.path().join("out.zip.hatchzip-pack").exists(), "{how}");
            let expected = match how { "continue" => 0, "finish" => before, _ => 600 };
            assert_eq!(loose(), expected, "{how}");
            assert_eq!(out.exists(), how != "restore");
            let mut zip = (how != "restore").then(|| zip::ZipArchive::new(File::open(&out).unwrap()).unwrap());
            for i in 0..600 {
                let name = format!("{i:03}.txt");
                let mut got = String::new();
                match zip.as_mut().and_then(|z| z.by_name(&name).ok()) {
                    Some(mut f) => drop(f.read_to_string(&mut got).unwrap()),
                    None => got = std::fs::read_to_string(dir.path().join(&name)).unwrap(),
                }
                assert_eq!(got, name, "{how}");
            }
        }
    }

    #[test]
    fn a_file_the_pack_could_not_delete_is_named() {
        use std::os::unix::fs::PermissionsExt;
        let dir = tempfile::tempdir().unwrap();
        hatchzip_state();
        let locked = dir.path().join("locked");
        std::fs::create_dir(&locked).unwrap();
        std::fs::write(locked.join("a.txt"), "a").unwrap();
        std::fs::set_permissions(&locked, std::fs::Permissions::from_mode(0o555)).unwrap();
        let id = op_new();
        let request = serde_json::json!({ "sources": [locked], "output": dir.path().join("out.zip"), "format": "zip", "removeSources": true });
        let ran = compress_run(&request.to_string(), id);
        let notes = op_notes(id);
        op_free(id);
        let _ = std::fs::set_permissions(&locked, std::fs::Permissions::from_mode(0o755));
        ran.unwrap();
        assert_eq!(notes.len(), 1, "{notes:?}");
        assert!(notes[0].contains("a.txt was not deleted: "), "{notes:?}");
        assert!(locked.join("a.txt").exists());
    }

    #[test]
    fn other_files_are_not_packed_into_a_stopped_zip() {
        let dir = tempfile::tempdir().unwrap();
        let out = stopped_pack_in(dir.path());
        let request = serde_json::json!({ "sources": [dir.path().join("599.txt")], "output": out, "format": "zip", "removeSources": true });
        let refused = compress_run(&request.to_string(), -1).unwrap_err().to_string();
        assert!(refused.contains("out.zip.hatchzip-packing"), "{refused}");
        assert!(dir.path().join("599.txt").exists());
    }

    // A stopped reader must not report Interrupted, or cancel hangs.
    #[test]
    fn stopped_reader_ends_io_copy() {
        let (tx, rx) = std::sync::mpsc::channel();
        std::thread::spawn(move || {
            let state = Arc::new(CompressState {
                done: AtomicU64::new(0),
                total: AtomicU64::new(0),
                stop: AtomicBool::new(true),
                notes: Mutex::default(),
            });
            let mut reader = ProgressReader::new(&[7u8; 64][..], state);
            let _ = tx.send(io::copy(&mut reader, &mut io::sink()).is_err());
        });
        let errored = rx
            .recv_timeout(std::time::Duration::from_secs(10))
            .expect("a cancelled copy must stop instead of spinning");
        assert!(errored);
    }

    fn sample_dir(root: &Path) -> PathBuf {
        let src = root.join("sample");
        fs::create_dir_all(src.join("sub")).unwrap();
        fs::write(src.join("hello.txt"), b"hello hatchzip world").unwrap();
        fs::write(src.join("sub/data.bin"), vec![42u8; 4096]).unwrap();
        src
    }

    #[test]
    fn compresses_all_multi_file_formats() {
        let tmp = tempfile::tempdir().unwrap();
        let src = sample_dir(tmp.path());
        for (fmt, ext, pw, enc) in [
            ("zip", "out.zip", None, None),
            ("zip", "locked-aes256.zip", Some("secret123"), Some("aes256")),
            ("zip", "locked-aes128.zip", Some("secret123"), Some("aes128")),
            ("zip", "locked-legacy.zip", Some("secret123"), Some("zipcrypto")),
            ("7z", "out.7z", None, None),
            ("7z", "locked.7z", Some("secret123"), Some("aes256")),
            ("tar", "out.tar", None, None),
            ("tar.gz", "out.tar.gz", None, None),
            ("tar.bz2", "out.tar.bz2", None, None),
            ("tar.xz", "out.tar.xz", None, None),
            ("tar.zst", "out.tar.zst", None, None),
            ("tar.lz4", "out.tar.lz4", None, None),
        ] {
            let out = tmp.path().join(ext);
            let req = serde_json::json!({
                "sources": [src.to_string_lossy()],
                "output": out.to_string_lossy(),
                "format": fmt,
                "level": 3,
                "password": pw,
                "encryption": enc,
            })
            .to_string();
            let id = op_new();
            compress_run(&req, id).unwrap();
            assert!(out.exists(), "missing output for {fmt}");
            assert!(fs::metadata(&out).unwrap().len() > 0);
            op_free(id);
        }

        // Verify tar.lz4 and tar.xz round-trip extraction.
        for (ext, dir_name) in [("out.tar.lz4", "unpacked-lz4"), ("out.tar.xz", "unpacked-xz")] {
            let unpack = tmp.path().join(dir_name);
            let id = op_new();
            extract_extra(
                &tmp.path().join(ext).to_string_lossy(),
                &unpack.to_string_lossy(),
                id,
                false,
            )
            .unwrap();
            op_free(id);
            assert_eq!(
                fs::read(unpack.join("sample/hello.txt")).unwrap(),
                b"hello hatchzip world"
            );
        }

        // Verify double-compressed .tar.xz.gz unpacks all layers directly to files.
        let double_path = tmp.path().join("double.tar.xz.gz");
        {
            let xz_bytes = fs::read(tmp.path().join("out.tar.xz")).unwrap();
            let mut gz = flate2::write::GzEncoder::new(
                File::create(&double_path).unwrap(),
                flate2::Compression::fast(),
            );
            gz.write_all(&xz_bytes).unwrap();
            gz.finish().unwrap();
        }
        let unpack_double = tmp.path().join("unpacked-double");
        let id = op_new();
        extract_extra(
            &double_path.to_string_lossy(),
            &unpack_double.to_string_lossy(),
            id,
            false,
        )
        .unwrap();
        op_free(id);
        assert_eq!(
            fs::read(unpack_double.join("sample/hello.txt")).unwrap(),
            b"hello hatchzip world"
        );

        // A renamed tar.xz is known by its contents, layer by layer.
        let wcp = tmp.path().join("pkg.wcp");
        fs::copy(tmp.path().join("out.tar.xz"), &wcp).unwrap();
        let layer = sniff_layer(&wcp.to_string_lossy()).unwrap().unwrap();
        assert_eq!((layer.format, layer.inner_name.as_str(), layer.inner_is_tar), ("XZ", "pkg", true));
        let layers = tmp.path().join("layers");
        let id = op_new();
        let first = extract_extra(&wcp.to_string_lossy(), &layers.to_string_lossy(), id, true).unwrap();
        let again = extract_extra(&wcp.to_string_lossy(), &layers.to_string_lossy(), id, true).unwrap();
        op_free(id);
        assert!(first.ends_with("/pkg") && again.ends_with("/pkg (2)"));
        let dir = tmp.path().join("names");
        fs::create_dir_all(&dir).unwrap();
        for (taken, next) in [("Dxvk-3.2.1-gplasync", "Dxvk-3.2.1-gplasync (2)"), ("x.tar", "x (2).tar"), ("v1.2", "v1.2 (2)")] {
            fs::write(dir.join(taken), b"").unwrap();
            assert_eq!(free_name(&dir, taken), dir.join(next));
        }
        assert!(looks_like_tar(&fs::read(&first).unwrap()[..512]));
        let unpacked = tmp.path().join("unpacked-wcp");
        let id = op_new();
        extract_extra(&wcp.to_string_lossy(), &unpacked.to_string_lossy(), id, false).unwrap();
        op_free(id);
        assert_eq!(fs::read(unpacked.join("sample/hello.txt")).unwrap(), b"hello hatchzip world");
        assert!(sniff_layer(&unpacked.join("sample/hello.txt").to_string_lossy()).unwrap().is_none());
    }

    fn gzip(data: &[u8]) -> Vec<u8> {
        let mut enc = flate2::write::GzEncoder::new(Vec::new(), flate2::Compression::fast());
        enc.write_all(data).unwrap();
        enc.finish().unwrap()
    }

    #[test]
    fn stream_extract_never_replaces_a_file() {
        let tmp = tempfile::tempdir().unwrap();
        let gz = tmp.path().join("x.img.gz");
        fs::write(&gz, gzip(b"new")).unwrap();
        fs::write(tmp.path().join("x.img"), b"old").unwrap();
        let id = op_new();
        let made = extract_extra(&gz.to_string_lossy(), &tmp.path().to_string_lossy(), id, false).unwrap();
        assert_eq!(fs::read(tmp.path().join("x.img")).unwrap(), b"old");
        assert_eq!(fs::read(&made).unwrap(), b"new");
        // Renamed so the name says nothing: the result must not replace the archive.
        let odd = tmp.path().join("foo.dat");
        let packed = gzip(b"inner");
        fs::write(&odd, &packed).unwrap();
        let made = extract_extra(&odd.to_string_lossy(), &tmp.path().to_string_lossy(), id, false).unwrap();
        op_free(id);
        assert_eq!(fs::read(&odd).unwrap(), packed);
        assert_eq!(fs::read(&made).unwrap(), b"inner");
    }

    #[test]
    fn tar_stream_keeps_existing_files_and_links() {
        let tmp = tempfile::tempdir().unwrap();
        let mut b = tar::Builder::new(Vec::new());
        let mut h = tar::Header::new_gnu();
        h.set_size(3);
        h.set_mode(0o644);
        b.append_data(&mut h, "d/a.txt", &b"new"[..]).unwrap();
        let mut l = tar::Header::new_gnu();
        l.set_entry_type(tar::EntryType::Symlink);
        l.set_size(0);
        b.append_link(&mut l, "d/link", "a.txt").unwrap();
        let tgz = tmp.path().join("t.tgz");
        fs::write(&tgz, gzip(&b.into_inner().unwrap())).unwrap();
        let out = tmp.path().join("out");
        fs::create_dir_all(out.join("d")).unwrap();
        fs::write(out.join("d/a.txt"), b"old").unwrap();
        let id = op_new();
        extract_extra(&tgz.to_string_lossy(), &out.to_string_lossy(), id, false).unwrap();
        op_free(id);
        assert_eq!(fs::read(out.join("d/a.txt")).unwrap(), b"old");
        assert_eq!(fs::read(out.join("d/a (2).txt")).unwrap(), b"new");
        assert!(fs::symlink_metadata(out.join("d/link")).is_ok());
    }

    #[test]
    fn tar_stream_finds_files_after_a_link_or_folder_that_claims_a_size() {
        use tar::EntryType::{Directory, Link, Symlink};
        for (kind, pax) in [(Link, false), (Symlink, false), (Directory, false), (Link, true)] {
            let tmp = tempfile::tempdir().unwrap();
            let mut b = tar::Builder::new(Vec::new());
            let file = |b: &mut tar::Builder<Vec<u8>>, name: &str| {
                let mut h = tar::Header::new_ustar();
                h.set_size(4);
                h.set_mode(0o644);
                b.append_data(&mut h, name, &b"data"[..]).unwrap();
            };
            file(&mut b, "a.txt");
            if pax {
                b.append_pax_extensions([("mtime", &b"1700000000.5"[..])]).unwrap();
            }
            let mut h = tar::Header::new_ustar();
            h.set_entry_type(kind);
            h.set_mode(0o755);
            h.set_size(2000);
            h.set_path("sized").unwrap();
            h.set_link_name("a.txt").unwrap();
            h.set_cksum();
            // Only the pax link really has the bytes its size promises.
            let data = vec![7u8; if pax { 2000 } else { 0 }];
            b.append(&h, &data[..]).unwrap();
            file(&mut b, "b.txt");
            file(&mut b, "c.txt");
            let tgz = tmp.path().join("t.tgz");
            fs::write(&tgz, gzip(&b.into_inner().unwrap())).unwrap();
            let out = tmp.path().join("out");
            let id = op_new();
            extract_extra(&tgz.to_string_lossy(), &out.to_string_lossy(), id, false).unwrap();
            op_free(id);
            for name in ["a.txt", "b.txt", "c.txt"] {
                assert_eq!(fs::read(out.join(name)).ok().as_deref(), Some(&b"data"[..]), "{kind:?} {pax} {name}");
            }
        }
    }

    // A tar header by hand, since the tar crate can't write sparse files.
    fn raw_header(name: &str, kind: u8, size: u64, edit: impl Fn(&mut [u8; 512])) -> Vec<u8> {
        let mut h = tar::Header::new_gnu();
        h.set_path(name).unwrap();
        h.set_mode(0o644);
        h.set_size(size);
        h.set_entry_type(tar::EntryType::new(kind));
        edit(h.as_mut_bytes());
        h.set_cksum();
        h.as_bytes().to_vec()
    }

    fn padded(data: &[u8]) -> Vec<u8> {
        let mut d = data.to_vec();
        d.resize(d.len().next_multiple_of(512), 0);
        d
    }

    fn pax(records: &[(&str, &str)]) -> Vec<u8> {
        let mut data = String::new();
        for (k, v) in records {
            let rest = k.len() + v.len() + 3;
            let len = (rest + 1..).find(|n| n.to_string().len() + rest == *n).unwrap();
            data += &format!("{len} {k}={v}\n");
        }
        [raw_header("pax", b'x', data.len() as u64, |_| {}), padded(data.as_bytes())].concat()
    }

    fn unpack(tar: &[u8]) -> (tempfile::TempDir, Result<()>) {
        let tmp = tempfile::tempdir().unwrap();
        let done = unpack_tar_stream(tar, tmp.path(), &AtomicBool::new(false));
        (tmp, done)
    }

    #[test]
    fn tar_stream_writes_sparse_files_and_what_follows_them() {
        const MIB: usize = 1 << 20;
        // Six pieces: four fit in the header, the rest in a block after it.
        let pieces: Vec<(usize, usize)> = (0..6).map(|i| (i * MIB, 512)).chain([(6 * MIB, 0)]).collect();
        let mut want = vec![0u8; 6 * MIB];
        let mut data = Vec::new();
        for (i, &(at, len)) in pieces.iter().enumerate() {
            want[at..at + len].fill(i as u8 + 1);
            data.extend(vec![i as u8 + 1; len]);
        }
        let fill = |to: &mut [u8], pieces: &[(usize, usize)]| {
            for (slot, (at, len)) in to.chunks_exact_mut(24).zip(pieces) {
                slot.copy_from_slice(format!("{at:011o}\0{len:011o}\0").as_bytes());
            }
        };
        let mut gnu = raw_header("d/s.img", b'S', data.len() as u64, |h| {
            fill(&mut h[386..482], &pieces[..4]);
            h[482] = 1;
            h[483..495].copy_from_slice(format!("{:011o}\0", 6 * MIB).as_bytes());
        });
        let mut more = [0u8; 512];
        fill(&mut more[..504], &pieces[4..]);
        gnu.extend(more);
        gnu.extend(&data);

        let map: String = pieces.iter().map(|(at, len)| format!("{at}\n{len}\n")).collect();
        let body = [padded(format!("{}\n{map}", pieces.len()).as_bytes()), data.clone()].concat();
        let size = (6 * MIB).to_string();
        let modern = [
            pax(&[
                ("GNU.sparse.major", "1"),
                ("GNU.sparse.minor", "0"),
                ("GNU.sparse.name", "d/s.img"),
                ("GNU.sparse.realsize", &size),
            ]),
            raw_header("GNUSparseFile.0/s.img", b'0', body.len() as u64, |_| {}),
            body,
        ]
        .concat();

        let after = [raw_header("after.txt", b'0', 4, |_| {}), padded(b"data"), vec![0; 1024]].concat();
        for tar in [gnu, modern] {
            let (tmp, done) = unpack(&[tar, after.clone()].concat());
            done.unwrap();
            assert!(fs::read(tmp.path().join("d/s.img")).unwrap() == want);
            assert_eq!(fs::read(tmp.path().join("after.txt")).unwrap(), b"data");
            assert_eq!(fs::read_dir(tmp.path()).unwrap().count(), 2);
        }
    }

    #[test]
    fn tar_stream_refuses_sparse_files_it_cannot_rebuild() {
        let old = [
            pax(&[("GNU.sparse.size", "9"), ("GNU.sparse.map", "0,4")]),
            raw_header("s.img", b'0', 4, |_| {}),
            padded(b"data"),
        ]
        .concat();
        let (tmp, done) = unpack(&old);
        assert!(done.unwrap_err().to_string().contains("sparse file in an old form"));
        assert_eq!(fs::read_dir(tmp.path()).unwrap().count(), 0);

        // Pieces past the end, out of order, not a number, and data cut off.
        for map in ["1\n8\n9\n", "2\n4\n2\n0\n2\n", "1\nx\n4\n", "1\n0\n8\n"] {
            let body = [padded(map.as_bytes()), b"data".to_vec()].concat();
            let tar = [
                pax(&[
                    ("GNU.sparse.major", "1"),
                    ("GNU.sparse.minor", "0"),
                    ("GNU.sparse.name", "s.img"),
                    ("GNU.sparse.realsize", "9"),
                ]),
                raw_header("GNUSparseFile.0/s.img", b'0', body.len() as u64, |_| {}),
                padded(&body),
            ]
            .concat();
            let (tmp, done) = unpack(&tar);
            assert!(done.is_err(), "{map:?}");
            assert_eq!(fs::read_dir(tmp.path()).unwrap().count(), 0, "{map:?}");
        }
    }

    #[test]
    fn tar_stream_makes_old_folders_and_real_copies_of_hard_links() {
        let link = |name: &str, kind: u8, to: &str| {
            raw_header(name, kind, 0, |h| h[157..157 + to.len()].copy_from_slice(to.as_bytes()))
        };
        let file = |name: &str| [raw_header(name, b'0', 4, |_| {}), padded(b"data")].concat();
        let slash = raw_header("v7", b'0', 0, |h| h[2] = b'/');
        let dump = [raw_header("inc", b'D', 3, |_| {}), padded(b"Yf\0")].concat();
        let tar = [
            slash,
            file("v7/f"),
            dump,
            file("t/a"),
            link("t/soft", b'2', "a"),
            link("t/hard", b'1', "t/a"),
            link("t/again", b'1', "t/hard"),
            link("t/soft2", b'1', "t/soft"),
            vec![0; 1024],
        ]
        .concat();
        let (tmp, done) = unpack(&tar);
        done.unwrap();
        let at = |p: &str| tmp.path().join(p);
        assert!(at("v7").is_dir() && at("inc").is_dir());
        for name in ["v7/f", "t/a", "t/hard", "t/again"] {
            assert!(!at(name).is_symlink(), "{name}");
            assert_eq!(fs::read(at(name)).unwrap(), b"data", "{name}");
        }
        assert_eq!(fs::read_link(at("t/soft2")).unwrap(), Path::new("a"));
        // A name already taken: the link still copies this tar's own file.
        let two = tempfile::tempdir().unwrap();
        fs::create_dir(two.path().join("t")).unwrap();
        fs::write(two.path().join("t/a"), b"old").unwrap();
        unpack_tar_stream(&tar[..], two.path(), &AtomicBool::new(false)).unwrap();
        assert_eq!(fs::read(two.path().join("t/hard")).unwrap(), b"data");
        assert_eq!(fs::read(two.path().join("t/a")).unwrap(), b"old");
    }

    #[test]
    #[cfg(target_os = "android")]
    fn tar_stream_renames_what_shared_storage_refuses() {
        let file = |name: &str| [raw_header(name, b'0', 4, |_| {}), padded(b"data")].concat();
        let hard = raw_header("n/copy", b'1', 0, |h| h[157..165].copy_from_slice(b"n/a:b?.t"));
        let tar = [file("n/a:b?.t"), file("q*/c\\d"), file("n/plain"), hard, vec![0; 1024]].concat();
        let (tmp, done) = unpack(&tar);
        done.unwrap();
        for name in ["n/a\u{ff1a}b\u{ff1f}.t", "q\u{ff0a}/c\u{ff3c}d", "n/plain", "n/copy"] {
            assert_eq!(fs::read(tmp.path().join(name)).unwrap(), b"data", "{name}");
        }
    }

    #[test]
    fn dates_come_out_of_tars_and_single_compressed_files() {
        let dated = |name: &str, kind: u8, size: u64, time: &[u8; 12]| {
            raw_header(name, kind, size, |h| h[136..148].copy_from_slice(time))
        };
        let tar = [
            dated("d", b'5', 0, b"07346361162\0"),
            dated("d/a", b'0', 4, b"07346361162\0"),
            padded(b"data"),
            pax(&[("mtime", "1600000000.25")]),
            dated("d/b", b'0', 0, b"07346361162\0"),
            pax(&[("mtime", "-86400.5")]),
            dated("d/c", b'0', 0, b"07346361162\0"),
            vec![0; 1024],
        ]
        .concat();
        let (tmp, done) = unpack(&tar);
        done.unwrap();
        let of = |p: &Path| fs::metadata(p).unwrap().modified().unwrap();
        let old = UNIX_EPOCH + Duration::from_secs(0o7346361162);
        assert_eq!(of(&tmp.path().join("d")), old);
        assert_eq!(of(&tmp.path().join("d/a")), old);
        assert_eq!(of(&tmp.path().join("d/b")), UNIX_EPOCH + Duration::from_millis(1_600_000_000_250));
        assert_eq!(of(&tmp.path().join("d/c")), UNIX_EPOCH - Duration::from_millis(86_400_500));

        let gz = tmp.path().join("one.txt.gz");
        fs::write(&gz, gzip(b"inner")).unwrap();
        set_time(&gz, Some(old));
        for layer in [false, true] {
            let id = op_new();
            let made = extract_extra(&gz.to_string_lossy(), &tmp.path().join("o").to_string_lossy(), id, layer).unwrap();
            op_free(id);
            assert_eq!(of(Path::new(&made)), old, "{layer}");
        }
    }

    #[test]
    fn sources_that_change_while_they_are_compressed_are_kept() {
        let tmp = tempfile::tempdir().unwrap();
        let src = tmp.path().join("s");
        fs::create_dir(&src).unwrap();
        fs::write(src.join("a"), b"one").unwrap();
        let (sources, out, state) = ([src.clone()], tmp.path().join("o.zip"), state_for(op_new()));
        let (listed, _) = collect_entries(&sources, &out, &state).unwrap();
        check_unchanged(&listed, &sources, &out, &state).unwrap();
        fs::write(src.join("b"), b"new").unwrap();
        assert!(check_unchanged(&listed, &sources, &out, &state).unwrap_err().to_string().contains("s/b changed"));
        fs::remove_file(src.join("b")).unwrap();
        fs::write(src.join("a"), b"longer").unwrap();
        assert!(check_unchanged(&listed, &sources, &out, &state).unwrap_err().to_string().contains("s/a changed"));

        // Its size reads as 0, but it has data, like a file that grows meanwhile.
        let grows = InputEntry { disk_path: "/proc/self/stat".into(), archive_path: "p".into(), is_dir: false, seen: None };
        let plain = InputEntry { disk_path: src.join("a"), archive_path: "a".into(), is_dir: false, seen: None };
        let mut b = tar::Builder::new(Vec::new());
        append_tar(&mut b, &[grows, plain], &state).unwrap();
        let mut made = tar::Archive::new(Cursor::new(b.into_inner().unwrap()));
        let names: Vec<_> = made.entries().unwrap().map(|e| e.unwrap().path().unwrap().into_owned()).collect();
        assert_eq!(names, [Path::new("p"), Path::new("a")]);
    }

    #[test]
    fn compressing_a_folder_into_itself_skips_the_archive() {
        let tmp = tempfile::tempdir().unwrap();
        let src = sample_dir(tmp.path());
        let out = src.join("sample.zip");
        fs::write(&out, vec![7u8; 100_000]).unwrap();
        fs::write(src.join("sample.zip.001"), b"old part").unwrap();
        let req = serde_json::json!({
            "sources": [src.to_string_lossy()],
            "output": out.to_string_lossy(),
            "format": "zip",
            "level": 1,
            "overwrite": true,
        })
        .to_string();
        let id = op_new();
        compress_run(&req, id).unwrap();
        op_free(id);
        let names: Vec<String> = {
            let mut z = zip::ZipArchive::new(File::open(&out).unwrap()).unwrap();
            (0..z.len()).map(|i| z.by_index(i).unwrap().name().unwrap().to_string()).collect()
        };
        assert!(names.iter().all(|n| !n.contains("sample.zip")), "{names:?}");
        assert!(names.iter().any(|n| n.ends_with("hello.txt")));
        // One file replaced a split set, so the old part is gone.
        assert!(!src.join("sample.zip.001").exists());
    }

    #[test]
    fn same_named_sources_get_their_own_paths() {
        let tmp = tempfile::tempdir().unwrap();
        for d in ["a", "b"] {
            fs::create_dir_all(tmp.path().join(d)).unwrap();
            fs::write(tmp.path().join(d).join("n.txt"), d).unwrap();
        }
        let state = state_for(op_new());
        let srcs = [tmp.path().join("a/n.txt"), tmp.path().join("b/n.txt")];
        let (entries, _) = collect_entries(&srcs, &tmp.path().join("o.zip"), &state).unwrap();
        let paths: Vec<&str> = entries.iter().map(|e| e.archive_path.as_str()).collect();
        assert_eq!(paths, ["n.txt", "n (2).txt"]);
    }

    #[test]
    fn compresses_and_extracts_single_file_formats() {
        let tmp = tempfile::tempdir().unwrap();
        let src = tmp.path().join("note.txt");
        fs::write(&src, b"single file payload 1234567890").unwrap();
        for fmt in ["gz", "bz2", "xz", "zst", "lz4"] {
            let out = tmp.path().join(format!("note.txt.{fmt}"));
            let req = serde_json::json!({
                "sources": [src.to_string_lossy()],
                "output": out.to_string_lossy(),
                "format": fmt,
                "level": 3,
            })
            .to_string();
            let id = op_new();
            compress_run(&req, id).unwrap();
            let dest = tmp.path().join(format!("out-{fmt}"));
            let extracted = extract_extra(&out.to_string_lossy(), &dest.to_string_lossy(), id, false).unwrap();
            op_free(id);
            assert_eq!(fs::read(extracted).unwrap(), b"single file payload 1234567890");
        }
    }

    #[test]
    fn extracts_single_entry_from_open_session() {
        let tmp = tempfile::tempdir().unwrap();
        let src = sample_dir(tmp.path());
        let zip_out = tmp.path().join("single.zip");
        let req = serde_json::json!({
            "sources": [src.to_string_lossy()],
            "output": zip_out.to_string_lossy(),
            "format": "zip",
            "level": 3,
        })
        .to_string();
        let id = op_new();
        compress_run(&req, id).unwrap();
        op_free(id);

        let opened = crate::bridge::open(&zip_out.to_string_lossy(), None, 0).unwrap();
        let out_file = tmp.path().join("extracted-hello.txt");
        crate::bridge::extract_entry(
            opened.handle,
            "sample/hello.txt",
            &out_file.to_string_lossy(),
        )
        .unwrap();
        let out_folder = tmp.path().join("extracted-sub");
        let picks = serde_json::json!([{"path": "sample/sub", "dest": out_folder}]).to_string();
        let id = op_new();
        let count = crate::bridge::extract_selected(opened.handle, &picks, id).unwrap();
        op_free(id);
        crate::bridge::close(opened.handle);
        assert_eq!(fs::read(out_file).unwrap(), b"hello hatchzip world");
        assert_eq!(count, 1);
        assert_eq!(fs::read(out_folder.join("data.bin")).unwrap(), vec![42u8; 4096]);
    }

    #[test]
    fn overwrite_flag_replaces_existing_archive_safely() {
        let tmp = tempfile::tempdir().unwrap();
        let src = sample_dir(tmp.path());
        let zip_out = tmp.path().join("dup.zip");
        let base_req = serde_json::json!({
            "sources": [src.to_string_lossy()],
            "output": zip_out.to_string_lossy(),
            "format": "zip",
            "level": 3,
        })
        .to_string();
        let id1 = op_new();
        compress_run(&base_req, id1).unwrap();
        op_free(id1);

        // Without overwrite, compressing to the same path must fail.
        let id2 = op_new();
        assert!(compress_run(&base_req, id2).is_err());
        op_free(id2);

        // With overwrite, compressing dup.zip over itself still works.
        let overwrite_req = serde_json::json!({
            "sources": [zip_out.to_string_lossy()],
            "output": zip_out.to_string_lossy(),
            "format": "zip",
            "level": 3,
            "overwrite": true,
        })
        .to_string();
        let id3 = op_new();
        compress_run(&overwrite_req, id3).unwrap();
        op_free(id3);
        assert!(zip_out.is_file());
        assert!(fs::metadata(&zip_out).unwrap().len() > 0);
    }

    #[test]
    fn zip64_threshold_and_roundtrip_work() {
        assert!(!should_use_zip64(100 * 1024 * 1024, 50));
        assert!(should_use_zip64(4_000_000_000, 1));
        assert!(should_use_zip64(14_820_000_000, 1));
        assert!(should_use_zip64(1024, 65_536));

        let tmp = tempfile::tempdir().unwrap();
        let src = sample_dir(tmp.path());
        let zip_out = tmp.path().join("large64.zip");
        let id = op_new();
        let state = state_for(id);
        let (entries, _) = collect_entries(&[src], &zip_out, &state).unwrap();
        let req = CompressRequest {
            sources: vec![],
            output: zip_out.to_string_lossy().into_owned(),
            format: "zip".to_string(),
            level: 3,
            password: None,
            encryption: None,
            overwrite: true,
            split: None,
            remove_sources: false,
            delete_source: false,
            resume: None,
            solid: false,
        };
        write_zip(&zip_out, &entries, 5_000_000_000, &req, &state).unwrap();
        op_free(id);

        let opened = crate::bridge::open(&zip_out.to_string_lossy(), None, 0).unwrap();
        let out_file = tmp.path().join("extracted-zip64.txt");
        crate::bridge::extract_entry(opened.handle, "sample/hello.txt", &out_file.to_string_lossy()).unwrap();
        crate::bridge::close(opened.handle);
        assert_eq!(fs::read(out_file).unwrap(), b"hello hatchzip world");
    }
    #[test]
    fn split_archives_open_from_their_first_part() {
        let tmp = tempfile::tempdir().unwrap();
        let src = tmp.path().join("big");
        fs::create_dir_all(&src).unwrap();
        // Data that does not compress, so the archive really spans several parts.
        let mut seed = 7u64;
        let noise: Vec<u8> = (0..400_000)
            .map(|_| {
                seed = seed.wrapping_mul(6364136223846793005).wrapping_add(1);
                (seed >> 33) as u8
            })
            .collect();
        fs::write(src.join("noise.bin"), &noise).unwrap();
        fs::write(src.join("hello.txt"), b"hello split world").unwrap();
        for (fmt, name) in [("zip", "set.zip"), ("7z", "set.7z")] {
            let out = tmp.path().join(name);
            let req = serde_json::json!({
                "sources": [src.to_string_lossy()],
                "output": out.to_string_lossy(),
                "format": fmt,
                "level": 1,
                "split": split::MIN_PART * 2,
            })
            .to_string();
            let id = op_new();
            compress_run(&req, id).unwrap();
            op_free(id);
            assert!(!out.exists(), "{fmt} kept a plain name");
            let first = split::final_part(&out, 0);
            assert!(split::final_part(&out, 2).exists(), "{fmt} made too few parts");
            let opened = crate::bridge::open(&first.to_string_lossy(), None, 0).unwrap();
            let got = tmp.path().join(format!("hello-{fmt}.txt"));
            crate::bridge::extract_entry(opened.handle, "big/hello.txt", &got.to_string_lossy()).unwrap();
            let noise_out = tmp.path().join(format!("noise-{fmt}.bin"));
            crate::bridge::extract_entry(opened.handle, "big/noise.bin", &noise_out.to_string_lossy()).unwrap();
            crate::bridge::close(opened.handle);
            assert_eq!(fs::read(got).unwrap(), b"hello split world");
            assert_eq!(fs::read(noise_out).unwrap(), noise);
        }
    }

    #[test]
    fn several_items_are_deleted_as_they_are_packed() {
        let tmp = tempfile::tempdir().unwrap();
        let dir = tmp.path().join("pick");
        fs::create_dir_all(dir.join("a/d")).unwrap();
        fs::write(dir.join("a/d/x.txt"), b"in a folder").unwrap();
        fs::write(dir.join("b.txt"), b"loose").unwrap();
        fs::write(dir.join("keep.txt"), b"not picked").unwrap();
        let out = dir.join("out.zip");
        let req = serde_json::json!({
            "sources": [dir.join("a"), dir.join("b.txt")],
            "output": out,
            "format": "zip",
            "level": 6,
            "removeSources": true,
        })
        .to_string();
        let id = op_new();
        assert!(compress_run(&req, id).unwrap());
        op_free(id);
        assert!(!dir.join("a").exists() && !dir.join("b.txt").exists());
        assert_eq!(fs::read(dir.join("keep.txt")).unwrap(), b"not picked");
        let opened = crate::bridge::open(&out.to_string_lossy(), None, 0).unwrap();
        let got = tmp.path().join("x.txt");
        crate::bridge::extract_entry(opened.handle, "a/d/x.txt", &got.to_string_lossy()).unwrap();
        let loose = tmp.path().join("b.txt");
        crate::bridge::extract_entry(opened.handle, "b.txt", &loose.to_string_lossy()).unwrap();
        crate::bridge::close(opened.handle);
        assert_eq!(fs::read(got).unwrap(), b"in a folder");
        assert_eq!(fs::read(loose).unwrap(), b"loose");
    }

    fn packed(codec: StreamCodec, data: &[u8]) -> Vec<u8> {
        match codec {
            StreamCodec::Gz => {
                let mut e = flate2::write::GzEncoder::new(Vec::new(), Default::default());
                e.write_all(data).unwrap();
                e.finish().unwrap()
            }
            StreamCodec::Bz2 => {
                let mut e = bzip2::write::BzEncoder::new(Vec::new(), Default::default());
                e.write_all(data).unwrap();
                e.finish().unwrap()
            }
            StreamCodec::Lz4 => {
                let mut e = lz4_flex::frame::FrameEncoder::new(Vec::new());
                e.write_all(data).unwrap();
                e.finish().unwrap()
            }
            StreamCodec::Zst => zstd::encode_all(data, 1).unwrap(),
            StreamCodec::Xz => {
                let mut e = lzma_rust2::XzWriter::new(Vec::new(), lzma_rust2::XzOptions::with_preset(1)).unwrap();
                e.write_all(data).unwrap();
                e.finish().unwrap()
            }
        }
    }

    const CODECS: [(StreamCodec, &str); 5] = [
        (StreamCodec::Gz, "gz"),
        (StreamCodec::Bz2, "bz2"),
        (StreamCodec::Xz, "xz"),
        (StreamCodec::Zst, "zst"),
        (StreamCodec::Lz4, "lz4"),
    ];

    // Longer than the read buffer, so streams end at odd places in it.
    fn noise(len: usize) -> Vec<u8> {
        let mut x = 7u32;
        (0..len)
            .map(|_| {
                x = x.wrapping_mul(1_664_525).wrapping_add(1_013_904_223);
                (x >> 24) as u8
            })
            .collect()
    }

    fn extra(name: &str, data: &[u8], layer: bool) -> Result<Vec<u8>> {
        let tmp = tempfile::tempdir().unwrap();
        let archive = tmp.path().join(name);
        fs::write(&archive, data).unwrap();
        let out = tmp.path().join("out");
        let made = extract_extra(&archive.to_string_lossy(), &out.to_string_lossy(), -1, layer)?;
        Ok(fs::read(made)?)
    }

    #[test]
    fn joined_streams_come_out_whole() {
        let want = noise(700_001);
        for (codec, ext) in CODECS {
            let joined: Vec<u8> = [&want[..300_000], &[], &want[300_000..300_003], &want[300_003..]]
                .iter()
                .flat_map(|part| packed(codec, part))
                .collect();
            for layer in [false, true] {
                let got = extra(&format!("a.bin.{ext}"), &joined, layer).unwrap();
                assert!(got == want, "{ext}, layer {layer}: {} bytes", got.len());
            }
        }
    }

    #[test]
    fn zeros_after_a_stream_are_padding_and_other_data_is_refused() {
        for (codec, ext) in [CODECS[0], CODECS[1], CODECS[4]] {
            let name = format!("a.bin.{ext}");
            let one = packed(codec, b"one");
            for layer in [false, true] {
                let zeros = [one.clone(), vec![0; IO_BUF_SIZE + 512]].concat();
                assert_eq!(extra(&name, &zeros, layer).unwrap(), b"one", "{ext}");
                let after = [zeros, b"x".to_vec()].concat();
                assert!(extra(&name, &after, layer).is_err(), "{ext}: data after zeros");
                let cut = [one.clone(), packed(codec, &noise(5000))[..2000].to_vec()].concat();
                assert!(extra(&name, &cut, layer).is_err(), "{ext}: second stream cut");
            }
        }
    }

    #[test]
    fn a_tar_in_joined_streams_gives_every_file() {
        let mut tar = tar::Builder::new(Vec::new());
        let files: Vec<(String, Vec<u8>)> = (0..6).map(|i| (format!("f{i}.bin"), noise(90_000 + i))).collect();
        for (name, data) in &files {
            let mut h = tar::Header::new_ustar();
            h.set_size(data.len() as u64);
            h.set_mode(0o644);
            h.set_cksum();
            tar.append_data(&mut h, name, &data[..]).unwrap();
        }
        let tar = tar.into_inner().unwrap();
        for (codec, ext) in CODECS {
            let tmp = tempfile::tempdir().unwrap();
            let archive = tmp.path().join(format!("a.tar.{ext}"));
            let joined: Vec<u8> = tar.chunks(100_000).flat_map(|c| packed(codec, c)).collect();
            fs::write(&archive, joined).unwrap();
            let out = tmp.path().join("out");
            assert!(extract_compressed_tar_fallback(&archive, &out, &Arc::default()).unwrap());
            for (name, data) in &files {
                assert!(fs::read(out.join(name)).unwrap() == *data, "{ext}: {name}");
            }
        }
    }
}
