use pdfcraft_cos::{Dict, Document, ImageBudget, Object, SaveOptions, Stream};

use crate::{PdfDoc, PdfError};

const W: u32 = 300;
const H: u32 = 420;

/// A smooth colour picture, as a scanned page is.
fn scan_pixels() -> Vec<u8> {
    (0..H).flat_map(|y| (0..W).flat_map(move |x| [(60 + x * 150 / W) as u8, (80 + y * 150 / H) as u8, 200])).collect()
}

fn jpeg() -> Vec<u8> {
    let mut out = Vec::new();
    image::codecs::jpeg::JpegEncoder::new_with_quality(&mut out, 90).encode(&scan_pixels(), W, H, image::ExtendedColorType::Rgb8).unwrap();
    out
}

fn image_dict(w: u32, h: u32, cs: &str, filter: Option<&str>) -> Dict {
    let mut d = Dict::new();
    d.set(b"Type".to_vec(), Object::name("XObject"));
    d.set(b"Subtype".to_vec(), Object::name("Image"));
    d.set(b"Width".to_vec(), Object::Int(i64::from(w)));
    d.set(b"Height".to_vec(), Object::Int(i64::from(h)));
    d.set(b"ColorSpace".to_vec(), Object::name(cs));
    d.set(b"BitsPerComponent".to_vec(), Object::Int(8));
    if let Some(f) = filter {
        d.set(b"Filter".to_vec(), Object::name(f));
    }
    d
}

/// One A4 page as a scanner makes it: `scan` drawn over the whole page, a small grey picture (a
/// stamp) at the bottom right, and a picture with a soft mask (a badge) at the top right.
fn scanned_page(scan: Stream) -> Vec<u8> {
    let mut doc = pdfcraft_create::blank(595.0, 842.0, 1).unwrap();
    let page = pdfcraft_annot::page_refs(&doc).unwrap()[0];
    let scan = doc.add(Object::Stream(scan));
    let stamp: Vec<u8> = (0..40 * 40).map(|i| (i % 251) as u8).collect();
    let stamp = doc.add(Object::Stream(Stream::flate(image_dict(40, 40, "DeviceGray", None), &stamp)));
    let alpha: Vec<u8> = (0..20 * 20).map(|i| 100 + (i % 100) as u8).collect();
    let alpha = doc.add(Object::Stream(Stream::flate(image_dict(20, 20, "DeviceGray", None), &alpha)));
    let mut badge = image_dict(20, 20, "DeviceRGB", None);
    badge.set(b"SMask".to_vec(), Object::Ref(alpha));
    let badge = doc.add(Object::Stream(Stream::flate(badge, &[0x80; 20 * 20 * 3])));
    let content = "q 595 0 0 842 0 0 cm /Scan Do Q q 80 0 0 80 500 20 cm /Stamp Do Q q 100 0 0 100 495 742 cm /Badge Do Q\n";
    let content = doc.add(Object::Stream(Stream::flate(Dict::new(), content.as_bytes())));
    let mut xobjects = Dict::new();
    for (name, r) in [("Scan", scan), ("Stamp", stamp), ("Badge", badge)] {
        xobjects.set(name.as_bytes().to_vec(), Object::Ref(r));
    }
    let mut resources = Dict::new();
    resources.set(b"XObject".to_vec(), Object::Dict(xobjects));
    doc.update_dict(page, |d| {
        d.set(b"Resources".to_vec(), Object::Dict(resources));
        d.set(b"Contents".to_vec(), Object::Ref(content));
    })
    .unwrap();
    pdfcraft_cos::write_full(&doc, &SaveOptions::default()).unwrap()
}

/// The page's pictures.
fn pictures(doc: &Document) -> Vec<Stream> {
    let page = pdfcraft_annot::page_refs(doc).unwrap()[0];
    let res = super::page_resources(doc, page).unwrap();
    let xo = doc.resolve(res.get(b"XObject").unwrap()).as_dict().cloned().unwrap();
    xo.iter()
        .filter_map(|(_, v)| match &*doc.resolve(v) {
            Object::Stream(s) if s.dict.name(b"Subtype") == Some(b"Image".as_slice()) => Some(s.clone()),
            _ => None,
        })
        .collect()
}

fn picture_of(doc: &Document, width: i64) -> Stream {
    pictures(doc).into_iter().find(|s| s.dict.int(b"Width") == Some(width)).expect("the picture is still on the page")
}

