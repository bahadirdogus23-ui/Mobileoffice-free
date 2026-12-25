use super::*;

/// The engine's sample deck ("Northern Lights"), written out as PPTX bytes.
pub(crate) fn sample_pptx() -> Vec<u8> {
    let mut s = deckcraft_engine::Session::default();
    deckcraft_engine::sample::open_sample(&mut s).unwrap();
    deckcraft_pptx::export(&s.doc().unwrap().doc).unwrap()
}

fn ink(r: &Raster) -> usize {
    r.pixels.as_chunks::<4>().0.iter().filter(|p| p[3] > 0 && (p[0] < 200 || p[1] < 200 || p[2] < 200)).count()
}

#[test]
fn pptx_opens_and_slides_render() {
    let deck = DeckDoc::open(&sample_pptx()).unwrap();
    assert!(deck.slide_count() >= 5, "{}", deck.slide_count());
    let (w, h) = deck.slide_size();
    assert!((w / h - 16.0 / 9.0).abs() < 0.01, "{w}×{h}");
    let r = deck.render_slide(0, 0.5).unwrap();
    assert_eq!((r.width, r.height), ((w * 0.5).round() as u32, (h * 0.5).round() as u32));
    assert_eq!(r.pixels.len(), (r.width * r.height * 4) as usize);
    assert!(ink(&r) > 1000, "title slide is drawn");
    assert!(deck.notes(0).unwrap().contains("Welcome"));
}

#[test]
fn a_tile_matches_the_same_area_of_the_whole_slide() {
    let deck = DeckDoc::open(&sample_pptx()).unwrap();
    let whole = deck.render_slide(0, 1.0).unwrap();
    let tile = deck.render_tile(0, 1.0, 100.0, 120.0, 64, 48).unwrap();
    assert_eq!((tile.width, tile.height), (64, 48));
    let mut differ = 0;
    for y in 0..48 {
        for x in 0..64 {
            let t = &tile.pixels[((y * 64 + x) * 4) as usize..][..4];
            let w = &whole.pixels[(((120 + y) * whole.width + 100 + x) * 4) as usize..][..4];
            differ += t.iter().zip(w).any(|(a, b)| a.abs_diff(*b) > 8) as u32;
        }
    }
    assert!(differ < 64 * 48 / 50, "{differ} pixels differ");
}

#[test]
fn non_pptx_input_is_an_error() {
    assert!(matches!(DeckDoc::open(b"not a deck"), Err(DeckError::Open(_))));
    let deck = DeckDoc::from_presentation(Presentation::default());
    assert!(matches!(deck.render_slide(3, 1.0), Err(DeckError::NoSlide(3))));
}

#[test]
fn exports_a_pdf() {
    let deck = DeckDoc::open(&sample_pptx()).unwrap();
    let pdf = deck.export_pdf().unwrap();
    assert!(pdf.starts_with(b"%PDF"));
    assert!(pdf.len() > 1000, "{} bytes", pdf.len());
}

#[test]
fn edits_text_and_slides_and_saves_pptx() {
    let mut doc = DeckDoc::open(&sample_pptx()).unwrap();
    let n = doc.slide_count();
    let shapes = doc.text_shapes(0).unwrap();
    let first = shapes.iter().find(|s| !s.text.is_empty()).expect("a slide with text").clone();
    assert!(first.w > 10.0 && first.h > 5.0, "{first:?}");
    let old = first.text.clone();
    let new = format!("{old} — İğdır'da güneşli");
    doc.set_text(0, first.id, &new).unwrap();
    assert!(doc.is_dirty());
    let dup = doc.duplicate_slide(0).unwrap();
    assert_eq!((dup, doc.slide_count()), (1, n + 1));
    let added = doc.new_slide(1).unwrap();
    assert_eq!((added, doc.slide_count()), (2, n + 2));
    doc.move_slide(2, 0).unwrap();
    doc.delete_slide(0).unwrap();
    assert_eq!(doc.slide_count(), n + 1);
    let saved = doc.save("a.pptx").unwrap();
    if let Ok(dir) = std::env::var("MO_INTEROP_DIR") {
        std::fs::write(std::path::Path::new(&dir).join("deck.pptx"), &saved).unwrap();
    }
    assert!(!doc.is_dirty());
    // Read back: the new text on the first two slides (original and copy), ids not clashing.
    let back = DeckDoc::open(&saved).unwrap();
    assert_eq!(back.slide_count(), n + 1);
    for i in 0..2 {
        assert!(back.text_shapes(i).unwrap().iter().any(|s| s.text == new), "slide {i}");
    }
    let ids: Vec<u32> = (0..2).flat_map(|i| back.text_shapes(i).unwrap().into_iter().map(|s| s.id)).collect();
    let mut unique = ids.clone();
    unique.sort();
    unique.dedup();
    assert_eq!(unique.len(), ids.len(), "the copy has its own shape ids");
    let mut one = DeckDoc::open(&saved).unwrap();
    while one.slide_count() > 1 {
        one.delete_slide(0).unwrap();
    }
    assert!(one.delete_slide(0).is_err(), "the last slide stays");
}

#[test]
fn text_inside_groups_can_be_edited() {
    // Made with python-pptx: a title, a two-line body and a text box inside a group.
    let mut d = DeckDoc::open(include_bytes!("../testdata/grouped-text.pptx")).unwrap();
    let shapes: Vec<_> = d.text_shapes(0).unwrap().into_iter().filter(|s| s.cell.is_none()).collect();
    let texts: Vec<&str> = shapes.iter().map(|s| s.text.as_str()).collect();
    assert_eq!(texts, ["Başlık", "Birinci madde\nİkinci madde", "Gruptaki yazı"]);
    // The grouped box is where it shows: 1 inch from the left, 6 down (72, 432 points).
    let g = shapes.iter().find(|s| s.text == "Gruptaki yazı").unwrap();
    assert_eq!((g.x, g.y, g.w, g.h), (72.0, 432.0, 216.0, 36.0));
    d.set_text(0, g.id, "Değişti").unwrap();
    d.set_text(0, shapes[1].id, "Yeni içerik").unwrap();
    let saved = DeckDoc::open(&d.save("x.pptx").unwrap()).unwrap();
    let texts: Vec<String> = saved.text_shapes(0).unwrap().into_iter().filter(|s| s.cell.is_none()).map(|s| s.text).collect();
    assert_eq!(texts, ["Başlık", "Yeni içerik", "Değişti"]);
}

#[test]
fn table_cells_on_slides_can_be_edited() {
    // The same python-pptx slide has a 2×2 table at (5, 6) inches, 3 × 1 inches, "Tablo hücresi" in A1.
    let mut d = DeckDoc::open(include_bytes!("../testdata/grouped-text.pptx")).unwrap();
    let cells: Vec<_> = d.text_shapes(0).unwrap().into_iter().filter(|s| s.cell.is_some()).collect();
    assert_eq!(cells.len(), 4);
    let a1 = &cells[0];
    assert_eq!((a1.cell, a1.text.as_str()), (Some((0, 0)), "Tablo hücresi"));
    assert_eq!((a1.x, a1.y), (360.0, 432.0));
    // Its row is drawn taller than the half inch it asks for: the text takes two lines.
    assert!((a1.w - 108.0).abs() < 0.5 && (a1.h - 50.4).abs() < 0.5, "{} {}", a1.w, a1.h);
    let b2 = cells.iter().find(|c| c.cell == Some((1, 1))).unwrap();
    assert!((b2.x - 468.0).abs() < 0.5 && (b2.y - 482.4).abs() < 0.5, "{} {}", b2.x, b2.y);
    d.set_cell_text(0, b2.id, 1, 1, "ARGUVAN").unwrap();
    let saved = DeckDoc::open(&d.save("x.pptx").unwrap()).unwrap();
    let again: Vec<String> = saved.text_shapes(0).unwrap().into_iter().filter(|s| s.cell == Some((1, 1))).map(|s| s.text).collect();
    assert_eq!(again, ["ARGUVAN"]);
}

