//! The app's name, not the engines', in the files it writes (AGENTS.md invariant 5): the engines
//! name themselves as the application that wrote a file (`docProps/app.xml`, ODF `meta.xml`, PDF
//! Creator and Producer, RTF and HTML generator) and their default themes, which Word, Excel,
//! PowerPoint, file managers and PDF viewers show. [`rebrand`] puts [`APP_NAME`] there after the
//! engine wrote the bytes, changing nothing else: in a ZIP package only those parts are rewritten
//! and every other entry is copied as it was, compressed bytes and all. Anything unexpected leaves
//! the bytes exactly as the engine wrote them; saving never fails here.

use std::io::{Cursor, Read, Write};

/// The name the files the app writes give as the application that wrote them.
pub const APP_NAME: &str = "BadoOffice";

/// The names the engines write into files.
pub const ENGINE_NAMES: [&str; 6] = ["WordCraft", "GridCraft", "DeckCraft", "PdfCraft", "CADCraft", "ArtCraft"];

/// The engines' default theme's name, besides their own names.
const THEME_NAMES: [&str; 7] = ["Craft", "WordCraft", "GridCraft", "DeckCraft", "PdfCraft", "CADCraft", "ArtCraft"];

/// Text an engine name is found in, and what it becomes.
type Pairs = Vec<(String, String)>;

fn pairs(names: &[&str], pattern: impl Fn(&str) -> String) -> Pairs {
    names.iter().map(|e| (pattern(e), pattern(APP_NAME))).collect()
}

/// Larger metadata parts are not the engines' and are left alone.
const MAX_PART: u64 = 4 << 20;

/// `bytes` (a file the engine wrote as `file_name`) with [`APP_NAME`] where the engine named
/// itself; `bytes` unchanged when it did not, or when the file is not as expected.
pub fn rebrand(file_name: &str, bytes: Vec<u8>) -> Vec<u8> {
    let new = if bytes.starts_with(b"PK\x03\x04") {
        rebrand_zip(&bytes)
    } else if bytes.starts_with(b"%PDF-") {
        rebrand_pdf(&bytes)
    } else if bytes.starts_with(b"{\\rtf") {
        replace_first(&bytes, &pairs(&ENGINE_NAMES, |e| format!("{{\\*\\generator {e};}}")))
    } else if matches!(extension(file_name).as_str(), "html" | "htm" | "xhtml") {
        replace_first(&bytes, &pairs(&ENGINE_NAMES, |e| format!("<meta name=\"generator\" content=\"{e}\">")))
    } else {
        None
    };
    new.unwrap_or(bytes)
}

fn extension(name: &str) -> String {
    name.rsplit_once('.').map(|(_, e)| e.to_ascii_lowercase()).unwrap_or_default()
}

fn find(hay: &[u8], needle: &[u8]) -> Option<usize> {
    if needle.is_empty() || hay.len() < needle.len() {
        return None;
    }
    hay.windows(needle.len()).position(|w| w == needle)
}

/// The first of `pairs` found in the first 4 KiB (a header) replaced.
fn replace_first(bytes: &[u8], pairs: &Pairs) -> Option<Vec<u8>> {
    let head = &bytes[..bytes.len().min(4096)];
    pairs.iter().find_map(|(old, new)| {
        let at = find(head, old.as_bytes())?;
        Some([&bytes[..at], new.as_bytes(), &bytes[at + old.len()..]].concat())
    })
}

/// Every occurrence of each of `pairs` replaced; `None` if none occurs.
fn replace_all(text: &[u8], pairs: &Pairs) -> Option<Vec<u8>> {
    let mut out = text.to_vec();
    let mut changed = false;
    for (old, new) in pairs {
        let mut from = 0;
        while let Some(at) = find(&out[from..], old.as_bytes()).map(|i| i + from) {
            out.splice(at..at + old.len(), new.bytes());
            from = at + new.len();
            changed = true;
        }
    }
    changed.then_some(out)
}