fn soft_mask(doc: &Document, s: &Stream) -> Stream {
    match &*doc.resolve(s.dict.get(b"SMask").expect("a soft mask")) {
        Object::Stream(m) => m.clone(),
        _ => panic!("the soft mask is not a stream"),
    }
}

/// A scan with the hidden text a recognised page carries; the word `word` at `at` (fractions of
/// the page, y down) is marked for blacking out.
fn marked(scan: Stream, word: &str, at: [f64; 4]) -> PdfDoc {
    let mut doc = PdfDoc::open(scanned_page(scan), None).unwrap();
    let words = vec![(word.to_string(), at), ("Kalacak".to_string(), [0.40, 0.60, 0.70, 0.65])];
    doc.add_ocr_words(0, &words).unwrap();
    assert_eq!(doc.mark_redactions(&[], &[word.to_lowercase()]).unwrap().len(), 1);
    doc
}

fn jpeg_scan(cs: &str) -> Stream {
    Stream::from_raw(image_dict(W, H, cs, Some("DCTDecode")), jpeg())
}

#[test]
fn blacking_out_a_corner_of_a_scan_keeps_the_rest_of_the_page() {
    let jpeg = jpeg();
    let mut doc = marked(Stream::from_raw(image_dict(W, H, "DeviceRGB", Some("DCTDecode")), jpeg.clone()), "Gizli", [0.05, 0.05, 0.30, 0.10]);
    let before = doc.doc.clone();
    assert_eq!(doc.apply_redactions().unwrap(), 1);
    let saved = doc.save().unwrap();
    let mut again = PdfDoc::open(saved.clone(), None).unwrap();
    // The text under the mark is gone, the rest stays.
    let text = again.page_text(0).unwrap();
    assert!(!text.contains("Gizli") && text.contains("Kalacak"), "{text:?}");
    assert_eq!(pictures(&again.doc).len(), 3, "every picture is still drawn");

    // The scan is still there, the same size, a JPEG again.
    let scan = picture_of(&again.doc, i64::from(W));
    assert_eq!(scan.dict.int(b"Height"), Some(i64::from(H)));
    assert_eq!(scan.dict.name(b"Filter"), Some(b"DCTDecode".as_slice()));
    assert!(!scan.dict.contains(super::PROBE));
    let px = pdfcraft_optimize::decode_samples(&again.doc, &scan, &mut ImageBudget::new(&again.doc)).unwrap();
    assert_eq!((px.width, px.height, px.components), (W, H, 3));
    let at = |x: u32, y: u32| px.data[((y * W + x) * 3) as usize..((y * W + x) * 3 + 3) as usize].to_vec();
    // The middle of the marked word (x 5–30 %, y 5–10 % from the top): black.
    assert!(at(52, 31).iter().all(|&v| v < 24), "{:?}", at(52, 31));
    // Far from it: the picture as it was, within what storing a JPEG again changes.
    let original = scan_pixels();
    for (x, y) in [(225, 300), (150, 210), (20, 400), (280, 10)] {
        let o = &original[((y * W + x) * 3) as usize..((y * W + x) * 3 + 3) as usize];
        for (a, b) in at(x, y).iter().zip(o) {
            assert!(a.abs_diff(*b) <= 8, "pixel ({x}, {y}) is {:?}, was {o:?}", at(x, y));
        }
    }

    // Pictures the mark doesn't touch are the very same bytes.
    for width in [40, 20] {
        let (old, new) = (picture_of(&before, width), picture_of(&again.doc, width));
        assert_eq!(old.raw, new.raw);
    }
    assert_eq!(soft_mask(&before, &picture_of(&before, 20)).raw, soft_mask(&again.doc, &picture_of(&again.doc, 20)).raw);
    // Nothing of the original scan is left in the file (its pixels under the mark included).
    let middle = &jpeg[jpeg.len() / 2..jpeg.len() / 2 + 64];
    assert!(!saved.windows(middle.len()).any(|w| w == middle), "the original scan is still in the file");
}

