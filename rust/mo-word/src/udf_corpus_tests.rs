//! A corpus of synthetic UYAP UDF files, made here (no real documents), each covering part of
//! what UYAP's editor writes: character and paragraph formatting, tab stops, lists, tables,
//! pictures, page headers and footers, the page format, other ZIP entries, an e-signature, and
//! text that is hard to count (Turkish letters, emoji, `]]>`). Every file opens with nothing
//! lost, writes back to what the person saw, and keeps everything an edit did not touch.

use super::*;
use crate::udf_tests::{assert_valid_xml, entry, names, round_trip, summary};

/// A 1×1 PNG and a 1×1 GIF.
const PNG: &str = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==";
const GIF: &str = "R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7";

/// Builds a UDF's `content.xml` the way UYAP's editor lays it out: the text grows as elements
/// are made, each pointing at its own text by UTF-16 offsets.
#[derive(Default)]
struct Udf {
    text: String,
    units: usize,
}

impl Udf {
    /// An element of `tag` over `s`.
    fn run(&mut self, tag: &str, s: &str, attrs: &str) -> String {
        let start = self.units;
        let len = s.encode_utf16().count();
        self.text.push_str(s);
        self.units += len;
        format!("<{tag} {attrs} startOffset=\"{start}\" length=\"{len}\" />")
    }

    /// A paragraph of runs (`"\t"` is a tab); the last run takes the paragraph's line end.
    fn para(&mut self, attrs: &str, runs: &[(&str, &str)]) -> String {
        let mut out = format!("<paragraph {attrs} >");
        for (i, (s, a)) in runs.iter().enumerate() {
            let last = i + 1 == runs.len();
            let s = if last { format!("{s}\n") } else { s.to_string() };
            let tag = if s == "\t" { "tab" } else { "content" };
            out.push_str(&self.run(tag, &s, a));
        }
        out.push_str("</paragraph>\n");
        out
    }

    /// A paragraph holding a picture between two pieces of text.
    fn picture(&mut self, before: &str, data: &str, size: &str, after: &str) -> String {
        let mut out = String::from("<paragraph Alignment=\"1\" >");
        out.push_str(&self.run("content", before, ""));
        out.push_str(&self.run("image", " ", &format!("imageData=\"{data}\" {size}")));
        out.push_str(&self.run("content", &format!("{after}\n"), ""));
        out.push_str("</paragraph>\n");
        out
    }

    /// The file: `content.xml` around `elements`, then the other entries.
    fn file(&self, elements: &str, others: &[(&str, &[u8])]) -> Vec<u8> {
        let xml = format!(
            r#"<?xml version="1.0" encoding="UTF-8" ?>

<template format_id="1.8" >
<content><![CDATA[{}]]></content>
<properties><pageFormat mediaSizeName="1" leftMargin="70.86614227294922" rightMargin="42.51968479156494" topMargin="56.69291305541992" bottomMargin="42.51968479156494" paperOrientation="1" headerFOffset="20.0" footerFOffset="20.0" /></properties>
<elements resolver="hvl-default" >
{elements}</elements>
<styles><style name="default" description="Geçerli" family="Dialog" size="12" bold="false" italic="false" foreground="-13421773" FONT_ATTRIBUTE_KEY="javax.swing.plaf.FontUIResource[family=Dialog,name=Dialog,style=plain,size=12]" /><style name="hvl-default" family="Times New Roman" size="12" description="Gövde" /></styles>
</template>
"#,
            self.text.replace("]]>", "]]]]><![CDATA[>")
        );
        let mut out = std::io::Cursor::new(Vec::new());
        let mut z = zip::ZipWriter::new(&mut out);
        let opts = zip::write::SimpleFileOptions::default().compression_method(zip::CompressionMethod::Deflated);
        z.start_file("content.xml", opts).unwrap();
        std::io::Write::write_all(&mut z, xml.as_bytes()).unwrap();
        for (name, bytes) in others {
            z.start_file(*name, opts).unwrap();
            std::io::Write::write_all(&mut z, bytes).unwrap();
        }
        z.finish().unwrap();
        out.into_inner()
    }
}

