// Reads RAR archives through openrar's C API, for builds without UnRAR.

use std::ffi::{CString, c_char, c_int, c_void};
use std::path::{Component, Path, PathBuf};
use std::time::{Duration, SystemTime};

use anyhow::{Result, anyhow, bail};
use hatchzip_core::archive::{Damaged, PasswordNeeded, Unsupported, WrongPassword};

use crate::openrar::{CancelCb, Hooks, ProgressCb, RAR_ERR_ABORTED, c_path, on_cancel, on_progress};

const RAR_ERR_TRUNCATED: c_int = -3;
const RAR_ERR_CRC_MISMATCH: c_int = -4;
const RAR_ERR_BAD_PASSWORD: c_int = -7;
const RAR_ERR_ENCRYPTED: c_int = -12;
const RAR_ERR_DECRYPT: c_int = -18;
// Entries that hold no data of their own but name the file that does.
const REDIR_HARD_LINK: u32 = 4;
const REDIR_FILE_COPY: u32 = 5;
const ENTRY_FLAG_HAS_MTIME: u32 = 1 << 5;
// Seconds from 1601 (FILETIME) to 1970.
const FILETIME_TO_UNIX: u64 = 11_644_473_600;

unsafe extern "C" {
    fn openrar_archive_get_error(buf: *mut c_char, buf_len: c_int) -> c_int;
    fn openrar_archive_open_file(
        arc_path: *const c_char,
        password_utf8: *const c_char,
        progress: Option<ProgressCb>,
        cancel: Option<CancelCb>,
        user: *mut c_void,
    ) -> u32;
    fn openrar_archive_close(handle: u32);
    fn openrar_archive_handle_list(
        handle: u32,
        count: *mut u32,
        entries_out: *mut *mut c_void,
        paths_out: *mut *mut c_void,
        paths_size_out: *mut usize,
    ) -> c_int;
    fn openrar_archive_list_free(entries: *mut c_void, paths: *mut c_void, paths_size: usize);
    fn openrar_archive_handle_entry_ex(
        handle: u32,
        entry_index: u32,
        out: *mut EntryEx,
        extra_out: *mut *mut c_void,
        extra_size_out: *mut usize,
    ) -> c_int;
    fn openrar_archive_entry_ex_free(extra: *mut c_void);
    fn openrar_archive_handle_test(
        handle: u32,
        entry_index: u32,
        progress: Option<ProgressCb>,
        cancel: Option<CancelCb>,
        user: *mut c_void,
    ) -> c_int;
    fn openrar_archive_handle_extract_to_path(
        handle: u32,
        entry_index: u32,
        dest_path: *const c_char,
        progress: Option<ProgressCb>,
        cancel: Option<CancelCb>,
        user: *mut c_void,
    ) -> c_int;
}

// openrar_archive_entry_t, 64 bytes.
#[repr(C, packed)]
#[derive(Clone, Copy)]
struct RawEntry {
    path_offset: u32,
    path_len: u32,
    is_dir: u32,
    method: u32,
    is_encrypted: u32,
    crc32: u32,
    size: u64,
    packed_size: u64,
    mtime: u64,
    pad: [u64; 2],
}

// openrar_entry_ex_t, 48 bytes.
#[repr(C, packed)]
#[derive(Clone, Copy, Default)]
struct EntryEx {
    attrs: u32,
    host_os: u32,
    mtime_ft: u64,
    ctime_ft: u64,
    atime_ft: u64,
    flags: u32,
    win_size: u32,
    redir_type: u32,
    version_needed: u32,
}

// The detail openrar keeps for its last archive-handle error on this thread.
fn archive_error() -> String {
    let mut buf = vec![0u8; 512];
    // SAFETY: buf is writable for its full length.
    unsafe { openrar_archive_get_error(buf.as_mut_ptr() as *mut c_char, buf.len() as c_int) };
    let len = buf.iter().position(|&b| b == 0).unwrap_or(buf.len());
    String::from_utf8_lossy(&buf[..len]).into_owned()
}

