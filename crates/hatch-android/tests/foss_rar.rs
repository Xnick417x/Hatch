#![cfg(all(feature = "openrar", not(feature = "rar")))]
// RAR 5 opened, browsed and extracted with openrar in builds without UnRAR.

use std::path::{Path, PathBuf};
use std::process::Command;

use std::sync::atomic::Ordering;

use hatch_android::bridge::{self, Listener};
use hatch_android::compress::op_new;

fn fixture(set: &str, name: &str) -> PathBuf {
    Path::new(env!("CARGO_MANIFEST_DIR")).join("../cli/tests/fixtures/rar").join(set).join(name)
}

fn same(a: &Path, b: &Path) {
    let st = Command::new("diff").args(["-r", "--no-dereference"]).arg(a).arg(b).status().unwrap();
    assert!(st.success(), "{} and {} differ", a.display(), b.display());
}

fn unrar(arc: &Path, pw: &str, out: &Path) {
    std::fs::create_dir_all(out).unwrap();
    let pw = if pw.is_empty() { "-p-".to_string() } else { format!("-p{pw}") };
    let st = Command::new("unrar").args(["x", "-y", "-idq", &pw]).arg(arc).arg(format!("{}/", out.display())).status().unwrap();
    assert!(st.success());
}

#[test]
fn a_split_rar_opens_from_any_part_and_lists_like_unrar() {
    let opening = bridge::open(fixture("rar5", "set.part2.rar").to_str().unwrap(), None, 0).unwrap();
    assert_eq!(opening.format, "rar");
    assert!(opening.primary.ends_with("set.part1.rar"), "{}", opening.primary);
    assert!(opening.parts.len() > 1, "{:?}", opening.parts);
    assert!(opening.name.starts_with("set.part1.rar (+"), "{}", opening.name);
    assert!(opening.output.ends_with("/set"), "{}", opening.output);
    assert!(opening.single_root);
    assert!(opening.in_place_refusal.is_some());
    let top = bridge::list(opening.handle, "").unwrap();
    assert_eq!(top.iter().map(|e| e.name.as_str()).collect::<Vec<_>>(), ["game"]);
    let game = bridge::list(opening.handle, "game").unwrap();
    assert!(game.iter().any(|e| e.name == "config" && e.dir));
    assert!(game.iter().any(|e| e.name == "a.pak" && e.size == 30000));
    assert!(!bridge::search(opening.handle, "file0", 50).unwrap().is_empty());
    bridge::close(opening.handle);
}

#[test]
fn plan_keeps_the_archive_and_refuses_in_place() {
    let tmp = tempfile::tempdir().unwrap();
    let opening = bridge::open(fixture("rar5-solid", "set.part1.rar").to_str().unwrap(), None, 0).unwrap();
    let out = tmp.path().join("out");
    let kept = bridge::plan(opening.handle, out.to_str().unwrap(), true, 0).unwrap();
    assert!(kept.fits && kept.needed == opening.total_size && kept.refusal.is_none());
    let in_place = bridge::plan(opening.handle, out.to_str().unwrap(), false, 0).unwrap();
    assert!(!in_place.fits && in_place.refusal.is_some());
    std::fs::create_dir_all(out.join("game")).unwrap();
    std::fs::write(out.join("game/d.pak"), b"old").unwrap();
    let again = bridge::plan(opening.handle, out.to_str().unwrap(), true, 0).unwrap();
    assert_eq!(again.existing_count, 1);
    bridge::close(opening.handle);
}

#[test]
fn one_file_and_a_picked_folder_match_unrar() {
    let tmp = tempfile::tempdir().unwrap();
    let arc = fixture("rar5-hp-set", "set.part1.rar");
    let opening = bridge::open(arc.to_str().unwrap(), Some("secret".into()), 0).unwrap();
    assert!(opening.encrypted);
    let theirs = tmp.path().join("theirs");
    unrar(&arc, "secret", &theirs);
    let one = tmp.path().join("one.ini");
    bridge::extract_entry(opening.handle, "game/config/settings.ini", one.to_str().unwrap()).unwrap();
    assert_eq!(std::fs::read(&one).unwrap(), std::fs::read(theirs.join("game/config/settings.ini")).unwrap());
    let picked = tmp.path().join("picked/many");
    let picks = serde_json::json!([{ "path": "game/many", "dest": picked }]).to_string();
    let n = bridge::extract_selected(opening.handle, &picks, op_new()).unwrap();
    assert_eq!(n, 11);
    same(&picked, &theirs.join("game/many"));
    bridge::close(opening.handle);
}

#[test]
fn hidden_names_ask_for_the_password_and_rar4_needs_the_full_build() {
    let hidden = bridge::open(fixture("rar5-hp", "set.rar").to_str().unwrap(), None, 0).err().unwrap();
    assert!(bridge::error(&hidden).contains("password_needed"), "{}", bridge::error(&hidden));
    let wrong = bridge::open(fixture("rar5-hp", "set.rar").to_str().unwrap(), Some("x".into()), 0).err().unwrap();
    assert!(bridge::error(&wrong).contains("wrong_password"));
    let old = bridge::open(fixture("rar4", "set.rar").to_str().unwrap(), None, 0).err().unwrap();
    let json = bridge::error(&old);
    assert!(json.contains("unsupported") && json.contains("Full build"), "{json}");
}