const PROPERTIES: &[u8] = b"<?xml version=\"1.0\" encoding=\"UTF-8\"?><properties><entry key=\"olusturan\">Deneme</entry></properties>";

/// A UDF holding only `content.xml`.
fn only_content(xml: &str) -> Vec<u8> {
    let mut out = std::io::Cursor::new(Vec::new());
    let mut z = zip::ZipWriter::new(&mut out);
    z.start_file("content.xml", zip::write::SimpleFileOptions::default()).unwrap();
    std::io::Write::write_all(&mut z, xml.as_bytes()).unwrap();
    z.finish().unwrap();
    out.into_inner()
}

/// One file of the corpus: its bytes, a word to type into and a word to make bold (each in a
/// paragraph of the body, not a table), and checks on what was read.
struct Case {
    name: &'static str,
    bytes: Vec<u8>,
    insert_at: &'static str,
    bold: &'static str,
    check: fn(&[String]),
}

/// A petition: fonts, sizes, every character attribute, alignment, indents, spacing, line
/// spacing, tab stops, a page break, a page header and footer.
fn dilekce() -> Vec<u8> {
    let mut u = Udf::default();
    let mut e = String::new();
    e.push_str(&format!(
        "<header background=\"-1\" foreground=\"-16777216\" >{}</header>\n",
        u.para("Alignment=\"2\"", &[("Sayfa başlığı", "italic=\"true\"")])
    ));
    e.push_str(&u.para(
        "Alignment=\"1\" family=\"Times New Roman\" size=\"14\"",
        &[("T.C. ANKARA 3. İŞ MAHKEMESİ", "bold=\"true\" family=\"Times New Roman\" size=\"14\"")],
    ));
    e.push_str(&u.para(
        "Alignment=\"3\" LeftIndent=\"0.0\" RightIndent=\"0.0\" FirstLineIndent=\"35.4\" SpaceAbove=\"0.0\" SpaceBelow=\"6.0\" LineSpacing=\"0.5\"",
        &[
            ("Davacı ", ""),
            ("Ömer Şahin", "bold=\"true\""),
            (" ", ""),
            ("(müvekkil)", "italic=\"true\""),
            (" adına ", ""),
            ("ığüşöç İĞÜŞÖÇ", "underline=\"true\""),
            (" eski ", "strikethrough=\"true\""),
            ("m", ""),
            ("2", "superscript=\"true\""),
            (" H", ""),
            ("2", "subscript=\"true\""),
            ("O ", ""),
            ("kırmızı", "foreground=\"-65536\""),
            (" ", ""),
            ("vurgulu", "background=\"-256\""),
            (" talep ediyorum.", "family=\"Arial\" size=\"11\""),
        ],
    ));
    e.push_str(&u.para(
        "Alignment=\"0\" TabSet=\"72.0:0:0,283.5:1:1,425.2:2:0\"",
        &[("Esas No", ""), ("\t", ""), (": 2026/123", "bold=\"true\""), ("\t", ""), ("Karar", ""), ("\t", ""), ("Son", "")],
    ));
    e.push_str("<page-break />\n");
    e.push_str(
        &u.para("Alignment=\"2\" RightIndent=\"14.2\" family=\"Arial\" size=\"11\"", &[("Av. Gülşen Çağlar", "family=\"Arial\" size=\"11\"")]),
    );
    e.push_str(&format!("<footer>{}</footer>\n", u.para("Alignment=\"1\"", &[("Alt bilgi — 1", "size=\"9\"")])));
    u.file(&e, &[("documentproperties.xml", PROPERTIES)])
}

