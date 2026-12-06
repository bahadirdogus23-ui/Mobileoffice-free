//! Pictures Android's own decoders do not read, starting with TIFF: scanned documents, often
//! several pages in one file and often CCITT Group 4 fax pages (institutions, court attachments,
//! office scanners), also LZW, Deflate, PackBits, JPEG and uncompressed, in black and white, grey,
//! colour and palette (docs/TIFF.md).
//!
//! Opening reads only the directories; a page's pixels are decoded when it is drawn, and the
//! last decoded page is kept for the next zoom. Every decode is bounded: a page asking for more
//! than [`MAX_PIXELS`] pixels (or [`MAX_DECODED_BYTES`] of colour) is refused with
//! [`ImageError::TooLarge`], and a panic inside a decoder comes back as an error.

use std::io::Cursor;
use std::panic::{AssertUnwindSafe, catch_unwind};
use std::sync::Arc;

mod ccitt;
mod ifd;

use ifd::{Directory, Reader};

/// Tag numbers and compression codes (TIFF 6.0).
pub(crate) mod tags {
    pub const NEW_SUBFILE_TYPE: u16 = 254;
    pub const IMAGE_WIDTH: u16 = 256;
    pub const IMAGE_LENGTH: u16 = 257;
    pub const BITS_PER_SAMPLE: u16 = 258;
    pub const COMPRESSION: u16 = 259;
    pub const PHOTOMETRIC: u16 = 262;
    pub const FILL_ORDER: u16 = 266;
    pub const STRIP_OFFSETS: u16 = 273;
    pub const SAMPLES_PER_PIXEL: u16 = 277;
    pub const ROWS_PER_STRIP: u16 = 278;
    pub const STRIP_BYTE_COUNTS: u16 = 279;
    pub const X_RESOLUTION: u16 = 282;
    pub const Y_RESOLUTION: u16 = 283;
    pub const T4_OPTIONS: u16 = 292;
    pub const RESOLUTION_UNIT: u16 = 296;
    pub const COLOR_MAP: u16 = 320;
    pub const TILE_OFFSETS: u16 = 324;

    pub const CCITT_RLE: u16 = 2;
    pub const CCITT_G3: u16 = 3;
    pub const CCITT_G4: u16 = 4;
    pub const OLD_JPEG: u16 = 6;
    pub const JPEG: u16 = 7;
    pub const CCITT_RLE_W: u16 = 32771;
}

/// Most pixels one page may have: an A0 sheet scanned at 600 dpi in black and white (a bit over
/// 550 million is A0 at 600 dpi; bilevel pages take one bit a pixel).
pub const MAX_PIXELS: u64 = 600_000_000;
/// Most bytes a grey or colour page may take decoded, and its samples as stored: an A4 colour
/// scan at 600 dpi (104 MB) fits.
pub const MAX_DECODED_BYTES: u64 = 128 << 20;
/// Largest picture [`TiffDoc::render`] draws (pixels), whatever width is asked.
pub const MAX_RENDER_PIXELS: u64 = 32_000_000;
/// Longest side [`TiffDoc::render`] draws: a page of absurd proportions is drawn smaller.
pub const MAX_RENDER_SIDE: u32 = 16_384;
/// Longest page, as a multiple of its width (a till receipt is about 30).
const MAX_ASPECT: u32 = 2_000;
/// Largest decoded page kept for the next draw.
const MAX_CACHED_BYTES: usize = 128 << 20;

#[derive(Debug, thiserror::Error, PartialEq, Eq)]
pub enum ImageError {
    #[error("not a TIFF file")]
    NotTiff,
    #[error("the TIFF has no page that can be read")]
    NoPages,
    #[error("page {0} does not exist")]
    NoPage(u32),
    /// The page's size, in pixels; nothing was allocated for it.
    #[error("page {page} is {width}×{height} pixels, larger than this app opens")]
    TooLarge { page: u32, width: u32, height: u32 },
    #[error("page {page} could not be read: {reason}")]
    Page { page: u32, reason: String },
    #[error("{0}")]
    Encode(String),
}

