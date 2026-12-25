//! Writes a WordCraft document as a UDF file, the way UYAP's editor writes one (see `udf.rs`).
//!
//! The text goes into the CDATA, one `\n` closing each paragraph; each paragraph is a
//! `<paragraph>` with its alignment, indents, spacing, tab stops and list, and each run of text a `<content>`
//! (tabs a `<tab>`, pictures an `<image>` over one object mark, U+FFFC) with the run's resolved font, size,
//! bold, italic, underline, strike-through, raised/lowered position and colours. Offsets and
//! lengths count UTF-16 units, as the reader reads them. Tables become `<table>` with their
//! column proportions in `columnSpans` and their name in `tableName`. A list read from the file
//! is written with its own type and `ListId`.
//!
//! When the document was opened from a UDF file, that file is the template: every ZIP entry is
//! copied as it was, in its order, except `content.xml` (written anew in its place) and the
//! e-signature `sign.sgn` (it signs the old text, so it would no longer be valid). In
//! `content.xml`, the `<template>` attributes, `<properties>` (with the page margins and
//! orientation updated) and `<styles>` are kept, and the page headers and footers, which the
//! document does not show, are written back as they were: a header's text goes before the body's, a footer's after it.
//!
//! What the document holds that a UDF cannot is listed by [`unsupported`].

use std::fmt::Write as _;
use std::io::Write as _;

use wordcraft_doc::para::{COLUMN_BREAK, LINE_BREAK, OBJ, PAGE_BREAK, Wrap};
use wordcraft_doc::props::{LineSpacing, NumRef, TabAlign, Underline, VMerge, VertAlign};
use wordcraft_doc::resolve::ResolvedChar;
use wordcraft_doc::section::NumFormat;
use wordcraft_doc::{Align, Block, Document, InlineObject, Numbering, Paragraph, Rgb, StyleSheet, Table, TextColor};

use super::{A4, BULLET_ELLIPSE, CONTENT, El, NUMBER_DOT, SIGNATURE, TAB_ALIGNS, TAB_LEADERS, UdfList, parse_file};
use crate::Loss;

