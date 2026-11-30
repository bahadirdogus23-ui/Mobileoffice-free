//! UYAP's UDF documents (Turkish court and e-Devlet files): read into a WordCraft document and
//! written back (`write.rs`).
//!
//! A `.udf` file is a ZIP holding `content.xml`:
//!
//! ```xml
//! <template format_id="1.8">
//!   <content><![CDATA[the whole text, paragraphs ending in \n]]></content>
//!   <properties><pageFormat mediaSizeName="1" leftMargin="70.9" … paperOrientation="1"/></properties>
//!   <elements resolver="hvl-default">
//!     <paragraph Alignment="1" LeftIndent="0" FirstLineIndent="0" size="12" family="Times New Roman">
//!       <content startOffset="0" length="9" bold="true"/> <space …/> <tab …/> <image imageData="…"/>
//!     </paragraph>
//!     <table columnCount="2" columnSpans="200,300" border="borderCell">
//!       <row><cell><paragraph>…</paragraph></cell></row>
//!     </table>
//!   </elements>
//!   <styles><style name="hvl-default" family="Times New Roman" size="12"/></styles>
//! </template>
//! ```
//!
//! UYAP's editor is a Java Swing styled-text editor and the attribute names are Swing's
//! `StyleConstants` names: character attributes in lower case (`family`, `size`, `bold`,
//! `italic`, `underline`, `strikethrough`, `superscript`, `subscript`, `foreground`,
//! `background`; colours are Java ARGB ints), paragraph attributes capitalised (`Alignment` 0 left,
//! 1 centre, 2 right, 3 justified; `LeftIndent`, `RightIndent`, `FirstLineIndent`, `SpaceAbove`,
//! `SpaceBelow` in points; `LineSpacing` the extra spacing as a fraction of a line). Elements
//! point into the CDATA text by `startOffset`/`length` in UTF-16 units (Java strings), and each
//! paragraph's last run covers its `\n`.
//!
//! The reader builds the WordCraft document directly (paragraphs, runs, tables, pictures, the
//! page setup), so every property it reads is one the writer can write again: layout, search,
//! reading aloud, editing and PDF/DOCX export all come from the engine. A `sign.sgn` entry means
//! the document carries an e-signature; it is reported, not verified.

use std::io::Read as _;
use std::sync::Arc;

use quick_xml::events::{BytesStart, Event};
use wordcraft_doc::para::{Float, OBJ};
use wordcraft_doc::props::{Border, BorderStyle, Borders, LineSpacing, Underline, VertAlign};
use wordcraft_doc::{
    Align, Block, Blocks, Cell, CharProps, Document, InlineObject, ParaProps, Paragraph, Rgb, Row, Run, SectionProps, Table, TextColor, para_block,
};

mod write;

pub use write::{unsupported, write};

/// What a UDF file holds beyond its text.
pub struct Udf {
    pub doc: Document,
    /// The file has an e-signature (`sign.sgn`); it is not checked.
    pub signed: bool,
}

/// One XML element with its attributes and children (the document text lives in the CDATA).
#[derive(Default, Clone, Debug)]
pub(crate) struct El {
    pub name: String,
    pub attrs: Vec<(String, String)>,
    pub kids: Vec<El>,
    /// Text directly inside (outside the document text, UDF elements hold none; kept so saving
    /// writes back what it does not know as it was).
    pub text: String,
}

impl El {
    pub fn attr(&self, key: &str) -> Option<&str> {
        self.attrs.iter().find(|(k, _)| k.eq_ignore_ascii_case(key)).map(|(_, v)| v.as_str())
    }
    pub fn num(&self, key: &str) -> Option<f32> {
        self.attr(key).and_then(|v| v.trim().parse::<f32>().ok()).filter(|v| v.is_finite())
    }
    fn flag(&self, key: &str) -> Option<bool> {
        self.attr(key).map(|v| v.trim().eq_ignore_ascii_case("true"))
    }
    pub fn kid(&self, name: &str) -> Option<&El> {
        self.kids.iter().find(|k| k.name == name)
    }
    pub fn set_attr(&mut self, key: &str, value: String) {
        match self.attrs.iter_mut().find(|(k, _)| k.eq_ignore_ascii_case(key)) {
            Some((_, v)) => *v = value,
            None => self.attrs.push((key.to_string(), value)),
        }
    }
}

