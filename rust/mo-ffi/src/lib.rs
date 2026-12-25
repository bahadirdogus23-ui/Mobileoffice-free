//! The native library the Android app loads (`libmo_ffi.so`). It exposes the format bridges
//! (`mo-grid`, later `mo-word`, `mo-deck`, `mo-pdf`, `mo-cad`) to Kotlin through UniFFI.
//!
//! Engines run behind a `Mutex` per document: each document is used from one engine thread on
//! the Kotlin side, so the lock is uncontended; it only makes the object `Send + Sync` as UniFFI
//! requires. A panic that escapes an engine reaches Kotlin as an exception, not a crash.

use std::sync::{Arc, Mutex, MutexGuard};

use mo_cad::{CadDoc, CadError};
use mo_deck::{DeckDoc, DeckError};
use mo_grid::{GridDoc, GridError};
use mo_pdf::{FieldKind, FormField, PdfDoc, PdfError, Sensitive};
use mo_word::{WordDoc, WordError};

use lock::{Lock, unlocked};

uniffi::setup_scaffolding!();

#[cfg(test)]
mod brand_tests;
mod bytes;
mod lock;
mod search;
mod templates;
mod tiff;
mod xlsx_export;

pub use bytes::FileBytes;

pub use tiff::{TiffDocument, TiffPageInfo};

pub use xlsx_export::{DocTable, TableMerge, XlsxMeasureRow, XlsxMeasureWords, XlsxPoint, measurements_xlsx, table_xlsx};

pub use search::{
    SearchMatches, SearchPart, SearchPassage, SearchSnippet, document_text, document_text_fd, search_fold, search_matches, search_snippet,
    search_terms, turkish_lowercase,
};

#[derive(Debug, thiserror::Error, uniffi::Error)]
#[uniffi(flat_error)]
pub enum MoError {
    #[error("{0}")]
    Open(String),
    #[error("{0}")]
    Command(String),
    #[error("{0}")]
    Save(String),
    #[error("{0}")]
    NotFound(String),
    /// The file asks for a password (none was given).
    #[error("{0}")]
    NeedsPassword(String),
    #[error("{0}")]
    WrongPassword(String),
    /// A PDF opened without a single readable page (too damaged); also refused when combining.
    #[error("{0}")]
    NoPages(String),
    /// Text has a letter the chosen encoding cannot store; the message is that letter alone.
    #[error("{0}")]
    Unencodable(String),
    /// Black-out marks cover part of pictures whose pixels can't be read, so nothing was blacked
    /// out (removing them would lose what lies outside the marks); the message is their number.
    #[error("{0}")]
    Unredactable(String),
    /// The phone has no memory left for a file this large.
    #[error("{0}")]
    TooLarge(String),
}

impl From<GridError> for MoError {
    fn from(e: GridError) -> MoError {
        match e {
            GridError::Open(m) => MoError::Open(m),
            GridError::Command(m) => MoError::Command(m),
            GridError::Save(m) => MoError::Save(m),
            e @ GridError::NoSheet(_) => MoError::NotFound(e.to_string()),
        }
    }
}

impl From<WordError> for MoError {
    fn from(e: WordError) -> MoError {
        match e {
            WordError::Open(m) => MoError::Open(m),
            WordError::Save(m) => MoError::Save(m),
            e @ WordError::NeedsPassword => MoError::NeedsPassword(e.to_string()),
            e @ WordError::WrongPassword => MoError::WrongPassword(e.to_string()),
            e @ WordError::NoPage(_) => MoError::NotFound(e.to_string()),
            WordError::Command(m) => MoError::Command(m),
        }
    }
}

impl From<DeckError> for MoError {
    fn from(e: DeckError) -> MoError {
        match e {
            DeckError::Open(m) => MoError::Open(m),
            DeckError::Export(m) => MoError::Save(m),
            e @ DeckError::NoSlide(_) => MoError::NotFound(e.to_string()),
            DeckError::Edit(m) => MoError::Command(m),
        }
    }
}

impl From<PdfError> for MoError {
    fn from(e: PdfError) -> MoError {
        match e {
            PdfError::Open(m) => MoError::Open(m),
            e @ PdfError::NeedsPassword => MoError::NeedsPassword(e.to_string()),
            e @ PdfError::WrongPassword => MoError::WrongPassword(e.to_string()),
            PdfError::Edit(m) => MoError::Command(m),
            PdfError::Save(m) => MoError::Save(m),
            e @ PdfError::NoPages => MoError::NoPages(e.to_string()),
            PdfError::Unredactable(n) => MoError::Unredactable(n.to_string()),
        }
    }
}

impl From<CadError> for MoError {
    fn from(e: CadError) -> MoError {
        match e {
            CadError::Open(m) => MoError::Open(m),
            e => MoError::NotFound(e.to_string()),
        }
    }
}

/// The used area of a sheet, from A1.
#[derive(uniffi::Record)]
pub struct SheetSize {
    pub rows: u32,
    pub cols: u32,
}

/// Version of this native library, for the About screen and bug reports.
#[uniffi::export]
pub fn native_version() -> String {
    env!("CARGO_PKG_VERSION").to_string()
}

/// Hands the Office stand-in fonts the app ships as assets (Carlito, Caladea, Liberation Sans and
/// Serif `.ttf` files, unmodified) to the slide engine, so Calibri, Cambria, Arial and Times New
/// Roman draw in their metric-compatible twins. Call once, off the UI thread, before the first
/// presentation opens; files of any other family are ignored and calling again adds nothing.
/// Returns the number of font faces added.
#[uniffi::export]
pub fn register_slide_fonts(files: Vec<Vec<u8>>) -> u32 {
    mo_deck::register_slide_fonts(&files) as u32
}

/// At most `bytes` of decoded pictures are kept for drawing slides again (512 MB until this is
/// called): what a phone can spare. They go when the last presentation closes.
#[uniffi::export]
pub fn keep_slide_pictures(bytes: u64) {
    mo_deck::keep_pictures(usize::try_from(bytes).unwrap_or(usize::MAX));
}

/// The same fonts as [`register_slide_fonts`], for the word-processing engine: call once, off the
/// UI thread, before the first document opens. Returns the number of font faces added.
#[uniffi::export]
pub fn register_word_fonts(files: Vec<Vec<u8>>) -> u32 {
    mo_word::register_word_fonts(files) as u32
}

/// The same fonts as [`register_slide_fonts`], for PDFs that name a font without embedding it:
/// where Android's renderer would leave letters out (Ğ ğ İ Ş ş by glyph name in non-embedded
/// Helvetica, Times or Courier), [`PdfDocument::display_copy`] embeds the metric-compatible
/// Liberation face in their place. Only Liberation Sans, Serif and Mono files are kept. Call off
/// the UI thread; calling again adds nothing. Returns the number of font faces added.
#[uniffi::export]
pub fn register_pdf_fonts(files: Vec<Vec<u8>>) -> u32 {
    mo_pdf::register_fonts(&files) as u32
}

/// A file picked by the person: its name and bytes.
#[derive(uniffi::Record)]
pub struct NamedFile {
    pub name: String,
    pub bytes: Vec<u8>,
}

/// A new PDF of pictures, one per page, in order: on A4 pages (turned to fit each picture)
/// when `fit_a4`, else each page the picture's own size.
#[uniffi::export]
pub fn images_to_pdf(images: Vec<NamedFile>, fit_a4: bool) -> Result<Vec<u8>, MoError> {
    let images: Vec<(String, Vec<u8>)> = images.into_iter().map(|f| (f.name, f.bytes)).collect();
    Ok(mo_pdf::images_to_pdf(&images, fit_a4)?)
}

/// [`images_to_pdf`] of `files` (named `names`, in the same order) without the Java heap: phone
/// photos are tens of megabytes each. The files are let go of; the new PDF is given.
#[uniffi::export]
pub fn pictures_to_pdf_file(names: Vec<String>, files: Vec<Arc<FileBytes>>, fit_a4: bool) -> Result<Arc<FileBytes>, MoError> {
    if names.len() != files.len() {
        return Err(MoError::Command(format!("{} names for {} pictures", names.len(), files.len())));
    }
    let images: Vec<(String, Vec<u8>)> = names.into_iter().zip(files.iter().map(|f| f.take())).collect();
    Ok(FileBytes::of(mo_pdf::images_to_pdf(&images, fit_a4)?))
}

/// A new, empty document as the bytes of a file of kind `ext`: "docx" (an A4 page), "xlsx" or
/// "pptx" (one title slide).
#[uniffi::export]
pub fn blank_document(ext: String) -> Result<Vec<u8>, MoError> {
    let name = format!("Yeni.{ext}");
    Ok(match ext.as_str() {
        "docx" => {
            let page =
                mo_word::TextPage { width_pt: 595.0, height_pt: 842.0, landscape: false, margin_pt: 72.0, font: "Calibri".into(), size_pt: 11.0 };
            mo_word::WordDoc::from_text(b"", &page).export(&name)?
        }
        "xlsx" => GridDoc::blank().save(&name)?,
        "pptx" => DeckDoc::blank()?.save(&name)?,
        _ => return Err(MoError::Save(format!("cannot make a new .{ext}"))),
    })
}

/// A plain text file decoded for the text viewer (see `mo_convert::text`).
#[derive(uniffi::Record)]
pub struct DecodedTextFile {
    pub text: String,
    /// The WHATWG name of the encoding it was in ("UTF-8", "UTF-16LE", "windows-1254",
    /// "windows-1251"…), which [`encode_text_file`] takes back.
    pub encoding: String,
    /// It started with a byte order mark.
    pub bom: bool,
    /// Writing `text` back in `encoding` (with the mark when `bom`) gives the same bytes; when
    /// false, saving over the file would change parts the person did not edit.
    pub exact: bool,
}

/// A plain text file's `bytes` in the encoding they are in: a byte order mark, UTF-16 without
/// one, UTF-8, else the legacy code page a Turkish reader expects (Windows-1254 for Turkish,
/// Windows-1251 for Russian…). `complete` is false for the first part of a file too large to
/// read whole (a letter cut at the end is dropped). Opening never writes.
#[uniffi::export]
pub fn decode_text_file(bytes: Vec<u8>, complete: bool) -> DecodedTextFile {
    let d = mo_convert::text::decode_text(&bytes, complete);
    DecodedTextFile { text: d.text, encoding: d.encoding.name().to_string(), bom: d.bom, exact: d.exact }
}

/// `text` in `encoding` (a name [`decode_text_file`] gave, or any WHATWG label), after a byte
/// order mark when `bom` and the encoding has one. A letter the encoding cannot store is
/// `MoError::Unencodable` with that letter, never a silent "?".
#[uniffi::export]
pub fn encode_text_file(text: String, encoding: String, bom: bool) -> Result<Vec<u8>, MoError> {
    let enc = mo_convert::text::encoding_named(&encoding).ok_or_else(|| MoError::Save(format!("unknown encoding {encoding}")))?;
    mo_convert::text::encode_text(&text, enc, bom).map_err(|c| MoError::Unencodable(c.to_string()))
}

/// One file or folder inside a 7z archive.
#[derive(uniffi::Record)]
pub struct ArchiveItem {
    pub path: String,
    pub size: u64,
    pub is_dir: bool,
}

fn archive_error(e: mo_archive::ArchiveError) -> MoError {
    match e {
        mo_archive::ArchiveError::Encrypted => MoError::NeedsPassword(e.to_string()),
        mo_archive::ArchiveError::NoEntry(_) => MoError::NotFound(e.to_string()),
        _ => MoError::Open(e.to_string()),
    }
}

/// Whether `head` (a file's first bytes) starts a 7z archive.
#[uniffi::export]
pub fn is_seven_zip(head: Vec<u8>) -> bool {
    mo_archive::is_7z(&head)
}

/// The entries of the 7z archive at `path` (a file the app can read).
#[uniffi::export]
pub fn seven_zip_entries(path: String) -> Result<Vec<ArchiveItem>, MoError> {
    Ok(mo_archive::list(std::path::Path::new(&path))
        .map_err(archive_error)?
        .into_iter()
        .map(|e| ArchiveItem { path: e.path, size: e.size, is_dir: e.is_dir })
        .collect())
}

/// The bytes of entry `name` of the 7z archive at `path`, refused above `max` bytes.
#[uniffi::export]
pub fn seven_zip_extract(path: String, name: String, max: u64) -> Result<Vec<u8>, MoError> {
    mo_archive::extract(std::path::Path::new(&path), &name, max).map_err(archive_error)
}

/// [`seven_zip_extract`] without the Java heap: an entry may be as large as the app allows.
#[uniffi::export]
pub fn seven_zip_extract_file(path: String, name: String, max: u64) -> Result<Arc<FileBytes>, MoError> {
    Ok(FileBytes::of(seven_zip_extract(path, name, max)?))
}

/// A spreadsheet open in the GridCraft engine.
#[derive(uniffi::Object)]
pub struct SheetDocument {
    doc: Mutex<GridDoc>,
    lock: Lock,
}

impl SheetDocument {
    fn doc(&self) -> MutexGuard<'_, GridDoc> {
        // A poisoned lock means a panic escaped mid-command; the engine restores its own state,
        // so keep using the document.
        self.doc.lock().unwrap_or_else(std::sync::PoisonError::into_inner)
    }
}

#[uniffi::export]
impl SheetDocument {
    /// Opens XLSX, XLSM, XLS, XLSB, ODS, CSV or TSV bytes. `name` is the file name. A locked file
    /// asks for its `password` ([`MoError::NeedsPassword`]) and is saved locked with it again.
    #[uniffi::constructor]
    pub fn open(name: String, bytes: Vec<u8>, password: Option<String>) -> Result<Self, MoError> {
        let (package, locked) = unlocked(bytes, password.as_deref())?;
        let doc = GridDoc::open(&name, &package, password.as_deref())?;
        Ok(SheetDocument { doc: Mutex::new(doc), lock: Lock::new(password.filter(|_| locked)) })
    }

    /// [`SheetDocument::open`] of a `file` handed over in native memory (nothing is left in it).
    #[uniffi::constructor]
    pub fn open_file(name: String, file: Arc<FileBytes>, password: Option<String>) -> Result<Self, MoError> {
        Self::open(name, file.take(), password)
    }

    /// Whether the file asks for a password (as it would be saved now).
    pub fn has_password(&self) -> bool {
        self.lock.is_set()
    }

    /// Asks `password` for opening the saved file from now on; none takes it away.
    pub fn set_password(&self, password: Option<String>) {
        self.lock.set(password)
    }

    /// A new, empty workbook.
    #[uniffi::constructor]
    pub fn blank() -> Self {
        SheetDocument { doc: Mutex::new(GridDoc::blank()), lock: Lock::default() }
    }

    /// A new, empty workbook whose sheet is called `sheet` ("Sayfa1").
    #[uniffi::constructor]
    pub fn blank_named(sheet: String) -> Result<Self, MoError> {
        Ok(SheetDocument { doc: Mutex::new(GridDoc::blank_named(&sheet)?), lock: Lock::default() })
    }

    pub fn warnings(&self) -> Vec<String> {
        self.doc().warnings().to_vec()
    }

    /// Sheets cut short on opening. When not empty, saving over the opened file would lose the
    /// rows after each cut: the app must only offer "Save as" to a new file.
    pub fn truncated_sheets(&self) -> Vec<SheetTruncation> {
        self.doc()
            .truncated()
            .iter()
            .map(|t| SheetTruncation { sheet: t.sheet.clone(), index: t.index, rows_kept: t.rows_kept, last_row: t.last_row })
            .collect()
    }