// One item of an opened RAR archive.
#[derive(Debug, Clone)]
pub(crate) struct RarEntry {
    pub index: u32,
    // As stored, with / or \ between names.
    pub path: String,
    pub dir: bool,
    pub size: u64,
    pub mtime: Option<SystemTime>,
    pub encrypted: bool,
    // Where a link points; None for files and folders.
    pub link: Option<String>,
    // The entry whose data a hard link or repeated file shares; None when it has its own.
    pub same_as: Option<u32>,
}

// An open RAR archive (all its volumes) read with openrar.
pub(crate) struct Reader {
    handle: u32,
    entries: Vec<RarEntry>,
}

// SAFETY: openrar handles may be used from any thread, one call at a time.
unsafe impl Send for Reader {}

impl Drop for Reader {
    fn drop(&mut self) {
        // SAFETY: handle came from openrar_archive_open_file and is closed once.
        unsafe { openrar_archive_close(self.handle) };
    }
}

impl Reader {
    pub(crate) fn open(path: &Path, password: Option<&str>) -> Result<Self> {
        let path_c = c_path(path)?;
        let password = password.filter(|p| !p.is_empty()).map(CString::new).transpose()?;
        let pw = password.as_ref().map_or(std::ptr::null(), |p| p.as_ptr());
        // SAFETY: both strings outlive the call; no callbacks are passed.
        let handle = unsafe { openrar_archive_open_file(path_c.as_ptr(), pw, None, None, std::ptr::null_mut()) };
        if handle == 0 {
            let why = archive_error();
            // openrar says "incorrect password" with or without one given.
            if why.contains("password") || why.contains("headers are encrypted") {
                return Err(if password.is_some() { anyhow!(WrongPassword) } else { anyhow!(PasswordNeeded) });
            }
            if why.contains("not a RAR5 archive") && is_old_rar(path) {
                return Err(anyhow!(Unsupported(anyhow!(
                    "this is an older RAR 4 archive, which only the Full build of Hatch can open"
                ))));
            }
            return Err(anyhow!(Damaged(anyhow!("opening the RAR archive: {why}"))));
        }
        let mut reader = Self { handle, entries: Vec::new() };
        reader.entries = reader.read_entries()?;
        reader.check_password(password.is_some())?;
        Ok(reader)
    }

    // openrar checks a password for data only on reading, so the smallest such file is started.
    fn check_password(&self, given: bool) -> Result<()> {
        let locked = self.entries.iter().filter(|e| e.encrypted && !e.dir && e.link.is_none());
        let Some(entry) = locked.min_by_key(|e| e.size) else { return Ok(()) };
        if !given {
            return Err(anyhow!(PasswordNeeded));
        }
        let begun = std::cell::Cell::new(false);
        match self.test(entry, &mut |done, _| begun.set(done > 0), &|| begun.get()) {
            Err(e) if e.is::<WrongPassword>() => Err(e),
            // Damage is reported when that file is read, and a stop means it opened.
            _ => Ok(()),
        }
    }

    // Reads one entry and checks it, writing nothing.
    pub(crate) fn test(&self, entry: &RarEntry, progress: &mut dyn FnMut(u64, u64), stopped: &dyn Fn() -> bool) -> Result<()> {
        let mut hooks = Hooks { progress, stopped };
        // SAFETY: hooks outlives the call.
        let rc = unsafe {
            openrar_archive_handle_test(
                self.handle,
                entry.same_as.unwrap_or(entry.index),
                Some(on_progress),
                Some(on_cancel),
                &mut hooks as *mut Hooks as *mut c_void,
            )
        };
        outcome(rc, entry)
    }

    pub(crate) fn entries(&self) -> &[RarEntry] {
        &self.entries
    }