/// The document as UDF bytes. `original` is the UDF file it was opened from, if any: its other
/// entries, page headers and footers, styles and properties are kept (see the module notes).
pub fn write(doc: &Document, original: Option<&[u8]>) -> Result<Vec<u8>, String> {
    let parsed = original.map(parse_file).transpose()?.map(|(p, _)| p);
    // The style everything in the file resolves to: what it sets and the document does not have
    // must be said on each paragraph and run.
    let base = parsed.as_ref().and_then(|p| {
        let name = p.template.kid("elements").and_then(|e| e.attr("resolver")).unwrap_or("hvl-default");
        p.template.kid("styles")?.kids.iter().find(|s| s.name == "style" && s.attr("name") == Some(name))
    });
    let mut w = Writer {
        base,
        styles: &doc.styles,
        media: &doc.media,
        numbering: &doc.numbering,
        fresh_ids: fresh_list_ids(&doc.numbering),
        text: String::new(),
        units: 0,
        xml: String::new(),
    };
    let page = page_format(doc, parsed.as_ref().and_then(|p| p.template.kid("properties")).and_then(|p| p.kid("pageFormat")));
    let template = parsed.as_ref().map(|p| &p.template);
    // The page headers and footers the file has, before or after the body as they were. The text
    // of a header comes first and that of a footer last, as UYAP orders them.
    let (mut before, mut after) = (String::new(), String::new());
    let mut pages: Vec<(bool, El)> = Vec::new();
    if let (Some(t), Some(p)) = (template, parsed.as_ref())
        && let Some(elements) = t.kid("elements")
    {
        let mut seen_body = false;
        for el in &elements.kids {
            match el.name.as_str() {
                "header" => {
                    let moved = w.moved(el, &p.text, 0);
                    pages.push((seen_body, moved));
                }
                "footer" => pages.push((seen_body, el.clone())),
                _ => seen_body = true,
            }
        }
    }
    w.blocks(&doc.body, 0);
    let body = std::mem::take(&mut w.xml);
    for (after_body, el) in &pages {
        let out = if *after_body { &mut after } else { &mut before };
        match &parsed {
            Some(p) if el.name == "footer" => serialize(&w.moved(el, &p.text, 0), out),
            _ => serialize(el, out),
        }
    }

    let mut xml = String::from("<?xml version=\"1.0\" encoding=\"UTF-8\" ?>\n\n<template");
    match template {
        Some(t) => attrs(&t.attrs, &mut xml),
        None => xml.push_str(" format_id=\"1.8\""),
    }
    xml.push_str(" >\n");
    // Many of UYAP's own files name no style here; naming one the file does not define keeps its
    // editor from opening it.
    let resolver = match template.and_then(|t| t.kid("elements")) {
        Some(e) => e.attr("resolver").map(str::to_string),
        None => Some("hvl-default".to_string()),
    };
    let resolver = resolver.map(|r| format!(" resolver=\"{}\"", esc(&r))).unwrap_or_default();
    let content = cdata(&w.text);
    let elements = format!("<elements{resolver} >\n{before}{body}{after}</elements>\n");
    match template {
        Some(t) => {
            let mut wrote = [false; 4];
            for kid in &t.kids {
                match kid.name.as_str() {
                    "content" if !wrote[0] => {
                        xml.push_str(&content);
                        wrote[0] = true;
                    }
                    "properties" if !wrote[1] => {
                        let mut props = kid.clone();
                        match props.kids.iter_mut().find(|k| k.name == "pageFormat") {
                            Some(pf) => *pf = page.clone(),
                            None => props.kids.push(page.clone()),
                        }
                        serialize(&props, &mut xml);
                        xml.push('\n');
                        wrote[1] = true;
                    }
                    "elements" if !wrote[2] => {
                        xml.push_str(&elements);
                        wrote[2] = true;
                    }
                    "styles" if !wrote[3] => {
                        serialize(kid, &mut xml);
                        xml.push('\n');
                        wrote[3] = true;
                    }
                    // A second content/properties/elements/styles would be read as nothing.
                    "content" | "properties" | "elements" | "styles" => {}
                    _ => {
                        serialize(kid, &mut xml);
                        xml.push('\n');
                    }
                }
            }
            if !wrote[0] {
                xml.push_str(&content);
            }
            if !wrote[1] {
                let _ = writeln!(xml, "<properties>{}</properties>", serialized(&page));
            }
            if !wrote[2] {
                xml.push_str(&elements);
            }
            if !wrote[3] {
                xml.push_str(&default_styles(doc));
            }
        }
        None => {
            xml.push_str(&content);
            let _ = writeln!(xml, "<properties>{}</properties>", serialized(&page));
            xml.push_str(&elements);
            xml.push_str(&default_styles(doc));
        }
    }
    xml.push_str("</template>\n");
    package(xml.as_bytes(), original)
}

/// The ZIP: the original's entries in their order with `content.xml` replaced and the signature
/// left out, or a new one holding only `content.xml`.
fn package(content: &[u8], original: Option<&[u8]>) -> Result<Vec<u8>, String> {
    let err = |e: zip::result::ZipError| format!("UDF: {e}");
    let mut out = std::io::Cursor::new(Vec::new());
    let mut z = zip::ZipWriter::new(&mut out);
    let opts = zip::write::SimpleFileOptions::default().compression_method(zip::CompressionMethod::Deflated);
    let mut wrote = false;
    if let Some(bytes) = original {
        let mut src = zip::ZipArchive::new(std::io::Cursor::new(bytes)).map_err(err)?;
        for i in 0..src.len() {
            let f = src.by_index_raw(i).map_err(err)?;
            let name = f.name().to_string();
            if name == CONTENT {
                if !wrote {
                    drop(f);
                    z.start_file(CONTENT, opts).map_err(err)?;
                    z.write_all(content).map_err(|e| format!("UDF: {e}"))?;
                    wrote = true;
                }
            } else if name != SIGNATURE {
                z.raw_copy_file(f).map_err(err)?;
            }
        }
    }
    if !wrote {
        z.start_file(CONTENT, opts).map_err(err)?;
        z.write_all(content).map_err(|e| format!("UDF: {e}"))?;
    }
    z.finish().map_err(err)?;
    Ok(out.into_inner())
}

