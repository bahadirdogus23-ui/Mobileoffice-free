//! Editing a slide table the way PowerPoint's Table Design and Layout tabs do: its style and the
//! parts the style marks out, its rows and columns, merged cells, and the look of a range of
//! cells. Rows, columns and merges use the model's own table operations (`deckcraft_model::table`),
//! as DeckCraft's engine commands do; every change is one undo step (see `DeckDoc::change`).

use std::sync::Arc;

use deckcraft_model::table::Cell;
use deckcraft_model::text::{Align, Anchor, TextBody};
use deckcraft_model::{ColorRef, Fill, Line, Presentation, Rgba, Shape, ShapeKind, Table};

use crate::DeckError;
use crate::table_styles::{Builtin, PreviewCell, TableOptions};

fn err(m: &str) -> DeckError {
    DeckError::Edit(m.to_string())
}

/// A rectangle of cells, corners included (rows `r0`–`r1`, columns `c0`–`c1`).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct CellRange {
    pub r0: u32,
    pub c0: u32,
    pub r1: u32,
    pub c1: u32,
}

impl CellRange {
    pub fn cell(r: u32, c: u32) -> CellRange {
        CellRange { r0: r, c0: c, r1: r, c1: c }
    }
    /// Corners in order, inside a `rows`×`cols` table.
    fn clamp(self, rows: usize, cols: usize) -> (usize, usize, usize, usize) {
        let (rmax, cmax) = (rows.saturating_sub(1), cols.saturating_sub(1));
        let (r0, r1) = (self.r0.min(self.r1) as usize, self.r0.max(self.r1) as usize);
        let (c0, c1) = (self.c0.min(self.c1) as usize, self.c0.max(self.c1) as usize);
        (r0.min(rmax), c0.min(cmax), r1.min(rmax), c1.min(cmax))
    }
    fn of(r0: usize, c0: usize, r1: usize, c1: usize) -> CellRange {
        CellRange { r0: r0 as u32, c0: c0 as u32, r1: r1 as u32, c1: c1 as u32 }
    }
}

/// A change to a table's rows, columns or merged cells, made at the selected cells.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum TableEdit {
    InsertRowAbove,
    InsertRowBelow,
    InsertColLeft,
    InsertColRight,
    DeleteRows,
    DeleteCols,
    /// The selected cells made one (their text joined in the first).
    Merge,
    /// Merged cells in the selection split back into their cells.
    Split,
    /// The selected rows (all of them for one row) made equally tall.
    DistributeRows,
    /// The selected columns (all of them for one column) made equally wide.
    DistributeCols,
}

/// Which borders of the selected cells a border change applies to.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum BorderSet {
    /// Around and between all of them.
    All,
    /// Around the selection only.
    Outer,
    /// Between the selected cells only.
    Inner,
    Top,
    Bottom,
    Left,
    Right,
}

/// A change to the look of the selected cells.
#[derive(Clone, Debug, PartialEq)]
pub enum CellFormat {
    /// Filled with 0xRRGGBB, or with nothing (the slide shows through).
    Fill(Option<u32>),
    /// Lines of 0xRRGGBB, `width` points wide, on the borders `set` names.
    Borders {
        set: BorderSet,
        color: u32,
        width: f64,
    },
    /// No lines on the borders `set` names (the style's are hidden too).
    NoBorders(BorderSet),
    /// 0 left, 1 centre, 2 right, 3 justified.
    AlignH(u8),
    /// 0 top, 1 middle, 2 bottom.
    AlignV(u8),
    /// Inner margins left, right, top, bottom in points.
    Margins([f64; 4]),
    TextColor(u32),
    Bold(bool),
    Italic(bool),
    /// Every letter `step` points larger (smaller when negative).
    TextSize(f64),
    /// Fill and borders back to what the table style gives.
    ClearFormatting,
}

/// A table's size, style and the parts its style marks out.
#[derive(Clone, Debug, PartialEq)]
pub struct TableInfo {
    pub rows: u32,
    pub cols: u32,
    /// The built-in style's id ("medium2-accent1"), or "" for a style of the file's own.
    pub style: String,
    /// The style's name as the file or Office calls it.
    pub style_name: String,
    pub options: TableOptions,
}

