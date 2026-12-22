//! What an edit changed, so that the app reads again only that (WP5).
//!
//! GridCraft keeps the workbook copy-on-write: every command that changes something replaces
//! the `Arc` of the workbook, of the sheets it touched and of the 64-row cell bands it wrote
//! (its undo history shares the rest). Comparing the workbook with the one the app last read
//! therefore finds what changed, whatever command (or several) ran in between, recalculation
//! included, without a list of commands that could fall behind the engine.

use std::collections::BTreeMap;
use std::sync::Arc;

use gridcraft_engine::model::{LineInfo, Sheet, Workbook};

use crate::GridDoc;

/// At most this many changed areas are listed; past it every cell counts as changed.
const MAX_AREAS: usize = 256;

/// What changed in the workbook since [`GridDoc::changes`] was last called, as it concerns the
/// sheet the app shows. Several flags can be set at once; none set means nothing changed.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct Changes {
    /// Sheets were added, removed, moved, renamed, hidden or recoloured: read everything again.
    pub sheets: bool,
    /// Some cells of the shown sheet changed (value, formula result or format): see [`Changes::areas`].
    pub cells: bool,
    /// Every cell of the shown sheet may look or read different (conditional formats, tables,
    /// row or column formats, Show Formulas, the theme…): [`Changes::areas`] is empty.
    pub all_cells: bool,
    /// Column widths or row heights (hidden lines included).
    pub sizes: bool,
    /// Frozen panes or zoom.
    pub view: bool,
    pub merges: bool,
    pub notes: bool,
    pub charts: bool,
    pub pictures: bool,
    pub links: bool,
    /// Cells of other sheets changed (charts may show them).
    pub other_sheets: bool,
    /// The changed cells of the shown sheet as (first row, first column, last row, last column),
    /// one rectangle per 64-row band they lie in, when [`Changes::cells`] and not
    /// [`Changes::all_cells`].
    pub areas: Vec<[u32; 4]>,
}

impl Changes {
    /// Everything, for when there is nothing to compare with.
    fn everything() -> Changes {
        Changes {
            sheets: true,
            cells: true,
            all_cells: true,
            sizes: true,
            view: true,
            merges: true,
            notes: true,
            charts: true,
            pictures: true,
            links: true,
            other_sheets: true,
            areas: Vec::new(),
        }
    }

    pub fn any(&self) -> bool {
        self.sheets
            || self.cells
            || self.all_cells
            || self.sizes
            || self.view
            || self.merges
            || self.notes
            || self.charts
            || self.pictures
            || self.links
            || self.other_sheets
    }
}

impl GridDoc {
    /// What changed since the last call (since opening, for the first), as it concerns `sheet`,
    /// which the app shows. The workbook as it is now becomes the one the next call compares with.
    pub fn changes(&mut self, sheet: u32) -> Changes {
        let now = self.wb().clone();
        match self.seen.replace(now.clone()) {
            Some(before) => compare(&before, &now, sheet as usize),
            None => Changes::everything(),
        }
    }
}

/// Compares two versions of a workbook, cheaply where they share their parts.
pub(crate) fn compare(a: &Workbook, b: &Workbook, sheet: usize) -> Changes {
    let mut out = Changes::default();
    if std::ptr::eq(a, b) {
        return out;
    }
    let tab = |s: &Sheet| (s.uid, s.name.clone(), s.visibility, s.tab_color);
    if a.sheets.len() != b.sheets.len() || a.sheets.iter().zip(&b.sheets).any(|(x, y)| !Arc::ptr_eq(x, y) && tab(x) != tab(y)) {
        return Changes::everything();
    }
    // Workbook-wide looks: styles are only ever added (a cell that uses a new one changed too).
    if a.theme != b.theme || a.date_system != b.date_system || b.styles.len() < a.styles.len() {
        out.cells = true;
        out.all_cells = true;
        out.charts = true;
    }
    for (i, (x, y)) in a.sheets.iter().zip(&b.sheets).enumerate() {
        if i != sheet && !Arc::ptr_eq(x, y) {
            out.other_sheets = true;
        }
    }
    if let (Some(x), Some(y)) = (a.sheets.get(sheet), b.sheets.get(sheet))
        && !Arc::ptr_eq(x, y)
    {
        compare_sheet(x, y, &mut out);
    }
    if out.all_cells {
        out.cells = true;
        out.areas.clear();
    }
    out
}