#[derive(Default)]
struct Recorder {
    types: Vec<String>,
    last: Option<serde_json::Value>,
    passwords: Vec<String>,
    asked: Vec<bool>,
    replace: Option<String>,
    questions: usize,
    saves: Vec<serde_json::Value>,
}

impl Listener for Recorder {
    fn update(&mut self, json: &str) {
        let v: serde_json::Value = serde_json::from_str(json).unwrap();
        self.types.push(v["type"].as_str().unwrap().to_string());
        if v["type"] == "working" {
            self.saves.push(v["saves"].clone());
        }
        self.last = Some(v);
    }
    fn ask_password(&mut self, wrong: bool) -> Option<String> {
        self.asked.push(wrong);
        (!self.passwords.is_empty()).then(|| self.passwords.remove(0))
    }
    fn confirm_replace(&mut self, _question: &str) -> Option<String> {
        self.questions += 1;
        self.replace.clone()
    }
}

fn extract(archive: &Path, output: Option<&Path>, keep: bool, here: bool, rec: &mut Recorder) {
    let json = serde_json::json!({
        "type": "extract", "archive": archive, "output": output, "keepFree": 0,
        "keepArchive": keep, "password": null, "here": here,
    });
    let request = bridge::parse_request(&json.to_string()).unwrap();
    let (_, state) = bridge::task_new();
    bridge::task_run(&request, &state, rec);
    assert!(!state.running.load(Ordering::Acquire));
}

#[test]
fn a_whole_extract_matches_unrar_and_keeps_the_archive() {
    let tmp = tempfile::tempdir().unwrap();
    for set in ["rar5", "rar5-solid", "rar5-extras"] {
        let arc = std::fs::read_dir(fixture(set, "")).unwrap().map(|e| e.unwrap().path()).filter(|p| p.extension().is_some_and(|e| e == "rar")).min().unwrap();
        let (ours, theirs) = (tmp.path().join(set).join("ours"), tmp.path().join(set).join("theirs"));
        let mut rec = Recorder::default();
        extract(&arc, Some(&ours), true, false, &mut rec);
        assert_eq!(rec.types, ["checking", "working", "extracted"], "{set}: {:?}", rec.last);
        assert!(arc.exists());
        unrar(&arc, "", &theirs);
        same(&ours, &theirs);
    }
}

#[test]
fn a_typed_password_is_asked_for_checked_and_reported() {
    let tmp = tempfile::tempdir().unwrap();
    let arc = fixture("rar5-hp-set", "set.part1.rar");
    let mut rec = Recorder { passwords: vec!["nope".into(), "secret".into()], ..Default::default() };
    extract(&arc, Some(&tmp.path().join("out")), true, false, &mut rec);
    assert_eq!(rec.asked, [false, true]);
    assert_eq!(rec.types, ["checking", "unlocked", "working", "extracted"], "{:?}", rec.last);
    let mut closed = Recorder::default();
    extract(&arc, Some(&tmp.path().join("no")), true, false, &mut closed);
    let last = closed.last.unwrap();
    assert_eq!(last["type"], "failed");
    assert!(last["message"].as_str().unwrap().contains("cancelled"), "{last}");
    assert!(!tmp.path().join("no").exists());
}

