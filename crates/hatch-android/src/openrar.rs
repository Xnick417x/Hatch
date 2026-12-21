// Makes RAR5 archives through openrar's C API (third_party/openrar, MIT).

use std::ffi::{CString, c_char, c_int, c_void};
use std::os::unix::ffi::OsStrExt;
use std::path::{Path, PathBuf};

use anyhow::{Result, anyhow, bail};

pub(crate) const RAR_ERR_ABORTED: c_int = -11;
// Caps openrar's buffers on a phone; files above a quarter of it stream from disk.
const MEMORY_BUDGET: u64 = 64 << 20;

pub(crate) type ProgressCb = extern "C" fn(*mut c_void, u64, u64);
pub(crate) type CancelCb = extern "C" fn(*mut c_void) -> c_int;

unsafe extern "C" {
    fn openrar_archive_create_file_opts2(
        arc_path: *const c_char,
        src_paths: *const *const c_char,
        arc_names: *const *const c_char,
        file_count: u32,
        method: c_int,
        dict_size: u64,
        password_utf8: *const c_char,
        encrypt_headers: c_int,
        solid: c_int,
        filter_flags: u32,
        threads: u32,
        memory_budget: u64,
        progress: Option<ProgressCb>,
        cancel: Option<CancelCb>,
        user: *mut c_void,
    ) -> c_int;
    fn openrar_last_error(buf: *mut c_char, buf_len: c_int) -> c_int;
}

pub(crate) struct Options<'a> {
    // RAR's -m0 (store) to -m5 (best).
    pub method: i32,
    pub password: Option<&'a str>,
    pub encrypt_names: bool,
    pub solid: bool,
    pub threads: u32,
}

// Maps Hatch's levels (0, 1, 3, 6, 8, 9) onto RAR's -m0 to -m5.
pub(crate) fn method_for(level: i32) -> i32 {
    match level {
        ..=0 => 0,
        1..=2 => 1,
        3..=5 => 2,
        6..=7 => 3,
        8 => 4,
        _ => 5,
    }
}

pub(crate) struct Hooks<'a> {
    // Called with input bytes done and in total.
    pub progress: &'a mut dyn FnMut(u64, u64),
    pub stopped: &'a dyn Fn() -> bool,
}

pub(crate) extern "C" fn on_progress(user: *mut c_void, done: u64, total: u64) {
    // SAFETY: user is the Hooks that create() passed and keeps alive.
    let hooks = unsafe { &mut *(user as *mut Hooks) };
    (hooks.progress)(done, total);
}

pub(crate) extern "C" fn on_cancel(user: *mut c_void) -> c_int {
    // SAFETY: user is the Hooks that create() passed and keeps alive.
    let hooks = unsafe { &*(user as *const Hooks) };
    c_int::from((hooks.stopped)())
}

pub(crate) fn c_path(p: &Path) -> Result<CString> {
    CString::new(p.as_os_str().as_bytes()).map_err(|_| anyhow!("{} has a NUL in its name", p.display()))
}

// Writes `entries` (disk path, name inside the archive) as a RAR5 archive at `arc`.
pub(crate) fn create(
    arc: &Path,
    entries: &[(PathBuf, String)],
    opts: &Options,
    progress: &mut dyn FnMut(u64, u64),
    stopped: &dyn Fn() -> bool,
) -> Result<()> {
    if entries.is_empty() {
        bail!("nothing to put in the RAR archive");
    }
    let arc_c = c_path(arc)?;
    let paths = entries.iter().map(|(p, _)| c_path(p)).collect::<Result<Vec<_>>>()?;
    let names = entries
        .iter()
        .map(|(_, n)| CString::new(n.as_str()).map_err(|_| anyhow!("{n} has a NUL in its name")))
        .collect::<Result<Vec<_>>>()?;
    let path_ptrs: Vec<*const c_char> = paths.iter().map(|c| c.as_ptr()).collect();
    let name_ptrs: Vec<*const c_char> = names.iter().map(|c| c.as_ptr()).collect();
    let password = opts.password.filter(|p| !p.is_empty()).map(CString::new).transpose()?;
    let mut hooks = Hooks { progress, stopped };
    // SAFETY: every pointer outlives the call, and the counts match the arrays.
    let rc = unsafe {
        openrar_archive_create_file_opts2(
            arc_c.as_ptr(),
            path_ptrs.as_ptr(),
            name_ptrs.as_ptr(),
            u32::try_from(entries.len())?,
            opts.method.clamp(0, 5),
            0,
            password.as_ref().map_or(std::ptr::null(), |p| p.as_ptr()),
            c_int::from(password.is_some() && opts.encrypt_names),
            c_int::from(opts.solid),
            0,
            opts.threads.max(1),
            MEMORY_BUDGET,
            Some(on_progress),
            Some(on_cancel),
            &mut hooks as *mut Hooks as *mut c_void,
        )
    };
    match rc {
        0 => Ok(()),
        RAR_ERR_ABORTED => bail!("Cancelled"),
        _ => bail!("making the RAR archive: {} ({rc})", last_error()),
    }
}

// openrar keeps the last error per thread; read it on the failing thread.
fn last_error() -> String {
    let mut buf = vec![0u8; 512];
    // SAFETY: buf is writable for its full length.
    unsafe { openrar_last_error(buf.as_mut_ptr() as *mut c_char, buf.len() as c_int) };
    let len = buf.iter().position(|&b| b == 0).unwrap_or(buf.len());
    String::from_utf8_lossy(&buf[..len]).into_owned()
}