#[test]
fn objects_can_be_moved_scaled_and_deleted() {
    let mut d = DeckDoc::open(include_bytes!("../testdata/grouped-text.pptx")).unwrap();
    let objs = d.objects(0).unwrap();
    // Title, body, the group and the table.
    assert_eq!(objs.len(), 4, "{objs:?}");
    let table = objs.iter().find(|o| o.kind == ObjectKind::Table).unwrap().clone();
    assert_eq!((table.x, table.y), (360.0, 432.0));
    d.place_object(0, table.id, -36.0, 18.0, 1.0, 0.0).unwrap();
    d.place_object(0, table.id, 0.0, 0.0, 2.0, 0.0).unwrap();
    let title = objs.iter().find(|o| o.kind == ObjectKind::Text).unwrap().clone();
    d.delete_object(0, title.id).unwrap();
    assert!(d.delete_object(0, title.id).is_err());
    let saved = DeckDoc::open(&d.save("x.pptx").unwrap()).unwrap();
    let after = saved.objects(0).unwrap();
    assert_eq!(after.len(), 3);
    let t = after.iter().find(|o| o.id == table.id).unwrap();
    // Moved by (−36, 18), then doubled about its centre. The rows' own heights double (36 → 72
    // pt each); the text, which kept its size, now fits them, so the table is drawn 144 pt tall.
    let cx = table.x - 36.0 + table.w / 2.0;
    assert!((t.w - table.w * 2.0).abs() < 1.0 && (t.h - 144.0).abs() < 1.0, "{t:?}");
    assert!((t.x + t.w / 2.0 - cx).abs() < 1.0 && (t.y - (table.y + 18.0 - table.h / 2.0)).abs() < 1.0, "{t:?}");
    assert!(!saved.text_shapes(0).unwrap().iter().any(|s| s.text == "Başlık"));
    // The cells grew with the table.
    let a1 = saved.text_shapes(0).unwrap().into_iter().find(|s| s.cell == Some((0, 0))).unwrap();
    assert!((a1.w - 216.0).abs() < 1.0 && (a1.h - 72.0).abs() < 1.0, "{a1:?}");
}

#[test]
fn text_boxes_and_pictures_can_be_added() {
    let mut d = DeckDoc::open(include_bytes!("../testdata/grouped-text.pptx")).unwrap();
    let before = d.objects(0).unwrap().len();
    let text = d.add_text_box(0, "Yeni kutu: ğüşıöç").unwrap();
    // A 4×2 red PNG.
    let mut png = Vec::new();
    {
        let mut enc = png::Encoder::new(&mut png, 4, 2);
        enc.set_color(png::ColorType::Rgba);
        enc.write_header().unwrap().write_image_data(&[255, 0, 0, 255].repeat(8)).unwrap();
    }
    let pic = d.add_picture(0, png.clone(), 4, 2).unwrap();
    assert!(d.add_picture(0, b"not a picture".to_vec(), 4, 2).is_err());
    let saved = DeckDoc::open(&d.save("x.pptx").unwrap()).unwrap();
    let objs = saved.objects(0).unwrap();
    assert_eq!(objs.len(), before + 2, "{objs:?}");
    let t = objs
        .iter()
        .find(|o| o.kind == ObjectKind::Text && saved.text_shapes(0).unwrap().iter().any(|s| s.id == o.id && s.text.starts_with("Yeni kutu")))
        .unwrap();
    let p = objs.iter().find(|o| o.kind == ObjectKind::Picture).unwrap();
    let (sw, sh) = saved.slide_size();
    // The picture keeps its 2:1 shape and sits in the middle.
    assert!((p.w / p.h - 2.0).abs() < 0.01, "{p:?}");
    assert!((p.x + p.w / 2.0 - sw / 2.0).abs() < 1.0 && (p.y + p.h / 2.0 - sh / 2.0).abs() < 1.0, "{p:?}");
    assert!(t.w > 0.0);
    let _ = (text, pic);
    // And it is drawn: red in the middle of the slide.
    let r = saved.render_slide(0, 0.5).unwrap();
    let (cx, cy) = (r.width / 2, r.height / 2);
    let px = &r.pixels[((cy * r.width + cx) * 4) as usize..][..4];
    assert!(px[0] > 200 && px[1] < 60, "{px:?}");
}

/// A GIF stays one (PowerPoint plays it), here one red pixel.
#[test]
fn a_gif_can_be_added() {
    let gif = b"GIF89a\x01\0\x01\0\x80\0\0\xFF\0\0\0\0\0,\0\0\0\0\x01\0\x01\0\0\x02\x02\x44\x01\0;";
    let mut d = DeckDoc::blank().unwrap();
    d.add_picture(0, gif.to_vec(), 1, 1).unwrap();
    let bytes = d.save("x.pptx").unwrap();
    let mut zip = zip::ZipArchive::new(std::io::Cursor::new(&bytes)).unwrap();
    let mut read = |name: &str| {
        let mut out = Vec::new();
        std::io::Read::read_to_end(&mut zip.by_name(name).unwrap(), &mut out).unwrap();
        out
    };
    assert_eq!(read("ppt/media/image1.gif"), gif);
    assert!(String::from_utf8(read("[Content_Types].xml")).unwrap().contains("image/gif"));
    let saved = DeckDoc::open(&bytes).unwrap();
    let r = saved.render_slide(0, 0.5).unwrap();
    let px = &r.pixels[((r.height / 2 * r.width + r.width / 2) * 4) as usize..][..4];
    assert!(px[0] > 200 && px[1] < 60 && px[2] < 60, "{px:?}");
}

#[test]
fn objects_turn_and_can_be_drawn_left_out() {
    let mut d = DeckDoc::open(include_bytes!("../testdata/grouped-text.pptx")).unwrap();
    let mut png = Vec::new();
    {
        let mut enc = png::Encoder::new(&mut png, 4, 2);
        enc.set_color(png::ColorType::Rgba);
        enc.write_header().unwrap().write_image_data(&[255, 0, 0, 255].repeat(8)).unwrap();
    }
    let pic = d.add_picture(0, png, 4, 2).unwrap();
    d.place_object(0, pic, 0.0, 0.0, 1.0, 30.0).unwrap();
    d.place_object(0, pic, 0.0, 0.0, 1.0, -45.0).unwrap();
    let saved = DeckDoc::open(&d.save("x.pptx").unwrap()).unwrap();
    let o = saved.objects(0).unwrap().into_iter().find(|o| o.kind == ObjectKind::Picture).unwrap();
    assert!((o.rot - 345.0).abs() < 0.01, "{o:?}");
    // Left out, the red picture is gone from the middle of the slide.
    let red = |r: &Raster| {
        let (cx, cy) = (r.width / 2, r.height / 2);
        let px = &r.pixels[((cy * r.width + cx) * 4) as usize..][..4];
        px[0] > 200 && px[1] < 60
    };
    assert!(red(&saved.render_slide(0, 0.5).unwrap()));
    assert!(!red(&saved.render_slide_without(0, o.id, 0.5).unwrap()));
    assert!(red(&saved.render_slide(0, 0.5).unwrap()), "the deck itself is untouched");
}