/// Lists: bulleted on two levels, two numbered lists told apart by `ListId`, and a number type
/// the app does not know, all written back as the file has them.
fn liste() -> Vec<u8> {
    let mut u = Udf::default();
    let mut e = String::new();
    e.push_str(&u.para("", &[("Talepler:", "bold=\"true\"")]));
    let b = "Bulleted=\"true\" BulletType=\"BULLET_TYPE_ELLIPSE\" ListId=\"1\" LeftIndent=\"18.0\"";
    e.push_str(&u.para(&format!("{b} ListLevel=\"1\""), &[("Birinci madde", "")]));
    e.push_str(&u.para(&format!("{b} ListLevel=\"2\""), &[("Alt madde ğış", "")]));
    e.push_str(&u.para(&format!("{b} ListLevel=\"1\""), &[("İkinci madde", "")]));
    e.push_str(&u.para("", &[("Gerekçeler:", "")]));
    let n = "Numbered=\"true\" NumberType=\"NUMBER_TYPE_NUMBER_DOT\" ListId=\"3\"";
    e.push_str(&u.para(&format!("{n} ListLevel=\"1\""), &[("Usul ", ""), ("yönünden", "italic=\"true\"")]));
    e.push_str(&u.para(&format!("{n} ListLevel=\"1\""), &[("Esas yönünden", "")]));
    e.push_str(&u.para("Numbered=\"true\" NumberType=\"NUMBER_TYPE_NUMBER_DOT\" ListId=\"7\" ListLevel=\"1\"", &[("Yeni liste", "")]));
    e.push_str(&u.para("Numbered=\"true\" NumberType=\"NUMBER_TYPE_LETTER_PARANTHESIS\" ListId=\"9\" ListLevel=\"1\"", &[("Harfli", "")]));
    e.push_str(&u.para("", &[("Sonuç ve istem", "")]));
    u.file(&e, &[("documentproperties.xml", PROPERTIES)])
}

/// Tables: a named one with column proportions, a merged cell, formatted cell text and a table
/// without borders in a cell.
fn tablo() -> Vec<u8> {
    let mut u = Udf::default();
    let mut e = String::new();
    e.push_str(&u.para("Alignment=\"1\"", &[("Masraf listesi", "bold=\"true\"")]));
    let cell = |u: &mut Udf, s: &str, a: &str| format!("<cell>{}</cell>", u.para("", &[(s, a)]));
    let mut t = String::from("<table tableName=\"Sabit\" columnCount=\"3\" columnSpans=\"100,200,300\" border=\"borderCell\" >\n");
    t.push_str("<row rowName=\"row1\" rowType=\"dataRow\" >");
    for (s, a) in [("Sıra", "bold=\"true\""), ("Kalem", "bold=\"true\""), ("Tutar", "bold=\"true\"")] {
        t.push_str(&cell(&mut u, s, a));
    }
    t.push_str("</row>\n<row rowName=\"row2\" rowType=\"dataRow\" >");
    t.push_str(&cell(&mut u, "1", ""));
    t.push_str(&cell(&mut u, "Başvuru harcı", "italic=\"true\""));
    // A cell holding a paragraph and a table without borders.
    let inner_a = cell(&mut u, "427,60 ₺", "");
    let inner_b = cell(&mut u, "ödendi", "underline=\"true\"");
    let lead = u.para("Alignment=\"2\"", &[("Ayrıntı:", "")]);
    t.push_str(&format!(
        "<cell>{lead}<table columnCount=\"2\" columnSpans=\"1,1\" border=\"borderNone\" ><row rowName=\"row1\" rowType=\"dataRow\" >{inner_a}{inner_b}</row></table>\n{}</cell>",
        u.para("", &[("", "")])
    ));
    t.push_str("</row>\n<row rowName=\"row3\" rowType=\"dataRow\" >");
    t.push_str(&format!("<cell colspan=\"2\" >{}</cell>", u.para("Alignment=\"2\"", &[("Toplam", "bold=\"true\"")])));
    t.push_str(&cell(&mut u, "427,60 ₺", "bold=\"true\""));
    t.push_str("</row>\n</table>\n");
    e.push_str(&t);
    e.push_str(&u.para("", &[("Tablodan sonra gelen paragraf", "")]));
    u.file(&e, &[("documentproperties.xml", PROPERTIES)])
}

/// Pictures (PNG and GIF) among text, with and without a size.
fn resim() -> Vec<u8> {
    let mut u = Udf::default();
    let mut e = String::new();
    e.push_str(&u.para("", &[("Olay yeri fotoğrafı:", "")]));
    e.push_str(&u.picture("Önce ", PNG, "width=\"120.0\" height=\"80.0\"", " sonra"));
    e.push_str(&u.picture("", GIF, "", ""));
    e.push_str(&u.para("", &[("Bilirkişi raporu ektedir.", "")]));
    u.file(&e, &[])
}