    /// When the engine stopped reading the shared-string list part-way, the strings it kept
    /// (cells holding a later string opened empty).
    pub fn shared_strings_kept(&self) -> Option<u64> {
        self.doc().strings_kept()
    }

    /// Sheets the engine did not read at all (a dialog, macro or chart sheet, or a worksheet that
    /// could not be read and opened empty): saving over the opened file would delete them.
    pub fn unread_sheets(&self) -> Vec<String> {
        self.doc().unread_sheets().to_vec()
    }

    /// Parts the engine could not parse and left out (styles, comments, drawings…).
    pub fn skipped_parts(&self) -> Vec<String> {
        self.doc().skipped_parts().to_vec()
    }

    /// What else the opened XLSX file holds that saving it back would not write (hyperlinks past
    /// the engine's limits, slicers, macros in an `.xlsx`, what-if scenarios…). When not empty,
    /// the app must only offer "Save as" to a new file.
    pub fn losses(&self) -> Vec<SheetLoss> {
        self.doc().losses().iter().map(|&l| l.into()).collect()
    }

    /// Whether opening lost data the file holds (see [`SheetDocument::truncated_sheets`],
    /// [`SheetDocument::shared_strings_kept`], [`SheetDocument::unread_sheets`],
    /// [`SheetDocument::skipped_parts`] and [`SheetDocument::losses`]): the app must then never
    /// save over the opened file.
    pub fn opened_incomplete(&self) -> bool {
        self.doc().opened_incomplete()
    }

    pub fn sheet_names(&self) -> Vec<String> {
        self.doc().sheet_names()
    }

    pub fn active_sheet(&self) -> u32 {
        self.doc().active_sheet()
    }

    pub fn set_active_sheet(&self, sheet: u32) -> Result<(), MoError> {
        Ok(self.doc().set_active_sheet(sheet)?)
    }

    pub fn used_size(&self, sheet: u32) -> Result<SheetSize, MoError> {
        let s = self.doc().used_size(sheet)?;
        Ok(SheetSize { rows: s.rows, cols: s.cols })
    }

    /// Displayed texts of a window of cells, row by row.
    pub fn cell_texts(&self, sheet: u32, row: u32, col: u32, rows: u32, cols: u32) -> Result<Vec<String>, MoError> {
        Ok(self.doc().cell_texts(sheet, row, col, rows, cols)?)
    }

    /// The formula or typed value of one cell, as the formula bar shows it.
    pub fn edit_text(&self, sheet: u32, row: u32, col: u32) -> Result<String, MoError> {
        Ok(self.doc().edit_text(sheet, row, col)?)
    }

    /// Numbers and formulas typed and shown the Turkish way ("1.250,5", `=TOPLA(A1;A2)`).
    pub fn set_turkish(&self, on: bool) {
        self.doc().set_turkish(on)
    }

    /// Every function with its arguments and what it does (Turkish when Turkish is on).
    pub fn function_docs(&self) -> Vec<FunctionDoc> {
        self.doc()
            .function_docs()
            .into_iter()
            .map(|d| FunctionDoc { name: d.name, signature: d.signature, description: d.description, category: d.category.to_string() })
            .collect()
    }

    /// Function names to suggest while a formula is typed.
    pub fn function_names(&self) -> Vec<String> {
        self.doc().function_names()
    }

    /// Sorts the table around (`row`, `col`) of the active sheet (its current region) by column
    /// `col`, Turkish alphabet when Turkish is on. False when there is nothing to sort there.
    pub fn sort_column(&self, row: u32, col: u32, ascending: bool) -> Result<bool, MoError> {
        Ok(self.doc().sort_column(row, col, ascending)?)
    }

    /// Which sheets are hidden, in tab order (the tabs mark them).
    pub fn hidden_sheets(&self) -> Vec<bool> {
        self.doc().hidden_sheets()
    }

    /// The block of filled cells around (`row`, `col`) of the active sheet (Excel's current
    /// region) as [first row, first column, last row, last column].
    pub fn current_region(&self, row: u32, col: u32) -> Vec<u32> {
        self.doc().current_region(row, col).to_vec()
    }

    /// Sorts `range` of the active sheet by `keys` (GridCraft's `data.sort`); `header` keeps the
    /// first row on top (null: guessed).
    pub fn sort_range(&self, range: String, header: Option<bool>, keys: Vec<SheetSortKey>) -> Result<(), MoError> {
        let keys: Vec<mo_grid::SortKey> = keys.into_iter().map(|k| mo_grid::SortKey { col: k.col, descending: k.descending }).collect();
        Ok(self.doc().sort_range(&range, header, &keys)?)
    }

    /// What the person typed (a Turkish number, a date, a formula) as the engine reads it in a
    /// rule, a condition or a filter.
    pub fn engine_value(&self, text: String) -> String {
        self.doc().engine_value(&text)
    }

    /// The validation rule of cell (`row`, `col`) on the active sheet, if it has one.
    pub fn validation_at(&self, row: u32, col: u32) -> Option<SheetValidationRule> {
        self.doc().validation_at(row, col).map(|v| SheetValidationRule {
            ranges: v.ranges,
            kind: v.kind,
            operator: v.operator,
            formula1: v.formula1,
            formula2: v.formula2,
            ignore_blank: v.ignore_blank,
            input_title: v.input_title,
            input_message: v.input_message,
            error_style: v.error_style,
            error_title: v.error_title,
            error_message: v.error_message,
        })
    }

    /// Why `input` typed into (`row`, `col`) breaks the cell's validation rule (null: it passes).
    pub fn validate_input(&self, row: u32, col: u32, input: String) -> Option<SheetInputRefusal> {
        self.doc().validate_input(row, col, &input).map(|r| SheetInputRefusal { title: r.title, message: r.message, stop: r.stop })
    }

    /// The error cell (`row`, `col`) of `sheet` holds ("#DIV/0!", "#N/A"…), null for none.
    pub fn cell_error(&self, sheet: u32, row: u32, col: u32) -> Result<Option<String>, MoError> {
        Ok(self.doc().cell_error(sheet, row, col)?)
    }

    /// Filters column `col` of the active sheet by a condition (`data.filterBy` without `column`:
    /// `custom`, `top` or `aboveAverage`), compared values typed the person's way.
    pub fn filter_rule(&self, col: u32, rule_json: String) -> Result<(), MoError> {
        Ok(self.doc().filter_rule(col, &rule_json)?)
    }

    /// Cells whose text matches `query` as `options` say.
    pub fn find_cells_with(&self, query: String, options: SheetFindOptions) -> Result<Vec<SheetCellHit>, MoError> {
        Ok(self
            .doc()
            .find_cells_with(&query, &options.into())?
            .into_iter()
            .map(|h| SheetCellHit { sheet: h.sheet, row: h.row, col: h.col })
            .collect())
    }

    /// Replaces `find` with `with` as `options` say; returns how many cells changed.
    pub fn replace_all_with(&self, find: String, with: String, options: SheetFindOptions) -> Result<u32, MoError> {
        Ok(self.doc().replace_all_with(&find, &with, &options.into())?)
    }

    /// The workbook as a PDF with `page_setup` and `margins` (`pageLayout.pageSetup` and
    /// `pageLayout.margins` parameters) on `sheets`, made from a copy: the workbook is not changed.
    pub fn export_pdf_with(
        &self,
        sheets: Vec<u32>,
        page_setup: String,
        margins: String,
        all_sheets: bool,
        range: Option<String>,
        fit_to_page: bool,
    ) -> Result<Vec<u8>, MoError> {
        Ok(self.doc().export_pdf_with(&sheets, &page_setup, &margins, all_sheets, range.as_deref(), fit_to_page)?)
    }

    /// [`SheetDocument::export_pdf_with`] into native memory.
    pub fn export_pdf_with_file(
        &self,
        sheets: Vec<u32>,
        page_setup: String,
        margins: String,
        all_sheets: bool,
        range: Option<String>,
        fit_to_page: bool,
    ) -> Result<Arc<FileBytes>, MoError> {
        Ok(FileBytes::of(self.export_pdf_with(sheets, page_setup, margins, all_sheets, range, fit_to_page)?))
    }

    /// Enters what the person typed in (`row`, `col`) of the active sheet.
    pub fn set_input(&self, row: u32, col: u32, input: String) -> Result<(), MoError> {
        Ok(self.doc().set_input(row, col, &input)?)
    }

    /// Merged ranges as flat [first row, first column, last row, last column] quadruples.
    pub fn merges(&self, sheet: u32) -> Result<Vec<u32>, MoError> {
        Ok(self.doc().merges(sheet)?.into_iter().flatten().collect())
    }

    /// Column widths and row heights: the defaults and the lines that differ from them.
    pub fn sizes(&self, sheet: u32) -> Result<SheetSizes, MoError> {
        let s = self.doc().sizes(sheet)?;
        let (col_lines, col_sizes) = s.cols.into_iter().unzip();
        let (row_lines, row_sizes) = s.rows.into_iter().unzip();
        Ok(SheetSizes {
            col_lines,
            col_sizes,
            row_lines,
            row_sizes,
            default_col: s.default_col,
            default_row: s.default_row,
            frozen_rows: s.frozen_rows,
            frozen_cols: s.frozen_cols,
            zoom: s.zoom,
        })
    }

    /// How each cell of a `rows`×`cols` window looks, row by row.
    pub fn cell_looks(&self, sheet: u32, row: u32, col: u32, rows: u32, cols: u32) -> Result<Vec<CellLook>, MoError> {
        Ok(self
            .doc()
            .cell_looks(sheet, row, col, rows, cols)?
            .into_iter()
            .map(|l| CellLook {
                bold: l.bold,
                italic: l.italic,
                underline: l.underline,
                color: l.color,
                fill: l.fill,
                align: l.align,
                borders: l.borders,
                border_color: l.border_color,
                wrap: l.wrap,
                valign: l.valign,
                bar: l.bar,
                bar_color: l.bar_color,
                icon_kind: l.icon_kind,
                icon_index: l.icon_index,
                icon_count: l.icon_count,
                font_size: l.font_size,
                font_name: l.font_name,
                font_class: l.font_class,
                strike: l.strike,
                rotation: l.rotation,
                indent: l.indent,
                border_styles: l.border_styles,
                left_color: l.left_color,
                right_color: l.right_color,
                top_color: l.top_color,
                bottom_color: l.bottom_color,
                link: l.link,
            })
            .collect())
    }

    /// Every sheet in tab order with whether it is hidden and its tab colour.
    pub fn sheet_infos(&self) -> Vec<SheetInfo> {
        self.doc().sheet_infos().into_iter().map(|s| SheetInfo { name: s.name, hidden: s.hidden, tab_color: s.tab_color }).collect()
    }

    /// The hyperlinks of `sheet`, row by row.
    pub fn links(&self, sheet: u32) -> Result<Vec<SheetLink>, MoError> {
        Ok(self
            .doc()
            .links(sheet)?
            .into_iter()
            .map(|l| SheetLink { row: l.row, col: l.col, target: l.target, tooltip: l.tooltip, kind: l.kind })
            .collect())
    }

    /// Follows a link to a place in this workbook (GridCraft's `edit.goTo`): its sheet becomes
    /// the active one. Web and e-mail addresses are refused; the app opens those itself.
    pub fn follow_link(&self, target: String) -> Result<SheetLinkPlace, MoError> {
        let p = self.doc().follow_link(&target)?;
        Ok(SheetLinkPlace { sheet: p.sheet, row: p.row, col: p.col, end_row: p.end_row, end_col: p.end_col })
    }

    /// Runs a GridCraft command (e.g. `cell.set`, `home.bold`) with JSON parameters.
    pub fn execute(&self, id: String, params_json: String) -> Result<String, MoError> {
        Ok(self.doc().execute(&id, &params_json)?)
    }

    /// What changed in the workbook since the last call (everything, the first time), as it
    /// concerns `sheet`, the one shown: the app reads again only that after an edit.
    pub fn changes(&self, sheet: u32) -> SheetChanges {
        let c = self.doc().changes(sheet);
        SheetChanges {
            sheets: c.sheets,
            cells: c.cells,
            all_cells: c.all_cells,
            sizes: c.sizes,
            view: c.view,
            merges: c.merges,
            notes: c.notes,
            charts: c.charts,
            pictures: c.pictures,
            links: c.links,
            other_sheets: c.other_sheets,
            areas: c.areas.into_iter().flatten().collect(),
        }
    }

    pub fn is_dirty(&self) -> bool {
        self.doc().is_dirty()
    }

    /// Where the charts on `sheet` sit (anchor cell, offset and size in the grid's unit).
    pub fn charts(&self, sheet: u32) -> Result<Vec<SheetChartBox>, MoError> {
        Ok(self
            .doc()
            .charts(sheet)?
            .into_iter()
            .map(|c| SheetChartBox { index: c.index, row: c.row, col: c.col, dx: c.dx, dy: c.dy, width: c.width, height: c.height, is_chart: true })
            .collect())
    }

    /// Where the pictures on `sheet` sit (as for charts; `index` counts pictures).
    pub fn pictures(&self, sheet: u32) -> Result<Vec<SheetChartBox>, MoError> {
        Ok(self
            .doc()
            .pictures(sheet)?
            .into_iter()
            .map(|c| SheetChartBox { index: c.index, row: c.row, col: c.col, dx: c.dx, dy: c.dy, width: c.width, height: c.height, is_chart: false })
            .collect())
    }

    /// Picture `index` of `sheet` as its file's bytes (PNG or JPEG).
    pub fn picture_bytes(&self, sheet: u32, index: u32) -> Result<Vec<u8>, MoError> {
        Ok(self.doc().picture_bytes(sheet, index)?)
    }

    /// Changes chart `index` of `sheet` (GridCraft's `chart.set` parameters: type, title, at, dx,
    /// dy, width, height), or deletes it with `{"delete": true}`.
    pub fn change_chart(&self, sheet: u32, index: u32, params_json: String) -> Result<(), MoError> {
        Ok(self.doc().change_chart(sheet, index, &params_json)?)
    }

    /// Chart `index` of `sheet` drawn `scale` times its size: opaque RGBA pixels and its words.
    pub fn render_chart(&self, sheet: u32, index: u32, scale: f32) -> Result<SheetChartPicture, MoError> {
        let p = self.doc().render_chart(sheet, index, scale)?;
        Ok(SheetChartPicture {
            width: p.width,
            height: p.height,
            pixels: p.pixels,
            texts: p
                .texts
                .into_iter()
                .map(|t| SheetChartText {
                    x: t.x,
                    y: t.y,
                    text: t.text,
                    size: t.size,
                    color: t.color,
                    bold: t.bold,
                    align: t.align,
                    valign: t.valign,
                    rotation: t.rotation,
                })
                .collect(),
        })
    }

    /// The choices of cell (`row`, `col`)'s drop-down list on the active sheet (empty for none).
    pub fn list_choices(&self, row: u32, col: u32) -> Vec<String> {
        self.doc().list_choices(row, col)
    }

    /// The notes and comments of `sheet` (a thread's replies after it, one per line).
    pub fn notes(&self, sheet: u32) -> Result<Vec<SheetNote>, MoError> {
        Ok(self.doc().notes(sheet)?.into_iter().map(|n| SheetNote { row: n.row, col: n.col, author: n.author, text: n.text }).collect())
    }

    /// Cells of every sheet whose shown text contains `query` (Turkish case folding).
    pub fn find_cells(&self, query: String) -> Result<Vec<SheetCellHit>, MoError> {
        Ok(self.doc().find_cells(&query)?.into_iter().map(|h| SheetCellHit { sheet: h.sheet, row: h.row, col: h.col }).collect())
    }