#[test]
fn objects_are_copied_arranged_and_restyled() {
    let mut d = DeckDoc::open(include_bytes!("../testdata/grouped-text.pptx")).unwrap();
    let box_id = d.add_text_box(0, "Merhaba").unwrap();
    let copy = d.duplicate_object(0, box_id).unwrap();
    let objs = d.objects(0).unwrap();
    let (a, b) = (objs.iter().find(|o| o.id == box_id).unwrap(), objs.iter().find(|o| o.id == copy).unwrap());
    assert_eq!((b.x - a.x, b.y - a.y), (18.0, 18.0));
    assert_eq!(objs.last().unwrap().id, copy);
    d.arrange_object(0, copy, false).unwrap();
    assert_eq!(d.objects(0).unwrap()[0].id, copy);
    assert!(!d.text_is_bold(0, box_id));
    d.style_object(0, box_id, ObjectStyle::Bold(true)).unwrap();
    d.style_object(0, box_id, ObjectStyle::TextSize(10.0)).unwrap();
    d.style_object(0, box_id, ObjectStyle::TextColor(0xC00000)).unwrap();
    d.style_object(0, box_id, ObjectStyle::Align(1)).unwrap();
    d.style_object(0, box_id, ObjectStyle::Fill(Some(0xFFFF00))).unwrap();
    d.style_object(0, box_id, ObjectStyle::Font("Georgia".into())).unwrap();
    // A picture has no text to style.
    let saved = DeckDoc::open(&d.save("x.pptx").unwrap()).unwrap();
    assert!(saved.text_is_bold(0, box_id));
    let shape = saved.pres.slides[0].shapes.iter().find(|s| s.id.0 == box_id).unwrap();
    let run = &shape.text.as_ref().unwrap().paragraphs[0].runs[0].props;
    assert_eq!(run.size, Some(28.0));
    assert_eq!(run.font.as_deref(), Some("Georgia"));
    assert!(matches!(shape.fill, Some(deckcraft_model::Fill::Solid { .. })));
    assert_eq!(shape.text.as_ref().unwrap().paragraphs[0].props.align, Some(deckcraft_model::text::Align::Center));
    // The copy is untouched.
    assert!(!saved.text_is_bold(0, copy));
}

#[test]
fn shapes_can_be_added_and_typed_into() {
    let mut d = DeckDoc::open(include_bytes!("../testdata/grouped-text.pptx")).unwrap();
    let id = d.add_shape(0, "ellipse", 0x0070C0).unwrap();
    assert!(d.add_shape(0, "spaceship", 0).is_err());
    d.set_text(0, id, "İçinde yazı").unwrap();
    let saved = DeckDoc::open(&d.save("x.pptx").unwrap()).unwrap();
    let o = saved.objects(0).unwrap().into_iter().find(|o| o.id == id).unwrap();
    assert_eq!(o.kind, ObjectKind::Text);
    assert!(saved.text_shapes(0).unwrap().iter().any(|t| t.id == id && t.text == "İçinde yazı"));
    // Blue in the middle of the slide (a little above its text).
    let r = saved.render_slide(0, 0.5).unwrap();
    let y = r.height / 2 - r.height / 10;
    let px = &r.pixels[((y * r.width + r.width / 2) * 4) as usize..][..4];
    assert!(px[2] > 150 && px[0] < 60, "{px:?}");
}

#[test]
fn changes_can_be_taken_back_and_made_again() {
    let mut d = DeckDoc::open(include_bytes!("../testdata/grouped-text.pptx")).unwrap();
    assert!(!d.can_undo() && !d.undo());
    let before = d.objects(0).unwrap();
    let id = d.add_shape(0, "star5", 0xFFC000).unwrap();
    d.place_object(0, id, 40.0, 0.0, 1.0, 0.0).unwrap();
    d.new_slide(0).unwrap();
    assert_eq!(d.slide_count(), 2);
    assert!(d.undo());
    assert_eq!(d.slide_count(), 1);
    assert!(d.undo());
    let star = d.objects(0).unwrap().into_iter().find(|o| o.id == id).unwrap();
    assert!(d.undo());
    assert_eq!(d.objects(0).unwrap(), before);
    assert!(!d.can_undo());
    assert!(d.redo() && d.redo());
    // Back to the star after its move.
    let again = d.objects(0).unwrap().into_iter().find(|o| o.id == id).unwrap();
    assert_eq!((again.x, again.y), (star.x + 40.0, star.y));
    // A new change forgets what was taken back.
    d.delete_object(0, id).unwrap();
    assert!(!d.can_redo());
    // A failed change is not remembered and changes nothing.
    let now = d.objects(0).unwrap();
    assert!(d.delete_object(0, 999_999).is_err());
    assert_eq!(d.objects(0).unwrap(), now);
    assert!(d.undo());
    assert!(d.objects(0).unwrap().iter().any(|o| o.id == id));
}

#[test]
fn a_new_presentation_has_a_title_slide() {
    let mut d = DeckDoc::blank().unwrap();
    assert_eq!(d.slide_count(), 1);
    let texts = d.text_shapes(0).unwrap();
    assert!(!texts.is_empty(), "title placeholders to type into");
    d.set_text(0, texts[0].id, "Yeni sunum").unwrap();
    let again = DeckDoc::open(&d.save("Yeni.pptx").unwrap()).unwrap();
    assert_eq!(again.slide_count(), 1);
    assert!(again.text_shapes(0).unwrap().iter().any(|t| t.text == "Yeni sunum"));
}

#[test]
fn speaker_notes_can_be_written() {
    let mut d = DeckDoc::open(&sample_pptx()).unwrap();
    d.set_notes(1, "Önce teşekkür et.\nSonra grafiği göster.").unwrap();
    let again = DeckDoc::open(&d.save("x.pptx").unwrap()).unwrap();
    assert_eq!(again.notes(1).unwrap(), "Önce teşekkür et.\nSonra grafiği göster.");
    assert!(d.undo());
    assert_ne!(d.notes(1).unwrap(), "Önce teşekkür et.\nSonra grafiği göster.");
}

#[test]
fn text_boxes_resize_like_design_apps() {
    let mut d = DeckDoc::open(include_bytes!("../testdata/grouped-text.pptx")).unwrap();
    let id = d.add_text_box(0, "Büyüyen yazı").unwrap();
    let size = |d: &DeckDoc| d.pres.slides[0].shapes.iter().find(|s| s.id.0 == id).unwrap().text.as_ref().unwrap().paragraphs[0].runs[0].props.size;
    // From a corner: the letters grow with the box (18 pt by default, doubled).
    d.place_object(0, id, 0.0, 0.0, 2.0, 0.0).unwrap();
    assert_eq!(size(&d), Some(36.0));
    d.place_object(0, id, 0.0, 0.0, 0.5, 0.0).unwrap();
    assert_eq!(size(&d), Some(18.0));
    // From a side: only the box changes; the letters keep their size.
    let o = d.objects(0).unwrap().into_iter().find(|o| o.id == id).unwrap();
    d.set_object_box(0, id, o.x as f64, o.y as f64, o.w as f64 * 0.5, o.h as f64).unwrap();
    let after = d.objects(0).unwrap().into_iter().find(|o| o.id == id).unwrap();
    assert!((after.w - o.w * 0.5).abs() < 0.5 && after.x == o.x, "{after:?}");
    assert_eq!(size(&d), Some(18.0));
    assert!(d.set_object_box(0, id, 0.0, 0.0, 0.0, 10.0).is_err());
    let saved = DeckDoc::open(&d.save("x.pptx").unwrap()).unwrap();
    assert!(saved.objects(0).unwrap().iter().any(|o| o.id == id && (o.w - after.w).abs() < 0.5));
}

