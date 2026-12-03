//! Excel workbooks from measurements and from tables in documents (docs/VIZYON.md #10). The
//! workbook is built by the spreadsheet engine (`mo_grid::export`); these functions take plain
//! rows, need no open document and may run on any thread.

use mo_grid::export as grid;

use crate::MoError;

/// The words of the measurement workbook, in the app's language.
#[derive(uniffi::Record)]
pub struct XlsxMeasureWords {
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

/// A measured point: in drawing units on a drawing, in millimetres on the paper on a PDF page.
#[derive(uniffi::Record)]
pub struct XlsxPoint {
    pub x: f64,
    pub y: f64,
    pub z: Option<f64>,
}

/// One measurement as a row of the "Ölçümler" sheet.
#[derive(uniffi::Record)]
pub struct XlsxMeasureRow {
    pub no: u32,
    pub name: String,
    /// The kind as the person reads it ("Mesafe").
    pub kind: String,
    /// The PDF page, 1-based (None on a drawing).
    pub page: Option<u32>,
    /// The main result and its unit ("m", "m²", "°", "%").
    pub value: Option<f64>,
    pub unit: String,
    pub value_decimals: u32,
    /// The value is a length that adds up with other lengths (distance, chain length).
    pub is_length: bool,
    /// The area in square metres (dönüm and hectare are worked out from it).
    pub area_m2: Option<f64>,
    /// The perimeter in the export's length unit.
    pub perimeter: Option<f64>,
    pub scale: String,
    /// The points as one line of text (as the CSV writes them).
    pub points_text: String,
    pub points: Vec<XlsxPoint>,
}

/// The measurements as an XLSX workbook: the sheet "Ölçümler" (bold, frozen, filtered header,
/// numbers as numbers with Turkish-style formats, a totals row of SUM formulas) and "Noktalar",
/// one row per point. `with_pages` adds the PDF page column.
#[uniffi::export]
pub fn measurements_xlsx(
    words: XlsxMeasureWords,
    with_pages: bool,
    decimals: u32,
    point_decimals: u32,
    rows: Vec<XlsxMeasureRow>,
) -> Result<Vec<u8>, MoError> {
    let w = words;
    let e = grid::MeasureExport {
        words: grid::MeasureWords {
            sheet: w.sheet,
            points_sheet: w.points_sheet,
            no: w.no,
            name: w.name,
            kind: w.kind,
            page: w.page,
            value: w.value,
            unit: w.unit,
            area_m2: w.area_m2,
            donum: w.donum,
            hectare: w.hectare,
            perimeter: w.perimeter,
            scale: w.scale,
            points: w.points,
            total: w.total,
            point_no: w.point_no,
            x: w.x,
            y: w.y,
            z: w.z,
        },
        with_pages,
        decimals,
        point_decimals,
        rows: rows
            .into_iter()
            .map(|r| grid::MeasureRow {
                no: r.no,
                name: r.name,
                kind: r.kind,
                page: r.page,
                value: r.value,
                unit: r.unit,
                value_decimals: r.value_decimals,
                is_length: r.is_length,
                area_m2: r.area_m2,
                perimeter: r.perimeter,
                scale: r.scale,
                points_text: r.points_text,
                points: r.points.into_iter().map(|p| (p.x, p.y, p.z)).collect(),
            })
            .collect(),
    };
    Ok(grid::measurements_xlsx(&e)?)
}

/// A merged area of a table: its top-left cell and the rows and columns it covers.
#[derive(uniffi::Record)]
pub struct TableMerge {
    pub row: u32,
    pub col: u32,
    pub rows: u32,
    pub cols: u32,
}

/// A table read out of a document: `rows`×`cols` cell texts row by row (cells a merged area
/// covers are empty) and its merged areas.
#[derive(uniffi::Record)]
pub struct DocTable {
    pub rows: u32,
    pub cols: u32,
    pub cells: Vec<String>,
    pub merges: Vec<TableMerge>,
}

impl DocTable {
    pub(crate) fn new(rows: u32, cols: u32, cells: Vec<String>, merges: &[[u32; 4]]) -> DocTable {
        DocTable { rows, cols, cells, merges: merges.iter().map(|m| TableMerge { row: m[0], col: m[1], rows: m[2], cols: m[3] }).collect() }
    }
}

/// `table` as a new XLSX workbook with one sheet named `sheet_name`: Turkish-written numbers
/// ("1.234,56", "%20", "12,5 ₺") become numbers, merged cells stay merged, the first row is bold.
#[uniffi::export]
pub fn table_xlsx(sheet_name: String, table: DocTable) -> Result<Vec<u8>, MoError> {
    let t = grid::DocTable {
        rows: table.rows,
        cols: table.cols,
        cells: table.cells,
        merges: table.merges.iter().map(|m| [m.row, m.col, m.rows, m.cols]).collect(),
    };
    Ok(grid::table_xlsx(&sheet_name, &t)?)
}