#[test]
fn existing_files_are_asked_about_and_kept_or_put_beside() {
    let tmp = tempfile::tempdir().unwrap();
    let arc = fixture("rar5", "set.part1.rar");
    let out = tmp.path().join("out");
    std::fs::create_dir_all(out.join("game")).unwrap();
    std::fs::write(out.join("game/a.pak"), b"mine").unwrap();
    std::fs::write(out.join("game/b.pak"), b"mine too").unwrap();
    let mut rec = Recorder { replace: Some(r#"{"keep":["game/a.pak"],"both":["game/b.pak"]}"#.into()), ..Default::default() };
    extract(&arc, Some(&out), true, false, &mut rec);
    assert_eq!(rec.questions, 1);
    assert_eq!(rec.types.last().unwrap(), "extracted", "{:?}", rec.last);
    assert_eq!(std::fs::read(out.join("game/a.pak")).unwrap(), b"mine");
    assert_eq!(std::fs::read(out.join("game/b.pak")).unwrap(), b"mine too");
    let theirs = tmp.path().join("theirs");
    unrar(&arc, "", &theirs);
    assert_eq!(std::fs::read(out.join("game/b (2).pak")).unwrap(), std::fs::read(theirs.join("game/b.pak")).unwrap());
    assert!(!out.join("game/a (2).pak").exists());
}

#[test]
fn here_uses_the_folder_beside_and_the_archive_always_stays() {
    let tmp = tempfile::tempdir().unwrap();
    for f in std::fs::read_dir(fixture("rar5", "")).unwrap() {
        let f = f.unwrap().path();
        std::fs::copy(&f, tmp.path().join(f.file_name().unwrap())).unwrap();
    }
    let arc = tmp.path().join("set.part1.rar");
    let mut rec = Recorder::default();
    extract(&arc, None, true, true, &mut rec);
    assert_eq!(rec.types.last().unwrap(), "extracted", "{:?}", rec.last);
    assert!(tmp.path().join("game/a.pak").exists());
    // The file list asks with the archive not kept unless Settings says so.
    let mut kept = Recorder::default();
    extract(&arc, Some(&tmp.path().join("x")), false, false, &mut kept);
    let last = kept.last.unwrap();
    assert_eq!((last["type"].as_str(), last["keep"].as_bool()), (Some("extracted"), Some(true)), "{last}");
    assert!(arc.exists() && tmp.path().join("x/game/a.pak").exists());
}

#[test]
fn cancel_pauses_and_keeps_the_archive() {
    let tmp = tempfile::tempdir().unwrap();
    let arc = fixture("rar5-solid", "set.part1.rar");
    let json = serde_json::json!({ "type": "extract", "archive": arc, "output": tmp.path().join("out"), "keepFree": 0, "keepArchive": true, "password": null });
    let request = bridge::parse_request(&json.to_string()).unwrap();
    let (_, state) = bridge::task_new();
    state.counters.stop.store(true, Ordering::Relaxed);
    let mut rec = Recorder::default();
    bridge::task_run(&request, &state, &mut rec);
    assert_eq!(rec.types.last().unwrap(), "paused", "{:?}", rec.last);
    assert_eq!(rec.saves, [serde_json::json!(false)]);
    assert!(arc.exists());
}

#[test]
fn a_file_left_out_of_an_extract_is_named() {
    let tmp = tempfile::tempdir().unwrap();
    let mut rec = Recorder::default();
    extract(&fixture("rar5-through", "set.rar"), Some(&tmp.path().join("out")), true, false, &mut rec);
    let last = rec.last.unwrap();
    assert_eq!(last["type"], "failed", "{last}");
    assert!(last["message"].as_str().unwrap().contains("a/b was left out"), "{last}");
}

#[test]
fn a_password_for_the_data_alone_is_asked_for_and_checked_first() {
    let tmp = tempfile::tempdir().unwrap();
    let arc = fixture("rar5-pw", "set.part1.rar");
    let path = arc.to_str().unwrap();
    for (typed, kind) in [(None, "password_needed"), (Some("nope".to_string()), "wrong_password")] {
        let e = bridge::open(path, typed, 0).err().unwrap();
        assert!(bridge::error(&e).contains(kind), "{}", bridge::error(&e));
    }
    assert!(bridge::open(path, Some("secret".into()), 0).unwrap().encrypted);
    let mut rec = Recorder { passwords: vec!["nope".into(), "secret".into()], ..Default::default() };
    extract(&arc, Some(&tmp.path().join("out")), true, false, &mut rec);
    assert_eq!(rec.asked, [false, true]);
    assert_eq!(rec.types, ["checking", "unlocked", "working", "extracted"], "{:?}", rec.last);
}

fn test(archive: &Path, stop: bool, rec: &mut Recorder) {
    let request = bridge::parse_request(&serde_json::json!({ "type": "test", "archive": archive, "password": null }).to_string()).unwrap();
    let (_, state) = bridge::task_new();
    state.counters.stop.store(stop, Ordering::Relaxed);
    bridge::task_run(&request, &state, rec);
    if rec.types.last().is_some_and(|t| t == "tested") {
        assert_eq!(state.counters.done.load(Ordering::Relaxed), state.counters.total.load(Ordering::Relaxed));
    }
}

#[test]
fn a_test_reads_every_file_and_finds_damage() {
    let tmp = tempfile::tempdir().unwrap();
    for (set, file) in [("rar5-solid", "set.part1.rar"), ("rar5-solid-one", "set.rar"), ("rar5-solid-pw", "set.part1.rar"), ("rar5-hardlink", "set.rar"), ("rar5-pw", "set.part2.rar")] {
        let mut rec = Recorder { passwords: vec!["secret".into()], ..Default::default() };
        test(&fixture(set, file), false, &mut rec);
        assert_eq!(rec.types.last().unwrap(), "tested", "{set}: {:?}", rec.last);
    }
    let mut stopped = Recorder::default();
    test(&fixture("rar5-solid", "set.part1.rar"), true, &mut stopped);
    assert_eq!(stopped.types, ["checking", "verifying", "paused"]);
    let mut bytes = std::fs::read(fixture("rar5-solid-one", "set.rar")).unwrap();
    let middle = bytes.len() / 2;
    bytes[middle] ^= 0xff;
    let bad = tmp.path().join("bad.rar");
    std::fs::write(&bad, bytes).unwrap();
    let mut rec = Recorder::default();
    test(&bad, false, &mut rec);
    let last = rec.last.unwrap();
    assert_eq!(last["type"], "failed", "{last}");
}
