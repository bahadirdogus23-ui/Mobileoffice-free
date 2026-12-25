//! Smaller copies of photos, for a PDF that shows them small. A phone's photo has 12 megapixels and
//! more, a page printed well shows two, and a report of a building site has dozens of them.

use std::sync::atomic::{AtomicUsize, Ordering};

use jpeg_decoder::{CodingProcess, Decoder, PixelFormat};
use jpeg_encoder::{ColorType, Encoder, SamplingFactor};

/// Quality of the copies, about that of a phone's photos.
const QUALITY: u8 = 90;

/// Most pixels of a copy: an eighth of the largest size a file can claim is still 67 megapixels.
const MOST_PIXELS: u32 = 54_000_000;

/// Most memory for decoding a progressive photo, which keeps up to six bytes a pixel until its end.
const MOST_KEPT: u64 = 512 << 20;

/// Copies made at the same time, each of some 40 MB while it is.
const AT_ONCE: usize = 4;

/// Width and height of the JPEG `bytes`; `None` for any other picture.
pub fn jpeg_size(bytes: &[u8]) -> Option<[u32; 2]> {
    let info = read(bytes)?.info()?;
    Some([info.width.into(), info.height.into()])
}

/// A copy of each of `photos` at a half, a quarter or an eighth of its size, whichever is the
/// smallest that is still as wide and as high as asked for (pixels). `None` where a half is too
/// small, and for pictures that are not JPEGs of grey or ordinary colours.
pub fn smaller_copies(photos: &[(&[u8], [u32; 2])]) -> Vec<Option<Vec<u8>>> {
    let cores = std::thread::available_parallelism().map_or(1, |n| n.get());
    let next = AtomicUsize::new(0);
    let mut out: Vec<_> = photos.iter().map(|_| None).collect();
    std::thread::scope(|threads| {
        let some = || {
            let mut made = Vec::new();
            loop {
                let i = next.fetch_add(1, Ordering::Relaxed);
                let Some((bytes, wanted)) = photos.get(i) else { return made };
                made.push((i, smaller_copy(bytes, *wanted)));
            }
        };
        let running: Vec<_> = (0..(cores - 1).clamp(1, AT_ONCE).min(photos.len())).map(|_| threads.spawn(some)).collect();
        // One that failed leaves its photos as they are.
        for (i, copy) in running.into_iter().flat_map(|r| r.join().unwrap_or_default()) {
            out[i] = copy;
        }
    });
    out
}

fn read(bytes: &[u8]) -> Option<Decoder<&[u8]>> {
    if !bytes.starts_with(&[0xFF, 0xD8]) {
        return None;
    }
    let mut decoder = Decoder::new(bytes);
    decoder.read_info().ok()?;
    Some(decoder)
}

