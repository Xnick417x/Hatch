// RAR 5 through openrar for the archive screen, in builds without UnRAR.

use std::io;
use std::path::{Path, PathBuf};

use anyhow::{Result, anyhow, bail};
use hatchzip_core::replace::Choices;
use hatchzip_core::session;

use crate::openrar_read::{RarEntry, Reader, safe_dest};

// Why these archives always keep the archive, shown when in place is picked.
pub(crate) const KEEP_ONLY: &str = "this build extracts RAR archives with the archive kept";

// RAR 5 and RAR 1.5 to 4 both start with Rar! 1A 07.
pub(crate) fn is_rar(path: &Path) -> bool {
    let mut head = [0u8; 6];
    std::fs::File::open(path).and_then(|mut f| io::Read::read_exact(&mut f, &mut head)).is_ok()
        && head == *b"Rar!\x1A\x07"
}

// The first volume and every part of a name.partN.rar set; just the file otherwise.
pub(crate) fn volumes(path: &Path) -> (PathBuf, Vec<PathBuf>) {
    let name = path.file_name().map(|n| n.to_string_lossy().into_owned()).unwrap_or_default();
    let lower = name.to_ascii_lowercase();
    let Some(stem) = lower.strip_suffix(".rar") else { return (path.into(), vec![path.into()]) };
    let digits = stem.len() - stem.trim_end_matches(|c: char| c.is_ascii_digit()).len();
    let base_len = stem.len() - digits;
    if digits == 0 || !stem[..base_len].ends_with(".part") {
        return (path.into(), vec![path.into()]);
    }
    let dir = path.parent().unwrap_or(Path::new(""));
    let (base, ext) = (&name[..base_len], &name[stem.len()..]);
    let part = |n: usize| dir.join(format!("{base}{n:0digits$}{ext}"));
    let mut parts = Vec::new();
    for n in 1.. {
        let p = part(n);
        if !p.exists() {
            break;
        }
        parts.push(p);
    }
    if parts.is_empty() {
        return (path.into(), vec![path.into()]);
    }
    (parts[0].clone(), parts)
}

// Folder for "Extract to ./name/": the set's name without .partN.rar.
pub(crate) fn default_output(primary: &Path) -> PathBuf {
    let name = primary.file_name().map(|n| n.to_string_lossy().into_owned()).unwrap_or_default();
    let lower = name.to_ascii_lowercase();
    let mut cut = lower.strip_suffix(".rar").map_or(name.len(), str::len);
    let stem = &lower[..cut];
    let digits = stem.len() - stem.trim_end_matches(|c: char| c.is_ascii_digit()).len();
    if digits > 0 && stem[..stem.len() - digits].ends_with(".part") {
        cut -= digits + ".part".len();
    }
    let base = if cut == 0 { "archive" } else { &name[..cut] };
    primary.parent().unwrap_or(Path::new("")).join(base)
}

// Archive items with their names as the tree shows them.
pub(crate) fn normalize(path: &str) -> String {
    path.split(['/', '\\']).filter(|p| !p.is_empty() && *p != ".").collect::<Vec<_>>().join("/")
}

// Space needed with the archive kept, and files already at the output, relative to it.
pub(crate) fn needed_and_existing(reader: &Reader, out: &Path) -> (u64, Vec<PathBuf>) {
    let mut needed = 0u64;
    let mut found = Vec::new();
    for e in reader.entries().iter().filter(|e| !e.dir) {
        needed = needed.saturating_add(e.size);
        if let Some(dest) = safe_dest(out, &e.path)
            && std::fs::symlink_metadata(&dest).is_ok_and(|m| !m.is_dir())
        {
            found.push(PathBuf::from(normalize(&e.path)));
        }
    }
    (needed, found)
}

pub(crate) fn free_space(out: &Path) -> Result<u64> {
    session::free_space(out)
}

// Writes one item at dest.
pub(crate) fn extract_entry(reader: &Reader, entry_path: &str, dest: &Path) -> Result<()> {
    let want = normalize(entry_path);
    let entry = reader
        .entries()
        .iter()
        .find(|e| !e.dir && normalize(&e.path) == want)
        .ok_or_else(|| anyhow!("the archive has no file {entry_path}"))?;
    reader.extract(entry, dest, &mut |_, _| {}, &|| false)
}

