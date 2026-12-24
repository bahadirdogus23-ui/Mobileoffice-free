//! UDF written back: edits, formatting, tables, pictures and the page setup survive a write and a
//! read, a second write gives the same file, and the original's other parts are kept.

use std::io::Read as _;

use super::*;
use crate::tests::sample_udf;
use wordcraft_doc::{Block, Document};

/// What the person sees of a document: each paragraph's text (tables cell by cell), its
/// resolved paragraph formatting, and the resolved formatting of each character.
pub(crate) fn summary(doc: &Document) -> Vec<String> {
    fn blocks(doc: &Document, bl: &[std::sync::Arc<Block>], out: &mut Vec<String>) {
        for b in bl {
            match &**b {
                Block::Para(p) => {
                    let rp = doc.styles.resolve_para(&p.props);
                    let mut line = format!(
                        "¶ {:?} {:.1} {:.1} {:.1} {:.1} {:.1} {:?} pb={} |",
                        rp.align,
                        rp.indent_left,
                        rp.indent_right,
                        rp.indent_first,
                        rp.space_before,
                        rp.space_after,
                        rp.line_spacing,
                        rp.page_break_before
                    );
                    // The list (its UDF name and level) and the tab stops.
                    if let Some(n) = rp.numbering.filter(|n| n.num != 0) {
                        let name = doc.numbering.abstract_of(n.num).and_then(|a| a.name.clone()).unwrap_or_default();
                        let _ = std::fmt::Write::write_fmt(&mut line, format_args!(" list {name} {}", n.level));
                    }
                    for t in &rp.tabs {
                        let _ = std::fmt::Write::write_fmt(&mut line, format_args!(" tab {:.1} {:?} {:?}", t.pos, t.align, t.leader));
                    }
                    for (r, c) in p.run_ranges() {
                        let rc = doc.styles.resolve_char(p.props.style.as_deref(), c);
                        let _ = std::fmt::Write::write_fmt(
                            &mut line,
                            format_args!(
                                " [{:?} {} {} b={} i={} u={:?} s={} v={:?} {:?} {:?}]",
                                p.text[r].replace('\u{FFFC}', "<obj>"),
                                rc.font,
                                rc.size,
                                rc.bold,
                                rc.italic,
                                rc.underline,
                                rc.strike,
                                rc.vert_align,
                                rc.color,
                                rc.shading
                            ),
                        );
                    }
                    for o in &p.objects {
                        if let wordcraft_doc::InlineObject::Image { media, w, h, .. } = o {
                            let _ = std::fmt::Write::write_fmt(&mut line, format_args!(" img {} {w:.1}×{h:.1}", doc.media[media].len()));
                        }
                    }
                    out.push(line);
                }
                Block::Table(t) => {
                    // Column widths as per cent of the table: whole points cannot give back every proportion.
                    let total: f32 = t.grid.iter().sum();
                    out.push(format!(
                        "table {} cols {:?} {:?}",
                        t.rows.len(),
                        t.grid.iter().map(|w| (w / total * 100.0).round()).collect::<Vec<_>>(),
                        t.props.caption
                    ));
                    for row in &t.rows {
                        for cell in &row.cells {
                            out.push(format!("cell span {}", cell.span()));
                            blocks(doc, &cell.blocks, out);
                        }
                    }
                }
            }
        }
    }
    let mut out = Vec::new();
    blocks(doc, &doc.body, &mut out);
    let s = &doc.last_section;
    out.push(format!(
        "page {:.0}×{:.0} {} {:.1} {:.1} {:.1} {:.1}",
        s.page_w, s.page_h, s.landscape, s.margin_left, s.margin_right, s.margin_top, s.margin_bottom
    ));
    out
}

pub(crate) fn entry(bytes: &[u8], name: &str) -> Vec<u8> {
    let mut z = zip::ZipArchive::new(std::io::Cursor::new(bytes)).unwrap();
    let mut out = Vec::new();
    z.by_name(name).unwrap().read_to_end(&mut out).unwrap();
    out
}