/// Where an engine names itself in the package part `name`, when it is such a part.
fn part_pairs(name: &str) -> Option<Pairs> {
    let file = name.rsplit('/').next().unwrap_or(name);
    let numbered =
        |prefix: &str| file.strip_prefix(prefix).and_then(|r| r.strip_suffix(".xml")).is_some_and(|n| n.bytes().all(|b| b.is_ascii_digit()));
    if name == "docProps/app.xml" {
        Some(pairs(&ENGINE_NAMES, |e| format!("<Application>{e}</Application>")))
    } else if name == "meta.xml" {
        Some(pairs(&ENGINE_NAMES, |e| format!("<meta:generator>{e}</meta:generator>")))
    } else if name.contains("/theme/") && numbered("theme") {
        // The theme's and its colour, font and effect schemes' names.
        Some(pairs(&THEME_NAMES, |e| format!(" name=\"{e}\"")))
    } else if name.starts_with("ppt/slideMasters/") && numbered("slideMaster") {
        Some(pairs(&THEME_NAMES, |e| format!("<p:cSld name=\"{e}\"")))
    } else {
        None
    }
}

/// The package with its rewritten parts; every other entry is copied raw, in the same order.
fn rebrand_zip(bytes: &[u8]) -> Option<Vec<u8>> {
    let mut src = zip::ZipArchive::new(Cursor::new(bytes)).ok()?;
    let mut parts = Vec::new();
    for i in 0..src.len() {
        let mut f = src.by_index(i).ok()?;
        let Some(pairs) = part_pairs(f.name()).filter(|_| !f.is_dir() && f.size() <= MAX_PART) else {
            continue;
        };
        let mut xml = Vec::new();
        f.read_to_end(&mut xml).ok()?;
        if let Some(new) = replace_all(&xml, &pairs) {
            parts.push((i, new));
        }
    }
    if parts.is_empty() {
        return None;
    }
    let mut out = zip::ZipWriter::new(Cursor::new(Vec::with_capacity(bytes.len() + 256)));
    for i in 0..src.len() {
        match parts.iter().find(|(at, _)| *at == i) {
            Some((_, xml)) => {
                let f = src.by_index_raw(i).ok()?;
                let method = f.compression();
                if !matches!(method, zip::CompressionMethod::Stored | zip::CompressionMethod::Deflated) {
                    return None;
                }
                let options =
                    zip::write::SimpleFileOptions::default().compression_method(method).last_modified_time(f.last_modified().unwrap_or_default());
                let name = f.name().to_string();
                drop(f);
                out.start_file(name, options).ok()?;
                out.write_all(xml).ok()?;
            }
            None => out.raw_copy_file(src.by_index_raw(i).ok()?).ok()?,
        }
    }
    let new = out.finish().ok()?.into_inner();
    // The new package must open with the same entries, or the engine's bytes are kept.
    (zip::ZipArchive::new(Cursor::new(&new)).ok()?.len() == src.len()).then_some(new)
}