#[test]
fn a_picture_with_a_soft_mask_keeps_its_uncovered_part() {
    // The badge spans x 495–595, y 742–842 pt; the mark covers its left part, y 775–825.
    let scan = Stream::flate(image_dict(W, H, "DeviceRGB", None), &scan_pixels());
    let mut doc = marked(scan, "Rozet", [0.80, 0.02, 0.88, 0.08]);
    assert_eq!(doc.apply_redactions().unwrap(), 1);
    let again = PdfDoc::open(doc.save().unwrap(), None).unwrap();
    let badge = picture_of(&again.doc, 20);
    let mut budget = ImageBudget::new(&again.doc);
    let px = pdfcraft_optimize::decode_samples(&again.doc, &badge, &mut budget).unwrap();
    let alpha = pdfcraft_optimize::decode_samples(&again.doc, &soft_mask(&again.doc, &badge), &mut budget).unwrap();
    // Badge pixel (0, 6) lies under the mark: black and opaque; (18, 10) beyond it: as it was.
    let (under, beyond) = (6 * 20, 10 * 20 + 18);
    assert_eq!(&px.data[under * 3..under * 3 + 3], &[0, 0, 0]);
    assert_eq!(alpha.data[under], 255);
    assert_eq!(&px.data[beyond * 3..beyond * 3 + 3], &[0x80; 3]);
    assert_eq!(alpha.data[beyond], 100 + (beyond % 100) as u8);
    // The scan below it keeps its size too.
    assert_eq!(picture_of(&again.doc, i64::from(W)).dict.int(b"Height"), Some(i64::from(H)));
}

#[test]
fn a_picture_that_cannot_be_read_refuses_the_black_out_and_changes_nothing() {
    // Damaged JPEG data: its pixels can't be read, so the covered part can't be blackened.
    let mut doc =
        marked(Stream::from_raw(image_dict(W, H, "DeviceRGB", Some("DCTDecode")), b"\xFF\xD8 damaged".to_vec()), "Gizli", [0.05, 0.05, 0.30, 0.10]);
    let before = doc.save().unwrap();
    assert_eq!(doc.apply_redactions(), Err(PdfError::Unredactable(1)));
    assert_eq!(doc.redaction_marks(), 1);
    assert!(doc.page_text(0).unwrap().contains("Gizli"));
    assert_eq!(doc.save().unwrap(), before);
}

#[test]
fn a_picture_the_mark_covers_whole_is_removed() {
    // A box drawn over the stamp at the bottom right (x 500–580, y 20–100 pt).
    let mut doc = PdfDoc::open(scanned_page(jpeg_scan("DeviceRGB")), None).unwrap();
    let quads = vec![[490.0, 110.0, 590.0, 110.0, 490.0, 10.0, 590.0, 10.0]];
    let shape = pdfcraft_annot::Shape::Redact { quads, overlay: String::new(), look: Default::default() };
    let style = pdfcraft_annot::Style::default_for(&shape);
    doc.annotate(0, shape, style, String::new()).unwrap();
    assert_eq!(doc.apply_redactions().unwrap(), 1);
    let again = PdfDoc::open(doc.save().unwrap(), None).unwrap();
    let widths: Vec<i64> = pictures(&again.doc).iter().filter_map(|s| s.dict.int(b"Width")).collect();
    assert!(!widths.contains(&40), "{widths:?}");
    assert!(widths.contains(&i64::from(W)), "the scan under it stays: {widths:?}");
}

#[test]
fn coarse_stand_ins_cover_every_pixel_they_touch() {
    // A 4 × 2 stand-in with its pixel (1, 0) covered, laid over a 10 × 5 grid.
    let mut mask = vec![0xFF; 8];
    mask[1] = 0;
    let cover = super::Cover { mask: &mask, pw: 4, ph: 2 };
    let mut rows = Vec::new();
    cover.rows(10, 5, |j, row| rows.push((j, row.iter().enumerate().filter(|(_, c)| **c).map(|(i, _)| i).collect::<Vec<_>>())));
    // Columns 2–4 overlap stand-in column 1 (2.5–5), rows 0–2 its row 0 (0–2.5).
    assert_eq!(rows, vec![(0, vec![2, 3, 4]), (1, vec![2, 3, 4]), (2, vec![2, 3, 4])]);
}

