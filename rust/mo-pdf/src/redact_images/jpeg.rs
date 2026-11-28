//! JPEG and JPEG 2000 pictures blackened under marks.
//!
//! A JPEG is decoded to its samples as stored, without any colour conversion: grey, YCbCr, RGB
//! (an Adobe JPEG with no colour transform), CMYK or YCCK, baseline or progressive (zune-jpeg).
//! The covered pixels get the stored values that mean black in that colour space, through the
//! image's `/Decode` array, and the samples are coded again in the same colour space, so the
//! picture means what it meant everywhere else (jpeg-encoder writes the Adobe marker CMYK and
//! YCCK need). Nothing is converted to RGB and back: a CMYK scan stays CMYK.
//!
//! A JPEG 2000 picture is decoded (hayro-jpeg2000) and stored losslessly (Flate), as there is no
//! JPEG 2000 encoder here; an alpha channel it carries for the picture becomes a soft mask.

use pdfcraft_cos::{Dict, Document, ImageBudget, Object, Stream};
use zune_jpeg::zune_core::bytestream::ZCursor;
use zune_jpeg::zune_core::colorspace::ColorSpace;
use zune_jpeg::zune_core::options::DecoderOptions;

use super::{Cover, JPEG_QUALITY, MAX_PIXELS, Role, cleaned_dict, colour_space, dim, int, inverted};

/// How a JPEG's stored components are to be read (ISO 32000-2 §7.4.8).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(super) enum Stored {
    Grey,
    /// YCbCr, turned into RGB by the reader.
    Ycc,
    /// RGB as stored (an Adobe marker with transform 0, or `/ColorTransform 0`).
    Rgb,
    /// CMYK as stored.
    Cmyk,
    /// YCbCr and K, the first three turned into RGB and then CMY by the reader.
    Ycck,
}

/// The transform flag of a JPEG's Adobe marker (APP14), if it has one before its first scan.
pub(super) fn adobe_transform(data: &[u8]) -> Option<u8> {
    let mut i = 2;
    while i + 4 <= data.len() {
        if data[i] != 0xFF {
            return None;
        }
        let marker = data[i + 1];
        if marker == 0xFF {
            i += 1;
            continue;
        }
        // Start of scan, end of image: no more markers before the data.
        if matches!(marker, 0xDA | 0xD9) {
            return None;
        }
        if (0xD0..=0xD7).contains(&marker) || marker == 0x01 {
            i += 2;
            continue;
        }
        let len = usize::from(u16::from_be_bytes([data[i + 2], data[i + 3]]));
        let body = data.get(i + 4..i + 2 + len)?;
        if marker == 0xEE && body.len() >= 12 && body.starts_with(b"Adobe") {
            return Some(body[11]);
        }
        i += 2 + len;
    }
    None
}

/// How `n` stored components are read: the Adobe marker decides, else `/ColorTransform` (1 for
/// three components and 0 for four when absent). `None` for a transform the marker doesn't define.
pub(super) fn stored_as(n: usize, adobe: Option<u8>, color_transform: Option<i64>) -> Option<Stored> {
    let transform = match adobe {
        Some(t @ 0..=2) => i64::from(t),
        Some(_) => return None,
        None => color_transform.unwrap_or(if n == 3 { 1 } else { 0 }),
    };
    Some(match (n, transform) {
        (1, _) => Stored::Grey,
        (3, 0) => Stored::Rgb,
        (3, _) => Stored::Ycc,
        (4, 0) => Stored::Cmyk,
        (4, 2) => Stored::Ycck,
        (4, _) => return None,
        _ => return None,
    })
}

/// The stored samples of a black pixel (or, for a soft mask, an opaque one) of a JPEG read as
/// `stored`, with `inv` telling which components' decode arrays run from high to low.
pub(super) fn black(stored: Stored, role: Role, inv: &[bool]) -> Option<Vec<u8>> {
    let lo = |c: usize| if inv.get(c).copied().unwrap_or(false) { 255 } else { 0 };
    let hi = |c: usize| 255 - lo(c);
    Some(match (role, stored) {
        (Role::SoftMask, Stored::Grey) => vec![hi(0)],
        (Role::Picture, Stored::Grey) => vec![lo(0)],
        (Role::Picture, Stored::Rgb) => vec![lo(0), lo(1), lo(2)],
        // Y black; the chroma neutral.
        (Role::Picture, Stored::Ycc) => vec![lo(0), 128, 128],
        (Role::Picture, Stored::Cmyk) => vec![hi(0), hi(1), hi(2), hi(3)],
        // Y black is RGB black, so full C, M and Y; and full K.
        (Role::Picture, Stored::Ycck) => vec![lo(0), 128, 128, hi(3)],
        _ => return None,
    })
}

