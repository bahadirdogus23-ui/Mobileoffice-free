use super::*;

fn grouped() -> DeckDoc {
    // Made with python-pptx: "Başlık", a two-line body, "Gruptaki yazı" in a group and a 2×2
    // table with "Tablo hücresi" in A1.
    DeckDoc::open(include_bytes!("../testdata/grouped-text.pptx")).unwrap()
}

#[test]
fn finds_text_in_shapes_with_turkish_folding() {
    let d = grouped();
    let hits = d.find("BASLIK", 100);
    assert_eq!(hits.len(), 1);
    let h = &hits[0];
    assert_eq!((h.slide, h.notes, h.cell), (0, false, None));
    assert_eq!((h.start, h.end, h.matched.as_str()), (0, 6, "Başlık"));
    // Dotted capital İ and dotless ı both match a plain i.
    let hits = d.find("ikinci", 100);
    assert_eq!(hits.len(), 1);
    assert_eq!(hits[0].matched, "İkinci");
    let body: Vec<char> = d.text_shapes(0).unwrap().into_iter().find(|t| t.id == hits[0].id).unwrap().text.chars().collect();
    let found: String = body[hits[0].start as usize..hits[0].end as usize].iter().collect();
    assert_eq!(found, "İkinci");
    assert_eq!(hits[0].before, "Birinci madde ");
    assert_eq!(hits[0].after, " madde");
    assert!(d.find("şirket", 10).is_empty());
    assert!(d.find("   ", 10).is_empty());
}

#[test]
fn finds_text_in_groups_and_table_cells() {
    let d = grouped();
    let g = d.find("gruptaki YAZI", 10);
    assert_eq!(g.len(), 1);
    assert_eq!((g[0].x, g[0].y, g[0].w, g[0].h), (72.0, 432.0, 216.0, 36.0));
    let t = d.find("hucresi", 10);
    assert_eq!(t.len(), 1);
    assert_eq!(t[0].cell, Some((0, 0)));
    assert_eq!(t[0].matched, "hücresi");
    assert_eq!((t[0].x, t[0].y), (360.0, 432.0));
    // "madde" twice in one shape, at most `max` places.
    assert_eq!(d.find("madde", 10).len(), 2);
    assert_eq!(d.find("madde", 1).len(), 1);
}

#[test]
fn finds_text_in_speaker_notes() {
    let mut d = grouped();
    d.set_notes(0, "Şirketin ANKARA şubesi").unwrap();
    let hits = d.find("sirketin ankara", 10);
    assert_eq!(hits.len(), 1);
    assert!(hits[0].notes);
    assert_eq!((hits[0].id, hits[0].start, hits[0].end), (0, 0, 15));
    assert_eq!(hits[0].after, " şubesi");
}

#[test]
fn replace_all_changes_shapes_cells_groups_and_notes_in_one_step() {
    let mut d = grouped();
    d.set_notes(0, "madde notu").unwrap();
    assert_eq!(d.replace_all("MADDE", "öğe").unwrap(), 3);
    let texts: Vec<String> = d.text_shapes(0).unwrap().into_iter().map(|t| t.text).collect();
    assert!(texts.contains(&"Birinci öğe\nİkinci öğe".to_string()), "{texts:?}");
    assert_eq!(d.notes(0).unwrap(), "öğe notu");
    assert_eq!(d.replace_all("gruptaki", "Grubun").unwrap(), 1);
    assert_eq!(d.replace_all("tablo", "").unwrap(), 1);
    let texts: Vec<String> = d.text_shapes(0).unwrap().into_iter().map(|t| t.text).collect();
    assert!(texts.contains(&"Grubun yazı".to_string()) && texts.contains(&" hücresi".to_string()), "{texts:?}");
    // Nothing found: no change and nothing new to undo.
    assert_eq!(d.replace_all("yokyok", "x").unwrap(), 0);
    assert!(d.undo() && d.undo() && d.undo());
    assert_eq!(d.notes(0).unwrap(), "madde notu");
    assert_eq!(d.find("madde", 10).len(), 3);
    let saved = DeckDoc::open(&{
        d.replace_all("madde", "kalem").unwrap();
        d.save("x.pptx").unwrap()
    })
    .unwrap();
    // Two in the body, one in the notes.
    assert_eq!(saved.find("kalem", 10).len(), 3);
}