/// Text that is hard to count: emoji and flags (two UTF-16 units each part), a dotted capital İ,
/// a combining dot, characters XML escapes, and `]]>` which ends a CDATA section.
fn unicode() -> Vec<u8> {
    let mut u = Udf::default();
    let mut e = String::new();
    e.push_str(&u.para("", &[("😀", "bold=\"true\""), (" Gülüş 🇹🇷 bayrak", ""), (" 👍🏽", "italic=\"true\"")]));
    e.push_str(&u.para("", &[("Kod: a]]>b ve ]]]]> ", ""), ("<etiket> & \"tırnak\" 'tek'", "bold=\"true\"")]));
    e.push_str(&u.para("", &[("i\u{307}stanbul İSTANBUL ıI", ""), (" 𝐀𝐁 son", "underline=\"true\"")]));
    e.push_str(&u.para("", &[("Bitiş paragrafı", "")]));
    u.file(&e, &[("documentproperties.xml", PROPERTIES)])
}

/// An e-signed file: its signature signs the text as it was.
fn imzali() -> Vec<u8> {
    let mut u = Udf::default();
    let mut e = String::new();
    e.push_str(&u.para("Alignment=\"1\"", &[("İmzalı karar", "bold=\"true\"")]));
    e.push_str(&u.para("", &[("Bu belge elektronik imzalıdır.", "")]));
    u.file(&e, &[("documentproperties.xml", PROPERTIES), ("sign.sgn", b"\x30\x82\x01\x00 not a real signature")])
}

