use super::*;

/// A PDF of `n` A4 pages reading "Sayfa 1" … "Sayfa n", from the spreadsheet's PDF writer.
pub(crate) fn pdf(n: usize, label: &str) -> Vec<u8> {
    let mut d = gridcraft_pdf::PdfDoc::new();
    for i in 1..=n {
        let p = d.add_page(595.0, 842.0);
        p.text(72.0, 100.0, 14.0, gridcraft_pdf::Font::Helvetica, [0, 0, 0], &format!("{label} {i}"));
    }
    d.finish()
}

fn reopened(bytes: Vec<u8>) -> PdfDoc {
    PdfDoc::open(bytes, None).unwrap()
}

#[test]
fn rotates_deletes_and_moves_pages() {
    let mut doc = PdfDoc::open(pdf(4, "Sayfa"), None).unwrap();
    assert_eq!(doc.page_count().unwrap(), 4);
    doc.rotate(&[1], 90).unwrap();
    assert_eq!(doc.rotation(1).unwrap(), 90);
    doc.delete(&[0]).unwrap();
    assert_eq!(doc.page_count().unwrap(), 3);
    // The rotated page (was 2nd) is now first; move it to the end.
    assert_eq!(doc.rotation(0).unwrap(), 90);
    doc.move_pages(&[0], 2).unwrap();
    assert_eq!(doc.rotation(2).unwrap(), 90);
    let saved = reopened(doc.save().unwrap());
    assert_eq!(saved.page_count().unwrap(), 3);
    assert_eq!(saved.rotation(2).unwrap(), 90);
}

#[test]
fn never_deletes_every_page() {
    let mut doc = PdfDoc::open(pdf(2, "Sayfa"), None).unwrap();
    assert!(doc.delete(&[0, 1]).is_err());
    assert_eq!(doc.page_count().unwrap(), 2);
}

#[test]
fn combines_files_and_extracts_pages() {
    let mut doc = PdfDoc::open(pdf(2, "Birinci"), None).unwrap();
    doc.append(pdf(3, "İkinci"), None).unwrap();
    assert_eq!(doc.page_count().unwrap(), 5);
    let part = reopened(doc.extract(&[4, 0]).unwrap());
    assert_eq!(part.page_count().unwrap(), 2);
    // The source is untouched.
    assert_eq!(doc.page_count().unwrap(), 5);
    assert!(doc.extract(&[9]).is_err());
}

#[test]
fn bad_input_is_an_error() {
    assert!(matches!(PdfDoc::open(b"%PDF-1.7 broken".to_vec(), None), Err(PdfError::Open(_))));
}

/// `bytes` with the `startxref` offset pointing at the start of the file instead of the index.
fn broken_xref_offset(mut bytes: Vec<u8>) -> Vec<u8> {
    let at = bytes.windows(9).rposition(|w| w == b"startxref").expect("startxref") + 9;
    let digits = bytes[at..].iter().skip_while(|b| b.is_ascii_whitespace()).take_while(|b| b.is_ascii_digit()).count();
    let start = at + bytes[at..].iter().take_while(|b| b.is_ascii_whitespace()).count();
    assert!(digits > 0);
    // Same length, so nothing else moves: "0000…" leads to the %PDF- header, not an index.
    for b in &mut bytes[start..start + digits] {
        *b = b'0';
    }
    bytes
}

#[test]
fn tells_what_opening_a_damaged_file_repaired() {
    assert!(reopened(pdf(2, "Sayfa")).open_notes().is_empty(), "a sound file needs no repair");
    let doc = reopened(broken_xref_offset(pdf(2, "Sayfa")));
    assert!(!doc.open_notes().is_empty(), "the broken index offset is reported");
    assert!(doc.open_notes().iter().any(|l| l.contains("rebuilt cross-reference index")), "{:?}", doc.open_notes());
    // The repaired document still has its pages, and what is saved from it needs no repair.
    assert_eq!(doc.page_count().unwrap(), 2);
    let saved = reopened(doc.save().unwrap());
    assert!(saved.open_notes().is_empty(), "{:?}", saved.open_notes());
    assert_eq!(saved.page_count().unwrap(), 2);
}

#[test]
fn a_missing_header_is_reported_and_later_edits_do_not_add_notes() {
    let bytes = pdf(1, "Sayfa");
    let at = bytes.windows(5).position(|w| w == b"%PDF-").unwrap();
    let mut headerless = bytes.clone();
    headerless[at..at + 5].copy_from_slice(b"%XXX-");
    let mut doc = reopened(headerless);
    let notes = doc.open_notes().to_vec();
    assert!(notes.iter().any(|l| l.contains("header")), "{notes:?}");
    doc.rotate(&[0], 90).unwrap();
    assert_eq!(doc.open_notes(), &notes[..]);
}

#[test]
fn signs_a_page_where_it_was_drawn() {
    let mut doc = PdfDoc::open(pdf(2, "Sayfa"), None).unwrap();
    // A small zigzag near the bottom right of the second page.
    doc.sign(1, &[vec![[0.6, 0.8], [0.7, 0.85], [0.8, 0.8]], vec![]]).unwrap();
    let saved = reopened(doc.save().unwrap());
    let found = pdfcraft_annot::summaries(&saved.doc);
    assert_eq!(found.len(), 1);
    let s = &found[0];
    assert_eq!((s.page, s.subtype.as_str()), (1, "Ink"));
    // 0.6–0.8 of 595 wide, 0.8–0.85 down an 842 high page (y up), plus the stroke's width.
    let [x0, y0, x1, y1] = s.rect;
    assert!((350.0..357.0).contains(&x0) && (476.0..483.0).contains(&x1), "{:?}", s.rect);
    assert!((120.0..127.0).contains(&y0) && (165.0..172.0).contains(&y1), "{:?}", s.rect);
    assert!(doc.sign(0, &[vec![]]).is_err());
    assert!(doc.sign(5, &[vec![[0.5, 0.5]]]).is_err());
}

#[test]
fn display_fractions_follow_the_page_rotation() {
    let crop = [0.0, 0.0, 100.0, 200.0];
    // The displayed top left corner, for each /Rotate.
    assert_eq!(user_point(crop, 0, [0.0, 0.0]), [0.0, 200.0]);
    assert_eq!(user_point(crop, 90, [0.0, 0.0]), [0.0, 0.0]);
    assert_eq!(user_point(crop, 180, [0.0, 0.0]), [100.0, 0.0]);
    assert_eq!(user_point(crop, 270, [0.0, 0.0]), [100.0, 200.0]);
    assert_eq!(user_point(crop, -90, [1.0, 1.0]), [0.0, 0.0]);
}

#[test]
fn protects_with_a_password_and_shows_without_one() {
    let mut doc = PdfDoc::open(pdf(2, "Gizli"), None).unwrap();
    assert!(!doc.is_protected());
    assert!(doc.protect("", [7; 32]).is_err());
    doc.protect("şifre123", [7; 32]).unwrap();
    assert!(doc.is_protected());
    let locked = doc.save().unwrap();
    assert_eq!(PdfDoc::open(locked.clone(), None).err(), Some(PdfError::NeedsPassword));
    assert_eq!(PdfDoc::open(locked.clone(), Some("yanlış")).err(), Some(PdfError::WrongPassword));
    let mut opened = PdfDoc::open(locked, Some("şifre123")).unwrap();
    assert!(opened.is_protected() && !opened.is_restricted());
    // The on-screen copy needs no password; pages taken out keep it.
    assert_eq!(reopened(opened.display_copy().unwrap()).page_count().unwrap(), 2);
    assert_eq!(PdfDoc::open(opened.extract(&[1]).unwrap(), None).err(), Some(PdfError::NeedsPassword));
    opened.rotate(&[0], 90).unwrap();
    opened.unprotect().unwrap();
    let open = reopened(opened.save().unwrap());
    assert!(!open.is_protected());
    assert_eq!(open.rotation(0).unwrap(), 90);
}

