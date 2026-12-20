//! Reads of synthetic cards through `reading`, with no hardware. Every number here is made up.

use knownfc_core::isodep::Card;
use knownfc_core::present::card as present;
use knownfc_core::reading::{contact, contactless, outcome_json, Target};
use std::io;

fn hex(text: &str) -> Vec<u8> {
    let digits: Vec<u8> = text.bytes().filter(|b| !b.is_ascii_whitespace()).collect();
    digits.chunks(2).map(|pair| u8::from_str_radix(std::str::from_utf8(pair).unwrap(), 16).unwrap()).collect()
}

fn tlv(tag: &str, value: &[u8]) -> Vec<u8> {
    let mut out = hex(tag);
    out.push(value.len() as u8);
    out.extend_from_slice(value);
    out
}

fn ok(mut data: Vec<u8>) -> Option<Vec<u8>> {
    data.extend([0x90, 0x00]);
    Some(data)
}

const VISA: &str = "A0000000031010";
/// A test number that passes no bank: 4111 1111 1111 1111, expiring 12/30.
const NUMBER: &str = "4111111111111111";

/// A card scripted as a function of the command, recording everything it was asked.
struct Script<F> {
    answer: F,
    asked: Vec<Vec<u8>>,
}

impl<F: FnMut(&[u8]) -> io::Result<Option<Vec<u8>>>> Card for Script<F> {
    fn apdu(&mut self, command: &[u8]) -> io::Result<Option<Vec<u8>>> {
        self.asked.push(command.to_vec());
        (self.answer)(command)
    }
}

fn script<F: FnMut(&[u8]) -> io::Result<Option<Vec<u8>>>>(answer: F) -> Script<F> {
    Script { answer, asked: Vec::new() }
}

fn select(name: &[u8]) -> Vec<u8> {
    [&[0x00, 0xA4, 0x04, 0x00, name.len() as u8][..], name, &[0x00]].concat()
}

/// The application data every payment card below shares: its FCI and one record with the number.
fn payment_application(command: &[u8]) -> Option<Option<Vec<u8>>> {
    if command == select(&hex(VISA)) {
        return Some(ok(tlv("6F", &[tlv("84", &hex(VISA)), tlv("A5", &tlv("50", b"VISA DEBITO"))].concat())));
    }
    if command == [0x00, 0xB2, 0x01, 0x0C, 0x00] {
        let record = [tlv("5A", &hex(NUMBER)), tlv("5F24", &hex("301231")), tlv("57", &hex("4111111111111111D30122010000000000"))].concat();
        return Some(ok(tlv("70", &record)));
    }
    None
}

fn type_a<'a>(uid: &'a [u8], sak: u8) -> Target<'a> {
    Target { kind: b'A', uid, atqa: &[0x44, 0x03], sak: Some(sak), ats: &[] }
}

fn all_text(capture: &knownfc_core::model::Capture) -> String {
    let regions: String = capture.regions.iter().flat_map(|r| r.bytes.iter().map(|b| format!("{b:02X}"))).collect();
    format!("{regions}\n{}\n{}", capture.raw_events.join("\n"), present(capture).to_json())
}

#[test]
fn contactless_payment_card_is_read_and_its_number_is_truncated() {
    let mut card = script(|command| Ok(payment_application(command).unwrap_or_else(|| {
        if command == select(b"2PAY.SYS.DDF01") {
            let entry = tlv("61", &[tlv("4F", &hex(VISA)), tlv("50", b"VISA DEBITO")].concat());
            ok(tlv("6F", &[tlv("84", b"2PAY.SYS.DDF01"), tlv("A5", &tlv("BF0C", &entry))].concat()))
        } else {
            Some(vec![0x6A, 0x82])
        }
    })));
    let uid = hex("04112233445566");
    let capture = contactless(&type_a(&uid, 0x20), &mut card).unwrap();
    let shown = present(&capture);
    assert_eq!(shown.title, "VISA DEBITO");
    assert_eq!(shown.uid.as_deref(), Some("04 11 22 33 44 55 66"));
    let payment = shown.sections.iter().find(|s| s.title == "Tarjeta de pago").expect("payment section");
    let number = &payment.rows.iter().find(|row| row[0] == "Número").expect("number row")[1];
    assert!(number.starts_with("4111 11") && number.ends_with("1111"), "{number}");
    assert!(payment.rows.iter().any(|row| row[0] == "Vence" && row[1] == "12/30"));
    // The full number appears nowhere: not in the regions, the kept frames or the screen.
    let everything = all_text(&capture);
    assert!(!everything.contains(NUMBER), "full number survived");
    assert!(!everything.replace(' ', "").contains(NUMBER));
    assert!(capture.meta.iter().any(|m| m.key == "reader" && m.value == "Clip_Total_3"));
    // No transaction is opened and no PIN is touched.
    assert!(card.asked.iter().all(|c| !matches!(c[1], 0xA8 | 0xAE | 0x20 | 0x88)));
}