/// The `/ColorTransform` of a JPEG's decode parameters, through references.
fn color_transform(doc: &Document, s: &Stream) -> Option<i64> {
    let parms = s.dict.get(b"DecodeParms").map(|p| doc.resolve(p))?;
    let parms = match &*parms {
        Object::Array(a) => a.last().map(|p| doc.resolve(p))?,
        _ => parms.clone(),
    };
    parms.as_dict().and_then(|d| int(doc, d, b"ColorTransform"))
}

/// JPEG `data` of image `s` with the covered pixels blackened for `role`, coded again.
pub(super) fn blackened_jpeg(doc: &Document, s: &Stream, data: &[u8], cover: &Cover<'_>, role: Role, budget: &mut ImageBudget) -> Option<Stream> {
    let (w, h) = (dim(doc, &s.dict, b"Width")?, dim(doc, &s.dict, b"Height")?);
    if (w as u64) * (h as u64) > MAX_PIXELS || w > usize::from(u16::MAX) || h > usize::from(u16::MAX) {
        return None;
    }
    let options = DecoderOptions::default().set_strict_mode(false).set_max_width(usize::from(u16::MAX)).set_max_height(usize::from(u16::MAX));
    let mut dec = zune_jpeg::JpegDecoder::new_with_options(ZCursor::new(data), options);
    dec.decode_headers().ok()?;
    // The renderer draws the JPEG at its own size; another size in the dictionary would put the
    // blackened pixels elsewhere than the mark.
    if dec.dimensions()? != (w, h) {
        return None;
    }
    let n = usize::from(dec.info()?.components);
    let stored = stored_as(n, adobe_transform(data), color_transform(doc, s))?;
    let input = dec.input_colorspace()?;
    if input.num_components() != n {
        return None;
    }
    let samples = (w * h) as u64 * n as u64;
    if !budget.pay_jpeg(samples, data) {
        return None;
    }
    // The samples as stored: the decoder copies them out unconverted when asked for its input.
    dec.set_options(options.jpeg_set_out_colorspace(input));
    let mut px = dec.decode().ok()?;
    if px.len() != w * h * n {
        return None;
    }
    let value = black(stored, role, &inverted(doc, &s.dict, n))?;
    cover.fill(&mut px, w, h, &value);
    let ct = match stored {
        Stored::Grey => jpeg_encoder::ColorType::Luma,
        Stored::Ycc => jpeg_encoder::ColorType::Ycbcr,
        Stored::Rgb => jpeg_encoder::ColorType::Rgb,
        Stored::Cmyk => {
            // jpeg-encoder stores CMYK inverted (the Adobe way, 255 − value): given the inverse,
            // it stores the samples as they were.
            px.iter_mut().for_each(|v| *v = 255 - *v);
            jpeg_encoder::ColorType::Cmyk
        }
        Stored::Ycck => jpeg_encoder::ColorType::Ycck,
    };
    let mut out = Vec::with_capacity(data.len() + data.len() / 4);
    let mut enc = jpeg_encoder::Encoder::new(&mut out, JPEG_QUALITY);
    if matches!(stored, Stored::Cmyk) {
        // No subsampled ink: a CMYK picture's colours are in C, M and Y.
        enc.set_sampling_factor(jpeg_encoder::SamplingFactor::F_1_1);
    }
    enc.encode(&px, w as u16, h as u16, ct).ok()?;
    drop(px);
    let mut dict = cleaned_dict(s);
    dict.set(b"Filter".to_vec(), Object::name("DCTDecode"));
    dict.set(b"BitsPerComponent".to_vec(), Object::Int(8));
    Some(Stream::from_raw(dict, out))
}