#[test]
fn respects_the_owners_restrictions() {
    let mut cos = Document::open(Arc::new(pdf(1, "Kısıtlı"))).unwrap();
    let params = pdfcraft_cos::NewEncryption {
        algorithm: pdfcraft_cos::Algorithm::Aes128,
        user_password: "",
        owner_password: "sahip",
        permissions: -4 & !(1 << 3), // no modifying
        encrypt_metadata: true,
        seed: [3; 32],
    };
    cos.set_encryption(&params).unwrap();
    let bytes = pdfcraft_cos::write_full(&cos, &SaveOptions::default()).unwrap();
    // An empty user password opens it at once, with the restrictions.
    let mut doc = PdfDoc::open(bytes.clone(), None).unwrap();
    assert!(doc.is_restricted());
    assert!(doc.rotate(&[0], 90).is_err());
    assert!(doc.unprotect().is_err());
    assert_eq!(reopened(doc.display_copy().unwrap()).page_count().unwrap(), 1);
    // The owner's password lifts them.
    let mut owner = PdfDoc::open(bytes, Some("sahip")).unwrap();
    assert!(!owner.is_restricted());
    owner.rotate(&[0], 90).unwrap();
}

#[test]
fn compresses_a_photo_heavy_file() {
    // A 1500 × 1500 px picture in a 200 pt box (540 ppi), written uncompressed.
    let mut d = gridcraft_pdf::PdfDoc::new();
    let p = d.add_page(595.0, 842.0);
    let n = 1500u32;
    let rgba: Vec<u8> = (0..n * n).flat_map(|i| [(i % n) as u8, (i / n) as u8, ((i * 7) % 251) as u8, 255]).collect();
    p.image_rgba(gridcraft_pdf::Rect::new(100.0, 100.0, 200.0, 200.0), &rgba, [n, n]);
    let big = d.finish();
    let doc = PdfDoc::open(big.clone(), None).unwrap();
    let small = doc.compress(false).unwrap();
    let smaller = doc.compress(true).unwrap();
    assert!(small.len() * 5 < big.len(), "{} → {}", big.len(), small.len());
    assert!(smaller.len() <= small.len());
    assert_eq!(reopened(small).page_count().unwrap(), 1);
}
#[test]
fn fills_a_form_with_turkish_letters() {
    use pdfcraft_forms as f;
    let mut doc = PdfDoc::open(pdf(1, "Form"), None).unwrap();
    assert!(doc.fields().is_empty());
    f::add_field(&mut doc.doc, 0, [72.0, 600.0, 400.0, 630.0], &f::NewField::Text { multiline: false }, Some("ad")).unwrap();
    f::add_field(&mut doc.doc, 0, [72.0, 560.0, 400.0, 590.0], &f::NewField::Text { multiline: false }, Some("il")).unwrap();
    f::add_field(&mut doc.doc, 0, [72.0, 520.0, 92.0, 540.0], &f::NewField::CheckBox, Some("onay")).unwrap();
    doc.set_text("ad", "Şükrü Güneş İĞDIR ığüşöç").unwrap();
    doc.set_text("il", "Ankara").unwrap();
    doc.set_check("onay", true).unwrap();
    assert!(doc.set_text("yok", "x").is_err());
    let saved = reopened(doc.save().unwrap());
    let fields = saved.fields();
    let by = |n: &str| fields.iter().find(|x| x.name == n).unwrap().clone();
    assert_eq!(by("ad").value, "Şükrü Güneş İĞDIR ığüşöç");
    assert_eq!((by("ad").kind, by("ad").page), (FieldKind::Text, Some(0)));
    assert_eq!(by("onay").kind, FieldKind::CheckBox);
    assert!(!by("onay").value.is_empty());
    if let Ok(path) = std::env::var("DUMP") {
        std::fs::write(path, saved.save().unwrap()).unwrap();
    }
    // Drawn by us in the embedded font, not left for the viewer to draw.
    assert!(!pdfcraft_forms::need_appearances(&saved.doc));
    let da = |n: &str| pdfcraft_forms::fields(&saved.doc).into_iter().find(|x| x.name == n).unwrap().da;
    assert!(da("ad").contains("/MoTr"), "{}", da("ad"));
    assert!(!da("il").contains("/MoTr"), "plain text keeps its font");
}

#[test]
fn draws_highlights_notes_and_undoes_only_its_own() {
    let mut doc = PdfDoc::open(pdf(1, "Not"), None).unwrap();
    // A comment the file already had stays whatever is undone.
    doc.sign(0, &[vec![[0.1, 0.1], [0.2, 0.2]]]).unwrap();
    let mut doc = reopened(doc.save().unwrap());
    assert!(!doc.undo_annotation().unwrap());
    doc.draw(0, &[vec![[0.1, 0.5], [0.9, 0.5]]], [1.0, 0.9, 0.0], 12.0, 0.4).unwrap();
    doc.note(0, [0.5, 0.3], "Şunu kontrol et: ığüşöç İ").unwrap();
    let kinds = |d: &PdfDoc| {
        let mut k = pdfcraft_annot::summaries(&d.doc).into_iter().map(|s| s.subtype).collect::<Vec<_>>();
        k.sort();
        k
    };
    assert_eq!(kinds(&doc), ["Ink", "Ink", "Text"]);
    let saved = reopened(doc.save().unwrap());
    let note = pdfcraft_annot::summaries(&saved.doc).into_iter().find(|s| s.subtype == "Text").unwrap();
    assert_eq!(note.contents.as_deref(), Some("Şunu kontrol et: ığüşöç İ"));
    assert!(doc.undo_annotation().unwrap());
    assert!(doc.undo_annotation().unwrap());
    assert!(!doc.undo_annotation().unwrap());
    // The note's popup goes with it.
    assert_eq!(kinds(&doc), ["Ink"]);
    let page = pdfcraft_annot::page_refs(&doc.doc).unwrap()[0];
    let annots = doc.doc.get(page).as_dict().and_then(|d| d.get(b"Annots").cloned()).map(|a| doc.doc.resolve(&a).as_array().map_or(0, Vec::len));
    assert_eq!(annots, Some(1));
}

/// A page with personal data on it, as a spreadsheet PDF would carry it.
fn personal() -> Vec<u8> {
    let mut d = gridcraft_pdf::PdfDoc::new();
    let p = d.add_page(595.0, 842.0);
    let lines = [
        "Ad Soyad: Şule Yılmaz",
        "TC Kimlik No: 10000000146",
        "IBAN: TR33 0006 1005 1978 6457 8413 26",
        "Telefon: 0532 123 45 67",
        "E-posta: sule@ornek.com.tr",
        "İSTANBUL",
    ];
    for (i, l) in lines.iter().enumerate() {
        p.text(72.0, 100.0 + 24.0 * i as f32, 12.0, gridcraft_pdf::Font::Helvetica, [0, 0, 0], l);
    }
    d.finish()
}