/// `<pageFormat>`: the original's attributes with the document's margins and orientation.
fn page_format(doc: &Document, original: Option<&El>) -> El {
    let s = first_section(doc);
    let mut pf =
        original.cloned().unwrap_or_else(|| El { name: "pageFormat".into(), attrs: vec![("mediaSizeName".into(), "1".into())], ..El::default() });
    pf.kids.clear();
    pf.set_attr("leftMargin", measure(s.margin_left));
    pf.set_attr("rightMargin", measure(s.margin_right));
    pf.set_attr("topMargin", measure(s.margin_top));
    pf.set_attr("bottomMargin", measure(s.margin_bottom));
    // Java's PageFormat: 0 landscape, 1 portrait; the file's own landscape (0 or 2) is kept.
    let was_wide = matches!(pf.attr("paperOrientation").map(str::trim), Some("0" | "2"));
    if s.page_w <= s.page_h {
        pf.set_attr("paperOrientation", "1".into());
    } else if !was_wide {
        pf.set_attr("paperOrientation", "0".into());
    }
    pf.set_attr("headerFOffset", measure(s.header));
    pf.set_attr("footerFOffset", measure(s.footer));
    pf
}

/// The page setup of the document's first section (UDF has one page setup).
fn first_section(doc: &Document) -> &wordcraft_doc::SectionProps {
    doc.body.iter().find_map(|b| b.as_para().and_then(|p| p.section.as_deref())).unwrap_or(&doc.last_section)
}

/// UYAP's two styles, the body one in the document's own font.
fn default_styles(doc: &Document) -> String {
    let base = doc.styles.resolve_char(Some("Normal"), &Default::default());
    format!(
        "<styles><style name=\"default\" description=\"Geçerli\" family=\"Dialog\" size=\"12\" bold=\"false\" italic=\"false\" foreground=\"-13421773\" /><style name=\"hvl-default\" family=\"{}\" size=\"{}\" description=\"Gövde\" /></styles>\n",
        esc(&base.font),
        whole_size(base.size)
    )
}

struct Writer<'a> {
    /// The file's own style that its elements resolve to.
    base: Option<&'a El>,
    styles: &'a StyleSheet,
    media: &'a std::collections::BTreeMap<String, std::sync::Arc<Vec<u8>>>,
    numbering: &'a Numbering,
    /// Lists made in the app get `ListId`s from here on, past the ids of the file's own lists.
    fresh_ids: u64,
    /// The CDATA text so far, and its length in UTF-16 units.
    text: String,
    units: usize,
    xml: String,
}

/// One piece of a written paragraph: the element, its offset and length, its attributes.
struct Piece {
    name: &'static str,
    start: usize,
    len: usize,
    attrs: Vec<(String, String)>,
}

/// A paragraph as UDF writes it: line, column and page breaks start a new one.
#[derive(Default)]
struct Line {
    pieces: Vec<Item>,
    page_break: bool,
}

enum Item {
    Text(String, usize),
    Tab(usize),
    Image(String),
}

