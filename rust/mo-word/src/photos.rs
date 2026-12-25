//! Photos too large for the engine's PDF writer. It decodes every picture whole to check it and,
//! past 512 MB (67 megapixels), leaves a grey box; a phone takes photos of 108 and 200. The PDF
//! gets a smaller copy of such a photo. The document keeps the photo itself.

use std::sync::Arc;

use jpeg_decoder::{CodingProcess, Decoder, PixelFormat};
use wordcraft_doc::Document;

/// A copy is at least this many pixels long: about 450 dpi across an A4 page's text.
const COPY_SIDE: u16 = 3000;

/// Most pixels a copy may have.
const MOST_PIXELS: u32 = 54_000_000;

/// `doc` with smaller copies of its largest photos, for writing a PDF of it; `None` when the
/// writer takes them all as they are.
pub(crate) fn for_pdf(doc: &Document) -> Option<Document> {
    let copies: Vec<_> = doc.media.iter().filter_map(|(key, bytes)| Some((key.clone(), Arc::new(smaller(bytes)?)))).collect();
    if copies.is_empty() {
        return None;
    }
    let mut out = doc.clone();
    out.media.extend(copies);
    Some(out)
}

/// A copy of the JPEG `bytes` at a half, a quarter or an eighth of its size; `None` for one the PDF
/// writer takes, and for every other picture.
fn smaller(bytes: &[u8]) -> Option<Vec<u8>> {
    if !bytes.starts_with(&[0xFF, 0xD8]) {
        return None;
    }
    let mut decoder = Decoder::new(bytes);
    decoder.read_info().ok()?;
    let info = decoder.info()?;
    let (w, h) = (u32::from(info.width), u32::from(info.height));
    let color = match info.pixel_format {
        PixelFormat::RGB24 => jpeg_encoder::ColorType::Rgb,
        PixelFormat::L8 => jpeg_encoder::ColorType::Luma,
        _ => return None,
    };
    if wordcraft_geom::decode_peak_fits(w, h, 3, wordcraft_geom::MAX_DECODED_BYTES) {
        return None;
    }
    // A progressive one keeps up to six bytes of coefficients a pixel while it decodes.
    if info.coding_process == CodingProcess::DctProgressive && u64::from(w) * u64::from(h) * 6 > wordcraft_geom::MAX_DECODED_BYTES {
        return None;
    }
    let (w, h) = if w >= h { decoder.scale(COPY_SIDE, u16::MAX) } else { decoder.scale(u16::MAX, COPY_SIDE) }.ok()?;
    // An eighth of the largest size a file can claim is still 67 megapixels.
    if u32::from(w) * u32::from(h) > MOST_PIXELS {
        return None;
    }
    let pixels = decoder.decode().ok()?;
    let mut out = Vec::new();
    let mut encoder = jpeg_encoder::Encoder::new(&mut out, 90);
    if let Some(profile) = decoder.icc_profile() {
        encoder.add_icc_profile(&profile).ok()?;
    }
    encoder.encode(&pixels, w, h, color).ok()?;
    Some(out)
}
