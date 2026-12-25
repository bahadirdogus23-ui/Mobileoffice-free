//! Data tools over GridCraft's own commands: sorting the table around a cell by several keys,
//! column filters with conditions, find and replace with options, validation rules read back for
//! editing and checked on entry, a PDF made without touching the workbook, and the error a cell
//! shows. Every change still goes through [`GridDoc::execute`]; this file only works out the
//! parameters (Turkish values in the engine's form) and reads what the commands cannot report.

use gridcraft_engine::core::date::datetime_from_serial;
use gridcraft_engine::core::parse::parse_input;
use gridcraft_engine::core::{RangeRef, Value, col_to_letters};
use gridcraft_engine::model::{CfOperator, ErrorStyle, ValidationKind, Workbook};
use gridcraft_engine::{DocState, Trust, display};

use crate::turkish::{from_engine, to_engine, value_to_engine};
use crate::{CellHit, GridDoc, GridError, collation_key, find_folded, fold_chars, locale, new_session, photos, replace_folded, search_fold};

/// One level of a sort: a column of the sheet (0-based) and its order.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct SortKey {
    pub col: u32,
    pub descending: bool,
}

/// How Find and Replace look: case as typed, the whole cell only, formulas as written (else the
/// values shown), every sheet (else the active one).
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct FindOptions {
    pub match_case: bool,
    pub whole_cell: bool,
    pub formulas: bool,
    pub workbook: bool,
}

/// A data validation rule as the rule dialog shows it: the engine's names for `kind`,
/// `operator` and `error_style`; the limits as the person would type them (Turkish numbers,
/// dates day first, a literal list without its quotes).
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct ValidationRule {
    /// The ranges the rule covers, as A1 text separated by spaces.
    pub ranges: String,
    pub kind: String,
    pub operator: String,
    pub formula1: String,
    pub formula2: String,
    pub ignore_blank: bool,
    pub input_title: String,
    pub input_message: String,
    pub error_style: String,
    pub error_title: String,
    pub error_message: String,
}

/// Why a typed value does not pass a cell's validation rule; `stop` refuses it (Excel's Stop),
/// otherwise it is only a warning.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct InputRefusal {
    pub title: String,
    pub message: String,
    pub stop: bool,
}

impl GridDoc {
    /// Which sheets are hidden (Excel's Hide, or hidden by a macro), in tab order.
    pub fn hidden_sheets(&self) -> Vec<bool> {
        self.wb().sheets.iter().map(|sh| sh.visibility != gridcraft_engine::model::Visibility::Visible).collect()
    }

    /// The block of filled cells around (`row`, `col`) of the active sheet, as Excel's current
    /// region (Ctrl+Shift+8): [first row, first column, last row, last column]. A lone empty cell
    /// is its own region.
    pub fn current_region(&self, row: u32, col: u32) -> [u32; 4] {
        let wb = self.wb();
        let Some(sh) = wb.sheets.get(wb.active_sheet()) else { return [row, col, row, col] };
        let r = gridcraft_engine::selection::current_region(sh, gridcraft_engine::cell(row, col));
        [r.start.row, r.start.col, r.end.row, r.end.col]
    }

