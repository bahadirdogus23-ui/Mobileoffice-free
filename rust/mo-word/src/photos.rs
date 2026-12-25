//! The photos of a PDF. A document holds them as the phone took them, 12 megapixels and more; its PDF
//! gets copies with the detail a printer shows at the size they have on the page, which take about a
//! tenth of the room. The document keeps the photos themselves.
//!
//! One too large for the engine's PDF writer (it decodes every picture whole to check it and, past
//! 512 MB or 67 megapixels, leaves a grey box) gets a copy however large it is on the page.

use std::collections::HashMap;
use std::sync::Arc;

use mo_convert::photos::{jpeg_size, smaller_copies};
use wordcraft_doc::Document;
use wordcraft_layout::DocLayout;
use wordcraft_layout::display::{DisplayOptions, Draw, page_display};

/// Dots an inch a photo has at least, where the document has as many: what Office keeps for print.
const DPI: f32 = 220.0;

/// `doc`, laid out as `layout`, with smaller copies of its photos, for writing a PDF of it; `None`
/// when all of them stay as they are.
pub(crate) fn for_pdf(doc: &Document, layout: &DocLayout) -> Option<Document> {
    let photos: Vec<_> = doc.media.iter().filter_map(|(key, bytes)| Some((key, bytes, jpeg_size(bytes)?))).collect();
    if photos.is_empty() {
        return None;
    }
    let mut shown = HashMap::new();
    for page in &layout.pages {
        largest(&page_display(doc, page, &DisplayOptions::default()), &mut shown);
    }
    let fits = |[w, h]: [u32; 2]| wordcraft_geom::decode_peak_fits(w, h, 3, wordcraft_geom::MAX_DECODED_BYTES);
    let wanted: Vec<_> = photos
        .iter()
        .map(|(key, bytes, size)| {
            let most = if fits(*size) { *size } else { size.map(|side| side / 2) };
            // (One that is on no page as a picture stays as it is.)
            let points = shown.get(key.as_str()).copied().unwrap_or([f32::INFINITY; 2]);
            (bytes.as_slice(), [0, 1].map(|i| ((points[i] / 72.0 * DPI).ceil() as u32).min(most[i])))
        })
        .collect();
    let copies: Vec<_> = photos
        .iter()
        .zip(smaller_copies(&wanted))
        .filter_map(|((key, bytes, size), copy)| Some((key, bytes, size, copy?)))
        // One that hardly saves room is not worth the detail.
        .filter(|(_, bytes, size, copy)| copy.len() < bytes.len() / 4 * 3 || !fits(**size))
        .map(|(key, _, _, copy)| (key.to_string(), Arc::new(copy)))
        .collect();
    if copies.is_empty() {
        return None;
    }
    let mut out = doc.clone();
    out.media.extend(copies);
    Some(out)
}

/// Notes in `shown`, by its key, the largest size (points) at which each picture is drawn, the part of
/// it that is cropped off included.
fn largest(draws: &[Draw], shown: &mut HashMap<String, [f32; 2]>) {
    for draw in draws {
        match draw {
            Draw::Image { rect, media, crop: [left, top, right, bottom], .. } => {
                // The part that shows, as the PDF writer reads the crop.
                let part = |from: f32, to: f32| (1.0 - from.clamp(0.0, 1.0) - to.clamp(0.0, 1.0)).max(0.005);
                let of = shown.entry(media.clone()).or_default();
                *of = [of[0].max(rect.w / part(*left, *right)), of[1].max(rect.h / part(*top, *bottom))];
            }
            Draw::Figure { draws: items, .. } | Draw::Turned { items, .. } | Draw::Rotated { items, .. } | Draw::Clip { items, .. } => {
                largest(items, shown)
            }
            _ => {}
        }
    }
}
