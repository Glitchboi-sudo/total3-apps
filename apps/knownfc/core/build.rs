//! Fails early, with the fix, when the knowNFC submodule is not where src/lib.rs expects it.
use std::path::Path;

fn main() {
    let src = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../../third_party/knowNFC/src");
    if !src.join("lib.rs").is_file() {
        panic!(
            "knowNFC sources not found at {}. Run `git submodule update --init` in the \
             repository root.",
            src.display()
        );
    }
    println!("cargo:rerun-if-changed={}", src.display());
}