#[test]
fn finds_text_on_pages_ignoring_turkish_i() {
    let mut doc = PdfDoc::open(personal(), None).unwrap();
    let hits = doc.find_text("istanbul", 10).unwrap();
    assert_eq!(hits.len(), 1);
    let r = hits[0].rects[0];
    // x from 72 pt of 595, y around the 6th line (220 pt of 842, y down).
    assert!((0.11..0.13).contains(&r[0]) && r[1] > 0.22 && r[3] < 0.28, "{r:?}");
    assert_eq!(doc.find_text("yilmaz", 10).unwrap().len(), 1);
    assert!(doc.page_text(0).unwrap().contains("Şule Yılmaz"));
}

#[test]
fn blacks_out_personal_data_for_good() {
    let mut doc = PdfDoc::open(personal(), None).unwrap();
    let marked = doc.mark_redactions(&[Sensitive::TurkishId, Sensitive::Iban, Sensitive::Phone, Sensitive::Email], &["Şule".into()]).unwrap();
    assert_eq!(marked.len(), 5);
    assert_eq!(doc.redaction_marks(), 5);
    let mut undone = PdfDoc::open(doc.save().unwrap(), None).unwrap();
    assert_eq!(undone.clear_redaction_marks().unwrap(), 5);
    assert_eq!(undone.redaction_marks(), 0);
    assert!(undone.page_text(0).unwrap().contains("10000000146"));
    // Marked only: the text is still there until applied.
    assert!(doc.page_text(0).unwrap().contains("10000000146"));
    assert_eq!(doc.apply_redactions().unwrap(), 5);
    if let Ok(path) = std::env::var("DUMP") {
        std::fs::write(path, doc.save().unwrap()).unwrap();
    }
    let mut saved = reopened(doc.save().unwrap());
    let text = saved.page_text(0).unwrap();
    for gone in ["10000000146", "TR33", "0532", "sule@ornek", "Şule"] {
        assert!(!text.contains(gone), "{gone} still in {text:?}");
    }
    assert!(text.contains("Yılmaz") && text.contains("İSTANBUL"), "{text:?}");
    assert_eq!(saved.redaction_marks(), 0);
}

#[test]
fn redacts_all_58_ids_after_reopening_marks() {
    // Synthetic checksum-valid numbers, not a corpus of real people's identities.
    let ids: Vec<String> = (100_000_000..100_000_058)
        .map(|seed| {
            let prefix = seed.to_string();
            let digits: Vec<i32> = prefix.bytes().map(|b| i32::from(b - b'0')).collect();
            let odd: i32 = digits.iter().step_by(2).sum();
            let even: i32 = digits.iter().skip(1).step_by(2).sum();
            let tenth = (7 * odd - even).rem_euclid(10);
            let last = (digits.iter().sum::<i32>() + tenth) % 10;
            format!("{prefix}{tenth}{last}")
        })
        .collect();
    let mut pdf = gridcraft_pdf::PdfDoc::new();
    for chunk in ids.chunks(20) {
        let page = pdf.add_page(595.0, 842.0);
        page.text(72.0, 50.0, 12.0, gridcraft_pdf::Font::Helvetica, [0, 0, 0], "KEEP THIS TEXT");
        for (row, id) in chunk.iter().enumerate() {
            let shown = if row % 2 == 0 { id.clone() } else { format!("{} {} {} {}", &id[..3], &id[3..6], &id[6..9], &id[9..]) };
            page.text(72.0, 100.0 + row as f32 * 24.0, 12.0, gridcraft_pdf::Font::Helvetica, [0, 0, 0], &format!("TC: {shown}"));
        }
    }
    let original = pdf.finish();
    let mut doc = reopened(original.clone());
    assert_eq!(doc.page_count().unwrap(), 3);
    assert_eq!(doc.mark_redactions(&[Sensitive::TurkishId], &[]).unwrap().len(), 58);
    let mut marked = reopened(doc.save().unwrap());
    assert_eq!(marked.redaction_marks(), 58);
    assert_eq!(marked.apply_redactions().unwrap(), 58);
    let bytes = marked.save().unwrap();
    if let Ok(dir) = std::env::var("MO_REDACTION_CORPUS_DIR") {
        let dir = std::path::Path::new(&dir);
        std::fs::write(dir.join("before.pdf"), original).unwrap();
        std::fs::write(dir.join("after.pdf"), &bytes).unwrap();
        std::fs::write(dir.join("ids.txt"), ids.join("\n")).unwrap();
    }
    let mut saved = reopened(bytes);
    assert_eq!(saved.redaction_marks(), 0);
    for page in 0..3 {
        let text = saved.page_text(page).unwrap();
        assert!(text.contains("KEEP THIS TEXT"), "page {page}: {text}");
        assert!(!text.chars().any(|c| c.is_ascii_digit()), "page {page} leaks digits: {text}");
    }
}

/// A small RGB PNG, `w` × `h`.
fn png(w: u32, h: u32) -> Vec<u8> {
    let mut out = Vec::new();
    let mut e = png::Encoder::new(&mut out, w, h);
    e.set_color(png::ColorType::Rgb);
    e.set_depth(png::BitDepth::Eight);
    let mut wr = e.write_header().unwrap();
    wr.write_image_data(&vec![200u8; (w * h * 3) as usize]).unwrap();
    wr.finish().unwrap();
    out
}

#[test]
fn makes_a_pdf_from_pictures() {
    let pics = vec![("dikey.png".to_string(), png(300, 400)), ("yatay.png".to_string(), png(800, 200))];
    let own = reopened(images_to_pdf(&pics, false).unwrap());
    assert_eq!(own.page_count().unwrap(), 2);
    let a4 = reopened(images_to_pdf(&pics, true).unwrap());
    let boxes = organize::page_boxes(&a4.doc).unwrap();
    let size = |b: [f64; 4]| ((b[2] - b[0]).round(), (b[3] - b[1]).round());
    assert_eq!(size(boxes[0][0]), (595.0, 842.0));
    assert_eq!(size(boxes[1][0]), (842.0, 595.0), "a wide picture gets a landscape page");
    let info = a4.doc.trailer().get(b"Info").map(|i| a4.doc.resolve(i)).and_then(|i| i.as_dict().and_then(|d| d.get(b"Producer").cloned()));
    assert_eq!(info.and_then(|p| p.as_string().map(|s| s.to_text())), Some("BadoOffice".to_string()));
    assert!(images_to_pdf(&[], true).is_err());
    assert!(images_to_pdf(&[("x.png".into(), b"not a picture".to_vec())], true).is_err());
}