#[test]
fn inline_scan_keeps_the_pixels_outside_the_mark() {
    let mut cos = pdfcraft_create::blank(595.0, 842.0, 1).unwrap();
    let page = pdfcraft_annot::page_refs(&cos).unwrap()[0];
    let mut content = format!("q 595 0 0 842 0 0 cm BI /W {W} /H {H} /CS /RGB /BPC 8 /F /DCT ID\n").into_bytes();
    content.extend(jpeg());
    content.extend(b"\nEI Q\n");
    let stream = cos.add(Object::Stream(Stream::flate(Dict::new(), &content)));
    cos.update_dict(page, |d| d.set(b"Contents".to_vec(), Object::Ref(stream))).unwrap();
    let mut doc = PdfDoc::open(pdfcraft_cos::write_full(&cos, &SaveOptions::default()).unwrap(), None).unwrap();
    assert!(doc.page_has_images(0).unwrap());
    let before = doc.save().unwrap();
    let ocr = crate::OcrPage { page: 0, words: vec![("Gizli".into(), [0.05, 0.05, 0.30, 0.10])] };
    assert_eq!(doc.mark_redactions_with_ocr(&[], &["Gizli".into()], &[ocr]).unwrap().len(), 1);
    doc.apply_redactions().unwrap();
    let after = doc.save().unwrap();
    if let Ok(dir) = std::env::var("MO_REDACTION_IMAGE_CORPUS") {
        std::fs::create_dir_all(&dir).unwrap();
        std::fs::write(std::path::Path::new(&dir).join("inline-before.pdf"), &before).unwrap();
        std::fs::write(std::path::Path::new(&dir).join("inline-after.pdf"), &after).unwrap();
    }
    let again = PdfDoc::open(after, None).unwrap();
    let scan = picture_of(&again.doc, i64::from(W));
    let px = pdfcraft_optimize::decode_samples(&again.doc, &scan, &mut ImageBudget::new(&again.doc)).unwrap();
    let at = |x: u32, y: u32| &px.data[((y * W + x) * 3) as usize..((y * W + x) * 3 + 3) as usize];
    assert!(at(40, 30).iter().all(|&c| c < 8));
    assert!(at(200, 300).iter().any(|&c| c > 100), "the rest of the scan must stay visible");
}

#[test]
fn an_inline_scan_in_a_shared_form_does_not_change_the_unmarked_page() {
    let mut cos = pdfcraft_create::blank(595.0, 842.0, 1).unwrap();
    let page = pdfcraft_annot::page_refs(&cos).unwrap()[0];
    let mut data = format!("q 595 0 0 842 0 0 cm BI /W {W} /H {H} /CS /RGB /BPC 8 /F /DCT ID\n").into_bytes();
    data.extend(jpeg());
    data.extend(b"\nEI Q\n");
    let mut form = Dict::new();
    form.set(b"Type".to_vec(), Object::name("XObject"));
    form.set(b"Subtype".to_vec(), Object::name("Form"));
    form.set(b"BBox".to_vec(), Object::Array([0, 0, 595, 842].map(Object::Int).to_vec()));
    // No /Resources: inherit the page's dictionary, which contains /F itself.
    let form = cos.add(Object::Stream(Stream::flate(form, &data)));
    let stream = cos.add(Object::Stream(Stream::flate(Dict::new(), b"/F Do\n")));
    let mut xo = Dict::new();
    xo.set(b"F".to_vec(), Object::Ref(form));
    let mut res = Dict::new();
    res.set(b"XObject".to_vec(), Object::Dict(xo));
    cos.update_dict(page, |d| {
        d.set(b"Contents".to_vec(), Object::Ref(stream));
        d.set(b"Resources".to_vec(), Object::Dict(res));
    })
    .unwrap();
    pdfcraft_organize::duplicate_pages(&mut cos, &[0], None).unwrap();
    let mut doc = PdfDoc::open(pdfcraft_cos::write_full(&cos, &SaveOptions::default()).unwrap(), None).unwrap();
    assert!(doc.page_has_images(0).unwrap() && doc.page_has_images(1).unwrap());
    doc.add_ocr_words(0, &[("Gizli".into(), [0.05, 0.05, 0.30, 0.10])]).unwrap();
    doc.mark_redactions(&[], &["Gizli".into()]).unwrap();
    doc.apply_redactions().unwrap();
    let again = PdfDoc::open(doc.save().unwrap(), None).unwrap();
    let pages = pdfcraft_annot::page_refs(&again.doc).unwrap();
    let forms: Vec<_> = pages
        .iter()
        .map(|&p| {
            let res = super::page_resources(&again.doc, p).unwrap();
            let xo = again.doc.resolve(res.get(b"XObject").unwrap());
            let xo = xo.as_dict().unwrap();
            let at = xo
                .iter()
                .filter_map(|(_, v)| v.as_ref())
                .find(|&r| matches!(&*again.doc.get(r), Object::Stream(s) if s.dict.name(b"Subtype") == Some(b"Form".as_slice())))
                .expect("a form is still drawn");
            let obj = again.doc.get(at);
            let Object::Stream(s) = &*obj else { panic!("expected a form") };
            (at, s.decoded().unwrap())
        })
        .collect();
    assert_ne!(forms[0].0, forms[1].0, "only the marked page gets a rewritten form");
    assert_eq!(forms[1].1, data, "the other page's scan is byte-for-byte unchanged");
    assert!(!forms[0].1.windows(3).any(|w| w == b"BI "), "the marked page uses a partially blackened XObject");
}