/// A PDF of one revision with a classic cross-reference table (as the engines write it), with
/// its document information (`/Creator (WordCraft)`) and uncompressed XMP metadata stream
/// (`<pdf:Producer>WordCraft</pdf:Producer>`) naming the app, the stream lengths and the
/// cross-reference offsets after them moved to match.
fn rebrand_pdf(b: &[u8]) -> Option<Vec<u8>> {
    if !ENGINE_NAMES.iter().any(|e| find(b, e.as_bytes()).is_some()) {
        return None;
    }
    // One revision only: an updated file has several cross-reference sections.
    let sx = find(b, b"startxref")?;
    if find(&b[sx + 1..], b"startxref").is_some() {
        return None;
    }
    let xref = parse_uint(b, skip_ws(b, sx + 9))?.0;
    if xref >= sx || !b[xref..].starts_with(b"xref") {
        return None;
    }
    // The table: subsections of "first count", then 20-byte entries.
    let mut entries = Vec::new(); // (byte position of the entry, object offset)
    let mut at = skip_ws(b, xref + 4);
    while !b[at..].starts_with(b"trailer") {
        let (_, next) = parse_uint(b, at)?;
        let (count, next) = parse_uint(b, skip_ws(b, next))?;
        at = skip_ws(b, next);
        for _ in 0..count {
            let entry = b.get(at..at + 20)?;
            if entry[17] == b'n' {
                let offset = std::str::from_utf8(&entry[..10]).ok()?.parse::<usize>().ok()?;
                entries.push((at, offset));
            } else if entry[17] != b'f' {
                return None;
            }
            at += 20;
        }
        at = skip_ws(b, at);
    }
    let table_end = at;
    let trailer = &b[table_end..sx];
    if find(trailer, b"/Prev").is_some() || find(trailer, b"/XRefStm").is_some() || find(trailer, b"/Encrypt").is_some() {
        return None;
    }
    let info = find(trailer, b"/Info").and_then(|i| parse_uint(trailer, skip_ws(trailer, i + 5))).map(|(n, _)| n);
    // The objects to rewrite: (start, end, new bytes), in file order.
    let info_pairs: Pairs = ["/Creator", "/Producer"]
        .iter()
        .flat_map(|key| ["", " "].map(|sep| pairs(&ENGINE_NAMES, |e| format!("{key}{sep}({e})"))))
        .flatten()
        .collect();
    let mut edits: Vec<(usize, usize, Vec<u8>)> = Vec::new();
    for &(_, offset) in &entries {
        let start = offset;
        let (num, _) = parse_uint(b, start)?;
        let end = start + find(b.get(start..xref)?, b"endobj")?;
        let obj = &b[start..end];
        let stream = find(obj, b"stream");
        let dict = &obj[..stream.unwrap_or(obj.len())];
        let new = if Some(num) == info && stream.is_none() {
            replace_all(obj, &info_pairs)
        } else if stream.is_some() && find(dict, b"/Metadata").is_some() && find(dict, b"/XML").is_some() && find(dict, b"/Filter").is_none() {
            metadata_stream(obj)
        } else {
            None
        };
        if let Some(new) = new {
            edits.push((start, end, new));
        }
    }
    if edits.is_empty() {
        return None;
    }
    edits.sort_by_key(|e| e.0);
    let moved = |offset: usize| -> usize {
        let delta: isize = edits.iter().filter(|e| e.1 <= offset).map(|e| e.2.len() as isize - (e.1 - e.0) as isize).sum();
        (offset as isize + delta) as usize
    };
    let mut out = Vec::with_capacity(b.len() + 64);
    let mut from = 0;
    for (start, end, new) in &edits {
        out.extend_from_slice(&b[from..*start]);
        out.extend_from_slice(new);
        from = *end;
    }
    out.extend_from_slice(&b[from..xref]);
    let table_at = out.len();
    out.extend_from_slice(&b[xref..table_end]);
    for &(pos, offset) in &entries {
        let digits = format!("{:010}", moved(offset));
        if digits.len() != 10 {
            return None;
        }
        let at = table_at + pos - xref;
        out[at..at + 10].copy_from_slice(digits.as_bytes());
    }
    out.extend_from_slice(trailer);
    out.extend_from_slice(format!("startxref\n{table_at}\n%%EOF\n").as_bytes());
    Some(out)
}

/// An XMP metadata stream object with the engine's name replaced in its XML and its direct
/// `/Length` changed to match.
fn metadata_stream(obj: &[u8]) -> Option<Vec<u8>> {
    let s = find(obj, b"stream")?;
    let data_start = s + 6 + if obj[s + 6..].starts_with(b"\r\n") { 2 } else { 1 };
    let data_end = data_start + find(&obj[data_start..], b"endstream")?;
    let dict = &obj[..s];
    let l = find(dict, b"/Length")?;
    let (length, after) = parse_uint(dict, skip_ws(dict, l + 7))?;
    // An indirect length ("/Length 12 0 R") is not changed here.
    let rest = &dict[after..];
    let next = skip_ws(rest, 0);
    if rest[next..].first().is_some_and(u8::is_ascii_digit) {
        return None;
    }
    if data_start + length > data_end {
        return None;
    }
    let data = &obj[data_start..data_start + length];
    let tags: Pairs = ["xmp:CreatorTool", "pdf:Producer"].iter().flat_map(|t| pairs(&ENGINE_NAMES, |e| format!("<{t}>{e}</{t}>"))).collect();
    let new_data = replace_all(data, &tags)?;
    let mut out = Vec::with_capacity(obj.len() + 16);
    out.extend_from_slice(&dict[..l]);
    out.extend_from_slice(format!("/Length {}", new_data.len()).as_bytes());
    out.extend_from_slice(&dict[after..]);
    out.extend_from_slice(&obj[s..data_start]);
    out.extend_from_slice(&new_data);
    out.extend_from_slice(&obj[data_start + length..]);
    Some(out)
}

fn skip_ws(b: &[u8], mut at: usize) -> usize {
    while b.get(at).is_some_and(|c| matches!(c, b' ' | b'\t' | b'\r' | b'\n' | b'\x0c' | b'\0')) {
        at += 1;
    }
    at
}

