//! What a MIFARE DESFire card tells a reader that holds no keys: the chip's identity, its
//! applications, each application's files and their access rules, and the content of the files
//! the issuer left free to read. Nothing here authenticates or writes.
//!
//! Commands are DESFire's native ones wrapped in ISO 7816-4 (`90 <cmd> 00 00 [Lc data] 00`),
//! answered with `91 <status>`. The findings travel in the capture as `desfire_*` metadata and
//! `DESFIRE_<application>_<file>` regions, so a backup keeps them and the desktop app loads it.

use crate::isodep::Card;
use crate::model::Capture;
use crate::xixei::{self, Frames};
use std::io;

/// The answer to select every native DESFire card gives (EV1 to EV3 with default settings).
pub const ATS: [u8; 6] = [0x06, 0x75, 0x77, 0x81, 0x02, 0x80];

const GET_VERSION: u8 = 0x60;
const FREE_MEMORY: u8 = 0x6E;
const SELECT_APPLICATION: u8 = 0x5A;
const APPLICATION_IDS: u8 = 0x6A;
const KEY_SETTINGS: u8 = 0x45;
const FILE_IDS: u8 = 0x6F;
const FILE_SETTINGS: u8 = 0xF5;
const READ_DATA: u8 = 0xBD;
const GET_VALUE: u8 = 0x6C;
const READ_RECORDS: u8 = 0xBB;
const MORE: u8 = 0xAF;

const MAX_APPLICATIONS: usize = 28;
const MAX_FILES: usize = 32;
/// The most that is read of one free file; enough for transit headers, short of a memory dump.
const MAX_FILE_BYTES: usize = 512;

struct Reply {
    data: Vec<u8>,
    status: u8,
}

impl Reply {
    fn ok(&self) -> bool {
        self.status == 0x00
    }
}

/// One native command, following the card's "more frames" answers. `None` when the card stays
/// silent or does not answer as a DESFire card does.
fn command(card: &mut impl Card, code: u8, data: &[u8]) -> io::Result<Option<Reply>> {
    let mut apdu = vec![0x90, code, 0x00, 0x00];
    if !data.is_empty() {
        apdu.push(data.len() as u8);
        apdu.extend_from_slice(data);
    }
    apdu.push(0x00);
    let mut collected = Vec::new();
    for _ in 0..32 {
        let Some(answer) = card.apdu(&apdu)? else { return Ok(None) };
        let [body @ .., 0x91, status] = answer.as_slice() else {
            // Not a DESFire status word. Kept for the caller as "status FF" with the bytes seen.
            return Ok(Some(Reply { data: answer, status: 0xFF }));
        };
        collected.extend_from_slice(body);
        if *status != MORE {
            return Ok(Some(Reply { data: collected, status: *status }));
        }
        apdu = vec![0x90, MORE, 0x00, 0x00, 0x00];
    }
    Ok(None)
}

fn denied(status: u8) -> String {
    format!("DENIED_{status:02X}")
}

/// True when the file's access rights let anyone read it (read or read-and-write is "free").
fn free_to_read(settings: &[u8]) -> bool {
    matches!(settings, [_, _, low, high, ..] if high >> 4 == 0x0E || low >> 4 == 0x0E)
}

fn little_endian(bytes: &[u8]) -> usize {
    bytes.iter().rev().fold(0, |value, byte| value << 8 | usize::from(*byte))
}