impl Writer<'_> {
    /// Appends `s` to the text; returns its offset and length in UTF-16 units.
    fn push(&mut self, s: &str) -> (usize, usize) {
        let start = self.units;
        let len = s.encode_utf16().count();
        self.text.push_str(s);
        self.units += len;
        (start, len)
    }

    fn blocks(&mut self, blocks: &[std::sync::Arc<Block>], depth: usize) {
        for b in blocks {
            match &**b {
                Block::Para(p) => self.paragraph(p),
                Block::Table(t) => self.table(t, depth),
            }
        }
    }

    fn paragraph(&mut self, p: &Paragraph) {
        let style = p.props.style.as_deref();
        let rp = self.styles.resolve_para(&p.props);
        let mark = self.styles.resolve_char(style, &p.mark);
        // The paragraph cut at its line, column and page breaks, each piece with its run's
        // resolved formatting (tracked deletions left out: the text as it reads accepted).
        let resolved: Vec<ResolvedChar> = p.runs.iter().map(|r| self.styles.resolve_char(style, &r.props)).collect();
        let mut lines = vec![Line { page_break: rp.page_break_before, ..Line::default() }];
        let mut ranges = p.run_ranges().enumerate().peekable();
        let mut obj = 0usize;
        for (i, c) in p.text.char_indices() {
            while ranges.peek().is_some_and(|(_, (r, _))| r.end <= i) {
                ranges.next();
            }
            let run = ranges.peek().filter(|(_, (r, _))| r.contains(&i)).map(|(k, (_, props))| (*k, props.del.is_some()));
            let (k, deleted) = run.unwrap_or((usize::MAX, false));
            let object = (c == OBJ).then(|| {
                obj += 1;
                p.objects.get(obj - 1)
            });
            if deleted {
                continue;
            }
            let line = lines.last_mut().expect("one line at least");
            match c {
                LINE_BREAK | COLUMN_BREAK => lines.push(Line::default()),
                PAGE_BREAK => lines.push(Line { page_break: true, ..Line::default() }),
                '\t' => line.pieces.push(Item::Tab(k)),
                OBJ => match object.flatten() {
                    Some(InlineObject::Image { media, w, h, .. }) => {
                        if let Some(bytes) = self.media.get(media) {
                            let mut attrs = format!(" imageData=\"{}\"", wordcraft_formats::model::base64_encode(bytes));
                            let _ = write!(attrs, " width=\"{}\" height=\"{}\"", num(*w), num(*h));
                            line.pieces.push(Item::Image(attrs));
                        }
                    }
                    // Fields, equations and the like: their text.
                    Some(o) => {
                        for c in o.plain_text().chars() {
                            push_char(line, c, k);
                        }
                    }
                    None => {}
                },
                c if c < ' ' || c == '\u{FFFE}' || c == '\u{FFFF}' => {}
                c => push_char(line, c, k),
            }
        }
        let last = lines.len() - 1;
        for (n, line) in lines.into_iter().enumerate() {
            if line.page_break && n == 0 {
                // UYAP's editor breaks the page only at a page break that holds some text.
                let (start, len) = self.push("\n");
                let _ = writeln!(self.xml, "<page-break><content startOffset=\"{start}\" length=\"{len}\" /></page-break>");
            } else if line.page_break {
                // One typed inside a paragraph is still the bare element, which that editor passes
                // over; read back and saved again it is the paragraph's own (above).
                self.xml.push_str("<page-break />\n");
            }
            let mut a = String::new();
            let _ = write!(
                a,
                " Alignment=\"{}\"",
                match rp.align {
                    Align::Center => 1,
                    Align::Right => 2,
                    Align::Justify | Align::Distribute => 3,
                    Align::Left => 0,
                }
            );
            // A line after a line break continues the paragraph: no first-line indent, no space between.
            let list = rp.numbering.and_then(|r| list_of(self.numbering, r, self.fresh_ids));
            let (mut left, mut first, mut hanging) = (rp.indent_left, if n == 0 { rp.indent_first } else { 0.0 }, 0.0);
            // A list made in the app is indented by its level; UYAP by the paragraph.
            if let Some(r) = rp.numbering
                && list.is_some()
                && p.props.indent_left.is_none()
                && self.numbering.abstract_of(r.num).and_then(|a| UdfList::from_name(a.name.as_deref()?)).is_none()
                && let Some(level) = self.numbering.level(r.num, r.level.min(8))
            {
                left = level.indent;
            }
            // A first line further out than the rest is UYAP's `Hanging`.
            if first < 0.0 && left + first >= -0.005 {
                (left, first, hanging) = ((left + first).max(0.0), 0.0, -first);
            }
            let spacing = match rp.line_spacing {
                LineSpacing::Multiple(m) if m > 1.0 => m - 1.0,
                _ => 0.0,
            };
            for (key, v) in [
                ("LeftIndent", left),
                ("RightIndent", rp.indent_right),
                ("FirstLineIndent", first),
                ("Hanging", hanging),
                ("SpaceAbove", if n == 0 { rp.space_before } else { 0.0 }),
                ("SpaceBelow", if n == last { rp.space_after } else { 0.0 }),
                ("LineSpacing", spacing),
            ] {
                // Nothing is said by being left out, unless the file's style sets it.
                if num(v) != "0" || self.base.is_some_and(|b| b.attr(key).is_some()) {
                    let _ = write!(a, " {key}=\"{}\"", measure(v));
                }
            }
            if let Some(tabs) = tab_set(&rp.tabs) {
                let _ = write!(a, " TabSet=\"{tabs}\"");
            }
            if n == 0
                && let Some(list) = list
            {
                let (on, kind) = if list.numbered { ("Numbered", "NumberType") } else { ("Bulleted", "BulletType") };
                let _ = write!(a, " {on}=\"true\" {kind}=\"{}\"", esc(&list.kind));
                if !list.id.is_empty() {
                    let _ = write!(a, " ListId=\"{}\"", esc(&list.id));
                }
                let _ = write!(a, " ListLevel=\"{}\"", rp.numbering.map_or(0, |r| r.level.min(8)) + 1);
            }
            let _ = write!(a, " family=\"{}\" size=\"{}\"", esc(&mark.font), whole_size(mark.size));
            let mut pieces: Vec<Piece> = Vec::new();
            for item in line.pieces {
                match item {
                    Item::Text(s, k) => {
                        let (start, len) = self.push(&s);
                        pieces.push(Piece { name: "content", start, len, attrs: char_attrs(resolved.get(k).unwrap_or(&mark), self.base) });
                    }
                    Item::Tab(k) => {
                        let (start, len) = self.push("\t");
                        pieces.push(Piece { name: "tab", start, len, attrs: char_attrs(resolved.get(k).unwrap_or(&mark), self.base) });
                    }
                    Item::Image(attrs) => {
                        // A picture stands on one object mark of the text.
                        let (start, len) = self.push("\u{FFFC}");
                        pieces.push(Piece { name: "image", start, len, attrs: vec![(String::new(), attrs)] });
                    }
                }
            }
            // The paragraph's line end: in its last run of text, or a run of its own.
            let (start, _) = self.push("\n");
            match pieces.last_mut().filter(|p| p.name == "content") {
                Some(p) => p.len += 1,
                None => pieces.push(Piece { name: "content", start, len: 1, attrs: char_attrs(&mark, self.base) }),
            }
            let _ = write!(self.xml, "<paragraph{a} >");
            for p in pieces {
                let _ = write!(self.xml, "<{}", p.name);
                for (k, v) in &p.attrs {
                    if k.is_empty() {
                        self.xml.push_str(v);
                    } else {
                        let _ = write!(self.xml, " {k}=\"{}\"", esc(v));
                    }
                }
                let _ = write!(self.xml, " startOffset=\"{}\" length=\"{}\" />", p.start, p.len);
            }
            self.xml.push_str("</paragraph>\n");
        }
    }

    fn table(&mut self, t: &Table, depth: usize) {
        let cols = t.cols().max(1);
        let mut grid = t.grid.clone();
        grid.resize(cols, grid.iter().sum::<f32>() / cols as f32);
        let bordered = !t.props.borders.as_ref().is_some_and(|b| !b.any_visible()) && (t.props.style.is_some() || t.props.borders.is_some());
        self.xml.push_str("<table");
        if let Some(name) = &t.props.caption {
            let _ = write!(self.xml, " tableName=\"{}\"", esc(name));
        }
        let _ = writeln!(
            self.xml,
            " columnCount=\"{cols}\" columnSpans=\"{}\" border=\"{}\" >",
            spans(&grid).iter().map(u32::to_string).collect::<Vec<_>>().join(","),
            if bordered { "borderCell" } else { "borderNone" }
        );
        for (n, row) in t.rows.iter().enumerate() {
            // As UYAP's editor names its rows.
            let _ = write!(self.xml, "<row rowName=\"row{}\" rowType=\"dataRow\" >", n + 1);
            for cell in &row.cells {
                if cell.span() > 1 {
                    let _ = write!(self.xml, "<cell colspan=\"{}\" >", cell.span());
                } else {
                    self.xml.push_str("<cell>");
                }
                if cell.props.vmerge == VMerge::Continue || depth + 1 >= wordcraft_doc::table::MAX_TABLE_DEPTH {
                    // The cell above holds the merged text; this one stays empty.
                    self.paragraph(&Paragraph::new());
                } else {
                    self.blocks(&cell.blocks, depth + 1);
                }
                self.xml.push_str("</cell>");
            }
            self.xml.push_str("</row>\n");
        }
        self.xml.push_str("</table>\n");
    }

    /// `el` (a page header or footer of the original) with the text its runs point at appended
    /// to the text and their offsets moved there.
    fn moved(&mut self, el: &El, original: &[u16], depth: usize) -> El {
        let mut out = El { name: el.name.clone(), attrs: el.attrs.clone(), kids: Vec::new(), text: el.text.clone() };
        if let (Some(start), Some(len)) = (el.num("startOffset"), el.num("length")) {
            let start = (start.max(0.0) as usize).min(original.len());
            let end = start.saturating_add(len.max(0.0) as usize).min(original.len());
            let piece = String::from_utf16_lossy(&original[start..end]);
            let (at, n) = self.push(&piece);
            out.set_attr("startOffset", at.to_string());
            out.set_attr("length", n.to_string());
        }
        if depth < super::MAX_DEPTH {
            out.kids = el.kids.iter().map(|k| self.moved(k, original, depth + 1)).collect();
        }
        out
    }
}