/// What a page is, from its directory.
#[derive(Clone, Debug, PartialEq)]
pub struct PageInfo {
    pub width: u32,
    pub height: u32,
    /// Horizontal and vertical resolution (72 when the file gives none). Fax pages often have
    /// different ones (204×98 or 204×196), so their pixels are not square.
    pub dpi: (f64, f64),
    /// TIFF compression code (1 none, 3 and 4 CCITT fax, 5 LZW, 7 JPEG, 8 Deflate, 32773 PackBits…).
    pub compression: u16,
    pub photometric: u16,
    pub bits_per_sample: u16,
    pub samples: u16,
}

impl PageInfo {
    /// The page's size in points (1/72 inch), from its pixels and resolution.
    pub fn size_pt(&self) -> (f64, f64) {
        (f64::from(self.width) * 72.0 / self.dpi.0, f64::from(self.height) * 72.0 / self.dpi.1)
    }

    /// Black and white, one bit a pixel.
    pub fn is_bilevel(&self) -> bool {
        self.bits_per_sample == 1 && self.samples == 1 && self.photometric != 3
    }
}

/// A decoded page.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Pixels {
    /// One bit a pixel, 1 for white, most significant bit first, each row starting on a byte.
    Bilevel(Vec<u8>),
    /// One byte a pixel, 0 black.
    Gray(Vec<u8>),
    /// Three bytes a pixel.
    Rgb(Vec<u8>),
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct PageImage {
    pub width: u32,
    pub height: u32,
    pub pixels: Pixels,
}

impl PageImage {
    fn byte_len(&self) -> usize {
        match &self.pixels {
            Pixels::Bilevel(v) | Pixels::Gray(v) | Pixels::Rgb(v) => v.len(),
        }
    }
}

/// Premultiplied RGBA8 (all opaque), row by row: what an ARGB_8888 `Bitmap` holds in memory.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Raster {
    pub width: u32,
    pub height: u32,
    pub pixels: Vec<u8>,
}

struct Page {
    info: PageInfo,
    /// Position of the page's directory in the file's chain (thumbnails included), as the
    /// `tiff` crate counts them.
    chain_index: usize,
    dir: Directory,
}

/// An open TIFF: its bytes (only ever read; see [`TiffDoc::open`]) and pages.
pub struct TiffDoc {
    bytes: Vec<u8>,
    pages: Vec<Page>,
    cache: Option<(usize, Arc<PageImage>)>,
}

/// `len` bytes of `value`, refused rather than aborting the app when memory runs out.
pub(crate) fn filled(len: usize, value: u8) -> Result<Vec<u8>, String> {
    let mut v = Vec::new();
    v.try_reserve_exact(len).map_err(|_| format!("not enough memory for {} MB", len >> 20))?;
    v.resize(len, value);
    Ok(v)
}

fn photometric_default(compression: u16, samples: u16) -> u16 {
    match compression {
        tags::CCITT_RLE | tags::CCITT_G3 | tags::CCITT_G4 | tags::CCITT_RLE_W => 0,
        _ if samples >= 3 => 2,
        _ => 1,
    }
}

