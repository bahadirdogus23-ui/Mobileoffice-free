//! New workbooks built from rows: measurements from the drawing and PDF viewers, and tables from
//! Word documents and slides (docs/VIZYON.md #10). The workbook is made through GridCraft's own
//! commands (`range.setValues`, `home.numberFormat`, `view.freezePanes`, `data.filter`…) on a
//! blank document and saved as XLSX, so the file is what the spreadsheet engine itself writes.

use gridcraft_engine::core::{CellRef, RangeRef};
use serde_json::{Value as Json, json};

use crate::{GridDoc, GridError};

/// One cell of a sheet to build.
#[derive(Debug, Clone, PartialEq)]
pub enum OutCell {
    Empty,
    /// Stored as the text it is, never read as a number or a date.
    Text(String),
    /// A number with its format code (`#,##0.00`; None: General).
    Number {
        value: f64,
        format: Option<String>,
    },
    /// A formula in the engine's (English) form, `=SUM(E2:E9)`, with its format code.
    Formula {
        formula: String,
        format: Option<String>,
    },
}

/// A sheet to build: rows of cells from A1, header rows (bold, frozen, with an AutoFilter),
/// bold rows (a totals row) and merged areas `[row, col, rows, cols]`.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct OutSheet {
    pub name: String,
    pub rows: Vec<Vec<OutCell>>,
    /// Rows at the top that are headers: bold and frozen; with `filter`, the AutoFilter starts there.
    pub header_rows: u32,
    pub filter: bool,
    /// Rows after the filtered data (a totals row), kept out of the AutoFilter's range.
    pub footer_rows: u32,
    pub bold_rows: Vec<u32>,
    pub merges: Vec<[u32; 4]>,
}

/// The workbook holding `sheets`, in order, as XLSX bytes.
pub fn workbook_xlsx(sheets: &[OutSheet]) -> Result<Vec<u8>, GridError> {
    let mut doc = GridDoc::blank();
    for (i, sheet) in sheets.iter().enumerate() {
        let name = sheet_name(&sheet.name, i, sheets);
        if i == 0 {
            run(&mut doc, "sheet.rename", json!({ "name": name }))?;
        } else {
            run(&mut doc, "home.insertSheet", json!({ "name": name, "before": i }))?;
        }
        run(&mut doc, "sheet.activate", json!({ "sheet": i }))?;
        fill_sheet(&mut doc, sheet)?;
    }
    if !sheets.is_empty() {
        run(&mut doc, "sheet.activate", json!({ "sheet": 0 }))?;
    }
    doc.save("tablo.xlsx")
}

/// A sheet name Excel takes: no `[]:*?/\`, at most 31 characters, not used by an earlier sheet.
fn sheet_name(want: &str, index: usize, sheets: &[OutSheet]) -> String {
    let clean: String = want.chars().filter(|c| !matches!(c, '[' | ']' | ':' | '*' | '?' | '/' | '\\')).collect();
    let clean = clean.trim().trim_matches('\'').to_string();
    let base: String = if clean.is_empty() { format!("Sayfa{}", index + 1) } else { clean.chars().take(31).collect() };
    let taken = |n: &str| sheets[..index].iter().enumerate().any(|(j, s)| sheet_name(&s.name, j, sheets).to_lowercase() == n.to_lowercase());
    if !taken(&base) {
        return base;
    }
    (2..).map(|k| format!("{} ({k})", base.chars().take(25).collect::<String>())).find(|n| !taken(n)).unwrap_or(base)
}

fn run(doc: &mut GridDoc, id: &str, params: Json) -> Result<String, GridError> {
    doc.execute(id, &params.to_string())
}

fn a1(row: u32, col: u32) -> String {
    gridcraft_engine::cell(row, col).a1()
}

fn range_a1(r0: u32, c0: u32, r1: u32, c1: u32) -> String {
    RangeRef::new(CellRef::new(r0, c0), CellRef::new(r1, c1)).a1()
}