fn corpus() -> Vec<Case> {
    vec![
        Case {
            name: "dilekce",
            bytes: dilekce(),
            insert_at: "adına",
            bold: "Karar",
            check: |s| {
                let all = s.join("\n");
                assert!(s[0].starts_with("¶ Center") && s[0].contains("\"T.C. ANKARA 3. İŞ MAHKEMESİ\" Times New Roman 14 b=true"), "{all}");
                assert!(s[1].starts_with("¶ Justify 0.0 0.0 35.4 0.0 6.0 Multiple(1.5)"), "{all}");
                for run in [
                    "\"Ömer Şahin\" Times New Roman 12 b=true",
                    "\"(müvekkil)\" Times New Roman 12 b=false i=true",
                    "\"ığüşöç İĞÜŞÖÇ\" Times New Roman 12 b=false i=false u=Single",
                    "\" eski \" Times New Roman 12 b=false i=false u=None s=true",
                    "\"2\" Times New Roman 12 b=false i=false u=None s=false v=Superscript",
                    "v=Subscript",
                    "\"kırmızı\" Times New Roman 12 b=false i=false u=None s=false v=Baseline Rgb(Rgb(255, 0, 0))",
                    "\"vurgulu\" Times New Roman 12 b=false i=false u=None s=false v=Baseline Auto Some(Rgb(255, 255, 0))",
                    "\" talep ediyorum.\" Arial 11",
                ] {
                    assert!(s[1].contains(run), "{run} in {all}");
                }
                assert!(s[2].contains("[\"Esas No\\t\" Times") && s[2].contains("[\"\\tKarar\\tSon\" Times"), "{all}");
                assert!(s[2].contains(" tab 72.0 Left None tab 283.5 Right Dot tab 425.2 Center None"), "{all}");
                assert!(s[3].starts_with("¶ Right 0.0 14.2") && s[3].contains("pb=true") && s[3].contains("Arial 11"), "{all}");
                assert!(!all.contains("Sayfa başlığı") && !all.contains("Alt bilgi"), "headers and footers are not body text");
                assert!(s.last().unwrap().starts_with("page 595×842 false 70.9 42.5 56.7 42.5"), "{all}");
            },
        },
        Case {
            name: "liste",
            bytes: liste(),
            insert_at: "madde",
            bold: "Esas",
            check: |s| {
                let all = s.join("\n");
                assert!(s[1].contains("list udf-list:b:BULLET_TYPE_ELLIPSE:1 0") && s[1].starts_with("¶ Left 18.0"), "{all}");
                assert!(s[2].contains("list udf-list:b:BULLET_TYPE_ELLIPSE:1 1"), "{all}");
                assert!(s[3].contains("list udf-list:b:BULLET_TYPE_ELLIPSE:1 0"), "{all}");
                assert!(!s[4].contains("list"), "{all}");
                assert!(
                    s[5].contains("list udf-list:n:NUMBER_TYPE_NUMBER_DOT:3 0") && s[6].contains("list udf-list:n:NUMBER_TYPE_NUMBER_DOT:3 0"),
                    "{all}"
                );
                assert!(s[7].contains("list udf-list:n:NUMBER_TYPE_NUMBER_DOT:7 0"), "{all}");
                assert!(s[8].contains("list udf-list:n:NUMBER_TYPE_LETTER_PARANTHESIS:9 0"), "{all}");
            },
        },
        Case {
            name: "tablo",
            bytes: tablo(),
            insert_at: "Masraf",
            bold: "gelen",
            check: |s| {
                let all = s.join("\n");
                assert!(all.contains("table 3 cols [17.0, 33.0, 50.0] Some(\"Sabit\")"), "{all}");
                assert!(all.contains("table 1 cols [50.0, 50.0] None"), "{all}");
                assert!(all.contains("cell span 2") && all.contains("\"Toplam\" Times New Roman 12 b=true"), "{all}");
                assert!(all.contains("\"Başvuru harcı\" Times New Roman 12 b=false i=true"), "{all}");
                assert!(all.contains("\"ödendi\" Times New Roman 12 b=false i=false u=Single"), "{all}");
                assert!(all.contains("\"427,60 ₺\""), "{all}");
            },
        },
        Case {
            name: "resim",
            bytes: resim(),
            insert_at: "fotoğrafı",
            bold: "raporu",
            check: |s| {
                let all = s.join("\n");
                assert!(s[1].contains("\"Önce <obj> sonra\"") || (s[1].contains("Önce") && s[1].contains("<obj>")), "{all}");
                assert!(s[1].contains("img 70 120.0×80.0"), "{all}");
                assert!(s[2].contains("img 42 1.0×1.0"), "{all}");
            },
        },
        Case {
            name: "unicode",
            bytes: unicode(),
            insert_at: "Gülüş",
            bold: "Bitiş",
            check: |s| {
                let all = s.join("\n");
                assert!(
                    s[0].contains("[\"😀\" Times New Roman 12 b=true") && s[0].contains("\" Gülüş 🇹🇷 bayrak\" Times New Roman 12 b=false"),
                    "{all}"
                );
                assert!(s[0].contains("\" 👍🏽\" Times New Roman 12 b=false i=true"), "{all}");
                assert!(
                    s[1].contains("\"Kod: a]]>b ve ]]]]> \"") && s[1].contains("\"<etiket> & \\\"tırnak\\\" 'tek'\" Times New Roman 12 b=true"),
                    "{all}"
                );
                assert!(
                    s[2].contains("\"i\\u{307}stanbul İSTANBUL ıI\"") && s[2].contains("\" 𝐀𝐁 son\" Times New Roman 12 b=false i=false u=Single"),
                    "{all}"
                );
            },
        },
        Case {
            name: "imzali",
            bytes: imzali(),
            insert_at: "elektronik",
            bold: "karar",
            check: |s| assert!(s[0].contains("\"İmzalı karar\""), "{s:?}"),
        },
    ]
}

/// The text of the page headers and footers in a written `content.xml`, as their runs point at it.
fn header_texts(xml: &str) -> Vec<String> {
    let units: Vec<u16> = xml.split("<![CDATA[").skip(1).map(|p| p.split("]]>").next().unwrap()).collect::<String>().encode_utf16().collect();
    let mut out = Vec::new();
    for tag in ["<header", "<footer"] {
        for part in xml.split(tag).skip(1) {
            let part = part.split("</").next().unwrap();
            for run in part.split("startOffset=\"").skip(1) {
                let start: usize = run.split('"').next().unwrap().parse().unwrap();
                let len: usize = run.split("length=\"").nth(1).unwrap().split('"').next().unwrap().parse().unwrap();
                out.push(String::from_utf16_lossy(&units[start..start + len]));
            }
        }
    }
    out
}

