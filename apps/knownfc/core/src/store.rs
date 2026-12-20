//! Saves a capture as a knowNFC backup on Android. The desktop's `backup::save_capture` publishes
//! the file with a hard link, which SELinux denies to apps (`avc: denied { link }`, measured on
//! the Clip Total 3), so this writes the same schema and publishes with a rename instead.
//! `backup::load_capture` reads the result; the tests hold the two together.

use crate::model::Capture;
use crate::present::quote;
use std::fs::{self, OpenOptions};
use std::io::{self, Write};
use std::path::{Path, PathBuf};
use std::time::{SystemTime, UNIX_EPOCH};

fn hex(bytes: &[u8]) -> String {
    bytes.iter().map(|byte| format!("{byte:02X}")).collect()
}

fn list(items: Vec<String>) -> String {
    if items.is_empty() { "[]".into() } else { format!("[\n      {}\n    ]", items.join(",\n      ")) }
}

fn text(value: &str) -> String {
    let mut out = String::new();
    quote(value, &mut out);
    out
}

/// The backup document. `interpreted_ndef` is a convenience copy the loader only validates;
/// it is left empty, and the NDEF bytes stay in the capture's regions.
fn document(capture: &Capture, timestamp_ms: u128) -> String {
    let meta = capture.meta.iter().map(|m| format!("{{\"key\": {}, \"value\": {}}}", text(&m.key), text(&m.value))).collect();
    let regions = capture.regions.iter()
        .map(|r| format!("{{\"kind\": {}, \"offset\": {}, \"bytes\": \"{}\"}}", text(&r.kind), r.offset, hex(&r.bytes))).collect();
    let issues = capture.issues.iter().map(|i| format!("{{\"code\": {}, \"kind\": {}}}", text(&i.code), text(&i.kind))).collect();
    let events = capture.raw_events.iter().map(|event| text(event)).collect();
    format!(
        "{{\n  \"schema_version\": 1,\n  \"timestamp_unix_ms\": {timestamp_ms},\n  \"capture\": {{\n    \"version\": {},\n    \"board_revision\": {},\n    \"complete\": {},\n    \"meta\": {},\n    \"regions\": {},\n    \"issues\": {},\n    \"raw_events\": {}\n  }},\n  \"interpreted_ndef\": []\n}}\n",
        capture.version, text(&capture.board_revision), capture.complete, list(meta), list(regions), list(issues), list(events),
    )
}

/// Writes the capture as `capture-<unix seconds>[-<uid>]-<n>.json` in `directory`, never
/// replacing an existing backup, and returns the file's path.
pub fn save(capture: &Capture, directory: &Path) -> io::Result<PathBuf> {
    fs::create_dir_all(directory)?;
    let elapsed = SystemTime::now().duration_since(UNIX_EPOCH).map_err(io::Error::other)?;
    let mut name = format!("capture-{}", elapsed.as_secs());
    if let Some(uid) = capture.meta.iter().find(|entry| entry.key == "uid") {
        let clean: String = uid.value.chars().take(64).map(|c| if c.is_ascii_alphanumeric() { c } else { '_' }).collect();
        if !clean.is_empty() {
            name = format!("{name}-{clean}");
        }
    }
    let body = document(capture, elapsed.as_millis());
    let temporary = directory.join(format!(".capture-{}-{}.tmp", std::process::id(), elapsed.as_nanos()));
    let written = (|| {
        let mut file = OpenOptions::new().create_new(true).write(true).open(&temporary)?;
        file.write_all(body.as_bytes())?;
        file.sync_all()
    })();
    if let Err(error) = written {
        let _ = fs::remove_file(&temporary);
        return Err(error);
    }
    for suffix in 0u32..1000 {
        let path = directory.join(format!("{name}-{suffix}.json"));
        // Reserving the name first keeps a concurrent save from being replaced by the rename.
        match OpenOptions::new().create_new(true).write(true).open(&path) {
            Ok(_) => {
                return fs::rename(&temporary, &path).map(|()| path.clone()).inspect_err(|_| {
                    let _ = fs::remove_file(&temporary);
                    let _ = fs::remove_file(&path);
                });
            }
            Err(error) if error.kind() == io::ErrorKind::AlreadyExists => continue,
            Err(error) => {
                let _ = fs::remove_file(&temporary);
                return Err(error);
            }
        }
    }
    let _ = fs::remove_file(&temporary);
    Err(io::Error::other("no free backup name in this second"))
}