#[test]
fn opendocument_presentations_open() {
    // Made with Python's zipfile as LibreOffice lays an .odp out: two pages, a title, a list, an
    // ellipse with text, a picture, an embedded object it cannot show, and speaker notes.
    let mut d = DeckDoc::open(include_bytes!("../testdata/sample.odp")).unwrap();
    assert_eq!(d.slide_count(), 2);
    let (w, h) = d.slide_size();
    assert!((w - 793.7).abs() < 0.5 && (h - 446.5).abs() < 0.5, "{w}×{h}");
    let texts: Vec<String> = d.text_shapes(0).unwrap().into_iter().map(|t| t.text).collect();
    assert_eq!(texts, ["Çalışma Raporu 2026", "Birinci madde\nİkinci  madde", "Şekil yazısı"]);
    let title = d.text_shapes(0).unwrap().into_iter().next().unwrap();
    assert!((title.x - 56.7).abs() < 0.5 && (title.y - 28.3).abs() < 0.5, "{title:?}");
    assert_eq!(d.notes(0).unwrap(), "Önce teşekkür et.");
    let pics: Vec<_> = d.objects(1).unwrap().into_iter().filter(|o| o.kind == ObjectKind::Picture).collect();
    assert_eq!(pics.len(), 1);
    assert!(d.warnings().iter().any(|w| w.contains("gösterilemedi")), "{:?}", d.warnings());
    assert!(d.render_slide(0, 0.5).is_ok());
    // Saved as PowerPoint (the format DeckCraft writes), it opens again with its text.
    let again = DeckDoc::open(&d.save("x.pptx").unwrap()).unwrap();
    assert_eq!(again.slide_count(), 2);
    assert!(again.text_shapes(0).unwrap().iter().any(|t| t.text == "Çalışma Raporu 2026"));
}

/// A record of the PowerPoint 97–2003 binary format: header (version/instance, type, length) and body.
pub(crate) fn ppt_record(ver: u16, instance: u16, rec_type: u16, body: &[u8]) -> Vec<u8> {
    let mut out = Vec::new();
    out.extend_from_slice(&(ver | instance << 4).to_le_bytes());
    out.extend_from_slice(&rec_type.to_le_bytes());
    out.extend_from_slice(&(body.len() as u32).to_le_bytes());
    out.extend_from_slice(body);
    out
}

pub(crate) fn ppt_text(text_type: u32, text: &str, wide: bool) -> Vec<u8> {
    let mut out = ppt_record(0, 0, 0x0F9F, &text_type.to_le_bytes());
    if wide {
        let chars: Vec<u8> = text.encode_utf16().flat_map(u16::to_le_bytes).collect();
        out.extend(ppt_record(0, 0, 0x0FA0, &chars));
    } else {
        // TextBytesAtom: the low byte of each UTF-16 unit, so only U+0000–U+00FF ([MS-PPT] 2.9.42).
        let bytes: Vec<u8> = text.chars().map(|c| u8::try_from(u32::from(c)).expect("Latin-1 only")).collect();
        out.extend(ppt_record(0, 0, 0x0FA8, &bytes));
    }
    out
}

#[test]
fn old_powerpoint_text_atoms_keep_turkish_letters() {
    // PowerPoint writes a run in a TextBytesAtom (one byte a letter, Latin-1) when every letter
    // fits, else in a TextCharsAtom (UTF-16): "Çiçek Ölçüsü" can be narrow, "İğne Şişesi" cannot.
    let persist = ppt_record(0, 0, 0x03F3, &[0u8; 20]);
    let mut slides = persist;
    slides.extend(ppt_text(0, "Çiçek Ölçüsü", false));
    slides.extend(ppt_text(1, "İğne Şişesi ığüşöç", true));
    let stream = ppt_record(0x0F, 0, 0x03E8, &ppt_record(0x0F, 0, 0x0FF0, &slides));
    let mut file = cfb::CompoundFile::create(std::io::Cursor::new(Vec::new())).unwrap();
    std::io::Write::write_all(&mut file.create_stream("/PowerPoint Document").unwrap(), &stream).unwrap();
    let d = DeckDoc::open(&file.into_inner().into_inner()).unwrap();
    let texts: Vec<String> = d.text_shapes(0).unwrap().into_iter().map(|t| t.text).collect();
    assert_eq!(texts, ["Çiçek Ölçüsü", "İğne Şişesi ığüşöç"]);
}

#[test]
fn slide_fonts_the_phone_lacks_fall_back_to_a_face_with_turkish_letters() {
    // DeckCraft finds no installed fonts on Android (it looks in desktop folders) and the app is
    // built without the optional craft-fonts faces, so only its compiled-in face is there.
    let db = deckcraft_fonts::FontDb::with_font_dirs(Vec::new());
    for family in ["Calibri", "Calibri Light", "Times New Roman", "Arial", "Aptos", "Tahoma", "Comic Sans MS"] {
        for style in ["Regular", "Bold", "Italic"] {
            let face = db.document_face(family, style);
            for c in "İıŞşĞğÇçÖöÜü".chars() {
                assert_ne!(face.glyph_for(c), 0, "{family} {style} → {} has no {c}", face.family);
            }
        }
    }
}

#[test]
fn old_powerpoint_files_open_with_their_words() {
    // A .ppt built record by record ([MS-PPT]): a 10×7.5 inch deck, two slides and a note.
    let mut doc_atom = Vec::new();
    doc_atom.extend_from_slice(&5760i32.to_le_bytes());
    doc_atom.extend_from_slice(&4320i32.to_le_bytes());
    doc_atom.extend_from_slice(&[0u8; 32]);
    let persist = ppt_record(0, 0, 0x03F3, &[0u8; 20]);
    let mut slides = persist.clone();
    slides.extend(ppt_text(0, "Yıllık Değerlendirme", true));
    slides.extend(ppt_text(1, "Birinci madde\rİkinci madde", true));
    slides.extend(persist.clone());
    slides.extend(ppt_text(6, "Second slide", false));
    let mut notes = persist;
    notes.extend(ppt_text(2, "Süreyi kontrol et", true));
    let mut container = ppt_record(1, 0, 0x03E9, &doc_atom);
    container.extend(ppt_record(0x0F, 0, 0x0FF0, &slides));
    container.extend(ppt_record(0x0F, 2, 0x0FF0, &notes));
    let stream = ppt_record(0x0F, 0, 0x03E8, &container);
    let mut file = cfb::CompoundFile::create(std::io::Cursor::new(Vec::new())).unwrap();
    {
        use std::io::Write;
        let mut s = file.create_stream("/PowerPoint Document").unwrap();
        s.write_all(&stream).unwrap();
    }
    let bytes = file.into_inner().into_inner();

    let d = DeckDoc::open(&bytes).unwrap();
    assert_eq!(d.slide_count(), 2);
    assert_eq!(d.slide_size(), (720.0, 540.0));
    let first: Vec<String> = d.text_shapes(0).unwrap().into_iter().map(|t| t.text).collect();
    assert_eq!(first, ["Yıllık Değerlendirme", "Birinci madde\nİkinci madde"]);
    let second: Vec<String> = d.text_shapes(1).unwrap().into_iter().map(|t| t.text).collect();
    assert_eq!(second, ["Second slide"]);
    assert_eq!(d.notes(0).unwrap(), "Süreyi kontrol et");
    assert!(d.warnings().iter().any(|w| w.contains(".ppt")));
    assert!(d.render_slide(0, 0.5).is_ok());
}