impl TiffDoc {
    /// Reads the directories of a TIFF (classic or BigTIFF). The bytes are this document's own
    /// copy: palette pages are marked as grey in it so the `tiff` crate hands back their indices,
    /// which are then looked up in the colour map. Nothing is ever written to the file itself.
    pub fn open(mut bytes: Vec<u8>) -> Result<TiffDoc, ImageError> {
        let mut pages = Vec::new();
        let mut thumbnails = Vec::new();
        let mut patches = Vec::new();
        {
            let (r, first) = Reader::new(&bytes).ok_or(ImageError::NotTiff)?;
            let int = |d: &Directory, tag: u16| d.entries.get(&tag).and_then(|e| r.int(e, 0));
            for (chain_index, (_, dir)) in ifd::walk(&r, first).into_iter().enumerate() {
                let (Some(w), Some(h)) = (int(&dir, tags::IMAGE_WIDTH), int(&dir, tags::IMAGE_LENGTH)) else { continue };
                let (Ok(width), Ok(height)) = (u32::try_from(w), u32::try_from(h)) else { continue };
                if width == 0 || height == 0 {
                    continue;
                }
                let compression = int(&dir, tags::COMPRESSION).and_then(|c| u16::try_from(c).ok()).unwrap_or(1);
                let samples = int(&dir, tags::SAMPLES_PER_PIXEL).and_then(|c| u16::try_from(c).ok()).filter(|&s| s > 0).unwrap_or(1);
                let bits_per_sample = int(&dir, tags::BITS_PER_SAMPLE).and_then(|c| u16::try_from(c).ok()).unwrap_or(1);
                let photometric =
                    int(&dir, tags::PHOTOMETRIC).and_then(|c| u16::try_from(c).ok()).unwrap_or_else(|| photometric_default(compression, samples));
                if photometric == 3
                    && let Some(e) = dir.entries.get(&tags::PHOTOMETRIC)
                    && e.ty == 3
                {
                    patches.push(e.at);
                }
                let unit = int(&dir, tags::RESOLUTION_UNIT).unwrap_or(2);
                let res = |tag| dir.entries.get(&tag).and_then(|e| r.real(e)).map(|v| if unit == 3 { v * 2.54 } else { v });
                let ok = |v: Option<f64>| v.filter(|v| unit != 1 && v.is_finite() && (1.0..=20_000.0).contains(v));
                let (x, y) = (ok(res(tags::X_RESOLUTION)), ok(res(tags::Y_RESOLUTION)));
                let dpi = (x.or(y).unwrap_or(72.0), y.or(x).unwrap_or(72.0));
                let info = PageInfo { width, height, dpi, compression, photometric, bits_per_sample, samples };
                // Reduced-resolution copies (thumbnails) are not pages of the document.
                let reduced = int(&dir, tags::NEW_SUBFILE_TYPE).unwrap_or(0) & 1 != 0;
                let page = Page { info, chain_index, dir };
                if reduced { thumbnails.push(page) } else { pages.push(page) }
            }
        }
        if pages.is_empty() {
            pages = thumbnails;
        }
        if pages.is_empty() {
            return Err(ImageError::NoPages);
        }
        let big_endian = bytes.starts_with(b"MM");
        for at in patches {
            let grey: [u8; 2] = if big_endian { 1u16.to_be_bytes() } else { 1u16.to_le_bytes() };
            if let Some(slot) = bytes.get_mut(at..at + 2) {
                slot.copy_from_slice(&grey);
            }
        }
        Ok(TiffDoc { bytes, pages, cache: None })
    }

    pub fn page_count(&self) -> u32 {
        self.pages.len() as u32
    }

    pub fn page_info(&self, page: u32) -> Result<&PageInfo, ImageError> {
        self.pages.get(page as usize).map(|p| &p.info).ok_or(ImageError::NoPage(page + 1))
    }

    /// Page `page` decoded (kept for the next call when not too large).
    pub fn decode(&mut self, page: u32) -> Result<Arc<PageImage>, ImageError> {
        let i = page as usize;
        if let Some((at, img)) = &self.cache
            && *at == i
        {
            return Ok(img.clone());
        }
        let p = self.pages.get(i).ok_or(ImageError::NoPage(page + 1))?;
        let info = p.info.clone();
        let too_large = ImageError::TooLarge { page: page + 1, width: info.width, height: info.height };
        let pixels = u64::from(info.width) * u64::from(info.height);
        let channels = if info.is_bilevel() {
            0
        } else if info.samples >= 3 || info.photometric == 3 {
            3
        } else {
            1
        };
        // The samples as the file stores them (16-bit ones take two bytes, bilevel ones an eighth).
        let stored = pixels * u64::from(info.samples) * u64::from(info.bits_per_sample) / 8;
        if pixels > MAX_PIXELS || pixels * channels > MAX_DECODED_BYTES || stored > MAX_DECODED_BYTES {
            return Err(too_large);
        }
        // A strip of paper 2000 times longer than wide is a damaged directory, not a scan; it
        // would only be slow to draw and to save.
        let (long, short) = (info.width.max(info.height), info.width.min(info.height));
        if long / short > MAX_ASPECT {
            return Err(ImageError::Page { page: page + 1, reason: format!("the page is {}×{} pixels", info.width, info.height) });
        }
        self.cache = None;
        let bytes = &self.bytes;
        let result = catch_unwind(AssertUnwindSafe(|| decode_page(bytes, p)))
            .unwrap_or_else(|_| Err("the decoder stopped on damaged data".into()))
            .map_err(|reason| ImageError::Page { page: page + 1, reason })?;
        let img = Arc::new(result);
        if img.byte_len() <= MAX_CACHED_BYTES {
            self.cache = Some((i, img.clone()));
        }
        Ok(img)
    }