#[test]
fn every_file_of_the_corpus_saves_unchanged_without_losing_anything() {
    for case in corpus() {
        let doc = WordDoc::open(&format!("{}.udf", case.name), &case.bytes, None).unwrap_or_else(|e| panic!("{}: {e:?}", case.name));
        assert!(doc.losses().is_empty(), "{}: {:?}", case.name, doc.losses());
        let signed = case.name == "imzali";
        assert_eq!(doc.is_signed(), signed, "{}", case.name);
        assert_eq!(doc.save_losses("x.udf"), if signed { vec![Loss::Signature] } else { vec![] }, "{}", case.name);
        let s = summary(doc.doc());
        (case.check)(&s);
        // Written, read back: the same text, runs, paragraphs, lists, tables, pictures and page.
        let saved = round_trip(&doc);
        // The other entries are kept as they were, in their order; only the signature goes.
        let kept: Vec<String> = names(&case.bytes).into_iter().filter(|n| n != "sign.sgn").collect();
        assert_eq!(names(&saved), kept, "{}", case.name);
        for n in kept.iter().filter(|n| *n != "content.xml") {
            assert_eq!(entry(&saved, n), entry(&case.bytes, n), "{}: {n}", case.name);
        }
        // The page headers and footers with their text.
        let before = header_texts(&String::from_utf8(entry(&case.bytes, "content.xml")).unwrap());
        let after = header_texts(&String::from_utf8(entry(&saved, "content.xml")).unwrap());
        assert_eq!(after, before, "{}", case.name);
        // The style sheet and the page format's other attributes.
        let xml = String::from_utf8(entry(&saved, "content.xml")).unwrap();
        assert!(xml.contains("FONT_ATTRIBUTE_KEY=\"javax.swing.plaf.FontUIResource[family=Dialog,name=Dialog,style=plain,size=12]\""), "{xml}");
        assert!(xml.contains("mediaSizeName=\"1\"") && xml.contains("leftMargin=\"70.87\""), "{xml}");
    }
}