/// The tab stops as a UDF `TabSet`, or `None` when there are none (or none UDF can hold).
fn tab_set(tabs: &[wordcraft_doc::props::TabStop]) -> Option<String> {
    let out: Vec<String> = tabs
        .iter()
        .filter(|t| t.align != TabAlign::Clear)
        .map(|t| {
            let align = TAB_ALIGNS.iter().find(|(_, a)| *a == t.align).map_or(0, |(c, _)| *c);
            let leader = TAB_LEADERS.iter().find(|(_, l)| *l == t.leader).map_or(0, |(c, _)| *c);
            format!("{}:{align}:{leader}", measure(t.pos.clamp(0.0, super::MAX_LENGTH)))
        })
        .collect();
    (!out.is_empty()).then(|| out.join(","))
}

/// The first `ListId` for lists made in the app: past every numeric id of the file's lists.
fn fresh_list_ids(numbering: &Numbering) -> u64 {
    numbering.abstracts.iter().filter_map(|a| UdfList::from_name(a.name.as_deref()?)).filter_map(|l| l.id.parse::<u64>().ok()).max().unwrap_or(0)
}

/// The UDF list a paragraph in list `r` is written in: the file's own list as it was, or for a
/// list made in the app, a bulleted or "1." numbered one. `None` for no list, and for a list
/// UDF has no type for (reported by [`unsupported`]).
fn list_of(numbering: &Numbering, r: NumRef, fresh_ids: u64) -> Option<UdfList> {
    if r.num == 0 || !numbering.shows_label(r.num, r.level) {
        return None;
    }
    if let Some(list) = numbering.abstract_of(r.num).and_then(|a| UdfList::from_name(a.name.as_deref()?)) {
        return Some(list);
    }
    let level = numbering.level(r.num, r.level.min(8))?;
    let id = (fresh_ids + u64::from(r.num)).to_string();
    match level.format {
        NumFormat::Bullet => Some(UdfList { numbered: false, kind: BULLET_ELLIPSE.into(), id }),
        NumFormat::Decimal if level.text == format!("%{}.", r.level.min(8) + 1) => Some(UdfList { numbered: true, kind: NUMBER_DOT.into(), id }),
        _ => None,
    }
}