pub fn is_udf(bytes: &[u8]) -> bool {
    zip::ZipArchive::new(std::io::Cursor::new(bytes)).is_ok_and(|z| z.index_for_name("content.xml").is_some())
}

/// The name of the content entry and the e-signature entry.
pub(crate) const CONTENT: &str = "content.xml";
pub(crate) const SIGNATURE: &str = "sign.sgn";

/// A UDF's `content.xml`, parsed: the `<template>` element and the CDATA text as UTF-16 units.
pub(crate) struct Parsed {
    pub template: El,
    pub text: Vec<u16>,
}

/// Reads and parses `content.xml` out of a UDF file; also whether it is signed.
pub(crate) fn parse_file(bytes: &[u8]) -> Result<(Parsed, bool), String> {
    let mut zip = zip::ZipArchive::new(std::io::Cursor::new(bytes)).map_err(|e| format!("UDF: {e}"))?;
    let signed = zip.index_for_name(SIGNATURE).is_some();
    let mut raw = Vec::new();
    zip.by_name(CONTENT)
        .map_err(|_| "UDF: content.xml is missing".to_string())?
        .take(64 << 20)
        .read_to_end(&mut raw)
        .map_err(|e| format!("UDF: {e}"))?;
    let xml = xml_text(&raw);
    let (template, text) = parse(&xml)?;
    Ok((Parsed { template, text }, signed))
}

/// Reads a UDF file.
pub fn read(bytes: &[u8]) -> Result<Udf, String> {
    let (parsed, signed) = parse_file(bytes)?;
    let t = &parsed.template;
    let page = page_of(t);
    let mut doc = Document::new();
    doc.last_section = page.clone();
    // The document's base font, from the style its elements resolve to.
    let resolver = t.kid("elements").and_then(|e| e.attr("resolver")).unwrap_or("hvl-default");
    let styles: Vec<&El> = t.kid("styles").map(|s| s.kids.iter().filter(|k| k.name == "style").collect()).unwrap_or_default();
    let base = styles.iter().find(|st| st.attr("name") == Some(resolver)).copied();
    let mut normal_chr = CharProps { font: Some("Times New Roman".into()), size: Some(12.0), ..CharProps::default() };
    if let Some(b) = base {
        apply_char(b, &mut normal_chr);
    }
    doc.styles.default_chr.lang = Some("tr-TR".into());
    if let Some(normal) = doc.styles.get_mut("Normal") {
        // UYAP's editor sets text single-spaced with no space between paragraphs, in its base font.
        normal.para.space_before = Some(0.0);
        normal.para.space_after = Some(0.0);
        normal.para.line_spacing = Some(LineSpacing::Multiple(1.0));
        normal.chr.overlay(&normal_chr);
    }
    let text_width = (page.page_w - page.margin_left - page.margin_right).max(72.0);
    let mut b = Builder {
        text: &parsed.text,
        left: parsed.text.len().saturating_mul(4).saturating_add(1 << 20),
        styles,
        default: resolver.to_string(),
        doc: &mut doc,
        page_break: false,
    };
    let body = match t.kid("elements") {
        Some(elements) => b.blocks(&elements.kids, text_width, 0),
        None => Vec::new(),
    };
    doc.body = body;
    doc.ensure_nonempty();
    doc.normalize_runs();
    Ok(Udf { doc, signed })
}

/// `content.xml` as text. UYAP writes UTF-8; a file saved by another program in the encoding its
/// XML declaration names (`encoding="windows-1254"`, `"ISO-8859-9"`), or with no declaration in
/// Windows-1254, is read too instead of being refused as "not UTF-8". The declaration is left
/// as it is: the parser reads the decoded text.
fn xml_text(raw: &[u8]) -> String {
    if mo_convert::text::has_bom(raw) {
        return mo_convert::text::decode_any(raw);
    }
    if let Ok(s) = std::str::from_utf8(raw) {
        return s.to_string();
    }
    let decl = &raw[..raw.iter().position(|b| *b == b'>').unwrap_or(0)];
    let label = decl.windows(9).position(|w| w == b"encoding=").and_then(|i| {
        let rest = &decl[i + 9..];
        let quote = *rest.first()?;
        let end = rest[1..].iter().position(|b| *b == quote)?;
        std::str::from_utf8(&rest[1..1 + end]).ok()
    });
    match label.and_then(|l| mo_convert::text::decode_label(raw, l)) {
        Some(text) => text,
        None => mo_convert::text::decode_any(raw),
    }
}