/// `jpeg` as a phone stores it: with EXIF notes of how it was held (`orientation`) and where.
fn with_notes(jpeg: &[u8], orientation: u8, big_endian: bool) -> Vec<u8> {
    let short = |v: u16| if big_endian { v.to_be_bytes() } else { v.to_le_bytes() };
    let long = |v: u32| if big_endian { v.to_be_bytes() } else { v.to_le_bytes() };
    let mut notes = if big_endian { b"Exif\0\0MM\0*".to_vec() } else { b"Exif\0\0II*\0".to_vec() };
    notes.extend(long(8));
    notes.extend(short(2));
    // What the picture shows (text, 16 bytes behind the directory), then its orientation.
    for (tag, kind, count, value) in [(0x010E, 2, 16, long(38)), (0x0112, 3, 1, [short(orientation.into()), [0, 0]].concat().try_into().unwrap())] {
        notes.extend([short(tag), short(kind)].concat());
        notes.extend([long(count), value].concat());
    }
    notes.extend(long(0));
    notes.extend(b"41.0082N 28.978E");
    let mut out = vec![0xFF, 0xD8, 0xFF, 0xE1];
    out.extend((notes.len() as u16 + 2).to_be_bytes());
    out.extend(notes);
    out.extend(&jpeg[2..]);
    out
}

/// Photos stand upright however the phone was held, with the pixels the camera wrote, and the PDF
/// does not tell where they were taken.
#[test]
fn photos_stand_upright_in_a_pdf_and_keep_their_pixels() {
    let quarters = [[220, 30, 30], [30, 180, 30], [30, 30, 220], [230, 210, 30]];
    let stored = image::RgbImage::from_fn(96, 64, |x, y| image::Rgb(quarters[(x >= 48) as usize + 2 * (y >= 32) as usize]));
    let mut jpeg = Vec::new();
    image::codecs::jpeg::JpegEncoder::new_with_quality(&mut jpeg, 95).encode_image(&stored).unwrap();
    let holds = |pdf: &[u8], what: &[u8]| pdf.windows(what.len()).any(|w| w == what);
    for (orientation, big_endian) in (1..=8).map(|o| (o, o % 2 == 0)) {
        let photo = with_notes(&jpeg, orientation, big_endian);
        assert!(holds(&photo, b"41.0082N"));
        let mut seen = image::DynamicImage::ImageRgb8(stored.clone());
        seen.apply_orientation(image::metadata::Orientation::from_exif(orientation).unwrap());
        let seen = seen.into_rgb8();
        let (w, h) = (f64::from(seen.width()), f64::from(seen.height()));
        // A picture without notes before it, and one after it: each keeps its own turn.
        let all = [("a.jpg".to_string(), jpeg.clone()), ("foto.jpg".to_string(), photo), ("b.png".to_string(), png(300, 400))];
        for a4 in [false, true] {
            let pdf = images_to_pdf(&all, a4).unwrap();
            assert!(holds(&pdf, &jpeg[jpeg.len() - 300..]), "orientation {orientation}: the pixels are the camera's");
            assert!(!holds(&pdf, b"41.0082N") && !holds(&pdf, b"Exif"), "orientation {orientation}: no notes");
            let boxes = organize::page_boxes(&reopened(pdf.clone()).doc).unwrap();
            let [_, _, pw, ph] = boxes[1][0];
            let expected = match (a4, w > h) {
                (false, _) => (w, h),
                (true, false) => (595.28, 841.89),
                (true, true) => (841.89, 595.28),
            };
            assert_eq!((pw, ph), expected, "orientation {orientation}, a4 {a4}");
            let (k, scale) = if a4 { (((pw - 56.7) / w).min((ph - 56.7) / h), 0.5) } else { (1.0, 2.0) };
            let drawn = pdfcraft_render::PageRenderer::new(Arc::new(pdf), Default::default()).render(pdfcraft_render::RenderRequest {
                page: 1,
                scale: scale as f32,
                ..Default::default()
            });
            for (x, y) in [(0.25, 0.25), (0.75, 0.25), (0.25, 0.75), (0.75, 0.75)] {
                let want = seen.get_pixel((w * x) as u32, (h * y) as u32).0;
                let (px, py) = (((pw - w * k) / 2.0 + w * k * x) * scale, ((ph - h * k) / 2.0 + h * k * y) * scale);
                let at = (py as usize * drawn.width as usize + px as usize) * 4;
                let got = &drawn.rgba[at..at + 3];
                assert!(
                    got.iter().zip(want).all(|(a, b)| a.abs_diff(b) < 24),
                    "orientation {orientation}, a4 {a4}, at {x} {y}: {got:?}, not {want:?}"
                );
            }
        }
    }
}

/// A grey TIFF of `pages` (width, height), as fax and scanner programs write several into one file.
fn tiff(pages: &[(u32, u32)]) -> Vec<u8> {
    let mut out = b"II*\0".to_vec();
    out.extend(8u32.to_le_bytes());
    for (i, (w, h)) in pages.iter().enumerate() {
        let pixels = out.len() as u32 + 2 + 9 * 12 + 4;
        let next = if i + 1 < pages.len() { pixels + w * h + (w * h) % 2 } else { 0 };
        out.extend(9u16.to_le_bytes());
        for (tag, value) in [(256u16, *w), (257, *h), (258, 8), (259, 1), (262, 1), (273, pixels), (277, 1), (278, *h), (279, w * h)] {
            out.extend([tag.to_le_bytes(), 4u16.to_le_bytes()].concat());
            out.extend([1u32.to_le_bytes(), value.to_le_bytes()].concat());
        }
        out.extend(next.to_le_bytes());
        out.extend((0..w * h + (w * h) % 2).map(|p| (p % 251) as u8));
    }
    out
}

/// Every page of a TIFF gets its page, on A4 paper too.
#[test]
fn a_tiff_of_several_pages_gives_a_page_for_each() {
    let pics = [("faks.tif".to_string(), tiff(&[(60, 80), (90, 50), (61, 81)])), ("a.png".to_string(), png(300, 400))];
    for a4 in [false, true] {
        let doc = reopened(images_to_pdf(&pics, a4).unwrap());
        let sizes: Vec<_> = organize::page_boxes(&doc.doc).unwrap().iter().map(|b| (b[0][2].round(), b[0][3].round())).collect();
        let expected = if a4 {
            [(595.0, 842.0), (842.0, 595.0), (595.0, 842.0), (595.0, 842.0)]
        } else {
            [(60.0, 80.0), (90.0, 50.0), (61.0, 81.0), (300.0, 400.0)]
        };
        assert_eq!(sizes, expected, "a4 {a4}");
    }
}

/// Pages of a scan, one picture asked for at a time: each page its picture's size, turned as
/// asked, and recognised words laid over it so the PDF can be searched.
#[test]
fn scanned_pages_become_a_searchable_pdf() {
    let pics = [png(300, 400), png(800, 200)];
    let ocr = [OcrPage { page: 1, words: vec![("Dilekçe".into(), [0.1, 0.1, 0.4, 0.3])] }];
    let bytes = pictures_to_pdf("tarama", 2, |i| Ok((format!("s{i}.png"), pics[i].clone(), if i == 1 { 90 } else { 0 })), &ocr).unwrap();
    let mut doc = reopened(bytes);
    assert_eq!(doc.page_count().unwrap(), 2);
    let boxes = organize::page_boxes(&doc.doc).unwrap();
    let size = |b: [f64; 4]| ((b[2] - b[0]).round(), (b[3] - b[1]).round());
    assert_eq!(size(boxes[0][0]), (300.0, 400.0), "72 dpi without a resolution: one point a pixel");
    assert_eq!(doc.rotation(1).unwrap(), 90);
    assert_eq!(doc.rotation(0).unwrap(), 0);
    assert!(doc.page_text(1).unwrap().contains("Dilekçe"), "{:?}", doc.page_text(1));
    assert!(pictures_to_pdf("x", 0, |_| unreachable!(), &[]).is_err());
    assert!(pictures_to_pdf("x", 1, |_| Ok(("x.png".into(), b"no".to_vec(), 0)), &[]).is_err());
}