#[test]
fn cards_below_iso_dep_yield_their_identity_and_say_what_is_missing() {
    let mut never = script(|_| panic!("no APDU may be sent to a card that does not speak ISO-DEP"));
    let uid = hex("A1B2C3D4");
    let classic = contactless(&type_a(&uid, 0x08), &mut never).unwrap();
    assert!(!classic.complete);
    assert!(present(&classic).title.starts_with("MIFARE Classic"));
    assert!(classic.issues.iter().any(|i| i.code == "UNSUPPORTED" && i.kind == "MFC_BLOCK"));
    let tag = contactless(&type_a(&uid, 0x00), &mut never).unwrap();
    assert!(tag.issues.iter().any(|i| i.code == "UNSUPPORTED" && i.kind == "T2_PAGE"));
    assert_eq!(present(&tag).uid.as_deref(), Some("A1 B2 C3 D4"));
}

#[test]
fn a_chip_offering_both_families_is_read_over_iso_dep() {
    let mut card = script(|_| Ok(Some(vec![0x6A, 0x82])));
    let uid = hex("A1B2C3D4");
    let capture = contactless(&type_a(&uid, 0x28), &mut card).unwrap();
    assert!(capture.meta.iter().any(|m| m.key == "protocol" && m.value == "ISO_DEP"));
    assert!(!card.asked.is_empty());
}

#[test]
fn a_card_removed_mid_read_gives_a_partial_capture() {
    let mut count = 0;
    let mut card = script(|command| {
        count += 1;
        Ok(if count > 8 { None } else { payment_application(command).unwrap_or_else(|| {
            if command == select(b"2PAY.SYS.DDF01") {
                ok(tlv("6F", &tlv("A5", &tlv("BF0C", &tlv("61", &tlv("4F", &hex(VISA)))))))
            } else {
                Some(vec![0x6A, 0x82])
            }
        }) })
    });
    let uid = hex("04112233445566");
    let capture = contactless(&type_a(&uid, 0x20), &mut card).unwrap();
    assert!(!capture.complete);
    assert!(capture.issues.iter().any(|i| i.code == "TIMEOUT"));
}

#[test]
fn a_broken_reader_link_gives_a_partial_capture_not_an_error() {
    let mut count = 0;
    let mut card = script(|_| {
        count += 1;
        if count > 3 { Err(io::Error::other("socket closed")) } else { Ok(Some(vec![0x6A, 0x82])) }
    });
    let uid = hex("04112233445566");
    let capture = contactless(&type_a(&uid, 0x20), &mut card).unwrap();
    assert!(!capture.complete);
    assert!(capture.issues.iter().any(|i| i.code == "HOST_INTERRUPTED"));
}

#[test]
fn contact_chip_with_a_directory_file_is_read_like_a_contactless_card() {
    let mut card = script(|command| Ok(payment_application(command).unwrap_or_else(|| {
        if command == select(b"1PAY.SYS.DDF01") {
            ok(tlv("6F", &[tlv("84", b"1PAY.SYS.DDF01"), tlv("A5", &tlv("88", &[0x02]))].concat()))
        } else if command == [0x00, 0xB2, 0x01, 0x14, 0x00] {
            // Two applications; the second one is the card's first choice.
            let other = tlv("61", &[tlv("4F", &hex("A0000000041010")), tlv("50", b"OTRA"), tlv("87", &[0x02])].concat());
            let first = tlv("61", &[tlv("4F", &hex(VISA)), tlv("50", b"VISA DEBITO"), tlv("87", &[0x01])].concat());
            ok(tlv("70", &[other, first].concat()))
        } else {
            Some(vec![0x6A, 0x82])
        }
    })));
    let capture = contact(&hex("3B6800000073C84013009000"), &mut card).unwrap();
    let meta = |key: &str| capture.meta.iter().find(|m| m.key == key).map(|m| m.value.as_str());
    assert_eq!(meta("interface"), Some("CONTACT"));
    assert_eq!(meta("emv_directory"), Some("PSE"));
    assert_eq!(meta("emv_aid"), Some(VISA));
    assert_eq!(meta("atr"), Some("3B6800000073C84013009000"));
    assert_eq!(present(&capture).title, "VISA DEBITO");
    assert!(!all_text(&capture).contains(NUMBER));
    // The contactless directory name never reaches a contact chip.
    assert!(!card.asked.contains(&select(b"2PAY.SYS.DDF01")));
}

#[test]
fn contact_chip_without_a_directory_is_found_by_application_name() {
    let mut card = script(|command| Ok(payment_application(command).unwrap_or(Some(vec![0x6A, 0x82]))));
    let capture = contact(&hex("3B6800"), &mut card).unwrap();
    assert!(capture.meta.iter().any(|m| m.key == "emv_directory" && m.value == "AID_LIST"));
    assert_eq!(present(&capture).title, "VISA DEBITO");
}

