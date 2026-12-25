//! Phone photos on a page: the largest are drawn without being held whole, and a page of several
//! is drawn again without decoding them all again. In a process of its own: its memory is what is
//! measured.

use mo_fuzz::{memory, photo};
use mo_word::WordDoc;

/// A document with `photos` on lines of their own, each `width` points wide.
fn document(photos: &[Vec<u8>], width: f32) -> WordDoc {
    let mut doc = WordDoc::from_text(
        b"",
        &mo_word::TextPage { width_pt: 595.0, height_pt: 842.0, landscape: false, margin_pt: 72.0, font: "Carlito".into(), size_pt: 11.0 },
    );
    for p in photos {
        doc.execute("insert.picture", &serde_json::json!({ "data": base64(p), "width": width }).to_string()).unwrap();
        doc.execute("text.newParagraph", "").unwrap();
    }
    doc
}

fn base64(bytes: &[u8]) -> String {
    const LETTERS: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut out = String::with_capacity(bytes.len() * 4 / 3 + 4);
    for three in bytes.chunks(3) {
        let n = three.iter().fold(0u32, |n, b| n << 8 | u32::from(*b)) << (8 * (3 - three.len()));
        for i in 0..4 {
            out.push(if i <= three.len() { LETTERS[(n >> (18 - 6 * i)) as usize & 63] as char } else { '=' });
        }
    }
    out
}

/// Takes the bytes of the slice it holds, in order, and nothing else.
struct Compare<'a>(&'a [u8]);

impl std::io::Write for Compare<'_> {
    fn write(&mut self, bytes: &[u8]) -> std::io::Result<usize> {
        self.0 = self.0.strip_prefix(bytes).ok_or_else(|| std::io::Error::other("something else"))?;
        Ok(bytes.len())
    }

    fn flush(&mut self) -> std::io::Result<()> {
        Ok(())
    }
}

#[test]
fn photos_are_drawn_at_the_size_a_page_shows() {
    // (Another decoder reads the first one.)
    for (w, h) in [(800, 600), (8160, 6120), (16320, 12240)] {
        let doc = document(&[photo(w, h)], 400.0);
        let (before, _) = memory();
        let r = doc.render_page(0, 1.0, false).unwrap();
        let (_, most) = memory();
        // At the margins (72 points), 400 × 300 points.
        let shade = |x: usize, y: usize| r.pixels[((72 + y) * r.width as usize + 72 + x) * 4];
        for y in [20, 150, 280] {
            assert!(shade(20, y) > 240 && shade(180, y) > 240, "{w} × {h}: light on the left ({}, {})", shade(20, y), shade(180, y));
            assert!(shade(220, y) < 16 && shade(380, y) < 16, "{w} × {h}: dark on the right ({}, {})", shade(220, y), shade(380, y));
        }
        // Whole, it is 800 MB.
        assert!(most < before + 200, "{w} × {h}: {before} MB, then {most} MB");
    }

    // One that claims to be as large as a JPEG can be does not take the memory for it.
    let mut claims = photo(800, 600);
    let at = claims.windows(2).position(|w| w == [0xFF, 0xC0]).unwrap() + 5;
    claims[at..at + 4].fill(0xFF);
    let doc = document(&[claims], 400.0);
    let (_, before) = memory();
    for scale in [0.5, 1.0, 16.0] {
        doc.render_tile(0, scale, 0.0, 0.0, 100, 100, false).unwrap();
    }
    doc.export("a.pdf").unwrap();
    let (_, most) = memory();
    assert!(most < before + 50, "{before} MB, then {most} MB");

    // In a PDF it is there too, as a smaller copy; the document keeps the photo itself.
    let largest = photo(16320, 12240);
    let doc = document(std::slice::from_ref(&largest), 400.0);
    let pdf = doc.export("a.pdf").unwrap();
    assert_eq!(pdf.windows(3).filter(|w| *w == [0xFF, 0xD8, 0xFF]).count(), 1, "one photo in the PDF");
    let mut docx = zip::ZipArchive::new(std::io::Cursor::new(doc.export("a.docx").unwrap())).unwrap();
    let kept =
        (0..docx.len()).any(|i| std::io::copy(&mut docx.by_index(i).unwrap(), &mut Compare(&largest)).is_ok_and(|n| n == largest.len() as u64));
    assert!(kept, "the photo as it was in the document");

    // Six photos of 12 megapixels, 48 MB each when whole: drawn again without decoding them again.
    let photos: Vec<_> = (0..6).map(|i| photo(4000 - 16 * i, 3000)).collect();
    let doc = document(&photos, 120.0);
    assert_eq!(doc.page_count(), 1);
    let took = || {
        let start = std::time::Instant::now();
        doc.render_page(0, 1.0, false).unwrap();
        start.elapsed()
    };
    let (first, again) = (took(), took());
    assert!(again * 4 < first, "first {first:?}, again {again:?}");
}