/// The unsigned number at `at` and the position after it.
fn parse_uint(b: &[u8], at: usize) -> Option<(usize, usize)> {
    let digits = b.get(at..)?.iter().take_while(|c| c.is_ascii_digit()).count();
    if digits == 0 || digits > 12 {
        return None;
    }
    Some((std::str::from_utf8(&b[at..at + digits]).ok()?.parse().ok()?, at + digits))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn package(entries: &[(&str, &[u8], zip::CompressionMethod)]) -> Vec<u8> {
        let mut w = zip::ZipWriter::new(Cursor::new(Vec::new()));
        for (name, data, method) in entries {
            w.start_file(*name, zip::write::SimpleFileOptions::default().compression_method(*method)).unwrap();
            w.write_all(data).unwrap();
        }
        w.finish().unwrap().into_inner()
    }

    fn entries(bytes: &[u8]) -> Vec<(String, Vec<u8>, zip::CompressionMethod)> {
        let mut z = zip::ZipArchive::new(Cursor::new(bytes)).unwrap();
        (0..z.len())
            .map(|i| {
                let mut f = z.by_index(i).unwrap();
                let mut v = Vec::new();
                f.read_to_end(&mut v).unwrap();
                (f.name().to_string(), v, f.compression())
            })
            .collect()
    }

    #[test]
    fn package_metadata_names_the_app_and_nothing_else_changes() {
        use zip::CompressionMethod::{Deflated, Stored};
        let app = b"<Properties><Application>WordCraft</Application><AppVersion>1.0</AppVersion></Properties>";
        let theme = b"<a:theme name=\"Craft\"><a:clrScheme name=\"Craft\"/><a:font typeface=\"Craft\"/></a:theme>";
        let doc = b"<w:document>WordCraft wrote <Application>WordCraft</Application> here</w:document>";
        let src = package(&[
            ("mimetype", b"application/x-test", Stored),
            ("word/document.xml", doc, Deflated),
            ("docProps/app.xml", app, Deflated),
            ("word/theme/theme1.xml", theme, Stored),
        ]);
        let out = rebrand("a.docx", src.clone());
        let (before, after) = (entries(&src), entries(&out));
        assert_eq!(after.iter().map(|e| (&e.0, e.2)).collect::<Vec<_>>(), before.iter().map(|e| (&e.0, e.2)).collect::<Vec<_>>());
        assert_eq!(after[0].1, before[0].1);
        // The person's text is theirs, even when it names an engine.
        assert_eq!(after[1].1, doc);
        assert_eq!(after[2].1, b"<Properties><Application>BadoOffice</Application><AppVersion>1.0</AppVersion></Properties>");
        assert_eq!(after[3].1, b"<a:theme name=\"BadoOffice\"><a:clrScheme name=\"BadoOffice\"/><a:font typeface=\"Craft\"/></a:theme>");
        // Unchanged entries are copied with their compressed bytes.
        let raw = |bytes: &[u8], i| {
            let mut z = zip::ZipArchive::new(Cursor::new(bytes.to_vec())).unwrap();
            let mut f = z.by_index_raw(i).unwrap();
            let mut v = Vec::new();
            f.read_to_end(&mut v).unwrap();
            v
        };
        assert_eq!(raw(&out, 1), raw(&src, 1));
    }

    #[test]
    fn odf_generator_names_the_app() {
        let meta = b"<office:meta><meta:generator>WordCraft</meta:generator></office:meta>";
        let src = package(&[
            ("mimetype", b"application/vnd.oasis.opendocument.text", zip::CompressionMethod::Stored),
            ("meta.xml", meta, zip::CompressionMethod::Deflated),
        ]);
        let out = entries(&rebrand("a.odt", src));
        assert_eq!(out[0].0, "mimetype");
        assert_eq!(out[1].1, b"<office:meta><meta:generator>BadoOffice</meta:generator></office:meta>");
    }

    #[test]
    fn unexpected_bytes_are_kept_as_they_are() {
        for bytes in [&b""[..], b"PK\x03\x04 not a zip", b"%PDF-1.7 WordCraft no xref", b"plain WordCraft text", b"{\\rtf1 nothing}"] {
            assert_eq!(rebrand("a.docx", bytes.to_vec()), bytes);
        }
        // A package with nothing to rename is returned as it was, byte for byte.
        let src = package(&[("docProps/app.xml", b"<Application>Microsoft Office Word</Application>", zip::CompressionMethod::Deflated)]);
        assert_eq!(rebrand("a.docx", src.clone()), src);
        // Text formats are matched by their header only.
        assert_eq!(rebrand("a.txt", b"<meta name=\"generator\" content=\"WordCraft\">".to_vec()), b"<meta name=\"generator\" content=\"WordCraft\">");
    }

    #[test]
    fn rtf_and_html_generators_name_the_app() {
        let rtf = rebrand("a.rtf", b"{\\rtf1\\ansi{\\*\\generator WordCraft;}{\\stylesheet}}".to_vec());
        assert_eq!(rtf, b"{\\rtf1\\ansi{\\*\\generator BadoOffice;}{\\stylesheet}}");
        let html = rebrand("a.html", b"<html><head><meta name=\"generator\" content=\"WordCraft\"></head></html>".to_vec());
        assert_eq!(html, b"<html><head><meta name=\"generator\" content=\"BadoOffice\"></head></html>");
    }

    /// A PDF as the engines' writer lays one out: classic table, Info and XMP objects.
    fn pdf() -> Vec<u8> {
        let xmp = "<x:xmpmeta><xmp:CreatorTool>WordCraft</xmp:CreatorTool><pdf:Producer>WordCraft</pdf:Producer></x:xmpmeta>";
        let objects = [
            "<</Type/Pages/Count 0/Kids[]>>".to_string(),
            "<</Creator(WordCraft)/Producer(WordCraft)/Title(WordCraft notes)>>".to_string(),
            format!("<</Length {}/Type/Metadata/Subtype/XML>>\nstream\n{xmp}\nendstream", xmp.len()),
            "<</Type/Catalog/Pages 1 0 R/Metadata 3 0 R>>".to_string(),
        ];
        let mut out = b"%PDF-1.7\n".to_vec();
        let mut offsets = Vec::new();
        for (i, o) in objects.iter().enumerate() {
            offsets.push(out.len());
            out.extend_from_slice(format!("{} 0 obj\n{o}\nendobj\n", i + 1).as_bytes());
        }
        let xref = out.len();
        out.extend_from_slice(format!("xref\n0 {}\n0000000000 65535 f \n", objects.len() + 1).as_bytes());
        for o in offsets {
            out.extend_from_slice(format!("{o:010} 00000 n \n").as_bytes());
        }
        out.extend_from_slice(format!("trailer\n<</Size 5/Root 4 0 R/Info 2 0 R>>\nstartxref\n{xref}\n%%EOF\n").as_bytes());
        out
    }

    #[test]
    fn pdf_information_and_xmp_name_the_app_with_offsets_fixed() {
        let out = rebrand("a.pdf", pdf());
        let text = String::from_utf8(out.clone()).unwrap();
        assert!(text.contains("<</Creator(BadoOffice)/Producer(BadoOffice)/Title(WordCraft notes)>>"), "{text}");
        assert!(text.contains("<xmp:CreatorTool>BadoOffice</xmp:CreatorTool><pdf:Producer>BadoOffice</pdf:Producer>"));
        // Every table offset points at its object, the stream length is its data's, and
        // startxref at the table.
        let xref: usize = text.rsplit("startxref\n").next().unwrap().lines().next().unwrap().parse().unwrap();
        assert!(text[xref..].starts_with("xref"));
        for (i, line) in text[xref..].lines().skip(3).take(4).enumerate() {
            let at: usize = line[..10].parse().unwrap();
            assert!(text[at..].starts_with(&format!("{} 0 obj", i + 1)), "object {}", i + 1);
        }
        let s = text.find("stream\n").unwrap() + 7;
        let len: usize = text[text.find("/Length ").unwrap() + 8..].split('/').next().unwrap().parse().unwrap();
        assert_eq!(&text[s + len..s + len + 1], "\n");
        assert!(text[s..s + len].ends_with("</x:xmpmeta>"));
    }

    #[test]
    fn updated_pdfs_are_kept_as_they_are() {
        let mut two = pdf();
        two.extend_from_slice(b"xref\n0 1\n0000000000 65535 f \ntrailer\n<</Size 5/Prev 9>>\nstartxref\n9\n%%EOF\n");
        assert_eq!(rebrand("a.pdf", two.clone()), two);
    }
}