#[test]
fn shows_signatures_and_typed_text_to_a_renderer_that_draws_no_annotations() {
    let mut doc = reopened(pdf(1, "Form"));
    assert!(!doc.has_drawn_annotations());
    doc.sign(0, &[vec![[0.2, 0.8], [0.4, 0.75], [0.6, 0.85]]]).unwrap();
    doc.add_text(0, [0.1, 0.1], "Şişli Ağaç İğne\nıöüç", 18.0, TextFont::Serif, [0.8, 0.0, 0.0]).unwrap();
    assert!(doc.has_drawn_annotations());

    // The saved file keeps them as annotations; the copy shown has them in the page.
    let saved = reopened(doc.save().unwrap());
    assert!(saved.has_drawn_annotations());
    let shown = reopened(doc.display_copy().unwrap());
    assert!(!shown.has_drawn_annotations());
    let mut shown = shown;
    let text = shown.page_text(0).unwrap();
    assert!(text.contains("Şişli Ağaç İğne"), "{text}");

    // Undo takes the text away again.
    assert!(doc.undo_annotation().unwrap());
    let mut back = reopened(doc.display_copy().unwrap());
    assert!(!back.page_text(0).unwrap().contains("Şişli"));
}

#[test]
fn reads_forms_made_by_browser_pdf_libraries() {
    // jsPDF's AcroForm plugin (what browser-made forms such as Gemini's often use) and pdf-lib.
    for bytes in [&include_bytes!("../testdata/jspdf-form.pdf")[..], &include_bytes!("../testdata/pdflib-form.pdf")[..]] {
        let doc = reopened(bytes.to_vec());
        let kinds: Vec<FieldKind> = doc.fields().iter().map(|f| f.kind).collect();
        assert_eq!(kinds, vec![FieldKind::Text, FieldKind::CheckBox, FieldKind::Choice, FieldKind::Radio]);
        assert!(doc.form_diagnosis().starts_with("AcroForm: var"), "{}", doc.form_diagnosis());
    }
    assert!(reopened(pdf(1, "x")).form_diagnosis().starts_with("AcroForm: yok"));
}

#[test]
fn finds_the_fields_of_a_form_printed_from_a_browser() {
    // An HTML form printed to PDF by Chromium (as AI assistants' "fillable" forms often are):
    // the boxes are drawn, rounded, and the fields are gone.
    let mut doc = reopened(include_bytes!("../testdata/browser-printed-form.pdf").to_vec());
    assert!(doc.fields().is_empty());
    assert_eq!(doc.detect_fields().unwrap(), 5);
    let fields: Vec<(String, FieldKind)> = doc.fields().into_iter().map(|f| (f.name, f.kind)).collect();
    assert!(fields.contains(&("Adı Soyadı".into(), FieldKind::Text)), "{fields:?}");
    assert!(fields.contains(&("Onaylıyorum".into(), FieldKind::CheckBox)), "{fields:?}");
    // The text area's label is above it.
    assert!(fields.contains(&("Açıklama".into(), FieldKind::Text)), "{fields:?}");
    doc.set_text("Adı Soyadı", "Şükrü Ağaoğlu").unwrap();
    doc.set_check("Onaylıyorum", true).unwrap();
    // Shown and saved with the value; finding again adds nothing.
    let mut shown = reopened(doc.display_copy().unwrap());
    assert!(shown.page_text(0).unwrap().contains("Şükrü Ağaoğlu"));
    let mut saved = reopened(doc.save().unwrap());
    assert_eq!(saved.fields().len(), 5);
    assert_eq!(saved.detect_fields().unwrap(), 0);
}

#[test]
fn failed_text_update_preserves_original_text_and_undo_history() {
    let mut doc = reopened(pdf(1, "Sayfa"));
    doc.add_text(0, [0.1, 0.1], "Korunacak metin", 14.0, TextFont::Sans, [0.0, 0.0, 0.0]).unwrap();
    let before = doc.typed_texts(0).unwrap();
    let look = TextLook { size: 24.0, font: TextFont::SerifBold, color: [0.8, 0.0, 0.0] };
    assert!(doc.update_text(0, before[0].index, [0.5, 0.6], " \n\t ", look).is_err());
    let after = doc.typed_texts(0).unwrap();
    assert_eq!(after.len(), 1, "failed edit must not delete the original annotation");
    assert_eq!(after[0].text, before[0].text);
    assert_eq!(after[0].rect, before[0].rect);
    assert_eq!(after[0].size, before[0].size);
    assert_eq!(reopened(doc.save().unwrap()).typed_texts(0).unwrap()[0].text, "Korunacak metin");
    assert!(doc.undo_annotation().unwrap(), "the original undo entry must survive a failed edit");
    assert!(doc.typed_texts(0).unwrap().is_empty());
}

#[test]
fn typed_text_can_be_moved_restyled_and_removed() {
    let mut doc = reopened(pdf(1, "Sayfa"));
    doc.add_text(0, [0.1, 0.1], "Taşınacak yazı", 14.0, TextFont::Sans, [0.0, 0.0, 0.0]).unwrap();
    let t = doc.typed_texts(0).unwrap();
    assert_eq!(t.len(), 1);
    assert_eq!((t[0].text.as_str(), t[0].size, t[0].font), ("Taşınacak yazı", 14.0, TextFont::Sans));
    // Its box starts where it was put (fractions of the page, y down).
    assert!((t[0].rect[0] - 0.1).abs() < 0.01 && (t[0].rect[1] - 0.1).abs() < 0.01, "{:?}", t[0].rect);

    let look = TextLook { size: 24.0, font: TextFont::SerifBold, color: [0.8, 0.0, 0.0] };
    doc.update_text(0, t[0].index, [0.5, 0.6], "Taşındı ve büyüdü", look).unwrap();
    let t = doc.typed_texts(0).unwrap();
    assert_eq!(t.len(), 1);
    assert_eq!((t[0].text.as_str(), t[0].size, t[0].font), ("Taşındı ve büyüdü", 24.0, TextFont::SerifBold));
    assert!((t[0].rect[0] - 0.5).abs() < 0.01 && (t[0].rect[1] - 0.6).abs() < 0.01, "{:?}", t[0].rect);
    // Kept after saving; the shown page has the new text in its place.
    let saved = reopened(doc.save().unwrap());
    assert_eq!(saved.typed_texts(0).unwrap()[0].text, "Taşındı ve büyüdü");
    assert!(reopened(doc.display_copy().unwrap()).page_text(0).unwrap().contains("Taşındı ve büyüdü"));
    // Undo takes back the moved text (one step); deleting removes it.
    assert!(doc.undo_annotation().unwrap());
    assert!(doc.typed_texts(0).unwrap().is_empty());
    doc.add_text(0, [0.2, 0.2], "Silinecek", 12.0, TextFont::Mono, [0.0, 0.0, 0.0]).unwrap();
    let i = doc.typed_texts(0).unwrap()[0].index;
    doc.delete_text(0, i).unwrap();
    assert!(doc.typed_texts(0).unwrap().is_empty());
    assert!(!doc.undo_annotation().unwrap());
}

