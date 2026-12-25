//! Word-processing bridge: opens a document with the WordCraft engine, lays it out into pages and
//! renders pages (or parts of pages) to premultiplied RGBA, the layout Android's ARGB_8888
//! `Bitmap` uses. Editing goes through WordCraft's editing session and its command registry
//! (`text.insert`, `format.bold`, …), as for spreadsheets: nothing here edits the document itself.

mod charset;
mod find;
mod fonts;
pub mod locked;
mod losses;
mod photos;
mod table;
pub mod udf;

pub use find::{Hit, MAX_MATCHES, fold};
pub use losses::Loss;
pub use table::TableCells;

/// Hands the Office stand-in font files the app ships (Carlito, Caladea, Liberation Sans/Serif;
/// see `src/fonts.rs`) to WordCraft's process-wide font database, unmodified, so documents naming
/// Calibri, Cambria, Arial or Times New Roman lay out in their metric-compatible twins. Call
/// before opening a document; calling again adds nothing. Returns the number of faces added.
pub fn register_word_fonts(files: Vec<Vec<u8>>) -> usize {
    fonts::register_files(wordcraft_fonts::FontDb::global(), files)
}

/// The text of a plain text file: UTF-8 or UTF-16 (with or without a byte order mark), else the
/// legacy code page it looks like, Turkish Windows-1254 first (`mo_convert::text`).
pub fn plain_text(bytes: &[u8]) -> String {
    mo_convert::text::decode_any(bytes)
}
use std::sync::Arc;

use wordcraft_doc::{Document, SectionProps};
use wordcraft_engine::Session;
use wordcraft_layout::DocLayout;
use wordcraft_render::{RenderOptions, render_page, render_region};

#[derive(Debug, thiserror::Error, PartialEq, Eq)]
pub enum WordError {
    #[error("{0}")]
    Open(String),
    #[error("{0}")]
    Save(String),
    #[error("the file is protected with a password")]
    NeedsPassword,
    #[error("the password is wrong")]
    WrongPassword,
    #[error("page {0} does not exist")]
    NoPage(u32),
    #[error("{0}")]
    Command(String),
}

/// Where the caret is drawn: its page, and its left edge, top and height in points.
#[derive(Debug, Clone, PartialEq)]
pub struct CaretBox {
    pub page: u32,
    pub x: f32,
    pub top: f32,
    pub height: f32,
}

/// One rectangle of the selection on a page, in points.
#[derive(Debug, Clone, PartialEq)]
pub struct PageBox {
    pub page: u32,
    pub x: f32,
    pub y: f32,
    pub w: f32,
    pub h: f32,
}

/// Page setup for [`WordDoc::from_text`], in points (1/72 inch).
#[derive(Debug, Clone, PartialEq)]
pub struct TextPage {
    pub width_pt: f32,
    pub height_pt: f32,
    pub landscape: bool,
    pub margin_pt: f32,
    pub font: String,
    pub size_pt: f32,
}

/// A page picture: `width`×`height` premultiplied RGBA8, row by row.
pub struct Raster {
    pub width: u32,
    pub height: u32,
    pub pixels: Vec<u8>,
}

/// One open document and its current layout.
pub struct WordDoc {
    /// The engine's editing session; it owns the document, the selection and the undo history.
    session: Session,
    layout: Arc<DocLayout>,
    signed: bool,
    /// What opening could not keep (an e-book's fonts, an e-mail's remote pictures…).
    notes: Vec<String>,
    /// Files carried inside (an e-mail's attachments), to open on their own.
    attachments: Vec<mo_convert::Attachment>,
    /// What the opened file holds that the document does not (see [`WordDoc::losses`]).
    losses: Vec<Loss>,
    /// The UDF file the document was opened from: saving as UDF keeps its other parts.
    udf_source: Option<std::sync::Arc<Vec<u8>>>,
    /// The file (a Word 97 one) opened only with its password.
    was_locked: bool,
}

