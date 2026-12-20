//! Writes synthetic backups (no real card data) for trying the app without a reader:
//!   cargo run --example synthetic_backups -- <directory>
use knownfc_core::backup::save_capture;
use knownfc_core::protocol::parse_capture;
use std::path::PathBuf;

fn hex(bytes: &[u8]) -> String {
    bytes.iter().map(|b| format!("{b:02X}")).collect()
}

fn main() {
    let dir = PathBuf::from(std::env::args().nth(1).expect("usage: synthetic_backups <directory>"));
    std::fs::create_dir_all(&dir).expect("create output directory");

    // A Movilidad Integrada wallet with one debit of $6.00 leaving $0.99.
    let mut record = [0u8; 29];
    record[..2].copy_from_slice(&(-600_i16).to_be_bytes());
    record[16] = 99;
    record[18] = 7;
    let transport = format!(
        "BEGIN 2 1\nMETA 2 technology NFC_A\nMETA 2 protocol ISO_DEP\nMETA 2 uid 04000000000001\n\
         META 2 cdmx_mi_sw 9000\nMETA 2 cdmx_mi_aid 304554502E494341D48401019201\n\
         DATA 2 CDMX_MI_SFI_15_R_1 0 {}\nEND 2 complete 29\n",
        hex(&record)
    );

    // An NDEF tag holding one link.
    let message = b"\xD1\x01\x0CU\x04example.org";
    let tag = format!(
        "BEGIN 3 1\nMETA 3 technology NFC_A\nMETA 3 uid 04000000000002\nDATA 3 NDEF 0 {}\nEND 3 complete {}\n",
        hex(message),
        message.len()
    );

    for (wire, id) in [(transport, 2), (tag, 3)] {
        let capture = parse_capture(wire.as_bytes(), id).expect("synthetic capture parses");
        println!("{}", save_capture(&capture, &dir).expect("save backup").display());
    }
}