    /// Sorts `range` ("A1:D20") of the active sheet by `keys` with GridCraft's `data.sort`;
    /// `header` keeps the first row on top (None: the engine guesses, as Excel does). Turkish
    /// text follows the Turkish alphabet when Turkish is on.
    pub fn sort_range(&mut self, range: &str, header: Option<bool>, keys: &[SortKey]) -> Result<(), GridError> {
        let r = RangeRef::parse(range).ok_or_else(|| GridError::Command(format!("data.sort: not a range: {range}")))?;
        if keys.is_empty() {
            return Ok(());
        }
        // The engine takes 64 levels; each Turkish key may take two.
        if keys.len() > 32 {
            return Err(GridError::Command("data.sort: too many sort levels".into()));
        }
        let mut levels = Vec::new();
        for k in keys {
            let column = col_to_letters(k.col);
            let order = if k.descending { "desc" } else { "asc" };
            if self.turkish {
                let mut texts = self.column_texts(r, k.col);
                if !texts.is_empty() {
                    // The engine orders text by code point (Ç and Ş after Z); a list in Turkish
                    // order sorts the text, and a plain key after it sorts numbers among themselves.
                    texts.sort_by_key(|t| collation_key(t));
                    texts.dedup_by(|a, b| a.to_lowercase() == b.to_lowercase());
                    levels.push(serde_json::json!({ "column": column, "order": order, "customList": texts }));
                }
            }
            levels.push(serde_json::json!({ "column": column, "order": order }));
        }
        let mut params = serde_json::json!({ "range": r.a1(), "keys": levels });
        if let Some(h) = header {
            params["header"] = h.into();
        }
        self.execute("data.sort", &params.to_string()).map(|_| ())
    }

    /// The texts of column `col` within `r` on the active sheet.
    fn column_texts(&self, r: RangeRef, col: u32) -> Vec<String> {
        let wb = self.wb();
        let Some(sh) = wb.sheets.get(wb.active_sheet()) else { return Vec::new() };
        (r.start.row..=r.end.row)
            .filter_map(|row| match sh.value(gridcraft_engine::cell(row, col)) {
                Value::Text(t) => Some(t.to_string()),
                _ => None,
            })
            .collect()
    }

    /// Sorts the table around (`row`, `col`) of the active sheet (its current region; a header
    /// row stays on top) by column `col`. False when there is nothing to sort there.
    pub fn sort_column(&mut self, row: u32, col: u32, ascending: bool) -> Result<bool, GridError> {
        let [r0, c0, r1, c1] = self.current_region(row, col);
        if r1 <= r0 {
            return Ok(false);
        }
        let range = RangeRef::new(gridcraft_engine::cell(r0, c0), gridcraft_engine::cell(r1, c1)).a1();
        self.sort_range(&range, None, &[SortKey { col, descending: !ascending }])?;
        Ok(true)
    }

    /// What the person typed (a number, a date, a percentage, a formula) as the engine reads it
    /// in a rule, a condition or a filter: a number as plain digits with a decimal point, a date
    /// or time as its serial number, a formula with English names; other text as typed.
    pub fn engine_value(&self, text: &str) -> String {
        let t = text.trim();
        if t.starts_with('=') {
            return if self.turkish { to_engine(t) } else { t.to_string() };
        }
        let typed = if self.turkish { value_to_engine(t) } else { t.to_string() };
        match parse_input(&typed, self.wb().date_system).value {
            Value::Number(n) if n.is_finite() => n.to_string(),
            _ => t.to_string(),
        }
    }

    /// A limit of a rule as the person types it: [`GridDoc::engine_value`] turned back (Turkish
    /// numbers, a date day first for a date rule, a time for a time rule).
    fn shown_limit(&self, wb: &Workbook, kind: ValidationKind, f: &str) -> String {
        let n = f.trim().parse::<f64>().ok();
        match (kind, n) {
            (ValidationKind::Date, Some(n)) => {
                if let Some(d) = datetime_from_serial(wb.date_system, n) {
                    return format!("{:02}.{:02}.{:04}", d.day, d.month, d.year);
                }
            }
            (ValidationKind::Time, Some(n)) => {
                if let Some(d) = datetime_from_serial(wb.date_system, n) {
                    return format!("{:02}:{:02}", d.hour, d.minute);
                }
            }
            _ => {}
        }
        if f.is_empty() {
            return String::new();
        }
        let formula = format!("={f}");
        let shown = if self.turkish { from_engine(&formula) } else { formula };
        // A plain number needs no "=", a formula keeps it.
        let body = shown.trim_start_matches('=');
        if n.is_some() || body.starts_with('"') { body.to_string() } else { shown }
    }