fn fill_sheet(doc: &mut GridDoc, sheet: &OutSheet) -> Result<(), GridError> {
    let cols = sheet.rows.iter().map(Vec::len).max().unwrap_or(0) as u32;
    if cols == 0 {
        return Ok(());
    }
    let values: Vec<Json> = sheet
        .rows
        .iter()
        .map(|row| {
            Json::Array(
                (0..cols as usize)
                    .map(|c| match row.get(c).unwrap_or(&OutCell::Empty) {
                        OutCell::Empty => Json::Null,
                        // `parse: false` keeps text as text, except that "=…" is still a formula:
                        // such text is entered on its own below.
                        OutCell::Text(t) if t.starts_with('=') => Json::Null,
                        OutCell::Text(t) => json!(t),
                        OutCell::Number { value, .. } if value.is_finite() => json!(value),
                        OutCell::Number { .. } => Json::Null,
                        OutCell::Formula { formula, .. } => json!(formula),
                    })
                    .collect(),
            )
        })
        .collect();
    run(doc, "range.setValues", json!({ "range": "A1", "parse": false, "values": values }))?;
    for (r, row) in sheet.rows.iter().enumerate() {
        for (c, cell) in row.iter().enumerate() {
            if let OutCell::Text(t) = cell
                && t.starts_with('=')
            {
                // An apostrophe in front is how a typed formula sign stays text.
                run(doc, "cell.set", json!({ "cell": a1(r as u32, c as u32), "input": format!("'{t}") }))?;
            }
        }
    }
    // Number formats, one command per run of equal formats down a column.
    for c in 0..cols as usize {
        let mut start = 0usize;
        let mut current: Option<&str> = None;
        let format_at = |r: usize| -> Option<&str> {
            match sheet.rows.get(r).and_then(|row| row.get(c)) {
                Some(OutCell::Number { format: Some(f), .. } | OutCell::Formula { format: Some(f), .. }) => Some(f.as_str()),
                _ => None,
            }
        };
        for r in 0..=sheet.rows.len() {
            let f = if r < sheet.rows.len() { format_at(r) } else { None };
            if f != current {
                if let Some(code) = current {
                    let range = range_a1(start as u32, c as u32, r as u32 - 1, c as u32);
                    run(doc, "home.numberFormat", json!({ "range": range, "code": code }))?;
                }
                current = f;
                start = r;
            }
        }
    }
    for m in &sheet.merges {
        let [r, c, rows, cs] = *m;
        if rows.max(1) * cs.max(1) > 1 {
            run(doc, "home.mergeCells", json!({ "range": range_a1(r, c, r + rows.max(1) - 1, c + cs.max(1) - 1) }))?;
        }
    }
    let last_col = cols - 1;
    for r in (0..sheet.header_rows).chain(sheet.bold_rows.iter().copied()) {
        run(doc, "home.bold", json!({ "range": range_a1(r, 0, r, last_col), "on": true }))?;
    }
    if sheet.header_rows > 0 {
        run(doc, "view.freezePanes", json!({ "cell": a1(sheet.header_rows, 0) }))?;
        let last_row = (sheet.rows.len() as u32).saturating_sub(sheet.footer_rows + 1).max(sheet.header_rows - 1);
        if sheet.filter {
            run(doc, "data.filter", json!({ "range": range_a1(sheet.header_rows - 1, 0, last_row, last_col) }))?;
        }
    }
    run(doc, "home.autofitColumnWidth", json!({ "cols": format!("{}:{}", col_name(0), col_name(last_col)) }))?;
    Ok(())
}

fn col_name(col: u32) -> String {
    gridcraft_engine::core::col_to_letters(col)
}

/// A number format code with `decimals` places and thousands grouping (`#,##0.00`); Turkish
/// Excel and the app show it as "1.234,56".
pub fn number_format(decimals: u32) -> String {
    let d = decimals.min(10) as usize;
    if d == 0 { "#,##0".to_string() } else { format!("#,##0.{}", "0".repeat(d)) }
}

// ---------------------------------------------------------------------------------------------
// Tables from documents