/// The deepest element nesting read: UYAP documents nest a few levels (a table in a table cell
/// adds three).
const MAX_DEPTH: usize = 128;

/// Tables nested in table cells this deep at most (the engine's own limit).
const MAX_TABLE_DEPTH: usize = wordcraft_doc::table::MAX_TABLE_DEPTH;

/// The element tree under `<template>` and the CDATA text as UTF-16 units.
fn parse(xml: &str) -> Result<(El, Vec<u16>), String> {
    let mut reader = quick_xml::Reader::from_str(xml);
    let mut stack: Vec<El> = vec![El::default()];
    let mut text = String::new();
    let mut in_content_text = false;
    loop {
        match reader.read_event().map_err(|e| format!("UDF: {e}"))? {
            Event::Start(e) => {
                // The tree is walked and dropped recursively: a hostile file nested a hundred
                // thousand deep would overflow the stack, which ends the app.
                if stack.len() > MAX_DEPTH {
                    return Err("UDF: the document is nested too deeply".into());
                }
                let el = element(&e);
                // The first <content> directly under <template> holds the text; the ones inside
                // paragraphs are empty runs.
                in_content_text = el.name == "content" && stack.len() == 2 && stack.last().is_some_and(|p| p.name == "template");
                stack.push(el);
            }
            Event::Empty(e) => {
                let el = element(&e);
                if let Some(parent) = stack.last_mut() {
                    parent.kids.push(el);
                }
            }
            Event::End(_) => {
                in_content_text = false;
                if stack.len() > 1 {
                    let done = stack.pop().unwrap_or_default();
                    if let Some(parent) = stack.last_mut() {
                        parent.kids.push(done);
                    }
                }
            }
            Event::CData(c) if in_content_text => text.push_str(&String::from_utf8_lossy(&c.into_inner())),
            Event::Text(t) if in_content_text => text.push_str(&t.decode().map_err(|e| format!("UDF: {e}"))?),
            Event::Text(t) => {
                if let Some(top) = stack.last_mut().filter(|e| e.text.len() < 1 << 20) {
                    top.text.push_str(&t.decode().map_err(|e| format!("UDF: {e}"))?);
                }
            }
            Event::CData(c) => {
                if let Some(top) = stack.last_mut().filter(|e| e.text.len() < 1 << 20) {
                    top.text.push_str(&String::from_utf8_lossy(&c.into_inner()));
                }
            }
            Event::GeneralRef(r) if in_content_text => {
                // `&amp;` and friends in a text (not CDATA) content.
                let name = r.decode().map_err(|e| format!("UDF: {e}"))?;
                if let Some(c) = r.resolve_char_ref().ok().flatten() {
                    text.push(c);
                } else if let Some(s) = quick_xml::escape::resolve_predefined_entity(&name) {
                    text.push_str(s);
                }
            }
            Event::Eof => break,
            _ => {}
        }
    }
    let root = stack.into_iter().next().unwrap_or_default();
    let template = root.kids.into_iter().find(|k| k.name == "template").ok_or("UDF: no <template>")?;
    Ok((template, text.encode_utf16().collect()))
}

fn element(e: &BytesStart<'_>) -> El {
    let name = String::from_utf8_lossy(e.name().as_ref()).into_owned();
    let attrs = e
        .attributes()
        .flatten()
        .map(|a| {
            (
                String::from_utf8_lossy(a.key.as_ref()).into_owned(),
                a.normalized_value(quick_xml::XmlVersion::Implicit1_0).map(|v| v.into_owned()).unwrap_or_default(),
            )
        })
        .collect();
    El { name, attrs, kids: Vec::new(), text: String::new() }
}

