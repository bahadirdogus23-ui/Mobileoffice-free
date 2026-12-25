//! Smaller PDFs. Upstream writes the drawing of a page as plain text and a picture as runs of equal
//! bytes, of which a photo has none: a sheet of 5000 rows made 8 MB, one of 60 photos 33. With
//! [`set_compact`] on, page contents and pictures are compressed, and photos are written as JPEG.

use std::sync::atomic::{AtomicBool, Ordering};

use jpeg_encoder::{ColorType, Encoder, SamplingFactor};
use miniz_oxide::deflate::compress_to_vec_zlib;

static ON: AtomicBool = AtomicBool::new(false);

/// Whether the documents made from now on are compressed; until this is called they are as upstream
/// writes them.
pub fn set_compact(on: bool) {
    ON.store(on, Ordering::Relaxed);
}

pub(crate) fn is_on() -> bool {
    ON.load(Ordering::Relaxed)
}

/// About the quality phones save their photos at.
const QUALITY: u8 = 90;

/// Fewer pixels than this are an icon, never a photo.
const ICON: usize = 64 * 64;

/// A photo takes this many times the room without loss that it takes as a JPEG: 4 to 14 times, grey ones
/// the least. Letters, however they were scaled, take at most twice as much, most of them less.
const PHOTO: usize = 3;

/// A drawing shorter than this stays readable: nothing is won on it.
const SHORT: usize = 4096;

/// The drawing of a page, compressed; `None` when it stays as it is.
pub(crate) fn content(drawing: &str) -> Option<Vec<u8>> {
    (drawing.len() >= SHORT).then(|| compress_to_vec_zlib(drawing.as_bytes(), 6))
}

/// The bytes of a picture, or of its opacity, in the shorter of two ways without loss, and the name
/// of the filter that reads them.
pub(crate) fn lossless(bytes: &[u8]) -> (&'static str, Vec<u8>) {
    let (runs, flat) = (super::run_length(bytes), compress_to_vec_zlib(bytes, 6));
    if flat.len() < runs.len() { ("FlateDecode", flat) } else { ("RunLengthDecode", runs) }
}

/// The colours of a picture `width` × `height` pixels large: as a JPEG when it is a photo, else
/// without loss.
pub(crate) fn picture(width: u32, height: u32, rgb: &[u8], opaque: bool) -> (&'static str, Vec<u8>) {
    let jpeg = if opaque && rgb.len() >= ICON * 3 { jpeg(width, height, rgb) } else { None };
    match jpeg {
        Some(jpeg) if jpeg.len() < room(width as usize, rgb) / PHOTO => ("DCTDecode", jpeg),
        _ => lossless(rgb),
    }
}

fn jpeg(width: u32, height: u32, rgb: &[u8]) -> Option<Vec<u8>> {
    let mut out = Vec::new();
    let mut encoder = Encoder::new(&mut out, QUALITY);
    encoder.set_sampling_factor(SamplingFactor::F_2_2);
    // Not with tables made for it: the encoder then writes each colour in a scan of its own, and
    // zune-jpeg, which reads PDFs back in some programs, makes green stripes of that.
    encoder.encode(rgb, u16::try_from(width).ok()?, u16::try_from(height).ok()?, ColorType::Rgb).ok()?;
    Some(out)
}

/// About what `rgb` takes without loss, by one in eight of its rows.
fn room(width: usize, rgb: &[u8]) -> usize {
    let sample: Vec<u8> = rgb.chunks(width * 3 * 8).step_by(8).flatten().copied().collect();
    compress_to_vec_zlib(&sample, 1).len() * (rgb.len() / sample.len().max(1))
}

#[cfg(test)]
mod tests {
    use super::super::{Font, PdfDoc, Rect};
    use super::*;

    /// What `draw` draws, as upstream writes it and compact.
    fn both(draw: impl Fn(&mut PdfDoc)) -> [Vec<u8>; 2] {
        [false, true].map(|compact| {
            let mut doc = PdfDoc { compact, ..PdfDoc::default() };
            draw(&mut doc);
            doc.finish()
        })
    }

    /// The streams of `pdf` with their dictionaries, read back unless they are JPEGs.
    fn streams(pdf: &[u8]) -> Vec<(String, Vec<u8>)> {
        let find = |from: usize, what: &[u8]| pdf[from..].windows(what.len()).position(|w| w == what).map(|i| from + i);
        let mut out = Vec::new();
        let mut at = 0;
        while let Some(end) = find(at, b" >>\nstream\n") {
            let start = pdf[..end].windows(2).rposition(|w| w == b"<<").unwrap();
            let dict = String::from_utf8(pdf[start..end].to_vec()).unwrap();
            let length: usize = dict.rsplit("/Length ").next().unwrap().parse().unwrap();
            let data = &pdf[end + 11..end + 11 + length];
            assert!(pdf[end + 11 + length..].starts_with(b"\nendstream\n"));
            let read = if dict.contains("/FlateDecode") {
                miniz_oxide::inflate::decompress_to_vec_zlib(data).unwrap()
            } else if dict.contains("/RunLengthDecode") {
                runs(data)
            } else {
                data.to_vec()
            };
            out.push((dict, read));
            at = end + 11 + length;
        }
        out
    }