/// Reads the card into `frames`. False when it is not a DESFire card (nothing is recorded).
pub(crate) fn read(card: &mut impl Card, frames: &mut Frames) -> io::Result<bool> {
    let version = match command(card, GET_VERSION, &[])? {
        Some(reply) if reply.ok() && reply.data.len() == 28 => reply.data,
        Some(reply) => {
            // A DESFire status that is not "done": worth knowing why the chip would not say.
            let seen = if reply.status == 0xFF { xixei::hex(&reply.data[reply.data.len().saturating_sub(2)..]) } else { format!("91{:02X}", reply.status) };
            frames.meta("desfire_probe", &format!("{seen}_{}", reply.data.len()));
            return Ok(false);
        }
        None => return Ok(false),
    };
    frames.meta("desfire_version", &xixei::hex(&version));
    if let Some(reply) = command(card, FREE_MEMORY, &[])? {
        if reply.ok() && reply.data.len() == 3 {
            frames.meta("desfire_free", &little_endian(&reply.data).to_string());
        }
    }
    // The card level: where the list of applications lives.
    command(card, SELECT_APPLICATION, &[0, 0, 0])?;
    let applications = match command(card, APPLICATION_IDS, &[])? {
        Some(reply) if reply.ok() => reply.data,
        Some(reply) => {
            frames.meta("desfire_apps", &denied(reply.status));
            return Ok(true);
        }
        None => return Ok(true),
    };
    frames.meta("desfire_apps", &if applications.is_empty() { "NONE".to_owned() } else { xixei::hex(&applications) });
    for aid in applications.chunks_exact(3).take(MAX_APPLICATIONS) {
        let name = xixei::hex(aid);
        match command(card, SELECT_APPLICATION, aid)? {
            Some(reply) if reply.ok() => {}
            Some(reply) => {
                frames.meta(&format!("desfire_app_{name}"), &denied(reply.status));
                continue;
            }
            None => return Ok(true),
        }
        let keys = match command(card, KEY_SETTINGS, &[])? {
            Some(reply) if reply.ok() && reply.data.len() == 2 => xixei::hex(&reply.data),
            Some(reply) => denied(reply.status),
            None => return Ok(true),
        };
        let files = match command(card, FILE_IDS, &[])? {
            Some(reply) if reply.ok() => reply.data,
            Some(reply) => {
                frames.meta(&format!("desfire_app_{name}"), &format!("{keys}:{}", denied(reply.status)));
                continue;
            }
            None => return Ok(true),
        };
        let listed = if files.is_empty() { "NONE".to_owned() } else { xixei::hex(&files) };
        frames.meta(&format!("desfire_app_{name}"), &format!("{keys}:{listed}"));
        for &file in files.iter().take(MAX_FILES) {
            let key = format!("desfire_file_{name}_{file:02X}");
            let settings = match command(card, FILE_SETTINGS, &[file])? {
                Some(reply) if reply.ok() && reply.data.len() >= 7 => reply.data,
                Some(reply) => {
                    frames.meta(&key, &denied(reply.status));
                    continue;
                }
                None => return Ok(true),
            };
            frames.meta(&key, &xixei::hex(&settings));
            // Plain files anyone may read; MACed or enciphered ones need a session key.
            if settings[1] != 0x00 || !free_to_read(&settings) {
                continue;
            }
            let content = match settings[0] {
                0x00 | 0x01 => {
                    let length = little_endian(&settings[4..7]).min(MAX_FILE_BYTES);
                    let length = [length as u8, (length >> 8) as u8, (length >> 16) as u8];
                    command(card, READ_DATA, &[file, 0, 0, 0, length[0], length[1], length[2]])?
                }
                0x02 => command(card, GET_VALUE, &[file])?,
                0x03 | 0x04 => command(card, READ_RECORDS, &[file, 0, 0, 0, 0, 0, 0])?,
                _ => None,
            };
            if let Some(reply) = content {
                if reply.ok() && !reply.data.is_empty() {
                    let kept = &reply.data[..reply.data.len().min(MAX_FILE_BYTES)];
                    frames.file(&format!("DESFIRE_{}_{file:02X}", name.to_ascii_uppercase()), kept);
                }
            }
        }
    }
    Ok(true)
}