#[test]
fn edits_keep_everything_they_did_not_touch() {
    for case in corpus() {
        let name = format!("{}.udf", case.name);
        let mut doc = WordDoc::open(&name, &case.bytes, None).unwrap();
        let original = summary(doc.doc());
        let block_of = |doc: &WordDoc, word: &str| {
            doc.doc().body.iter().enumerate().find_map(|(i, b)| b.as_para().and_then(|p| p.text.find(word).map(|at| (i, at)))).unwrap()
        };
        let line_of = |word: &str| original.iter().position(|l| l.contains(word)).unwrap();
        // Typed into the middle of a word, …
        let (block, at) = block_of(&doc, case.insert_at);
        let mid = at + case.insert_at.char_indices().nth(2).unwrap().0;
        doc.execute("caret.set", &format!(r#"{{"pos": {{"story": "body", "path": [{block}], "off": {mid}}}}}"#)).unwrap();
        doc.execute("text.insert", r#"{"text": "«EK ğİ😀»"}"#).unwrap();
        // … a word made bold (or not bold), …
        doc.execute("select.text", &format!(r#"{{"text": "{}"}}"#, case.bold)).unwrap();
        assert_eq!(doc.selected_text(), case.bold, "{}", case.name);
        let state: serde_json::Value = serde_json::from_str(&doc.execute("format.state", "").unwrap()).unwrap();
        let was_bold = state["bold"] == true;
        doc.execute("format.bold", "").unwrap();
        // … and a paragraph added at the end.
        doc.execute("caret.docEnd", "").unwrap();
        doc.execute("text.newParagraph", "{}").unwrap();
        doc.execute("text.insert", r#"{"text": "Yeni paragraf: İı Şş 👍"}"#).unwrap();
        assert!(doc.is_dirty());

        let saved = round_trip(&doc);
        let reread = WordDoc::open(&name, &saved, None).unwrap();
        let after = summary(reread.doc());
        let all = after.join("\n");
        let (typed, bolded) = (line_of(case.insert_at), line_of(case.bold));
        assert_eq!(after.len(), original.len() + 1, "{}: {all}", case.name);
        for (i, line) in original.iter().enumerate() {
            let j = if i + 1 == original.len() { i + 1 } else { i };
            if i != typed && i != bolded {
                assert_eq!(&after[j], line, "{}: paragraph {i} kept", case.name);
            }
        }
        let word = format!("{}«EK ğİ😀»{}", &case.insert_at[..mid - at], &case.insert_at[mid - at..]);
        assert!(after[typed].contains(&word), "{}: {word} in {}", case.name, after[typed]);
        let bold_run = format!("[\"{}\" ", case.bold);
        let run = after[bolded].split(&bold_run).nth(1).unwrap_or_else(|| panic!("{}: {} alone in {}", case.name, case.bold, after[bolded]));
        assert!(run.contains(&format!(" b={} ", !was_bold)), "{}: {}", case.name, after[bolded]);
        assert!(after[after.len() - 2].contains("\"Yeni paragraf: İı Şş 👍\""), "{}: {all}", case.name);
        // The other entries kept; an edited signed file is no longer signed, and said so.
        let kept: Vec<String> = names(&case.bytes).into_iter().filter(|n| n != "sign.sgn").collect();
        assert_eq!(names(&saved), kept, "{}", case.name);
        for n in kept.iter().filter(|n| *n != "content.xml") {
            assert_eq!(entry(&saved, n), entry(&case.bytes, n), "{}: {n}", case.name);
        }
        assert!(!reread.is_signed());
        if case.name == "imzali" {
            assert_eq!(doc.save_losses(&name), vec![Loss::Signature]);
        }
        let xml = String::from_utf8(entry(&saved, "content.xml")).unwrap();
        assert_eq!(header_texts(&xml), header_texts(&String::from_utf8(entry(&case.bytes, "content.xml")).unwrap()), "{}", case.name);
    }
}

#[test]
fn a_run_boundary_inside_an_emoji_keeps_the_emoji_whole() {
    // "a😀b": the emoji is units 1..3; a damaged file cuts its runs at unit 2.
    let xml = "<template format_id=\"1.8\"><content><![CDATA[a😀b\n]]></content><elements resolver=\"hvl-default\"><paragraph><content startOffset=\"0\" length=\"2\" bold=\"true\"/><content startOffset=\"2\" length=\"3\"/></paragraph></elements></template>";
    let file = only_content(xml);
    let doc = WordDoc::open("a.udf", &file, None).unwrap();
    let p = doc.doc().body[0].as_para().unwrap();
    assert_eq!(p.text, "a😀b");
    let bold: String = p.run_ranges().filter(|(_, c)| c.bold == Some(true)).map(|(r, _)| p.text[r].to_string()).collect();
    assert_eq!(bold, "a😀");
    round_trip(&doc);
}

#[test]
fn text_no_element_points_at_is_reported() {
    // "Gizli" is in the text but in no paragraph: opening cannot show it, saving would delete it.
    let xml = "<template format_id=\"1.8\"><content><![CDATA[Görünen\nGizli\n]]></content><elements resolver=\"hvl-default\"><paragraph><content startOffset=\"0\" length=\"8\"/></paragraph></elements></template>";
    let file = only_content(xml);
    let doc = WordDoc::open("a.udf", &file, None).unwrap();
    assert_eq!(doc.losses(), &[Loss::Other]);
    assert!(doc.save_losses("a.udf").contains(&Loss::Other));
}

#[test]
fn lists_and_tab_stops_made_in_the_app_are_written_as_uyap_writes_them() {
    let page = TextPage { width_pt: 595.3, height_pt: 841.9, landscape: false, margin_pt: 56.7, font: "Times New Roman".into(), size_pt: 12.0 };
    let mut doc = WordDoc::from_text("Giriş\nmadde bir\nmadde iki\nbirinci\nikinci\nAd\tSoyad\n".as_bytes(), &page);
    let at = |doc: &mut WordDoc, block: usize, cmd: &str, params: &str| {
        doc.execute("caret.set", &format!(r#"{{"pos": {{"story": "body", "path": [{block}], "off": 0}}}}"#)).unwrap();
        doc.execute(cmd, params).unwrap();
    };
    for (block, cmd) in [(1, "para.bullets"), (2, "para.bullets"), (3, "para.numbering"), (4, "para.numbering")] {
        at(&mut doc, block, cmd, "{}");
    }
    let summary_before = summary(doc.doc());
    assert!(summary_before[1].contains(" list ") && summary_before[4].contains(" list "), "{summary_before:?}");
    assert!(doc.save_losses("a.udf").is_empty(), "{:?}", doc.save_losses("a.udf"));
    let saved = doc.export("a.udf").unwrap();
    let xml = String::from_utf8(entry(&saved, "content.xml")).unwrap();
    assert_valid_xml(xml.as_bytes());
    assert!(xml.contains("Bulleted=\"true\" BulletType=\"BULLET_TYPE_ELLIPSE\""), "{xml}");
    assert!(xml.contains("Numbered=\"true\" NumberType=\"NUMBER_TYPE_NUMBER_DOT\""), "{xml}");
    assert!(xml.contains("ListLevel=\"1\""), "{xml}");
    let back = WordDoc::open("a.udf", &saved, None).unwrap();
    assert!(back.losses().is_empty(), "{:?}", back.losses());
    let s = summary(back.doc());
    assert!(s.iter().filter(|l| l.contains("list udf-list:b:BULLET_TYPE_ELLIPSE")).count() == 2, "{s:?}");
    assert!(s.iter().filter(|l| l.contains("list udf-list:n:NUMBER_TYPE_NUMBER_DOT")).count() == 2, "{s:?}");
    round_trip(&back);
    // A list UDF has no type for (roman numerals) is reported, not written as something else.
    let roman = WordDoc::open("b.html", "<ol type=\"i\"><li>bir</li><li>iki</li></ol>".as_bytes(), None).unwrap();
    let losses = roman.save_losses("b.udf");
    let s = summary(roman.doc());
    if s.iter().any(|l| l.contains(" list ")) {
        assert_eq!(losses, vec![Loss::Formatting], "{s:?}");
    }
}

#[test]
fn tab_stops_the_reader_cannot_take_are_reported() {
    for (tabs, lost) in [("36.0:0:0", false), ("36:2:1,100.5:4:3", false), ("", false), ("36.0:9:0", true), ("abc", true), ("36:0:0:0", true)] {
        let xml = format!(
            "<template format_id=\"1.8\"><content><![CDATA[a\tb\n]]></content><elements resolver=\"hvl-default\"><paragraph TabSet=\"{tabs}\"><content startOffset=\"0\" length=\"4\"/></paragraph></elements></template>"
        );
        let doc = WordDoc::open("a.udf", &only_content(&xml), None).unwrap();
        assert_eq!(doc.losses().contains(&Loss::Formatting), lost, "{tabs}");
        if !lost {
            round_trip(&doc);
        }
    }
}

#[test]
fn table_borders_and_rows_the_writer_cannot_give_back_are_reported() {
    let table = |attrs: &str, row: &str| {
        format!(
            "<template format_id=\"1.8\"><content><![CDATA[A\n]]></content><elements resolver=\"hvl-default\"><table columnCount=\"1\" {attrs}><row {row}><cell><paragraph><content startOffset=\"0\" length=\"2\"/></paragraph></cell></row></table></elements></template>"
        )
    };
    let losses = |xml: String| WordDoc::open("a.udf", &only_content(&xml), None).unwrap().losses().to_vec();
    assert!(losses(table("border=\"borderCell\"", "rowName=\"row1\" rowType=\"dataRow\"")).is_empty());
    assert!(losses(table("border=\"borderNone\"", "")).is_empty());
    assert_eq!(losses(table("border=\"borderOuter\"", "")), vec![Loss::Formatting]);
    assert_eq!(losses(table("", "rowType=\"headerRow\"")), vec![Loss::Formatting]);
}