fn push_char(line: &mut Line, c: char, k: usize) {
    match line.pieces.last_mut() {
        Some(Item::Text(s, run)) if *run == k => s.push(c),
        _ => line.pieces.push(Item::Text(c.to_string(), k)),
    }
}

/// A run's attributes as UYAP's editor writes them. What `base`, the file's own style, turns on
/// and the run does not have is turned off.
fn char_attrs(c: &ResolvedChar, base: Option<&El>) -> Vec<(String, String)> {
    let mut a = vec![("family".to_string(), c.font.clone()), ("size".to_string(), whole_size(c.size))];
    for (key, on) in [
        ("bold", c.bold),
        ("italic", c.italic),
        ("underline", c.underline != Underline::None),
        ("strikethrough", c.strike || c.double_strike),
        ("superscript", c.vert_align == VertAlign::Superscript),
        ("subscript", c.vert_align == VertAlign::Subscript),
    ] {
        if on {
            a.push((key.to_string(), "true".to_string()));
        } else if base.and_then(|b| b.flag(key)) == Some(true) {
            a.push((key.to_string(), "false".to_string()));
        }
    }
    match c.color {
        TextColor::Rgb(rgb) if rgb != Rgb(0, 0, 0) => a.push(("foreground".into(), java_argb(rgb).to_string())),
        _ if base.is_some_and(|b| b.attr("foreground").is_some()) => a.push(("foreground".into(), java_argb(Rgb(0, 0, 0)).to_string())),
        _ => {}
    }
    if let Some(rgb) = c.shading.or(c.highlight) {
        a.push(("background".into(), java_argb(rgb).to_string()));
    }
    a
}

/// An opaque colour as a Java ARGB int.
fn java_argb(Rgb(r, g, b): Rgb) -> i32 {
    (0xFF00_0000u32 | (u32::from(r) << 16) | (u32::from(g) << 8) | u32::from(b)) as i32
}