#[test]
fn a_narrowed_table_grows_down_only_as_far_as_its_text_needs() {
    let mut d = DeckDoc::open(include_bytes!("../testdata/grouped-text.pptx")).unwrap();
    let t = d.objects(0).unwrap().into_iter().find(|o| o.kind == ObjectKind::Table).unwrap();
    d.set_cell_text(0, t.id, 0, 0, "Uzun bir hücre metni, dar sütunda birkaç satıra bölünür").unwrap();
    let before = d.objects(0).unwrap().into_iter().find(|o| o.id == t.id).unwrap();
    // Pulled narrower from a side, with the box as it is drawn.
    let narrow = |d: &mut DeckDoc, o: &SlideObject| d.set_object_box(0, o.id, o.x as f64, o.y as f64, o.w as f64 * 0.5, o.h as f64).unwrap();
    narrow(&mut d, &before);
    let after = d.objects(0).unwrap().into_iter().find(|o| o.id == t.id).unwrap();
    assert!((after.w - before.w * 0.5).abs() < 0.5, "{after:?}");
    // The frame is as tall as the table is drawn: the wrapped text made it taller.
    assert!(after.h >= before.h, "{after:?} vs {before:?}");
    // Asking again with the same width does not make it grow further.
    d.set_object_box(0, after.id, after.x as f64, after.y as f64, after.w as f64, after.h as f64).unwrap();
    let again = d.objects(0).unwrap().into_iter().find(|o| o.id == t.id).unwrap();
    assert!((again.h - after.h).abs() < 0.5, "{again:?} vs {after:?}");
}

#[test]
fn an_object_moves_to_another_slide_where_it_was() {
    let mut d = DeckDoc::open(include_bytes!("../testdata/grouped-text.pptx")).unwrap();
    let to = d.new_slide(0).unwrap();
    let id = d.add_text_box(0, "Taşınan kutu").unwrap();
    let before = d.objects(0).unwrap().into_iter().find(|o| o.id == id).unwrap();
    let new_id = d.move_object_to_slide(0, id, to).unwrap();
    assert!(!d.objects(0).unwrap().iter().any(|o| o.id == id));
    let after = d.objects(to).unwrap().into_iter().find(|o| o.id == new_id).unwrap();
    assert_eq!((after.x, after.y, after.w, after.h), (before.x, before.y, before.w, before.h));
    assert!(d.text_shapes(to).unwrap().iter().any(|s| s.text == "Taşınan kutu"));
    assert!(d.move_object_to_slide(0, new_id, 99).is_err());
    // One step back puts it where it was.
    assert!(d.undo());
    assert!(d.objects(0).unwrap().iter().any(|o| o.id == id));
}

/// The lossless-save corpus (scripts/office_corpus.py): every `*.pptx` in `MO_CORPUS_DIR` is
/// opened, " (düzenlendi)" is added to the first text on its first slide through the bridge's
/// editing and it is saved as `*.saved.pptx`, which the independent reader then compares with the
/// original. Nothing to do without the variable.
#[test]
fn corpus_round_trip() {
    let Ok(dir) = std::env::var("MO_CORPUS_DIR") else { return };
    let mut seen = 0;
    for entry in std::fs::read_dir(&dir).unwrap() {
        let path = entry.unwrap().path();
        let name = path.file_name().unwrap().to_string_lossy().into_owned();
        let Some(stem) = name.strip_suffix(".pptx").filter(|s| !s.ends_with(".saved")) else { continue };
        let mut doc = DeckDoc::open(&std::fs::read(&path).unwrap()).unwrap();
        let first = doc.text_shapes(0).unwrap().into_iter().find(|s| s.cell.is_none() && !s.text.is_empty()).expect("text on slide 1");
        doc.set_text(0, first.id, &format!("{} (düzenlendi)", first.text)).unwrap();
        std::fs::write(path.with_file_name(format!("{stem}.saved.pptx")), doc.save(&name).unwrap()).unwrap();
        std::fs::write(path.with_file_name(format!("{stem}.pptx.warnings.txt")), doc.warnings().join("\n")).unwrap();
        seen += 1;
    }
    assert!(seen > 0, "no .pptx in {dir}");
}

/// `bytes` (a zip) with entry `name` replaced by `data`, the other entries as they were.
pub(crate) fn with_entry(bytes: &[u8], name: &str, data: &[u8]) -> Vec<u8> {
    use std::io::{Read, Write};
    let mut zin = zip::ZipArchive::new(std::io::Cursor::new(bytes)).unwrap();
    let mut out = zip::ZipWriter::new(std::io::Cursor::new(Vec::new()));
    let opts = zip::write::SimpleFileOptions::default().compression_method(zip::CompressionMethod::Stored);
    let mut found = false;
    for i in 0..zin.len() {
        let mut f = zin.by_index(i).unwrap();
        let entry = f.name().to_string();
        let mut old = Vec::new();
        f.read_to_end(&mut old).unwrap();
        out.start_file(entry.as_str(), opts).unwrap();
        found |= entry == name;
        out.write_all(if entry == name { data } else { &old }).unwrap();
    }
    assert!(found, "no {name}");
    out.finish().unwrap().into_inner()
}

pub(crate) fn entry(bytes: &[u8], name: &str) -> Vec<u8> {
    use std::io::Read;
    let mut zin = zip::ZipArchive::new(std::io::Cursor::new(bytes)).unwrap();
    let mut out = Vec::new();
    zin.by_name(name).unwrap().read_to_end(&mut out).unwrap();
    out
}

/// DeckCraft reports only the slides it cannot read: a damaged master, layout or notes page is
/// left out, and a slide cut short is read up to the cut, without a word. Saving over the
/// original would make that loss permanent, so the deck is flagged.
#[test]
fn what_deckcraft_leaves_out_on_opening_is_flagged() {
    let pptx = sample_pptx();
    let whole = DeckDoc::open(&pptx).unwrap();
    assert!(!whole.opened_incomplete(), "{:?}", whole.warnings());

    let master = entry(&pptx, "ppt/slideMasters/slideMaster1.xml");
    let deck = DeckDoc::open(&with_entry(&pptx, "ppt/slideMasters/slideMaster1.xml", &master[..master.len() / 2])).unwrap();
    assert!(deck.warnings().is_empty(), "DeckCraft says nothing: {:?}", deck.warnings());
    assert!(deck.opened_incomplete());

    // Cut after a tag: the elements still open are closed and the slide shows what came before.
    let slide = entry(&pptx, "ppt/slides/slide2.xml");
    let cut = slide[..slide.len() * 2 / 3].iter().rposition(|&b| b == b'>').unwrap() + 1;
    let deck = DeckDoc::open(&with_entry(&pptx, "ppt/slides/slide2.xml", &slide[..cut])).unwrap();
    assert_eq!(deck.slide_count(), whole.slide_count(), "the cut slide is still shown");
    assert!(deck.warnings().is_empty(), "{:?}", deck.warnings());
    assert!(deck.opened_incomplete());

    // A slide that does not parse at all is one DeckCraft reports itself.
    let deck = DeckDoc::open(&with_entry(&pptx, "ppt/slides/slide2.xml", b"<p:sld")).unwrap();
    assert!(!deck.warnings().is_empty());
    assert!(deck.opened_incomplete());

    // Another format read into a PPTX model.
    assert!(DeckDoc::open(include_bytes!("../testdata/sample.odp")).unwrap().opened_incomplete());
    assert!(!DeckDoc::blank().unwrap().opened_incomplete());
}

