//! The Turkish way of showing, editing, filling and exchanging cells that is not text
//! conversion (that is `turkish.rs`): dates day first, Turkish month and error names, Turkish
//! month and day series, and `;`-separated CSV files with a decimal comma.
//!
//! All of it is display or reading: what the engine stores and writes to XLSX files stays in
//! the engine's forms, so the files are the same whichever language the phone speaks.

use std::sync::Arc;

use gridcraft_engine::core::parse::parse_input;
use gridcraft_engine::core::{CellRef, Value};
use gridcraft_engine::model::{Cell, NumFmt, Sheet, StyleId, Workbook};
use gridcraft_engine::numfmt::NumberFormat;
use gridcraft_engine::{Session, display};

use crate::turkish::{FILL_LISTS, error_display, from_engine, number_display, turkish_date_format, turkish_month_names, value_to_engine};
use crate::{GridDoc, GridError, shows_number};

/// How a cell shows in Turkish, from the `text` the engine shows for it.
pub(crate) fn shown(wb: &Workbook, sh: &Sheet, c: CellRef, text: String) -> String {
    let showing_formula = sh.show_formulas && sh.cell(c).is_some_and(|x| x.formula.is_some());
    if showing_formula {
        return text;
    }
    match sh.value(c) {
        Value::Error(_) => error_display(&text).map_or(text, str::to_string),
        Value::Bool(_) => from_engine(&text),
        v @ Value::Number(_) => {
            if shows_number(wb, sh, c) {
                return number_display(&text);
            }
            let code = wb.styles.get(sh.style_id(c)).num_fmt.as_str().to_string();
            match turkish_date_format(&code) {
                Some(tr) => turkish_month_names(&display::value_text_as(wb, &v, tr)),
                None => text,
            }
        }
        _ => text,
    }
}

/// What the engine reads from `text` typed the Turkish way.
fn read_turkish(text: &str, wb: &Workbook) -> Value {
    parse_input(&value_to_engine(text), wb.date_system).value
}

/// The formula bar's text for a cell in Turkish, from the engine's `text`: dates day first, a
/// quote mark only before text that typing back would change.
pub(crate) fn edit_text(wb: &Workbook, sh: &Sheet, c: CellRef, text: String) -> String {
    let Some(cell) = sh.cell(c) else { return text };
    match &cell.value {
        Value::Text(t) if cell.formula.is_none() && wb.styles.get(cell.style).num_fmt.as_str() != "@" => {
            let quoted = text.starts_with('\'');
            match (quoted, read_turkish(t, wb) == Value::Text(t.clone())) {
                // Typed back, it stays this text: no quote mark needed ("1.2.3").
                (true, true) => t.to_string(),
                // Typed back, it would become a number or a date ("1.250,5" kept as text).
                (false, false) => format!("'{text}"),
                _ => text,
            }
        }
        Value::Number(n) if cell.formula.is_none() => {
            let date_like = text.contains(['/', '-']) || text.chars().any(char::is_alphabetic);
            let is_date = NumberFormat::parse_cached(wb.styles.get(cell.style).num_fmt.as_str()).is_date();
            if !is_date || !date_like {
                return from_engine(&text);
            }
            match day_first(wb, *n) {
                Some(t) if matches!(read_turkish(&t, wb), Value::Number(m) if (m - n).abs() < 1e-9) => t,
                _ => text,
            }
        }
        _ => from_engine(&text),
    }
}

/// A date serial typed day first ("31.10.2026", "31.10.2026 14:30").
fn day_first(wb: &Workbook, n: f64) -> Option<String> {
    let d = gridcraft_engine::core::date::datetime_from_serial(wb.date_system, n)?;
    let date = format!("{:02}.{:02}.{:04}", d.day, d.month, d.year);
    if n.fract() == 0.0 {
        return Some(date);
    }
    let seconds = if d.second == 0 { String::new() } else { format!(":{:02}", d.second) };
    Some(format!("{date} {:02}:{:02}{seconds}", d.hour, d.minute))
}

/// Whether `list` is one of the Turkish series lists.
fn is_turkish_list(list: &[String]) -> bool {
    FILL_LISTS.iter().any(|l| l.iter().map(|s| s.to_string()).eq(list.iter().cloned()))
}