    /// The validation rule of cell (`row`, `col`) on the active sheet, if it has one.
    pub fn validation_at(&self, row: u32, col: u32) -> Option<ValidationRule> {
        let wb = self.wb();
        let sh = wb.sheets.get(wb.active_sheet())?;
        let at = gridcraft_engine::cell(row, col);
        let v = sh.validations.iter().find(|v| v.ranges.iter().any(|r| r.contains(at)))?;
        let kind = match v.kind {
            ValidationKind::Any => "any",
            ValidationKind::Whole => "whole",
            ValidationKind::Decimal => "decimal",
            ValidationKind::List => "list",
            ValidationKind::Date => "date",
            ValidationKind::Time => "time",
            ValidationKind::TextLength => "textLength",
            ValidationKind::Custom => "custom",
        };
        let operator = match v.op {
            CfOperator::Between => "between",
            CfOperator::NotBetween => "notBetween",
            CfOperator::Equal => "equal",
            CfOperator::NotEqual => "notEqual",
            CfOperator::Greater => "greater",
            CfOperator::Less => "less",
            CfOperator::GreaterOrEqual => "greaterOrEqual",
            CfOperator::LessOrEqual => "lessOrEqual",
        };
        let formula1 = if v.kind == ValidationKind::List {
            // A literal list without its quotes ("a,b"); a range or a name as a formula.
            match v.f1.trim().strip_prefix('"').and_then(|x| x.strip_suffix('"')) {
                Some(body) => body.replace("\"\"", "\""),
                None => format!("={}", v.f1.trim_start_matches('=')),
            }
        } else {
            self.shown_limit(wb, v.kind, &v.f1)
        };
        Some(ValidationRule {
            ranges: v.ranges.iter().map(RangeRef::a1).collect::<Vec<_>>().join(" "),
            kind: kind.into(),
            operator: operator.into(),
            formula1,
            formula2: v.f2.as_deref().map(|f| self.shown_limit(wb, v.kind, f)).unwrap_or_default(),
            ignore_blank: v.allow_blank,
            input_title: if v.show_input { v.input_title.clone() } else { String::new() },
            input_message: if v.show_input { v.input_message.clone() } else { String::new() },
            error_style: match v.error_style {
                ErrorStyle::Stop => "stop",
                ErrorStyle::Warning => "warning",
                ErrorStyle::Information => "information",
            }
            .into(),
            error_title: v.error_title.clone(),
            error_message: v.error_message.clone(),
        })
    }

    /// Whether `input` typed into (`row`, `col`) of the active sheet breaks the cell's
    /// validation rule (GridCraft's `data.validate`): None when it passes, has no rule, or is a
    /// formula (Excel checks a formula's result, which is not known yet).
    pub fn validate_input(&mut self, row: u32, col: u32, input: &str) -> Option<InputRefusal> {
        if input.starts_with('=') || self.validation_at(row, col).is_none() {
            return None;
        }
        let typed = if self.turkish { value_to_engine(input) } else { input.to_string() };
        let params = serde_json::json!({ "cell": gridcraft_engine::cell(row, col).a1(), "input": typed });
        let out: serde_json::Value = serde_json::from_str(&self.execute("data.validate", &params.to_string()).ok()?).ok()?;
        if out.get("ok").and_then(serde_json::Value::as_bool) != Some(false) {
            return None;
        }
        let text = |k: &str| out.get(k).and_then(serde_json::Value::as_str).unwrap_or("").to_string();
        Some(InputRefusal { title: text("title"), message: text("message"), stop: text("style") == "Stop" })
    }