#[test]
fn text_is_selected_between_two_points() {
    let mut doc = reopened(pdf(1, "Seçilecek metin burada"));
    // "Seçilecek metin burada 1" is at x 72, y 100 on a 595 × 842 page (y up, so 742 from the top).
    let hit = doc.find_text("Seçilecek", 1).unwrap();
    let r = hit[0].rects[0];
    let mid = ((r[1] + r[3]) / 2.0) as f64;
    let (text, rects) = doc.text_between(0, [r[0] as f64 + 0.001, mid], [0.9, mid]).unwrap();
    assert!(text.starts_with("Seçilecek metin burada"), "{text:?}");
    assert_eq!(rects.len(), 1);
    // Backwards works the same.
    let (back, _) = doc.text_between(0, [0.9, mid], [r[0] as f64 + 0.001, mid]).unwrap();
    assert_eq!(back, text);
}

#[test]
fn fields_with_default_names_take_their_printed_labels() {
    // Made with ReportLab: "Full name:" before text_1, "Address" above Text2, "I agree" after
    // the check box "undefined", and "Telefon" (a real name) after "Phone:".
    let mut doc = reopened(include_bytes!("../testdata/generic-names-form.pdf").to_vec());
    let labels: Vec<(String, String)> = doc.labelled_fields().into_iter().map(|f| (f.name, f.label)).collect();
    let label = |n: &str| labels.iter().find(|(name, _)| name == n).map(|(_, l)| l.as_str()).unwrap_or_default().to_string();
    assert_eq!(label("text_1"), "Full name", "{labels:?}");
    assert_eq!(label("Text2"), "Address", "{labels:?}");
    assert_eq!(label("undefined"), "I agree", "{labels:?}");
    assert_eq!(label("Telefon"), "Telefon", "{labels:?}");
}

#[test]
fn generic_tooltips_do_not_hide_printed_labels_or_meaningful_names() {
    use pdfcraft_cos::{Object, PdfString};
    let mut doc = reopened(include_bytes!("../testdata/generic-names-form.pdf").to_vec());
    for field in pdfcraft_forms::fields(&doc.doc) {
        let tooltip = if field.name == "Text2" { "Postal address" } else { "text" };
        doc.doc
            .update_dict(field.obj, |d| {
                d.set(b"TU".to_vec(), Object::String(PdfString::literal(tooltip.as_bytes().to_vec())));
            })
            .unwrap();
    }
    let mut doc = reopened(doc.save().unwrap());
    let before = doc.fields();
    let labelled = doc.labelled_fields();
    let label = |name: &str| labelled.iter().find(|f| f.name == name).unwrap().label.as_str();
    assert_eq!(label("text_1"), "Full name");
    assert_eq!(label("Text2"), "Postal address");
    assert_eq!(label("undefined"), "I agree");
    assert_eq!(label("Telefon"), "Telefon");
    // Display labels must not rewrite field identities or tooltip metadata in the source.
    assert_eq!(doc.fields(), before);
}

#[test]
fn selected_text_can_be_highlighted_underlined_and_struck() {
    let mut doc = reopened(pdf(1, "İşaretlenecek satır"));
    let hit = doc.find_text("İşaretlenecek", 1).unwrap();
    let r = hit[0].rects[0];
    let mid = ((r[1] + r[3]) / 2.0) as f64;
    let (_, rects) = doc.text_between(0, [r[0] as f64 + 0.001, mid], [0.9, mid]).unwrap();
    let rects: Vec<[f64; 4]> = rects.iter().map(|q| q.map(f64::from)).collect();
    assert!(!doc.has_drawn_annotations());
    doc.mark_text(0, &rects, 0, [1.0, 0.9, 0.0]).unwrap();
    doc.mark_text(0, &rects, 1, [0.0, 0.0, 1.0]).unwrap();
    doc.mark_text(0, &rects, 2, [1.0, 0.0, 0.0]).unwrap();
    let saved = doc.save().unwrap();
    let mut again = reopened(saved);
    assert!(again.has_drawn_annotations());
    // The text is still there to read and find.
    assert!(again.page_text(0).unwrap().contains("İşaretlenecek"));
}

#[test]
fn repeating_blackout_search_does_not_duplicate_pending_marks() {
    let mut doc = reopened(pdf(2, "10000000146 KEEP EXTRA"));
    assert_eq!(doc.mark_redactions(&[Sensitive::TurkishId], &[]).unwrap().len(), 2);
    assert_eq!(doc.redaction_marks(), 2);
    let mut doc = reopened(doc.save().unwrap());
    doc.mark_redactions(&[Sensitive::TurkishId], &["10000000146".into()]).unwrap();
    assert_eq!(doc.redaction_marks(), 2, "the same boxes were already marked, even after reopening");
    doc.mark_redactions(&[Sensitive::TurkishId], &["KEEP".into()]).unwrap();
    assert_eq!(doc.redaction_marks(), 4, "new words on both pages still get their own marks");
    doc.mark_redactions(&[Sensitive::TurkishId], &["KEEP".into()]).unwrap();
    assert_eq!(doc.redaction_marks(), 4);
    assert_eq!(doc.apply_redactions().unwrap(), 4);
    let mut saved = reopened(doc.save().unwrap());
    for page in 0..2 {
        let text = saved.page_text(page).unwrap();
        assert!(!text.contains("10000000146") && !text.contains("KEEP") && text.contains("EXTRA"), "{text}");
    }
}

#[test]
fn ocr_preserves_native_text_and_does_not_duplicate_an_existing_pass() {
    let mut doc = reopened(pdf(1, "NativeHeading"));
    let native = doc.find_text("NativeHeading", 1).unwrap()[0].rects[0].map(f64::from);
    assert_eq!(doc.add_ocr_words(0, &[("MisreadHeading".into(), native)]).unwrap(), 0);
    let words = vec![("10000000146".into(), [0.1, 0.5, 0.4, 0.55]), ("kalacak".into(), [0.5, 0.7, 0.8, 0.75])];
    assert_eq!(doc.add_ocr_words(0, &words).unwrap(), 2);
    assert_eq!(doc.add_ocr_words(0, &words).unwrap(), 0, "an OCR retry cannot duplicate the text layer");
    assert_eq!(doc.mark_redactions(&[Sensitive::TurkishId], &[]).unwrap().len(), 1);
    doc.apply_redactions().unwrap();
    let mut again = reopened(doc.save().unwrap());
    let text = again.page_text(0).unwrap();
    assert!(text.contains("NativeHeading") && text.contains("kalacak"), "{text}");
    assert!(!text.contains("10000000146") && !text.contains("MisreadHeading"), "{text}");
}

#[test]
fn a_failed_ocr_redaction_batch_leaves_every_page_and_mark_unchanged() {
    let mut doc = reopened(pdf(1, "KEEP"));
    let before = doc.save().unwrap();
    let pages = vec![
        OcrPage { page: 0, words: vec![("SECRET".into(), [0.1, 0.5, 0.4, 0.55])] },
        OcrPage { page: 99, words: vec![("other".into(), [0.1, 0.5, 0.4, 0.55])] },
    ];
    assert!(doc.mark_redactions_with_ocr(&[], &["SECRET".into()], &pages).is_err());
    assert_eq!(doc.redaction_marks(), 0);
    assert_eq!(doc.save().unwrap(), before);
    assert!(doc.add_ocr_pages(&pages).is_err());
    assert_eq!(doc.save().unwrap(), before);
}