impl WordDoc {
    /// Opens DOCX/DOCM/DOTX, DOC, ODT, RTF, HTML, Markdown or text bytes; `name` is the file name.
    pub fn open(name: &str, bytes: &[u8], password: Option<&str>) -> Result<WordDoc, WordError> {
        // UYAP UDF: WordCraft has no reader for it; udf.rs turns it into a document.
        if name.to_ascii_lowercase().ends_with(".udf") {
            let udf = udf::read(bytes).map_err(WordError::Open)?;
            let mut doc = WordDoc::from_document(udf.doc);
            doc.signed = udf.signed;
            doc.losses = losses::find(name, bytes);
            doc.udf_source = Some(std::sync::Arc::new(bytes.to_vec()));
            return Ok(doc);
        }
        // E-books, e-mails, contacts and calendars: read into HTML, laid out as a document.
        if mo_convert::kind_of(name, bytes).is_some() {
            let c = mo_convert::to_html(name, bytes).map_err(WordError::Open)?;
            let (doc, _) = wordcraft_engine::io::open_bytes_with("okunan.html", c.html.as_bytes(), None).map_err(WordError::Open)?;
            let mut out = WordDoc::from_document(doc);
            out.notes = c.notes;
            out.attachments = c.attachments;
            return Ok(out);
        }
        // Turkish text in files that do not declare their code page (charset.rs). The losses are
        // still those of the file's own bytes.
        let prepared = charset::prepare(name, bytes);
        let (doc, locked) = wordcraft_engine::io::open_bytes_with(name, prepared.as_deref().unwrap_or(bytes), password.filter(|p| !p.is_empty()))
            .map_err(|e| {
                if wordcraft_engine::io::needs_password(&e) {
                    WordError::NeedsPassword
                } else if wordcraft_engine::io::wrong_password(&e) {
                    WordError::WrongPassword
                } else {
                    WordError::Open(e)
                }
            })?;
        let mut out = WordDoc::from_document(doc);
        out.was_locked = locked;
        out.losses = losses::find(name, bytes);
        Ok(out)
    }

    /// Whether a Word 97 file opened with a password (the newer packages are unlocked before: [`locked`]).
    pub fn was_locked(&self) -> bool {
        self.was_locked
    }

    /// What the opened file holds that opening left out (a damaged part, an ODT's notes, a web
    /// page's style sheets…), for the formats the app saves over the opened file. When not empty,
    /// saving over that file would delete it: the app must only offer "Save as" to a new file.
    pub fn losses(&self) -> &[Loss] {
        &self.losses
    }

    /// Whether opening left out something the file holds (see [`WordDoc::losses`]).
    pub fn opened_incomplete(&self) -> bool {
        !self.losses.is_empty()
    }

    /// What opening could not keep, to tell the person.
    pub fn notes(&self) -> &[String] {
        &self.notes
    }

    /// The names of the files carried inside (an e-mail's attachments).
    pub fn attachment_names(&self) -> Vec<String> {
        self.attachments.iter().map(|a| a.name.clone()).collect()
    }

    /// Attachment `index`'s bytes.
    pub fn attachment(&self, index: u32) -> Option<&[u8]> {
        self.attachments.get(index as usize).map(|a| a.data.as_slice())
    }

    /// Plain text laid out on `page`: one paragraph per line, in `page.font` at `page.size_pt`.
    /// The bytes may be UTF-8, UTF-16 or a legacy code page (Turkish Windows-1254 first).
    pub fn from_text(bytes: &[u8], page: &TextPage) -> WordDoc {
        let (long, short) = (page.width_pt.max(page.height_pt), page.width_pt.min(page.height_pt));
        let sp = SectionProps {
            page_w: if page.landscape { long } else { short },
            page_h: if page.landscape { short } else { long },
            landscape: page.landscape,
            margin_top: page.margin_pt,
            margin_bottom: page.margin_pt,
            margin_left: page.margin_pt,
            margin_right: page.margin_pt,
            ..SectionProps::default()
        };
        let prepared = mo_convert::text::decode_undeclared(bytes);
        let mut doc = wordcraft_formats::txt::import_on(prepared.as_ref().map_or(bytes, |s| s.as_bytes()), &sp);
        if let Some(normal) = doc.styles.get_mut("Normal") {
            normal.chr.font = Some(page.font.clone());
            normal.chr.size = Some(page.size_pt);
        }
        WordDoc::from_document(doc)
    }

    fn from_document(doc: Document) -> WordDoc {
        let mut session = Session::new(doc);
        // No spelling or grammar marks: the app has no tools for them, and text whose language the
        // file does not name counts as English, so a Turkish page came out underlined in red.
        session.view.proofing = false;
        let layout = session.layout();
        WordDoc {
            session,
            layout,
            signed: false,
            notes: Vec::new(),
            attachments: Vec::new(),
            losses: Vec::new(),
            udf_source: None,
            was_locked: false,
        }
    }

    fn doc(&self) -> &Document {
        &self.session.doc
    }