/// Column widths as whole numbers summing to their rounded total (largest remainders first), so
/// that reading and writing again gives the same numbers.
fn spans(grid: &[f32]) -> Vec<u32> {
    let grid: Vec<f32> = grid.iter().map(|w| if w.is_finite() { w.max(0.0) } else { 0.0 }).collect();
    let total = grid.iter().sum::<f32>().round().max(0.0) as u32;
    let mut out: Vec<u32> = grid.iter().map(|w| w.floor() as u32).collect();
    let mut order: Vec<usize> = (0..grid.len()).collect();
    order.sort_by(|&a, &b| (grid[b] - grid[b].floor()).total_cmp(&(grid[a] - grid[a].floor())).then(a.cmp(&b)));
    let mut left = total.saturating_sub(out.iter().sum());
    for i in order {
        if left == 0 {
            break;
        }
        out[i] += 1;
        left -= 1;
    }
    out
}

/// A length or size: at most two decimals, no trailing zeros ("12", "70.87").
pub(crate) fn num(v: f32) -> String {
    let v = if v.is_finite() { (v * 100.0).round() / 100.0 } else { 0.0 };
    let v = if v == 0.0 { 0.0 } else { v };
    format!("{v}")
}

/// A measure as UYAP writes them, always with a decimal ("0.0", "35.4").
fn measure(v: f32) -> String {
    let s = num(v);
    if s.contains('.') { s } else { s + ".0" }
}

/// A font size in whole points: UYAP's editor takes no other and shows "10.5" (or "12.0") as 12.
fn whole_size(v: f32) -> String {
    format!("{}", if v.is_finite() { v.round().max(1.0) } else { 12.0 })
}

/// The text as CDATA (a `]]>` in it is split across two sections).
fn cdata(text: &str) -> String {
    format!("<content><![CDATA[{}]]></content>\n", text.replace("]]>", "]]]]><![CDATA[>"))
}

fn esc(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    for c in s.chars() {
        match c {
            '&' => out.push_str("&amp;"),
            '<' => out.push_str("&lt;"),
            '>' => out.push_str("&gt;"),
            '"' => out.push_str("&quot;"),
            '\n' => out.push_str("&#10;"),
            '\r' => out.push_str("&#13;"),
            '\t' => out.push_str("&#9;"),
            c if c < ' ' => {}
            c => out.push(c),
        }
    }
    out
}

/// Attributes as XML: a name that is not an XML name (a damaged file read leniently) and a
/// repeated name are left out, so what is written is well-formed.
fn attrs(attrs: &[(String, String)], out: &mut String) {
    for (i, (k, v)) in attrs.iter().enumerate() {
        if is_name(k) && !attrs[..i].iter().any(|(o, _)| o == k) {
            let _ = write!(out, " {k}=\"{}\"", esc(v));
        }
    }
}

/// Whether `s` can be written as an XML element or attribute name.
fn is_name(s: &str) -> bool {
    let mut chars = s.chars();
    chars.next().is_some_and(|c| c.is_alphabetic() || c == '_' || c == ':')
        && chars.all(|c| c.is_alphanumeric() || matches!(c, '_' | ':' | '-' | '.'))
}

fn serialized(el: &El) -> String {
    let mut s = String::new();
    serialize(el, &mut s);
    s
}

/// An element as XML, as it was read (its text escaped).
fn serialize(el: &El, out: &mut String) {
    if !is_name(&el.name) {
        return;
    }
    let _ = write!(out, "<{}", el.name);
    attrs(&el.attrs, out);
    if el.kids.is_empty() && el.text.is_empty() {
        out.push_str(" />");
        return;
    }
    out.push('>');
    out.push_str(&esc(&el.text).replace("&#10;", "\n").replace("&#9;", "\t"));
    for k in &el.kids {
        serialize(k, out);
    }
    let _ = write!(out, "</{}>", el.name);
}