    fn read_entries(&self) -> Result<Vec<RarEntry>> {
        let mut count = 0u32;
        let mut raw: *mut c_void = std::ptr::null_mut();
        let mut paths: *mut c_void = std::ptr::null_mut();
        let mut paths_size = 0usize;
        // SAFETY: every out pointer is valid; the lists are freed below.
        let rc = unsafe { openrar_archive_handle_list(self.handle, &mut count, &mut raw, &mut paths, &mut paths_size) };
        if rc != 0 {
            bail!("listing the RAR archive: {} ({rc})", archive_error());
        }
        let mut out: Vec<RarEntry> = Vec::with_capacity(count as usize);
        let mut by_name = std::collections::HashMap::new();
        for i in 0..count {
            // SAFETY: openrar returned count packed entries and paths_size bytes of names.
            let e = unsafe { std::ptr::read_unaligned((raw as *const RawEntry).add(i as usize)) };
            let (off, len) = (e.path_offset as usize, e.path_len as usize);
            let name = if off.saturating_add(len) <= paths_size {
                // SAFETY: the range was checked against paths_size.
                let bytes = unsafe { std::slice::from_raw_parts((paths as *const u8).add(off), len) };
                String::from_utf8_lossy(bytes).into_owned()
            } else {
                String::new()
            };
            let (ex, link) = self.entry_ex(i);
            let ft = ex.mtime_ft;
            let mtime = (ex.flags & ENTRY_FLAG_HAS_MTIME != 0 && ft / 10_000_000 >= FILETIME_TO_UNIX)
                .then(|| SystemTime::UNIX_EPOCH + Duration::from_secs(ft / 10_000_000 - FILETIME_TO_UNIX));
            let shares = matches!(ex.redir_type, REDIR_HARD_LINK | REDIR_FILE_COPY);
            let original = link.as_deref().filter(|_| shares).and_then(|t| by_name.get(&crate::foss_rar::normalize(t))).map(|&i: &usize| &out[i]);
            let same_as = original.map(|o| o.same_as.unwrap_or(o.index));
            let size = original.map_or(e.size, |o| o.size);
            // A shared file whose original is missing stays without a link, and fails on its own.
            let link = link.filter(|_| !shares);
            if link.is_none() && e.is_dir == 0 {
                by_name.insert(crate::foss_rar::normalize(&name), out.len());
            }
            out.push(RarEntry {
                index: i,
                path: name,
                dir: e.is_dir != 0,
                size,
                mtime,
                encrypted: e.is_encrypted != 0,
                link,
                same_as,
            });
        }
        // SAFETY: the pointers and size are the ones handle_list returned.
        unsafe { openrar_archive_list_free(raw, paths, paths_size) };
        Ok(out)
    }

    // Extended details and, for links, the target.
    fn entry_ex(&self, index: u32) -> (EntryEx, Option<String>) {
        let mut ex = EntryEx::default();
        let mut extra: *mut c_void = std::ptr::null_mut();
        let mut extra_size = 0usize;
        // SAFETY: out pointers are valid; extra is freed below when set.
        let rc = unsafe { openrar_archive_handle_entry_ex(self.handle, index, &mut ex, &mut extra, &mut extra_size) };
        if rc != 0 {
            return (EntryEx::default(), None);
        }
        let target = (!extra.is_null()).then(|| {
            // SAFETY: openrar gave extra_size bytes at extra.
            let bytes = unsafe { std::slice::from_raw_parts(extra as *const u8, extra_size) };
            String::from_utf8_lossy(bytes).into_owned()
        });
        if !extra.is_null() {
            // SAFETY: extra came from entry_ex.
            unsafe { openrar_archive_entry_ex_free(extra) };
        }
        let redir = ex.redir_type;
        (ex, if redir != 0 { Some(target.unwrap_or_default()) } else { None })
    }