    /// Page `page` drawn `width` pixels wide, turned `turns` quarter turns clockwise; its height
    /// follows the page's shape in points (so fax pages with oblong pixels look right). Shrinking
    /// averages the pixels under each one drawn, so small text in a scan stays readable.
    pub fn render(&mut self, page: u32, width: u32, turns: u8) -> Result<Raster, ImageError> {
        let (pw, ph) = self.page_info(page)?.size_pt();
        let turns = turns % 4;
        let (pw, ph) = if turns % 2 == 1 { (ph, pw) } else { (pw, ph) };
        let mut out_w = f64::from(width.clamp(1, MAX_RENDER_SIDE));
        let mut out_h = (out_w * ph / pw.max(1e-6)).round().max(1.0);
        let k = (MAX_RENDER_PIXELS as f64 / (out_w * out_h)).sqrt().min(f64::from(MAX_RENDER_SIDE) / out_w.max(out_h));
        if k < 1.0 {
            out_w = (out_w * k).floor().max(1.0);
            out_h = (out_h * k).floor().max(1.0);
        }
        let (out_w, out_h) = (out_w as usize, out_h as usize);
        let img = self.decode(page)?;
        catch_unwind(AssertUnwindSafe(|| draw(&img, out_w, out_h, turns)))
            .unwrap_or_else(|_| Err("drawing stopped".into()))
            .map_err(|reason| ImageError::Page { page: page + 1, reason })
    }

    /// Page `page` as a PNG file of its own, turned `turns` quarter turns clockwise, at its own
    /// resolution (a black-and-white page stays one bit a pixel).
    pub fn page_png(&mut self, page: u32, turns: u8) -> Result<Vec<u8>, ImageError> {
        let dpi = self.page_info(page)?.dpi;
        let img = self.decode(page)?;
        let turns = turns % 4;
        let turned = if turns == 0 { None } else { Some(rotate(&img, turns).map_err(ImageError::Encode)?) };
        let img = turned.as_ref().unwrap_or(&img);
        let dpi = if turns % 2 == 1 { (dpi.1, dpi.0) } else { dpi };
        png_bytes(img, dpi)
    }

    /// Page `page` as a picture file for a PDF page: JPEG for pages stored as JPEG (re-encoded at
    /// high quality rather than kept lossless and many times larger), PNG otherwise (a
    /// black-and-white page becomes a one-bit PNG, which the PDF writer stores as Group 4).
    /// Returns a file name (whose extension says the format) and the bytes.
    pub fn page_for_pdf(&mut self, page: u32) -> Result<(String, Vec<u8>), ImageError> {
        let info = self.page_info(page)?.clone();
        let img = self.decode(page)?;
        let n = page + 1;
        if info.compression == tags::JPEG && !matches!(img.pixels, Pixels::Bilevel(_)) && img.width <= 65_535 && img.height <= 65_535 {
            return Ok((format!("sayfa-{n}.jpg"), jpeg_bytes(&img, info.dpi)?));
        }
        Ok((format!("sayfa-{n}.png"), png_bytes(&img, info.dpi)?))
    }
}