    /// The error cell (`row`, `col`) of `sheet` holds, as the engine names it ("#DIV/0!", "#N/A"),
    /// or None when it holds no error.
    pub fn cell_error(&self, sheet: u32, row: u32, col: u32) -> Result<Option<String>, GridError> {
        let sh = self.wb().sheets.get(sheet as usize).ok_or(GridError::NoSheet(sheet))?;
        Ok(match sh.value(gridcraft_engine::cell(row, col)) {
            v @ Value::Error(_) => Some(v.display()),
            _ => None,
        })
    }

    /// Puts a filter on the used area when the active sheet has none. False when there is no
    /// table to filter (fewer than two rows).
    pub(crate) fn ensure_filter(&mut self) -> Result<bool, GridError> {
        let sheet = self.active_sheet();
        if self.wb().sheets.get(sheet as usize).ok_or(GridError::NoSheet(sheet))?.autofilter.is_some() {
            return Ok(true);
        }
        let used = self.used_size(sheet)?;
        if used.rows < 2 || used.cols == 0 {
            return Ok(false);
        }
        let last = gridcraft_engine::cell(used.rows - 1, used.cols - 1).a1();
        self.execute("data.filter", &serde_json::json!({ "range": format!("A1:{last}") }).to_string())?;
        Ok(true)
    }

    /// Filters column `col` of the active sheet by a condition: `rule` is GridCraft's
    /// `data.filterBy` without `column` (`{"custom": {"op": ">", "value": "10", "op2"?, "value2"?,
    /// "and"?}}`, `{"top": {"count": 10, "bottom"?, "percent"?}}`, `{"aboveAverage": true}`).
    /// Values compared as numbers are typed the way the person types them (Turkish numbers,
    /// dates day first) and read here.
    pub fn filter_rule(&mut self, col: u32, rule: &str) -> Result<(), GridError> {
        let mut p: serde_json::Value = serde_json::from_str(rule).map_err(|e| GridError::Command(format!("data.filterBy: {e}")))?;
        if !self.ensure_filter()? {
            return Ok(());
        }
        if let Some(custom) = p.get_mut("custom").and_then(serde_json::Value::as_object_mut) {
            for (op, value) in [("op", "value"), ("op2", "value2")] {
                let compares = custom.get(op).and_then(serde_json::Value::as_str).is_some_and(|o| matches!(o, "=" | "<>" | ">" | "<" | ">=" | "<="));
                let typed = custom.get(value).and_then(serde_json::Value::as_str).map(str::to_string);
                if let (true, Some(t)) = (compares, typed) {
                    // Wildcards stay text ("=Ank*").
                    if !t.contains(['*', '?']) {
                        custom.insert(value.into(), self.engine_value(&t).into());
                    }
                }
            }
        }
        p["column"] = col_to_letters(col).into();
        self.execute("data.filterBy", &p.to_string()).map(|_| ())
    }

    /// The cells whose text matches `query` as `options` say, sheet by sheet and row by row.
    /// Without case or whole-cell matching, case, accents and the dotted and dotless i are
    /// ignored ([`search_fold`]).
    pub fn find_cells_with(&self, query: &str, options: &FindOptions) -> Result<Vec<CellHit>, GridError> {
        let q = query.trim();
        let needle: Vec<char> = if options.match_case { q.chars().collect() } else { search_fold(q) };
        if needle.is_empty() {
            return Ok(Vec::new());
        }
        let wb = self.wb();
        let sheets: Vec<u32> = if options.workbook { (0..wb.sheets.len() as u32).collect() } else { vec![self.active_sheet()] };
        let mut hits = Vec::new();
        for si in sheets {
            let sh = wb.sheets.get(si as usize).ok_or(GridError::NoSheet(si))?;
            let used = self.used_size(si)?;
            for r in 0..used.rows {
                for c in 0..used.cols {
                    let cell = gridcraft_engine::cell(r, c);
                    let text = if options.formulas {
                        self.edit_text(si, r, c)?
                    } else {
                        let text = display::cell_text(wb, sh, cell);
                        if self.turkish { locale::shown(wb, sh, cell, text) } else { text }
                    };
                    if text.is_empty() {
                        continue;
                    }
                    let hay: Vec<char> = if options.match_case { text.chars().collect() } else { search_fold(&text) };
                    let found = if options.whole_cell { hay == needle } else { find_folded(&hay, &needle).is_some() };
                    if found {
                        hits.push(CellHit { sheet: si, row: r, col: c });
                    }
                }
            }
        }
        Ok(hits)
    }