/// How a cell looks now, for the format tools: its first letter's weight and slant, its
/// alignment, whether it is merged, and its own fill (None when the style fills it).
#[derive(Clone, Debug, PartialEq)]
pub struct CellState {
    pub bold: bool,
    pub italic: bool,
    pub align_h: u8,
    pub align_v: u8,
    /// Rows and columns it spans (1, 1 for a plain cell).
    pub row_span: u32,
    pub col_span: u32,
    pub fill: Option<u32>,
    /// Left, right, top, bottom in points.
    pub margins: [f64; 4],
}

/// A built-in style offered for a table, with its colours in the slide's theme.
#[derive(Clone, Debug, PartialEq)]
pub struct TableStyleChoice {
    /// The id for [`set_table_style`]: "medium2-accent3".
    pub id: String,
    /// "medium2"; "none" and "grid" for the two No Style ones.
    pub family: String,
    /// 0 plain, else the accent (Dark Style 2: 1, 3, 5 for its pairs).
    pub accent: u8,
    /// Office's name ("Medium Style 2 - Accent 3").
    pub name: String,
    /// The colour the style is made from (0xRRGGBB).
    pub color: u32,
    /// A 5×4 sample table in the style with the table's parts on, row by row.
    pub preview: Vec<PreviewCell>,
}

fn table_ref(pres: &Presentation, index: usize, id: u32) -> Result<&Table, DeckError> {
    fn find(shapes: &[Shape], id: u32) -> Option<&Shape> {
        for s in shapes {
            if s.id.0 == id {
                return Some(s);
            }
            if let ShapeKind::Group { children, .. } = &s.kind
                && let Some(f) = find(children, id)
            {
                return Some(f);
            }
        }
        None
    }
    let slide = pres.slides.get(index).ok_or(DeckError::NoSlide(index as u32))?;
    let shape = find(&slide.shapes, id).ok_or_else(|| err("no such object"))?;
    match &shape.kind {
        ShapeKind::Table(t) => Ok(t),
        _ => Err(err("this object is not a table")),
    }
}

fn table_shape(pres: &mut Presentation, index: usize, id: u32) -> Result<&mut Shape, DeckError> {
    fn find(shapes: &mut [Shape], id: u32) -> Option<&mut Shape> {
        for s in shapes.iter_mut() {
            if s.id.0 == id {
                return Some(s);
            }
            if let ShapeKind::Group { children, .. } = &mut s.kind
                && let Some(f) = find(children, id)
            {
                return Some(f);
            }
        }
        None
    }
    let slide = Arc::make_mut(pres.slides.get_mut(index).ok_or(DeckError::NoSlide(index as u32))?);
    let shape = find(&mut slide.shapes, id).ok_or_else(|| err("no such object"))?;
    if !matches!(shape.kind, ShapeKind::Table(_)) {
        return Err(err("this object is not a table"));
    }
    Ok(shape)
}

fn table_mut(shape: &mut Shape) -> &mut Table {
    match &mut shape.kind {
        ShapeKind::Table(t) => t,
        _ => unreachable!("checked by table_shape"),
    }
}

/// The table's frame made as big as its columns and (stored) rows, after they changed.
fn fit_frame(shape: &mut Shape) {
    let (w, h) = match &shape.kind {
        ShapeKind::Table(t) => (t.width(), t.height()),
        _ => return,
    };
    if let Some(x) = shape.xfrm.as_mut() {
        x.w = w.max(1.0);
        x.h = h.max(1.0);
    }
}