#[test]
fn a_scan_nested_twenty_forms_deep_is_not_removed_whole() {
    let mut cos = pdfcraft_create::blank(595.0, 842.0, 1).unwrap();
    let page = pdfcraft_annot::page_refs(&cos).unwrap()[0];
    let mut child = cos.add(Object::Stream(jpeg_scan("DeviceRGB")));
    for _ in 0..20 {
        let mut xo = Dict::new();
        xo.set(b"Child".to_vec(), Object::Ref(child));
        let mut res = Dict::new();
        res.set(b"XObject".to_vec(), Object::Dict(xo));
        let mut form = Dict::new();
        form.set(b"Subtype".to_vec(), Object::name("Form"));
        form.set(b"BBox".to_vec(), Object::Array([0, 0, 1, 1].map(Object::Int).to_vec()));
        form.set(b"Resources".to_vec(), Object::Dict(res));
        child = cos.add(Object::Stream(Stream::flate(form, b"/Child Do\n")));
    }
    let mut xo = Dict::new();
    xo.set(b"Root".to_vec(), Object::Ref(child));
    let mut res = Dict::new();
    res.set(b"XObject".to_vec(), Object::Dict(xo));
    let content = cos.add(Object::Stream(Stream::flate(Dict::new(), b"q 595 0 0 842 0 0 cm /Root Do Q\n")));
    cos.update_dict(page, |d| {
        d.set(b"Resources".to_vec(), Object::Dict(res));
        d.set(b"Contents".to_vec(), Object::Ref(content));
    })
    .unwrap();
    let mut doc = PdfDoc::open(pdfcraft_cos::write_full(&cos, &SaveOptions::default()).unwrap(), None).unwrap();
    assert!(doc.page_has_images(0).unwrap());
    doc.add_ocr_words(0, &[("Gizli".into(), [0.05, 0.05, 0.30, 0.10])]).unwrap();
    assert_eq!(doc.mark_redactions(&[], &["Gizli".into()]).unwrap().len(), 1);
    assert_eq!(doc.apply_redactions().unwrap(), 1);
    let again = PdfDoc::open(doc.save().unwrap(), None).unwrap();
    assert!(again.page_has_images(0).unwrap(), "nested scan must remain outside the mark");
}

#[test]
fn ocr_blackout_covers_the_recognition_box_on_cropped_rotated_pages() {
    let crop = [30.0, 40.0, 555.0, 800.0];
    let rect = [0.10, 0.15, 0.35, 0.20];
    for turn in [0, 90, 180, 270] {
        let mut doc = PdfDoc::open(scanned_page(jpeg_scan("DeviceRGB")), None).unwrap();
        let page = pdfcraft_annot::page_refs(&doc.doc).unwrap()[0];
        doc.doc
            .update_dict(page, |d| {
                d.set(b"CropBox".to_vec(), Object::Array(crop.map(Object::Real).to_vec()));
                d.set(b"Rotate".to_vec(), Object::Int(turn));
            })
            .unwrap();
        let before = doc.save().unwrap();
        let words = crate::OcrPage { page: 0, words: vec![("10000000146".into(), rect), ("Kalacak".into(), [0.50, 0.60, 0.70, 0.65])] };
        let hits = doc.mark_redactions_with_ocr(&[crate::Sensitive::TurkishId], &[], &[words]).unwrap();
        assert_eq!(hits.len(), 1, "rotation {turn}");
        let hit = hits[0].rects[0].map(f64::from);
        assert!(
            hit[0] <= rect[0] + 0.002 && hit[1] <= rect[1] + 0.002 && hit[2] >= rect[2] - 0.002 && hit[3] >= rect[3] - 0.002,
            "rotation {turn}: {hit:?} misses part of {rect:?}"
        );
        doc.apply_redactions().unwrap();
        let after = doc.save().unwrap();
        if let Ok(dir) = std::env::var("MO_REDACTION_IMAGE_CORPUS") {
            std::fs::create_dir_all(&dir).unwrap();
            std::fs::write(std::path::Path::new(&dir).join(format!("rotated-{turn}-before.pdf")), &before).unwrap();
            std::fs::write(std::path::Path::new(&dir).join(format!("rotated-{turn}-after.pdf")), &after).unwrap();
        }
        let mut again = PdfDoc::open(after, None).unwrap();
        let text = again.page_text(0).unwrap();
        assert!(!text.contains("10000000146") && text.contains("Kalacak"), "{text}");
        let scan = picture_of(&again.doc, i64::from(W));
        let px = pdfcraft_optimize::decode_samples(&again.doc, &scan, &mut ImageBudget::new(&again.doc)).unwrap();
        for [dx, dy] in [[0.12, 0.153], [0.33, 0.197]] {
            let [x, y] = crate::user_point(crop, turn, [dx, dy]);
            let (ix, iy) = ((x / 595.0 * f64::from(W)) as usize, ((842.0 - y) / 842.0 * f64::from(H)) as usize);
            let at = (iy * W as usize + ix) * 3;
            assert!(px.data[at..at + 3].iter().all(|&v| v < 15), "rotation {turn}: uncovered scan pixel at {dx},{dy}");
        }
    }
}