    // Writes one entry at dest; links become links or text files.
    pub(crate) fn extract(
        &self,
        entry: &RarEntry,
        dest: &Path,
        progress: &mut dyn FnMut(u64, u64),
        stopped: &dyn Fn() -> bool,
    ) -> Result<()> {
        if let Some(target) = &entry.link {
            return write_link(dest, target);
        }
        if entry.dir {
            std::fs::create_dir_all(dest)?;
            return Ok(());
        }
        if let Some(parent) = dest.parent() {
            std::fs::create_dir_all(parent)?;
        }
        let dest_c = c_path(dest)?;
        let mut hooks = Hooks { progress, stopped };
        // SAFETY: dest_c and hooks outlive the call.
        let rc = unsafe {
            openrar_archive_handle_extract_to_path(
                self.handle,
                entry.same_as.unwrap_or(entry.index),
                dest_c.as_ptr(),
                Some(on_progress),
                Some(on_cancel),
                &mut hooks as *mut Hooks as *mut c_void,
            )
        };
        outcome(rc, entry)
    }
}

fn outcome(rc: c_int, entry: &RarEntry) -> Result<()> {
    match rc {
        0 => Ok(()),
        RAR_ERR_ABORTED => bail!("Cancelled"),
        RAR_ERR_ENCRYPTED => Err(anyhow!(PasswordNeeded)),
        RAR_ERR_BAD_PASSWORD | RAR_ERR_DECRYPT => Err(anyhow!(WrongPassword)),
        RAR_ERR_CRC_MISMATCH | RAR_ERR_TRUNCATED => {
            Err(anyhow!(Damaged(anyhow!("{} is damaged: {}", entry.path, archive_error()))))
        }
        _ => bail!("extracting {}: {} ({rc})", entry.path, archive_error()),
    }
}

// RAR 1.5 to 4 starts with Rar! 1A 07 00; openrar reads only RAR 5.
fn is_old_rar(path: &Path) -> bool {
    let mut head = [0u8; 7];
    std::fs::File::open(path).and_then(|mut f| std::io::Read::read_exact(&mut f, &mut head)).is_ok()
        && head == *b"Rar!\x1A\x07\x00"
}

// A link stays a link only when it points inside its own folder tree.
fn write_link(dest: &Path, target: &str) -> Result<()> {
    if let Some(parent) = dest.parent() {
        std::fs::create_dir_all(parent)?;
    }
    if std::fs::symlink_metadata(dest).is_ok() {
        std::fs::remove_file(dest)?;
    }
    let target_path = Path::new(target);
    let inside = !target.is_empty() && target_path.components().all(|c| matches!(c, Component::Normal(_) | Component::CurDir));
    if inside && std::os::unix::fs::symlink(target_path, dest).is_ok() {
        return Ok(());
    }
    std::fs::write(dest, target.as_bytes())?;
    Ok(())
}