    /// Replaces `find` with `with` in every typed (not formula) cell; returns how many changed.
    pub fn replace_all(&self, find: String, with: String) -> Result<u32, MoError> {
        Ok(self.doc().replace_all(&find, &with)?)
    }

    /// The different values of column `col` (active sheet) a filter can show, sorted.
    pub fn filter_values(&self, col: u32) -> Result<Vec<SheetFilterValue>, MoError> {
        Ok(self
            .doc()
            .filter_values(col)?
            .into_iter()
            .map(|f| SheetFilterValue { value: f.value, label: f.label, count: f.count, selected: f.selected })
            .collect())
    }

    /// Shows only the rows whose column `col` holds one of `values` ("" for blank cells).
    pub fn filter_column(&self, col: u32, values: Vec<String>) -> Result<(), MoError> {
        Ok(self.doc().filter_column(col, &values)?)
    }

    /// Shows every row again and takes the filter off the active sheet.
    pub fn remove_filter(&self) -> Result<(), MoError> {
        Ok(self.doc().remove_filter()?)
    }

    pub fn has_filter(&self) -> bool {
        self.doc().has_filter()
    }

    /// Encodes the workbook as `file_name`'s extension says (.xlsx by default).
    /// The workbook as a PDF following each sheet's Page Setup: every sheet when `all_sheets`,
    /// else the active one (only `range` of it, if given); `fit_to_page` puts each sheet on one page.
    pub fn export_pdf(&self, all_sheets: bool, range: Option<String>, fit_to_page: bool) -> Result<Vec<u8>, MoError> {
        Ok(self.doc().export_pdf(all_sheets, range.as_deref(), fit_to_page)?)
    }

    /// The workbook in the format `file_name`'s extension names, locked when it has a password.
    pub fn save(&self, file_name: String) -> Result<Vec<u8>, MoError> {
        let bytes = self.doc().save(&file_name)?;
        self.lock.seal(&file_name, bytes)
    }

    /// [`SheetDocument::save`] into native memory.
    pub fn save_file(&self, file_name: String) -> Result<Arc<FileBytes>, MoError> {
        Ok(FileBytes::of(self.save(file_name)?))
    }

    /// The active sheet as CSV for Turkish Excel: `;` between fields, decimal comma, dates day
    /// first, UTF-8 with a byte order mark. `save("x.csv")` keeps the engine's own CSV.
    pub fn save_turkish_csv(&self) -> Result<Vec<u8>, MoError> {
        Ok(self.doc().save_turkish_csv()?)
    }

    /// [`SheetDocument::save_turkish_csv`] into native memory.
    pub fn save_turkish_csv_file(&self) -> Result<Arc<FileBytes>, MoError> {
        Ok(FileBytes::of(self.save_turkish_csv()?))
    }
}

/// Page setup for turning plain text into a document, in points (1/72 inch).
#[derive(uniffi::Record)]
pub struct TextPage {
    pub width_pt: f32,
    pub height_pt: f32,
    pub landscape: bool,
    pub margin_pt: f32,
    pub font: String,
    pub size_pt: f32,
}

/// One rectangle of search match number `index` on page `page`, in page points.
#[derive(uniffi::Record)]
pub struct SearchHit {
    pub index: u32,
    pub page: u32,
    pub x: f32,
    pub y: f32,
    pub width: f32,
    pub height: f32,
}

/// Page size in points (1/72 inch).
#[derive(uniffi::Record)]
pub struct PageSize {
    pub width: f32,
    pub height: f32,
}

/// Premultiplied RGBA8 pixels, row by row: what an ARGB_8888 `Bitmap` holds in memory.
#[derive(uniffi::Record)]
pub struct Raster {
    pub width: u32,
    pub height: u32,
    pub pixels: Vec<u8>,
}

impl From<mo_word::Raster> for Raster {
    fn from(r: mo_word::Raster) -> Raster {
        Raster { width: r.width, height: r.height, pixels: r.pixels }
    }
}

impl From<mo_deck::Raster> for Raster {
    fn from(r: mo_deck::Raster) -> Raster {
        Raster { width: r.width, height: r.height, pixels: r.pixels }
    }
}

/// A word-processing document (DOCX, DOC, ODT, RTF, …) open in the WordCraft engine.
#[derive(uniffi::Object)]
pub struct WordDocument {
    doc: Mutex<WordDoc>,
    lock: Lock,
}

impl WordDocument {
    fn doc(&self) -> MutexGuard<'_, WordDoc> {
        self.doc.lock().unwrap_or_else(std::sync::PoisonError::into_inner)
    }
}

/// Something a Word-processing file holds that opening left out (see [`WordDocument::losses`]).
#[derive(uniffi::Enum, Clone, Copy, Debug, PartialEq, Eq)]
pub enum WordLoss {
    /// Part of the file is damaged or past the engine's limits.
    Damaged,
    /// The file holds another format than its name says.
    OtherFormat,
    Notes,
    Comments,
    /// Text boxes and drawing shapes.
    Shapes,
    /// Embedded objects (charts, formulas, OLE objects).
    Objects,
    /// Pictures the engine cannot keep.
    Pictures,
    Forms,
    /// A web page's scripts, style sheets, media and pictures from other files.
    WebContent,
    /// Formatting the format has no place for (a UDF's links, borders, some list styles…); the text stays.
    Formatting,
    /// An e-signature (a UDF's): it signs the old text, so saving leaves it out.
    Signature,
    Other,
}

impl From<mo_word::Loss> for WordLoss {
    fn from(l: mo_word::Loss) -> Self {
        use mo_word::Loss as L;
        match l {
            L::Damaged => WordLoss::Damaged,
            L::OtherFormat => WordLoss::OtherFormat,
            L::Notes => WordLoss::Notes,
            L::Comments => WordLoss::Comments,
            L::Shapes => WordLoss::Shapes,
            L::Objects => WordLoss::Objects,
            L::Pictures => WordLoss::Pictures,
            L::Forms => WordLoss::Forms,
            L::WebContent => WordLoss::WebContent,
            L::Formatting => WordLoss::Formatting,
            L::Signature => WordLoss::Signature,
            L::Other => WordLoss::Other,
        }
    }
}

/// Where the caret is drawn on a Word page, in points.
#[derive(uniffi::Record)]
pub struct WordCaret {
    pub page: u32,
    pub x: f32,
    pub top: f32,
    pub height: f32,
}

#[uniffi::export]
impl WordDocument {
    /// Runs the WordCraft command `id` (`text.insert`, `format.bold`, `edit.undo`…) with JSON
    /// `params` (empty for none); returns its JSON result.
    pub fn execute(&self, id: String, params: String) -> Result<String, MoError> {
        Ok(self.doc().execute(&id, &params)?)
    }

    /// The table the caret is in (cell texts and merged areas), to export to a spreadsheet;
    /// None outside a table.
    pub fn table_at_caret(&self) -> Option<DocTable> {
        self.doc().table_at_caret().map(|t| DocTable::new(t.rows, t.cols, t.cells, &t.merges))
    }

    /// What opening could not keep (an e-book's fonts, an e-mail's remote pictures…).
    pub fn notes(&self) -> Vec<String> {
        self.doc().notes().to_vec()
    }

    /// What the opened file holds that opening left out (a damaged part, an ODT's notes, a web
    /// page's style sheets…). When not empty, saving over the opened file would delete it: the app
    /// must only offer "Save as" to a new file.
    pub fn losses(&self) -> Vec<WordLoss> {
        self.doc().losses().iter().map(|&l| l.into()).collect()
    }

    /// Whether opening left out something the file holds (see [`WordDocument::losses`]).
    pub fn opened_incomplete(&self) -> bool {
        self.doc().opened_incomplete()
    }

    /// What saving as `file_name` would leave out of the file (for a UDF: some lists, links, comments,
    /// its e-signature…), to tell the person before writing it. Empty for the other formats.
    pub fn save_losses(&self, file_name: String) -> Vec<WordLoss> {
        self.doc().save_losses(&file_name).iter().map(|&l| l.into()).collect()
    }

    /// For a document restored from a recovery copy of `original`'s edits: takes over the file
    /// `original` was opened from (a UDF's other parts and e-signature), so saving in place
    /// keeps them.
    pub fn adopt_original(&self, original: std::sync::Arc<WordDocument>) {
        if std::ptr::eq(self, &*original) {
            return;
        }
        let from = original.doc();
        self.doc().adopt_original(&from);
    }

    /// The names of the files carried inside (an e-mail's attachments).
    pub fn attachment_names(&self) -> Vec<String> {
        self.doc().attachment_names()
    }

    /// Attachment `index`'s bytes.
    pub fn attachment(&self, index: u32) -> Result<Vec<u8>, MoError> {
        self.doc().attachment(index).map(<[u8]>::to_vec).ok_or_else(|| MoError::NotFound(format!("no attachment {index}")))
    }

    /// Puts the caret at (`x`, `y`) points on `page`, or extends the selection there.
    pub fn tap(&self, page: u32, x: f32, y: f32, extend: bool) -> Result<(), MoError> {
        Ok(self.doc().tap(page, x, y, extend)?)
    }

    /// Where the caret is drawn, if it is on a page.
    pub fn caret(&self) -> Option<WordCaret> {
        self.doc().caret().map(|c| WordCaret { page: c.page, x: c.x, top: c.top, height: c.height })
    }

    /// The selection's rectangles (none for a bare caret).
    pub fn selection(&self) -> Vec<SearchHit> {
        self.doc().selection().into_iter().map(|b| SearchHit { index: 0, page: b.page, x: b.x, y: b.y, width: b.w, height: b.h }).collect()
    }

    pub fn selected_text(&self) -> String {
        self.doc().selected_text()
    }

    /// Whether the selection is one picture or shape (a tap on it selects it), ready for sizing.
    pub fn object_selected(&self) -> bool {
        self.doc().object_selected()
    }

    /// Where the selected picture or shape is drawn, when one is selected (`index` is 0).
    pub fn selected_object_box(&self) -> Option<SearchHit> {
        self.doc().selected_object_box().map(|b| SearchHit { index: 0, page: b.page, x: b.x, y: b.y, width: b.w, height: b.h })
    }

    /// Edits not yet saved.
    pub fn is_dirty(&self) -> bool {
        self.doc().is_dirty() || self.lock.is_changed()
    }

    /// The document was just saved.
    pub fn mark_saved(&self) {
        self.doc().mark_saved();
        self.lock.saved();
    }

    /// Opens DOCX/DOCM/DOTX, DOC, ODT, RTF, HTML, Markdown or text bytes. A locked file asks for
    /// its `password` ([`MoError::NeedsPassword`]) and is saved locked with it again.
    #[uniffi::constructor]
    pub fn open(name: String, bytes: Vec<u8>, password: Option<String>) -> Result<Self, MoError> {
        let (package, locked) = unlocked(bytes, password.as_deref())?;
        let doc = WordDoc::open(&name, &package, password.as_deref())?;
        let kept = password.filter(|_| locked || doc.was_locked());
        Ok(WordDocument { doc: Mutex::new(doc), lock: Lock::new(kept) })
    }

    /// [`WordDocument::open`] of a `file` handed over in native memory (nothing is left in it).
    #[uniffi::constructor]
    pub fn open_file(name: String, file: Arc<FileBytes>, password: Option<String>) -> Result<Self, MoError> {
        Self::open(name, file.take(), password)
    }

    /// Whether the file asks for a password (as it would be saved now).
    pub fn has_password(&self) -> bool {
        self.lock.is_set()
    }

    /// Asks `password` for opening the saved file from now on; none takes it away.
    pub fn set_password(&self, password: Option<String>) {
        self.lock.set(password)
    }

    /// Plain text laid out on `page`, one paragraph per line, for converting to PDF, DOCX…
    #[uniffi::constructor]
    pub fn from_text(bytes: Vec<u8>, page: TextPage) -> Self {
        let page = mo_word::TextPage {
            width_pt: page.width_pt,
            height_pt: page.height_pt,
            landscape: page.landscape,
            margin_pt: page.margin_pt,
            font: page.font,
            size_pt: page.size_pt,
        };
        WordDocument { doc: Mutex::new(WordDoc::from_text(&bytes, &page)), lock: Lock::default() }
    }

    pub fn page_count(&self) -> u32 {
        self.doc().page_count()
    }

    pub fn page_size(&self, page: u32) -> Result<PageSize, MoError> {
        let (width, height) = self.doc().page_size(page)?;
        Ok(PageSize { width, height })
    }

    /// The whole page at `scale` pixels per point; `dark` draws it for night reading.
    pub fn render_page(&self, page: u32, scale: f32, dark: bool) -> Result<Raster, MoError> {
        Ok(self.doc().render_page(page, scale, dark)?.into())
    }

    /// The document in the format `file_name`'s extension names (pdf, docx, odt, rtf, txt, md,
    /// html, udf); a Word file is locked when the document has a password.
    pub fn export(&self, file_name: String) -> Result<Vec<u8>, MoError> {
        let bytes = self.doc().export(&file_name)?;
        self.lock.seal(&file_name, bytes)
    }

    /// [`WordDocument::export`] into native memory.
    pub fn export_file(&self, file_name: String) -> Result<Arc<FileBytes>, MoError> {
        Ok(FileBytes::of(self.export(file_name)?))
    }

    /// The file carries an e-signature (UYAP UDF); it is not verified.
    pub fn is_signed(&self) -> bool {
        self.doc().is_signed()
    }

    /// The body text starting on each page, for reading aloud.
    pub fn page_texts(&self) -> Vec<String> {
        self.doc().page_texts()
    }

    /// The body text starting on `page` alone (its entry of `page_texts`), cheap enough to ask
    /// again after every edit: for a screen reader.
    pub fn page_text(&self, page: u32) -> Result<String, MoError> {
        Ok(self.doc().page_text(page)?)
    }

    /// Where `query` appears in the body, ignoring case, accents and dotted/dotless i.
    pub fn find(&self, query: String) -> Vec<SearchHit> {
        self.doc().find(&query).into_iter().map(|h| SearchHit { index: h.index, page: h.page, x: h.x, y: h.y, width: h.w, height: h.h }).collect()
    }

    /// A `width`×`height` tile whose corner is pixel `(x, y)` of the page drawn at `scale`.
    #[allow(clippy::too_many_arguments)]
    pub fn render_tile(&self, page: u32, scale: f32, x: f32, y: f32, width: u32, height: u32, dark: bool) -> Result<Raster, MoError> {
        Ok(self.doc().render_tile(page, scale, x, y, width, height, dark)?.into())
    }
}

/// A presentation (PPTX, PPSX, POTX) open in the DeckCraft renderer.
#[derive(uniffi::Object)]
pub struct SlidesDocument {
    doc: Mutex<DeckDoc>,
    lock: Lock,
}

impl SlidesDocument {
    fn doc(&self) -> MutexGuard<'_, DeckDoc> {
        self.doc.lock().unwrap_or_else(std::sync::PoisonError::into_inner)
    }
}

/// Where a chart sits: anchor cell, offset from its corner and size, in the grid's unit.
#[derive(uniffi::Record)]
pub struct SheetChartBox {
    pub index: u32,
    pub row: u32,
    pub col: u32,
    pub dx: f32,
    pub dy: f32,
    pub width: f32,
    pub height: f32,
    /// A chart (true) or a picture.
    pub is_chart: bool,
}

/// A chart drawn: opaque RGBA pixels and the words to write over them.
#[derive(uniffi::Record)]
pub struct SheetChartPicture {
    pub width: u32,
    pub height: u32,
    pub pixels: Vec<u8>,
    pub texts: Vec<SheetChartText>,
}