/// The Turkish letters every slide font must draw.
const TURKISH: &str = "İıŞşĞğÇçÖöÜü";

#[test]
fn slide_fonts_resolve_to_the_app_s_bundled_faces_without_system_fonts() {
    // As on a phone: no font folder DeckCraft knows, no craft-fonts faces.
    let db = deckcraft_fonts::FontDb::with_font_dirs(Vec::new());
    let before = db.document_face("Calibri", "Bold");
    assert_eq!(before.family, deckcraft_fonts::LAST_RESORT_FAMILY, "without the bundled faces everything is Ubuntu Light");
    assert_eq!(crate::fonts::register(&db), 3, "Inter Regular, Medium and SemiBold");
    // (family, style asked for) → (weight at least). Everything draws in Inter, DeckCraft's
    // default family: the bundled faces go in unmodified (see src/fonts.rs on why the others don't).
    let cases = [
        ("Calibri", "Regular", 400.0),
        ("Calibri", "Bold", 600.0),
        ("Calibri", "Italic", 400.0),
        ("Calibri Light", "Regular", 400.0),
        ("Comic Sans MS", "Bold Italic", 600.0),
        ("Times New Roman", "Regular", 400.0),
        ("Times New Roman", "Bold", 600.0),
        ("Cambria", "Bold", 600.0),
        ("Courier New", "Regular", 400.0),
        ("Arial", "Regular", 400.0),
        ("Arial", "Bold", 600.0),
        ("Arial", "Italic", 400.0),
        ("Aptos", "Regular", 400.0),
        ("Tahoma", "Regular", 400.0),
    ];
    let bundled = wordcraft_fonts::bundled();
    let mut ids = std::collections::HashSet::new();
    for (family, style, weight) in cases {
        let face = db.document_face(family, style);
        assert_eq!(face.family, "Inter", "{family} {style} → {} {}", face.family, face.style);
        assert!(bundled.contains(&face.data()), "{family} {style}: the face is a bundled file, byte for byte");
        assert!(face.weight >= weight && face.weight < weight + 150.0, "{family} {style} → {} {} ({})", face.family, face.style, face.weight);
        let glyphs = deckcraft_fonts::shape(&face, TURKISH, &[], |c| c);
        assert_eq!(glyphs.len(), TURKISH.chars().count());
        assert!(glyphs.iter().all(|g| g.gid != 0), "{family} {style} → {} draws .notdef", face.family);
        ids.insert(face.id());
    }
    assert_eq!(ids.len(), 2, "Regular and SemiBold");
    // Registering again adds nothing.
    assert_eq!(crate::fonts::register(&db), 0);
}

/// The Office stand-in fonts the app ships as assets, read from the Android project.
pub(crate) fn office_font_assets() -> Vec<(String, Vec<u8>)> {
    let dir = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../../android/app/src/main/assets/fonts");
    let mut files: Vec<_> = std::fs::read_dir(&dir)
        .unwrap()
        .map(|e| e.unwrap().path())
        .filter(|p| p.extension().is_some_and(|e| e == "ttf"))
        .map(|p| (p.file_name().unwrap().to_string_lossy().into_owned(), std::fs::read(&p).unwrap()))
        .collect();
    files.sort();
    files
}

#[test]
fn office_fonts_shipped_as_assets_resolve_for_the_families_slides_name() {
    // As on a phone: no font folder DeckCraft knows, no craft-fonts faces; Inter as the app adds
    // it on opening, then the assets.
    let db = deckcraft_fonts::FontDb::with_font_dirs(Vec::new());
    crate::fonts::register(&db);
    let assets = office_font_assets();
    assert_eq!(assets.len(), 16, "{:?}", assets.iter().map(|a| &a.0).collect::<Vec<_>>());
    let files: Vec<Vec<u8>> = assets.iter().map(|a| a.1.clone()).collect();
    assert_eq!(crate::fonts::register_files(&db, &files), 16);
    assert_eq!(crate::fonts::register_files(&db, &files), 0, "registering again adds nothing");
    // Another family's file is refused: it could take over a name DeckCraft resolves.
    assert_eq!(crate::fonts::register_files(&db, &[wordcraft_fonts::bundled()[0].to_vec()]), 0);
    // (family, style asked for) → (family, style, file) drawn.
    let cases = [
        ("Calibri", "Regular", "Carlito", "Regular", "Carlito-Regular.ttf"),
        ("Calibri", "Bold", "Carlito", "Bold", "Carlito-Bold.ttf"),
        ("Calibri", "Italic", "Carlito", "Italic", "Carlito-Italic.ttf"),
        ("Calibri", "Bold Italic", "Carlito", "Bold Italic", "Carlito-BoldItalic.ttf"),
        ("Calibri Light", "Regular", "Carlito", "Regular", "Carlito-Regular.ttf"),
        ("Cambria", "Regular", "Caladea", "Regular", "Caladea-Regular.ttf"),
        ("Cambria", "Bold", "Caladea", "Bold", "Caladea-Bold.ttf"),
        ("Arial", "Regular", "Liberation Sans", "Regular", "LiberationSans-Regular.ttf"),
        ("Arial", "Bold Italic", "Liberation Sans", "Bold Italic", "LiberationSans-BoldItalic.ttf"),
        ("Helvetica", "Bold", "Liberation Sans", "Bold", "LiberationSans-Bold.ttf"),
        ("Times New Roman", "Regular", "Liberation Serif", "Regular", "LiberationSerif-Regular.ttf"),
        ("Times New Roman", "Italic", "Liberation Serif", "Italic", "LiberationSerif-Italic.ttf"),
        ("Times New Roman", "Bold", "Liberation Serif", "Bold", "LiberationSerif-Bold.ttf"),
        ("Times New Roman TUR", "Regular", "Liberation Serif", "Regular", "LiberationSerif-Regular.ttf"),
        // A family the phone lacks and that has no stand-in draws in Calibri, as in PowerPoint.
        ("Tahoma", "Regular", "Carlito", "Regular", "Carlito-Regular.ttf"),
        ("Comic Sans MS", "Bold", "Carlito", "Bold", "Carlito-Bold.ttf"),
    ];
    for (family, style, want, want_style, file) in cases {
        let face = db.document_face(family, style);
        assert_eq!((face.family.as_str(), face.style.as_str()), (want, want_style), "{family} {style}");
        let shipped = &assets.iter().find(|a| a.0 == file).unwrap().1;
        assert!(face.data() == shipped.as_slice(), "{family} {style}: drawn from {file}, byte for byte");
        let glyphs = deckcraft_fonts::shape(&face, TURKISH, &[], |c| c);
        assert_eq!(glyphs.len(), TURKISH.chars().count());
        assert!(glyphs.iter().all(|g| g.gid != 0), "{family} {style} → {want} draws .notdef");
    }
    // Office's cloud fonts and Courier New keep DeckCraft's own fallback (Liberation Mono and
    // Aptos are not shipped).
    assert_eq!(db.document_face("Aptos", "Regular").family, "Inter");
    assert_eq!(db.document_face("Courier New", "Regular").family, "Inter");
}