fn smaller_copy(bytes: &[u8], wanted: [u32; 2]) -> Option<Vec<u8>> {
    let mut decoder = read(bytes)?;
    let info = decoder.info()?;
    let color = match info.pixel_format {
        PixelFormat::RGB24 => ColorType::Rgb,
        PixelFormat::L8 => ColorType::Luma,
        _ => return None,
    };
    let (w, h) = (u32::from(info.width), u32::from(info.height));
    let share = (f64::from(wanted[0]) / f64::from(w)).max(f64::from(wanted[1]) / f64::from(h));
    if share > 0.5 || (info.coding_process == CodingProcess::DctProgressive && u64::from(w) * u64::from(h) * 6 > MOST_KEPT) {
        return None;
    }
    // Decoded at that size: only the few coarsest patterns of each block of 8 × 8 pixels.
    let (w, h) = decoder.scale((f64::from(w) * share).ceil() as u16, u16::MAX).ok()?;
    if u32::from(w) * u32::from(h) > MOST_PIXELS {
        return None;
    }
    let pixels = decoder.decode().ok()?;
    let mut out = Vec::new();
    let mut encoder = Encoder::new(&mut out, QUALITY);
    encoder.set_sampling_factor(SamplingFactor::F_2_2);
    // Not with tables made for it (set_optimized_huffman_tables): the encoder then writes each colour
    // in a scan of its own, and zune-jpeg, with which the engines read pictures, makes green stripes
    // of that where the colours have half the detail.
    if let Some(profile) = decoder.icc_profile() {
        encoder.add_icc_profile(&profile).ok()?;
    }
    encoder.encode(&pixels, w, h, color).ok()?;
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A photo in colour, red on its left half and blue on its right, with a colour profile.
    fn coloured(w: u16, h: u16, profile: &[u8]) -> Vec<u8> {
        let pixels: Vec<u8> = (0..usize::from(w) * usize::from(h))
            .flat_map(|i| if i % usize::from(w) < usize::from(w) / 2 { [200, 40, 40] } else { [30, 60, 190] })
            .collect();
        let mut out = Vec::new();
        let mut encoder = Encoder::new(&mut out, 95);
        encoder.add_icc_profile(profile).unwrap();
        encoder.encode(&pixels, w, h, ColorType::Rgb).unwrap();
        out
    }

    fn one(bytes: &[u8], wanted: [u32; 2]) -> Option<Vec<u8>> {
        smaller_copies(&[(bytes, wanted)]).pop().unwrap()
    }

    #[test]
    fn a_copy_is_the_smallest_that_is_large_enough() {
        let photo = mo_fuzz::photo(1600, 1200);
        assert_eq!(jpeg_size(&photo), Some([1600, 1200]));
        let size = |wanted| one(&photo, wanted).map(|copy| jpeg_size(&copy).unwrap());
        assert_eq!(size([1600, 1200]), None);
        assert_eq!(size([801, 1]), None);
        assert_eq!(size([1, 601]), None);
        assert_eq!(size([800, 600]), Some([800, 600]));
        assert_eq!(size([401, 1]), Some([800, 600]));
        assert_eq!(size([400, 300]), Some([400, 300]));
        assert_eq!(size([1, 301]), Some([800, 600]));
        assert_eq!(size([200, 150]), Some([200, 150]));
        assert_eq!(size([0, 0]), Some([200, 150]));
        // Not a whole number of times.
        assert_eq!(one(&mo_fuzz::photo(1001, 777), [500, 380]).map(|c| jpeg_size(&c)), Some(Some([501, 389])));
    }

    #[test]
    fn copies_look_like_their_photos_and_keep_their_order() {
        let grey = mo_fuzz::photo(800, 600);
        let red = coloured(640, 480, b"a profile");
        let copies = smaller_copies(&[(&grey, [100, 75]), (b"\x89PNG\r\n\x1a\n", [1, 1]), (&red, [300, 200]), (&grey, [800, 600]), (&red, [80, 60])]);
        assert_eq!(copies.iter().map(Option::is_some).collect::<Vec<_>>(), [true, false, true, false, true]);
        for (copy, size, left, right) in [
            (&copies[0], [100, 75], &[248u8][..], &[8u8][..]),
            (&copies[2], [320, 240], &[200, 40, 40], &[30, 60, 190]),
            (&copies[4], [80, 60], &[200, 40, 40], &[30, 60, 190]),
        ] {
            assert_eq!(copy.as_ref().unwrap().windows(2).filter(|w| *w == [0xFF, 0xDA]).count(), 1, "one scan");
            let mut decoder = read(copy.as_ref().unwrap()).unwrap();
            let pixels = decoder.decode().unwrap();
            assert_eq!(jpeg_size(copy.as_ref().unwrap()), Some(size));
            for (x, colour) in [(size[0] / 4, left), (size[0] * 3 / 4, right)] {
                let at = (size[1] / 2 * size[0] + x) as usize * colour.len();
                assert!(pixels[at..].iter().zip(colour).all(|(a, b)| a.abs_diff(*b) < 8), "{size:?} {x}: {:?}", &pixels[at..at + colour.len()]);
            }
            if colour_channels(copy) == 3 {
                assert_eq!(decoder.icc_profile().as_deref(), Some(&b"a profile"[..]));
            }
        }
    }

    fn colour_channels(copy: &Option<Vec<u8>>) -> usize {
        read(copy.as_ref().unwrap()).and_then(|d| d.info()).map_or(0, |i| i.pixel_format.pixel_bytes())
    }

    #[test]
    fn damaged_photos_are_left_alone() {
        let photo = coloured(640, 480, b"p");
        assert_eq!(jpeg_size(b""), None);
        assert_eq!(jpeg_size(&photo[..40]), None);
        let mut claims = photo.clone();
        let at = claims.windows(2).position(|w| w == [0xFF, 0xC0]).unwrap() + 5;
        claims[at..at + 4].fill(0xFF);
        // (Cut short, or claiming more than there is: a copy or none, never a panic.)
        let _ = smaller_copies(&[(&photo[..photo.len() / 2], [10, 10]), (&claims, [10, 10]), (&photo[..40], [10, 10])]);
        let mut rng = mo_fuzz::Rng::new(7);
        let hostile: Vec<Vec<u8>> = (0..200).map(|_| mo_fuzz::mutate(&mut rng, &photo, &[&[0xFF, 0xC2], &[0xFF, 0xDA], &[0xFF, 0xC4]])).collect();
        let _ = smaller_copies(&hostile.iter().map(|b| (&b[..], [20, 20])).collect::<Vec<_>>());
    }
}