/// A word on a chart, anchored at (`x`, `y`) by `align` (0 left, 1 centre, 2 right) and `valign`
/// (0 top, 1 middle, 2 bottom), turned `rotation` radians; `color` ARGB.
#[derive(uniffi::Record)]
pub struct SheetChartText {
    pub x: f32,
    pub y: f32,
    pub text: String,
    pub size: f32,
    pub color: u32,
    pub bold: bool,
    pub align: u8,
    pub valign: u8,
    pub rotation: f32,
}

/// A note or comment on a cell.
#[derive(uniffi::Record)]
pub struct SheetNote {
    pub row: u32,
    pub col: u32,
    pub author: String,
    pub text: String,
}

/// A sheet the engine stopped reading part-way on opening (see [`SheetDocument::truncated_sheets`]).
#[derive(uniffi::Record)]
pub struct SheetTruncation {
    pub sheet: String,
    pub index: u32,
    /// Rows the engine read before it stopped.
    pub rows_kept: u64,
    /// The last row (1-based) the sheet now holds: everything after it in the file is missing.
    pub last_row: u32,
}

/// Something an opened XLSX file holds that saving it back would not write (see
/// [`SheetDocument::losses`]).
#[derive(uniffi::Enum, Clone, Copy, Debug, PartialEq, Eq)]
pub enum SheetLoss {
    /// Hyperlinks past the engine's limits, links to other workbooks or data connections.
    Links,
    ConditionalFormats,
    PivotTables,
    /// Slicers and timelines.
    Slicers,
    /// Charts, embedded objects, grouped shapes, ink, pictures in cells, controls.
    Drawings,
    /// A VBA project the file's type cannot hold or the engine could not read.
    Macros,
    /// Formulas kept only as their values (what-if data tables, Python cells…).
    Formulas,
    /// AutoFilter criteria (date filters).
    Filters,
    /// Cell values the engine could not read.
    CellValues,
    /// What-if scenarios, custom views, a data model, sharing settings, unknown parts…
    Other,
}

impl From<mo_grid::Loss> for SheetLoss {
    fn from(l: mo_grid::Loss) -> Self {
        use mo_grid::Loss as L;
        match l {
            L::Links => SheetLoss::Links,
            L::ConditionalFormats => SheetLoss::ConditionalFormats,
            L::PivotTables => SheetLoss::PivotTables,
            L::Slicers => SheetLoss::Slicers,
            L::Drawings => SheetLoss::Drawings,
            L::Macros => SheetLoss::Macros,
            L::Formulas => SheetLoss::Formulas,
            L::Filters => SheetLoss::Filters,
            L::CellValues => SheetLoss::CellValues,
            L::Other => SheetLoss::Other,
        }
    }
}

/// A cell [`SheetDocument::find_cells`] found.
#[derive(uniffi::Record)]
pub struct SheetCellHit {
    pub sheet: u32,
    pub row: u32,
    pub col: u32,
}

/// One level of a sort: a column (0-based) and its order.
#[derive(uniffi::Record)]
pub struct SheetSortKey {
    pub col: u32,
    pub descending: bool,
}

/// How Find and Replace look: case as typed, the whole cell only, in formulas (else the values
/// shown), in every sheet (else the active one).
#[derive(uniffi::Record)]
pub struct SheetFindOptions {
    pub match_case: bool,
    pub whole_cell: bool,
    pub formulas: bool,
    pub workbook: bool,
}

impl From<SheetFindOptions> for mo_grid::FindOptions {
    fn from(o: SheetFindOptions) -> Self {
        mo_grid::FindOptions { match_case: o.match_case, whole_cell: o.whole_cell, formulas: o.formulas, workbook: o.workbook }
    }
}

/// A cell's data validation rule as the rule dialog shows it (see `mo_grid::ValidationRule`).
#[derive(uniffi::Record)]
pub struct SheetValidationRule {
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

/// Why a typed value breaks a cell's rule; `stop` refuses it, otherwise it is a warning.
#[derive(uniffi::Record)]
pub struct SheetInputRefusal {
    pub title: String,
    pub message: String,
    pub stop: bool,
}

/// One value a column filter can show: as matched (`value`, "" for blank cells), as shown,
/// how many rows hold it and whether the filter shows it now.
#[derive(uniffi::Record)]
pub struct SheetFilterValue {
    pub value: String,
    pub label: String,
    pub count: u32,
    pub selected: bool,
}

/// A shape with text on a slide: its id, its box in points and its text.
#[derive(uniffi::Record)]
pub struct SlideText {
    pub id: u32,
    pub x: f32,
    pub y: f32,
    pub width: f32,
    pub height: f32,
    pub text: String,
    /// For a table cell: its row and column (both -1 for a text box or placeholder).
    pub row: i32,
    pub col: i32,
}

/// One place find in slides matched (see [`SlidesDocument::find_text`]).
#[derive(uniffi::Record)]
pub struct SlideFindHit {
    pub slide: u32,
    /// The shape whose text matched (for a table cell, the table); 0 in the speaker notes.
    pub id: u32,
    /// For a table cell: its row and column (both -1 otherwise).
    pub row: i32,
    pub col: i32,
    /// The match is in the slide's speaker notes (the box is then all 0).
    pub notes: bool,
    /// The shape's or cell's box in slide points.
    pub x: f32,
    pub y: f32,
    pub width: f32,
    pub height: f32,
    /// Where the match is in the shape's text (as `text_shapes` or `notes` give it), in
    /// characters (Unicode code points), end excluded.
    pub start: u32,
    pub end: u32,
    /// A short line around the match: `before` + `matched` + `after`.
    pub before: String,
    /// The words as the slide writes them ("Şirket" for "sirket").
    pub matched: String,
    pub after: String,
}

/// A change to the look of a slide object's text or box.
#[derive(uniffi::Enum)]
pub enum SlideStyle {
    /// Every letter `step` points larger (smaller when negative).
    TextSize {
        step: f64,
    },
    Bold {
        on: bool,
    },
    Italic {
        on: bool,
    },
    /// 0xRRGGBB.
    TextColor {
        rgb: u32,
    },
    /// 0 left, 1 centre, 2 right, 3 justified.
    Align {
        align: u8,
    },
    /// 0xRRGGBB, or none for a clear box.
    Fill {
        rgb: Option<u32>,
    },
    /// A font family for all of the text.
    Font {
        name: String,
    },
}

#[derive(uniffi::Enum)]
pub enum SlideObjectKind {
    Text,
    Picture,
    Table,
    Other,
}

/// A word recognised on a page: its text and box as fractions of the displayed page (y down).
#[derive(uniffi::Record)]
pub struct OcrWord {
    pub text: String,
    pub left: f64,
    pub top: f64,
    pub right: f64,
    pub bottom: f64,
}

#[derive(uniffi::Record)]
pub struct OcrPage {
    pub page: u32,
    pub words: Vec<OcrWord>,
}

impl OcrPage {
    fn into_core(self) -> mo_pdf::OcrPage {
        mo_pdf::OcrPage { page: self.page, words: self.words.into_iter().map(|w| (w.text, [w.left, w.top, w.right, w.bottom])).collect() }
    }
}

/// One of PowerPoint's built-in table styles, as the slide editor's gallery offers it.
#[derive(uniffi::Record)]
pub struct SlideTableStyle {
    /// The id for `set_table_style` ("medium2-accent3").
    pub id: String,
    /// "none", "grid", "themed1", "themed2", "light1"…"light3", "medium1"…"medium4", "dark1", "dark2".
    pub family: String,
    /// 0 plain, else the accent (Dark Style 2: 1, 3, 5 for its accent pairs).
    pub accent: u8,
    /// Office's English name ("Medium Style 2 - Accent 3").
    pub name: String,
    /// The theme colour it is made from (0xRRGGBB).
    pub color: u32,
    /// A `preview_rows`×`preview_cols` sample table in the style, row by row.
    pub preview: Vec<SlideTablePreviewCell>,
    pub preview_rows: u32,
    pub preview_cols: u32,
}

/// A cell of a style's sample table: fill and text colour as 0xAARRGGBB (opaque), borders left,
/// right, top, bottom (alpha 0 for none).
#[derive(uniffi::Record)]
pub struct SlideTablePreviewCell {
    pub fill: u32,
    pub text: u32,
    pub left: u32,
    pub right: u32,
    pub top: u32,
    pub bottom: u32,
}

/// The parts of a table its style marks out (PowerPoint's Table Design check boxes).
#[derive(uniffi::Record)]
pub struct SlideTableOptions {
    pub header_row: bool,
    pub total_row: bool,
    pub banded_rows: bool,
    pub first_column: bool,
    pub last_column: bool,
    pub banded_columns: bool,
}

/// A table's size, style and options.
#[derive(uniffi::Record)]
pub struct SlideTableInfo {
    pub rows: u32,
    pub cols: u32,
    /// The built-in style's id, or "" for a style of the file's own.
    pub style: String,
    pub style_name: String,
    pub options: SlideTableOptions,
}

/// A rectangle of table cells, corners included.
#[derive(uniffi::Record)]
pub struct SlideCellRange {
    pub first_row: u32,
    pub first_col: u32,
    pub last_row: u32,
    pub last_col: u32,
}

/// How a table cell looks now, for the format tools.
#[derive(uniffi::Record)]
pub struct SlideCellState {
    pub bold: bool,
    pub italic: bool,
    /// 0 left, 1 centre, 2 right, 3 justified.
    pub align_h: u8,
    /// 0 top, 1 middle, 2 bottom.
    pub align_v: u8,
    pub row_span: u32,
    pub col_span: u32,
    /// Its own fill (0xRRGGBB), none when the style fills it.
    pub fill: Option<u32>,
    pub margin_left: f64,
    pub margin_right: f64,
    pub margin_top: f64,
    pub margin_bottom: f64,
}

/// A change to a table's rows, columns or merged cells at the selected cells.
#[derive(uniffi::Enum)]
pub enum SlideTableEdit {
    InsertRowAbove,
    InsertRowBelow,
    InsertColumnLeft,
    InsertColumnRight,
    DeleteRows,
    DeleteColumns,
    Merge,
    Split,
    DistributeRows,
    DistributeColumns,
}

/// Which borders of the selected cells a border change applies to.
#[derive(uniffi::Enum)]
pub enum SlideBorders {
    All,
    Outer,
    Inner,
    Top,
    Bottom,
    Left,
    Right,
}

/// A change to the look of the selected table cells.
#[derive(uniffi::Enum)]
pub enum SlideCellFormat {
    /// 0xRRGGBB, or none for no fill (the slide shows through).
    Fill {
        rgb: Option<u32>,
    },
    /// Lines of 0xRRGGBB, `width` points wide.
    Borders {
        which: SlideBorders,
        rgb: u32,
        width: f64,
    },
    /// No lines (the style's hidden too).
    NoBorders {
        which: SlideBorders,
    },
    /// 0 left, 1 centre, 2 right, 3 justified.
    AlignH {
        align: u8,
    },
    /// 0 top, 1 middle, 2 bottom.
    AlignV {
        align: u8,
    },
    /// Points.
    Margins {
        left: f64,
        right: f64,
        top: f64,
        bottom: f64,
    },
    TextColor {
        rgb: u32,
    },
    Bold {
        on: bool,
    },
    Italic {
        on: bool,
    },
    /// Every letter `step` points larger (smaller when negative).
    TextSize {
        step: f64,
    },
    /// Fill and borders back to the table style's.
    ClearFormatting,
}

fn deck_range(r: &SlideCellRange) -> mo_deck::CellRange {
    mo_deck::CellRange { r0: r.first_row, c0: r.first_col, r1: r.last_row, c1: r.last_col }
}

fn deck_borders(b: SlideBorders) -> mo_deck::BorderSet {
    match b {
        SlideBorders::All => mo_deck::BorderSet::All,
        SlideBorders::Outer => mo_deck::BorderSet::Outer,
        SlideBorders::Inner => mo_deck::BorderSet::Inner,
        SlideBorders::Top => mo_deck::BorderSet::Top,
        SlideBorders::Bottom => mo_deck::BorderSet::Bottom,
        SlideBorders::Left => mo_deck::BorderSet::Left,
        SlideBorders::Right => mo_deck::BorderSet::Right,
    }
}

/// An object on a slide that can be moved: its id, its box in points and what it is.
#[derive(uniffi::Record)]
pub struct SlideObject {
    pub id: u32,
    pub x: f32,
    pub y: f32,
    pub width: f32,
    pub height: f32,
    /// Clockwise degrees about the box's centre.
    pub rotation: f32,
    pub kind: SlideObjectKind,
}

#[uniffi::export]
impl SlidesDocument {
    /// Opens PPTX, PPSX, POTX, PPT or ODP bytes. A locked file asks for its `password`
    /// ([`MoError::NeedsPassword`]) and is saved locked with it again.
    #[uniffi::constructor(default(password = None))]
    pub fn open(bytes: Vec<u8>, password: Option<String>) -> Result<Self, MoError> {
        let (package, locked) = unlocked(bytes, password.as_deref())?;
        Ok(SlidesDocument { doc: Mutex::new(DeckDoc::open(&package)?), lock: Lock::new(password.filter(|_| locked)) })
    }

    /// [`SlidesDocument::open`] of a `file` handed over in native memory (nothing is left in it).
    #[uniffi::constructor(default(password = None))]
    pub fn open_file(file: Arc<FileBytes>, password: Option<String>) -> Result<Self, MoError> {
        Self::open(file.take(), password)
    }

    /// Whether the file asks for a password (as it would be saved now).
    pub fn has_password(&self) -> bool {
        self.lock.is_set()
    }

    /// Asks `password` for opening the saved file from now on; none takes it away.
    pub fn set_password(&self, password: Option<String>) {
        self.lock.set(password)
    }

    pub fn warnings(&self) -> Vec<String> {
        self.doc().warnings().to_vec()
    }

    /// Whether opening left out something the file holds (a slide, master, layout, notes page or
    /// picture that could not be read, or a `.ppt`/`.odp` read into a PowerPoint model): saving
    /// over the opened file would delete it, so the app must only offer "Save as".
    pub fn opened_incomplete(&self) -> bool {
        self.doc().opened_incomplete()
    }

    pub fn slide_count(&self) -> u32 {
        self.doc().slide_count()
    }

    /// Slide size in points (the same for every slide).
    pub fn slide_size(&self) -> PageSize {
        let (width, height) = self.doc().slide_size();
        PageSize { width, height }
    }

    pub fn notes(&self, slide: u32) -> Result<String, MoError> {
        Ok(self.doc().notes(slide)?)
    }

    /// Makes `slide`'s speaker notes read `text` (`\n` between paragraphs).
    pub fn set_notes(&self, slide: u32, text: String) -> Result<(), MoError> {
        Ok(self.doc().set_notes(slide, &text)?)
    }

    /// The presentation as a PDF, one slide per page.
    pub fn export_pdf(&self) -> Result<Vec<u8>, MoError> {
        Ok(self.doc().export_pdf()?)
    }

    /// [`SlidesDocument::export_pdf`] into native memory.
    pub fn export_pdf_file(&self) -> Result<Arc<FileBytes>, MoError> {
        Ok(FileBytes::of(self.export_pdf()?))
    }

    /// The whole slide at `scale` pixels per point.
    pub fn render_slide(&self, slide: u32, scale: f32) -> Result<Raster, MoError> {
        Ok(self.doc().render_slide(slide, scale)?.into())
    }