/// A file as its settings describe it.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct File {
    pub number: u8,
    /// The file type from its settings (0 data, 1 data with backup, 2 value, 3 and 4 records).
    pub kind: Option<u8>,
    /// `None` when the card would not describe the file.
    pub description: Option<String>,
    /// What was read of it, when it is free to read.
    pub content: Option<Vec<u8>>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Application {
    pub aid: [u8; 3],
    /// Number and kind of keys, in words; `None` when the card would not say.
    pub keys: Option<String>,
    /// `None` when the card would not list the files.
    pub files: Option<Vec<File>>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Report {
    pub chip: String,
    pub storage: Option<String>,
    pub free: Option<String>,
    pub made: Option<String>,
    /// `None` when the card would not list its applications.
    pub applications: Option<Vec<Application>>,
    /// The transport system the card belongs to, when its applications give it away.
    pub system: Option<System>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct System {
    pub title: &'static str,
    /// Why the card is taken for this system, for the reader to judge.
    pub basis: &'static str,
}

/// The application Madrid's public transport card carries, as its three bytes travel. Measured on
/// a card of the Consorcio Regional de Transportes de Madrid (DESFire EV1 4K, one application, six
/// 3DES keys, files 00 to 07 with backup and 08 to 0B plain, all enciphered behind keys), which
/// agrees with public notes on that card: one application "1" whose files 00 to 07 are backup files.
const MADRID_AID: [u8; 3] = [0x00, 0x00, 0x01];

fn system(applications: &[Application]) -> Option<System> {
    let [only] = applications else { return None };
    if only.aid != MADRID_AID {
        return None;
    }
    // With the file list in view the layout settles it; without it only the number speaks.
    let layout = only.files.as_ref().map(|files| {
        (0u8..8).all(|number| files.iter().any(|file| file.number == number && file.kind == Some(0x01)))
    });
    match layout {
        Some(true) => Some(System {
            title: "Tarjeta Transporte Público · Madrid",
            basis: "Reconocida por su estructura: una sola aplicación, la 000001, con los ocho archivos con respaldo (00 a 07) de la tarjeta del Consorcio Regional de Transportes de Madrid.",
        }),
        Some(false) => None,
        None => Some(System {
            title: "Tarjeta Transporte Público · Madrid (probable)",
            basis: "Su única aplicación es la 000001, la de la tarjeta de transporte de Madrid, pero la tarjeta no deja ver sus archivos para confirmarlo y ese número no es exclusivo.",
        }),
    }
}

fn chip_name(version: &[u8]) -> String {
    let family = match version[1] {
        0x01 => "MIFARE DESFire",
        0x08 => "MIFARE DESFire Light",
        0x81 => "MIFARE DESFire (emulada)",
        _ => "Chip compatible con DESFire",
    };
    let generation = match (version[1], version[3]) {
        (0x01, 0x00) => " (primera generación)".to_owned(),
        (0x01, 0x01) => " EV1".to_owned(),
        (0x01, 0x12) => " EV2".to_owned(),
        (0x01, 0x33) => " EV3".to_owned(),
        (_, major) => format!(" · versión {}.{}", major >> 4, major & 0x0F),
    };
    let maker = if version[0] == 0x04 { " · NXP" } else { "" };
    format!("{family}{generation}{maker}")
}

fn bytes_text(count: usize) -> String {
    if count >= 1024 && count % 1024 == 0 { format!("{} KB", count / 1024) } else { format!("{count} B") }
}

fn bcd(byte: u8) -> Option<u8> {
    (byte >> 4 < 10 && byte & 0x0F < 10).then_some((byte >> 4) * 10 + (byte & 0x0F))
}

fn access(nibble: u8) -> String {
    match nibble {
        0x0E => "libre".to_owned(),
        0x0F => "nadie".to_owned(),
        key => format!("llave {key}"),
    }
}

fn describe_file(settings: &[u8]) -> Option<String> {
    let [kind, protection, low, high, rest @ ..] = settings else { return None };
    let kind_name = match kind {
        0x00 => "datos",
        0x01 => "datos con respaldo",
        0x02 => "valor",
        0x03 => "registros",
        0x04 => "registros cíclicos",
        _ => "tipo desconocido",
    };
    let size = match (kind, rest) {
        (0x00 | 0x01, [a, b, c, ..]) => Some(bytes_text(little_endian(&[*a, *b, *c]))),
        (0x03 | 0x04, [a, b, c, _, _, _, x, y, z, ..]) => Some(format!(
            "{} registros de {}", little_endian(&[*x, *y, *z]), bytes_text(little_endian(&[*a, *b, *c])),
        )),
        _ => None,
    };
    let protection = match protection & 0x03 {
        0x00 => "en claro",
        0x01 => "con firma",
        _ => "cifrado",
    };
    let read = if high >> 4 == 0x0E || low >> 4 == 0x0E { "libre".to_owned() } else { access(high >> 4) };
    let mut parts = vec![kind_name.to_owned()];
    parts.extend(size);
    parts.push(format!("lectura: {read}"));
    parts.push(format!("escritura: {}", access(high & 0x0F)));
    parts.push(protection.to_owned());
    Some(parts.join(" · "))
}

fn describe_keys(settings: &[u8]) -> Option<String> {
    let [_, count] = settings else { return None };
    let kind = match count >> 6 {
        0b00 => "DES/3DES",
        0b01 => "3K3DES",
        0b10 => "AES",
        _ => "tipo desconocido",
    };
    Some(format!("{} · {kind}", count & 0x0F))
}

fn unhex(text: &str) -> Option<Vec<u8>> {
    (text.len() % 2 == 0).then_some(())?;
    (0..text.len()).step_by(2).map(|i| u8::from_str_radix(text.get(i..i + 2)?, 16).ok()).collect()
}

/// The DESFire findings of a capture, or `None` when it holds none.
pub fn report(capture: &Capture) -> Option<Report> {
    let meta = |key: &str| capture.meta.iter().find(|m| m.key == key).map(|m| m.value.as_str());
    let version = unhex(meta("desfire_version")?).filter(|v| v.len() == 28)?;
    let storage = {
        let size = 1usize.checked_shl(u32::from(version[5] >> 1))?;
        Some(if version[5] & 1 == 0 { bytes_text(size) } else { format!("más de {}", bytes_text(size)) })
    };
    let made = match (bcd(version[26]), bcd(version[27])) {
        (Some(week @ 1..=53), Some(year)) => Some(format!("semana {week} de 20{year:02}")),
        _ => None,
    };
    let applications = meta("desfire_apps").and_then(|listed| {
        if listed == "NONE" {
            return Some(Vec::new());
        }
        let aids = unhex(listed)?;
        Some(aids.chunks_exact(3).map(|aid| {
            let name = xixei::hex(aid);
            let entry = meta(&format!("desfire_app_{name}")).unwrap_or("");
            let (keys, files) = entry.split_once(':').unwrap_or((entry, ""));
            let files = if files == "NONE" { Some(Vec::new()) } else { unhex(files).filter(|_| !files.is_empty()) };
            Application {
                aid: [aid[0], aid[1], aid[2]],
                keys: unhex(keys).and_then(|settings| describe_keys(&settings)),
                files: files.map(|numbers| numbers.into_iter().map(|number| {
                    let kind = format!("DESFIRE_{}_{number:02X}", name.to_ascii_uppercase());
                    let mut regions: Vec<_> = capture.regions.iter().filter(|r| r.kind == kind).collect();
                    regions.sort_by_key(|r| r.offset);
                    let content: Vec<u8> = regions.iter().flat_map(|r| r.bytes.iter().copied()).collect();
                    let settings = meta(&format!("desfire_file_{name}_{number:02X}")).and_then(unhex);
                    File {
                        number,
                        kind: settings.as_ref().and_then(|settings| settings.first().copied()),
                        description: settings.and_then(|settings| describe_file(&settings)),
                        content: (!content.is_empty()).then_some(content),
                    }
                }).collect()),
            }
        }).collect::<Vec<_>>())
    });
    Some(Report {
        chip: chip_name(&version),
        storage,
        free: meta("desfire_free").and_then(|text| text.parse().ok()).map(bytes_text),
        made,
        system: applications.as_deref().and_then(system),
        applications,
    })
}

impl Report {
    pub fn title(&self) -> String {
        self.system.as_ref().map_or_else(|| self.chip.clone(), |system| system.title.to_owned())
    }

    /// True when something on the card is closed to a reader without keys.
    pub fn protected(&self) -> bool {
        match &self.applications {
            None => true,
            Some(applications) => applications.iter().any(|application| match &application.files {
                None => true,
                Some(files) => files.iter().any(|file| file.content.is_none()),
            }),
        }
    }
}