/// A table read out of a document: `rows`×`cols` cell texts row by row (cells under a merged
/// area are empty) and its merged areas `[row, col, rows, cols]`.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct DocTable {
    pub rows: u32,
    pub cols: u32,
    pub cells: Vec<String>,
    pub merges: Vec<[u32; 4]>,
}

/// What a table cell's text becomes in a sheet: a number when it reads as one the Turkish way
/// ("1.234,56", "%20", "12,5 ₺", "-3", "1.250 TL"), with a format that shows it as written;
/// otherwise the text itself.
pub fn table_cell(text: &str) -> OutCell {
    let t = text.trim();
    if t.is_empty() {
        return OutCell::Empty;
    }
    match parse_turkish_number(t) {
        Some((value, format)) => OutCell::Number { value, format },
        None => OutCell::Text(text.trim_end_matches(['\n', '\r']).to_string()),
    }
}

/// Currency marks a Turkish table writes before or after an amount, and how a format shows them.
const CURRENCIES: [(&str, &str); 7] = [("₺", "₺"), ("TL", "TL"), ("TRY", "TRY"), ("€", "€"), ("$", "$"), ("EUR", "EUR"), ("USD", "USD")];

/// A Turkish-written number and its format code; None when `t` is not one. Reads through the
/// spreadsheet's Turkish input rules ([`crate::turkish::number_to_engine`]), so a table cell
/// becomes the number the person would get typing it into a cell.
pub fn parse_turkish_number(t: &str) -> Option<(f64, Option<String>)> {
    let t = t.trim().replace(['\u{a0}', '\u{202f}'], " ");
    let mut body = t.as_str();
    let mut currency: Option<&str> = None;
    for (mark, shown) in CURRENCIES {
        if let Some(rest) = body.strip_suffix(mark) {
            body = rest.trim_end();
            currency = Some(shown);
            break;
        }
        if let Some(rest) = body.strip_prefix(mark) {
            body = rest.trim_start();
            currency = Some(shown);
            break;
        }
    }
    let body = body.replace(' ', "");
    if body.is_empty() {
        return None;
    }
    let percent = body.starts_with('%') || body.starts_with("-%") || body.ends_with('%');
    if percent && currency.is_some() {
        return None;
    }
    let engine = match crate::turkish::number_to_engine(&body) {
        Some(e) => e,
        // Plain digits are left as typed by the Turkish rules; a leading zero ("0532…", "007")
        // is a code, not a number.
        None => {
            let digits = body.strip_prefix('-').unwrap_or(&body);
            if digits.is_empty() || !digits.bytes().all(|b| b.is_ascii_digit()) || (digits.len() > 1 && digits.starts_with('0')) || digits.len() > 15
            {
                return None;
            }
            body.clone()
        }
    };
    let (number, is_percent) = match engine.strip_suffix('%') {
        Some(n) => (n, true),
        None => (engine.as_str(), false),
    };
    let value: f64 = number.parse().ok().filter(|v: &f64| v.is_finite())?;
    let decimals = number.split_once('.').map_or(0, |(_, f)| f.len()) as u32;
    let grouped = body.contains('.');
    let format = if is_percent {
        Some(if decimals == 0 { "0%".to_string() } else { format!("0.{}%", "0".repeat(decimals.min(10) as usize)) })
    } else if let Some(cur) = currency {
        Some(format!("{} \"{cur}\"", number_format(decimals)))
    } else if grouped || decimals > 0 {
        Some(number_format(decimals))
    } else {
        None
    };
    Some((if is_percent { value / 100.0 } else { value }, format))
}

/// A sheet named `name` holding `table`: its cell texts (Turkish numbers as numbers) and its
/// merged areas; the first row bold as a header.
pub fn table_sheet(name: &str, table: &DocTable) -> OutSheet {
    let cols = table.cols as usize;
    let rows: Vec<Vec<OutCell>> = (0..table.rows as usize)
        .map(|r| (0..cols).map(|c| table.cells.get(r * cols + c).map(|t| table_cell(t)).unwrap_or(OutCell::Empty)).collect())
        .collect();
    let in_table = |m: &&[u32; 4]| m[0] < table.rows && m[1] < table.cols && m[0] + m[2].max(1) <= table.rows && m[1] + m[3].max(1) <= table.cols;
    OutSheet {
        name: name.to_string(),
        rows,
        bold_rows: vec![0],
        merges: table.merges.iter().filter(in_table).copied().collect(),
        ..Default::default()
    }
}