    /// A `width`×`height` tile whose corner is pixel `(x, y)` of the slide drawn at `scale`.
    pub fn render_tile(&self, slide: u32, scale: f32, x: f32, y: f32, width: u32, height: u32) -> Result<Raster, MoError> {
        Ok(self.doc().render_tile(slide, scale, x, y, width, height)?.into())
    }

    /// The shapes with text on `slide` (to tap on and edit).
    pub fn text_shapes(&self, slide: u32) -> Result<Vec<SlideText>, MoError> {
        Ok(self
            .doc()
            .text_shapes(slide)?
            .into_iter()
            .map(|t| SlideText {
                id: t.id,
                x: t.x,
                y: t.y,
                width: t.w,
                height: t.h,
                text: t.text,
                row: t.cell.map_or(-1, |c| c.0 as i32),
                col: t.cell.map_or(-1, |c| c.1 as i32),
            })
            .collect())
    }

    /// Makes cell (`row`, `col`) of table `id` on `slide` read `text`.
    pub fn set_cell_text(&self, slide: u32, id: u32, row: u32, col: u32, text: String) -> Result<(), MoError> {
        Ok(self.doc().set_cell_text(slide, id, row, col, &text)?)
    }

    /// Where `query` is found on the slides: shapes in reading order, table cells and grouped
    /// shapes, then speaker notes; Turkish folding as the search inside files ("sirket" finds
    /// "Şirket"). At most `max` places.
    pub fn find_text(&self, query: String, max: u32) -> Vec<SlideFindHit> {
        self.doc()
            .find(&query, max)
            .into_iter()
            .map(|h| SlideFindHit {
                slide: h.slide,
                id: h.id,
                row: h.cell.map_or(-1, |c| c.0 as i32),
                col: h.cell.map_or(-1, |c| c.1 as i32),
                notes: h.notes,
                x: h.x,
                y: h.y,
                width: h.w,
                height: h.h,
                start: h.start,
                end: h.end,
                before: h.before,
                matched: h.matched,
                after: h.after,
            })
            .collect()
    }

    /// Every place [`SlidesDocument::find_text`] finds `query` made to read `with`, as one undo
    /// step, the text around keeping its formatting. Returns how many places changed.
    pub fn replace_all(&self, query: String, with: String) -> Result<u32, MoError> {
        Ok(self.doc().replace_all(&query, &with)?)
    }

    /// The objects on `slide` that can be moved, front-most last.
    pub fn objects(&self, slide: u32) -> Result<Vec<SlideObject>, MoError> {
        Ok(self
            .doc()
            .objects(slide)?
            .into_iter()
            .map(|o| SlideObject {
                id: o.id,
                x: o.x,
                y: o.y,
                width: o.w,
                height: o.h,
                rotation: o.rot,
                kind: match o.kind {
                    mo_deck::ObjectKind::Text => SlideObjectKind::Text,
                    mo_deck::ObjectKind::Picture => SlideObjectKind::Picture,
                    mo_deck::ObjectKind::Table => SlideObjectKind::Table,
                    mo_deck::ObjectKind::Other => SlideObjectKind::Other,
                },
            })
            .collect())
    }

    /// Moves object `id` by (`dx`, `dy`) points, scales it by `scale` about its centre and turns
    /// it `rotate` degrees clockwise.
    pub fn place_object(&self, slide: u32, id: u32, dx: f64, dy: f64, scale: f64, rotate: f64) -> Result<(), MoError> {
        Ok(self.doc().place_object(slide, id, dx, dy, scale, rotate)?)
    }

    /// Object `id` given the box (`x`, `y`, `width`, `height`) in points, keeping its turn: a text
    /// box's text flows anew (its letters keep their size), a picture or shape is stretched.
    pub fn set_object_box(&self, slide: u32, id: u32, x: f64, y: f64, width: f64, height: f64) -> Result<(), MoError> {
        Ok(self.doc().set_object_box(slide, id, x, y, width, height)?)
    }

    /// The whole slide at `scale` with object `id` left out (what is behind it).
    pub fn render_slide_without(&self, slide: u32, id: u32, scale: f32) -> Result<Raster, MoError> {
        Ok(self.doc().render_slide_without(slide, id, scale)?.into())
    }

    /// A new text box reading `text` in the middle of `slide`; returns its id.
    pub fn add_text_box(&self, slide: u32, text: String) -> Result<u32, MoError> {
        Ok(self.doc().add_text_box(slide, &text)?)
    }

    /// Picture `data` (PNG or JPEG, `width`×`height` pixels) in the middle of `slide`; returns its id.
    pub fn add_picture(&self, slide: u32, data: Vec<u8>, width: u32, height: u32) -> Result<u32, MoError> {
        Ok(self.doc().add_picture(slide, data, width, height)?)
    }

    /// A new shape ("rect", "roundRect", "ellipse", "triangle", "rightArrow", "star5", "heart"
    /// or "wedgeRoundRectCallout") filled with 0xRRGGBB in the middle of `slide`; returns its id.
    pub fn add_shape(&self, slide: u32, preset: String, fill: u32) -> Result<u32, MoError> {
        Ok(self.doc().add_shape(slide, &preset, fill)?)
    }

    /// A copy of object `id` a little below and right of it; returns its id.
    pub fn duplicate_object(&self, slide: u32, id: u32) -> Result<u32, MoError> {
        Ok(self.doc().duplicate_object(slide, id)?)
    }

    /// Moves object `id` of slide `from` to slide `to` (same place, on top); returns its new id.
    pub fn move_object_to_slide(&self, from: u32, id: u32, to: u32) -> Result<u32, MoError> {
        Ok(self.doc().move_object_to_slide(from, id, to)?)
    }

    /// Object `id` brought in front of the others, or sent behind them.
    pub fn arrange_object(&self, slide: u32, id: u32, to_front: bool) -> Result<(), MoError> {
        Ok(self.doc().arrange_object(slide, id, to_front)?)
    }

    /// PowerPoint's 74 built-in table styles, coloured from `slide`'s theme, with previews showing
    /// table `table`'s parts (header row, banded rows…) as they are on.
    pub fn table_styles(&self, slide: u32, table: Option<u32>) -> Result<Vec<SlideTableStyle>, MoError> {
        Ok(self
            .doc()
            .table_style_choices(slide, table)?
            .into_iter()
            .map(|c| SlideTableStyle {
                id: c.id,
                family: c.family,
                accent: c.accent,
                name: c.name,
                color: c.color,
                preview: c
                    .preview
                    .into_iter()
                    .map(|p| SlideTablePreviewCell {
                        fill: p.fill,
                        text: p.text,
                        left: p.borders[0],
                        right: p.borders[1],
                        top: p.borders[2],
                        bottom: p.borders[3],
                    })
                    .collect(),
                preview_rows: mo_deck::PREVIEW_ROWS as u32,
                preview_cols: mo_deck::PREVIEW_COLS as u32,
            })
            .collect())
    }

    /// Gives table `id` on `slide` the built-in style `style` (an id from `table_styles`); the
    /// parts it has on stay on, its own cell fills are taken off. Saved with the style's GUID and
    /// definition, as PowerPoint writes it.
    pub fn set_table_style(&self, slide: u32, id: u32, style: String) -> Result<(), MoError> {
        Ok(self.doc().set_table_style(slide, id, &style)?)
    }

    /// Table `id`'s size, style and options.
    pub fn table_info(&self, slide: u32, id: u32) -> Result<SlideTableInfo, MoError> {
        let i = self.doc().table_info(slide, id)?;
        let o = i.options;
        Ok(SlideTableInfo {
            rows: i.rows,
            cols: i.cols,
            style: i.style,
            style_name: i.style_name,
            options: SlideTableOptions {
                header_row: o.first_row,
                total_row: o.last_row,
                banded_rows: o.band_row,
                first_column: o.first_col,
                last_column: o.last_col,
                banded_columns: o.band_col,
            },
        })
    }

    /// Table `id`'s cell texts and merged areas, to export to a spreadsheet.
    pub fn table_cells(&self, slide: u32, id: u32) -> Result<DocTable, MoError> {
        let t = self.doc().table_cells(slide, id)?;
        Ok(DocTable::new(t.rows, t.cols, t.cells, &t.merges))
    }

    /// Turns the parts of table `id`'s style on or off.
    pub fn set_table_options(&self, slide: u32, id: u32, options: SlideTableOptions) -> Result<(), MoError> {
        let o = mo_deck::TableOptions {
            first_row: options.header_row,
            last_row: options.total_row,
            band_row: options.banded_rows,
            first_col: options.first_column,
            last_col: options.last_column,
            band_col: options.banded_columns,
        };
        Ok(self.doc().set_table_options(slide, id, o)?)
    }

    /// How cell (`row`, `col`) of table `id` looks now.
    pub fn cell_state(&self, slide: u32, id: u32, row: u32, col: u32) -> Result<SlideCellState, MoError> {
        let c = self.doc().cell_state(slide, id, row, col)?;
        Ok(SlideCellState {
            bold: c.bold,
            italic: c.italic,
            align_h: c.align_h,
            align_v: c.align_v,
            row_span: c.row_span,
            col_span: c.col_span,
            fill: c.fill,
            margin_left: c.margins[0],
            margin_right: c.margins[1],
            margin_top: c.margins[2],
            margin_bottom: c.margins[3],
        })
    }

    /// Inserts or deletes rows or columns, merges or splits cells, or evens out rows or columns
    /// at the selected cells of table `id`; returns the cells to select after it.
    pub fn edit_table(&self, slide: u32, id: u32, selection: SlideCellRange, edit: SlideTableEdit) -> Result<SlideCellRange, MoError> {
        let edit = match edit {
            SlideTableEdit::InsertRowAbove => mo_deck::TableEdit::InsertRowAbove,
            SlideTableEdit::InsertRowBelow => mo_deck::TableEdit::InsertRowBelow,
            SlideTableEdit::InsertColumnLeft => mo_deck::TableEdit::InsertColLeft,
            SlideTableEdit::InsertColumnRight => mo_deck::TableEdit::InsertColRight,
            SlideTableEdit::DeleteRows => mo_deck::TableEdit::DeleteRows,
            SlideTableEdit::DeleteColumns => mo_deck::TableEdit::DeleteCols,
            SlideTableEdit::Merge => mo_deck::TableEdit::Merge,
            SlideTableEdit::Split => mo_deck::TableEdit::Split,
            SlideTableEdit::DistributeRows => mo_deck::TableEdit::DistributeRows,
            SlideTableEdit::DistributeColumns => mo_deck::TableEdit::DistributeCols,
        };
        let r = self.doc().edit_table(slide, id, deck_range(&selection), edit)?;
        Ok(SlideCellRange { first_row: r.r0, first_col: r.c0, last_row: r.r1, last_col: r.c1 })
    }

    /// Changes the look of the selected cells of table `id`.
    pub fn format_cells(&self, slide: u32, id: u32, selection: SlideCellRange, format: SlideCellFormat) -> Result<(), MoError> {
        let f = match format {
            SlideCellFormat::Fill { rgb } => mo_deck::CellFormat::Fill(rgb),
            SlideCellFormat::Borders { which, rgb, width } => mo_deck::CellFormat::Borders { set: deck_borders(which), color: rgb, width },
            SlideCellFormat::NoBorders { which } => mo_deck::CellFormat::NoBorders(deck_borders(which)),
            SlideCellFormat::AlignH { align } => mo_deck::CellFormat::AlignH(align),
            SlideCellFormat::AlignV { align } => mo_deck::CellFormat::AlignV(align),
            SlideCellFormat::Margins { left, right, top, bottom } => mo_deck::CellFormat::Margins([left, right, top, bottom]),
            SlideCellFormat::TextColor { rgb } => mo_deck::CellFormat::TextColor(rgb),
            SlideCellFormat::Bold { on } => mo_deck::CellFormat::Bold(on),
            SlideCellFormat::Italic { on } => mo_deck::CellFormat::Italic(on),
            SlideCellFormat::TextSize { step } => mo_deck::CellFormat::TextSize(step),
            SlideCellFormat::ClearFormatting => mo_deck::CellFormat::ClearFormatting,
        };
        Ok(self.doc().format_cells(slide, id, deck_range(&selection), &f)?)
    }

    /// Changes the look of object `id`'s text or box.
    pub fn style_object(&self, slide: u32, id: u32, style: SlideStyle) -> Result<(), MoError> {
        let style = match style {
            SlideStyle::TextSize { step } => mo_deck::ObjectStyle::TextSize(step),
            SlideStyle::Bold { on } => mo_deck::ObjectStyle::Bold(on),
            SlideStyle::Italic { on } => mo_deck::ObjectStyle::Italic(on),
            SlideStyle::TextColor { rgb } => mo_deck::ObjectStyle::TextColor(rgb),
            SlideStyle::Align { align } => mo_deck::ObjectStyle::Align(align),
            SlideStyle::Fill { rgb } => mo_deck::ObjectStyle::Fill(rgb),
            SlideStyle::Font { name } => mo_deck::ObjectStyle::Font(name),
        };
        Ok(self.doc().style_object(slide, id, style)?)
    }

    /// Whether object `id`'s text starts bold.
    pub fn text_is_bold(&self, slide: u32, id: u32) -> bool {
        self.doc().text_is_bold(slide, id)
    }

    /// Removes object `id` (and its animations) from `slide`.
    pub fn delete_object(&self, slide: u32, id: u32) -> Result<(), MoError> {
        Ok(self.doc().delete_object(slide, id)?)
    }

    /// Makes shape `id`'s text read `text` (`\n` between paragraphs), keeping what stays formatted.
    pub fn set_text(&self, slide: u32, id: u32, text: String) -> Result<(), MoError> {
        Ok(self.doc().set_text(slide, id, &text)?)
    }

    /// Takes back the last change; false when there is none.
    pub fn undo(&self) -> bool {
        self.doc().undo()
    }

    /// Makes again the last change taken back; false when there is none.
    pub fn redo(&self) -> bool {
        self.doc().redo()
    }

    pub fn can_undo(&self) -> bool {
        self.doc().can_undo()
    }

    pub fn can_redo(&self) -> bool {
        self.doc().can_redo()
    }

    /// A new slide after `slide`; returns its index.
    pub fn new_slide(&self, slide: u32) -> Result<u32, MoError> {
        Ok(self.doc().new_slide(slide)?)
    }

    /// A copy of `slide` after it; returns its index.
    pub fn duplicate_slide(&self, slide: u32) -> Result<u32, MoError> {
        Ok(self.doc().duplicate_slide(slide)?)
    }

    pub fn delete_slide(&self, slide: u32) -> Result<(), MoError> {
        Ok(self.doc().delete_slide(slide)?)
    }

    pub fn move_slide(&self, from: u32, to: u32) -> Result<(), MoError> {
        Ok(self.doc().move_slide(from, to)?)
    }

    pub fn is_dirty(&self) -> bool {
        self.doc().is_dirty()
    }

    /// The presentation as PPTX (or PPSX/POTX, by `file_name`'s extension), locked when it has a password.
    pub fn save(&self, file_name: String) -> Result<Vec<u8>, MoError> {
        let bytes = self.doc().save(&file_name)?;
        self.lock.seal(&file_name, bytes)
    }

