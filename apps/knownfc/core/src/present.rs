//! A capture as a list of titled sections of label/value rows, serialized as JSON for the
//! Android UI. All wording comes from the desktop modules so both apps say the same thing.

use crate::model::Capture;
use crate::ndef::DisplayContent;
use crate::{backup, emv, movilidad, ndef, suica, view};
use std::path::Path;

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Section {
    pub title: String,
    /// Label and value. An empty label marks a row of preformatted text.
    pub rows: Vec<(String, String)>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Card {
    pub title: String,
    pub complete: bool,
    pub sections: Vec<Section>,
}

fn section(title: &str, rows: Vec<(String, String)>) -> Option<Section> {
    (!rows.is_empty()).then(|| Section { title: title.to_owned(), rows })
}

fn row(label: &str, value: impl Into<String>) -> (String, String) {
    (label.to_owned(), value.into())
}

pub fn card(capture: &Capture) -> Card {
    let mut sections = Vec::new();

    sections.extend(section(
        "Tarjeta",
        capture.meta.iter().map(|m| (view::meta_label(&m.key), view::meta_value(&m.key, &m.value))).collect(),
    ));

    if let Some(text) = movilidad::summary(capture) {
        sections.push(Section { title: "Transporte".into(), rows: vec![row("", text)] });
    }

    if let Some(payment) = emv::report(capture) {
        let mut rows = vec![row("Red", payment.network)];
        let mut optional = |label: &str, value: Option<String>| rows.extend(value.map(|v| row(label, v)));
        optional("Producto", payment.label);
        optional("Número", payment.number);
        optional("Vence", payment.expires);
        optional("Titular", payment.holder);
        optional("País", payment.country);
        optional("Intentos de PIN", payment.pin_tries.map(|n| n.to_string()));
        optional("Transacciones iniciadas", payment.transactions.map(|n| n.to_string()));
        rows.push(row("AID", payment.aid));
        for entry in payment.log {
            let parts: Vec<String> = [entry.date, entry.time, entry.amount, entry.kind, entry.merchant]
                .into_iter().flatten().collect();
            rows.push(row("Historial", parts.join(" · ")));
        }
        sections.extend(section("Tarjeta de pago", rows));
    }

    if let Some(transit) = suica::report(capture) {
        let mut rows = Vec::new();
        rows.extend(transit.balance.map(|yen| row("Saldo", suica::yen(i32::from(yen)))));
        rows.push(row("Operaciones guardadas", transit.history.len().to_string()));
        rows.push(row("Pasos por torniquete", transit.gates.len().to_string()));
        rows.extend(transit.warnings.into_iter().map(|w| row("Aviso", w)));
        sections.extend(section("Suica", rows));
    }

    let records = ndef::decode_capture_ndef(capture);
    sections.extend(section(
        "Contenido NDEF",
        records.iter().map(|record| match &record.content {
            DisplayContent::Text { language, text } => row(&format!("Texto ({language})"), text.clone()),
            DisplayContent::Uri(uri) => row("Enlace", uri.clone()),
            DisplayContent::Mime { media_type, payload } => row(media_type, format!("{} bytes", payload.len())),
            DisplayContent::Raw => row("Registro sin interpretar", format!("{} bytes", record.raw.len())),
        }).collect(),
    ));

    let mut sizes: Vec<(String, usize)> = Vec::new();
    for region in &capture.regions {
        let label = view::region_label(&region.kind);
        match sizes.iter_mut().find(|(known, _)| *known == label) {
            Some((_, size)) => *size += region.bytes.len(),
            None => sizes.push((label, region.bytes.len())),
        }
    }
    sections.extend(section(
        "Memoria leída",
        sizes.into_iter().map(|(label, size)| (label, format!("{size} bytes"))).collect(),
    ));

    sections.extend(section(
        "Lo que no se pudo leer",
        capture.issues.iter().map(|issue| row("", view::issue_text(issue))).collect(),
    ));

    Card { title: view::card_title(capture), complete: capture.complete, sections }
}

fn quote(text: &str, out: &mut String) {
    out.push('"');
    for c in text.chars() {
        match c {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\t' => out.push_str("\\t"),
            c if (c as u32) < 0x20 => out.push_str(&format!("\\u{:04x}", c as u32)),
            c => out.push(c),
        }
    }
    out.push('"');
}

impl Card {
    pub fn to_json(&self) -> String {
        let mut out = String::from("{\"title\":");
        quote(&self.title, &mut out);
        out.push_str(&format!(",\"complete\":{},\"sections\":[", self.complete));
        for (i, section) in self.sections.iter().enumerate() {
            if i > 0 { out.push(','); }
            out.push_str("{\"title\":");
            quote(&section.title, &mut out);
            out.push_str(",\"rows\":[");
            for (j, (label, value)) in section.rows.iter().enumerate() {
                if j > 0 { out.push(','); }
                out.push('[');
                quote(label, &mut out);
                out.push(',');
                quote(value, &mut out);
                out.push(']');
            }
            out.push_str("]}");
        }
        out.push_str("]}");
        out
    }
}

/// `{"error": "..."}` with the desktop's Spanish wording.
pub fn error_json(message: &str) -> String {
    let mut out = String::from("{\"error\":");
    quote(message, &mut out);
    out.push('}');
    out
}

/// The card stored in a backup file as JSON, or an error object. Never panics on bad input.
pub fn backup_json(path: &Path) -> String {
    match backup::load_capture(path) {
        Ok(capture) => card(&capture).to_json(),
        Err(error) => error_json(&error.to_string()),
    }
}