/// `table` as a new XLSX workbook with one sheet called `sheet`.
pub fn table_xlsx(sheet: &str, table: &DocTable) -> Result<Vec<u8>, GridError> {
    if table.rows == 0 || table.cols == 0 {
        return Err(GridError::Save("the table is empty".into()));
    }
    workbook_xlsx(&[table_sheet(sheet, table)])
}

// ---------------------------------------------------------------------------------------------
// Measurements

/// One measurement as a row of the "Ölçümler" sheet. Lengths are in the export's length unit,
/// `area_m2` in square metres (dönüm and hectare are worked out from it).
#[derive(Debug, Clone, Default, PartialEq)]
pub struct MeasureRow {
    pub no: u32,
    pub name: String,
    /// The kind as the person reads it ("Mesafe").
    pub kind: String,
    /// The PDF page (1-based); None in a drawing.
    pub page: Option<u32>,
    /// The main result ("Değer") and its unit ("m", "°", "%").
    pub value: Option<f64>,
    pub unit: String,
    pub value_decimals: u32,
    /// The value is a length that adds up with the other lengths (distance, chain).
    pub is_length: bool,
    pub area_m2: Option<f64>,
    pub perimeter: Option<f64>,
    pub scale: String,
    pub points_text: String,
    /// Points in drawing units (or paper millimetres): x, y and z when known.
    pub points: Vec<(f64, f64, Option<f64>)>,
}

/// The words of the measurement workbook, in the app's language.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct MeasureWords {
    pub sheet: String,
    pub points_sheet: String,
    pub no: String,
    pub name: String,
    pub kind: String,
    pub page: String,
    pub value: String,
    pub unit: String,
    pub area_m2: String,
    pub donum: String,
    pub hectare: String,
    pub perimeter: String,
    pub scale: String,
    pub points: String,
    pub total: String,
    pub point_no: String,
    pub x: String,
    pub y: String,
    pub z: String,
}

/// The measurements of one drawing or PDF to export.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct MeasureExport {
    pub words: MeasureWords,
    /// Add the "Sayfa" column (PDF).
    pub with_pages: bool,
    /// Decimal places of lengths and m².
    pub decimals: u32,
    /// Decimal places of the points' coordinates.
    pub point_decimals: u32,
    pub rows: Vec<MeasureRow>,
}

/// The measurements as an XLSX workbook: the sheet "Ölçümler" (a bold, frozen, filtered header,
/// one row per measurement, real numbers, a totals row of SUM formulas) and the sheet "Noktalar"
/// with one row per point.
pub fn measurements_xlsx(e: &MeasureExport) -> Result<Vec<u8>, GridError> {
    workbook_xlsx(&measurement_sheets(e))
}

