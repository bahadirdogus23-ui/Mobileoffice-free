//! The files the app saves name the app, never an engine (AGENTS.md invariant 5; see
//! `mo_convert::brand`), and still open.

use std::io::{Cursor, Read};

use mo_deck::DeckDoc;
use mo_grid::GridDoc;
use mo_pdf::PdfDoc;
use mo_word::WordDoc;

use crate::blank_document;
use crate::search::document_text;
use crate::templates::template_document;

/// Where "Craft" (in any of the engines' names) appears in `bytes` or in any entry of the ZIP
/// package `bytes` is.
fn engine_names(bytes: &[u8]) -> Vec<String> {
    let mut hits = Vec::new();
    let mut scan = |where_: &str, b: &[u8]| {
        for at in b.windows(5).enumerate().filter(|(_, w)| w == b"Craft").map(|(i, _)| i) {
            hits.push(format!("{where_}: …{}…", String::from_utf8_lossy(&b[at.saturating_sub(30)..(at + 15).min(b.len())])));
        }
    };
    scan("file", bytes);
    if let Ok(mut zip) = zip::ZipArchive::new(Cursor::new(bytes)) {
        for i in 0..zip.len() {
            let mut f = zip.by_index(i).unwrap();
            let mut data = Vec::new();
            f.read_to_end(&mut data).unwrap();
            scan(f.name(), &data);
        }
    }
    hits
}

fn part(bytes: &[u8], name: &str) -> String {
    let mut zip = zip::ZipArchive::new(Cursor::new(bytes)).unwrap();
    let mut s = String::new();
    zip.by_name(name).unwrap().read_to_string(&mut s).unwrap();
    s
}

fn assert_pdf_reopens(what: &str, pdf: Vec<u8>, text: &str) {
    assert!(engine_names(&pdf).is_empty(), "{what}: {:?}", engine_names(&pdf));
    assert!(PdfDoc::open(pdf.clone(), None).unwrap().page_count().unwrap() >= 1, "{what}");
    let t = document_text("a.pdf".into(), pdf, 100_000).unwrap();
    assert!(t.contains(text), "{what}: {t}");
}

#[test]
fn new_documents_name_the_app() {
    for ext in ["docx", "xlsx", "pptx"] {
        let bytes = blank_document(ext.into()).unwrap();
        assert!(engine_names(&bytes).is_empty(), "{ext}: {:?}", engine_names(&bytes));
        assert!(part(&bytes, "docProps/app.xml").contains("<Application>BadoOffice</Application>"), "{ext}");
        assert!(document_text(format!("Yeni.{ext}"), bytes, 1000).is_ok(), "{ext}");
    }
}

#[test]
fn saved_word_documents_name_the_app_and_reopen() {
    let word = WordDoc::open("a.docx", &template_document("dilekce".into()).unwrap(), None).unwrap();
    for ext in ["docx", "dotx", "odt", "rtf", "html"] {
        let bytes = word.export(&format!("Dilekçe.{ext}")).unwrap();
        assert!(engine_names(&bytes).is_empty(), "{ext}: {:?}", engine_names(&bytes));
        let again = WordDoc::open(&format!("b.{ext}"), &bytes, None).unwrap();
        assert!(again.page_count() >= 1, "{ext}");
        let t = document_text(format!("b.{ext}"), bytes, 100_000).unwrap();
        assert!(t.contains("arz ederim"), "{ext}: {t}");
    }
    let odt = word.export("a.odt").unwrap();
    assert!(part(&odt, "meta.xml").contains("<meta:generator>BadoOffice</meta:generator>"));
    assert_pdf_reopens("word", word.export("a.pdf").unwrap(), "arz ederim");
}

#[test]
fn saved_workbooks_name_the_app_and_reopen() {
    let mut grid = GridDoc::open("b.xlsx", &template_document("butce".into()).unwrap(), None).unwrap();
    for ext in ["xlsx", "xlsm", "xltx"] {
        let bytes = grid.save(&format!("Bütçe.{ext}")).unwrap();
        assert!(engine_names(&bytes).is_empty(), "{ext}: {:?}", engine_names(&bytes));
        assert!(GridDoc::open(&format!("c.{ext}"), &bytes, None).is_ok(), "{ext}");
        assert!(document_text(format!("c.{ext}"), bytes, 100_000).unwrap().contains("Market"), "{ext}");
    }
    assert_pdf_reopens("sheet", grid.export_pdf(true, None, false).unwrap(), "Market");
    // A new workbook names no author (the engine's stand-in was "GridCraft User").
    let blank = GridDoc::blank().save("d.xlsx").unwrap();
    assert!(!part(&blank, "docProps/core.xml").contains("User"));
}

#[test]
fn saved_presentations_name_the_app_and_reopen() {
    let mut deck = DeckDoc::blank().unwrap();
    deck.add_text_box(0, "Sunum metni").unwrap();
    for ext in ["pptx", "ppsx", "potx"] {
        let bytes = deck.save(&format!("Sunum.{ext}")).unwrap();
        assert!(engine_names(&bytes).is_empty(), "{ext}: {:?}", engine_names(&bytes));
        assert_eq!(DeckDoc::open(&bytes).unwrap().slide_count(), 1, "{ext}");
        assert!(document_text(format!("s.{ext}"), bytes, 1000).unwrap().contains("Sunum metni"), "{ext}");
    }
    assert_pdf_reopens("deck", deck.export_pdf().unwrap(), "Sunum metni");
}