// Each pick (item, destination) goes out; folders bring what is inside them.
pub(crate) fn extract_selected(
    reader: &Reader,
    picks: &[(String, PathBuf)],
    on_bytes: &dyn Fn(u64) -> io::Result<()>,
) -> Result<u64> {
    let (mut count, mut refused) = (0u64, Vec::new());
    for (path, dest) in picks {
        let want = normalize(path);
        if want.is_empty() {
            bail!("invalid entry path");
        }
        let prefix = format!("{want}/");
        for e in reader.entries() {
            let name = normalize(&e.path);
            let target = if name == want {
                dest.clone()
            } else {
                let Some(rest) = name.strip_prefix(&prefix) else { continue };
                let Some(target) = safe_dest(dest, rest) else {
                    refused.push(e.path.clone());
                    continue;
                };
                target
            };
            write(reader, e, &target, on_bytes)?;
            count += 1;
        }
    }
    match left_out(&refused) {
        Some(why) => bail!(why),
        None => Ok(count),
    }
}

// Says which items stayed in the archive because of where their names lead.
pub(crate) fn left_out(refused: &[String]) -> Option<String> {
    let first = refused.first()?;
    let more = if refused.len() > 1 { format!(" and {} more", refused.len() - 1) } else { String::new() };
    Some(format!("Everything else was extracted, but {first}{more} was left out: its name leads outside the folder"))
}

// Everything under out, as the replace answer says; returns what was written and what was refused.
pub(crate) fn extract_all(
    reader: &Reader,
    out: &Path,
    choices: &Choices,
    on_bytes: &dyn Fn(u64) -> io::Result<()>,
) -> Result<(u64, Vec<String>)> {
    std::fs::create_dir_all(out)?;
    let (mut count, mut refused) = (0u64, Vec::new());
    for e in reader.entries() {
        let Some(mut dest) = safe_dest(out, &e.path) else {
            refused.push(e.path.clone());
            continue;
        };
        let rel = PathBuf::from(normalize(&e.path));
        if choices.keep.contains(&rel) {
            continue;
        }
        if choices.both.contains(&rel) {
            dest = beside(&dest);
        }
        write(reader, e, &dest, on_bytes)?;
        count += 1;
    }
    Ok((count, refused))
}

// A free name next to path, such as "report (2).pdf".
fn beside(path: &Path) -> PathBuf {
    let name = path.file_name().map(|n| n.to_string_lossy().into_owned()).unwrap_or_default();
    let (stem, ext) = match name.rfind('.') {
        Some(i) if i > 0 => name.split_at(i),
        _ => (name.as_str(), ""),
    };
    (2..)
        .map(|n| path.with_file_name(format!("{stem} ({n}){ext}")))
        .find(|p| std::fs::symlink_metadata(p).is_err())
        .unwrap_or_else(|| path.to_path_buf())
}

// One item, with its bytes counted as they come out.
fn write(reader: &Reader, e: &RarEntry, dest: &Path, on_bytes: &dyn Fn(u64) -> io::Result<()>) -> Result<()> {
    counted(on_bytes, |progress, stopped| reader.extract(e, dest, progress, stopped))
}

// Reads every file and checks it, writing nothing.
pub(crate) fn test_all(reader: &Reader, on_bytes: &dyn Fn(u64) -> io::Result<()>) -> Result<()> {
    for e in reader.entries().iter().filter(|e| !e.dir && e.link.is_none()) {
        on_bytes(0)?;
        counted(on_bytes, |progress, stopped| reader.test(e, progress, stopped))?;
    }
    Ok(())
}

type Read<'a> = &'a mut dyn FnMut(u64, u64);

fn counted(on_bytes: &dyn Fn(u64) -> io::Result<()>, run: impl FnOnce(Read, &dyn Fn() -> bool) -> Result<()>) -> Result<()> {
    let mut last = 0u64;
    let stop = std::cell::Cell::new(false);
    let mut progress = |done: u64, _total: u64| {
        if done > last && on_bytes(done - last).is_err() {
            stop.set(true);
        }
        last = last.max(done);
    };
    run(&mut progress, &|| stop.get() || on_bytes(0).is_err())
}