// Where an archive name goes under out; None when it would leave out or pass a non-folder.
pub(crate) fn safe_dest(out: &Path, name: &str) -> Option<PathBuf> {
    let mut dest = out.to_path_buf();
    let mut any = false;
    for part in name.split(['/', '\\']) {
        match part {
            "" | "." => {}
            ".." => return None,
            p => {
                // Parents inside the output must be real folders, never links or files.
                if any && std::fs::symlink_metadata(&dest).is_ok_and(|m| !m.is_dir()) {
                    return None;
                }
                dest.push(p);
                any = true;
            }
        }
    }
    any.then_some(dest)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::process::Command;

    fn fixture(set: &str) -> PathBuf {
        let dir = Path::new(env!("CARGO_MANIFEST_DIR")).join("../cli/tests/fixtures/rar").join(set);
        ["set.part1.rar", "set.rar"].iter().map(|n| dir.join(n)).find(|p| p.exists()).unwrap()
    }

    fn extract_all(reader: &Reader, out: &Path) -> Result<()> {
        for e in reader.entries() {
            let dest = safe_dest(out, &e.path).ok_or_else(|| anyhow!("refused {}", e.path))?;
            reader.extract(e, &dest, &mut |_, _| {}, &|| false)?;
        }
        Ok(())
    }

    // unrar's output for the same archive, as the reference.
    fn unrar(arc: &Path, pw: Option<&str>, out: &Path) {
        let p = format!("-p{}", pw.unwrap_or("-"));
        let st = Command::new("unrar").args(["x", "-y", "-idq", &p]).arg(arc).arg(format!("{}/", out.display())).status().unwrap();
        assert!(st.success(), "unrar failed on {}", arc.display());
    }

    fn same(a: &Path, b: &Path) {
        let st = Command::new("diff").args(["-r", "--no-dereference"]).arg(a).arg(b).status().unwrap();
        assert!(st.success(), "{} and {} differ", a.display(), b.display());
    }

    #[test]
    fn every_fixture_matches_unrar() {
        let sets = [
            ("rar5", None), ("rar5-solid", None),
            ("rar5-hp", Some("secret")), ("rar5-hp-set", Some("secret")), ("rar5-hp-extras", Some("hi123")),
            ("rar5-extras", None),
        ];
        for (set, pw) in sets {
            let tmp = tempfile::tempdir().unwrap();
            let (ours, theirs) = (tmp.path().join("ours"), tmp.path().join("theirs"));
            std::fs::create_dir_all(&theirs).unwrap();
            let reader = Reader::open(&fixture(set), pw).unwrap_or_else(|e| panic!("{set}: {e:#}"));
            extract_all(&reader, &ours).unwrap_or_else(|e| panic!("{set}: {e:#}"));
            unrar(&fixture(set), pw, &theirs);
            same(&ours, &theirs);
        }
    }

    // openrar fails on d.pak here: data-only password and split across volumes.
    #[test]
    fn a_split_file_with_a_data_password_matches_unrar() {
        let tmp = tempfile::tempdir().unwrap();
        let (ours, theirs) = (tmp.path().join("ours"), tmp.path().join("theirs"));
        std::fs::create_dir_all(&theirs).unwrap();
        let reader = Reader::open(&fixture("rar5-pw"), Some("secret")).unwrap();
        extract_all(&reader, &ours).unwrap_or_else(|e| panic!("rar5-pw: {e:#}"));
        unrar(&fixture("rar5-pw"), Some("secret"), &theirs);
        same(&ours, &theirs);
    }

    #[test]
    fn links_come_out_without_errors() {
        let tmp = tempfile::tempdir().unwrap();
        let reader = Reader::open(&fixture("rar5-links"), None).unwrap();
        assert!(reader.entries().iter().any(|e| e.link.is_some()), "no links");
        extract_all(&reader, tmp.path()).unwrap();
        for e in reader.entries().iter().filter(|e| e.link.is_some()) {
            let p = safe_dest(tmp.path(), &e.path).unwrap();
            assert!(std::fs::symlink_metadata(&p).is_ok(), "{} missing", e.path);
        }
    }

    // unrar can't make hard links on Android, so the original is the reference.
    #[test]
    fn hard_links_and_repeated_files_hold_their_data() {
        let mut shared = 0;
        for set in ["rar5-hardlink", "rar5-extras", "rar5-solid-repeats"] {
            let tmp = tempfile::tempdir().unwrap();
            let reader = Reader::open(&fixture(set), None).unwrap();
            extract_all(&reader, tmp.path()).unwrap_or_else(|e| panic!("{set}: {e:#}"));
            let bytes = |e: &RarEntry| std::fs::read(safe_dest(tmp.path(), &e.path).unwrap()).unwrap();
            for e in reader.entries() {
                let Some(original) = e.same_as.map(|i| &reader.entries()[i as usize]) else { continue };
                println!("{set}: {} is {}", e.path, original.path);
                assert_eq!(bytes(e), bytes(original));
                assert!(!bytes(e).is_empty() && bytes(e).len() as u64 == e.size, "{set}: {}", e.path);
                shared += 1;
            }
        }
        assert!(shared > 0);
    }

    #[test]
    fn passwords_are_asked_for_and_checked() {
        let hidden = Reader::open(&fixture("rar5-hp"), None).err().unwrap();
        assert!(hidden.is::<PasswordNeeded>(), "{hidden:#}");
        let wrong = Reader::open(&fixture("rar5-hp"), Some("nope")).err().unwrap();
        assert!(wrong.is::<WrongPassword>(), "{wrong:#}");
        // Only the data is locked here, and the answer is the same.
        let data_only = Reader::open(&fixture("rar5-pw"), None).err().unwrap();
        assert!(data_only.is::<PasswordNeeded>(), "{data_only:#}");
        let wrong = Reader::open(&fixture("rar5-pw"), Some("nope")).err().unwrap();
        assert!(wrong.is::<WrongPassword>(), "{wrong:#}");
    }

    #[test]
    fn old_rar_says_it_needs_the_full_build() {
        for set in ["rar4", "rar4-pw", "rar4-solid", "rar4-hp-set"] {
            let err = Reader::open(&fixture(set), Some("secret")).err().unwrap();
            assert!(err.is::<Unsupported>(), "{set}: {err:#}");
            assert!(format!("{err:#}").contains("RAR 4"), "{set}: {err:#}");
        }
    }

    #[test]
    fn a_file_behind_a_link_is_skipped() {
        let tmp = tempfile::tempdir().unwrap();
        let reader = Reader::open(&fixture("rar5-through"), None).unwrap();
        let mut skipped = Vec::new();
        for e in reader.entries() {
            match safe_dest(tmp.path(), &e.path) {
                Some(dest) => reader.extract(e, &dest, &mut |_, _| {}, &|| false).unwrap(),
                None => skipped.push(e.path.clone()),
            }
        }
        assert_eq!(skipped, ["a/b"]);
        let a = std::fs::symlink_metadata(tmp.path().join("a")).unwrap();
        assert!(a.is_file(), "a link to /tmp must stay a text file");
    }

    #[test]
    fn names_cannot_leave_the_output() {
        let out = Path::new("/x/out");
        assert_eq!(safe_dest(out, "a/b.txt"), Some(out.join("a/b.txt")));
        assert_eq!(safe_dest(out, "/etc/passwd"), Some(out.join("etc/passwd")));
        assert_eq!(safe_dest(out, "a\\b.txt"), Some(out.join("a/b.txt")));
        assert_eq!(safe_dest(out, "./a"), Some(out.join("a")));
        assert_eq!(safe_dest(out, "../evil"), None);
        assert_eq!(safe_dest(out, "a/../../evil"), None);
        assert_eq!(safe_dest(out, "a\\..\\evil"), None);
        assert_eq!(safe_dest(out, ""), None);
        let tmp = tempfile::tempdir().unwrap();
        std::os::unix::fs::symlink("/", tmp.path().join("up")).unwrap();
        assert_eq!(safe_dest(tmp.path(), "up/etc/passwd"), None);
        assert!(safe_dest(&tmp.path().join("up"), "fine").is_some());
    }

    #[test]
    fn a_stop_leaves_no_file() {
        let tmp = tempfile::tempdir().unwrap();
        let src = tmp.path().join("big.bin");
        let mut x = 0x9E37_79B9_7F4A_7C15u64;
        let data: Vec<u8> = (0..64 << 20).map(|_| { x ^= x << 13; x ^= x >> 7; x ^= x << 17; x as u8 }).collect();
        std::fs::write(&src, data).unwrap();
        let arc = tmp.path().join("big.rar");
        let opts = crate::openrar::Options { method: 3, password: None, encrypt_names: false, solid: false, threads: 2 };
        crate::openrar::create(&arc, &[(src, "big.bin".into())], &opts, &mut |_, _| {}, &|| false).unwrap();
        let reader = Reader::open(&arc, None).unwrap();
        let entry = &reader.entries()[0];
        let dest = tmp.path().join("out/big.bin");
        let seen = std::cell::Cell::new(0u64);
        let err = reader
            .extract(entry, &dest, &mut |d, _| seen.set(d), &|| seen.get() > 0)
            .unwrap_err();
        assert!(format!("{err:#}").contains("Cancelled"), "{err:#}");
        let left: Vec<_> = std::fs::read_dir(tmp.path().join("out")).unwrap().collect();
        assert!(left.is_empty(), "left behind: {left:?}");
    }
}

