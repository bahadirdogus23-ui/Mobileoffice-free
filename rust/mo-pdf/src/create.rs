//! New PDFs from pictures: one page per picture, either the picture's own size or an A4 page
//! (turned to match the picture) with the picture fitted inside a margin.

use pdfcraft_cos::{Dict, Object, PdfString, SaveOptions, Stream};

use crate::PdfError;

const A4: (f64, f64) = (595.28, 841.89);
/// About 1 cm around a picture on an A4 page.
const MARGIN: f64 = 28.35;

fn err<E: std::fmt::Display>(e: E) -> PdfError {
    PdfError::Edit(e.to_string())
}

/// A PDF of `images` (file name, bytes: JPEG, PNG, TIFF, GIF, BMP or JPEG 2000), in order, a page
/// for each picture (and for each page of a TIFF).
///
/// Photos stand upright by their camera orientation. The page draws them turned: their pixels stay
/// as the camera wrote them, however many there are. What else the camera noted beside the photo
/// (EXIF: when, and where on the map) does not go into the PDF, which is made to be sent around.
pub fn images_to_pdf(images: &[(String, Vec<u8>)], fit_a4: bool) -> Result<Vec<u8>, PdfError> {
    pictures_into_pdf(images.to_vec(), fit_a4)
}

/// [`images_to_pdf`], letting go of the files once they are in the PDF: many photos of tens of
/// megabytes are held twice at most.
pub fn pictures_into_pdf(mut images: Vec<(String, Vec<u8>)>, fit_a4: bool) -> Result<Vec<u8>, PdfError> {
    let Some((first, _)) = images.first() else { return Err(PdfError::Edit("no pictures".into())) };
    let title = first.rsplit_once('.').map_or(first.as_str(), |(stem, _)| stem).to_string();
    let mut turns = images.iter_mut().filter(|(_, b)| b.starts_with(&[0xFF, 0xD8])).map(|(_, b)| take_exif(b)).collect::<Vec<_>>().into_iter();
    let mut doc = pdfcraft_create::from_images(&images).map_err(err)?;
    drop(images);
    for page in pdfcraft_annot::page_refs(&doc).map_err(err)? {
        let Some(shown) = shown_picture(&doc, page) else { continue };
        // Only a JPEG is stored as one, so their pages come in the order of `turns`.
        let turn = if shown.jpeg { turns.next().unwrap_or(1) } else { 1 };
        if turn == 1 && !fit_a4 {
            continue;
        }
        let (w, h) = if turn >= 5 { (shown.height, shown.width) } else { (shown.width, shown.height) };
        let (pw, ph, margin) = match (fit_a4, w > h) {
            (true, true) => (A4.1, A4.0, MARGIN),
            (true, false) => (A4.0, A4.1, MARGIN),
            (false, _) => (w, h, 0.0),
        };
        let k = ((pw - 2.0 * margin) / w.max(1e-3)).min((ph - 2.0 * margin) / h.max(1e-3));
        let (dw, dh) = (w * k, h * k);
        let cm = upright(turn, (pw - dw) / 2.0, (ph - dh) / 2.0, dw, dh).map(|v| format!("{v:.3}")).join(" ");
        doc.set(shown.content, Object::Stream(Stream::flate(Dict::new(), format!("q {cm} cm /Im0 Do Q\n").as_bytes())));
        doc.update_dict(page, |d| d.set(b"MediaBox".to_vec(), Object::Array([0.0, 0.0, pw, ph].into_iter().map(Object::Real).collect())))
            .map_err(err)?;
    }
    finish(doc, &title)
}

/// The picture on a page made from one: the page's size as made (the picture's own), the stream
/// that draws it and whether it is stored as a JPEG.
struct Shown {
    width: f64,
    height: f64,
    content: pdfcraft_cos::ObjRef,
    jpeg: bool,
}

fn shown_picture(doc: &pdfcraft_cos::Document, page: pdfcraft_cos::ObjRef) -> Option<Shown> {
    let page = doc.get(page).as_dict().cloned()?;
    let size = page.get(b"MediaBox")?.as_array()?.iter().map(Object::as_f64).collect::<Option<Vec<_>>>()?;
    let resources = page.get(b"Resources")?.as_dict()?;
    let picture = resources.get(b"XObject")?.as_dict()?.reference(b"Im0")?;
    let jpeg = matches!(&*doc.get(picture), Object::Stream(s) if s.dict.name(b"Filter") == Some(b"DCTDecode".as_slice()));
    Some(Shown { width: *size.get(2)?, height: *size.get(3)?, content: page.reference(b"Contents")?, jpeg })
}

/// The matrix that draws a picture with EXIF `orientation` upright in the box at `x`, `y` (its
/// lower left corner, points) of `w` × `h`.
fn upright(orientation: u8, x: f64, y: f64, w: f64, h: f64) -> [f64; 6] {
    match orientation {
        2 => [-w, 0.0, 0.0, h, x + w, y],
        3 => [-w, 0.0, 0.0, -h, x + w, y + h],
        4 => [w, 0.0, 0.0, -h, x, y + h],
        5 => [0.0, -h, -w, 0.0, x + w, y + h],
        6 => [0.0, -h, w, 0.0, x, y + h],
        7 => [0.0, h, w, 0.0, x, y],
        8 => [0.0, h, -w, 0.0, x + w, y],
        _ => [w, 0.0, 0.0, h, x, y],
    }
}