#[test]
fn manual_area_blacks_out_only_the_selected_pixels_on_a_rotated_scan() {
    let crop = [30.0, 40.0, 555.0, 800.0];
    for turn in [0, 90, 180, 270] {
        let mut doc = PdfDoc::open(scanned_page(jpeg_scan("DeviceRGB")), None).unwrap();
        let page = pdfcraft_annot::page_refs(&doc.doc).unwrap()[0];
        doc.doc
            .update_dict(page, |d| {
                d.set(b"CropBox".to_vec(), Object::Array(crop.map(Object::Real).to_vec()));
                d.set(b"Rotate".to_vec(), Object::Int(turn));
            })
            .unwrap();
        assert!(doc.page_text(0).unwrap().trim().is_empty());
        assert!(doc.mark_redaction_area(0, [0.20, 0.25, 0.16, 0.45]).is_err());
        assert!(doc.mark_redaction_area(0, [0.20, f64::NAN, 0.40, 0.45]).is_err());
        assert_eq!(doc.redaction_marks(), 0);
        doc.mark_redaction_area(0, [0.20, 0.25, 0.40, 0.45]).unwrap();
        assert_eq!(doc.redaction_marks(), 1);

        let marked = doc.save().unwrap();
        let mut pending = PdfDoc::open(marked.clone(), None).unwrap();
        assert_eq!(pending.clear_redaction_marks().unwrap(), 1);
        assert_eq!(pending.redaction_marks(), 0);
        let mut reopened = PdfDoc::open(marked, None).unwrap();
        assert_eq!(reopened.apply_redactions().unwrap(), 1);
        let saved = PdfDoc::open(reopened.save().unwrap(), None).unwrap();
        assert_eq!(saved.redaction_marks(), 0);

        let samples = |d: &PdfDoc| {
            let scan = picture_of(&d.doc, i64::from(W));
            pdfcraft_optimize::decode_samples(&d.doc, &scan, &mut ImageBudget::new(&d.doc)).unwrap().data
        };
        let sample_offset = |point| {
            let [x, y] = crate::user_point(crop, turn, point);
            let (ix, iy) = ((x / 595.0 * f64::from(W)) as usize, ((842.0 - y) / 842.0 * f64::from(H)) as usize);
            (iy * W as usize + ix) * 3
        };
        let inside = sample_offset([0.30, 0.35]);
        let outside = sample_offset([0.48, 0.53]);
        let after = samples(&saved);
        let unchanged = samples(&pending);
        assert!(unchanged[inside..inside + 3].iter().any(|&v| v > 100), "clearing a mark preserves the scan");
        assert!(after[inside..inside + 3].iter().all(|&v| v < 15), "rotation {turn}");
        // JPEG re-encoding can change the decoded samples slightly even far from the mark.
        for (a, b) in after[outside..outside + 3].iter().zip(&unchanged[outside..outside + 3]) {
            assert!(a.abs_diff(*b) <= 8, "rotation {turn}: {a} vs {b}");
        }
    }
}