    /// [`SlidesDocument::save`] into native memory.
    pub fn save_file(&self, file_name: String) -> Result<Arc<FileBytes>, MoError> {
        Ok(FileBytes::of(self.save(file_name)?))
    }
}

/// A CAD layer for the layer panel; `color` is 0xRRGGBB.
#[derive(uniffi::Record)]
pub struct CadLayer {
    pub name: String,
    pub visible: bool,
    pub color: u32,
}

/// A point an object snap found, in drawing units.
#[derive(uniffi::Record)]
pub struct CadSnap {
    pub x: f64,
    pub y: f64,
    /// "Endpoint", "Midpoint", "Center", "Intersection", "Quadrant", "Node" or "Insertion".
    pub kind: String,
}

/// The object snaps measuring may use ("Yakalama").
#[derive(uniffi::Record, Clone, Copy)]
pub struct CadSnapModes {
    /// Line and arc ends, a polyline's open ends, point objects.
    pub endpoint: bool,
    pub midpoint: bool,
    pub center: bool,
    pub intersection: bool,
    pub nearest: bool,
    /// A polyline's corners.
    pub vertex: bool,
}

/// A measuring snap: the point, its elevation when the object has one, and what it is.
#[derive(uniffi::Record)]
pub struct CadMeasureSnap {
    pub x: f64,
    pub y: f64,
    pub z: Option<f64>,
    /// "Endpoint", "Vertex", "Midpoint", "Center", "Intersection", "Nearest", "Node", "Quadrant" or "Insertion".
    pub kind: String,
}

/// A measured point in drawing units.
#[derive(uniffi::Record, Clone, Copy)]
pub struct CadPoint {
    pub x: f64,
    pub y: f64,
    pub z: Option<f64>,
}

impl From<mo_cad::measure::MPoint> for CadPoint {
    fn from(p: mo_cad::measure::MPoint) -> Self {
        CadPoint { x: p.x, y: p.y, z: p.z }
    }
}

/// An object measured whole: a circle's or arc's radius, a closed outline's area.
#[derive(uniffi::Record)]
pub struct CadShape {
    /// "Circle", "Arc", "Polyline", "Hatch", "Ellipse" or "Region".
    pub kind: String,
    pub center_x: f64,
    pub center_y: f64,
    pub radius: f64,
    pub area: f64,
    pub perimeter: f64,
    pub length: f64,
    pub closed: bool,
    /// `points` are the exact corners (straight sides): they can be moved like measured points.
    pub editable: bool,
    pub points: Vec<CadPoint>,
}

/// What a measurement measures.
#[derive(uniffi::Enum, Clone, Copy, Debug, PartialEq, Eq)]
pub enum CadMeasureKind {
    Distance,
    Chain,
    Area,
    Angle,
    Radius,
    Coordinate,
    Slope,
    Delta,
}

impl From<CadMeasureKind> for mo_cad::measure::Kind {
    fn from(k: CadMeasureKind) -> Self {
        use mo_cad::measure::Kind;
        match k {
            CadMeasureKind::Distance => Kind::Distance,
            CadMeasureKind::Chain => Kind::Chain,
            CadMeasureKind::Area => Kind::Area,
            CadMeasureKind::Angle => Kind::Angle,
            CadMeasureKind::Radius => Kind::Radius,
            CadMeasureKind::Coordinate => Kind::Coordinate,
            CadMeasureKind::Slope => Kind::Slope,
            CadMeasureKind::Delta => Kind::Delta,
        }
    }
}

/// A measurement's results in drawing units (degrees for angles); `ready` is false while points are missing.
#[derive(uniffi::Record)]
pub struct CadMeasured {
    pub ready: bool,
    pub length: f64,
    pub area: f64,
    pub perimeter: f64,
    pub angle_degrees: f64,
    pub radius: f64,
    pub dx: f64,
    pub dy: f64,
    pub dz: Option<f64>,
    pub slope_percent: f64,
    pub slope_degrees: f64,
    /// Points needed before there is a result, and after which the measurement is complete (0: no limit).
    pub min_points: u32,
    pub max_points: u32,
}

/// Lengths as measurements show them.
#[derive(uniffi::Enum, Clone, Copy, Debug, PartialEq, Eq)]
pub enum CadLengthUnit {
    Millimeter,
    Centimeter,
    Meter,
    Kilometer,
}

/// Areas as measurements show them (a dönüm is 1000 m²).
#[derive(uniffi::Enum, Clone, Copy, Debug, PartialEq, Eq)]
pub enum CadAreaUnit {
    SquareMeter,
    Donum,
    Hectare,
}

/// Measures `points` as `kind`. Plain geometry: no document is read, so it may run on any thread.
#[uniffi::export]
pub fn cad_measure(kind: CadMeasureKind, points: Vec<CadPoint>) -> CadMeasured {
    let k: mo_cad::measure::Kind = kind.into();
    let pts: Vec<mo_cad::measure::MPoint> = points.iter().map(|p| mo_cad::measure::MPoint { x: p.x, y: p.y, z: p.z }).collect();
    let m = mo_cad::measure::measure(k, &pts);
    CadMeasured {
        ready: m.ready,
        length: m.length,
        area: m.area,
        perimeter: m.perimeter,
        angle_degrees: m.angle,
        radius: m.radius,
        dx: m.dx,
        dy: m.dy,
        dz: m.dz,
        slope_percent: m.slope_percent,
        slope_degrees: m.slope_degrees,
        min_points: k.min_points() as u32,
        max_points: k.max_points().unwrap_or(0) as u32,
    }
}

/// Metres per drawing unit for an `INSUNITS` code; `None` for "unitless" (0) or an unknown code.
#[uniffi::export]
pub fn cad_insunits_meters(code: i64) -> Option<f64> {
    mo_cad::measure::insunits_meters(code)
}

/// A length of `value` drawing units in `unit` (`meters_per_unit` metres per unit, every length
/// standing for `scale` times itself).
#[uniffi::export]
pub fn cad_length_in(value: f64, meters_per_unit: f64, scale: f64, unit: CadLengthUnit) -> f64 {
    mo_measure::length_in(value, meters_per_unit, scale, unit.into())
}

impl From<CadLengthUnit> for mo_measure::LengthUnit {
    fn from(unit: CadLengthUnit) -> Self {
        use mo_measure::LengthUnit as L;
        match unit {
            CadLengthUnit::Millimeter => L::Millimeter,
            CadLengthUnit::Centimeter => L::Centimeter,
            CadLengthUnit::Meter => L::Meter,
            CadLengthUnit::Kilometer => L::Kilometer,
        }
    }
}

// ---- Measuring on PDF pages (docs/PDF-OLCUM.md) ----
// A page measures in points (1/72 inch); a scale is metres on the ground per point, after which
// the same measuring geometry and units as drawings apply (`cad_measure`, `cad_length_in` and
// `cad_area_in` with that as the unit and scale 1). Plain arithmetic: no document, any thread.

/// One PDF point (1/72 inch) in metres: what a point is on paper, the scale of a page at 1:1.
#[uniffi::export]
pub fn pdf_point_meters() -> f64 {
    mo_measure::scale::PDF_POINT_METERS
}

/// Metres per point for a plan drawn at 1:`ratio` whose page is the paper it was drawn on (an A1
/// sheet scanned as an A1 page); `None` for a ratio that is not a positive number.
#[uniffi::export]
pub fn pdf_scale_from_ratio(ratio: f64) -> Option<f64> {
    mo_measure::scale::from_ratio(ratio, mo_measure::scale::PDF_POINT_METERS)
}

/// Metres per point when the line from (`x1`, `y1`) to (`x2`, `y2`) (page points) is
/// `real_length` `unit`s long on the ground; `None` when the points coincide or the length is not
/// a positive number.
#[uniffi::export]
pub fn pdf_scale_from_reference(x1: f64, y1: f64, x2: f64, y2: f64, real_length: f64, unit: CadLengthUnit) -> Option<f64> {
    mo_measure::scale::from_reference((x1, y1), (x2, y2), real_length, unit.into())
}

/// The ratio a scale of `meters_per_point` amounts to on paper (the 100 of 1:100).
#[uniffi::export]
pub fn pdf_scale_ratio(meters_per_point: f64) -> f64 {
    mo_measure::scale::ratio_of(meters_per_point, mo_measure::scale::PDF_POINT_METERS)
}

/// A page's size on paper.
#[derive(uniffi::Record)]
pub struct PdfPaperSize {
    pub width_mm: f64,
    pub height_mm: f64,
    /// "A0" … "A6" when the page is one of those sheets (either way round), else `None`.
    pub sheet: Option<String>,
}

/// The paper size of a page `width_pt` × `height_pt` points.
#[uniffi::export]
pub fn pdf_paper_size(width_pt: f64, height_pt: f64) -> PdfPaperSize {
    let (w, h) = (width_pt * mo_measure::scale::PDF_POINT_MM, height_pt * mo_measure::scale::PDF_POINT_MM);
    PdfPaperSize { width_mm: w, height_mm: h, sheet: mo_measure::scale::iso_sheet(w, h).map(str::to_owned) }
}

/// An area of `value` square drawing units in `unit` (lengths scaled as in [`cad_length_in`]).
#[uniffi::export]
pub fn cad_area_in(value: f64, meters_per_unit: f64, scale: f64, unit: CadAreaUnit) -> f64 {
    use mo_cad::measure::AreaUnit as A;
    let u = match unit {
        CadAreaUnit::SquareMeter => A::SquareMeter,
        CadAreaUnit::Donum => A::Donum,
        CadAreaUnit::Hectare => A::Hectare,
    };
    mo_cad::measure::area_in(value, meters_per_unit, scale, u)
}

/// A rectangle in drawing units.
#[derive(uniffi::Record)]
pub struct CadExtents {
    pub min_x: f64,
    pub min_y: f64,
    pub max_x: f64,
    pub max_y: f64,
}

/// A DXF or DWG drawing open in the CADCraft viewer (view only).
#[derive(uniffi::Object)]
pub struct CadDocument {
    doc: Mutex<CadDoc>,
}

impl CadDocument {
    fn doc(&self) -> MutexGuard<'_, CadDoc> {
        self.doc.lock().unwrap_or_else(std::sync::PoisonError::into_inner)
    }
}

#[uniffi::export]
impl CadDocument {
    /// Opens DXF (R12–2018) or DWG (R13–2018) bytes; `name` is the file name.
    #[uniffi::constructor]
    pub fn open(name: String, bytes: Vec<u8>) -> Result<Self, MoError> {
        // Handed over: the engine lets the file go once it has read it, before it builds the drawing.
        Ok(CadDocument { doc: Mutex::new(CadDoc::open_owned(&name, bytes)?) })
    }

    /// [`CadDocument::open`] of a `file` handed over in native memory (nothing is left in it).
    #[uniffi::constructor]
    pub fn open_file(name: String, file: Arc<FileBytes>) -> Result<Self, MoError> {
        Self::open(name, file.take())
    }

    /// What reading the file could not keep.
    pub fn notes(&self) -> Vec<String> {
        self.doc().notes()
    }

    /// "Model", then the paper-space layouts in tab order.
    pub fn space_names(&self) -> Vec<String> {
        self.doc().space_names()
    }

    pub fn layers(&self) -> Vec<CadLayer> {
        self.doc()
            .layers()
            .into_iter()
            .map(|l| CadLayer {
                name: l.name,
                visible: l.visible,
                color: (u32::from(l.color.0) << 16) | (u32::from(l.color.1) << 8) | u32::from(l.color.2),
            })
            .collect()
    }

    pub fn set_layer_visible(&self, name: String, visible: bool) -> Result<(), MoError> {
        Ok(self.doc().set_layer_visible(&name, visible)?)
    }

    /// The object snap (endpoint, midpoint, centre, intersection…) nearest world point
    /// (`x`, `y`) within `aperture` drawing units, if any.
    pub fn snap(&self, space: u32, x: f64, y: f64, aperture: f64) -> Result<Option<CadSnap>, MoError> {
        Ok(self.doc().snap(space, x, y, aperture)?.map(|p| CadSnap { x: p.x, y: p.y, kind: p.kind }))
    }

    /// The drawing's `INSUNITS` code (0 when it does not say); see [`cad_insunits_meters`].
    pub fn insunits(&self) -> i64 {
        self.doc().insunits()
    }

    /// Builds the spatial index measuring's snaps use for `space` ahead of the first touch; the
    /// number of objects indexed (0 for a drawing small enough to search whole).
    pub fn prepare_snaps(&self, space: u32) -> Result<u32, MoError> {
        Ok(self.doc().prepare_snaps(space)?)
    }

    /// The object snap nearest world point (`x`, `y`) within `aperture` drawing units among the
    /// kinds `modes` turns on, with the snapped object's elevation when it has one. Only the
    /// objects around the point are looked at (the engine's spatial index).
    pub fn measure_snap(&self, space: u32, x: f64, y: f64, aperture: f64, modes: CadSnapModes) -> Result<Option<CadMeasureSnap>, MoError> {
        let m = mo_cad::pick::SnapModes {
            endpoint: modes.endpoint,
            midpoint: modes.midpoint,
            center: modes.center,
            intersection: modes.intersection,
            nearest: modes.nearest,
            vertex: modes.vertex,
        };
        Ok(self.doc().snap_with(space, x, y, aperture, m)?.map(|s| CadMeasureSnap { x: s.x, y: s.y, z: s.z, kind: s.kind }))
    }

    /// The circle, arc, polyline, hatch, ellipse or region within `aperture` of (`x`, `y`): its
    /// radius, area and perimeter, and its corners or outline.
    pub fn pick_shape(&self, space: u32, x: f64, y: f64, aperture: f64) -> Result<Option<CadShape>, MoError> {
        Ok(self.doc().pick_shape(space, x, y, aperture)?.map(|s| CadShape {
            kind: s.kind.to_string(),
            center_x: s.center.x,
            center_y: s.center.y,
            radius: s.radius,
            area: s.area,
            perimeter: s.perimeter,
            length: s.length,
            closed: s.closed,
            editable: s.editable,
            points: s.points.into_iter().map(CadPoint::from).collect(),
        }))
    }

    pub fn extents(&self, space: u32) -> Result<CadExtents, MoError> {
        let e = self.doc().extents(space)?;
        Ok(CadExtents { min_x: e.min_x, min_y: e.min_y, max_x: e.max_x, max_y: e.max_y })
    }

    /// Draws a `width`×`height` view centred on (`center_x`, `center_y`) at `scale` pixels per unit.
    #[allow(clippy::too_many_arguments)]
    pub fn render(&self, space: u32, center_x: f64, center_y: f64, scale: f64, width: u32, height: u32, dark: bool) -> Result<Raster, MoError> {
        let r = self.doc().render(space, center_x, center_y, scale, width, height, dark)?;
        Ok(Raster { width: r.width, height: r.height, pixels: r.pixels })
    }
}

/// How strokes are drawn: colour 0–1 RGB, width in points, opacity 0–1.
#[derive(uniffi::Record)]
pub struct Pen {
    pub red: f64,
    pub green: f64,
    pub blue: f64,
    pub width: f64,
    pub opacity: f64,
}

/// A spreadsheet function for hints and the formula help page.
#[derive(uniffi::Record)]
pub struct FunctionDoc {
    pub name: String,
    pub signature: String,
    pub description: String,
    pub category: String,
}

/// Typefaces for text typed on a PDF page (all draw the Turkish letters).
#[derive(uniffi::Enum, Clone, Copy)]
pub enum PdfTextFont {
    Sans,
    SansBold,
    Serif,
    SerifBold,
    Mono,
}

impl From<PdfTextFont> for mo_pdf::TextFont {
    fn from(f: PdfTextFont) -> Self {
        match f {
            PdfTextFont::Sans => mo_pdf::TextFont::Sans,
            PdfTextFont::SansBold => mo_pdf::TextFont::SansBold,
            PdfTextFont::Serif => mo_pdf::TextFont::Serif,
            PdfTextFont::SerifBold => mo_pdf::TextFont::SerifBold,
            PdfTextFont::Mono => mo_pdf::TextFont::Mono,
        }
    }
}