#[test]
fn recognised_words_make_a_scanned_page_searchable_without_changing_its_look() {
    let mut doc = PdfDoc::open(pdf(1, "x"), None).unwrap();
    let words = vec![
        ("İSTANBUL".to_string(), [0.12, 0.30, 0.40, 0.34]),
        ("Şirketi".to_string(), [0.42, 0.30, 0.60, 0.34]),
        ("ığdır".to_string(), [0.12, 0.40, 0.30, 0.44]),
    ];
    assert_eq!(doc.add_ocr_words(0, &words).unwrap(), 3);
    // Found, Turkish letters included, and kept in the saved file.
    let saved = reopened(doc.save().unwrap());
    let mut saved = saved;
    assert_eq!(saved.find_text("istanbul", 10).unwrap().len(), 1);
    assert_eq!(saved.find_text("şirketi", 10).unwrap().len(), 1);
    assert!(saved.page_text(0).unwrap().contains("ığdır"), "{}", saved.page_text(0).unwrap());
    // Invisible: written in text render mode 3 (neither filled nor stroked).
    let page_ref = annot::page_refs(&saved.doc).unwrap()[0];
    let contents = saved.doc.get(page_ref).as_dict().and_then(|d| d.get(b"Contents").cloned()).unwrap();
    use pdfcraft_cos::Object;
    let top = saved.doc.resolve(&contents);
    let streams: Vec<std::sync::Arc<Object>> = match top.as_ref() {
        Object::Array(a) => a.iter().map(|o| saved.doc.resolve(o)).collect(),
        _ => vec![top.clone()],
    };
    let plain = streams
        .iter()
        .filter_map(|o| match o.as_ref() {
            Object::Stream(st) => Some(st),
            _ => None,
        })
        .filter_map(|st| st.decoded().ok())
        .any(|d| d.windows(4).any(|w| w == b"3 Tr"));
    assert!(plain, "the words are drawn invisibly");
}

/// Damaged copies of a two-page file whose pages cannot be found, each of which PdfCraft opens
/// "successfully" with no pages: the catalog's /Pages key lost (no page tree), the page tree
/// emptied, and the first of these with a broken cross-reference index too (repaired on opening).
fn without_pages() -> Vec<(&'static str, Vec<u8>)> {
    let sound = pdf(2, "Sayfa");
    let mut no_tree = sound.clone();
    let at = no_tree.windows(6).position(|w| w == b"/Pages").expect("the catalog's /Pages");
    no_tree[at + 1] = b'X';
    let mut emptied = sound.clone();
    let kids = emptied.windows(28).position(|w| w == b"/Kids [6 0 R 8 0 R] /Count 2").expect("the page tree");
    emptied[kids..kids + 28].copy_from_slice(b"/Kids []            /Count 0");
    let rebuilt = broken_xref_offset(no_tree.clone());
    vec![("no page tree", no_tree), ("empty page tree", emptied), ("no page tree, rebuilt index", rebuilt)]
}

#[test]
fn a_file_whose_pages_cannot_be_found_does_not_open() {
    for (what, bytes) in without_pages() {
        // What the pinned engine does on its own: it opens, with no pages.
        let engine = Document::open_with_password(Arc::new(bytes.clone()), None).expect(what);
        assert!(!matches!(organize::page_count(&engine), Ok(n) if n > 0), "{what}");
        assert_eq!(PdfDoc::open(bytes, None).err(), Some(PdfError::NoPages), "{what}");
    }
    assert!(PdfError::NoPages.to_string().contains("damaged"));
    // Sound and repairable files still open with all their pages.
    assert_eq!(reopened(pdf(2, "Sayfa")).page_count().unwrap(), 2);
    assert_eq!(reopened(broken_xref_offset(pdf(2, "Sayfa"))).page_count().unwrap(), 2);
}

#[test]
fn combining_refuses_a_file_without_pages() {
    for (what, bytes) in without_pages() {
        let mut doc = reopened(pdf(1, "Birinci"));
        assert_eq!(doc.append(bytes, None), Err(PdfError::NoPages), "{what}");
        assert_eq!(doc.page_count().unwrap(), 1, "{what}");
        assert_eq!(reopened(doc.save().unwrap()).page_count().unwrap(), 1, "{what}");
    }
}

#[test]
fn nothing_is_written_from_a_document_without_pages() {
    for (what, bytes) in without_pages() {
        // As the engine opens it, bypassing the refusal in `open`.
        let doc = Document::open_with_password(Arc::new(bytes), None).expect(what);
        let doc = PdfDoc { doc, added: Vec::new(), text: None, open_notes: Vec::new() };
        assert_eq!(doc.save(), Err(PdfError::NoPages), "{what}");
        assert_eq!(doc.display_copy(), Err(PdfError::NoPages), "{what}");
        assert!(doc.compress(true).is_err(), "{what}");
        assert!(doc.extract(&[0]).is_err(), "{what}");
    }
}

#[test]
fn trailer_keywords_run_together_are_refused_quickly() {
    let sound = include_bytes!("../testdata/jspdf-form.pdf").to_vec();
    for f in [
        &include_bytes!("../testdata/jspdf-form.pdf")[..],
        include_bytes!("../testdata/pdflib-form.pdf"),
        include_bytes!("../testdata/browser-printed-form.pdf"),
    ] {
        assert_eq!(glued_trailers(f), 0);
    }
    // A broken cross-reference offset plus thousands of glued `trailer` keywords made PdfCraft's
    // repair take minutes; the file is now refused before the engine sees it.
    let mut bad = sound.clone();
    let at = bad.windows(9).rposition(|w| w == b"startxref").unwrap();
    let glued = b"trailer".repeat(20_000);
    bad.splice(at..at, glued);
    let started = std::time::Instant::now();
    assert!(matches!(PdfDoc::open(bad, None), Err(PdfError::Open(_))));
    assert!(started.elapsed() < std::time::Duration::from_secs(2));
    assert!(PdfDoc::open(sound, None).is_ok());
}

/// A one-page PDF in non-embedded Helvetica with `encoding`, whose content shows codes
/// 0x80-0x85: with [`TURKISH_DIFFERENCES`] (glyph names, as old Turkish PDFs and the store sample
/// write them) it reads "Toplantı Tutanağı İş Şube".
fn base14_turkish_pdf(encoding: &str) -> Vec<u8> {
    let content: &[u8] = b"BT /F1 24 Tf 40 760 Td (Toplant\x83 Tutana\x81\x83 \x82\x85 \x84ube) Tj ET";
    let objects: [Vec<u8>; 5] = [
        b"<< /Type /Catalog /Pages 2 0 R >>".to_vec(),
        b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>".to_vec(),
        b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>".to_vec(),
        format!("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding {encoding} >>").into_bytes(),
        [format!("<< /Length {} >>\nstream\n", content.len()).as_bytes(), content, b"\nendstream"].concat(),
    ];
    let mut out = b"%PDF-1.4\n".to_vec();
    let mut offsets = Vec::new();
    for (i, o) in objects.iter().enumerate() {
        offsets.push(out.len());
        out.extend(format!("{} 0 obj\n", i + 1).bytes());
        out.extend(o);
        out.extend(b"\nendobj\n");
    }
    let xref = out.len();
    out.extend(format!("xref\n0 {}\n0000000000 65535 f \n", objects.len() + 1).bytes());
    for o in offsets {
        out.extend(format!("{o:010} 00000 n \n").bytes());
    }
    out.extend(format!("trailer << /Size {} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n", objects.len() + 1).bytes());
    out
}