/// The built-in styles, colours from slide `index`'s theme, previews with table `id`'s parts on
/// (a header row and banded rows when `id` is not a table).
pub fn table_style_choices(pres: &Presentation, index: usize, id: Option<u32>) -> Result<Vec<TableStyleChoice>, DeckError> {
    let slide = pres.slides.get(index).ok_or(DeckError::NoSlide(index as u32))?;
    let opts = id.and_then(|id| table_ref(pres, index, id).ok()).map(TableOptions::of).unwrap_or(TableOptions {
        first_row: true,
        band_row: true,
        ..Default::default()
    });
    let ctx = deckcraft_model::resolve::Ctx::for_slide(pres, slide);
    let theme = pres.master_for(slide).map(|(m, _)| &m.theme.colors);
    let color = |c: &ColorRef| -> Rgba {
        match (&ctx, theme) {
            (Some(ctx), _) => ctx.color(c, None),
            (None, Some(t)) => c.resolve(t, None),
            (None, None) => Rgba::BLACK,
        }
    };
    Ok(crate::table_styles::BUILTINS
        .iter()
        .map(|b| {
            let id = b.id();
            let family = if id == "none" || id == "grid" { id.clone() } else { b.family.key().to_string() };
            let c = color(&ColorRef::scheme(b.main_slot()));
            TableStyleChoice {
                id,
                family,
                accent: b.accent,
                name: b.name(),
                color: (c.r as u32) << 16 | (c.g as u32) << 8 | c.b as u32,
                preview: crate::table_styles::preview(b, opts, &color),
            }
        })
        .collect())
}

/// Gives table `id` on slide `index` built-in style `style` (an id of [`table_style_choices`]
/// or the style's GUID), defining it in the presentation when it is not yet. The parts the table
/// has on stay on (a table with none gets a header row and banded rows, as PowerPoint's new
/// tables have). Cell fills of the table's own would cover the style, so they are taken off.
pub fn set_table_style(pres: &mut Presentation, index: usize, id: u32, style: &str) -> Result<(), DeckError> {
    let b = Builtin::of(style).ok_or_else(|| err("no such table style"))?;
    let shape = table_shape(pres, index, id)?;
    let t = table_mut(shape);
    t.style = match b.id().as_str() {
        // DeckCraft draws and writes these two itself.
        s @ ("none" | "grid") => s.to_string(),
        _ => b.guid.to_string(),
    };
    if TableOptions::of(t) == TableOptions::default() {
        t.first_row = true;
        t.band_row = true;
    }
    for cell in t.rows.iter_mut().flat_map(|r| r.cells.iter_mut()) {
        cell.fill = None;
    }
    crate::table_styles::define_used(pres);
    Ok(())
}

/// Turns the parts of table `id`'s style on or off: header row, total row, banded rows, first
/// and last column, banded columns.
pub fn set_table_options(pres: &mut Presentation, index: usize, id: u32, o: TableOptions) -> Result<(), DeckError> {
    let t = table_mut(table_shape(pres, index, id)?);
    t.first_row = o.first_row;
    t.last_row = o.last_row;
    t.band_row = o.band_row;
    t.first_col = o.first_col;
    t.last_col = o.last_col;
    t.band_col = o.band_col;
    Ok(())
}

/// A table's cell texts on its grid, row by row (the cells a merged area covers are empty), and
/// its merged areas `[row, col, rows, cols]`: what "Tabloyu Excel'e aktar" writes into a sheet.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct TableCells {
    pub rows: u32,
    pub cols: u32,
    pub cells: Vec<String>,
    pub merges: Vec<[u32; 4]>,
}

/// Table `id`'s cell texts and merged areas (reading only).
pub fn table_cells(pres: &Presentation, index: usize, id: u32) -> Result<TableCells, DeckError> {
    let t = table_ref(pres, index, id)?;
    let (rows, cols) = (t.n_rows(), t.n_cols());
    let mut cells = vec![String::new(); rows * cols];
    let mut merges = Vec::new();
    for r in 0..rows {
        for c in 0..cols {
            let Some(cell) = t.cell(r, c) else { continue };
            if cell.is_covered() {
                continue;
            }
            cells[r * cols + c] = cell.text.text().trim().to_string();
            let down = (cell.row_span.max(1) as usize).min(rows - r);
            let across = (cell.grid_span.max(1) as usize).min(cols - c);
            if down > 1 || across > 1 {
                merges.push([r as u32, c as u32, down as u32, across as u32]);
            }
        }
    }
    Ok(TableCells { rows: rows as u32, cols: cols as u32, cells, merges })
}