/// Decodes one page into [`Pixels`]: CCITT pages by hand ([`ccitt`]), the rest with `tiff`.
fn decode_page(bytes: &[u8], p: &Page) -> Result<PageImage, String> {
    let info = &p.info;
    let (width, height) = (info.width, info.height);
    match info.compression {
        tags::CCITT_RLE | tags::CCITT_G3 | tags::CCITT_G4 | tags::CCITT_RLE_W => {
            let (r, _) = Reader::new(bytes).ok_or("not a TIFF file")?;
            let packed = ccitt::decode(&r, &p.dir, width, height, info.compression, info.photometric)?;
            return Ok(PageImage { width, height, pixels: Pixels::Bilevel(packed) });
        }
        tags::OLD_JPEG => return Err("old-style JPEG compression (6) is not supported".into()),
        _ => {}
    }
    use tiff::ColorType as C;
    use tiff::decoder::{Decoder, DecodingResult, Limits};
    // The `tiff` crate bounds its pixel buffer and every directory value by this: room for the
    // page's own samples, so a damaged directory cannot ask for more than the page would.
    let stored = u64::from(width) * u64::from(height) * u64::from(info.samples) * u64::from(info.bits_per_sample.max(1)) / 8;
    let mut limits = Limits::default();
    limits.decoding_buffer_size = (stored + (1 << 20)).clamp(4 << 20, MAX_DECODED_BYTES + (1 << 20)) as usize;
    limits.intermediate_buffer_size = limits.decoding_buffer_size;
    let mut dec = Decoder::new(Cursor::new(bytes)).map_err(|e| e.to_string())?.with_limits(limits);
    dec.seek_to_image(p.chain_index).map_err(|e| e.to_string())?;
    let ct = dec.colortype().map_err(|e| e.to_string())?;
    let (dw, dh) = dec.dimensions().map_err(|e| e.to_string())?;
    if (dw, dh) != (width, height) {
        return Err("the page's size changed while reading it".into());
    }
    let palette = info.photometric == 3;
    let map = if palette {
        let (r, _) = Reader::new(bytes).ok_or("not a TIFF file")?;
        let entries = p.dir.entries.get(&tags::COLOR_MAP).and_then(|e| r.ints(e)).ok_or("the palette page has no colour map")?;
        Some(entries)
    } else {
        None
    };
    let n = width as usize * height as usize;
    let decoded = dec.read_image().map_err(|e| e.to_string())?;
    if let Some(map) = map {
        let bits = match ct {
            C::Gray(b) => b,
            other => return Err(format!("{other:?} palette pages are not supported")),
        };
        let size = 1usize << bits.min(16);
        if map.len() < size * 3 {
            return Err("the colour map is too short".into());
        }
        let mut rgb = filled(n.checked_mul(3).ok_or("too large")?, 0)?;
        let put = |px: &mut [u8; 3], i: usize| {
            let i = i.min(size - 1);
            px[0] = (map[i] >> 8) as u8;
            px[1] = (map[size + i] >> 8) as u8;
            px[2] = (map[2 * size + i] >> 8) as u8;
        };
        match decoded {
            DecodingResult::U16(v) if v.len() >= n => {
                rgb.as_chunks_mut::<3>().0.iter_mut().zip(v.iter()).for_each(|(px, &i)| put(px, usize::from(i)))
            }
            DecodingResult::U8(v) => {
                let indices = unpack(&v, width as usize, height as usize, bits)?;
                rgb.as_chunks_mut::<3>().0.iter_mut().zip(indices.iter()).for_each(|(px, &i)| put(px, usize::from(i)));
            }
            _ => return Err("this palette page's samples cannot be read".into()),
        }
        return Ok(PageImage { width, height, pixels: Pixels::Rgb(rgb) });
    }
    // 16-bit samples keep their high byte.
    let data = match decoded {
        DecodingResult::U8(v) => v,
        DecodingResult::U16(v) => v.iter().map(|x| (x >> 8) as u8).collect(),
        _ => return Err("this TIFF sample format (signed or floating point) is not supported".into()),
    };

    let pixels = match ct {
        C::Gray(1) => {
            let need = (width as usize).div_ceil(8) * height as usize;
            if data.len() < need {
                return Err("the page has fewer pixels than its size".into());
            }
            Pixels::Bilevel(data[..need].to_vec())
        }
        C::Gray(b @ (2 | 4)) => Pixels::Gray(unpack_scaled(&data, width as usize, height as usize, b)?),
        C::Gray(8 | 16) => Pixels::Gray(data),
        C::GrayA(8 | 16) => Pixels::Gray(data.as_chunks::<2>().0.iter().map(|p| over_white(p[0], p[1])).collect()),
        C::Multiband { bit_depth: 8 | 16, num_samples } if num_samples > 0 && matches!(info.photometric, 0 | 1) => {
            Pixels::Gray(data.chunks_exact(num_samples as usize).map(|p| p[0]).collect())
        }
        C::RGB(8 | 16) => Pixels::Rgb(data),
        C::RGBA(8 | 16) => {
            let extra = (info.samples as usize).max(4);
            Pixels::Rgb(data.chunks_exact(extra).flat_map(|p| [over_white(p[0], p[3]), over_white(p[1], p[3]), over_white(p[2], p[3])]).collect())
        }
        C::CMYK(8 | 16) | C::CMYKA(8 | 16) => {
            let step = if matches!(ct, C::CMYK(_)) { 4 } else { 5 };
            Pixels::Rgb(
                data.chunks_exact(step)
                    .flat_map(|p| {
                        let k = 255 - u32::from(p[3]);
                        [p[0], p[1], p[2]].map(|c| ((255 - u32::from(c)) * k / 255) as u8)
                    })
                    .collect(),
            )
        }
        C::YCbCr(8) => Pixels::Rgb(data.as_chunks::<3>().0.iter().flat_map(|p| ycbcr(p[0], p[1], p[2])).collect()),
        other => return Err(format!("{other:?} TIFF pages are not supported")),
    };
    let img = PageImage { width, height, pixels };
    let need = match &img.pixels {
        Pixels::Bilevel(_) => 0,
        Pixels::Gray(_) => n,
        Pixels::Rgb(_) => n * 3,
    };
    if img.byte_len() < need {
        return Err("the page has fewer pixels than its size".into());
    }
    Ok(img)
}

