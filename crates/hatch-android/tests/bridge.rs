// The bridge as the app drives it, checked byte for byte.

use std::io::Write;
use std::path::{Path, PathBuf};

use hatch_android::bridge::{self, Listener};
use serde_json::{Value, json};

fn make_zip(dir: &Path, name: &str, password: Option<&str>) -> (PathBuf, Vec<(String, Vec<u8>)>) {
    let path = dir.join(name);
    let mut w = zip::ZipWriter::new(std::fs::File::create(&path).unwrap());
    let mut opts = zip::write::SimpleFileOptions::default();
    if let Some(p) = password {
        opts = opts.with_aes_encryption(zip::AesMode::Aes256, p);
    }
    let mut files = Vec::new();
    w.add_directory("game/", zip::write::SimpleFileOptions::default())
        .unwrap();
    w.add_directory("game/levels/", zip::write::SimpleFileOptions::default())
        .unwrap();
    for i in 0..12u8 {
        let name = if i % 3 == 0 {
            format!("game/levels/level{i}.dat")
        } else {
            format!("game/file{i}.bin")
        };
        let data: Vec<u8> = (0..(20_000 + usize::from(i) * 777))
            .map(|n| (n as u8) ^ i)
            .collect();
        w.start_file(&name, opts).unwrap();
        w.write_all(&data).unwrap();
        files.push((name, data));
    }
    w.finish().unwrap();
    (path, files)
}

fn parse(reply: &str) -> Value {
    serde_json::from_str(reply).unwrap()
}

fn ok(reply: String) -> Value {
    let v = parse(&reply);
    assert!(v.get("error").is_none(), "unexpected error: {reply}");
    v["ok"].clone()
}

fn error_kind(reply: String) -> String {
    let v = parse(&reply);
    v["error"]["kind"].as_str().unwrap_or("").to_string()
}

#[derive(Default)]
struct Recorder {
    updates: Vec<Value>,
    passwords: Vec<String>,
    asked: Vec<bool>,
    replace: Option<String>,
    questions: Vec<Value>,
}

impl Listener for Recorder {
    fn update(&mut self, json: &str) {
        self.updates.push(serde_json::from_str(json).unwrap());
    }
    fn ask_password(&mut self, wrong: bool) -> Option<String> {
        self.asked.push(wrong);
        if self.passwords.is_empty() {
            None
        } else {
            Some(self.passwords.remove(0))
        }
    }
    fn confirm_replace(&mut self, question: &str) -> Option<String> {
        self.questions.push(serde_json::from_str(question).unwrap());
        self.replace.clone()
    }
}

impl Recorder {
    fn types(&self) -> Vec<String> {
        self.updates
            .iter()
            .map(|u| u["type"].as_str().unwrap().to_string())
            .collect()
    }
}

fn run(request: &str, listener: &mut Recorder) -> i64 {
    // Android keeps no records until the app names a folder, as the app does.
    bridge::init(&std::env::temp_dir().join("hatch-bridge-test-state").to_string_lossy());
    let request = bridge::parse_request(request).unwrap();
    let (id, state) = bridge::task_new();
    bridge::task_run(&request, &state, listener);
    id
}

fn extract_request(archive: &Path, output: &Path, keep: bool, password: Option<&str>) -> String {
    serde_json::json!({
        "type": "extract",
        "archive": archive,
        "output": output,
        "keepFree": 0,
        "keepArchive": keep,
        "password": password,
    })
    .to_string()
}

fn assert_extracted(out: &Path, files: &[(String, Vec<u8>)]) {
    for (name, data) in files {
        let got = std::fs::read(out.join(name)).unwrap_or_else(|e| panic!("{name}: {e}"));
        assert!(got == *data, "{name} differs");
    }
}

#[test]
fn opens_lists_plans_and_extracts_in_place() {
    let dir = tempfile::tempdir().unwrap();
    let (archive, files) = make_zip(dir.path(), "game.zip", None);
    let info = bridge::init("");
    assert!(!info.version.is_empty());

    let located = ok(bridge::reply(bridge::locate(archive.to_str().unwrap())));
    assert_eq!(located["hasProgress"], false);
    assert_eq!(
        Path::new(located["defaultOutput"].as_str().unwrap()),
        dir.path().join("game")
    );

    let reads = bridge::reads_new();
    let opened = ok(bridge::reply(bridge::open(
        archive.to_str().unwrap(),
        None,
        reads,
    )));
    bridge::reads_free(reads);
    assert_eq!(opened["state"], "fresh");
    assert_eq!(opened["format"], "zip");
    assert_eq!(opened["encrypted"], false);
    assert_eq!(opened["singleRoot"], true);
    assert_eq!(opened["fileCount"], 12);
    // One folder at the top: "Extract here" goes next to the archive.
    assert_eq!(
        Path::new(opened["hereOutput"].as_str().unwrap()),
        dir.path()
    );
    let handle = opened["handle"].as_i64().unwrap();

    let top = ok(bridge::reply(bridge::list(handle, "")));
    assert_eq!(top.as_array().unwrap().len(), 1);
    assert_eq!(top[0]["name"], "game");
    assert_eq!(top[0]["dir"], true);
    assert_eq!(top[0]["files"], 12);
    let game = ok(bridge::reply(bridge::list(handle, "game")));
    // Folders first.
    assert_eq!(game[0]["name"], "levels");
    assert_eq!(game[0]["path"], "game/levels");
    let levels = ok(bridge::reply(bridge::list(handle, "game/levels/")));
    assert_eq!(levels.as_array().unwrap().len(), 4);
    assert_eq!(
        error_kind(bridge::reply(bridge::list(handle, "nope"))),
        "failed"
    );
    let found = ok(bridge::reply(bridge::search(handle, "LEVEL3", 10)));
    assert_eq!(found[0]["path"], "game/levels/level3.dat");

    let out = dir.path().join("out");
    let plan = ok(bridge::reply(bridge::plan(
        handle,
        out.to_str().unwrap(),
        false,
        0,
    )));
    assert_eq!(plan["fits"], true);
    assert_eq!(plan["either"], true);
    assert_eq!(plan["existingCount"], 0);
    bridge::close(handle);
    assert_eq!(
        error_kind(bridge::reply(bridge::list(handle, ""))),
        "failed"
    );

    let mut rec = Recorder::default();
    let id = run(&extract_request(&archive, &out, false, None), &mut rec);
    assert_eq!(
        rec.types(),
        ["checking", "planned", "working", "extracted"],
        "{:?}",
        rec.updates
    );
    assert_extracted(&out, &files);
    assert!(!archive.exists(), "the archive is used up");
    let p = bridge::task_progress(id);
    assert_eq!(p[0], p[1], "every byte counted");
    assert_eq!(p[5], 0, "no longer running");
    assert_eq!(p[8], 8, "the last step was finishing");
    bridge::task_free(id);
    assert_eq!(bridge::task_progress(id), [0; 9]);
}