    /// Runs the engine command `id` with JSON `params` (`{}` for none) and lays the document out
    /// again. Returns the command's JSON result.
    pub fn execute(&mut self, id: &str, params: &str) -> Result<String, WordError> {
        let params: serde_json::Value = if params.trim().is_empty() {
            serde_json::Value::Object(Default::default())
        } else {
            serde_json::from_str(params).map_err(|e| WordError::Command(e.to_string()))?
        };
        if matches!(id, "insert.table" | "table.quick" | "table.fromText" | "table.draw" | "table.insertAt") {
            self.ensure_table_grid();
        }
        let out = self.session.run(id, &params).map_err(|e| WordError::Command(e.to_string()));
        // Even a refused command may have moved the caret; the layout follows the session.
        self.layout = self.session.layout();
        Ok(out?.to_string())
    }

    /// New tables use Word's "Table Grid" style for their lines, but files made in Word only
    /// carry the styles they use: without it a new table would have no borders at all. The
    /// built-in definition is added when the file lacks one.
    fn ensure_table_grid(&mut self) {
        let styles = &mut self.session.doc.styles;
        if styles.get("TableGrid").is_none()
            && let Some(grid) = wordcraft_doc::styles::StyleSheet::builtin().styles.into_iter().find(|s| s.id == "TableGrid")
        {
            styles.styles.push(grid);
        }
    }

    /// Puts the caret at (`x`, `y`) points on `page`, or extends the selection there.
    pub fn tap(&mut self, page: u32, x: f32, y: f32, extend: bool) -> Result<(), WordError> {
        // A tap on a picture or shape selects it, as Word does, so it can be sized; a text box
        // is entered instead (its inside is text).
        if !extend && let Some(hit) = self.layout.object_at(page as usize, x, y, 4.0).filter(|h| h.text_box.is_none()) {
            let at = wordcraft_doc::Pos { story: hit.story, path: hit.path.clone(), off: hit.off };
            let end = wordcraft_doc::Pos { off: hit.off + wordcraft_doc::para::OBJ.len_utf8(), ..at.clone() };
            self.session.sel = wordcraft_engine::Selection { anchor: at, focus: end };
            return Ok(());
        }
        let params = serde_json::json!({ "page": page, "x": x, "y": y, "extend": extend });
        self.execute("caret.set", &params.to_string()).map(|_| ())
    }

    /// Where the caret is drawn, if it is on a page.
    pub fn caret(&self) -> Option<CaretBox> {
        let c = self.layout.caret_on(&self.session.sel.focus, self.session.page_hint)?;
        Some(CaretBox { page: c.page as u32, x: c.x, top: c.top, height: c.height })
    }

    /// Whether the selection is one picture or shape (after a tap on it): it can then be sized.
    pub fn object_selected(&self) -> bool {
        wordcraft_engine::cmd::objects::object_selection(&self.session).is_some()
    }

    /// Where the selected picture or shape is drawn (its unturned frame), when one is selected.
    pub fn selected_object_box(&self) -> Option<PageBox> {
        wordcraft_engine::cmd::objects::object_selection(&self.session)?;
        let (a, _) = self.session.sel.ordered();
        let hit = self.layout.find_object(self.session.page_hint, |h| h.story == a.story && h.path == a.path && h.off == a.off)?;
        Some(PageBox { page: hit.page as u32, x: hit.rect.x, y: hit.rect.y, w: hit.rect.w, h: hit.rect.h })
    }

    /// The selected text's rectangles (none when the selection is just a caret).
    pub fn selection(&self) -> Vec<PageBox> {
        let (a, b) = self.session.sel.ordered();
        if a == b {
            return Vec::new();
        }
        self.layout
            .selection_rects(self.doc(), &a, &b, self.session.page_hint)
            .into_iter()
            .map(|(page, r)| PageBox { page: page as u32, x: r.x, y: r.y, w: r.w, h: r.h })
            .collect()
    }

    /// The table the caret (or the selection's start) is in, as cell texts on its grid and its
    /// merged areas; None outside a table.
    pub fn table_at_caret(&self) -> Option<TableCells> {
        let sel = &self.session.sel;
        table::table_at(self.doc(), &sel.focus).or_else(|| table::table_at(self.doc(), &sel.anchor))
    }

    /// The selected text.
    pub fn selected_text(&self) -> String {
        self.session.selected_text()
    }

    /// Changes not yet saved.
    pub fn is_dirty(&self) -> bool {
        self.session.dirty
    }

    /// The saved state is now the current one (after the person saved).
    pub fn mark_saved(&mut self) {
        self.session.dirty = false;
    }

    /// The file carries an e-signature (a UDF's `sign.sgn`); it is not verified.
    pub fn is_signed(&self) -> bool {
        self.signed
    }