    /// Replaces `find` with `with` as `options` say in the cells' typed text (in formulas too
    /// when `options.formulas`), each through `cell.set`. Without `match_case` case is ignored
    /// the Turkish way. A cell whose new text the engine refuses (a formula broken by the
    /// replacement) is left as it was. Returns how many cells changed.
    pub fn replace_all_with(&mut self, find: &str, with: &str, options: &FindOptions) -> Result<u32, GridError> {
        let needle: Vec<char> = if options.match_case { find.chars().collect() } else { fold_chars(find) };
        if needle.is_empty() {
            return Ok(0);
        }
        let active = self.active_sheet();
        let sheets: Vec<u32> = if options.workbook { (0..self.wb().sheets.len() as u32).collect() } else { vec![active] };
        let mut changes: Vec<(u32, u32, u32, String)> = Vec::new();
        for si in sheets {
            let used = self.used_size(si)?;
            for r in 0..used.rows {
                for c in 0..used.cols {
                    let typed = self.edit_text(si, r, c)?;
                    if typed.is_empty() || (typed.starts_with('=') && !options.formulas) {
                        continue;
                    }
                    let replaced = if options.whole_cell {
                        let hay: Vec<char> = if options.match_case { typed.chars().collect() } else { fold_chars(&typed) };
                        if hay == needle { with.to_string() } else { typed.clone() }
                    } else if options.match_case {
                        typed.replace(find, with)
                    } else {
                        replace_folded(&typed, &needle, with)
                    };
                    if replaced != typed {
                        changes.push((si, r, c, replaced));
                    }
                }
            }
        }
        let mut changed = 0;
        for (si, r, c, text) in &changes {
            self.set_active_sheet(*si)?;
            if self.set_input(*r, *c, text).is_ok() {
                changed += 1;
            }
        }
        self.set_active_sheet(active)?;
        Ok(changed)
    }

    /// The workbook as a PDF with `page_setup` and `margins` (GridCraft's `pageLayout.pageSetup`
    /// and `pageLayout.margins` parameters) put on `sheets` first, as [`GridDoc::export_pdf`]
    /// makes it. The workbook itself is left exactly as it was: the setup goes on a copy in a
    /// session of its own, so making a PDF never changes what "Save" writes.
    pub fn export_pdf_with(
        &self,
        sheets: &[u32],
        page_setup: &str,
        margins: &str,
        all_sheets: bool,
        range: Option<&str>,
        fit_to_page: bool,
    ) -> Result<Vec<u8>, GridError> {
        let copy: Workbook = (**self.wb()).clone();
        let active = copy.active_sheet() as u32;
        let mut session = new_session();
        session.add_document(DocState::from_saved(copy, None, "pdf".into(), Trust::FromFile));
        let mut scratch = GridDoc {
            session,
            warnings: Vec::new(),
            truncated: Vec::new(),
            strings_kept: None,
            unread_sheets: Vec::new(),
            skipped_parts: Vec::new(),
            losses: Vec::new(),
            turkish: self.turkish,
            csv_source: None,
            seen: None,
            caches: Default::default(),
        };
        for &s in sheets {
            scratch.set_active_sheet(s)?;
            scratch.execute("pageLayout.pageSetup", page_setup)?;
            scratch.execute("pageLayout.margins", margins)?;
        }
        scratch.set_active_sheet(active)?;
        photos::for_pdf(&mut scratch.session, (!all_sheets).then_some(active as usize));
        scratch.export_pdf(all_sheets, range, fit_to_page)
    }
}