#[test]
fn passwords_are_asked_for_and_wrong_ones_refused() {
    let dir = tempfile::tempdir().unwrap();
    let (archive, files) = make_zip(dir.path(), "secret.zip", Some("hunter2"));
    let path = archive.to_str().unwrap();
    assert_eq!(
        error_kind(bridge::reply(bridge::open(path, None, 0))),
        "password_needed"
    );
    assert_eq!(
        error_kind(bridge::reply(bridge::open(path, Some("nope".into()), 0))),
        "wrong_password"
    );
    let opened = ok(bridge::reply(bridge::open(path, Some("hunter2".into()), 0)));
    assert_eq!(opened["encrypted"], true);
    assert_eq!(opened["password"], "hunter2");
    bridge::close(opened["handle"].as_i64().unwrap());

    // A wrong password in the request: asked again, then right.
    let out = dir.path().join("out");
    let mut rec = Recorder {
        passwords: vec!["still wrong".into(), "hunter2".into()],
        ..Default::default()
    };
    run(
        &extract_request(&archive, &out, true, Some("bad")),
        &mut rec,
    );
    assert_eq!(rec.asked, [true, true]);
    assert!(rec.types().contains(&"unlocked".to_string()));
    assert_eq!(rec.types().last().unwrap(), "extracted");
    assert_extracted(&out, &files);
    assert!(archive.exists(), "kept as asked");

    // Giving up changes nothing.
    let mut rec = Recorder::default();
    run(
        &extract_request(&archive, &dir.path().join("out2"), false, None),
        &mut rec,
    );
    assert_eq!(rec.types().last().unwrap(), "failed");
    assert_eq!(rec.updates.last().unwrap()["resumable"], false);
    assert!(!dir.path().join("out2").exists());
}