/// Table `id`'s size, style and options.
pub fn table_info(pres: &Presentation, index: usize, id: u32) -> Result<TableInfo, DeckError> {
    let t = table_ref(pres, index, id)?;
    let b = Builtin::of(&t.style);
    let style_name = b
        .map(|b| b.name())
        .unwrap_or_else(|| pres.table_styles.iter().find(|d| d.id.eq_ignore_ascii_case(&t.style)).map(|d| d.name.clone()).unwrap_or_default());
    Ok(TableInfo {
        rows: t.n_rows() as u32,
        cols: t.n_cols() as u32,
        style: b.map(|b| b.id()).unwrap_or_default(),
        style_name,
        options: TableOptions::of(t),
    })
}

/// How cell (`row`, `col`) of table `id` looks now.
pub fn cell_state(pres: &Presentation, index: usize, id: u32, row: u32, col: u32) -> Result<CellState, DeckError> {
    let t = table_ref(pres, index, id)?;
    let cell = t.cell(row as usize, col as usize).ok_or_else(|| err("no such cell"))?;
    let para = cell.text.paragraphs.first();
    let run = para.and_then(|p| p.runs.first().map(|r| &r.props).or(Some(&p.end_props)));
    Ok(CellState {
        bold: run.and_then(|r| r.bold).unwrap_or(false),
        italic: run.and_then(|r| r.italic).unwrap_or(false),
        align_h: match para.and_then(|p| p.props.align) {
            Some(Align::Center) => 1,
            Some(Align::Right) => 2,
            Some(Align::Justify) => 3,
            _ => 0,
        },
        align_v: match cell.anchor {
            Some(Anchor::Middle) => 1,
            Some(Anchor::Bottom) => 2,
            _ => 0,
        },
        row_span: cell.row_span.max(1),
        col_span: cell.grid_span.max(1),
        fill: match &cell.fill {
            Some(Fill::Solid { color: ColorRef { base: deckcraft_model::ColorBase::Rgb { rgb: c }, .. } }) => {
                Some((c.r as u32) << 16 | (c.g as u32) << 8 | c.b as u32)
            }
            _ => None,
        },
        margins: cell.margins.unwrap_or([7.2, 7.2, 3.6, 3.6]),
    })
}

/// The anchor of the merged area covering (`r`, `c`): the uncovered cell whose spans reach it.
fn anchor_of(t: &Table, r: usize, c: usize) -> (usize, usize) {
    for ar in (0..=r).rev() {
        for ac in (0..=c).rev() {
            let Some(cell) = t.cell(ar, ac) else { continue };
            if cell.is_covered() {
                continue;
            }
            if ar + cell.row_span.max(1) as usize > r && ac + cell.grid_span.max(1) as usize > c {
                return (ar, ac);
            }
        }
    }
    (r, c)
}

/// The range grown until no merged area sticks out of it.
fn expand(t: &Table, (mut r0, mut c0, mut r1, mut c1): (usize, usize, usize, usize)) -> (usize, usize, usize, usize) {
    let (rows, cols) = (t.n_rows(), t.n_cols());
    loop {
        let before = (r0, c0, r1, c1);
        for r in 0..rows {
            for c in 0..cols {
                let Some(cell) = t.cell(r, c) else { continue };
                if cell.is_covered() {
                    continue;
                }
                let er = (r + cell.row_span.max(1) as usize - 1).min(rows - 1);
                let ec = (c + cell.grid_span.max(1) as usize - 1).min(cols - 1);
                if r <= r1 && er >= r0 && c <= c1 && ec >= c0 {
                    r0 = r0.min(r);
                    c0 = c0.min(c);
                    r1 = r1.max(er);
                    c1 = c1.max(ec);
                }
            }
        }
        if (r0, c0, r1, c1) == before {
            return (r0, c0, r1, c1);
        }
    }
}