pub(crate) fn names(bytes: &[u8]) -> Vec<String> {
    let mut z = zip::ZipArchive::new(std::io::Cursor::new(bytes)).unwrap();
    (0..z.len()).map(|i| z.by_index_raw(i).unwrap().name().to_string()).collect()
}

/// `content.xml` is well-formed XML (every element closed, names matching).
pub(crate) fn assert_valid_xml(bytes: &[u8]) {
    let xml = std::str::from_utf8(bytes).expect("UTF-8");
    let mut r = quick_xml::Reader::from_str(xml);
    let mut depth = 0i32;
    loop {
        match r.read_event() {
            Ok(quick_xml::events::Event::Start(_)) => depth += 1,
            Ok(quick_xml::events::Event::End(_)) => depth -= 1,
            Ok(quick_xml::events::Event::Eof) => break,
            Ok(_) => {}
            Err(e) => panic!("{e}: {xml}"),
        }
    }
    assert_eq!(depth, 0, "{xml}");
}

/// A UDF whose `content.xml` is `xml`, with a second entry after it.
fn udf_file(xml: &str) -> Vec<u8> {
    let mut out = std::io::Cursor::new(Vec::new());
    let mut z = zip::ZipWriter::new(&mut out);
    let opts = zip::write::SimpleFileOptions::default();
    z.start_file("content.xml", opts).unwrap();
    std::io::Write::write_all(&mut z, xml.as_bytes()).unwrap();
    z.start_file("documentproperties.xml", opts).unwrap();
    std::io::Write::write_all(&mut z, b"<properties><property key=\"x\">y</property></properties>").unwrap();
    z.finish().unwrap();
    out.into_inner()
}

/// Writes `doc` as UDF, reads that back, and checks the person sees the same, the file is
/// valid, and writing the read document again gives the same file. Returns the written file.
pub(crate) fn round_trip(doc: &WordDoc) -> Vec<u8> {
    let first = doc.export("karar.udf").unwrap();
    assert_valid_xml(&entry(&first, "content.xml"));
    let again = WordDoc::open("karar.udf", &first, None).unwrap();
    assert_eq!(summary(again.doc()), summary(doc.doc()), "{}", String::from_utf8_lossy(&entry(&first, "content.xml")));
    let second = again.export("karar.udf").unwrap();
    assert_eq!(
        String::from_utf8_lossy(&entry(&second, "content.xml")),
        String::from_utf8_lossy(&entry(&first, "content.xml")),
        "a second write is the same"
    );
    assert_eq!(second, first, "the same file, byte for byte");
    first
}