#[test]
fn office_stand_ins_keep_the_office_fonts_advance_widths() {
    let db = deckcraft_fonts::FontDb::with_font_dirs(Vec::new());
    let files: Vec<Vec<u8>> = office_font_assets().into_iter().map(|a| a.1).collect();
    crate::fonts::register_files(&db, &files);
    // Advance widths in units of a 2048-unit em, as the Office fonts' `hmtx` tables give them
    // (Arial and Times New Roman from their published metrics, Calibri likewise): the stand-ins
    // are drawn to the same widths, so a line breaks at the same word.
    type Widths = &'static [(char, f64)];
    let cases: [(&str, &str, Widths); 4] = [
        ("Arial", "Regular", &[(' ', 569.0), ('a', 1139.0), ('i', 455.0), ('m', 1706.0), ('H', 1479.0), ('W', 1933.0), ('0', 1139.0)]),
        ("Arial", "Bold", &[(' ', 569.0), ('a', 1139.0), ('i', 569.0), ('m', 1821.0), ('H', 1479.0), ('0', 1139.0)]),
        ("Times New Roman", "Regular", &[(' ', 512.0), ('a', 909.0), ('i', 569.0), ('m', 1593.0), ('H', 1479.0), ('W', 1933.0), ('0', 1024.0)]),
        ("Calibri", "Regular", &[(' ', 463.0), ('a', 981.0), ('i', 470.0), ('0', 1038.0)]),
    ];
    for (family, style, widths) in cases {
        let face = db.document_face(family, style);
        assert_eq!(face.units_per_em(), 2048.0, "{family} → {}", face.family);
        for (c, w) in widths {
            assert_eq!(face.advance(face.glyph_for(*c)), *w, "{family} {style} → {} {}: {c:?}", face.family, face.style);
        }
    }
    // A Turkish line at 18 pt is as wide in Carlito as in Calibri, letter for letter: the Turkish
    // letters take the widths of their base letters (İ as I, ş as s…), as in Calibri.
    let carlito = db.document_face("Calibri", "Regular");
    let width = |face: &deckcraft_fonts::FontFace, s: &str| s.chars().map(|c| face.advance(face.glyph_for(c))).sum::<f64>();
    assert_eq!(width(&carlito, "İıŞşĞğÇçÖöÜü"), width(&carlito, "IıSsGgCcOoUu"));
    let line = "Toplantı Çarşamba günü İstanbul'da";
    let pt = width(&carlito, line) * 18.0 / 2048.0;
    assert!(pt > 200.0 && pt < 300.0, "{pt}");
}

#[test]
fn slide_text_lays_out_in_bold_and_italic_faces() {
    use deckcraft_model::text::{Paragraph, Run, RunProps, TextBody};
    let d = DeckDoc::blank().unwrap();
    let props = |font: &str, bold: bool, italic: bool| RunProps {
        font: Some(font.into()),
        bold: Some(bold),
        italic: Some(italic),
        size: Some(24.0),
        ..Default::default()
    };
    let runs = [
        ("Calibri ", props("Calibri", false, false)),
        ("Çağrı Işık ", props("Calibri", true, false)),
        ("Şişli Göğüs ", props("Times New Roman", false, false)),
        ("İstanbul Üsküdar", props("Arial", false, true)),
    ];
    let body = TextBody {
        paragraphs: vec![Paragraph { runs: runs.iter().map(|(t, p)| Run::with(*t, p.clone())).collect(), ..Default::default() }],
        ..Default::default()
    };
    let shape =
        deckcraft_model::Shape { xfrm: Some(deckcraft_model::Xfrm::new(0.0, 0.0, 900.0, 400.0)), text: Some(body.clone()), ..Default::default() };
    let ctx = deckcraft_model::resolve::Ctx::for_slide(&d.pres, &d.pres.slides[0]).unwrap();
    let opts = deckcraft_text::Opts {
        rect: deckcraft_model::Rect::new(0.0, 0.0, 900.0, 400.0),
        fields: &deckcraft_text::NoFields,
        prompt_color: None,
        no_shrink: true,
    };
    let laid = deckcraft_text::layout(&ctx, &shape, &body, &opts);
    let text: String = runs.iter().map(|(t, _)| *t).collect();
    let chars: Vec<char> = text.chars().collect();
    // Where each run starts, in characters of the paragraph.
    let mut starts = Vec::new();
    let mut n = 0;
    for (t, _) in &runs {
        starts.push(n);
        n += t.chars().count();
    }
    let run_of = |ch: usize| starts.iter().rposition(|s| *s <= ch).unwrap();
    let mut faces = std::collections::HashSet::new();
    let mut seen = [false; 4];
    for r in &laid.runs {
        for ((gid, _, _), (ch, c)) in r.glyphs.iter().zip(&r.cells) {
            assert_eq!(chars[*ch], *c);
            if c.is_whitespace() {
                continue;
            }
            assert_ne!(*gid, 0, "{c} drawn as .notdef in {}", r.face.family);
            let i = run_of(*ch);
            seen[i] = true;
            match i {
                1 => assert!(r.face.weight >= 600.0 || r.fake_bold, "bold Calibri in {} {}", r.face.family, r.face.style),
                3 => assert!(r.face.italic || r.fake_italic, "italic Arial in {} {}", r.face.family, r.face.style),
                _ => {}
            }
            faces.insert((r.face.family.clone(), r.face.style.clone()));
        }
    }
    assert_eq!(seen, [true; 4], "every run is laid out");
    assert!(faces.len() >= 2, "{faces:?}");
    assert!(faces.iter().all(|(f, _)| f != deckcraft_fonts::LAST_RESORT_FAMILY), "{faces:?}");
}