/// An empty cell with `like`'s fill, borders, margins and alignment, its text's formatting kept
/// for what is typed into it (the merge flags of `into` stay).
fn formatted_like(like: &Cell, into: &Cell) -> Cell {
    let mut text = TextBody { body: like.text.body.clone(), list_style: like.text.list_style.clone(), ..TextBody::from_text("") };
    if let (Some(p), Some(src)) = (text.paragraphs.first_mut(), like.text.paragraphs.first()) {
        p.props = src.props.clone();
        p.end_props = src.runs.first().map(|r| r.props.clone()).unwrap_or_else(|| src.end_props.clone());
    }
    Cell {
        text,
        fill: like.fill.clone(),
        borders: like.borders.clone(),
        diag_down: None,
        diag_up: None,
        margins: like.margins,
        anchor: like.anchor,
        vertical: like.vertical,
        ..into.clone()
    }
}

/// Makes `edit` at the selected cells `sel` of table `id`; returns the cells to select after it
/// (the new row or column, the merged cell, what is left after a deletion).
pub fn edit_table(pres: &mut Presentation, index: usize, id: u32, sel: CellRange, edit: TableEdit) -> Result<CellRange, DeckError> {
    // Distributing rows evenly takes the heights they are drawn at (they grow with their text)
    // and the least each needs for its text, so that all of them end up as tall.
    let (drawn, needed): (Vec<f64>, Vec<f64>) = {
        let slide = pres.slides.get(index).ok_or(DeckError::NoSlide(index as u32))?;
        let t = table_ref(pres, index, id)?;
        match (edit, deckcraft_model::resolve::Ctx::for_slide(pres, slide)) {
            (TableEdit::DistributeRows, Some(ctx)) => {
                let mut bare = t.clone();
                bare.rows.iter_mut().for_each(|r| r.height = 0.0);
                (
                    deckcraft_render::table_row_heights(&ctx, t, &deckcraft_text::NoFields),
                    deckcraft_render::table_row_heights(&ctx, &bare, &deckcraft_text::NoFields),
                )
            }
            _ => (t.rows.iter().map(|r| r.height).collect(), Vec::new()),
        }
    };
    let shape = table_shape(pres, index, id)?;
    let t = table_mut(shape);
    let (rows, cols) = (t.n_rows(), t.n_cols());
    if rows == 0 || cols == 0 {
        return Err(err("the table is empty"));
    }
    let (r0, c0, r1, c1) = sel.clamp(rows, cols);
    let out = match edit {
        TableEdit::InsertRowAbove | TableEdit::InsertRowBelow => {
            let at = if edit == TableEdit::InsertRowAbove { r0 } else { r1 + 1 };
            t.insert_row(at);
            // Formatted like the row it was added next to.
            let like = if edit == TableEdit::InsertRowAbove { at + 1 } else { at - 1 };
            for c in 0..t.n_cols() {
                if let (Some(src), Some(dst)) = (t.cell(like, c).cloned(), t.cell(at, c).cloned()) {
                    *t.cell_mut(at, c).expect("cell exists") = formatted_like(&src, &dst);
                }
            }
            CellRange::of(at, c0, at, c1)
        }
        TableEdit::InsertColLeft | TableEdit::InsertColRight => {
            let at = if edit == TableEdit::InsertColLeft { c0 } else { c1 + 1 };
            t.insert_col(at);
            let like = if edit == TableEdit::InsertColLeft { at + 1 } else { at - 1 };
            for r in 0..t.n_rows() {
                if let (Some(src), Some(dst)) = (t.cell(r, like).cloned(), t.cell(r, at).cloned()) {
                    *t.cell_mut(r, at).expect("cell exists") = formatted_like(&src, &dst);
                }
            }
            CellRange::of(r0, at, r1, at)
        }
        TableEdit::DeleteRows => {
            if r1 - r0 + 1 >= rows {
                return Err(err("a table keeps at least one row; delete the table instead"));
            }
            for r in (r0..=r1).rev() {
                t.delete_row(r);
            }
            let r = r0.min(t.n_rows() - 1);
            CellRange::of(r, c0, r, c1)
        }
        TableEdit::DeleteCols => {
            if c1 - c0 + 1 >= cols {
                return Err(err("a table keeps at least one column; delete the table instead"));
            }
            for c in (c0..=c1).rev() {
                t.delete_col(c);
            }
            let c = c0.min(t.n_cols() - 1);
            CellRange::of(r0, c, r1, c)
        }
        TableEdit::Merge => {
            let (r0, c0, r1, c1) = expand(t, (r0, c0, r1, c1));
            if (r0, c0) == (r1, c1) || !t.merge(r0, c0, r1, c1) {
                return Err(err("select more than one cell to merge"));
            }
            CellRange::of(r0, c0, r1, c1)
        }
        TableEdit::Split => {
            let (r0, c0, r1, c1) = expand(t, (r0, c0, r1, c1));
            let mut any = false;
            for r in r0..=r1 {
                for c in c0..=c1 {
                    if t.cell(r, c).is_some_and(|x| !x.is_covered()) {
                        any |= t.split(r, c);
                    }
                }
            }
            if !any {
                return Err(err("no merged cells selected"));
            }
            CellRange::of(r0, c0, r1, c1)
        }
        TableEdit::DistributeRows => {
            let (a, b) = if r0 == r1 { (0, rows - 1) } else { (r0, r1) };
            let n = (b - a + 1) as f64;
            let average = drawn.get(a..=b).map(|s| s.iter().sum::<f64>() / n).unwrap_or(0.0);
            let h = needed.get(a..=b).into_iter().flatten().fold(average, |h, x| h.max(*x));
            if h > 0.0 {
                t.rows[a..=b].iter_mut().for_each(|r| r.height = h);
            }
            CellRange::of(r0, c0, r1, c1)
        }
        TableEdit::DistributeCols => {
            let (a, b) = if c0 == c1 { (0, cols - 1) } else { (c0, c1) };
            let w = t.cols[a..=b].iter().sum::<f64>() / (b - a + 1) as f64;
            t.cols[a..=b].iter_mut().for_each(|c| *c = w);
            CellRange::of(r0, c0, r1, c1)
        }
    };
    fit_frame(shape);
    Ok(out)
}