/// The two sheets of [`measurements_xlsx`].
pub fn measurement_sheets(e: &MeasureExport) -> [OutSheet; 2] {
    let w = &e.words;
    let num = |v: Option<f64>, decimals: u32| match v {
        Some(v) if v.is_finite() => OutCell::Number { value: v, format: Some(number_format(decimals)) },
        _ => OutCell::Empty,
    };
    let text = |s: &str| if s.is_empty() { OutCell::Empty } else { OutCell::Text(s.to_string()) };
    let mut header = vec![w.no.clone(), w.name.clone(), w.kind.clone()];
    if e.with_pages {
        header.push(w.page.clone());
    }
    header.extend([&w.value, &w.unit, &w.area_m2, &w.donum, &w.hectare, &w.perimeter, &w.scale, &w.points].map(String::clone));
    // Column indexes after the optional page column.
    let shift = u32::from(e.with_pages);
    let (kind_col, value_col, area_col, perimeter_col) = (2, 3 + shift, 5 + shift, 8 + shift);
    let d = e.decimals.min(10);
    let mut rows = vec![header.iter().map(|h| OutCell::Text(h.clone())).collect::<Vec<_>>()];
    for m in &e.rows {
        let mut row = vec![OutCell::Number { value: m.no as f64, format: None }, text(&m.name), text(&m.kind)];
        if e.with_pages {
            row.push(m.page.map_or(OutCell::Empty, |p| OutCell::Number { value: p as f64, format: None }));
        }
        let area = m.area_m2.filter(|a| a.is_finite());
        row.extend([
            num(m.value, m.value_decimals),
            text(&m.unit),
            num(area, d),
            num(area.map(|a| a / 1000.0), d.max(3)),
            num(area.map(|a| a / 10_000.0), d.max(4)),
            num(m.perimeter, d),
            text(&m.scale),
            text(&m.points_text),
        ]);
        rows.push(row);
    }
    let first = 2; // 1-based row of the first measurement
    let last = rows.len() as u32; // 1-based row of the last one
    let mut footer_rows = 0;
    if !e.rows.is_empty() {
        let span = |c: u32| format!("{}{first}:{}{last}", col_name(c), col_name(c));
        let mut total = vec![OutCell::Empty; header.len()];
        total[1] = OutCell::Text(w.total.clone());
        // Lengths add up by kind (a distance and a chain are lengths; an angle is not).
        let mut length_kinds: Vec<&str> =
            e.rows.iter().filter(|m| m.is_length && m.value.is_some_and(f64::is_finite)).map(|m| m.kind.as_str()).collect();
        length_kinds.sort_unstable();
        length_kinds.dedup();
        if !length_kinds.is_empty() {
            let parts: Vec<String> =
                length_kinds.iter().map(|k| format!("SUMIF({},\"{}\",{})", span(kind_col), k.replace('"', "\"\""), span(value_col))).collect();
            let decimals = e.rows.iter().filter(|m| m.is_length).map(|m| m.value_decimals).max().unwrap_or(d);
            total[value_col as usize] = OutCell::Formula { formula: format!("={}", parts.join("+")), format: Some(number_format(decimals)) };
        }
        if e.rows.iter().any(|m| m.area_m2.is_some_and(f64::is_finite)) {
            for (c, dec) in [(area_col, d), (area_col + 1, d.max(3)), (area_col + 2, d.max(4))] {
                total[c as usize] = OutCell::Formula { formula: format!("=SUM({})", span(c)), format: Some(number_format(dec)) };
            }
        }
        if e.rows.iter().any(|m| m.perimeter.is_some_and(f64::is_finite)) {
            total[perimeter_col as usize] = OutCell::Formula { formula: format!("=SUM({})", span(perimeter_col)), format: Some(number_format(d)) };
        }
        rows.push(total);
        footer_rows = 1;
    }
    let total_row = rows.len() as u32 - 1;
    let measurements = OutSheet {
        name: w.sheet.clone(),
        rows,
        header_rows: 1,
        filter: true,
        footer_rows,
        bold_rows: if footer_rows > 0 { vec![total_row] } else { Vec::new() },
        merges: Vec::new(),
    };

    let with_z = e.rows.iter().any(|m| m.points.iter().any(|p| p.2.is_some()));
    let mut point_header = vec![w.no.clone(), w.name.clone(), w.point_no.clone(), w.x.clone(), w.y.clone()];
    if with_z {
        point_header.push(w.z.clone());
    }
    let pd = e.point_decimals.min(10);
    let mut point_rows = vec![point_header.into_iter().map(OutCell::Text).collect::<Vec<_>>()];
    for m in &e.rows {
        for (i, p) in m.points.iter().enumerate() {
            let mut row = vec![
                OutCell::Number { value: m.no as f64, format: None },
                text(&m.name),
                OutCell::Number { value: (i + 1) as f64, format: None },
                num(Some(p.0), pd),
                num(Some(p.1), pd),
            ];
            if with_z {
                row.push(num(p.2, pd));
            }
            point_rows.push(row);
        }
    }
    let points = OutSheet { name: w.points_sheet.clone(), rows: point_rows, header_rows: 1, filter: true, ..Default::default() };
    [measurements, points]
}