/// A sample with straight alpha `a`, laid on white paper.
fn over_white(c: u8, a: u8) -> u8 {
    ((u32::from(c) * u32::from(a) + 255 * (255 - u32::from(a))) / 255) as u8
}

/// JPEG's YCbCr (full range, as in JFIF) to RGB.
fn ycbcr(y: u8, cb: u8, cr: u8) -> [u8; 3] {
    let (y, cb, cr) = (f32::from(y), f32::from(cb) - 128.0, f32::from(cr) - 128.0);
    let c = |v: f32| v.round().clamp(0.0, 255.0) as u8;
    [c(y + 1.402 * cr), c(y - 0.344_136 * cb - 0.714_136 * cr), c(y + 1.772 * cb)]
}

/// Samples of `bits` (1, 2, 4 or 8) packed in rows starting on a byte, one byte each, scaled to
/// 0..=255 (palette indices are kept as they are by passing 8).
fn unpack(data: &[u8], w: usize, h: usize, bits: u8) -> Result<Vec<u8>, String> {
    if bits == 8 {
        return data.get(..w * h).map(<[u8]>::to_vec).ok_or_else(|| "the page has fewer pixels than its size".into());
    }
    let bits = usize::from(bits);
    if !matches!(bits, 1 | 2 | 4) {
        return Err(format!("{bits}-bit samples are not supported"));
    }
    let stride = (w * bits).div_ceil(8);
    if data.len() < stride * h {
        return Err("the page has fewer pixels than its size".into());
    }
    let max = (1u32 << bits) - 1;
    let mut out = filled(w * h, 0)?;
    for y in 0..h {
        let row = &data[y * stride..(y + 1) * stride];
        for x in 0..w {
            let bit = x * bits;
            let v = (u32::from(row[bit / 8]) >> (8 - bits - bit % 8)) & max;
            out[y * w + x] = v as u8;
        }
    }
    Ok(out)
}

