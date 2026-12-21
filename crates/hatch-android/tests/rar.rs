// RAR archives made with openrar, opened by every RAR reader on PATH.
#![cfg(feature = "openrar")]

use std::fs;
use std::path::{Path, PathBuf};
use std::process::Command;

use hatch_android::compress::{compress_run, op_free, op_new, op_stop};

// Cases that broke before: one repeated byte, a spooled 17 MiB file then a small one.
fn sample(root: &Path) -> PathBuf {
    let src = root.join("sample");
    fs::create_dir_all(src.join("sub/deep/empty")).unwrap();
    fs::write(src.join("a.txt"), vec![b'a'; 300]).unwrap();
    fs::write(src.join("text.txt"), "Hatch makes RAR archives. ".repeat(12_000)).unwrap();
    let nums: String = (1..300_000).map(|n| format!("{n}\n")).collect();
    fs::write(src.join("sub/nums.txt"), nums).unwrap();
    let mut x = 0x9E37_79B9_7F4A_7C15u64;
    let big: Vec<u8> = (0..17 << 20)
        .map(|_| {
            x ^= x << 13;
            x ^= x >> 7;
            x ^= x << 17;
            x as u8
        })
        .collect();
    fs::write(src.join("big.bin"), big).unwrap();
    fs::write(src.join("sub/z.txt"), "after the big file").unwrap();
    fs::write(src.join("sub/deep/ü ñ 日本.txt"), "unicode name").unwrap();
    src
}

fn files_under(dir: &Path) -> Vec<(String, Option<Vec<u8>>)> {
    let mut out = Vec::new();
    let mut stack = vec![dir.to_path_buf()];
    while let Some(d) = stack.pop() {
        for e in fs::read_dir(&d).unwrap() {
            let p = e.unwrap().path();
            let rel = p.strip_prefix(dir).unwrap().to_string_lossy().into_owned();
            if p.is_dir() {
                out.push((rel, None));
                stack.push(p);
            } else {
                out.push((rel, Some(fs::read(&p).unwrap())));
            }
        }
    }
    out.sort();
    out
}

fn on_path(tool: &str) -> bool {
    Command::new("sh").arg("-c").arg(format!("command -v {tool}")).output().is_ok_and(|o| o.status.success())
}

// Extracts with one tool; false when it fails.
fn unpack(tool: &str, arc: &Path, password: Option<&str>, to: &Path) -> bool {
    fs::create_dir_all(to).unwrap();
    let pw = password.unwrap_or("");
    let status = match tool {
        "7z" => Command::new("7z").args(["x", "-y", &format!("-p{pw}"), &format!("-o{}", to.display())]).arg(arc).output(),
        "unrar" => Command::new("unrar").args(["x", "-y", "-idq", &format!("-p{}", if pw.is_empty() { "-" } else { pw })]).arg(arc).arg(format!("{}/", to.display())).output(),
        _ => Command::new("bsdtar").arg("-xf").arg(arc).arg("-C").arg(to).output(),
    };
    status.is_ok_and(|o| o.status.success())
}

fn make(src: &Path, out: &Path, level: i32, password: Option<&str>, names: bool, solid: bool, split: Option<u64>) {
    let req = serde_json::json!({
        "sources": [src.to_string_lossy()],
        "output": out.to_string_lossy(),
        "format": "rar",
        "level": level,
        "password": password,
        "encryption": if names { "aes256" } else { "aes256_no_headers" },
        "solid": solid,
        "split": split,
        "overwrite": true,
    })
    .to_string();
    let id = op_new();
    compress_run(&req, id).unwrap_or_else(|e| panic!("making {}: {e:#}", out.display()));
    op_free(id);
}

