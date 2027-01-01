// A full disk waits, then goes on; one test, as the free space is faked by env.

use std::io::Write;
use std::path::{Path, PathBuf};
use std::sync::atomic::Ordering;
use std::sync::{Arc, Mutex};

use hatchzip_driver::{Counters, Request, Update, run};

fn make_zip(dir: &Path) -> PathBuf {
    let path = dir.join("game.zip");
    let mut w = zip::ZipWriter::new(std::fs::File::create(&path).unwrap());
    let opts = zip::write::SimpleFileOptions::default();
    for i in 0..20 {
        w.start_file(format!("data/file{i}.bin"), opts).unwrap();
        w.write_all(&vec![i as u8; 10_000 + i * 100]).unwrap();
    }
    w.finish().unwrap();
    path
}

fn request(archive: &Path, out: &Path, wait: bool) -> Request {
    Request::Extract {
        archive: archive.to_path_buf(),
        output: Some(out.to_path_buf()),
        keep_free: 0,
        verify_first: false,
        keep_archive: false,
        password: None,
        here: false,
        wait_for_space: wait,
        names: None,
        held: None,
        merge: false,
    }
}

fn kind(u: &Update) -> &'static str {
    match u {
        Update::Working { .. } => "working",
        Update::Paused => "paused",
        Update::WaitingForSpace(_) => "waiting",
        Update::Extracted { .. } => "extracted",
        Update::Failed(_) => "failed",
        Update::NoSpace(_) => "no space",
        _ => "other",
    }
}

fn seen_now(seen: &Arc<Mutex<Vec<&'static str>>>) -> Vec<&'static str> {
    seen.lock().unwrap().clone()
}

fn go(request: &Request, counters: &Arc<Counters>, seen: &Arc<Mutex<Vec<&'static str>>>) {
    let s = seen.clone();
    run(
        request,
        counters,
        &move |u| {
            let k = kind(&u);
            let mut v = s.lock().unwrap();
            if v.last() != Some(&k) {
                v.push(k);
            }
        },
        &mut |_| None,
        &mut |_, _, _| None,
    );
}

#[test]
fn a_full_disk_waits_then_finishes_and_stop_pauses_the_wait() {
    let dir = tempfile::tempdir().unwrap();
    let state = dir.path().join("state");
    let free = dir.path().join("free");
    std::fs::write(&free, "100000000000").unwrap();
    // SAFETY: the only test in this binary; set before any thread starts.
    unsafe {
        std::env::set_var("HATCHZIP_STATE_DIR", &state);
        std::env::set_var("HATCHZIP_FREE_FILE", &free);
        std::env::set_var("HATCHZIP_WAIT_POLL_MS", "100");
        std::env::set_var("HATCHZIP_BATCH_ENTRIES", "1");
    }
    let archive = make_zip(dir.path());
    let out = dir.path().join("out");
    let counters = Arc::new(Counters::default());
    let seen = Arc::new(Mutex::new(Vec::new()));
    // Paused before the first batch, so a journal exists.
    counters.stop.store(true, Ordering::Relaxed);
    go(&request(&archive, &out, true), &counters, &seen);
    counters.reset();
    seen.lock().unwrap().clear();

    // Without waiting it stops at the check as before.
    std::fs::write(&free, "1000").unwrap();
    go(&request(&archive, &out, false), &counters, &seen);
    assert_eq!(seen_now(&seen).last(), Some(&"no space"), "{:?}", seen_now(&seen));
    counters.reset();
    seen.lock().unwrap().clear();

    // Stop while waiting pauses.
    let (c, s, r) = (counters.clone(), seen.clone(), request(&archive, &out, true));
    let t = std::thread::spawn(move || go(&r, &c, &s));
    while !seen_now(&seen).contains(&"waiting") {
        assert!(!t.is_finished(), "{:?}", seen_now(&seen));
        std::thread::sleep(std::time::Duration::from_millis(20));
    }
    counters.stop.store(true, Ordering::Relaxed);
    t.join().unwrap();
    assert_eq!(seen_now(&seen).last(), Some(&"paused"), "{:?}", seen_now(&seen));
    counters.reset();
    seen.lock().unwrap().clear();

    // Space freed while waiting: it finishes by itself.
    let (c, s, r) = (counters.clone(), seen.clone(), request(&archive, &out, true));
    let t = std::thread::spawn(move || go(&r, &c, &s));
    while !seen_now(&seen).contains(&"waiting") {
        assert!(!t.is_finished(), "{:?}", seen_now(&seen));
        std::thread::sleep(std::time::Duration::from_millis(20));
    }
    std::fs::write(&free, "100000000000").unwrap();
    t.join().unwrap();
    assert_eq!(seen_now(&seen).last(), Some(&"extracted"), "{:?}", seen_now(&seen));
    for i in 0..20usize {
        let got = std::fs::read(out.join(format!("data/file{i}.bin"))).unwrap();
        assert_eq!(got, vec![i as u8; 10_000 + i * 100]);
    }
}