    /// The document written in the format `file_name`'s extension names: pdf, docx, odt, rtf,
    /// txt, md, html… (anything WordCraft writes), or udf (UYAP; see [`WordDoc::save_losses`]).
    /// The file names this app as the one that wrote it ([`mo_convert::brand`]).
    pub fn export(&self, file_name: &str) -> Result<Vec<u8>, WordError> {
        if is_udf_name(file_name) {
            return udf::write(self.doc(), self.udf_source.as_deref().map(Vec::as_slice)).map_err(WordError::Save);
        }
        let for_pdf = if has_extension(file_name, "pdf") { photos::for_pdf(self.doc(), &self.layout) } else { None };
        let bytes = wordcraft_engine::io::save_bytes(file_name, for_pdf.as_ref().unwrap_or(self.doc())).map_err(WordError::Save)?;
        Ok(mo_convert::brand::rebrand(file_name, bytes))
    }

    /// What saving as `file_name` would leave out of the file, to tell the person before saving:
    /// for UDF, what the document holds that UDF cannot (lists, links, comments…), what opening
    /// the UDF already could not keep, and its e-signature. Empty for the other formats (their
    /// losses are [`WordDoc::losses`], checked when the file is opened).
    pub fn save_losses(&self, file_name: &str) -> Vec<Loss> {
        if !is_udf_name(file_name) {
            return Vec::new();
        }
        let mut out = udf::unsupported(self.doc());
        if self.udf_source.is_some() {
            out.extend(self.losses.iter().copied());
        }
        if self.signed {
            out.push(Loss::Signature);
        }
        out.sort();
        out.dedup();
        out
    }

    /// Takes over the file `other` was opened from (a UDF's other parts, its e-signature and what
    /// opening it left out), for a document restored from a recovery copy of `other`'s edits.
    pub fn adopt_original(&mut self, other: &WordDoc) {
        self.udf_source = other.udf_source.clone();
        self.signed = other.signed;
        self.losses = other.losses.clone();
    }

    /// Lays the document out again (after an edit).
    pub fn relayout(&mut self) {
        self.session.relayout();
        self.layout = self.session.layout();
    }

    pub fn page_count(&self) -> u32 {
        self.layout.pages.len() as u32
    }

    /// Page size in points.
    pub fn page_size(&self, page: u32) -> Result<(f32, f32), WordError> {
        let p = self.layout.pages.get(page as usize).ok_or(WordError::NoPage(page))?;
        Ok((p.w, p.h))
    }

    /// The whole page at `scale` pixels per point. A `dark` page has its colours' lightness
    /// inverted (white paper turns dark grey, black text light) while pictures stay as they are.
    pub fn render_page(&self, page: u32, scale: f32, dark: bool) -> Result<Raster, WordError> {
        let p = self.layout.pages.get(page as usize).ok_or(WordError::NoPage(page))?;
        let r = render_page(self.doc(), p, scale, &options(dark));
        Ok(Raster { width: r.width, height: r.height, pixels: r.pixels })
    }

    /// A `width`×`height` tile of the page at `scale`, whose top-left corner is pixel `(x, y)` of
    /// the whole page at that scale. Zoomed-in views draw only the tiles on screen.
    #[allow(clippy::too_many_arguments)]
    pub fn render_tile(&self, page: u32, scale: f32, x: f32, y: f32, width: u32, height: u32, dark: bool) -> Result<Raster, WordError> {
        let p = self.layout.pages.get(page as usize).ok_or(WordError::NoPage(page))?;
        let view = kurbo_affine(scale, x, y);
        let r = render_region(self.doc(), p, width, height, view, &options(dark));
        Ok(Raster { width: r.width, height: r.height, pixels: r.pixels })
    }
}

/// Whether `name` names a UYAP UDF file.
fn is_udf_name(name: &str) -> bool {
    has_extension(name, "udf")
}

fn has_extension(name: &str, extension: &str) -> bool {
    name.rsplit_once('.').is_some_and(|(_, e)| e.eq_ignore_ascii_case(extension))
}

fn options(dark: bool) -> RenderOptions {
    RenderOptions { dark, ..RenderOptions::default() }
}

/// Page points → tile pixels: scale, then move the tile's corner to the origin.
fn kurbo_affine(scale: f32, x: f32, y: f32) -> kurbo::Affine {
    kurbo::Affine::translate((-(x as f64), -(y as f64))) * kurbo::Affine::scale(scale as f64)
}

#[cfg(test)]
mod robustness;
#[cfg(test)]
mod tests;
#[cfg(test)]
mod turkish_tests;
#[cfg(test)]
mod udf_corpus_tests;
#[cfg(test)]
mod udf_tests;

#[cfg(test)]
#[global_allocator]
static ALLOC: mo_fuzz::CountingAlloc = mo_fuzz::CountingAlloc;