/// Fill (Dolgu) shows on every kind of object the slide bar offers it for: a placeholder, a
/// drawn shape, a text box, a group (its shapes) and a table (its cells); "no fill" clears it,
/// and it is written to the saved slide. A picture has nothing to fill: an error, not silence.
#[test]
fn fill_shows_on_shapes_text_boxes_groups_and_tables() {
    let mut d = DeckDoc::open(include_bytes!("../testdata/grouped-text.pptx")).unwrap();
    let shape = d.add_shape(0, "rect", 0x0070C0).unwrap();
    let text_box = d.add_text_box(0, "Merhaba").unwrap();
    // A group (4, a text box inside) and a table (6) only lie under the others' boxes in part,
    // so each is looked at a few points inside its top left corner.
    let pixel = |d: &DeckDoc, id: u32| {
        let o = d.objects(0).unwrap().into_iter().find(|o| o.id == id).unwrap();
        let r = d.render_slide(0, 1.0).unwrap();
        let (x, y) = ((o.x + 3.0) as u32, (o.y + 3.0) as u32);
        let p = &r.pixels[((y * r.width + x) * 4) as usize..][..4];
        [p[0], p[1], p[2]]
    };
    let ids = [2, shape, text_box, 4, 6];
    for id in ids {
        d.style_object(0, id, ObjectStyle::Fill(Some(0xFF0000))).unwrap();
        assert_eq!(pixel(&d, id), [255, 0, 0], "object {id} filled red");
    }
    let bytes = d.save("x.pptx").unwrap();
    let xml = String::from_utf8(entry(&bytes, "ppt/slides/slide1.xml")).unwrap();
    // Title, shape, text box, the grouped text box and the table's four cells.
    assert!(xml.matches(r#"<a:solidFill><a:srgbClr val="FF0000"/></a:solidFill>"#).count() >= 8, "{xml}");
    let mut saved = DeckDoc::open(&bytes).unwrap();
    for id in ids {
        assert_eq!(pixel(&saved, id), [255, 0, 0], "object {id} red after saving");
        saved.style_object(0, id, ObjectStyle::Fill(None)).unwrap();
    }
    // Cleared: the title and the group show the white page again.
    assert_eq!(pixel(&saved, 2), [255, 255, 255]);
    assert_eq!(pixel(&saved, 4), [255, 255, 255]);
    let xml = String::from_utf8(entry(&saved.save("y.pptx").unwrap(), "ppt/slides/slide1.xml")).unwrap();
    assert!(!xml.contains("FF0000"), "{xml}");

    let mut png = Vec::new();
    {
        let mut enc = png::Encoder::new(&mut png, 1, 1);
        enc.set_color(png::ColorType::Rgba);
        enc.write_header().unwrap().write_image_data(&[0, 0, 255, 255]).unwrap();
    }
    let pic = saved.add_picture(0, png, 1, 1).unwrap();
    assert!(saved.style_object(0, pic, ObjectStyle::Fill(Some(0xFF0000))).is_err());
}

/// The colour drawn a few points inside cell (`row`, `col`) of the 2×2 table (object 6, 3 inches
/// wide at (5, 6) inches) on grouped-text.pptx's slide: row 0 at its top, row 1 at its bottom
/// (the header row grows with its text).
pub(crate) fn table_cell_pixel(d: &DeckDoc, row: u32, col: u32) -> [u8; 3] {
    let o = d.objects(0).unwrap().into_iter().find(|o| o.id == 6).unwrap();
    let r = d.render_slide(0, 1.0).unwrap();
    let y = if row == 0 { o.y + 4.0 } else { o.y + o.h - 4.0 };
    let (x, y) = (360 + col * 108 + 4, y as u32);
    let p = &r.pixels[((y * r.width + x) * 4) as usize..][..4];
    [p[0], p[1], p[2]]
}

/// Tables keep the colours of their style: Office's built-in "Medium Style 2 - Accent 1" (the
/// python-pptx default, referenced by GUID only), another built-in referenced the same way, and a
/// style the file defines in `tableStyles.xml`, as PowerPoint writes the ones it uses.
#[test]
fn table_styles_from_the_file_are_drawn_in_their_colours() {
    let deck = include_bytes!("../testdata/grouped-text.pptx");
    // The theme's accent 1 is 4F81BD: a header row in it, the first body row in a light tint.
    let d = DeckDoc::open(deck).unwrap();
    assert_eq!(table_cell_pixel(&d, 0, 0), [0x4F, 0x81, 0xBD]);
    let body = table_cell_pixel(&d, 1, 0);
    assert!(body[2] > body[0] && body[0] > 0xB0, "a light blue band: {body:?}");

    let slide = String::from_utf8(entry(deck, "ppt/slides/slide1.xml")).unwrap();
    // Medium Style 2 - Accent 3 (accent 3 is 9BBB59), not defined in the file.
    let accent3 = slide.replace("{5C22544A-7EE6-4342-B048-85BDC9FD1C3A}", "{F5AB1C69-6EDB-4FF4-983F-18BD219EF322}");
    let d = DeckDoc::open(&with_entry(deck, "ppt/slides/slide1.xml", accent3.as_bytes())).unwrap();
    assert_eq!(table_cell_pixel(&d, 0, 0), [0x9B, 0xBB, 0x59]);

    // A style of the file's own: header row in accent 6 (F79646), the rest in accent 2 (C0504D).
    let own = "{8EC20E35-A176-4012-BC5E-935CFFF8708E}";
    let styles = format!(
        r#"<?xml version="1.0" encoding="UTF-8" standalone="yes"?><a:tblStyleLst xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" def="{own}"><a:tblStyle styleId="{own}" styleName="Kendi stilim"><a:wholeTbl><a:tcStyle><a:fill><a:solidFill><a:schemeClr val="accent2"/></a:solidFill></a:fill></a:tcStyle></a:wholeTbl><a:firstRow><a:tcStyle><a:fill><a:solidFill><a:schemeClr val="accent6"/></a:solidFill></a:fill></a:tcStyle></a:firstRow></a:tblStyle></a:tblStyleLst>"#
    );
    let defined = with_entry(deck, "ppt/tableStyles.xml", styles.as_bytes());
    let defined = with_entry(&defined, "ppt/slides/slide1.xml", slide.replace("{5C22544A-7EE6-4342-B048-85BDC9FD1C3A}", own).as_bytes());
    let mut d = DeckDoc::open(&defined).unwrap();
    assert_eq!(table_cell_pixel(&d, 0, 0), [0xF7, 0x96, 0x46]);
    assert_eq!(table_cell_pixel(&d, 1, 1), [0xC0, 0x50, 0x4D]);
    // Saved, the definition and the reference stay.
    let saved = d.save("x.pptx").unwrap();
    assert!(String::from_utf8(entry(&saved, "ppt/tableStyles.xml")).unwrap().contains("Kendi stilim"));
    assert!(String::from_utf8(entry(&saved, "ppt/slides/slide1.xml")).unwrap().contains(own));
}

/// "Table style" gives a table one of Office's built-in styles in a theme colour: drawn at once,
/// written as the style's GUID with the header and banded rows on and its definition under
/// Office's own name (no engine name in the file), and drawn the same after reopening. Cell fills
/// the table had cover a style, so they go; undo brings them back.
#[test]
fn a_table_style_from_the_picker_is_drawn_saved_and_reopened() {
    let mut d = DeckDoc::open(include_bytes!("../testdata/grouped-text.pptx")).unwrap();
    let choices = d.table_style_choices(0, Some(6)).unwrap();
    assert_eq!(choices.len(), TABLE_STYLES.len());
    let m3 = choices.iter().find(|c| c.id == "medium2-accent3").unwrap();
    assert_eq!((m3.color, m3.name.as_str(), m3.family.as_str(), m3.accent), (0x9BBB59, "Medium Style 2 - Accent 3", "medium2", 3));
    d.style_object(0, 6, ObjectStyle::Fill(Some(0xFF0000))).unwrap();
    assert_eq!(table_cell_pixel(&d, 0, 0), [255, 0, 0]);

    d.set_table_style(0, 6, "medium2-accent3").unwrap();
    assert_eq!(table_cell_pixel(&d, 0, 0), [0x9B, 0xBB, 0x59]);
    let band = table_cell_pixel(&d, 1, 0);
    assert!(band != [255, 0, 0] && band[1] > band[2] && band[0] > 0xB0, "a light green band: {band:?}");

    let bytes = d.save("x.pptx").unwrap();
    let slide = String::from_utf8(entry(&bytes, "ppt/slides/slide1.xml")).unwrap();
    assert!(slide.contains("<a:tableStyleId>{F5AB1C69-6EDB-4FF4-983F-18BD219EF322}</a:tableStyleId>"), "{slide}");
    assert!(slide.contains(r#"firstRow="1""#) && slide.contains(r#"bandRow="1""#), "{slide}");
    assert!(!slide.contains("FF0000"), "{slide}");
    let styles = String::from_utf8(entry(&bytes, "ppt/tableStyles.xml")).unwrap();
    assert!(styles.contains(r#"<a:tblStyle styleId="{F5AB1C69-6EDB-4FF4-983F-18BD219EF322}" styleName="Medium Style 2 - Accent 3">"#), "{styles}");
    assert!(!styles.to_ascii_lowercase().contains("craft"), "{styles}");
    // The model itself keeps the id DeckCraft draws from: saving again writes the same.
    assert_eq!(d.save("y.pptx").unwrap().len(), bytes.len());

    let again = DeckDoc::open(&bytes).unwrap();
    assert_eq!(table_cell_pixel(&again, 0, 0), [0x9B, 0xBB, 0x59]);
    assert_eq!(table_cell_pixel(&again, 1, 0), band);

    assert!(d.undo());
    assert_eq!(table_cell_pixel(&d, 0, 0), [255, 0, 0]);
    assert!(d.set_table_style(0, 6, "no-such-style").is_err());
    assert!(d.set_table_style(0, 2, "medium2-accent1").is_err(), "the title is not a table");
}