/// Takes the EXIF notes out of a JPEG; the orientation they gave (1 to 8; 1 without any).
fn take_exif(jpeg: &mut Vec<u8>) -> u8 {
    let mut orientation = None;
    let mut notes = Vec::new();
    let mut at = 2;
    while let Some(&[0xFF, marker, hi, lo]) = jpeg.get(at..at + 4) {
        match marker {
            // A fill byte, then markers without a length.
            0xFF => at += 1,
            0x01 | 0xD0..=0xD8 => at += 2,
            // The picture itself begins.
            0xD9 | 0xDA => break,
            _ => {
                let end = at + 2 + usize::from(u16::from_be_bytes([hi, lo])).max(2);
                let Some(segment) = jpeg.get(at + 4..end) else { break };
                if marker == 0xE1
                    && let Some(tiff) = segment.strip_prefix(b"Exif\0\0")
                {
                    orientation = orientation.or_else(|| exif_orientation(tiff));
                    notes.push(at..end);
                }
                at = end;
            }
        }
    }
    for note in notes.into_iter().rev() {
        jpeg.drain(note);
    }
    orientation.unwrap_or(1)
}

/// The Orientation tag of EXIF notes, which are laid out as a TIFF file's first directory.
fn exif_orientation(tiff: &[u8]) -> Option<u8> {
    let little = match tiff.get(..4)? {
        b"II*\0" => true,
        b"MM\0*" => false,
        _ => return None,
    };
    let short = |at: usize| tiff.get(at..at + 2).map(|b| if little { u16::from_le_bytes([b[0], b[1]]) } else { u16::from_be_bytes([b[0], b[1]]) });
    let long = |at: usize| {
        tiff.get(at..at + 4).map(|b| if little { u32::from_le_bytes([b[0], b[1], b[2], b[3]]) } else { u32::from_be_bytes([b[0], b[1], b[2], b[3]]) })
    };
    let directory = usize::try_from(long(4)?).ok().filter(|d| *d < tiff.len())?;
    let entries = (0..usize::from(short(directory)?)).map(|i| directory + 2 + 12 * i);
    let value = entries.take_while(|e| e + 12 <= tiff.len()).find(|e| short(*e) == Some(0x0112))? + 8;
    u8::try_from(short(value)?).ok().filter(|v| (1..=8).contains(v))
}

/// Largest page side a PDF allows (200 inches).
const MAX_SIDE: f64 = 14_400.0;

/// A PDF of `count` pages, each one picture at its own size and resolution, the pictures asked for
/// one at a time from `next` (a file name whose extension says the format, the bytes, and the
/// page's turn in degrees, a multiple of 90), so only one is decoded at a time: the pages of a
/// long scan. Recognised words in `ocr` (page indexes of the new PDF) are laid over their pages
/// as invisible text, making the PDF searchable.
pub fn pictures_to_pdf(
    title: &str,
    count: usize,
    mut next: impl FnMut(usize) -> Result<(String, Vec<u8>, i32), PdfError>,
    ocr: &[crate::OcrPage],
) -> Result<Vec<u8>, PdfError> {
    if count == 0 {
        return Err(PdfError::Edit("no pages".into()));
    }
    let mut doc = pdfcraft_create::blank(A4.0, A4.1, count).map_err(err)?;
    let pages = pdfcraft_annot::page_refs(&doc).map_err(err)?;
    for (i, page) in pages.into_iter().enumerate().take(count) {
        let (name, bytes, turn) = next(i)?;
        let (image, (w, h)) = pdfcraft_create::image_xobject(&mut doc, &name, &bytes).map_err(err)?;
        drop(bytes);
        let k = (MAX_SIDE / w.max(h).max(1e-3)).min(1.0);
        let (w, h) = ((w * k).max(1.0), (h * k).max(1.0));
        let content = doc.add(Object::Stream(Stream::flate(Dict::new(), format!("q {w:.3} 0 0 {h:.3} 0 0 cm /Im0 Do Q\n").as_bytes())));
        let mut xobjects = Dict::new();
        xobjects.set(b"Im0".to_vec(), Object::Ref(image));
        let mut resources = Dict::new();
        resources.set(b"XObject".to_vec(), Object::Dict(xobjects));
        let turn = turn.rem_euclid(360) / 90 * 90;
        doc.update_dict(page, |d| {
            d.set(b"MediaBox".to_vec(), Object::Array([0.0, 0.0, w, h].into_iter().map(Object::Real).collect()));
            d.set(b"Resources".to_vec(), Object::Dict(resources));
            d.set(b"Contents".to_vec(), Object::Ref(content));
            if turn != 0 {
                d.set(b"Rotate".to_vec(), Object::Int(i64::from(turn)));
            }
        })
        .map_err(err)?;
    }
    let bytes = finish(doc, title)?;
    if ocr.iter().all(|p| p.words.is_empty()) {
        return Ok(bytes);
    }
    let mut pdf = crate::PdfDoc::open(bytes, None)?;
    pdf.add_ocr_pages(ocr)?;
    pdf.save()
}

/// Names this app as the producer (AGENTS.md: no ArtCraft names) and writes the whole file.
fn finish(mut doc: pdfcraft_cos::Document, title: &str) -> Result<Vec<u8>, PdfError> {
    let mut info = Dict::new();
    info.set(b"Title".to_vec(), PdfString::text(title));
    info.set(b"Producer".to_vec(), PdfString::text("BadoOffice"));
    let info = doc.add(Object::Dict(info));
    doc.trailer_mut().set(b"Info".to_vec(), Object::Ref(info));
    pdfcraft_cos::write_full(&doc, &SaveOptions::default()).map_err(|e| PdfError::Save(e.to_string()))
}