/// Applies `f` to the selected cells `sel` of table `id` (a merged cell as one).
pub fn format_cells(pres: &mut Presentation, index: usize, id: u32, sel: CellRange, f: &CellFormat) -> Result<(), DeckError> {
    let t = table_mut(table_shape(pres, index, id)?);
    let (rows, cols) = (t.n_rows(), t.n_cols());
    if rows == 0 || cols == 0 {
        return Err(err("the table is empty"));
    }
    let (r0, c0, r1, c1) = expand(t, sel.clamp(rows, cols));
    let rgb = |c: u32| ColorRef::rgb(Rgba { r: (c >> 16) as u8, g: (c >> 8) as u8, b: c as u8, a: 255 });
    match f {
        CellFormat::Borders { set, color, width } => {
            if !(width.is_finite() && *width > 0.0 && *width <= 20.0) {
                return Err(err("bad border width"));
            }
            borders(t, (r0, c0, r1, c1), *set, &Line::solid(rgb(*color), *width));
            return Ok(());
        }
        CellFormat::NoBorders(set) => {
            borders(t, (r0, c0, r1, c1), *set, &Line::none());
            return Ok(());
        }
        CellFormat::Margins(m) if m.iter().any(|v| !v.is_finite() || *v < 0.0 || *v > 200.0) => {
            return Err(err("bad margins"));
        }
        _ => {}
    }
    for r in r0..=r1 {
        for c in c0..=c1 {
            let Some(cell) = t.cell_mut(r, c) else { continue };
            if cell.is_covered() {
                continue;
            }
            match f {
                CellFormat::Fill(Some(c)) => cell.fill = Some(Fill::solid(rgb(*c))),
                CellFormat::Fill(None) => cell.fill = Some(Fill::None),
                CellFormat::AlignV(v) => {
                    cell.anchor = Some(match v {
                        1 => Anchor::Middle,
                        2 => Anchor::Bottom,
                        _ => Anchor::Top,
                    })
                }
                CellFormat::Margins(m) => cell.margins = Some(*m),
                CellFormat::ClearFormatting => {
                    cell.fill = None;
                    cell.borders = [None, None, None, None];
                    cell.diag_down = None;
                    cell.diag_up = None;
                }
                CellFormat::AlignH(a) => {
                    let a = match a {
                        1 => Align::Center,
                        2 => Align::Right,
                        3 => Align::Justify,
                        _ => Align::Left,
                    };
                    for p in &mut cell.text.paragraphs {
                        p.props.align = Some(a);
                    }
                }
                CellFormat::TextColor(_) | CellFormat::Bold(_) | CellFormat::Italic(_) | CellFormat::TextSize(_) => {
                    // The runs and each paragraph's end mark, so text typed into an empty cell
                    // takes the look too.
                    for p in &mut cell.text.paragraphs {
                        for props in p.runs.iter_mut().map(|r| &mut r.props).chain(std::iter::once(&mut p.end_props)) {
                            match f {
                                CellFormat::TextColor(c) => props.fill = Some(Fill::solid(rgb(*c))),
                                CellFormat::Bold(on) => props.bold = Some(*on),
                                CellFormat::Italic(on) => props.italic = Some(*on),
                                CellFormat::TextSize(step) => props.size = Some((props.size.unwrap_or(18.0) + step).clamp(4.0, 400.0)),
                                _ => {}
                            }
                        }
                    }
                }
                CellFormat::Borders { .. } | CellFormat::NoBorders(_) => {}
            }
        }
    }
    Ok(())
}