/// JPEG 2000 `data` of image `s` with the covered pixels blackened for `role`, stored with
/// Flate; with the soft mask its alpha channel gave, if it had one the picture uses
/// (`/SMaskInData`).
pub(super) fn blackened_jpx(doc: &Document, s: &Stream, data: &[u8], cover: &Cover<'_>, role: Role, budget: &mut ImageBudget) -> Option<(Stream, Option<Stream>)> {
    let img = hayro_jpeg2000::Image::new(data, &hayro_jpeg2000::DecodeSettings::default()).ok()?;
    let (w, h) = (img.width() as usize, img.height() as usize);
    if (dim(doc, &s.dict, b"Width")?, dim(doc, &s.dict, b"Height")?) != (w, h) || (w as u64) * (h as u64) > MAX_PIXELS {
        return None;
    }
    let n = usize::from(img.color_space().num_channels());
    let alpha = img.has_alpha();
    let ch = n + usize::from(alpha);
    if n == 0 || !budget.pay_pixels((w * h * ch) as u64) {
        return None;
    }
    let px = img.decode().ok()?;
    if px.len() != w * h * ch {
        return None;
    }
    // The decode array means nothing to JPEG 2000 data (ISO 32000-2 §8.9.5.1) and would to the
    // Flate data stored instead: it goes.
    let mut dict = cleaned_dict(s);
    dict.remove(b"Decode");
    let smask_in_data = int(doc, &s.dict, b"SMaskInData").unwrap_or(0);
    dict.remove(b"SMaskInData");
    let value = match role {
        Role::SoftMask if n == 1 => vec![255],
        Role::Picture => {
            let subtractive = match s.dict.get(b"ColorSpace") {
                Some(cs) => {
                    let (cn, sub) = colour_space(doc, cs)?;
                    let indexed = matches!(doc.resolve(cs).as_array().and_then(|a| a.first().cloned()), Some(Object::Name(ref k)) if k == b"Indexed");
                    if cn != n || indexed {
                        return None;
                    }
                    sub
                }
                None => {
                    dict.set(
                        b"ColorSpace".to_vec(),
                        Object::name(match n {
                            1 => "DeviceGray",
                            3 => "DeviceRGB",
                            4 => "DeviceCMYK",
                            _ => return None,
                        }),
                    );
                    n == 4
                }
            };
            vec![if subtractive { 255 } else { 0 }; n]
        }
        _ => return None,
    };
    dict.set(b"BitsPerComponent".to_vec(), Object::Int(8));
    let (mut colour, mut mask) = if alpha {
        let mut colour = Vec::with_capacity(w * h * n);
        let mut mask = Vec::with_capacity(w * h);
        for p in px.chunks_exact(ch) {
            colour.extend_from_slice(&p[..n]);
            mask.push(p[n]);
        }
        (colour, Some(mask))
    } else {
        (px, None)
    };
    cover.fill(&mut colour, w, h, &value);
    let smask = match mask.as_mut() {
        Some(m) if smask_in_data != 0 && role == Role::Picture && !s.dict.contains(b"SMask") => {
            cover.fill(m, w, h, &[255]);
            let mut md = Dict::new();
            md.set(b"Type".to_vec(), Object::name("XObject"));
            md.set(b"Subtype".to_vec(), Object::name("Image"));
            md.set(b"Width".to_vec(), Object::Int(w as i64));
            md.set(b"Height".to_vec(), Object::Int(h as i64));
            md.set(b"ColorSpace".to_vec(), Object::name("DeviceGray"));
            md.set(b"BitsPerComponent".to_vec(), Object::Int(8));
            Some(Stream::flate(md, m))
        }
        _ => None,
    };
    Some((Stream::flate(dict, &colour), smask))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_adobe_marker_and_colour_transform_decide_how_samples_are_read() {
        assert_eq!(stored_as(3, None, None), Some(Stored::Ycc));
        assert_eq!(stored_as(3, None, Some(0)), Some(Stored::Rgb));
        // The marker wins over the dictionary.
        assert_eq!(stored_as(3, Some(1), Some(0)), Some(Stored::Ycc));
        assert_eq!(stored_as(4, None, None), Some(Stored::Cmyk));
        assert_eq!(stored_as(4, Some(2), None), Some(Stored::Ycck));
        assert_eq!(stored_as(4, Some(7), None), None);
        assert_eq!(stored_as(1, Some(1), None), Some(Stored::Grey));
    }

    #[test]
    fn black_follows_the_decode_array() {
        assert_eq!(black(Stored::Grey, Role::Picture, &[false]), Some(vec![0]));
        assert_eq!(black(Stored::Grey, Role::Picture, &[true]), Some(vec![255]));
        assert_eq!(black(Stored::Cmyk, Role::Picture, &[true; 4]), Some(vec![0; 4]));
        assert_eq!(black(Stored::Cmyk, Role::Picture, &[false; 4]), Some(vec![255; 4]));
        assert_eq!(black(Stored::Ycck, Role::Picture, &[false; 4]), Some(vec![0, 128, 128, 255]));
        assert_eq!(black(Stored::Grey, Role::SoftMask, &[false]), Some(vec![255]));
        assert_eq!(black(Stored::Rgb, Role::SoftMask, &[false; 3]), None);
    }

    #[test]
    fn the_adobe_marker_is_found_before_the_scan() {
        let mut j = vec![0xFF, 0xD8];
        // An APP0, then APP14 "Adobe" with transform 2.
        j.extend_from_slice(&[0xFF, 0xE0, 0, 4, 0, 0]);
        j.extend_from_slice(&[0xFF, 0xEE, 0, 14]);
        j.extend_from_slice(b"Adobe\x00\x64\x00\x00\x00\x00\x02");
        j.extend_from_slice(&[0xFF, 0xDA, 0, 2]);
        assert_eq!(adobe_transform(&j), Some(2));
        assert_eq!(adobe_transform(&[0xFF, 0xD8, 0xFF, 0xDA, 0, 2]), None);
        assert_eq!(adobe_transform(&[0xFF, 0xD8, 0xFF, 0xEE, 0xFF, 0xFF]), None);
    }
}