/// Like [`unpack`] for display: samples scaled to the full 0..=255 range.
fn unpack_scaled(data: &[u8], w: usize, h: usize, bits: u8) -> Result<Vec<u8>, String> {
    let max = (1u32 << bits) - 1;
    Ok(unpack(data, w, h, bits)?.into_iter().map(|v| (u32::from(v) * 255 / max) as u8).collect())
}

/// Where pixel (`x`, `y`) of the page turned `turns` quarter turns clockwise comes from in the
/// unturned page `w`×`h`.
#[inline(always)]
fn source(x: usize, y: usize, w: usize, h: usize, turns: u8) -> (usize, usize) {
    match turns {
        1 => (y, h - 1 - x),
        2 => (w - 1 - x, h - 1 - y),
        3 => (w - 1 - y, x),
        _ => (x, y),
    }
}

/// `img` drawn `out_w`×`out_h`, turned: each output pixel the average of the source pixels under
/// it (the nearest one when enlarging).
fn draw(img: &PageImage, out_w: usize, out_h: usize, turns: u8) -> Result<Raster, String> {
    let (w, h) = (img.width as usize, img.height as usize);
    match &img.pixels {
        Pixels::Bilevel(v) => {
            let stride = w.div_ceil(8);
            draw_with(w, h, out_w, out_h, turns, |x, y| {
                let white = v[y * stride + x / 8] & (0x80 >> (x % 8)) != 0;
                if white { [255; 3] } else { [0; 3] }
            })
        }
        Pixels::Gray(v) => draw_with(w, h, out_w, out_h, turns, |x, y| [u32::from(v[y * w + x]); 3]),
        Pixels::Rgb(v) => draw_with(w, h, out_w, out_h, turns, |x, y| {
            let i = (y * w + x) * 3;
            [u32::from(v[i]), u32::from(v[i + 1]), u32::from(v[i + 2])]
        }),
    }
}

fn spans(from: usize, to: usize) -> Vec<(usize, usize)> {
    (0..to)
        .map(|o| {
            let a = (o * from / to).min(from - 1);
            let b = ((o + 1) * from / to).clamp(a + 1, from);
            (a, b)
        })
        .collect()
}

/// Most source pixels averaged along each side of one drawn pixel.
const SAMPLES: usize = 6;

fn draw_with(w: usize, h: usize, out_w: usize, out_h: usize, turns: u8, get: impl Fn(usize, usize) -> [u32; 3]) -> Result<Raster, String> {
    let (rw, rh) = if turns % 2 == 1 { (h, w) } else { (w, h) };
    let xs = spans(rw, out_w);
    let ys = spans(rh, out_h);
    let mut out = filled(out_w.checked_mul(out_h).and_then(|n| n.checked_mul(4)).ok_or("too large")?, 255)?;
    for (oy, &(y0, y1)) in ys.iter().enumerate() {
        let row = &mut out[oy * out_w * 4..(oy + 1) * out_w * 4];
        for (ox, &(x0, x1)) in xs.iter().enumerate() {
            let mut sum = [0u32; 3];
            let mut count = 0u32;
            // At most SAMPLES×SAMPLES source pixels each, spread evenly, so a tiny thumbnail of a
            // huge page costs no more than one of an ordinary page.
            for y in (y0..y1).step_by((y1 - y0).div_ceil(SAMPLES)) {
                for x in (x0..x1).step_by((x1 - x0).div_ceil(SAMPLES)) {
                    let (sx, sy) = source(x, y, w, h, turns);
                    let c = get(sx, sy);
                    sum[0] += c[0];
                    sum[1] += c[1];
                    sum[2] += c[2];
                    count += 1;
                }
            }
            let px = &mut row[ox * 4..ox * 4 + 4];
            for c in 0..3 {
                px[c] = ((sum[c] + count / 2) / count.max(1)) as u8;
            }
        }
    }
    Ok(Raster { width: out_w as u32, height: out_h as u32, pixels: out })
}