#[test]
fn every_option_opens_in_every_rar_reader() {
    let tools: Vec<&str> = ["7z", "unrar", "bsdtar"].into_iter().filter(|t| on_path(t)).collect();
    assert!(!tools.is_empty(), "no RAR reader (7z, unrar or bsdtar) on PATH");
    let tmp = tempfile::tempdir().unwrap();
    let src = sample(tmp.path());
    let want = files_under(tmp.path());
    let mut n = 0;
    for level in [0, 1, 6, 9] {
        for (password, names) in [(None, false), (Some("secret pw"), false), (Some("secret pw"), true)] {
            for solid in [false, true] {
                n += 1;
                let out = tmp.path().join(format!("out{n}.rar"));
                make(&src, &out, level, password, names, solid, None);
                if tools.contains(&"7z") {
                    let list = Command::new("7z").args(["l", "-slt", "-p"]).arg(&out).output().unwrap();
                    let text = String::from_utf8_lossy(&list.stdout);
                    let hidden = password.is_some() && names;
                    assert_eq!(!list.status.success(), hidden, "names hidden={hidden} on -m{level} solid={solid}");
                    if !hidden {
                        assert_eq!(text.contains("Solid = +"), solid, "solid flag on -m{level} password={password:?}");
                        assert_eq!(text.contains("Encrypted = +"), password.is_some(), "encrypted data on -m{level}");
                    }
                }
                for tool in &tools {
                    if *tool == "bsdtar" && password.is_some() {
                        continue;
                    }
                    let to = tmp.path().join(format!("x{n}-{tool}"));
                    let case = format!("{tool} on -m{level} password={password:?} names={names} solid={solid}");
                    assert!(unpack(tool, &out, password, &to), "{case} failed");
                    assert!(files_under(&to) == want, "{case} unpacked different files");
                    fs::remove_dir_all(&to).unwrap();
                }
                fs::remove_file(&out).unwrap();
            }
        }
    }
}

#[test]
fn split_rar_parts_join_back_into_the_archive() {
    let tmp = tempfile::tempdir().unwrap();
    let src = sample(tmp.path());
    let want = files_under(tmp.path());
    let out = tmp.path().join("set.rar");
    make(&src, &out, 6, None, false, true, Some(8 << 20));
    assert!(!out.exists());
    let mut joined = Vec::new();
    for i in 1.. {
        match fs::read(tmp.path().join(format!("set.rar.{i:03}"))) {
            Ok(part) => joined.extend(part),
            Err(_) => break,
        }
    }
    assert!(joined.len() > 8 << 20, "expected more than one part");
    let whole = tmp.path().join("whole.rar");
    fs::write(&whole, joined).unwrap();
    let tool = ["7z", "unrar", "bsdtar"].into_iter().find(|t| on_path(t)).expect("a RAR reader on PATH");
    let to = tmp.path().join("x");
    assert!(unpack(tool, &whole, None, &to));
    assert!(files_under(&to) == want);
}

#[test]
fn a_stopped_rar_leaves_nothing_behind() {
    let tmp = tempfile::tempdir().unwrap();
    let src = sample(tmp.path());
    let out = tmp.path().join("stopped.rar");
    let req = serde_json::json!({"sources": [src.to_string_lossy()], "output": out.to_string_lossy(), "format": "rar"}).to_string();
    let id = op_new();
    op_stop(id);
    let err = compress_run(&req, id).unwrap_err();
    op_free(id);
    assert!(format!("{err:#}").contains("Cancelled"), "{err:#}");
    let left: Vec<_> = fs::read_dir(tmp.path()).unwrap().map(|e| e.unwrap().file_name()).collect();
    assert_eq!(left, vec![std::ffi::OsString::from("sample")]);
}

#[test]
fn a_big_rar_reports_bytes_and_stops_in_the_middle() {
    let tmp = tempfile::tempdir().unwrap();
    let big = tmp.path().join("big.bin");
    let mut x = 0x2545_F491_4F6C_DD1Du64;
    let data: Vec<u8> = (0..256 << 20)
        .map(|_| {
            x ^= x << 13;
            x ^= x >> 7;
            x ^= x << 17;
            x as u8
        })
        .collect();
    fs::write(&big, data).unwrap();
    let out = tmp.path().join("big.rar");
    let req = serde_json::json!({"sources": [big.to_string_lossy()], "output": out.to_string_lossy(), "format": "rar", "level": 9}).to_string();
    let id = op_new();
    let run = std::thread::spawn(move || compress_run(&req, id));
    let started = std::time::Instant::now();
    while hatch_android::compress::op_progress(id)[0] == 0 {
        assert!(started.elapsed().as_secs() < 60, "no byte progress");
        std::thread::sleep(std::time::Duration::from_millis(5));
    }
    let [done, total] = hatch_android::compress::op_progress(id);
    assert!(done > 0 && done < total && total == 256 << 20, "progress {done}/{total}");
    let stopped = std::time::Instant::now();
    op_stop(id);
    let err = run.join().unwrap().unwrap_err();
    assert!(stopped.elapsed().as_secs_f32() < 2.0, "took {:?} to stop", stopped.elapsed());
    op_free(id);
    assert!(format!("{err:#}").contains("Cancelled"), "{err:#}");
    let left: Vec<_> = fs::read_dir(tmp.path()).unwrap().map(|e| e.unwrap().file_name()).collect();
    assert_eq!(left, vec![std::ffi::OsString::from("big.bin")]);
}