#[test]
fn typed_turkish_text_and_bold_survive_a_write_and_a_read() {
    let original = sample_udf(false);
    let mut doc = WordDoc::open("karar.udf", &original, None).unwrap();
    assert!(doc.losses().is_empty(), "{:?}", doc.losses());
    assert!(doc.save_losses("karar.udf").is_empty(), "{:?}", doc.save_losses("karar.udf"));
    // Unchanged, the document writes and reads back the same.
    round_trip(&doc);
    // Typed at the start, then made bold.
    doc.execute("caret.docStart", "").unwrap();
    doc.execute("text.insert", r#"{"text": "İşçi ğüşıöç "}"#).unwrap();
    let hit = doc.find("İşçi ğüşıöç")[0].clone();
    doc.tap(hit.page, hit.x + 0.5, hit.y + hit.h / 2.0, false).unwrap();
    doc.tap(hit.page, hit.x + hit.w - 0.5, hit.y + hit.h / 2.0, true).unwrap();
    assert_eq!(doc.selected_text(), "İşçi ğüşıöç");
    let before: serde_json::Value = serde_json::from_str(&doc.execute("format.state", "").unwrap()).unwrap();
    doc.execute("format.bold", "").unwrap();
    let after: serde_json::Value = serde_json::from_str(&doc.execute("format.state", "").unwrap()).unwrap();
    assert_ne!(before["bold"], after["bold"], "bold toggled");
    let saved = round_trip(&doc);
    // The same entries in the same order; the text and the run as UYAP reads them.
    assert_eq!(names(&saved), names(&original));
    assert_eq!(entry(&saved, "documentproperties.xml"), entry(&original, "documentproperties.xml"));
    let xml = String::from_utf8(entry(&saved, "content.xml")).unwrap();
    assert!(xml.starts_with("<?xml version=\"1.0\" encoding=\"UTF-8\" ?>"), "{xml}");
    assert!(xml.contains("<![CDATA[İşçi ğüşıöç T.C.\n"), "{xml}");
    let bold_now = after["bold"] == true;
    let run = format!("startOffset=\"0\" length=\"{}\"", "İşçi ğüşıöç".encode_utf16().count());
    let at = xml.find(&run).unwrap_or_else(|| panic!("{run} in {xml}"));
    let element = &xml[xml[..at].rfind('<').unwrap()..at];
    assert_eq!(element.contains("bold=\"true\""), bold_now, "{element}");
    let reread = WordDoc::open("karar.udf", &saved, None).unwrap();
    assert!(reread.page_texts().join("\n").contains("İşçi ğüşıöç T.C."));
    assert!(!reread.find("isci gusioc").is_empty());
}

#[test]
fn offsets_count_utf16_units() {
    // "😀" is two UTF-16 units: the bold run starts at 3, not at 2 (characters) or 5 (bytes).
    let xml = "<?xml version=\"1.0\" encoding=\"UTF-8\" ?><template format_id=\"1.8\"><content><![CDATA[😀 Kalın yazı\n]]></content><properties><pageFormat mediaSizeName=\"1\" leftMargin=\"42.5\" rightMargin=\"42.5\" topMargin=\"42.5\" bottomMargin=\"42.5\" paperOrientation=\"1\"/></properties><elements resolver=\"hvl-default\"><paragraph><content startOffset=\"0\" length=\"3\"/><content startOffset=\"3\" length=\"5\" bold=\"true\"/><content startOffset=\"8\" length=\"6\"/></paragraph></elements><styles><style name=\"hvl-default\" family=\"Times New Roman\" size=\"12\"/></styles></template>";
    let doc = WordDoc::open("a.udf", &udf_file(xml), None).unwrap();
    let p = doc.doc().body[0].as_para().unwrap().clone();
    let bold: String = p.run_ranges().filter(|(_, c)| c.bold == Some(true)).map(|(r, _)| p.text[r].to_string()).collect();
    assert_eq!(bold, "Kalın");
    let saved = round_trip(&doc);
    let out = String::from_utf8(entry(&saved, "content.xml")).unwrap();
    assert!(out.contains("bold=\"true\" startOffset=\"3\" length=\"5\""), "{out}");
}

#[test]
fn paragraph_and_character_formatting_tables_pictures_and_the_page() {
    const PNG: &str = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==";
    let text = "Başlık\nGirinti ve aralık\tsekme\nRenkli üst simge\n \nA1\nB1 uzun\nSon\nÜst bilgi\n";
    let at = |s: &str| {
        let units: Vec<u16> = text.encode_utf16().collect();
        let n: Vec<u16> = s.encode_utf16().collect();
        units.windows(n.len()).position(|w| w == n.as_slice()).unwrap()
    };
    let xml = format!(
        r#"<?xml version="1.0" encoding="UTF-8" ?>
<template format_id="1.8" description="örnek">
<content><![CDATA[{text}]]></content>
<properties><pageFormat mediaSizeName="1" leftMargin="70.9" rightMargin="42.5" topMargin="56.7" bottomMargin="28.35" paperOrientation="2" headerFOffset="20" footerFOffset="20"/><bgImage enabled="false"/></properties>
<elements resolver="hvl-default">
<header><paragraph><content startOffset="{hdr}" length="10" italic="true"/></paragraph></header>
<paragraph Alignment="1" size="16" family="Arial"><content startOffset="0" length="7" bold="true" underline="true"/></paragraph>
<paragraph Alignment="3" LeftIndent="20" RightIndent="10" FirstLineIndent="15" SpaceAbove="6" SpaceBelow="12" LineSpacing="0.5"><content startOffset="{g}" length="17" strikethrough="true"/><tab startOffset="{t}" length="1"/><content startOffset="{s}" length="6" background="-256"/></paragraph>
<page-break/>
<paragraph Alignment="2"><content startOffset="{r}" length="7" foreground="-65536"/><content startOffset="{u}" length="10" superscript="true"/></paragraph>
<paragraph><image imageData="{PNG}" width="40" height="20" startOffset="{img}" length="1"/><content startOffset="{img2}" length="1"/></paragraph>
<table columnCount="2" columnSpans="100,300" border="borderNone"><row rowName="row1" rowType="dataRow"><cell><paragraph><content startOffset="{a1}" length="3"/></paragraph></cell><cell><paragraph><content startOffset="{b1}" length="8" italic="true"/></paragraph></cell></row><row><cell colspan="2"><paragraph><content startOffset="{son}" length="4" size="10"/></paragraph></cell></row></table>
</elements>
<styles><style name="default" description="Geçerli" family="Dialog" size="12"/><style name="hvl-default" family="Times New Roman" size="12" description="Gövde"/></styles>
</template>"#,
        hdr = at("Üst bilgi"),
        g = at("Girinti"),
        t = at("\tsekme"),
        s = at("sekme"),
        r = at("Renkli"),
        u = at("üst simge"),
        img = at(" \n"),
        img2 = at(" \n") + 1,
        a1 = at("A1"),
        b1 = at("B1"),
        son = at("Son"),
    );
    let original = udf_file(&xml);
    let doc = WordDoc::open("karar.udf", &original, None).unwrap();
    assert!(doc.losses().is_empty(), "{:?}", doc.losses());
    let s = summary(doc.doc());
    let all = s.join("\n");
    // What was read: each property where it belongs.
    assert!(s[0].starts_with("¶ Center") && s[0].contains("\"Başlık\" Arial 16 b=true i=false u=Single"), "{all}");
    assert!(
        s[1].starts_with("¶ Justify 20.0 10.0 15.0 6.0 12.0 Multiple(1.5)") && s[1].contains("s=true") && s[1].contains("Some(Rgb(255, 255, 0))"),
        "{all}"
    );
    assert!(s[2].starts_with("¶ Right") && s[2].contains("pb=true") && s[2].contains("Rgb(Rgb(255, 0, 0))") && s[2].contains("Superscript"), "{all}");
    assert!(s[3].contains("img") && s[3].contains("40.0×20.0"), "{all}");
    assert!(all.contains("table 2 cols") && all.contains("cell span 2") && all.contains("\"Son\" Times New Roman 10"), "{all}");
    assert!(s.last().unwrap().starts_with("page 842×595 true 70.9 42.5 56.7 28.4"), "{all}");
    assert!(!all.contains("Üst bilgi"), "the page header is not body text");
    let saved = round_trip(&doc);
    assert_eq!(names(&saved), names(&original));
    let out = String::from_utf8(entry(&saved, "content.xml")).unwrap();
    // Kept as the file had them: the template's attributes, the other properties, the styles,
    // and the page header with its text (moved after the body's).
    assert!(out.contains("<template format_id=\"1.8\" description=\"örnek\" >"), "{out}");
    assert!(out.contains("<bgImage enabled=\"false\" />"), "{out}");
    assert!(out.contains("<style name=\"hvl-default\" family=\"Times New Roman\" size=\"12\" description=\"Gövde\" />"), "{out}");
    assert!(out.contains("paperOrientation=\"2\""), "{out}");
    assert!(out.contains("border=\"borderNone\"") && out.contains("columnSpans=\"") && out.contains("<cell colspan=\"2\" >"), "{out}");
    assert!(out.contains("<page-break><content startOffset="), "{out}");
    assert!(out.contains(&format!("imageData=\"{PNG}\"")), "{out}");
    let units: Vec<u16> = out.split("<![CDATA[").nth(1).unwrap().split("]]>").next().unwrap().encode_utf16().collect();
    let header = out.split("<header>").nth(1).unwrap();
    let off: usize = header.split("startOffset=\"").nth(1).unwrap().split('"').next().unwrap().parse().unwrap();
    assert_eq!(String::from_utf16_lossy(&units[off..off + 10]), "Üst bilgi\n", "{out}");
    // Column proportions 1:3 kept.
    let spans: Vec<f32> = out.split("columnSpans=\"").nth(1).unwrap().split('"').next().unwrap().split(',').map(|v| v.parse().unwrap()).collect();
    assert!((spans[1] / spans[0] - 3.0).abs() < 0.05, "{spans:?}");
}

#[test]
fn a_signed_udf_loses_its_signature_and_says_so() {
    let original = sample_udf(true);
    let doc = WordDoc::open("imzali.udf", &original, None).unwrap();
    assert_eq!(doc.save_losses("imzali.udf"), vec![Loss::Signature]);
    assert!(doc.save_losses("imzali.docx").is_empty());
    let saved = doc.export("imzali.udf").unwrap();
    assert!(names(&original).contains(&"sign.sgn".to_string()));
    assert_eq!(names(&saved), names(&original).into_iter().filter(|n| n != "sign.sgn").collect::<Vec<_>>());
    assert!(!WordDoc::open("imzali.udf", &saved, None).unwrap().is_signed());
}

#[test]
fn what_udf_cannot_hold_is_listed_before_saving() {
    // A list and a link: the text is written, the numbering and the address are not.
    let md = "# Başlık\n\n- birinci madde\n- ikinci madde\n\n[bağlantı](https://example.org)\n";
    let doc = WordDoc::open("a.md", md.as_bytes(), None).unwrap();
    assert_eq!(doc.save_losses("a.udf"), vec![Loss::Formatting]);
    let saved = doc.export("a.udf").unwrap();
    assert_eq!(names(&saved), vec!["content.xml".to_string()]);
    assert_valid_xml(&entry(&saved, "content.xml"));
    let back = WordDoc::open("a.udf", &saved, None).unwrap();
    let text = back.page_texts().join("\n");
    for s in ["Başlık", "birinci madde", "ikinci madde", "bağlantı"] {
        assert!(text.contains(s), "{s} in {text}");
    }
    // Read back, it holds nothing a UDF cannot, and writes the same again.
    assert!(back.save_losses("a.udf").is_empty(), "{:?}", back.save_losses("a.udf"));
    round_trip(&back);
    // A plain document from text has nothing to lose.
    let page = TextPage { width_pt: 595.3, height_pt: 841.9, landscape: false, margin_pt: 56.7, font: "Times New Roman".into(), size_pt: 12.0 };
    let plain = WordDoc::from_text("Sayın Mahkeme,\n\tDilekçemdir.\n".as_bytes(), &page);
    assert!(plain.save_losses("dilekce.udf").is_empty(), "{:?}", plain.save_losses("dilekce.udf"));
    round_trip(&plain);
}

#[test]
fn attributes_the_reader_does_not_know_block_saving_over_the_file() {
    let xml = "<template format_id=\"1.8\"><content><![CDATA[Madde\n]]></content><elements resolver=\"hvl-default\"><paragraph Bulleted=\"true\" TabSet=\"x\"><content startOffset=\"0\" length=\"6\"/></paragraph><mystery/></elements></template>";
    let doc = WordDoc::open("a.udf", &udf_file(xml), None).unwrap();
    assert_eq!(doc.losses(), &[Loss::Formatting, Loss::Other]);
    assert!(doc.opened_incomplete());
    // Saving as UDF anyway (to a new file) says the same.
    assert_eq!(doc.save_losses("b.udf"), vec![Loss::Formatting, Loss::Other]);
    let bad_picture =
        "<template><content><![CDATA[ \n]]></content><elements><paragraph><image imageData=\"bm90IGFuIGltYWdl\"/></paragraph></elements></template>";
    assert_eq!(WordDoc::open("a.udf", &udf_file(bad_picture), None).unwrap().losses(), &[Loss::Pictures]);
}

#[test]
fn a_recovered_document_keeps_the_udf_it_came_from() {
    let original = sample_udf(true);
    let opened = WordDoc::open("karar.udf", &original, None).unwrap();
    let recovered_bytes = opened.export("recovery.docx").unwrap();
    let mut recovered = WordDoc::open("recovery.docx", &recovered_bytes, None).unwrap();
    recovered.adopt_original(&opened);
    assert!(recovered.is_signed());
    assert_eq!(recovered.save_losses("karar.udf"), vec![Loss::Signature]);
    let saved = recovered.export("karar.udf").unwrap();
    assert_eq!(names(&saved), vec!["content.xml".to_string(), "documentproperties.xml".to_string()]);
}

#[test]
fn line_and_page_breaks_become_paragraphs_and_cdata_ends_are_split() {
    let mut d = Document::new();
    d.last_section = wordcraft_doc::SectionProps { page_w: 595.3, page_h: 841.9, ..Default::default() };
    let mut p = wordcraft_doc::Paragraph::with_text("Birinci satır\nikinci satır\u{000C}Yeni sayfa ]]> son", Default::default());
    p.props.indent_first = Some(18.0);
    d.body = vec![wordcraft_doc::para_block(p)];
    let doc = WordDoc::from_document(d);
    let saved = doc.export("a.udf").unwrap();
    let xml = String::from_utf8(entry(&saved, "content.xml")).unwrap();
    assert_valid_xml(xml.as_bytes());
    assert!(xml.contains("<![CDATA[Birinci satır\nikinci satır\nYeni sayfa ]]]]><![CDATA[> son\n]]>"), "{xml}");
    let back = WordDoc::open("a.udf", &saved, None).unwrap();
    let s = summary(back.doc());
    // Three paragraphs; only the first has the first-line indent; the third starts a page.
    assert!(s[0].contains("0.0 0.0 18.0") && s[0].contains("\"Birinci satır\""), "{s:?}");
    assert!(s[1].contains("0.0 0.0 0.0") && s[1].contains("\"ikinci satır\"") && s[1].contains("pb=false"), "{s:?}");
    assert!(s[2].contains("pb=true") && s[2].contains("\"Yeni sayfa ]]> son\""), "{s:?}");
    round_trip(&back);
}

#[test]
fn damaged_udf_files_that_open_also_save_and_open_again() {
    use mo_fuzz::{Rng, mutate};
    let seed = String::from_utf8(entry(&sample_udf(false), "content.xml")).unwrap();
    let dict: Vec<&[u8]> = vec![
        b"<paragraph>",
        b"</paragraph>",
        b"<table>",
        b"<row>",
        b"<cell>",
        b"startOffset=\"",
        b"length=\"999\"",
        b"]]>",
        b"<![CDATA[",
        b"\xF0\x9F\x98\x80",
        b"colspan=\"9\"",
        b"<page-break/>",
        b"<header>",
    ];
    let mut rng = Rng::new(7);
    for _ in 0..300 {
        let xml = mutate(&mut rng, seed.as_bytes(), &dict);
        let file = udf_file(&String::from_utf8_lossy(&xml));
        let Ok(doc) = WordDoc::open("a.udf", &file, None) else { continue };
        let saved = doc.export("a.udf").expect("an opened UDF saves");
        assert_valid_xml(&entry(&saved, "content.xml"));
        let again = WordDoc::open("a.udf", &saved, None).expect("a saved UDF opens");
        assert_eq!(again.page_texts().concat().replace(['\n', ' '], ""), doc.page_texts().concat().replace(['\n', ' '], ""));
    }
}

/// What UYAP's editor is known to do with a file, each case as its files have it.
#[test]
fn a_udf_is_written_the_way_uyaps_editor_takes_it() {
    let text = "KONU\tuzun değer\nBoşluksuz\nStilli\n";
    let file = |elements: &str, body: &str| {
        udf_file(&format!(
            "<template format_id=\"1.8\"><content><![CDATA[{text}]]></content><properties><pageFormat mediaSizeName=\"1\" leftMargin=\"56.7\" rightMargin=\"56.7\" topMargin=\"56.7\" bottomMargin=\"56.7\" paperOrientation=\"0\"/></properties><{elements}>{body}</elements><styles><style name=\"hvl-default\" family=\"Times New Roman\" size=\"12\" bold=\"true\" SpaceAbove=\"2.0\" SpaceBelow=\"2.0\"/><style name=\"edf_1\" family=\"Arial\" size=\"9\" italic=\"true\"/></styles></template>"
        ))
    };
    let body = "<paragraph LeftIndent=\"0.0\" Hanging=\"130.4\" TabSet=\"130.4:0:0\"><content startOffset=\"0\" length=\"16\" size=\"10.5\"/></paragraph><paragraph SpaceAbove=\"0.0\" SpaceBelow=\"0.0\"><content startOffset=\"16\" length=\"10\" bold=\"false\"/></paragraph><paragraph><content startOffset=\"26\" length=\"7\" resolver=\"edf_1\"/></paragraph>";
    let doc = WordDoc::open("a.udf", &file("elements", body), None).unwrap();
    assert!(doc.losses().is_empty(), "{:?}", doc.losses());
    // A size the editor would show as 12 is rounded, and said so.
    assert_eq!(doc.save_losses("a.udf"), vec![Loss::Formatting]);
    let s = summary(doc.doc());
    // The hanging indent, the style's spacing and boldness, a run's own style, the page on its side.
    assert!(s[0].starts_with("¶ Left 130.4 0.0 -130.4 2.0 2.0"), "{s:?}");
    assert!(s[1].starts_with("¶ Left 0.0 0.0 0.0 0.0 0.0") && s[1].contains("b=false"), "{s:?}");
    assert!(s[2].contains("\"Stilli\" Arial 9 b=true i=true"), "{s:?}");
    assert!(s.last().unwrap().starts_with("page 842×595 true"), "{s:?}");
    let saved = doc.export("a.udf").unwrap();
    let out = String::from_utf8(entry(&saved, "content.xml")).unwrap();
    assert!(out.contains("<elements >"), "no style named where the file names none: {out}");
    assert!(out.contains("LeftIndent=\"0.0\"") || !out.contains("LeftIndent"), "{out}");
    assert!(out.contains("Hanging=\"130.4\"") && !out.contains("FirstLineIndent"), "{out}");
    assert!(out.contains("TabSet=\"130.4:0:0\"") && !out.contains("10.5"), "{out}");
    assert!(out.contains("SpaceAbove=\"0.0\" SpaceBelow=\"0.0\"") && out.contains("bold=\"false\""), "{out}");
    assert!(out.contains("paperOrientation=\"0\""), "{out}");
    // Read again it looks the same, but for the rounded size.
    let again = summary(WordDoc::open("a.udf", &saved, None).unwrap().doc());
    assert_eq!(again[1..], s[1..]);
    assert!(again[0].starts_with("¶ Left 130.4 0.0 -130.4 2.0 2.0"), "{again:?}");
}