/// Puts `line` on the borders `set` names of the cells in the range (merged areas as one). The
/// neighbour across a changed edge gets the same line on its side of it, so the two agree.
fn borders(t: &mut Table, (r0, c0, r1, c1): (usize, usize, usize, usize), set: BorderSet, line: &Line) {
    const L: usize = 0;
    const R: usize = 1;
    const T: usize = 2;
    const B: usize = 3;
    let (rows, cols) = (t.n_rows(), t.n_cols());
    let mut changes: Vec<(usize, usize, usize)> = Vec::new();
    for r in r0..=r1 {
        for c in c0..=c1 {
            let Some(cell) = t.cell(r, c) else { continue };
            if cell.is_covered() {
                continue;
            }
            let er = (r + cell.row_span.max(1) as usize - 1).min(rows - 1);
            let ec = (c + cell.grid_span.max(1) as usize - 1).min(cols - 1);
            // Whether each side is on the selection's outline.
            let outer = [c == c0, ec == c1, r == r0, er == r1];
            for side in [L, R, T, B] {
                let on = match set {
                    BorderSet::All => true,
                    BorderSet::Outer => outer[side],
                    BorderSet::Inner => !outer[side],
                    BorderSet::Left => side == L && outer[L],
                    BorderSet::Right => side == R && outer[R],
                    BorderSet::Top => side == T && outer[T],
                    BorderSet::Bottom => side == B && outer[B],
                };
                if !on {
                    continue;
                }
                changes.push((r, c, side));
                // The cells across this edge (one per row or column it runs along).
                let across: Vec<(usize, usize)> = match side {
                    L if c > 0 => (r..=er).map(|rr| (rr, c - 1)).collect(),
                    R if ec + 1 < cols => (r..=er).map(|rr| (rr, ec + 1)).collect(),
                    T if r > 0 => (c..=ec).map(|cc| (r - 1, cc)).collect(),
                    B if er + 1 < rows => (c..=ec).map(|cc| (er + 1, cc)).collect(),
                    _ => vec![],
                };
                let opposite = [R, L, B, T][side];
                for (nr, nc) in across {
                    let (ar, ac) = anchor_of(t, nr, nc);
                    if !changes.contains(&(ar, ac, opposite)) {
                        changes.push((ar, ac, opposite));
                    }
                }
            }
        }
    }
    for (r, c, side) in changes {
        if let Some(cell) = t.cell_mut(r, c) {
            cell.borders[side] = Some(line.clone());
        }
    }
}