#[test]
fn a_chip_that_is_not_a_payment_card_reads_as_partial_without_errors() {
    let mut card = script(|_| Ok(Some(vec![0x6A, 0x82])));
    let capture = contact(&hex("3B6800"), &mut card).unwrap();
    assert!(!capture.complete);
    assert!(capture.meta.iter().all(|m| m.key != "emv_directory"));
}

#[test]
fn waiting_data_and_wrong_lengths_are_followed() {
    // T=0 behaviour: the record first reports its length, then hands the data out in two parts.
    let record = tlv("70", &tlv("5F24", &hex("301231")));
    let (head, tail) = record.split_at(3);
    let (head, tail) = (head.to_vec(), tail.to_vec());
    let mut card = script(move |command| Ok(match command {
        c if c == select(&hex(VISA)) => Some(vec![0x61, 0x10]),
        [0x00, 0xC0, 0x00, 0x00, 0x10] => ok(tlv("6F", &tlv("84", &hex(VISA)))),
        [0x00, 0xB2, 0x01, 0x0C, 0x00] => Some(vec![0x6C, record.len() as u8]),
        [0x00, 0xB2, 0x01, 0x0C, length] if usize::from(*length) == record.len() => Some([&head[..], &[0x61, tail.len() as u8]].concat()),
        [0x00, 0xC0, 0x00, 0x00, length] if usize::from(*length) == tail.len() => ok(tail.clone()),
        _ => Some(vec![0x6A, 0x82]),
    }));
    let capture = contact(&hex("3B6800"), &mut card).unwrap();
    let joined: Vec<u8> = capture.regions.iter().filter(|r| r.kind == "EMV_SFI_01_R_1").flat_map(|r| r.bytes.clone()).collect();
    assert_eq!(joined, tlv("70", &tlv("5F24", &hex("301231"))));
}

#[test]
fn a_read_is_saved_as_a_backup_the_desktop_loader_opens() {
    let dir = std::env::temp_dir().join(format!("knownfc-core-{}-reading", std::process::id()));
    let _ = std::fs::remove_dir_all(&dir);
    let mut card = script(|command| Ok(payment_application(command).unwrap_or(Some(vec![0x6A, 0x82]))));
    let json = outcome_json(contact(&hex("3B6800"), &mut card), &dir);
    assert!(json.contains("\"saved\":\""), "{json}");
    let file = std::fs::read_dir(&dir).unwrap().next().unwrap().unwrap().path();
    let text = std::fs::read_to_string(&file).unwrap();
    assert!(!text.contains(NUMBER));
    assert!(file.file_name().unwrap().to_str().unwrap().starts_with("capture-"));
    let loaded = knownfc_core::backup::load_capture(&file).unwrap();
    assert_eq!(present(&loaded).title, "VISA DEBITO");
    // The desktop loader gets back exactly what was read, and no temporary file is left behind.
    assert_eq!(loaded, contact(&hex("3B6800"), &mut card).unwrap());
    assert_eq!(std::fs::read_dir(&dir).unwrap().count(), 1);
    // A second save in the same second takes the next name instead of replacing the first.
    let again = knownfc_core::store::save(&loaded, &dir).unwrap();
    let third = knownfc_core::store::save(&loaded, &dir).unwrap();
    assert!(again != third && again != file && std::fs::read_dir(&dir).unwrap().count() == 3);
    let _ = std::fs::remove_dir_all(&dir);

    // An unwritable place is reported, and the card is still shown.
    let json = outcome_json(contact(&hex("3B6800"), &mut card), std::path::Path::new("/dev/null/backups"));
    assert!(json.contains("\"save_error\":\"") && json.contains("VISA DEBITO"), "{json}");
}

#[test]
fn a_type_b_card_is_read_over_iso_dep_whatever_the_reader_puts_in_the_sak_field() {
    // The shape the device reports for a Type B card: ATQB in the ATQA field and 0x80 as "SAK".
    let mut card = script(|_| Ok(Some(vec![0x6A, 0x82])));
    let (uid, atqb) = (hex("A1B2C3D4"), hex("50A1B2C3D411000011337173"));
    let target = Target { kind: b'B', uid: &uid, atqa: &atqb, sak: Some(0x80), ats: &[] };
    let capture = contactless(&target, &mut card).unwrap();
    let meta = |key: &str| capture.meta.iter().find(|m| m.key == key).map(|m| m.value.as_str());
    assert_eq!(meta("technology"), Some("NFC_B"));
    assert_eq!(meta("protocol"), Some("ISO_DEP"));
    assert_eq!(meta("sensb"), Some("A1B2C3D411000011337173"));
    assert_eq!(meta("sak"), None);
    // The transit applications were asked for.
    assert!(card.asked.iter().any(|c| c.len() > 12 && &c[6..13] == b"TIC.ICA"));
}