/// `img` turned `turns` quarter turns clockwise.
fn rotate(img: &PageImage, turns: u8) -> Result<PageImage, String> {
    let (w, h) = (img.width as usize, img.height as usize);
    let (rw, rh) = if turns % 2 == 1 { (h, w) } else { (w, h) };
    let turn = |src: &[u8], n: usize| -> Result<Vec<u8>, String> {
        let mut out = filled(src.len(), 0)?;
        for y in 0..rh {
            for x in 0..rw {
                let (sx, sy) = source(x, y, w, h, turns);
                let (d, s) = ((y * rw + x) * n, (sy * w + sx) * n);
                out[d..d + n].copy_from_slice(&src[s..s + n]);
            }
        }
        Ok(out)
    };
    let pixels = match &img.pixels {
        Pixels::Gray(v) => Pixels::Gray(turn(v, 1)?),
        Pixels::Rgb(v) => Pixels::Rgb(turn(v, 3)?),
        Pixels::Bilevel(v) => {
            let spread = unpack(v, w, h, 1)?;
            let turned = turn(&spread, 1)?;
            let stride = rw.div_ceil(8);
            let mut packed = filled(stride * rh, 0)?;
            for y in 0..rh {
                for x in 0..rw {
                    if turned[y * rw + x] != 0 {
                        packed[y * stride + x / 8] |= 0x80 >> (x % 8);
                    }
                }
            }
            Pixels::Bilevel(packed)
        }
    };
    Ok(PageImage { width: rw as u32, height: rh as u32, pixels })
}

fn png_bytes(img: &PageImage, dpi: (f64, f64)) -> Result<Vec<u8>, ImageError> {
    let err = |e: png::EncodingError| ImageError::Encode(e.to_string());
    let mut out = Vec::new();
    {
        let mut enc = png::Encoder::new(&mut out, img.width, img.height);
        let (color, depth, data) = match &img.pixels {
            Pixels::Bilevel(v) => (png::ColorType::Grayscale, png::BitDepth::One, v),
            Pixels::Gray(v) => (png::ColorType::Grayscale, png::BitDepth::Eight, v),
            Pixels::Rgb(v) => (png::ColorType::Rgb, png::BitDepth::Eight, v),
        };
        enc.set_color(color);
        enc.set_depth(depth);
        let ppm = |d: f64| (d / 0.0254).round() as u32;
        enc.set_pixel_dims(Some(png::PixelDimensions { xppu: ppm(dpi.0), yppu: ppm(dpi.1), unit: png::Unit::Meter }));
        let mut w = enc.write_header().map_err(err)?;
        w.write_image_data(data).map_err(err)?;
        w.finish().map_err(err)?;
    }
    Ok(out)
}

fn jpeg_bytes(img: &PageImage, dpi: (f64, f64)) -> Result<Vec<u8>, ImageError> {
    let (data, color) = match &img.pixels {
        Pixels::Gray(v) => (v, jpeg_encoder::ColorType::Luma),
        Pixels::Rgb(v) => (v, jpeg_encoder::ColorType::Rgb),
        Pixels::Bilevel(_) => return Err(ImageError::Encode("a black-and-white page is not stored as JPEG".into())),
    };
    let mut out = Vec::new();
    let mut enc = jpeg_encoder::Encoder::new(&mut out, 90);
    let d = |v: f64| v.round().clamp(1.0, 65_535.0) as u16;
    enc.set_density(jpeg_encoder::PixelDensity { density: (d(dpi.0), d(dpi.1)), unit: jpeg_encoder::PixelDensityUnit::Inches });
    enc.encode(data, img.width as u16, img.height as u16, color).map_err(|e| ImageError::Encode(e.to_string()))?;
    Ok(out)
}

#[cfg(test)]
mod robustness;
#[cfg(test)]
mod tests;

#[cfg(test)]
#[global_allocator]
static ALLOC: mo_fuzz::CountingAlloc = mo_fuzz::CountingAlloc;