fn compare_sheet(a: &Sheet, b: &Sheet, out: &mut Changes) {
    // Every field is named, so that a field a new engine version adds fails to compile here
    // until it is decided what changing it means for the grid.
    let Sheet {
        name: _,
        uid: _,
        file_id: _,
        cells,
        cell_pictures,
        spill,
        spill_ranges,
        cols,
        rows,
        default_col_width,
        default_row_height,
        merges,
        freeze,
        tab_color: _,
        visibility: _,
        show_gridlines: _,
        show_headings: _,
        show_formulas,
        show_zeros,
        show_outline_symbols: _,
        summary_below: _,
        summary_right: _,
        right_to_left: _,
        zoom,
        cond_formats,
        validations: _,
        tables,
        autofilter: _,
        comments,
        hyperlinks,
        charts,
        images,
        shapes: _,
        sparklines: _,
        slicers: _,
        controls: _,
        pivots: _,
        protection,
        edit_ranges: _,
        print: _,
        view_active: _,
        view_top_left: _,
        view: _,
        preserved: _,
    } = b;
    // What changes how any cell reads or looks.
    if a.cell_pictures != *cell_pictures
        || a.spill != *spill
        || a.spill_ranges != *spill_ranges
        || a.show_formulas != *show_formulas
        || a.show_zeros != *show_zeros
        || a.cond_formats != *cond_formats
        || a.tables != *tables
        || a.protection != *protection
        // A cell's look carries whether it has a link.
        || a.hyperlinks != *hyperlinks
    {
        out.all_cells = true;
    }
    if a.hyperlinks != *hyperlinks {
        out.links = true;
    }
    if a.default_col_width != *default_col_width
        || a.default_row_height != *default_row_height
        || line_sizes(&a.cols, a.default_col_width) != line_sizes(cols, *default_col_width)
        || line_sizes(&a.rows, a.default_row_height) != line_sizes(rows, *default_row_height)
    {
        out.sizes = true;
    }
    // Row and column formats give empty cells their look.
    if line_styles(&a.cols) != line_styles(cols) || line_styles(&a.rows) != line_styles(rows) {
        out.all_cells = true;
    }
    if a.merges != *merges {
        out.merges = true;
    }
    if a.freeze != *freeze || a.zoom != *zoom {
        out.view = true;
    }
    if a.comments != *comments {
        out.notes = true;
    }
    if a.charts != *charts {
        out.charts = true;
    }
    if a.images != *images {
        out.pictures = true;
    }
    if out.all_cells {
        out.cells = true;
        return;
    }
    // Only the bands the edit wrote are visited.
    let changed = a.cells.diff(cells);
    if changed.is_empty() {
        return;
    }
    out.cells = true;
    let mut bands: BTreeMap<u32, [u32; 4]> = BTreeMap::new();
    for c in changed {
        bands
            .entry(c.row / 64)
            .and_modify(|r| {
                r[0] = r[0].min(c.row);
                r[1] = r[1].min(c.col);
                r[2] = r[2].max(c.row);
                r[3] = r[3].max(c.col);
            })
            .or_insert([c.row, c.col, c.row, c.col]);
    }
    if bands.len() > MAX_AREAS {
        out.all_cells = true;
    } else {
        out.areas = bands.into_values().collect();
    }
}

/// The lines of an axis not `default` long, as (line, size); 0 for a hidden line.
pub(crate) fn line_sizes(lines: &BTreeMap<u32, LineInfo>, default: f32) -> Vec<(u32, f32)> {
    lines
        .iter()
        .filter_map(|(&i, l)| {
            let size = if l.hidden { 0.0 } else { l.size.unwrap_or(default) };
            (size != default).then_some((i, size))
        })
        .collect()
}

fn line_styles(lines: &BTreeMap<u32, LineInfo>) -> Vec<(u32, gridcraft_engine::model::StyleId)> {
    lines.iter().filter_map(|(&i, l)| l.style.map(|s| (i, s))).collect()
}