/// The page from `<pageFormat>` (points; A4 unless it says otherwise).
fn page_of(t: &El) -> SectionProps {
    let mut page = SectionProps { page_w: A4.0, page_h: A4.1, ..SectionProps::default() };
    if let Some(pf) = t.kid("properties").and_then(|p| p.kid("pageFormat")) {
        for (key, slot) in [
            ("leftMargin", &mut page.margin_left),
            ("rightMargin", &mut page.margin_right),
            ("topMargin", &mut page.margin_top),
            ("bottomMargin", &mut page.margin_bottom),
            ("headerFOffset", &mut page.header),
            ("footerFOffset", &mut page.footer),
        ] {
            if let Some(v) = pf.num(key).filter(|v| (0.0..300.0).contains(v)) {
                *slot = v;
            }
        }
        // paperOrientation 1 is portrait, 2 landscape (UYAP editor's own numbering).
        if pf.attr("paperOrientation").map(str::trim) == Some("2") {
            page.landscape = true;
            std::mem::swap(&mut page.page_w, &mut page.page_h);
        }
    }
    page
}

/// A4 in points: the only paper UYAP's editor offers (`mediaSizeName="1"`).
pub(crate) const A4: (f32, f32) = (595.3, 841.9);

/// The character attributes of `el` over `c`.
pub(crate) fn apply_char(el: &El, c: &mut CharProps) {
    if let Some(f) = el.attr("family").map(str::trim).filter(|f| !f.is_empty()) {
        c.font = Some(f.chars().take(64).collect());
    }
    if let Some(s) = el.num("size") {
        c.size = Some(font_size(s));
    }
    if let Some(b) = el.flag("bold") {
        c.bold = Some(b);
    }
    if let Some(i) = el.flag("italic") {
        c.italic = Some(i);
    }
    if let Some(u) = el.flag("underline") {
        c.underline = Some(if u { Underline::Single } else { Underline::None });
    }
    if let Some(s) = el.flag("strikethrough") {
        c.strike = Some(s);
    }
    match (el.flag("superscript"), el.flag("subscript")) {
        (Some(true), _) => c.vert_align = Some(VertAlign::Superscript),
        (_, Some(true)) => c.vert_align = Some(VertAlign::Subscript),
        (Some(false), _) | (_, Some(false)) => c.vert_align = Some(VertAlign::Baseline),
        _ => {}
    }
    if let Some(rgb) = el.attr("foreground").and_then(java_rgb) {
        // Black is the default anyway.
        c.color = Some(if rgb == Rgb(0, 0, 0) { TextColor::Auto } else { TextColor::Rgb(rgb) });
    }
    if let Some(rgb) = el.attr("background").and_then(java_rgb) {
        c.shading = Some(rgb);
    }
}

/// A Java ARGB int ("-16777216") as its colour.
fn java_rgb(v: &str) -> Option<Rgb> {
    let c = v.trim().parse::<i64>().ok()?;
    let c = c as u32;
    Some(Rgb((c >> 16) as u8, (c >> 8) as u8, c as u8))
}

/// The paragraph attributes of `el` over `p`.
fn apply_para(el: &El, p: &mut ParaProps) {
    if let Some(a) = el.attr("Alignment") {
        p.align = Some(match a.trim() {
            "1" => Align::Center,
            "2" => Align::Right,
            "3" => Align::Justify,
            _ => Align::Left,
        });
    }
    for (attr, slot, min) in [
        ("LeftIndent", &mut p.indent_left, -MAX_LENGTH),
        ("RightIndent", &mut p.indent_right, -MAX_LENGTH),
        ("FirstLineIndent", &mut p.indent_first, -MAX_LENGTH),
        ("SpaceAbove", &mut p.space_before, 0.0),
        ("SpaceBelow", &mut p.space_after, 0.0),
    ] {
        if let Some(v) = el.num(attr) {
            *slot = Some(v.clamp(min, MAX_LENGTH));
        }
    }
    if let Some(ls) = el.num("LineSpacing") {
        // UYAP stores extra spacing as a fraction (0.5 = one and a half lines).
        p.line_spacing = Some(LineSpacing::Multiple(1.0 + ls.clamp(0.0, 10.0)));
    }
}

/// The largest length (points) taken: indents, picture sizes. Values from a damaged file
/// (1e30) would otherwise reach the layout engine.
pub(crate) const MAX_LENGTH: f32 = 2000.0;