/// What the document holds that a UDF file cannot: saving it as UDF leaves these out.
pub fn unsupported(doc: &Document) -> Vec<Loss> {
    let mut out = Vec::new();
    let mut walk = Walk { styles: &doc.styles, numbering: &doc.numbering, out: &mut out };
    walk.blocks(&doc.body, 0);
    if !doc.comments.is_empty() {
        out.push(Loss::Comments);
    }
    // Page headers and footers made in the document (a UDF's own are kept, not shown).
    let sections = doc.body.iter().filter_map(|b| b.as_para().and_then(|p| p.section.as_deref())).chain([&doc.last_section]);
    let mut page = None;
    for s in sections {
        let hf = [s.headers.default, s.headers.first, s.headers.even, s.footers.default, s.footers.first, s.footers.even];
        if hf.iter().any(Option::is_some) {
            out.push(Loss::Other);
        }
        if s.columns.count > 1 {
            out.push(Loss::Formatting);
        }
        let this = (s.page_w.round(), s.page_h.round(), s.margin_left, s.margin_right, s.margin_top, s.margin_bottom);
        if page.is_some_and(|p| p != this) {
            out.push(Loss::Formatting);
        }
        page = Some(this);
        // UYAP's paper is A4.
        let (short, long) = (s.page_w.min(s.page_h), s.page_w.max(s.page_h));
        if (short - A4.0).abs() > 3.0 || (long - A4.1).abs() > 3.0 {
            out.push(Loss::Formatting);
        }
    }
    out.sort();
    out.dedup();
    out
}

struct Walk<'a> {
    styles: &'a StyleSheet,
    numbering: &'a Numbering,
    out: &'a mut Vec<Loss>,
}

impl Walk<'_> {
    fn blocks(&mut self, blocks: &[std::sync::Arc<Block>], depth: usize) {
        for b in blocks {
            match &**b {
                Block::Para(p) => self.paragraph(p),
                Block::Table(t) => {
                    for row in &t.rows {
                        for cell in &row.cells {
                            if cell.props.vmerge != VMerge::None || cell.props.shading.is_some() {
                                self.out.push(Loss::Formatting);
                            }
                            if depth + 1 >= wordcraft_doc::table::MAX_TABLE_DEPTH {
                                self.out.push(Loss::Other);
                            } else {
                                self.blocks(&cell.blocks, depth + 1);
                            }
                        }
                    }
                }
            }
        }
    }

    fn paragraph(&mut self, p: &Paragraph) {
        let rp = self.styles.resolve_para(&p.props);
        // Borders and shading, and spacing in points have no UDF attribute.
        let spacing = match rp.line_spacing {
            LineSpacing::Multiple(m) => m < 0.995,
            LineSpacing::AtLeast(_) | LineSpacing::Exactly(_) => true,
        };
        // A list UDF has a type for is written (`list_of`); tab stops are, all but a
        // middle-dot leader.
        let list = rp.numbering.is_some_and(|r| r.num != 0 && self.numbering.shows_label(r.num, r.level) && list_of(self.numbering, r, 0).is_none());
        let tabs = rp.tabs.iter().any(|t| t.align != TabAlign::Clear && !TAB_LEADERS.iter().any(|(_, l)| *l == t.leader));
        if list || tabs || rp.borders.is_some() || rp.shading.is_some() || spacing {
            self.out.push(Loss::Formatting);
        }
        for (_, c) in p.run_ranges() {
            // Font sizes are whole points in UYAP's editor.
            let size = self.styles.resolve_char(p.props.style.as_deref(), c).size;
            if c.link.is_some() || (size - size.round()).abs() > 0.01 {
                self.out.push(Loss::Formatting);
            }
            if c.del.is_some() || c.ins.is_some() {
                self.out.push(Loss::Other);
            }
        }
        for o in &p.objects {
            let loss = match o {
                InlineObject::Image { float, ole, .. } => {
                    if ole.is_some() {
                        Some(Loss::Objects)
                    } else if float.wrap != Wrap::Inline {
                        Some(Loss::Formatting)
                    } else {
                        None
                    }
                }
                InlineObject::Graphic { .. } | InlineObject::Equation { .. } => Some(Loss::Objects),
                InlineObject::Shape { .. } | InlineObject::Group { .. } => Some(Loss::Shapes),
                InlineObject::NoteRef { .. } => Some(Loss::Notes),
                InlineObject::CommentStart { .. } | InlineObject::CommentEnd { .. } => Some(Loss::Comments),
                InlineObject::ControlStart { .. } => Some(Loss::Forms),
                InlineObject::Field { form, .. } if !form.is_empty() => Some(Loss::Forms),
                _ => None,
            };
            self.out.extend(loss);
        }
    }
}