impl From<mo_pdf::TextFont> for PdfTextFont {
    fn from(f: mo_pdf::TextFont) -> Self {
        match f {
            mo_pdf::TextFont::Sans => PdfTextFont::Sans,
            mo_pdf::TextFont::SansBold => PdfTextFont::SansBold,
            mo_pdf::TextFont::Serif => PdfTextFont::Serif,
            mo_pdf::TextFont::SerifBold => PdfTextFont::SerifBold,
            mo_pdf::TextFont::Mono => PdfTextFont::Mono,
        }
    }
}

/// A text typed on a PDF page, for selecting, moving and restyling.
#[derive(uniffi::Record)]
pub struct TypedText {
    /// Its place among the page's annotations.
    pub index: u32,
    /// Left, top, right, bottom as fractions of the displayed page (y down).
    pub left: f64,
    pub top: f64,
    pub right: f64,
    pub bottom: f64,
    pub text: String,
    pub look: TextLook,
}

/// How typed text looks: `size` in points, `color` 0–1 RGB.
#[derive(uniffi::Record)]
pub struct TextLook {
    pub size: f64,
    pub font: PdfTextFont,
    pub color: Vec<f64>,
}

/// Personal data that can be found to black out.
#[derive(uniffi::Enum)]
pub enum SensitiveKind {
    /// T.C. kimlik numarası (check digits verified).
    TurkishId,
    Iban,
    Phone,
    Email,
}

/// A rectangle as fractions of the displayed page (y down).
#[derive(uniffi::Record)]
pub struct PageRect {
    pub left: f32,
    pub top: f32,
    pub right: f32,
    pub bottom: f32,
}

/// Text selected on a page: what it says and a box per line (fractions of the page).
#[derive(uniffi::Record)]
pub struct TextSelection {
    pub text: String,
    pub rects: Vec<PageRect>,
}

/// One place found on a page: a rectangle per line it spans.
#[derive(uniffi::Record)]
pub struct PdfTextHit {
    pub page: u32,
    pub rects: Vec<PageRect>,
}

fn sensitive(kinds: Vec<SensitiveKind>) -> Vec<Sensitive> {
    kinds
        .into_iter()
        .map(|k| match k {
            SensitiveKind::TurkishId => Sensitive::TurkishId,
            SensitiveKind::Iban => Sensitive::Iban,
            SensitiveKind::Phone => Sensitive::Phone,
            SensitiveKind::Email => Sensitive::Email,
        })
        .collect()
}

fn text_hits(hits: Vec<mo_pdf::TextHit>) -> Vec<PdfTextHit> {
    hits.into_iter()
        .map(|h| PdfTextHit {
            page: h.page,
            rects: h.rects.into_iter().map(|[left, top, right, bottom]| PageRect { left, top, right, bottom }).collect(),
        })
        .collect()
}

/// Flat `x, y` pairs as points.
fn points(strokes: &[Vec<f64>]) -> Vec<Vec<[f64; 2]>> {
    strokes.iter().map(|s| s.as_chunks::<2>().0.to_vec()).collect()
}

/// What a form field holds.
#[derive(uniffi::Enum)]
pub enum FormFieldKind {
    Text,
    CheckBox,
    Radio,
    Choice,
    Other,
}

/// One choice of a radio group or a combo / list box.
#[derive(uniffi::Record)]
pub struct FieldOption {
    /// What filling stores (the export value).
    pub value: String,
    pub text: String,
}

/// One form field as the person fills it.
#[derive(uniffi::Record)]
pub struct PdfFormField {
    /// The key for filling.
    pub name: String,
    /// What to show the person (the field's tooltip, else its name).
    pub label: String,
    pub kind: FormFieldKind,
    /// Text: the text. Radio / choice: the chosen value. Check box: empty when not ticked.
    pub value: String,
    pub options: Vec<FieldOption>,
    pub read_only: bool,
    pub multiline: bool,
    /// 0-based page of the field.
    pub page: Option<u32>,
}

impl From<FormField> for PdfFormField {
    fn from(f: FormField) -> Self {
        PdfFormField {
            name: f.name,
            label: f.label,
            kind: match f.kind {
                FieldKind::Text => FormFieldKind::Text,
                FieldKind::CheckBox => FormFieldKind::CheckBox,
                FieldKind::Radio => FormFieldKind::Radio,
                FieldKind::Choice => FormFieldKind::Choice,
                FieldKind::Other => FormFieldKind::Other,
            },
            value: f.value,
            options: f.options.into_iter().map(|(value, text)| FieldOption { value, text }).collect(),
            read_only: f.read_only,
            multiline: f.multiline,
            page: f.page,
        }
    }
}

/// What changed since the app last looked (see [`SheetDocument::changes`]); nothing set means
/// nothing changed.
#[derive(uniffi::Record, Debug)]
pub struct SheetChanges {
    /// Sheets added, removed, moved, renamed, hidden or recoloured: read everything again.
    pub sheets: bool,
    /// Cells of the shown sheet changed: the ones in `areas`, or all of them with `all_cells`.
    pub cells: bool,
    pub all_cells: bool,
    /// Column widths or row heights, hidden lines included.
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
    /// Changed areas as flat [first row, first column, last row, last column] quadruples.
    pub areas: Vec<u32>,
}

/// Column widths and row heights in the grid's unit: lines not listed take the defaults.
#[derive(uniffi::Record)]
pub struct SheetSizes {
    /// Columns that are not `default_col` wide, ascending, and their widths (0: hidden).
    pub col_lines: Vec<u32>,
    pub col_sizes: Vec<f32>,
    /// Rows that are not `default_row` tall, ascending, and their heights (0: hidden).
    pub row_lines: Vec<u32>,
    pub row_sizes: Vec<f32>,
    pub default_col: f32,
    pub default_row: f32,
    /// Rows at the top and columns at the left that stay in view.
    pub frozen_rows: u32,
    pub frozen_cols: u32,
    /// The sheet's saved zoom in percent (10–400; 100 when the file names none).
    pub zoom: u32,
}

/// How a cell looks in the grid: colours 0xAARRGGBB (0 = default), `align` 0 default text,
/// 1 left, 2 centre, 3 right. General alignment is resolved by the engine from the cell value.
#[derive(uniffi::Record)]
pub struct CellLook {
    pub bold: bool,
    pub italic: bool,
    pub underline: bool,
    pub color: u32,
    pub fill: u32,
    pub align: u8,
    /// Border weights, a byte per side (left, right, top, bottom from the low byte): 0 none,
    /// 1 thin, 2 medium or double, 3 thick.
    pub borders: u32,
    /// The borders' colour (0 = black).
    pub border_color: u32,
    /// Text wraps onto more lines within the cell.
    pub wrap: bool,
    /// 0 bottom (Excel's default), 1 centre, 2 top.
    pub valign: u8,
    /// A conditional format's data bar: the fraction (0–1) of the cell it fills (0 for none) and its colour.
    pub bar: f32,
    pub bar_color: u32,
    /// A conditional format's icon: 0 none, 1 arrow, 2 rating, 3 dot; its index (0 = lowest) among `icon_count`.
    pub icon_kind: u8,
    pub icon_index: u8,
    pub icon_count: u8,
    /// The font's size in points (11 by default) and its face as the file names it.
    pub font_size: f32,
    pub font_name: String,
    /// The face's family class when the file states one: 1 serif, 2 sans, 3 fixed width, 4
    /// script, 5 decorative; 0 unknown.
    pub font_class: u8,
    pub strike: bool,
    /// Degrees turned counter-clockwise (-90..=90); 255 is letters stacked top to bottom.
    pub rotation: i16,
    /// Indent levels from the aligned edge.
    pub indent: u8,
    /// Border line styles, a byte per side as in `borders`: 0 none, 1 thin, 2 medium, 3 thick,
    /// 4 dashed, 5 dotted, 6 double, 7 hair, 8 medium dashed, 9 dash-dot, 10 medium dash-dot,
    /// 11 dash-dot-dot, 12 medium dash-dot-dot, 13 slanted dash-dot.
    pub border_styles: u32,
    /// Each side's border colour (0 = automatic, black).
    pub left_color: u32,
    pub right_color: u32,
    pub top_color: u32,
    pub bottom_color: u32,
    /// The cell holds a hyperlink (see [`SheetDocument::links`]).
    pub link: bool,
}

/// A sheet as its tab shows it: hidden ones are listed under Unhide; `tab_color` 0xAARRGGBB, 0
/// for none.
#[derive(uniffi::Record)]
pub struct SheetInfo {
    pub name: String,
    pub hidden: bool,
    pub tab_color: u32,
}

/// A cell's hyperlink. `kind` 0: a place in this workbook; 1: a web or e-mail address (`http`,
/// `https`, `mailto`), opened only when the person taps it; 2: anything else, never opened.
#[derive(uniffi::Record)]
pub struct SheetLink {
    pub row: u32,
    pub col: u32,
    pub target: String,
    pub tooltip: String,
    pub kind: u8,
}

/// Where following a link inside the workbook went: the sheet and the selected range.
#[derive(uniffi::Record)]
pub struct SheetLinkPlace {
    pub sheet: u32,
    pub row: u32,
    pub col: u32,
    pub end_row: u32,
    pub end_col: u32,
}

/// A PDF whose pages are being reorganised (rotate, delete, move, combine, extract). Viewing
/// stays with Android's PdfRenderer; [`PdfDocument::save`] gives the file to show and to keep.
#[derive(uniffi::Object)]
pub struct PdfDocument {
    doc: Mutex<PdfDoc>,
}

impl PdfDocument {
    fn doc(&self) -> MutexGuard<'_, PdfDoc> {
        self.doc.lock().unwrap_or_else(std::sync::PoisonError::into_inner)
    }
}

#[uniffi::export]
impl PdfDocument {
    #[uniffi::constructor]
    pub fn open(bytes: Vec<u8>, password: Option<String>) -> Result<Self, MoError> {
        Ok(PdfDocument { doc: Mutex::new(PdfDoc::open(bytes, password.as_deref())?) })
    }

    /// Opens the PDF behind the open file descriptor `fd` (read here, in native memory, so a
    /// large file never passes through the Java heap). `fd` stays open: the caller closes it.
    #[uniffi::constructor]
    pub fn open_fd(fd: i32, password: Option<String>) -> Result<Self, MoError> {
        Ok(PdfDocument { doc: Mutex::new(PdfDoc::open(fd_io::read(fd)?, password.as_deref())?) })
    }

    pub fn page_count(&self) -> Result<u32, MoError> {
        Ok(self.doc().page_count()?)
    }

    /// Turns `pages` (0-based) by `degrees` clockwise (a multiple of 90).
    pub fn rotate(&self, pages: Vec<u32>, degrees: i32) -> Result<(), MoError> {
        Ok(self.doc().rotate(&pages, degrees)?)
    }

    /// Removes `pages`; at least one page always stays.
    pub fn delete(&self, pages: Vec<u32>) -> Result<(), MoError> {
        Ok(self.doc().delete(&pages)?)
    }

    /// Moves `pages` so the first of them lands at `to`.
    pub fn move_pages(&self, pages: Vec<u32>, to: u32) -> Result<(), MoError> {
        Ok(self.doc().move_pages(&pages, to)?)
    }

    /// Appends every page of another PDF.
    pub fn append(&self, bytes: Vec<u8>, password: Option<String>) -> Result<(), MoError> {
        Ok(self.doc().append(bytes, password.as_deref())?)
    }

    /// Appends every page of the PDF behind `fd` (left open for the caller to close).
    pub fn append_fd(&self, fd: i32, password: Option<String>) -> Result<(), MoError> {
        let bytes = fd_io::read(fd)?;
        Ok(self.doc().append(bytes, password.as_deref())?)
    }

    /// A new PDF of just `pages`, in that order.
    pub fn extract(&self, pages: Vec<u32>) -> Result<Vec<u8>, MoError> {
        Ok(self.doc().extract(&pages)?)
    }

    /// [`PdfDocument::extract`] written to `fd` (left open); returns the bytes written.
    pub fn extract_to_fd(&self, pages: Vec<u32>, fd: i32) -> Result<u64, MoError> {
        let bytes = self.doc().extract(&pages)?;
        fd_io::write(fd, &bytes)
    }

    /// Puts a hand-drawn signature on `page`. Each stroke is flat `x, y` pairs, fractions of the
    /// page as displayed (y down).
    pub fn sign(&self, page: u32, strokes: Vec<Vec<f64>>) -> Result<(), MoError> {
        Ok(self.doc().sign(page, &points(&strokes))?)
    }

    /// Pen or highlighter strokes (points as for [`PdfDocument::sign`]).
    pub fn draw(&self, page: u32, strokes: Vec<Vec<f64>>, pen: Pen) -> Result<(), MoError> {
        Ok(self.doc().draw(page, &points(&strokes), [pen.red, pen.green, pen.blue], pen.width, pen.opacity)?)
    }

    /// Highlights (`kind` 0), underlines (1) or strikes through (2) text over `rects` (as
    /// [`PdfDocument::text_between`] gives them), in 0–1 RGB `red`, `green`, `blue`.
    pub fn mark_text(&self, page: u32, rects: Vec<PageRect>, kind: u8, red: f64, green: f64, blue: f64) -> Result<(), MoError> {
        let rects: Vec<[f64; 4]> = rects.iter().map(|r| [f64::from(r.left), f64::from(r.top), f64::from(r.right), f64::from(r.bottom)]).collect();
        Ok(self.doc().mark_text(page, &rects, kind, [red, green, blue])?)
    }

    /// A sticky note holding `text` at (`x`, `y`), fractions of the displayed page.
    pub fn note(&self, page: u32, x: f64, y: f64, text: String) -> Result<(), MoError> {
        Ok(self.doc().note(page, [x, y], &text)?)
    }

    /// Lays recognised words over `page` as invisible text (a scanned page made searchable);
    /// returns how many were written.
    pub fn add_ocr_words(&self, page: u32, words: Vec<OcrWord>) -> Result<u32, MoError> {
        let words: Vec<(String, [f64; 4])> = words.into_iter().map(|w| (w.text, [w.left, w.top, w.right, w.bottom])).collect();
        Ok(self.doc().add_ocr_words(page, &words)?)
    }

    /// Mixed pages need OCR too: a native heading does not make a scanned body searchable.
    pub fn page_has_images(&self, page: u32) -> Result<bool, MoError> {
        Ok(self.doc().page_has_images(page)?)
    }

    pub fn add_ocr_pages(&self, pages: Vec<OcrPage>) -> Result<u32, MoError> {
        Ok(self.doc().add_ocr_pages(&pages.into_iter().map(OcrPage::into_core).collect::<Vec<_>>())?)
    }

    pub fn mark_redactions_with_ocr(&self, kinds: Vec<SensitiveKind>, words: Vec<String>, pages: Vec<OcrPage>) -> Result<Vec<PdfTextHit>, MoError> {
        let kinds = sensitive(kinds);
        let pages: Vec<_> = pages.into_iter().map(OcrPage::into_core).collect();
        Ok(text_hits(self.doc().mark_redactions_with_ocr(&kinds, &words, &pages)?))
    }

    /// Text typed on `page`, its top-left corner at (`x`, `y`) (fractions of the displayed page).
    pub fn add_text(&self, page: u32, x: f64, y: f64, text: String, look: TextLook) -> Result<(), MoError> {
        let c = [0, 1, 2].map(|i| look.color.get(i).copied().unwrap_or(0.0).clamp(0.0, 1.0));
        Ok(self.doc().add_text(page, [x, y], &text, look.size, look.font.into(), c)?)
    }