    fn runs(mut data: &[u8]) -> Vec<u8> {
        let mut out = Vec::new();
        while let [n, rest @ ..] = data {
            match usize::from(*n) {
                128 => break,
                n if n < 128 => {
                    out.extend_from_slice(&rest[..=n]);
                    data = &rest[n + 1..];
                }
                n => {
                    out.extend(std::iter::repeat_n(rest[0], 257 - n));
                    data = &rest[1..];
                }
            }
        }
        out
    }

    /// 200 × 150 pixels: a sweep of colours with the grain of a photo.
    fn photo() -> Vec<u8> {
        let mut noise = 7u32;
        (0..200 * 150usize)
            .flat_map(|i| {
                noise = noise.wrapping_mul(1_103_515_245).wrapping_add(12_345);
                let grain = (noise >> 16) as u8 % 16;
                [(i % 200) as u8 + grain, (i / 200) as u8 + 60 + grain, 120 + grain, 255]
            })
            .collect()
    }

    /// 200 × 150 pixels: bars of four colours on white, as a chart has.
    fn chart() -> Vec<u8> {
        let bars = [[200, 40, 40], [40, 160, 60], [50, 80, 200], [240, 180, 20]];
        (0..200 * 150usize)
            .flat_map(|i| {
                let (x, y) = (i % 200, i / 200);
                let [r, g, b] = if x % 50 > 10 && y > 20 + x / 2 { bars[x / 50] } else { [255; 3] };
                [r, g, b, 255]
            })
            .collect()
    }

    #[test]
    fn a_compact_document_says_the_same_in_less_room() {
        let [plain, compact] = both(|doc| {
            for n in 0..3 {
                let page = doc.add_page(612.0, 792.0);
                for row in 0..60 {
                    page.text(20.0, 12.0 * row as f32, 9.0, Font::Helvetica, [0, 0, 0], &format!("Satır {n}.{row}: beton dökümü 1.250,00"));
                }
                page.image_rgba(Rect::new(300.0, 300.0, 200.0, 150.0), &chart(), [200, 150]);
            }
            doc.add_page(612.0, 792.0).text(20.0, 20.0, 9.0, Font::Helvetica, [0, 0, 0], "kısa");
        });
        assert!(compact.len() * 5 < plain.len(), "{} and {} bytes", compact.len(), plain.len());
        let (plain, compact) = (streams(&plain), streams(&compact));
        assert_eq!(plain.iter().map(|s| &s.1).collect::<Vec<_>>(), compact.iter().map(|s| &s.1).collect::<Vec<_>>());
        // One picture for the three pages, then their drawings; the short one stays readable.
        let filter = |s: &(String, Vec<u8>)| s.0.split("/Filter /").nth(1).map(|f| f.split(' ').next().unwrap_or_default().to_string());
        assert_eq!(
            compact.iter().map(filter).collect::<Vec<_>>(),
            [Some("FlateDecode".into()), Some("FlateDecode".into()), Some("FlateDecode".into()), Some("FlateDecode".into()), None]
        );
    }

    #[test]
    fn a_photo_becomes_a_jpeg() {
        let [plain, compact] = both(|doc| {
            for _ in 0..2 {
                doc.add_page(612.0, 792.0).image_rgba(Rect::new(0.0, 0.0, 200.0, 150.0), &photo(), [200, 150]);
            }
        });
        assert!(compact.len() * 4 < plain.len(), "{} and {} bytes", compact.len(), plain.len());
        let pictures: Vec<_> = streams(&compact).into_iter().filter(|s| s.0.contains("/Subtype /Image")).collect();
        let [(dict, jpeg)] = &pictures[..] else { panic!("{} pictures", pictures.len()) };
        assert!(dict.contains("/Width 200 /Height 150 /BitsPerComponent 8 /ColorSpace /DeviceRGB /Filter /DCTDecode"), "{dict}");
        assert_eq!(jpeg.windows(2).filter(|w| *w == [0xFF, 0xDA]).count(), 1, "one scan");
        let shown = jpeg_decoder::Decoder::new(&jpeg[..]).decode().unwrap();
        let photo = photo();
        let off: usize = shown.as_chunks::<3>().0.iter().zip(photo.as_chunks::<4>().0).map(|(a, b)| usize::from(a[1].abs_diff(b[1]))).sum();
        assert!(off < 200 * 150 * 5, "off by {} in the mean", off as f32 / 30_000.0);
    }

    #[test]
    fn only_photos_lose_detail() {
        let rgb = |rgba: &[u8]| rgba.as_chunks::<4>().0.iter().flat_map(|p| [p[0], p[1], p[2]]).collect::<Vec<_>>();
        assert_eq!(picture(200, 150, &rgb(&photo()), true).0, "DCTDecode");
        assert_eq!(picture(200, 150, &rgb(&photo()), false).0, "FlateDecode", "one with a soft edge");
        assert_eq!(picture(200, 150, &rgb(&chart()), true).0, "FlateDecode");
        assert_eq!(picture(40, 40, &rgb(&photo())[..4800], true).0, "FlateDecode", "an icon");
        assert_eq!(picture(200, 150, &[90; 90_000], true).0, "FlateDecode", "one colour");
        assert_eq!(picture(2, 2, &[90; 12], true).0, "RunLengthDecode");
        let grey: Vec<u8> = photo().as_chunks::<4>().0.iter().flat_map(|p| [p[1]; 3]).collect();
        assert_eq!(picture(200, 150, &grey, true).0, "DCTDecode");
        // As thin as can be.
        for (w, h) in [(4096, 1), (1, 4096)] {
            assert!(!picture(w, h, &grey[..12_288], true).1.is_empty());
        }
    }
}