const TURKISH_DIFFERENCES: &str =
    "<< /Type /Encoding /BaseEncoding /WinAnsiEncoding /Differences [128 /Gbreve /gbreve /Idotaccent /dotlessi /Scedilla /scedilla] >>";

#[test]
fn shows_turkish_letters_of_non_embedded_standard_fonts_in_an_embedded_stand_in() {
    let bytes = base14_turkish_pdf(TURKISH_DIFFERENCES);
    let doc = reopened(bytes.clone());
    assert!(doc.needs_stand_in_fonts());
    let shown = doc.display_copy().unwrap();
    // For looking at with another renderer (PDFium: scripts/make_smoke_samples.py has the sample).
    if let Some(dir) = std::env::var_os("MO_PDF_STAND_IN_OUT") {
        std::fs::write(std::path::Path::new(&dir).join("stand-in-original.pdf"), &bytes).unwrap();
        std::fs::write(std::path::Path::new(&dir).join("stand-in-shown.pdf"), &shown).unwrap();
    }
    let mut copy = reopened(shown);
    // The copy embeds a TrueType font with the same codes and Helvetica's widths, and reads the same.
    assert!(!copy.needs_stand_in_fonts());
    let font = copy.doc.get(pdfcraft_cos::ObjRef::new(4, 0));
    let font = font.as_dict().unwrap();
    assert_eq!(font.name(b"Subtype"), Some(&b"TrueType"[..]));
    let widths = copy.doc.resolve(font.get(b"Widths").unwrap());
    let widths = widths.as_array().unwrap();
    assert_eq!(widths[usize::from(b'T')].as_int(), Some(611));
    assert!(widths[0x81].as_int().is_some_and(|w| w > 400), "{:?}", widths[0x81]);
    let text = copy.page_text(0).unwrap();
    assert!(text.contains("Toplantı Tutanağı İş Şube"), "{text:?}");
    // The document itself is not changed.
    assert!(doc.needs_stand_in_fonts());
    let saved = reopened(doc.save().unwrap());
    assert_eq!(saved.doc.get(pdfcraft_cos::ObjRef::new(4, 0)).as_dict().unwrap().name(b"Subtype"), Some(&b"Type1"[..]));
}

#[test]
fn stands_in_with_the_metric_compatible_fonts_the_app_ships() {
    let dir = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../../android/app/src/main/assets/fonts");
    let files: Vec<Vec<u8>> = ["LiberationSans-Regular.ttf", "LiberationSans-Bold.ttf", "LiberationSerif-Regular.ttf", "Carlito-Regular.ttf"]
        .iter()
        .filter_map(|f| std::fs::read(dir.join(f)).ok())
        .collect();
    assert_eq!(files.len(), 4, "fonts in {}", dir.display());
    // Carlito is not taken; a second registration adds nothing.
    let added = register_fonts(&files);
    assert!(added <= 3);
    assert_eq!(register_fonts(&files), 0);
    let shown = reopened(reopened(base14_turkish_pdf(TURKISH_DIFFERENCES)).display_copy().unwrap());
    let font = shown.doc.get(pdfcraft_cos::ObjRef::new(4, 0));
    assert_eq!(font.as_dict().unwrap().name(b"BaseFont"), Some(&b"LiberationSans"[..]));
}

#[test]
fn leaves_fonts_the_renderer_draws_alone() {
    // ı and ç are in the renderer's built-in fonts; WinAnsi needs nothing.
    for encoding in ["<< /Differences [131 /dotlessi 133 /ccedilla] >>", "/WinAnsiEncoding"] {
        let doc = reopened(base14_turkish_pdf(encoding));
        assert!(!doc.needs_stand_in_fonts(), "{encoding}");
    }
    // The spreadsheet writer, given no faces to embed (as here), names Ğ İ Ş by glyph too.
    assert!(reopened(pdf(1, "İş Şube Ağ")).needs_stand_in_fonts());
}

#[test]
fn display_fractions_map_to_user_space_on_turned_and_cropped_pages() {
    // A crop box of 500 x 700 pt at (50, 100); points as fractions of the page as displayed.
    let crop = [50.0, 100.0, 550.0, 800.0];
    let near = |a: [f64; 2], b: [f64; 2]| (a[0] - b[0]).abs() < 1e-9 && (a[1] - b[1]).abs() < 1e-9;
    // Upright: the top left corner shown is the crop box's top left.
    assert!(near(crate::user_point(crop, 0, [0.0, 0.0]), [50.0, 800.0]));
    assert!(near(crate::user_point(crop, 0, [1.0, 1.0]), [550.0, 100.0]));
    // Turned 90 degrees clockwise: the top left shown is the box's bottom left.
    assert!(near(crate::user_point(crop, 90, [0.0, 0.0]), [50.0, 100.0]));
    assert!(near(crate::user_point(crop, 90, [1.0, 0.0]), [50.0, 800.0]));
    // 180: the top left shown is the box's bottom right.
    assert!(near(crate::user_point(crop, 180, [0.0, 0.0]), [550.0, 100.0]));
    // 270 (and -90): the top left shown is the box's top right.
    assert!(near(crate::user_point(crop, 270, [0.0, 0.0]), [550.0, 800.0]));
    assert!(near(crate::user_point(crop, -90, [0.0, 0.0]), [550.0, 800.0]));
    // Every turn goes there and back.
    for turn in [0, 90, 180, 270] {
        for p in [[0.1, 0.2], [0.9, 0.35], [0.5, 0.5]] {
            assert!(near(crate::display_point(crop, turn, crate::user_point(crop, turn, p)), p), "{turn} {p:?}");
        }
    }
}

#[test]
fn recognised_words_on_a_turned_scan_are_marked_where_they_show() {
    // A scanned A4 page turned 90 degrees (shown 842 x 595): a word read at its top left.
    let mut doc = PdfDoc::open(images_to_pdf(&[("a.png".to_string(), png(60, 80))], true).unwrap(), None).unwrap();
    doc.rotate(&[0], 90).unwrap();
    let words = vec![("\u{15e}ule".to_string(), [0.10, 0.10, 0.30, 0.15]), ("kal\u{131}r".to_string(), [0.10, 0.50, 0.30, 0.55])];
    let hits = doc.mark_redactions_with_ocr(&[], &["sule".to_string()], &[crate::OcrPage { page: 0, words }]).unwrap();
    assert_eq!(hits.len(), 1);
    assert_eq!(doc.redaction_marks(), 1);
    // In user space the shown top left is the page's bottom left: x from the shown y, y from
    // the shown x (0.10-0.15 of 595 pt across, 0.10-0.30 of 842 pt up, padded a little).
    let marks = pdfcraft_redact::marks(&doc.doc);
    let r = marks[0].rects[0];
    assert!((50.0..60.0).contains(&r[0]) && (89.0..100.0).contains(&r[2]), "{r:?}");
    assert!((75.0..85.0).contains(&r[1]) && (252.0..262.0).contains(&r[3]), "{r:?}");
    assert_eq!(doc.apply_redactions().unwrap(), 1);
}