#[test]
fn files_in_the_way_are_asked_about_and_kept_when_chosen() {
    let dir = tempfile::tempdir().unwrap();
    let (archive, files) = make_zip(dir.path(), "game.zip", None);
    let out = dir.path().join("out");
    std::fs::create_dir_all(out.join("game")).unwrap();
    std::fs::write(out.join("game/file1.bin"), b"mine").unwrap();

    let opened = ok(bridge::reply(bridge::open(
        archive.to_str().unwrap(),
        None,
        0,
    )));
    let handle = opened["handle"].as_i64().unwrap();
    let plan = ok(bridge::reply(bridge::plan(
        handle,
        out.to_str().unwrap(),
        true,
        0,
    )));
    assert_eq!(plan["existingCount"], 1);
    bridge::close(handle);

    // Cancelling the question leaves everything as it was.
    let mut rec = Recorder::default();
    run(&extract_request(&archive, &out, true, None), &mut rec);
    assert_eq!(rec.questions.len(), 1);
    assert_eq!(rec.questions[0]["removesArchive"], false);
    assert_eq!(rec.types().last().unwrap(), "failed");
    assert_eq!(std::fs::read(out.join("game/file1.bin")).unwrap(), b"mine");

    // Keeping it: the person's file stays, the rest is extracted.
    let mut rec = Recorder {
        replace: Some(r#"{"keep":["game/file1.bin"]}"#.into()),
        ..Default::default()
    };
    run(&extract_request(&archive, &out, true, None), &mut rec);
    assert_eq!(
        rec.types().last().unwrap(),
        "extracted",
        "{:?}",
        rec.updates
    );
    assert_eq!(std::fs::read(out.join("game/file1.bin")).unwrap(), b"mine");
    let rest: Vec<_> = files
        .into_iter()
        .filter(|(n, _)| n != "game/file1.bin")
        .collect();
    assert_extracted(&out, &rest);
}

#[test]
fn a_stopped_run_resumes_from_its_journal() {
    let dir = tempfile::tempdir().unwrap();
    let (archive, files) = make_zip(dir.path(), "game.zip", None);
    let out = dir.path().join("out");
    let request = bridge::parse_request(&extract_request(&archive, &out, false, None)).unwrap();
    let (id, state) = bridge::task_new();
    bridge::task_stop(id);
    let mut rec = Recorder::default();
    bridge::task_run(&request, &state, &mut rec);
    assert_eq!(rec.types().last().unwrap(), "paused", "{:?}", rec.updates);
    bridge::task_free(id);

    let progress = ok(bridge::reply(bridge::progress_of(
        archive.to_str().unwrap(),
    )));
    assert_eq!(Path::new(progress["output"].as_str().unwrap()), out);
    assert_eq!(progress["keep"], false);
    // Stopped before its first save; a journal cut back further has progress.
    assert_eq!(progress["saved"], false);
    let journal = dir.path().join("game.zip.hatchzip");
    let before = std::fs::read(&journal).unwrap();
    let mut cut: Value = serde_json::from_slice(&before).unwrap();
    cut["committed_len"] = (cut["committed_len"].as_u64().unwrap() - 1).into();
    std::fs::write(&journal, cut.to_string()).unwrap();
    let progress = ok(bridge::reply(bridge::progress_of(
        archive.to_str().unwrap(),
    )));
    assert_eq!(progress["saved"], true);
    std::fs::write(&journal, before).unwrap();
    let opened = ok(bridge::reply(bridge::open(
        archive.to_str().unwrap(),
        None,
        0,
    )));
    assert_eq!(opened["state"], "resume");
    assert_eq!(Path::new(opened["output"].as_str().unwrap()), out);
    let plan = ok(bridge::reply(bridge::plan(
        opened["handle"].as_i64().unwrap(),
        out.to_str().unwrap(),
        false,
        0,
    )));
    assert_eq!(plan["either"], false);
    bridge::close(opened["handle"].as_i64().unwrap());

    // The app resumes with no output: the journal says where.
    let resume = serde_json::json!({
        "type": "extract", "archive": archive, "output": null, "keepFree": 0,
    })
    .to_string();
    let mut rec = Recorder::default();
    run(&resume, &mut rec);
    assert_eq!(
        rec.types().last().unwrap(),
        "extracted",
        "{:?}",
        rec.updates
    );
    assert_extracted(&out, &files);
    assert!(!archive.exists());
    assert_eq!(
        ok(bridge::reply(bridge::progress_of(
            archive.to_str().unwrap()
        ))),
        Value::Null
    );
}

#[test]
fn a_paused_run_can_be_restored_and_tested() {
    let dir = tempfile::tempdir().unwrap();
    let (archive, _) = make_zip(dir.path(), "game.zip", None);
    let mut rec = Recorder::default();
    run(
        &serde_json::json!({"type": "test", "archive": archive, "password": null}).to_string(),
        &mut rec,
    );
    assert_eq!(rec.types(), ["checking", "verifying", "tested"]);
    assert_eq!(rec.updates[2]["entries"], 14);

    let out = dir.path().join("out");
    let request = bridge::parse_request(&extract_request(&archive, &out, false, None)).unwrap();
    let (id, state) = bridge::task_new();
    bridge::task_stop(id);
    bridge::task_run(&request, &state, &mut Recorder::default());
    let mut rec = Recorder::default();
    run(
        &serde_json::json!({"type": "restore", "archive": archive}).to_string(),
        &mut rec,
    );
    assert_eq!(rec.types().last().unwrap(), "restored", "{:?}", rec.updates);
    assert_eq!(
        ok(bridge::reply(bridge::progress_of(
            archive.to_str().unwrap()
        ))),
        Value::Null
    );
}

#[test]
fn bad_requests_and_stale_ids_are_errors_not_crashes() {
    assert!(bridge::parse_request("{}").is_err());
    assert!(bridge::parse_request(r#"{"type":"explode"}"#).is_err());
    assert_eq!(bridge::reads_get(-5), [0, 0]);
    bridge::task_stop(-5);
    bridge::task_free(-5);
    bridge::close(-5);
    assert_eq!(
        error_kind(bridge::reply(bridge::plan(-5, "/tmp", false, 0))),
        "failed"
    );
    assert_eq!(
        error_kind(bridge::reply(bridge::open("/no/such/archive.zip", None, 0))),
        "failed"
    );
    assert!(bridge::replace_answer("not json").is_none());
}

#[test]
fn errors_carry_a_code_the_app_can_say_in_its_language() {
    let dir = tempfile::tempdir().unwrap();
    let (archive, _) = make_zip(dir.path(), "cut.zip", None);
    let bytes = std::fs::read(&archive).unwrap();
    std::fs::write(&archive, &bytes[..bytes.len() / 2]).unwrap();
    let reply = parse(&bridge::reply(bridge::open(archive.to_str().unwrap(), None, 0)));
    assert_eq!(reply["error"]["detail"]["code"], "cutShort", "{reply}");
    let (locked, _) = make_zip(dir.path(), "locked.zip", Some("pw"));
    let reply = parse(&bridge::reply(bridge::open(locked.to_str().unwrap(), None, 0)));
    assert_eq!(reply["error"]["detail"]["code"], "passwordNeeded", "{reply}");
    use hatch_android::bridge::detail_json;
    use hatchzip_driver::Detail;
    assert_eq!(
        detail_json(Some(&Detail::MissingPart("game.7z.003".into()))),
        serde_json::json!({ "code": "missingPart", "name": "game.7z.003" })
    );
    assert_eq!(
        detail_json(Some(&Detail::NoSpace(Some(5)))),
        serde_json::json!({ "code": "noSpace", "more": 5 })
    );
    assert_eq!(
        detail_json(Some(&Detail::CutShort)),
        serde_json::json!({ "code": "cutShort" })
    );
    assert_eq!(detail_json(None), Value::Null);
}

#[test]
fn a_split_set_without_its_middle_part_names_the_part() {
    let dir = tempfile::tempdir().unwrap();
    let src = dir.path().join("game");
    std::fs::create_dir(&src).unwrap();
    for i in 0..4u8 {
        let data: Vec<u8> = (0..300_000usize).map(|n| ((n * 31) as u8) ^ i).collect();
        std::fs::write(src.join(format!("f{i}.bin")), data).unwrap();
    }
    let out = dir.path().join("game.7z");
    let req = serde_json::json!({
        "sources": [src.to_str().unwrap()],
        "output": out.to_str().unwrap(),
        "format": "7z",
        "level": 0,
        "split": 200_000,
    });
    let id = hatch_android::compress::op_new();
    hatch_android::compress::compress_run(&req.to_string(), id).unwrap();
    hatch_android::compress::op_free(id);
    let first = dir.path().join("game.7z.001");
    assert!(dir.path().join("game.7z.004").exists(), "the set is too short to test");
    std::fs::remove_file(dir.path().join("game.7z.002")).unwrap();
    let reply = parse(&bridge::reply(bridge::open(first.to_str().unwrap(), None, 0)));
    assert_eq!(reply["error"]["detail"]["code"], "missingPart", "{reply}");
    assert_eq!(reply["error"]["detail"]["name"], "game.7z.002", "{reply}");
}

#[test]
fn a_cut_off_zip_gives_back_its_complete_files() {
    let dir = tempfile::tempdir().unwrap();
    let (archive, files) = make_zip(dir.path(), "cut.zip", None);
    let bytes = std::fs::read(&archive).unwrap();
    std::fs::write(&archive, &bytes[..bytes.len() * 2 / 3]).unwrap();
    let before = std::fs::read(&archive).unwrap();
    // Opening it says cut short, which offers recovery in the app.
    let failed: serde_json::Value =
        serde_json::from_str(&bridge::reply(bridge::open(archive.to_str().unwrap(), None, 0)))
            .unwrap();
    assert_eq!(failed["error"]["detail"]["code"], "cutShort", "{failed}");
    let out = dir.path().join("rescued");
    let salvage = |id| {
        ok(bridge::reply(bridge::salvage_zip(
            archive.to_str().unwrap(),
            out.to_str().unwrap(),
            id,
        )))
    };
    // Stopped before the start: nothing comes out.
    let id = hatch_android::compress::op_new();
    hatch_android::compress::op_stop(id);
    assert_eq!(salvage(id)["files"], 0);
    hatch_android::compress::op_free(id);
    let id = hatch_android::compress::op_new();
    let got = salvage(id);
    hatch_android::compress::op_free(id);
    assert_eq!(got["indexReached"], false);
    let n = got["files"].as_u64().unwrap() as usize;
    assert!(n > 0 && n < files.len(), "{got}");
    assert!(!got["lost"].as_array().unwrap().is_empty(), "{got}");
    // Every file that came out is whole; the archive is untouched.
    for (name, data) in &files {
        if let Ok(read) = std::fs::read(out.join(name)) {
            assert_eq!(&read, data, "{name}");
        }
    }
    assert_eq!(std::fs::read(&archive).unwrap(), before);
}

#[test]
fn a_tar_before_another_archive_names_why_it_is_kept() {
    let dir = tempfile::tempdir().unwrap();
    let mut made = Vec::new();
    for name in ["a.txt", "b.txt"] {
        let mut header = tar::Header::new_ustar();
        header.set_size(5);
        header.set_mode(0o644);
        let mut one = tar::Builder::new(Vec::new());
        one.append_data(&mut header, name, &b"hello"[..]).unwrap();
        made.extend(one.into_inner().unwrap());
    }
    let archive = dir.path().join("two.tar");
    std::fs::write(&archive, made).unwrap();
    let info = ok(bridge::reply(bridge::open(archive.to_str().unwrap(), None, 0)));
    assert!(info["inPlaceRefusal"].is_string(), "{info}");
    assert_eq!(info["inPlaceCause"], "tar", "{info}");
}

#[test]
fn a_disk_image_lists_and_is_always_kept() {
    let dir = tempfile::tempdir().unwrap();
    let image = dir.path().join("multi.dmg");
    let made = concat!(env!("CARGO_MANIFEST_DIR"), "/../cli/tests/fixtures/dmg/multi.dmg");
    std::fs::copy(made, &image).unwrap();
    let info = ok(bridge::reply(bridge::open(image.to_str().unwrap(), None, 0)));
    assert_eq!(info["format"], "dmg", "{info}");
    assert_eq!(info["inPlaceCause"], "disk", "{info}");
    assert!(info["fileCount"].as_u64().unwrap() > 0, "{info}");
}

#[test]
fn an_archive_inside_an_archive_is_listed_without_extracting() {
    let dir = tempfile::tempdir().unwrap();
    let (inner, files) = make_zip(dir.path(), "inner.zip", None);
    let outer = dir.path().join("outer.zip");
    let mut w = zip::ZipWriter::new(std::fs::File::create(&outer).unwrap());
    let plain = zip::write::SimpleFileOptions::default();
    for (name, data) in [("mods/inner.zip", std::fs::read(&inner).unwrap()), ("readme.txt", b"hello".to_vec())] {
        w.start_file(name, plain).unwrap();
        std::io::Write::write_all(&mut w, &data).unwrap();
    }
    w.finish().unwrap();
    let info = ok(bridge::reply(bridge::open(outer.to_str().unwrap(), None, 0)));
    let handle = info["handle"].as_i64().unwrap();
    let inside = ok(bridge::reply(bridge::look_inside(handle, "mods/inner.zip")));
    let found: Vec<_> = inside["items"].as_array().unwrap().iter().filter(|i| i["dir"] == false).collect();
    assert_eq!(found.len(), files.len(), "{inside}");
    assert!(inside["skipped"].is_null(), "{inside}");
    bridge::close(handle);
    assert_eq!(std::fs::read_dir(dir.path()).unwrap().count(), 2);
}

#[test]
fn a_zip_loses_gains_and_renames_entries_and_a_refusal_changes_nothing() {
    use std::io::{Read, Write};
    let dir = tempfile::tempdir().unwrap();
    let zip = dir.path().join("a.zip");
    let mut w = zip::ZipWriter::new(std::fs::File::create(&zip).unwrap());
    for name in ["d/a.txt", "d/b.txt", "d2/c.txt", "old.txt"] {
        w.start_file(name, zip::write::SimpleFileOptions::default()).unwrap();
        w.write_all(name.as_bytes()).unwrap();
    }
    w.finish().unwrap();
    let new = dir.path().join("new");
    std::fs::create_dir_all(new.join("sub")).unwrap();
    std::fs::write(new.join("sub/x.txt"), b"added").unwrap();
    let edit = |json: serde_json::Value| bridge::reply(bridge::edit_zip(zip.to_str().unwrap(), None, &json.to_string(), 0));
    let names = || {
        let mut z = zip::ZipArchive::new(std::fs::File::open(&zip).unwrap()).unwrap();
        let mut found: Vec<_> = (0..z.len())
            .map(|i| {
                let mut f = z.by_index(i).unwrap();
                let mut text = String::new();
                f.read_to_string(&mut text).unwrap();
                (f.name().unwrap().to_string(), text)
            })
            .collect();
        found.sort();
        found
    };
    let pair = |a: &str, b: &str| (a.to_string(), b.to_string());
    ok(edit(json!({"remove": ["d/a.txt", "old.txt"], "add": [new.to_str().unwrap()], "into": "d2"})));
    assert_eq!(names(), [pair("d/b.txt", "d/b.txt"), pair("d2/c.txt", "d2/c.txt"), pair("d2/new/sub/x.txt", "added")]);
    ok(edit(json!({"rename": ["d2", "moved"]})));
    assert_eq!(names(), [pair("d/b.txt", "d/b.txt"), pair("moved/c.txt", "d2/c.txt"), pair("moved/new/sub/x.txt", "added")]);
    let before = std::fs::read(&zip).unwrap();
    for bad in [json!({"remove": ["nope"]}), json!({"rename": ["d/b.txt", "moved/c.txt"]})] {
        let reply: serde_json::Value = serde_json::from_str(&edit(bad)).unwrap();
        assert!(reply.get("error").is_some(), "{reply}");
        assert_eq!(std::fs::read(&zip).unwrap(), before);
    }
    assert_eq!(std::fs::read_dir(dir.path()).unwrap().count(), 2);
}

fn crc32(data: &[u8]) -> u32 {
    let mut c = !0u32;
    for b in data {
        c ^= *b as u32;
        for _ in 0..8 {
            c = if c & 1 == 1 { (c >> 1) ^ 0xEDB8_8320 } else { c >> 1 };
        }
    }
    !c
}

// One stored entry whose name is raw bytes, without the UTF-8 flag.
fn legacy_zip(path: &Path, name: &[u8], data: &[u8]) {
    let crc = crc32(data);
    let mut fixed = Vec::new();
    for v in [20u16, 0, 0, 0, 0x21] {
        fixed.extend_from_slice(&v.to_le_bytes());
    }
    fixed.extend_from_slice(&crc.to_le_bytes());
    fixed.extend_from_slice(&(data.len() as u32).to_le_bytes());
    fixed.extend_from_slice(&(data.len() as u32).to_le_bytes());
    fixed.extend_from_slice(&(name.len() as u16).to_le_bytes());
    fixed.extend_from_slice(&0u16.to_le_bytes());
    let mut out = b"PK\x03\x04".to_vec();
    out.extend_from_slice(&fixed);
    out.extend_from_slice(name);
    out.extend_from_slice(data);
    let central_at = out.len() as u32;
    out.extend_from_slice(b"PK\x01\x02");
    out.extend_from_slice(&20u16.to_le_bytes());
    out.extend_from_slice(&fixed);
    for v in [0u16, 0, 0] {
        out.extend_from_slice(&v.to_le_bytes());
    }
    out.extend_from_slice(&0u32.to_le_bytes());
    out.extend_from_slice(&0u32.to_le_bytes());
    out.extend_from_slice(name);
    let central_len = out.len() as u32 - central_at;
    out.extend_from_slice(b"PK\x05\x06");
    for v in [0u16, 0, 1, 1] {
        out.extend_from_slice(&v.to_le_bytes());
    }
    out.extend_from_slice(&central_len.to_le_bytes());
    out.extend_from_slice(&central_at.to_le_bytes());
    out.extend_from_slice(&0u16.to_le_bytes());
    std::fs::write(path, out).unwrap();
}

#[test]
fn names_can_be_read_in_the_encoding_picked() {
    let dir = tempfile::tempdir().unwrap();
    let archive = dir.path().join("a.zip");
    // "あ" in Shift-JIS; read as CP437 by default.
    legacy_zip(&archive, b"\x82\xa0.txt", b"short");
    let path = archive.to_str().unwrap();

    let guessed = ok(bridge::reply(bridge::open(path, None, 0)));
    assert!(guessed["nameEncoding"].is_string(), "{guessed}");
    let picked = ok(bridge::reply(bridge::open_named(path, None, Some("cp932"), 0)));
    assert_eq!(picked["nameEncoding"], "cp932");
    let listed = ok(bridge::reply(bridge::list(picked["handle"].as_i64().unwrap(), "")));
    assert_eq!(listed[0]["name"], "あ.txt", "{listed}");
    assert!(bridge::reply(bridge::open_named(path, None, Some("nope"), 0)).contains("error"));

    let out = dir.path().join("out");
    let mut request: Value = parse(&extract_request(&archive, &out, true, None));
    request["nameEncoding"] = "cp932".into();
    let mut r = Recorder::default();
    run(&request.to_string(), &mut r);
    assert_eq!(r.types().last().map(String::as_str), Some("extracted"), "{:?}", r.updates);
    assert_eq!(std::fs::read(out.join("あ.txt")).unwrap(), b"short");
}

fn held_request(kind: &str, link: &str, file: &Path, out: &Path, password: Option<&str>) -> String {
    held_request_as(kind, link, file, out, password, false)
}

fn held_request_as(kind: &str, link: &str, file: &Path, out: &Path, password: Option<&str>, rw: bool) -> String {
    use std::os::fd::IntoRawFd;
    let fd = std::fs::OpenOptions::new().read(true).write(rw).open(file).unwrap().into_raw_fd();
    serde_json::json!({
        "type": kind,
        "archive": link,
        "output": out,
        "keepFree": 0,
        "keepArchive": !rw,
        "password": password,
        "heldFd": fd,
        "heldName": "game.zip",
    })
    .to_string()
}

fn run_held(request: &str, stop: bool, listener: &mut Recorder) {
    bridge::init(&std::env::temp_dir().join("hatch-bridge-test-state").to_string_lossy());
    let request = bridge::parse_request(request).unwrap();
    let (_, state) = bridge::task_new();
    state.counters.stop.store(stop, std::sync::atomic::Ordering::Relaxed);
    bridge::task_run(&request, &state, listener);
}

#[test]
fn an_archive_handed_over_open_pauses_resumes_and_restores() {
    let dir = tempfile::tempdir().unwrap();
    let (archive, files) = make_zip(dir.path(), "game.zip", Some("hunter2"));
    let before = std::fs::read(&archive).unwrap();
    let link = format!("content://test/{}", dir.path().display());
    let out = dir.path().join("out");

    // Paused before the first batch: progress kept in the app's own folder.
    let mut r = Recorder::default();
    r.passwords.push("hunter2".into());
    run_held(&held_request("extract", &link, &archive, &out, None), true, &mut r);
    assert_eq!(r.types().last().map(String::as_str), Some("paused"), "{:?}", r.updates);
    let saved = ok(bridge::reply(bridge::progress_of(&link)));
    assert_eq!(saved["keep"], true, "{saved}");

    // Another file under the same link is refused, and nothing changes.
    let other = dir.path().join("other.zip");
    std::fs::write(&other, b"PK\x05\x06not the same archive at all").unwrap();
    let mut r = Recorder::default();
    run_held(&held_request("extract", &link, &other, &out, Some("hunter2")), false, &mut r);
    assert_eq!(r.types().last().map(String::as_str), Some("failed"), "{:?}", r.updates);
    assert!(bridge::progress_of(&link).unwrap().is_object());

    // The same file, opened again, continues and finishes.
    let mut r = Recorder::default();
    run_held(&held_request("extract", &link, &archive, &out, Some("hunter2")), false, &mut r);
    assert_eq!(r.types().last().map(String::as_str), Some("extracted"), "{:?}", r.updates);
    assert_extracted(&out, &files);
    assert!(bridge::progress_of(&link).unwrap().is_null());
    assert_eq!(std::fs::read(&archive).unwrap(), before);

    // A paused run can be given up: its progress goes, the files stay.
    let out2 = dir.path().join("out2");
    let mut r = Recorder::default();
    run_held(&held_request("extract", &link, &archive, &out2, Some("hunter2")), true, &mut r);
    assert!(bridge::progress_of(&link).unwrap().is_object());
    let mut r = Recorder::default();
    run_held(&held_request("restore", &link, &archive, &out2, None), false, &mut r);
    assert_eq!(r.types().last().map(String::as_str), Some("restored"), "{:?}", r.updates);
    assert!(bridge::progress_of(&link).unwrap().is_null());
    assert_eq!(std::fs::read(&archive).unwrap(), before);
}

#[test]
fn a_paused_archive_shared_again_under_a_new_link_continues() {
    let dir = tempfile::tempdir().unwrap();
    let (archive, files) = make_zip(dir.path(), "game.zip", None);
    let first = format!("content://test/first{}", dir.path().display());
    let again = format!("content://test/again{}", dir.path().display());
    let out = dir.path().join("out");

    let mut r = Recorder::default();
    run_held(&held_request("extract", &first, &archive, &out, None), true, &mut r);
    assert_eq!(r.types().last().map(String::as_str), Some("paused"), "{:?}", r.updates);

    // A copy is another file, so it starts its own run and leaves the paused one.
    let copy = dir.path().join("copy.zip");
    std::fs::copy(&archive, &copy).unwrap();
    let mut r = Recorder::default();
    run_held(&held_request("extract", &again, &copy, &dir.path().join("out2"), None), true, &mut r);
    assert!(bridge::progress_of(&first).unwrap().is_object());
    let mut r = Recorder::default();
    run_held(&held_request("restore", &again, &copy, &dir.path().join("out2"), None), false, &mut r);

    // The same file under a new link continues the paused run and finishes it.
    let mut r = Recorder::default();
    run_held(&held_request("extract", &again, &archive, &out, None), false, &mut r);
    assert_eq!(r.types().last().map(String::as_str), Some("extracted"), "{:?}", r.updates);
    assert_extracted(&out, &files);
    assert!(bridge::progress_of(&first).unwrap().is_null());
}

#[test]
fn another_archive_with_a_paused_runs_file_number_starts_its_own() {
    use std::os::unix::fs::MetadataExt;
    let dir = tempfile::tempdir().unwrap();
    let (archive, _) = make_zip(dir.path(), "game.zip", None);
    let first = format!("content://test/old{}", dir.path().display());
    let mut r = Recorder::default();
    run_held(&held_request("extract", &first, &archive, &dir.path().join("out"), None), true, &mut r);
    assert_eq!(r.types().last().map(String::as_str), Some("paused"), "{:?}", r.updates);

    // Written over in place, as a new download can get a deleted file's number.
    let number = std::fs::metadata(&archive).unwrap().ino();
    let mut zip = zip::ZipWriter::new(std::fs::File::create(&archive).unwrap());
    zip.start_file("new.txt", zip::write::SimpleFileOptions::default()).unwrap();
    std::io::Write::write_all(&mut zip, &vec![b'n'; 5000]).unwrap();
    zip.finish().unwrap();
    assert_eq!(std::fs::metadata(&archive).unwrap().ino(), number);

    let new = format!("content://test/new{}", dir.path().display());
    let out = dir.path().join("out2");
    let mut r = Recorder::default();
    run_held(&held_request("extract", &new, &archive, &out, None), false, &mut r);
    assert_eq!(r.types().last().map(String::as_str), Some("extracted"), "{:?}", r.updates);
    assert_eq!(std::fs::read(out.join("new.txt")).unwrap().len(), 5000);
    assert!(bridge::progress_of(&first).unwrap().is_object());
}

fn one_file_stream(dir: &Path, format: &str, name: &str) -> (PathBuf, Vec<u8>) {
    let src = dir.join("game.img");
    let data: Vec<u8> = (0..3_000_000usize).map(|n| (n * 7 % 251) as u8).collect();
    std::fs::write(&src, &data).unwrap();
    let made = dir.join(format!("game.img.{format}"));
    let req = serde_json::json!({
        "sources": [src.to_str().unwrap()],
        "output": made.to_str().unwrap(),
        "format": format,
        "level": 1,
    });
    let id = hatch_android::compress::op_new();
    hatch_android::compress::compress_run(&req.to_string(), id).unwrap();
    hatch_android::compress::op_free(id);
    std::fs::remove_file(&src).unwrap();
    let archive = dir.join(name);
    std::fs::rename(&made, &archive).unwrap();
    (archive, data)
}

#[test]
fn one_compressed_file_extracts_in_place_and_resumes() {
    for format in ["xz", "zst", "gz", "bz2"] {
        let dir = tempfile::tempdir().unwrap();
        let (archive, data) = one_file_stream(dir.path(), format, &format!("game.img.{format}"));
        let before = std::fs::read(&archive).unwrap();
        let mut request = parse(&extract_request(&archive, dir.path(), false, None));
        request["keepFree"] = 0.into();
        // Paused before the first batch, then continued.
        bridge::init(&std::env::temp_dir().join("hatch-bridge-test-state").to_string_lossy());
        let parsed = bridge::parse_request(&request.to_string()).unwrap();
        let (_, state) = bridge::task_new();
        state.counters.stop.store(true, std::sync::atomic::Ordering::Relaxed);
        let mut r = Recorder::default();
        bridge::task_run(&parsed, &state, &mut r);
        assert_eq!(r.types().last().map(String::as_str), Some("paused"), "{format}: {:?}", r.updates);
        let mut r = Recorder::default();
        run(&request.to_string(), &mut r);
        assert_eq!(r.types().last().map(String::as_str), Some("extracted"), "{format}: {:?}", r.updates);
        assert!(std::fs::read(dir.path().join("game.img")).unwrap() == data, "{format}");
        // Used up in place, or kept whole when its one block can't shrink.
        assert!(std::fs::read(&archive).map_or(true, |now| now == before), "{format}");
    }
}

#[test]
fn a_compressed_file_with_an_odd_name_extracts_too() {
    let dir = tempfile::tempdir().unwrap();
    let (archive, data) = one_file_stream(dir.path(), "xz", "pack.wcp");
    let opened = ok(bridge::reply(bridge::open(archive.to_str().unwrap(), None, 0)));
    assert_eq!(opened["format"], "xz");
    let out = dir.path().join("out");
    let mut r = Recorder::default();
    run(&extract_request(&archive, &out, true, None), &mut r);
    assert_eq!(r.types().last().map(String::as_str), Some("extracted"), "{:?}", r.updates);
    let files: Vec<_> = std::fs::read_dir(&out).unwrap().map(|e| e.unwrap().path()).collect();
    assert_eq!(files.len(), 1, "{files:?}");
    println!("odd name came out as {:?}", files[0].file_name().unwrap());
    assert!(std::fs::read(&files[0]).unwrap() == data);
}

#[test]
fn a_writable_handed_over_archive_shrinks_and_is_emptied() {
    let dir = tempfile::tempdir().unwrap();
    let (archive, files) = make_zip(dir.path(), "game.zip", None);
    let link = format!("content://test/rw{}", dir.path().display());
    let out = dir.path().join("out");
    // Paused, continued through a new handle, finished: the file is left empty.
    let mut r = Recorder::default();
    run_held(&held_request_as("extract", &link, &archive, &out, None, true), true, &mut r);
    assert_eq!(r.types().last().map(String::as_str), Some("paused"), "{:?}", r.updates);
    let mut r = Recorder::default();
    run_held(&held_request_as("extract", &link, &archive, &out, None, true), false, &mut r);
    let last = r.updates.last().unwrap().clone();
    assert_eq!(last["type"], "extracted", "{:?}", r.updates);
    assert_extracted(&out, &files);
    // Termux's own storage keeps file numbers, so here it ran in place.
    assert_eq!(last["keep"], false, "{last}");
    assert_eq!(std::fs::metadata(&archive).unwrap().len(), 0);
    assert!(bridge::progress_of(&link).unwrap().is_null());
}

// Names that differ only in case are refused, or numbered when the app asks; only phones fold case.
#[cfg(target_os = "android")]
#[test]
fn case_twins_are_refused_or_kept_both() {
    let dir = tempfile::tempdir().unwrap();
    let archive = dir.path().join("twins.zip");
    let mut w = zip::ZipWriter::new(std::fs::File::create(&archive).unwrap());
    for (name, data) in [("d/a.txt", b"lower".as_slice()), ("d/A.TXT", b"upper")] {
        w.start_file(name, zip::write::SimpleFileOptions::default()).unwrap();
        w.write_all(data).unwrap();
    }
    w.finish().unwrap();
    let out = dir.path().join("out");
    let mut rec = Recorder::default();
    run(&extract_request(&archive, &out, true, None), &mut rec);
    let failed = rec.updates.last().unwrap();
    assert_eq!(failed["type"], "failed", "{failed}");
    assert_eq!(failed["detail"]["code"], "caseClash", "{failed}");
    assert!(archive.exists() && !out.join("d").exists());
    let mut request: Value = serde_json::from_str(&extract_request(&archive, &out, false, None)).unwrap();
    request["keepCaseTwins"] = true.into();
    let (request, twins) = bridge::parse_task(&request.to_string()).unwrap();
    assert!(twins);
    let (_, state) = bridge::task_new();
    let mut rec = Recorder::default();
    bridge::task_run_with(&request, true, &state, &mut rec);
    assert_eq!(rec.updates.last().unwrap()["type"], "extracted", "{:?}", rec.types());
    let mut names: Vec<_> = std::fs::read_dir(out.join("d"))
        .unwrap()
        .map(|e| e.unwrap().file_name().into_string().unwrap())
        .collect();
    names.sort();
    assert_eq!(names, ["A.TXT", "a (2).txt"]);
    assert_eq!(std::fs::read(out.join("d/a (2).txt")).unwrap(), b"lower");
    assert!(!archive.exists());
}

#[test]
fn a_renamed_archive_is_told_by_its_contents_and_opens() {
    let dir = tempfile::tempdir().unwrap();
    let (zip, _) = make_zip(dir.path(), "z.zip", None);
    let renamed_zip = dir.path().join("z.wcp");
    std::fs::rename(zip, &renamed_zip).unwrap();
    let tar = dir.path().join("t.wcp");
    let mut w = tar::Builder::new(std::fs::File::create(&tar).unwrap());
    let mut head = tar::Header::new_gnu();
    head.set_size(5);
    head.set_mode(0o644);
    head.set_cksum();
    w.append_data(&mut head, "bin/a.txt", &b"hello"[..]).unwrap();
    w.finish().unwrap();
    drop(w);
    let other = dir.path().join("plain.wcp");
    std::fs::write(&other, b"not an archive at all").unwrap();
    let holds = |p: &Path| hatch_android::compress::holds_archive(p.to_str().unwrap()).unwrap();
    assert!(holds(&renamed_zip) && holds(&tar));
    assert!(!holds(&other));
    let opened = ok(bridge::reply(bridge::open(tar.to_str().unwrap(), None, 0)));
    let handle = opened["handle"].as_i64().unwrap();
    assert_eq!(bridge::list(handle, "bin").unwrap()[0].name, "a.txt");
    bridge::close(handle);
}

#[test]
fn several_picked_items_come_out_together_and_the_archive_stays() {
    let dir = tempfile::tempdir().unwrap();
    let (zip, files) = make_zip(dir.path(), "pick.zip", None);
    // The same files as a solid stream, which is read front to back.
    let targz = dir.path().join("pick.tar.gz");
    let gz = flate2::write::GzEncoder::new(
        std::fs::File::create(&targz).unwrap(),
        flate2::Compression::fast(),
    );
    let mut w = tar::Builder::new(gz);
    for (name, data) in &files {
        let mut head = tar::Header::new_gnu();
        head.set_size(data.len() as u64);
        head.set_mode(0o644);
        head.set_cksum();
        w.append_data(&mut head, name, &data[..]).unwrap();
    }
    w.into_inner().unwrap().finish().unwrap();

    for archive in [&zip, &targz] {
        let before = std::fs::read(archive).unwrap();
        // An open that was stopped fails, and the archive opens again after it.
        let reads = bridge::reads_new();
        bridge::reads_stop(reads);
        assert!(bridge::open(archive.to_str().unwrap(), None, reads).is_err());
        bridge::reads_free(reads);
        let out = dir.path().join(format!(
            "out-{}",
            archive.extension().unwrap().to_str().unwrap()
        ));
        std::fs::create_dir(&out).unwrap();
        let opened = ok(bridge::reply(bridge::open(
            archive.to_str().unwrap(),
            None,
            0,
        )));
        let handle = opened["handle"].as_i64().unwrap();
        let picks = serde_json::json!([
            { "path": "game/levels", "dest": out.join("levels (2)") },
            { "path": "game/file1.bin", "dest": out.join("file1.bin") },
        ]);
        let op = hatch_android::compress::op_new();
        let count = bridge::extract_selected(handle, &picks.to_string(), op).unwrap();
        assert_eq!(count, 5);
        let picked: usize = files
            .iter()
            .filter(|(n, _)| n.contains("levels/") || n.ends_with("file1.bin"))
            .map(|(_, d)| d.len())
            .sum();
        assert_eq!(hatch_android::compress::op_progress(op)[0], picked as i64);
        // A stopped one leaves no half-written file behind.
        hatch_android::compress::op_stop(op);
        let stopped = serde_json::json!([{ "path": "game/file2.bin", "dest": out.join("no.bin") }]);
        assert!(bridge::extract_selected(handle, &stopped.to_string(), op).is_err());
        assert!(!out.join("no.bin").exists());
        hatch_android::compress::op_free(op);
        bridge::close(handle);
        for (name, data) in &files {
            let at = match name.strip_prefix("game/levels/") {
                Some(rest) => out.join("levels (2)").join(rest),
                None => out.join(name.strip_prefix("game/").unwrap()),
            };
            let picked = name.contains("levels/") || name.ends_with("file1.bin");
            assert_eq!(at.exists(), picked, "{name}");
            if picked {
                assert_eq!(&std::fs::read(at).unwrap(), data);
            }
        }
        assert_eq!(std::fs::read(archive).unwrap(), before);
    }
}

#[test]
fn compress_removing_sources_deletes_each_file_and_keeps_all_in_the_zip() {
    let dir = tempfile::tempdir().unwrap();
    let src = dir.path().join("game");
    std::fs::create_dir_all(src.join("data")).unwrap();
    std::fs::write(src.join("a.bin"), vec![7u8; 300_000]).unwrap();
    std::fs::write(src.join("data/b.txt"), b"hello").unwrap();
    let out = dir.path().join("game.zip");
    let req = serde_json::json!({
        "sources": [src.to_str().unwrap()],
        "output": out.to_str().unwrap(),
        "format": "zip",
        "removeSources": true,
    });
    let id = hatch_android::compress::op_new();
    assert!(hatch_android::compress::compress_run(&req.to_string(), id).unwrap());
    assert!(!src.join("a.bin").exists() && !src.join("data/b.txt").exists());
    let mut zip = zip::ZipArchive::new(std::fs::File::open(&out).unwrap()).unwrap();
    let mut text = String::new();
    std::io::Read::read_to_string(&mut zip.by_name("data/b.txt").unwrap(), &mut text).unwrap();
    assert_eq!(text, "hello");
    assert_eq!(zip.by_name("a.bin").unwrap().size(), 300_000);
}
