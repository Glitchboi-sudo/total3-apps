//! Fails early, with the fix, when the knowNFC checkout is not where src/lib.rs expects it.
use std::path::Path;

fn main() {
    let src = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../../../knowNFC/src");
    if !src.join("lib.rs").is_file() {
        panic!(
            "knowNFC sources not found at {}. Clone knowNFC next to this repository \
             (the directory must be named knowNFC).",
            src.display()
        );
    }
    println!("cargo:rerun-if-changed={}", src.display());
}
