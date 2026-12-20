use knownfc_core::backup::save_capture;
use knownfc_core::present::{backup_json, card};
use knownfc_core::protocol::parse_capture;
use std::fs;

/// A synthetic Movilidad Integrada wallet: one debit of $6.00 leaving $0.99, as in the desktop tests.
fn wallet_wire() -> String {
    let mut record = [0u8; 29];
    record[..2].copy_from_slice(&(-600_i16).to_be_bytes());
    record[16] = 99;
    record[18] = 7;
    let hex: String = record.iter().map(|b| format!("{b:02X}")).collect();
    format!("BEGIN 2 1\nMETA 2 protocol ISO_DEP\nMETA 2 uid 04A1B2C3\nMETA 2 cdmx_mi_sw 9000\nMETA 2 cdmx_mi_aid 304554502E494341D48401019201\nDATA 2 CDMX_MI_SFI_15_R_1 0 {hex}\nEND 2 complete 29\n")
}

fn scratch(name: &str) -> std::path::PathBuf {
    let dir = std::env::temp_dir().join(format!("knownfc-core-{}-{name}", std::process::id()));
    let _ = fs::remove_dir_all(&dir);
    fs::create_dir_all(&dir).unwrap();
    dir
}

#[test]
fn transport_card_is_titled_and_shows_its_movement() {
    let capture = parse_capture(wallet_wire().as_bytes(), 2).unwrap();
    let shown = card(&capture);
    assert_eq!(shown.title, "Movilidad Integrada · CDMX");
    assert!(shown.complete);
    let transport = shown.sections.iter().find(|s| s.title == "Transporte").unwrap();
    assert!(transport.rows[0].1.contains("-$6.00"));
    let about = shown.sections.iter().find(|s| s.title == "Tarjeta").unwrap();
    assert!(about.rows.iter().any(|(label, value)| label == "UID" && value.contains("04")));
}

#[test]
fn saved_backup_round_trips_into_json_sections() {
    let dir = scratch("roundtrip");
    let capture = parse_capture(wallet_wire().as_bytes(), 2).unwrap();
    let path = save_capture(&capture, &dir).unwrap();
    let json = backup_json(&path);
    assert!(json.starts_with("{\"title\":\"Movilidad Integrada · CDMX\""), "{json}");
    assert!(json.contains("\"Memoria leída\""));
    assert!(!json.contains('\n'), "newlines must be escaped");
    fs::remove_dir_all(dir).unwrap();
}

#[test]
fn bad_input_becomes_an_error_object_not_a_panic() {
    let dir = scratch("bad");
    let garbage = dir.join("x.json");
    fs::write(&garbage, "not json").unwrap();
    assert!(backup_json(&garbage).starts_with("{\"error\":\"El archivo no es un respaldo válido"));
    fs::write(&garbage, "").unwrap();
    assert!(backup_json(&garbage).starts_with("{\"error\":"));
    assert!(backup_json(&dir.join("missing.json")).starts_with("{\"error\":\"No se pudo leer el respaldo"));
    fs::remove_dir_all(dir).unwrap();
}
