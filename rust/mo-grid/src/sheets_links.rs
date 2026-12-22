//! What the sheet tabs and a cell's hyperlink need to be shown: each sheet's name, whether it is
//! hidden and its tab colour, and the links of a sheet with what kind of place each one goes to.
//! Changes still go through GridCraft's commands (`sheet.move`, `sheet.hide`, `sheet.tabColor`,
//! `insert.link`…); following a link inside the workbook is the engine's own `edit.goTo`.

use gridcraft_engine::links::{LinkKind, classify};
use gridcraft_engine::model::Visibility;

use crate::{GridDoc, GridError};

/// A sheet as its tab shows it.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct SheetInfo {
    pub name: String,
    /// Hidden (Excel's Hide Sheet, or "very hidden" by a macro): listed under Unhide.
    pub hidden: bool,
    /// The tab's colour as 0xAARRGGBB; 0 for none.
    pub tab_color: u32,
}

/// A cell's hyperlink.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct CellLink {
    pub row: u32,
    pub col: u32,
    /// Where it goes, as the file has it ("https://…", "mailto:…", "Sheet2!A1", "Book.xlsx").
    pub target: String,
    /// The text shown when pointing at it in Excel; empty for none.
    pub tooltip: String,
    /// 0: a place in this workbook (a cell, a range, a name); 1: a web or e-mail address
    /// (`http`, `https`, `mailto` only), opened only after the person taps it; 2: anything else
    /// (another file, `file:`, `javascript:`…), never opened.
    pub kind: u8,
}

/// Where following a link inside the workbook went: the sheet and the selected range.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct LinkPlace {
    pub sheet: u32,
    pub row: u32,
    pub col: u32,
    pub end_row: u32,
    pub end_col: u32,
}

/// What kind of place `target` is (see [`CellLink::kind`]); `external` is the file's own word
/// that the link leaves the workbook (a bare file name reads like a defined name).
pub fn link_kind(target: &str, external: bool) -> u8 {
    match classify(target) {
        LinkKind::Internal(_) if external && !target.trim_start().starts_with('#') => 2,
        LinkKind::Internal(_) => 0,
        LinkKind::External(_) => 1,
        LinkKind::Refused(_) => 2,
    }
}

impl GridDoc {
    /// Every sheet in tab order, hidden ones too.
    pub fn sheet_infos(&self) -> Vec<SheetInfo> {
        let wb = self.wb();
        wb.sheets
            .iter()
            .map(|sh| SheetInfo {
                name: sh.name.clone(),
                hidden: sh.visibility != Visibility::Visible,
                tab_color: sh
                    .tab_color
                    .and_then(|c| c.resolve(&wb.theme))
                    .map_or(0, |[r, g, b]| 0xFF00_0000 | u32::from(r) << 16 | u32::from(g) << 8 | u32::from(b)),
            })
            .collect()
    }

    /// The hyperlinks of `sheet`, row by row.
    pub fn links(&self, sheet: u32) -> Result<Vec<CellLink>, GridError> {
        let sh = self.wb().sheets.get(sheet as usize).ok_or(GridError::NoSheet(sheet))?;
        Ok(sh
            .hyperlinks
            .iter()
            .map(|(at, h)| CellLink {
                row: at.row,
                col: at.col,
                target: h.target.clone(),
                tooltip: h.tooltip.clone().unwrap_or_default(),
                kind: link_kind(&h.target, h.external),
            })
            .collect())
    }

    /// Follows a link to a place in this workbook with GridCraft's `edit.goTo` (which selects
    /// it and shows its sheet) and says where that is. Web and e-mail addresses and other files
    /// are refused: the app opens an address itself, only when the person asks.
    pub fn follow_link(&mut self, target: &str) -> Result<LinkPlace, GridError> {
        let reference = match classify(target) {
            LinkKind::Internal(r) => r.trim_start_matches('#').to_string(),
            LinkKind::External(_) => return Err(GridError::Command("a web or e-mail address is not a place in the workbook".into())),
            LinkKind::Refused(why) => return Err(GridError::Command(why)),
        };
        if reference.is_empty() {
            return Err(GridError::Command("the link goes nowhere".into()));
        }
        self.execute("edit.goTo", &serde_json::json!({ "reference": reference }).to_string())?;
        let sheet = self.wb().active_sheet() as u32;
        let selection = &self.session.documents()[0].selection;
        let area = selection.ranges.iter().find(|r| r.contains(selection.active)).copied();
        let (end_row, end_col) = area.map_or((selection.active.row, selection.active.col), |r| (r.end.row, r.end.col));
        // The cell the range starts at is the one shown selected, as Excel does after Go To.
        let (row, col) = area.map_or((selection.active.row, selection.active.col), |r| (r.start.row, r.start.col));
        Ok(LinkPlace { sheet, row, col, end_row, end_col })
    }
}