/// A font size the layout engine can lay out (UYAP's own range is far inside it).
pub(crate) fn font_size(pt: f32) -> f32 {
    pt.clamp(1.0, 400.0)
}

/// The widest a cell may span (UYAP tables have a few columns).
const MAX_COLSPAN: f32 = 63.0;

/// Builds the document's blocks from the elements.
struct Builder<'a> {
    text: &'a [u16],
    /// How much more text runs may still copy out. Each run copies its range, so without a
    /// bound a few kilobytes of runs that all name the whole text would make gigabytes.
    left: usize,
    styles: Vec<&'a El>,
    /// The style the elements resolve to (already the Normal style).
    default: String,
    doc: &'a mut Document,
    /// A page break came before the next paragraph.
    page_break: bool,
}

impl Builder<'_> {
    fn blocks(&mut self, els: &[El], width: f32, tables: usize) -> Blocks {
        let mut out = Blocks::new();
        for el in els {
            match el.name.as_str() {
                "paragraph" => out.push(para_block(self.paragraph(el))),
                "table" if tables < MAX_TABLE_DEPTH => {
                    let t = self.table(el, width, tables + 1);
                    out.push(Arc::new(Block::Table(t)));
                }
                "page-break" | "pageBreak" => self.page_break = true,
                // Headers and footers of the page are not part of the body text; saving keeps
                // them as the file has them (write.rs).
                "header" | "footer" => {}
                _ => out.extend(self.blocks(&el.kids, width, tables)),
            }
        }
        out
    }

    fn paragraph(&mut self, p: &El) -> Paragraph {
        let mut para = Paragraph::new();
        apply_para(p, &mut para.props);
        if std::mem::take(&mut self.page_break) {
            para.props.page_break_before = Some(true);
        }
        // The paragraph's own style (when it names one other than the document's) and its
        // character attributes are the base of its runs.
        let mut base = CharProps::default();
        if let Some(name) = p.attr("resolver").filter(|r| *r != self.default)
            && let Some(st) = self.styles.iter().find(|s| s.attr("name") == Some(name))
        {
            apply_char(st, &mut base);
        }
        apply_char(p, &mut base);
        let mut mark: Option<CharProps> = None;
        for r in &p.kids {
            let mut props = base.clone();
            apply_char(r, &mut props);
            if r.name == "image" {
                if let Some(obj) = self.image(r) {
                    push_text(&mut para, &OBJ.to_string(), &props);
                    para.objects.push(obj);
                    mark = Some(props);
                }
                continue;
            }
            let (Some(start), Some(len)) = (r.num("startOffset"), r.num("length")) else { continue };
            let (start, len) = (start.max(0.0) as usize, len.max(0.0) as usize);
            let end = start.saturating_add(len).min(self.text.len());
            if start >= end || end - start > self.left {
                continue;
            }
            self.left -= end - start;
            let piece = String::from_utf16_lossy(&self.text[start..end]);
            // The paragraph's own line end belongs to the paragraph, not to its text; control
            // characters other than tabs and line breaks (and the object mark) are not text.
            let piece = piece.trim_end_matches(['\n', '\r']);
            let piece: String =
                piece.chars().filter(|&c| c == '\t' || c == '\n' || (c >= ' ' && c != OBJ && c != '\u{FFFE}' && c != '\u{FFFF}')).collect();
            mark = Some(props.clone());
            if !piece.is_empty() {
                push_text(&mut para, &piece, &props);
            }
        }
        para.mark = mark.unwrap_or(base);
        para
    }

    /// A picture: base64 PNG/JPEG/GIF bytes, `width`×`height` points (its own size when absent).
    fn image(&mut self, r: &El) -> Option<InlineObject> {
        let data = r.attr("imageData")?.trim();
        if data.is_empty() {
            return None;
        }
        let clean: String = data.chars().filter(|c| !c.is_ascii_whitespace()).collect();
        let bytes = wordcraft_formats::model::base64_decode(&clean)?;
        let ext = wordcraft_formats::model::sniff_image(&bytes)?;
        let (pw, ph) = wordcraft_formats::model::image_px(&bytes).map(|(w, h)| (w as f32, h as f32)).unwrap_or((72.0, 72.0));
        let (w, h) = match (r.num("width").filter(|v| *v > 0.0), r.num("height").filter(|v| *v > 0.0)) {
            (Some(w), Some(h)) => (w, h),
            (Some(w), None) => (w, w * ph.max(1.0) / pw.max(1.0)),
            (None, Some(h)) => (h * pw.max(1.0) / ph.max(1.0), h),
            (None, None) => (pw, ph),
        };
        let media = self.doc.add_media(bytes, ext);
        Some(InlineObject::Image {
            media,
            w: w.clamp(1.0, MAX_LENGTH),
            h: h.clamp(1.0, MAX_LENGTH),
            alt: String::new(),
            float: Float::default(),
            crop: [0.0; 4],
            ole: None,
        })
    }

    fn table(&mut self, t: &El, width: f32, depth: usize) -> Table {
        let bordered = t.attr("border").is_none_or(|b| !b.trim().eq_ignore_ascii_case("borderNone"));
        let rows_el: Vec<&El> = t.kids.iter().filter(|k| k.name == "row").take(wordcraft_doc::table::MAX_ROWS).collect();
        let cols_in = |r: &El| -> usize { r.kids.iter().filter(|k| k.name == "cell").map(colspan).sum() };
        let spans = column_spans(t);
        let count = t.num("columnCount").map(|c| c.clamp(0.0, MAX_COLSPAN) as usize).unwrap_or(0);
        let cols = rows_el.iter().map(|r| cols_in(r)).max().unwrap_or(0).max(count).max(spans.len()).clamp(1, wordcraft_doc::table::MAX_COLS);
        // UYAP's column proportions, stretched over the text column; even columns without them.
        let sum: f32 = spans.iter().sum();
        let grid: Vec<f32> =
            if spans.len() == cols && sum > 0.0 { spans.iter().map(|s| s / sum * width).collect() } else { vec![width / cols as f32; cols] };
        let mut table = Table::new(1, cols, width);
        table.grid = grid.clone();
        if !bordered {
            table.props.style = None;
            table.props.borders = Some(Borders::all(Border { style: BorderStyle::None, width: 0.0, color: None, space: 0.0 }));
        }
        table.rows = rows_el
            .iter()
            .map(|r| {
                let mut at = 0usize;
                let cells = r
                    .kids
                    .iter()
                    .filter(|k| k.name == "cell")
                    .take(wordcraft_doc::table::MAX_COLS)
                    .map(|c| {
                        let span = colspan(c).min(cols.saturating_sub(at).max(1));
                        let w: f32 = grid.iter().skip(at).take(span).sum();
                        at += span;
                        let mut blocks = self.blocks(&c.kids, w.max(12.0), depth);
                        if blocks.last().is_none_or(|b| matches!(**b, Block::Table(_))) {
                            blocks.push(para_block(Paragraph::new()));
                        }
                        let mut cell = Cell::empty();
                        cell.props.span = span as u32;
                        cell.props.width = Some(w);
                        cell.blocks = blocks;
                        cell
                    })
                    .collect::<Vec<_>>();
                Row { cells: if cells.is_empty() { vec![Cell::empty()] } else { cells }, ..Row::default() }
            })
            .collect();
        if table.rows.is_empty() {
            table.rows.push(Row { cells: vec![Cell::empty()], ..Row::default() });
        }
        table
    }
}

/// A cell's `colspan` (1 when absent).
fn colspan(c: &El) -> usize {
    // A colspan of 1e30 would have the engine make that many cells.
    c.num("colspan").filter(|c| *c > 1.0).map_or(1, |c| c.min(MAX_COLSPAN) as usize)
}

/// Appends `s` to the paragraph's text in a run with `props`.
fn push_text(p: &mut Paragraph, s: &str, props: &CharProps) {
    p.text.push_str(s);
    p.runs.push(Run { len: s.len(), props: props.clone() });
}

/// A table's `columnSpans` ("100,300"): relative column widths.
pub(crate) fn column_spans(t: &El) -> Vec<f32> {
    t.attr("columnSpans")
        .map(|s| s.split(',').filter_map(|v| v.trim().parse::<f32>().ok().filter(|v| v.is_finite() && *v >= 0.0)).take(64).collect())
        .unwrap_or_default()
}