    /// The texts typed on `page` (see [`PdfDocument::add_text`]).
    pub fn typed_texts(&self, page: u32) -> Result<Vec<TypedText>, MoError> {
        Ok(self
            .doc()
            .typed_texts(page)?
            .into_iter()
            .map(|t| TypedText {
                index: t.index,
                left: t.rect[0],
                top: t.rect[1],
                right: t.rect[2],
                bottom: t.rect[3],
                text: t.text,
                look: TextLook { size: t.size, font: t.font.into(), color: t.color.to_vec() },
            })
            .collect())
    }

    /// Typed text `index` on `page` moved to (`x`, `y`) (its top-left, fractions of the page)
    /// with `text` and `look`.
    pub fn update_text(&self, page: u32, index: u32, x: f64, y: f64, text: String, look: TextLook) -> Result<(), MoError> {
        let c = [0, 1, 2].map(|i| look.color.get(i).copied().unwrap_or(0.0).clamp(0.0, 1.0));
        Ok(self.doc().update_text(page, index, [x, y], &text, mo_pdf::TextLook { size: look.size, font: look.font.into(), color: c })?)
    }

    /// Typed text `index` on `page` removed.
    pub fn delete_text(&self, page: u32, index: u32) -> Result<(), MoError> {
        Ok(self.doc().delete_text(page, index)?)
    }

    /// Whether Android's renderer would leave out something on the pages (comments, signatures,
    /// filled fields): the viewer then shows [`PdfDocument::display_copy`].
    pub fn has_drawn_annotations(&self) -> bool {
        self.doc().has_drawn_annotations()
    }

    /// Whether a page uses a font the file names without embedding whose letters Android's
    /// renderer cannot draw (Ğ ğ İ Ş ş in old Turkish PDFs' Helvetica): the viewer then shows
    /// [`PdfDocument::display_copy`], which embeds a stand-in (see [`register_pdf_fonts`]).
    pub fn needs_stand_in_fonts(&self) -> bool {
        self.doc().needs_stand_in_fonts()
    }

    /// Adds fillable fields where a printed form's boxes, lines and squares are (for forms whose
    /// fields were lost, e.g. printed from a browser); returns how many were added.
    pub fn detect_fields(&self) -> Result<u32, MoError> {
        Ok(self.doc().detect_fields()?)
    }

    /// What the file holds of a form, in one line (shown when no field is found).
    pub fn form_diagnosis(&self) -> String {
        self.doc().form_diagnosis()
    }

    /// Removes the last signature, drawing or note added; false when there is none.
    pub fn undo_annotation(&self) -> Result<bool, MoError> {
        Ok(self.doc().undo_annotation()?)
    }

    /// Whether the saved file asks for a password.
    pub fn is_protected(&self) -> bool {
        self.doc().is_protected()
    }

    /// The owner restricted changes and only their password lifts that.
    pub fn is_restricted(&self) -> bool {
        self.doc().is_restricted()
    }

    /// What the engine repaired to open a damaged file (a rebuilt cross-reference index, a
    /// missing header…), one English line each; empty for a sound file. Saved copies hold the
    /// repaired document.
    pub fn open_notes(&self) -> Vec<String> {
        self.doc().open_notes().to_vec()
    }

    /// Protects the next save with `password`; `seed` is 32 random bytes.
    pub fn protect(&self, password: String, seed: Vec<u8>) -> Result<(), MoError> {
        let seed: [u8; 32] = seed.try_into().map_err(|_| MoError::Command("the seed must be 32 bytes".into()))?;
        Ok(self.doc().protect(&password, seed)?)
    }

    /// The next save asks for no password.
    pub fn unprotect(&self) -> Result<(), MoError> {
        Ok(self.doc().unprotect()?)
    }

    /// The document without its password, to show on screen only.
    pub fn display_copy(&self) -> Result<Vec<u8>, MoError> {
        Ok(self.doc().display_copy()?)
    }

    /// [`PdfDocument::display_copy`] written to `fd` (left open); returns the bytes written.
    pub fn display_copy_to_fd(&self, fd: i32) -> Result<u64, MoError> {
        let bytes = self.doc().display_copy()?;
        fd_io::write(fd, &bytes)
    }

    /// A smaller copy (pictures resampled to 150 ppi, or 96 `for_screen`); this one is unchanged.
    pub fn compress(&self, for_screen: bool) -> Result<Vec<u8>, MoError> {
        Ok(self.doc().compress(for_screen)?)
    }

    /// [`PdfDocument::compress`] written to `fd` (left open); returns the bytes written.
    pub fn compress_to_fd(&self, for_screen: bool, fd: i32) -> Result<u64, MoError> {
        let bytes = self.doc().compress(for_screen)?;
        fd_io::write(fd, &bytes)
    }

    /// The form's fields (none when there is no form).
    pub fn fields(&self) -> Vec<PdfFormField> {
        self.doc().labelled_fields().into_iter().map(PdfFormField::from).collect()
    }

    pub fn set_text(&self, name: String, text: String) -> Result<(), MoError> {
        Ok(self.doc().set_text(&name, &text)?)
    }

    pub fn set_check(&self, name: String, on: bool) -> Result<(), MoError> {
        Ok(self.doc().set_check(&name, on)?)
    }

    /// Picks `value` (an option's value; empty for none) in a radio group or choice field.
    pub fn set_choice(&self, name: String, value: String) -> Result<(), MoError> {
        Ok(self.doc().set_choice(&name, &value)?)
    }

    /// Every place `query` occurs (ignoring case, Turkish i forms and accents), at most `limit`.
    pub fn find_text(&self, query: String, limit: u32) -> Result<Vec<PdfTextHit>, MoError> {
        Ok(text_hits(self.doc().find_text(&query, limit as usize)?))
    }

    /// The text a finger drags across on `page`, from (`x0`, `y0`) to (`x1`, `y1`) (fractions
    /// of the displayed page), with its line boxes.
    pub fn text_between(&self, page: u32, x0: f64, y0: f64, x1: f64, y1: f64) -> Result<TextSelection, MoError> {
        let (text, rects) = self.doc().text_between(page, [x0, y0], [x1, y1])?;
        Ok(TextSelection { text, rects: rects.into_iter().map(|r| PageRect { left: r[0], top: r[1], right: r[2], bottom: r[3] }).collect() })
    }

    /// The text of `page` in reading order.
    pub fn page_text(&self, page: u32) -> Result<String, MoError> {
        Ok(self.doc().page_text(page)?)
    }

    /// Marks every place of `kinds` and `words` for blacking out; returns the places.
    pub fn mark_redactions(&self, kinds: Vec<SensitiveKind>, words: Vec<String>) -> Result<Vec<PdfTextHit>, MoError> {
        Ok(text_hits(self.doc().mark_redactions(&sensitive(kinds), &words)?))
    }

    /// Marks a displayed page rectangle for a later black-out.
    pub fn mark_redaction_area(&self, page: u32, rect: PageRect) -> Result<(), MoError> {
        let bounds = [rect.left, rect.top, rect.right, rect.bottom].map(f64::from);
        Ok(self.doc().mark_redaction_area(page, bounds)?)
    }

    /// Drops the black-out marks not yet applied; returns how many.
    pub fn clear_redaction_marks(&self) -> Result<u32, MoError> {
        Ok(self.doc().clear_redaction_marks()?)
    }

    /// Black-out marks waiting to be applied.
    pub fn redaction_marks(&self) -> u32 {
        self.doc().redaction_marks()
    }

    /// Removes what is under every black-out mark for good; returns how many were applied.
    pub fn apply_redactions(&self) -> Result<u32, MoError> {
        Ok(self.doc().apply_redactions()?)
    }

    /// The whole document as a new file.
    pub fn save(&self) -> Result<Vec<u8>, MoError> {
        Ok(self.doc().save()?)
    }

    /// [`PdfDocument::save`] into native memory.
    pub fn save_file(&self) -> Result<Arc<FileBytes>, MoError> {
        Ok(FileBytes::of(self.save()?))
    }

    /// [`PdfDocument::save`] written to `fd` (left open): the whole file is made first, so
    /// nothing is written when saving fails. Returns the bytes written.
    pub fn save_to_fd(&self, fd: i32) -> Result<u64, MoError> {
        let bytes = self.doc().save()?;
        fd_io::write(fd, &bytes)
    }

    /// How large [`PdfDocument::save`] would be, without handing the file over.
    pub fn saved_size(&self) -> Result<u64, MoError> {
        Ok(self.doc().save()?.len() as u64)
    }
}

/// Reading and writing whole files through descriptors the app opened (Android hands out
/// `ParcelFileDescriptor`s for content URIs), so large PDFs stay out of the Java heap. Each call
/// works on a duplicate: the caller's descriptor stays open and the caller closes it.
mod fd_io {
    use super::MoError;

    #[cfg(unix)]
    fn duplicate(fd: i32) -> std::io::Result<std::fs::File> {
        use std::os::fd::BorrowedFd;
        if fd < 0 {
            return Err(std::io::Error::from(std::io::ErrorKind::InvalidInput));
        }
        // SAFETY: the caller promises `fd` is an open descriptor for the length of this call
        // (Kotlin holds its ParcelFileDescriptor open around it); it is only borrowed to be
        // duplicated, and the duplicate is owned and closed here.
        let borrowed = unsafe { BorrowedFd::borrow_raw(fd) };
        Ok(std::fs::File::from(borrowed.try_clone_to_owned()?))
    }

    #[cfg(not(unix))]
    fn duplicate(_fd: i32) -> std::io::Result<std::fs::File> {
        Err(std::io::Error::from(std::io::ErrorKind::Unsupported))
    }

    /// Everything from the start of the file behind `fd` (or what is left of a pipe).
    pub fn read(fd: i32) -> Result<Vec<u8>, MoError> {
        use std::io::{Read, Seek, SeekFrom};
        let fail = |e: std::io::Error| MoError::Open(format!("cannot read the file: {e}"));
        let mut file = duplicate(fd).map_err(fail)?;
        // A pipe cannot seek; it is read from where it is.
        let _ = file.seek(SeekFrom::Start(0));
        let size = file.metadata().map(|m| m.len()).unwrap_or(0);
        let mut bytes = Vec::with_capacity(usize::try_from(size).unwrap_or(0));
        file.read_to_end(&mut bytes).map_err(fail)?;
        Ok(bytes)
    }

    /// `bytes` written to `fd` (opened for writing, and truncated, by the caller).
    pub fn write(fd: i32, bytes: &[u8]) -> Result<u64, MoError> {
        use std::io::Write;
        let fail = |e: std::io::Error| MoError::Save(format!("cannot write the file: {e}"));
        let mut file = duplicate(fd).map_err(fail)?;
        file.write_all(bytes).map_err(fail)?;
        file.flush().map_err(fail)?;
        Ok(bytes.len() as u64)
    }
}

#[cfg(all(test, unix))]
mod fd_tests {
    use super::*;
    use std::os::fd::AsRawFd;

    fn scratch(test: &str, name: &str) -> std::path::PathBuf {
        let dir = std::env::temp_dir().join(format!("mo-ffi-fd-{}-{test}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        dir.join(name)
    }

    fn sample_pdf() -> Vec<u8> {
        let sheet = SheetDocument::blank();
        sheet.execute("cell.set".into(), r#"{"cell":"A1","input":"IBAN TR33 0006 1005 1978 6457 8413 26"}"#.into()).unwrap();
        sheet.export_pdf(true, None, false).unwrap()
    }

    fn reopened(path: &std::path::Path) -> PdfDocument {
        PdfDocument::open(std::fs::read(path).unwrap(), None).unwrap()
    }

    #[test]
    fn opens_edits_and_writes_through_descriptors() {
        let input = scratch("edit", "in.pdf");
        std::fs::write(&input, sample_pdf()).unwrap();
        let original = std::fs::read(&input).unwrap();

        let reader = std::fs::File::open(&input).unwrap();
        let doc = PdfDocument::open_fd(reader.as_raw_fd(), None).unwrap();
        // The caller's descriptor is still open after the engine read it.
        assert!(reader.metadata().is_ok());
        drop(reader);
        assert_eq!(doc.page_count().unwrap(), 1);

        let other = std::fs::File::open(&input).unwrap();
        doc.append_fd(other.as_raw_fd(), None).unwrap();
        drop(other);
        assert_eq!(doc.page_count().unwrap(), 2);

        assert_eq!(doc.mark_redactions(vec![SensitiveKind::Iban], vec![]).unwrap().len(), 2);
        assert_eq!(doc.apply_redactions().unwrap(), 2);
        // A scanned page's recognised words, and a box drawn by hand.
        let read = vec![OcrWord { text: "Şule".into(), left: 0.1, top: 0.1, right: 0.2, bottom: 0.12 }];
        let pages = vec![OcrPage { page: 1, words: read }];
        assert_eq!(doc.mark_redactions_with_ocr(vec![], vec!["sule".into()], pages).unwrap().len(), 1);
        doc.mark_redaction_area(1, PageRect { left: 0.5, top: 0.5, right: 0.6, bottom: 0.55 }).unwrap();
        assert_eq!(doc.redaction_marks(), 2);
        assert_eq!(doc.apply_redactions().unwrap(), 2);

        let output = scratch("edit", "out.pdf");
        let writer = std::fs::File::create(&output).unwrap();
        let written = doc.save_to_fd(writer.as_raw_fd()).unwrap();
        drop(writer);
        assert_eq!(std::fs::metadata(&output).unwrap().len(), written);
        assert_eq!(doc.saved_size().unwrap(), written);
        let saved = reopened(&output);
        assert_eq!(saved.page_count().unwrap(), 2);
        assert!(!saved.page_text(0).unwrap().contains("TR33"));

        let shown = scratch("edit", "shown.pdf");
        let f = std::fs::File::create(&shown).unwrap();
        assert!(doc.display_copy_to_fd(f.as_raw_fd()).unwrap() > 0);
        drop(f);
        assert_eq!(reopened(&shown).page_count().unwrap(), 2);

        let part = scratch("edit", "part.pdf");
        let f = std::fs::File::create(&part).unwrap();
        assert!(doc.extract_to_fd(vec![1], f.as_raw_fd()).unwrap() > 0);
        drop(f);
        assert_eq!(reopened(&part).page_count().unwrap(), 1);

        let small = scratch("edit", "small.pdf");
        let f = std::fs::File::create(&small).unwrap();
        assert!(doc.compress_to_fd(true, f.as_raw_fd()).unwrap() > 0);
        drop(f);
        assert_eq!(reopened(&small).page_count().unwrap(), 2);

        // The opened file was only read.
        assert_eq!(std::fs::read(&input).unwrap(), original);
        let _ = std::fs::remove_dir_all(input.parent().unwrap());
    }

    #[test]
    fn bad_descriptors_fail_cleanly() {
        assert!(matches!(PdfDocument::open_fd(-1, None), Err(MoError::Open(_))));
        let doc = PdfDocument::open(sample_pdf(), None).unwrap();
        assert!(matches!(doc.save_to_fd(-1), Err(MoError::Save(_))));
        // A descriptor opened only for reading cannot be written, and the file stays as it was.
        let path = scratch("bad", "readonly.pdf");
        std::fs::write(&path, b"x").unwrap();
        let f = std::fs::File::open(&path).unwrap();
        assert!(matches!(doc.save_to_fd(f.as_raw_fd()), Err(MoError::Save(_))));
        assert_eq!(std::fs::read(&path).unwrap(), b"x");
        // Not a PDF: refused without a panic.
        assert!(PdfDocument::open_fd(f.as_raw_fd(), None).is_err());
        drop(f);
        let _ = std::fs::remove_dir_all(path.parent().unwrap());
    }
}
