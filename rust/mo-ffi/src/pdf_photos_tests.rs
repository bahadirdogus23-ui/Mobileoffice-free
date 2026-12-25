//! The photo of a presentation, a workbook or a document in the PDF made from it: there, no larger
//! than the page shows it, and the file it comes from keeps its own.

use std::io::{Cursor, Read};

use base64::Engine as _;
use jpeg_encoder::{ColorType, Encoder};
use mo_convert::photos::jpeg_size;
use mo_deck::DeckDoc;
use mo_grid::GridDoc;
use mo_pdf::PdfDoc;
use mo_word::{TextPage, WordDoc};

const PHOTO: [u16; 2] = [1600, 1200];

/// A photo of 1600 × 1200 pixels, a sweep of colours with grain.
fn photo() -> Vec<u8> {
    let mut noise = 7u32;
    let pixels: Vec<u8> = (0..u32::from(PHOTO[0]) * u32::from(PHOTO[1]))
        .flat_map(|i| {
            noise = noise.wrapping_mul(1_103_515_245).wrapping_add(12_345);
            let grain = (noise >> 16) as u8 % 48;
            [(i % 1600 / 8) as u8 + grain, (i / 1600 / 8) as u8 + grain, 120 + grain]
        })
        .collect();
    let mut out = Vec::new();
    Encoder::new(&mut out, 92).encode(&pixels, PHOTO[0], PHOTO[1], ColorType::Rgb).unwrap();
    out
}

fn base64(bytes: &[u8]) -> String {
    base64::engine::general_purpose::STANDARD.encode(bytes)
}

/// Width and height of the photos in `pdf`, which opens and says `text`. They are [`photo`], as the
/// decoder of the PDF tools sees them.
fn photos_of(pdf: Vec<u8>, text: &str) -> Vec<[u32; 2]> {
    let found = PdfDoc::open(pdf.clone(), None).unwrap().page_text(0).unwrap();
    assert!(found.contains(text), "{found}");
    let starts = (0..pdf.len()).filter(|i| pdf[*i..].starts_with(&[0xFF, 0xD8, 0xFF]));
    starts
        .filter_map(|i| Some((jpeg_size(&pdf[i..])?, &pdf[i..])))
        .map(|([w, h], jpeg)| {
            let shown = zune_jpeg::JpegDecoder::new(zune_jpeg::zune_core::bytestream::ZCursor::new(jpeg)).decode().unwrap();
            for (x, y) in [(w / 4, h / 4), (w * 3 / 4, h / 4), (w / 2, h / 2), (w / 4, h * 3 / 4), (w * 3 / 4, h * 3 / 4)] {
                // The mean around there; the grain is 23 in the mean.
                let of = |c: u32| (0..64).map(|i| u32::from(shown[(((y + i / 8) * w + x + i % 8) * 3 + c) as usize])).sum::<u32>() / 64;
                let expected = [x * 1600 / w / 8 + 23, y * 1200 / h / 8 + 23, 143];
                assert!(
                    (0..3).all(|c| of(c).abs_diff(expected[c as usize]) < 14),
                    "{w} × {h} at {x}, {y}: {:?} for {expected:?}",
                    [of(0), of(1), of(2)]
                );
            }
            [w, h]
        })
        .collect()
}

/// Whether the package `file` has `photo` in it as it is.
fn keeps(file: Vec<u8>, photo: &[u8]) -> bool {
    let mut zip = zip::ZipArchive::new(Cursor::new(file)).unwrap();
    (0..zip.len()).any(|i| {
        let mut data = Vec::new();
        zip.by_index(i).unwrap().read_to_end(&mut data).unwrap();
        data == photo
    })
}

#[test]
fn a_slides_photo_is_a_jpeg_and_its_letters_are_not() {
    let photo = photo();
    let mut deck = DeckDoc::blank().unwrap();
    deck.add_picture(0, photo.clone(), 1600, 1200).unwrap();
    let place = deck.objects(0).unwrap().pop().unwrap();
    deck.add_text_box(0, "Şantiye raporu").unwrap();
    let pdf = deck.export_pdf().unwrap();
    assert!(pdf.len() < 1_200_000, "{} bytes", pdf.len());
    // At 200 dots an inch, in whole blocks of 16.
    let shown = [place.w, place.h].map(|side| side / 72.0 * 200.0);
    let photos = photos_of(pdf, "Şantiye raporu");
    let [[w, h]] = photos[..] else { panic!("{photos:?}") };
    assert!((0.0..=32.0).contains(&(w as f32 - shown[0])) && (0.0..=32.0).contains(&(h as f32 - shown[1])), "{w} × {h} for {shown:?}");
    assert!(keeps(deck.save("a.pptx").unwrap(), &photo));
}

#[test]
fn a_sheets_photo_is_a_jpeg_as_large_as_it_is_printed() {
    let photo = photo();
    let mut grid = GridDoc::blank();
    grid.set_input(0, 0, "Şantiye raporu").unwrap();
    grid.execute(
        "insert.picture",
        &serde_json::json!({ "base64": base64(&photo), "mime": "image/jpeg", "at": "B4", "width": 320, "height": 240 }).to_string(),
    )
    .unwrap();
    let pdf = grid.export_pdf_with(&[0], r#"{"paper":"A4"}"#, r#"{"preset":"normal"}"#, true, None, false).unwrap();
    // Two fonts of the app's own are in it.
    assert!(pdf.len() < 500_000, "{} bytes", pdf.len());
    assert_eq!(photos_of(pdf, "Şantiye raporu"), [[500, 375]], "at 150 dots an inch");
    assert_eq!(grid.picture_bytes(0, 0).unwrap(), photo, "the workbook's own");
    assert!(keeps(grid.save("a.xlsx").unwrap(), &photo));
}

#[test]
fn a_documents_photo_is_a_copy_fit_for_print() {
    let photo = photo();
    let page = || TextPage { width_pt: 595.0, height_pt: 842.0, landscape: false, margin_pt: 72.0, font: "Carlito".into(), size_pt: 11.0 };
    let with = |widths: &[f64]| {
        let mut word = WordDoc::from_text("Şantiye raporu\n".as_bytes(), &page());
        for width in widths {
            word.execute("insert.picture", &serde_json::json!({ "data": base64(&photo), "width": width }).to_string()).unwrap();
        }
        word
    };
    // 120 points at 220 dots an inch are 367 pixels: a quarter of the photo has 400.
    let word = with(&[120.0]);
    assert_eq!(photos_of(word.export("a.pdf").unwrap(), "Şantiye raporu"), [[400, 300]]);
    assert!(keeps(word.export("a.docx").unwrap(), &photo));
    // One in the file, shown twice: as large as the larger of them needs.
    assert_eq!(photos_of(with(&[60.0, 220.0]).export("a.pdf").unwrap(), "Şantiye raporu"), [[800, 600]]);
    // As wide as the page it needs all it has.
    assert_eq!(photos_of(with(&[451.0]).export("a.pdf").unwrap(), "Şantiye raporu"), [[1600, 1200]]);
}