/// Puts the Turkish month and day lists before the engine's English ones for AutoFill (`on`), or
/// takes them out. They are a session setting the engine keeps on the workbook and never writes
/// to a file, so a document that had no changes still has none; every undo step keeps them.
pub(crate) fn set_fill_lists(session: &mut Session, on: bool) {
    let Ok(d) = session.doc_mut() else { return };
    let fix = |wb: &mut Arc<Workbook>| {
        if wb.custom_lists.iter().any(|l| is_turkish_list(l)) == on {
            return;
        }
        let w = Arc::make_mut(wb);
        w.custom_lists.retain(|l| !is_turkish_list(l));
        if on {
            let lists = FILL_LISTS.iter().map(|l| l.iter().map(|s| s.to_string()).collect());
            w.custom_lists.splice(0..0, lists);
        }
    };
    let clean = !d.is_dirty();
    fix(&mut d.wb);
    for e in d.undo.iter_mut().chain(d.redo.iter_mut()) {
        fix(&mut e.wb);
    }
    if clean {
        d.saved = d.wb.clone();
    } else {
        fix(&mut d.saved);
    }
}

/// Reads every field of a CSV workbook opened as text the way Turkish Excel reads a `;` file:
/// "1.234,56" a number, "05.03.2026" 5 March, "DOĞRU" true.
pub(crate) fn read_csv_turkish(wb: &mut Workbook) {
    let sys = wb.date_system;
    let mut styles = std::mem::take(&mut wb.styles);
    let mut by_code: Vec<(&'static str, StyleId)> = Vec::new();
    for sheet in &mut wb.sheets {
        let changes: Vec<(CellRef, Cell)> = sheet
            .cells
            .iter()
            .filter_map(|(at, cell)| {
                let Value::Text(t) = &cell.value else { return None };
                let typed = value_to_engine(t);
                let parsed = parse_input(&typed, sys);
                if parsed.value == Value::Text(t.clone()) {
                    return None;
                }
                let style = match parsed.format {
                    Some(code) => match by_code.iter().find(|(c, _)| *c == code) {
                        Some((_, id)) => *id,
                        None => {
                            let id = styles.derive(cell.style, |s| s.num_fmt = NumFmt::new(code));
                            by_code.push((code, id));
                            id
                        }
                    },
                    None => cell.style,
                };
                Some((at, Cell { value: parsed.value, formula: None, style, py: None }))
            })
            .collect();
        if !changes.is_empty() {
            let sh = Arc::make_mut(sheet);
            for (at, cell) in changes {
                sh.set_cell(at, cell);
            }
        }
    }
    wb.styles = styles;
}

/// The most a Turkish CSV may hold, as the engine caps its own CSV files.
const MAX_CSV_BYTES: usize = 256 << 20;

impl GridDoc {
    /// The active sheet as CSV for Turkish Excel: `;` between fields, numbers with a decimal
    /// comma, dates day first, as the cells show them (whole numbers in General at full
    /// precision), UTF-8 with a byte order mark so Excel reads the Turkish letters.
    pub fn save_turkish_csv(&self) -> Result<Vec<u8>, GridError> {
        let wb = self.wb();
        let sh = wb.sheets.get(wb.active_sheet()).ok_or(GridError::NoSheet(wb.active_sheet() as u32))?;
        let mut out = String::from("\u{feff}");
        let Some(used) = sh.used_range() else { return Ok(out.into_bytes()) };
        for r in 0..=used.end.row {
            for col in 0..=used.end.col {
                if col > 0 {
                    out.push(';');
                }
                let c = gridcraft_engine::cell(r, col);
                let general = wb.styles.get(sh.style_id(c)).num_fmt.as_str().eq_ignore_ascii_case("General");
                let field = match sh.value(c) {
                    Value::Number(n) if general && n.is_finite() => n.to_string().replace('.', ","),
                    _ => shown(wb, sh, c, display::value_text(wb, sh, c)),
                };
                if field.contains([';', '"', '\n', '\r']) {
                    out.push('"');
                    out.push_str(&field.replace('"', "\"\""));
                    out.push('"');
                } else {
                    out.push_str(&field);
                }
                if out.len() > MAX_CSV_BYTES {
                    return Err(GridError::Save("the sheet is too large for a CSV file".into()));
                }
            }
            out.push_str("\r\n");
        }
        Ok(out.into_bytes())
    }
}
