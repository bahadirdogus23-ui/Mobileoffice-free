use super::*;

/// One page of a hand-built TIFF: its size, tags and a single strip of (already compressed) data.
pub(crate) struct Spec {
    pub width: u32,
    pub height: u32,
    pub bits: Vec<u16>,
    pub compression: u16,
    pub photometric: u16,
    pub data: Vec<u8>,
    pub dpi: Option<(u32, u32)>,
    /// More entries: tag, type (3 SHORT, 4 LONG) and values.
    pub extra: Vec<(u16, u16, Vec<u32>)>,
}

impl Spec {
    pub fn new(width: u32, height: u32, compression: u16, photometric: u16, data: Vec<u8>) -> Spec {
        Spec { width, height, bits: vec![1], compression, photometric, data, dpi: None, extra: Vec::new() }
    }
}

/// A little-endian classic TIFF of `pages`, written the way scanners do: data, then directory.
/// (The `tiff` crate writes no bilevel, CCITT or palette pages, so the tests build those here.)
pub(crate) fn build(pages: &[Spec]) -> Vec<u8> {
    let mut out = b"II*\0\0\0\0\0".to_vec();
    let mut link = 4usize;
    for p in pages {
        let strip = out.len() as u32;
        out.extend_from_slice(&p.data);
        if out.len() % 2 == 1 {
            out.push(0);
        }
        let mut entries: Vec<(u16, u16, Vec<u32>)> = vec![
            (256, 4, vec![p.width]),
            (257, 4, vec![p.height]),
            (258, 3, p.bits.iter().map(|&b| u32::from(b)).collect()),
            (259, 3, vec![u32::from(p.compression)]),
            (262, 3, vec![u32::from(p.photometric)]),
            (273, 4, vec![strip]),
            (277, 3, vec![p.bits.len() as u32]),
            (278, 4, vec![p.height]),
            (279, 4, vec![p.data.len() as u32]),
        ];
        if let Some((x, y)) = p.dpi {
            entries.push((282, 5, vec![x, 1]));
            entries.push((283, 5, vec![y, 1]));
            entries.push((296, 3, vec![2]));
        }
        entries.extend(p.extra.iter().cloned());
        entries.sort_by_key(|e| e.0);
        // Values that do not fit in an entry go before the directory.
        let mut placed = Vec::new();
        for (_, ty, values) in &entries {
            let bytes: Vec<u8> = match ty {
                3 => values.iter().flat_map(|&v| (v as u16).to_le_bytes()).collect(),
                _ => values.iter().flat_map(|&v| v.to_le_bytes()).collect(),
            };
            if bytes.len() > 4 {
                placed.push(Some(out.len() as u32));
                out.extend_from_slice(&bytes);
            } else {
                placed.push(None);
            }
        }
        let ifd = out.len();
        out[link..link + 4].copy_from_slice(&(ifd as u32).to_le_bytes());
        out.extend_from_slice(&(entries.len() as u16).to_le_bytes());
        for ((tag, ty, values), at) in entries.iter().zip(&placed) {
            let count = if *ty == 5 { values.len() / 2 } else { values.len() };
            out.extend_from_slice(&tag.to_le_bytes());
            out.extend_from_slice(&ty.to_le_bytes());
            out.extend_from_slice(&(count as u32).to_le_bytes());
            let mut field = [0u8; 4];
            match at {
                Some(off) => field.copy_from_slice(&off.to_le_bytes()),
                None if *ty == 3 => {
                    for (i, v) in values.iter().enumerate() {
                        field[i * 2..i * 2 + 2].copy_from_slice(&(*v as u16).to_le_bytes());
                    }
                }
                None => field.copy_from_slice(&values[0].to_le_bytes()),
            }
            out.extend_from_slice(&field);
        }
        link = out.len();
        out.extend_from_slice(&[0; 4]);
    }
    out
}

/// `rows` (true = black) as CCITT Group 4.
pub(crate) fn g4(rows: &[Vec<bool>]) -> Vec<u8> {
    let width = rows[0].len() as u16;
    let mut enc = fax::encoder::Encoder::new(fax::VecWriter::new());
    for row in rows {
        let _ = enc.encode_line(row.iter().map(|&b| if b { fax::Color::Black } else { fax::Color::White }), width);
    }
    enc.finish().map(fax::VecWriter::finish).unwrap_or_default()
}

/// A page of `w`×`h` with a black frame and a black bar across its middle third.
pub(crate) fn scan(w: usize, h: usize) -> Vec<Vec<bool>> {
    (0..h)
        .map(|y| (0..w).map(|x| x == 0 || y == 0 || x == w - 1 || y == h - 1 || (y > h / 3 && y < 2 * h / 3 && x > w / 4 && x < 3 * w / 4)).collect())
        .collect()
}

/// Bits ("0"/"1") packed most significant first, padded with zeros.
fn bits(s: &str) -> Vec<u8> {
    let s: Vec<u8> = s.bytes().filter(|b| *b == b'0' || *b == b'1').collect();
    s.chunks(8).map(|c| c.iter().enumerate().fold(0u8, |acc, (i, &b)| acc | (u8::from(b == b'1') << (7 - i)))).collect()
}

fn pixel(r: &Raster, x: u32, y: u32) -> [u8; 4] {
    let i = ((y * r.width + x) * 4) as usize;
    r.pixels[i..i + 4].try_into().unwrap()
}

fn is_black(r: &Raster, x: u32, y: u32) -> bool {
    pixel(r, x, y)[0] < 64
}

fn is_white(r: &Raster, x: u32, y: u32) -> bool {
    pixel(r, x, y)[0] > 192
}

#[test]
fn a_multi_page_group_4_fax_opens_with_its_sizes_and_draws() {
    let rows = scan(800, 1000);
    let page = |dpi| {
        let mut s = Spec::new(800, 1000, tags::CCITT_G4, 0, g4(&rows));
        s.dpi = Some(dpi);
        s
    };
    let file = build(&[page((200, 200)), page((204, 98)), page((300, 300))]);
    let mut doc = TiffDoc::open(file).unwrap();
    assert_eq!(doc.page_count(), 3);
    let (w, h) = doc.page_info(0).unwrap().size_pt();
    assert!((w - 288.0).abs() < 0.01 && (h - 360.0).abs() < 0.01, "800 px at 200 dpi is 4 inches: {w}×{h}");
    // Fax "normal" resolution: pixels twice as tall as wide, so the page is twice as tall.
    let (w, h) = doc.page_info(1).unwrap().size_pt();
    assert!((h / w - (1000.0 / 98.0) / (800.0 / 204.0)).abs() < 1e-6);
    assert!(doc.page_info(0).unwrap().is_bilevel());

    let img = doc.decode(0).unwrap();
    let Pixels::Bilevel(bits) = &img.pixels else { panic!("a fax page stays one bit a pixel") };
    assert_eq!(bits.len(), 100 * 1000);
    // Frame black, paper white, bar black.
    assert_eq!(bits[0] & 0x80, 0);
    assert_ne!(bits[50 * 100 + 10], 0);

    let r = doc.render(0, 400, 0).unwrap();
    assert_eq!((r.width, r.height), (400, 500));
    assert!(is_white(&r, 50, 50));
    assert!(is_black(&r, 200, 250), "the bar is drawn");
    assert_eq!(pixel(&r, 50, 50)[3], 255);
    // Turned a quarter: width and height swap, and the bar is still in the middle.
    let r = doc.render(0, 500, 1).unwrap();
    assert_eq!((r.width, r.height), (500, 400));
    assert!(is_black(&r, 250, 200));
    assert!(is_white(&r, 20, 20));
    assert!(doc.render(3, 100, 0).is_err());
}

#[test]
fn black_is_zero_fax_pages_follow_libtiff() {
    // A white run is a 0 bit; BlackIsZero shows it black (as libtiff and every viewer on it).
    let rows = scan(64, 64);
    let mut doc = TiffDoc::open(build(&[Spec::new(64, 64, tags::CCITT_G4, 1, g4(&rows))])).unwrap();
    let r = doc.render(0, 64, 0).unwrap();
    assert!(is_white(&r, 0, 0) && is_black(&r, 10, 10));
}

#[test]
fn group_3_one_dimensional_pages_are_read() {
    // 8 pixels wide: four white then four black, then a white row; each row after an EOL.
    let eol = "000000000001";
    let data = bits(&format!("{eol} 1011 011 {eol} 10011 {eol}{eol}{eol}{eol}{eol}{eol}"));
    let mut doc = TiffDoc::open(build(&[Spec::new(8, 2, tags::CCITT_G3, 0, data)])).unwrap();
    let img = doc.decode(0).unwrap();
    assert_eq!(img.pixels, Pixels::Bilevel(vec![0xF0, 0xFF]));
    // The same rows reversed bit by bit (FillOrder 2, as some fax machines write them).
    let reversed: Vec<u8> = bits(&format!("{eol} 1011 011 {eol} 10011 {eol}")).iter().map(|b| b.reverse_bits()).collect();
    let mut spec = Spec::new(8, 2, tags::CCITT_G3, 0, reversed);
    spec.extra.push((266, 3, vec![2]));
    let mut doc = TiffDoc::open(build(&[spec])).unwrap();
    assert_eq!(doc.decode(0).unwrap().pixels, Pixels::Bilevel(vec![0xF0, 0xFF]));
}

#[test]
fn a_damaged_fax_strip_keeps_the_rows_before_it() {
    let rows = scan(64, 64);
    let mut data = g4(&rows);
    data.truncate(data.len() / 2);
    data.extend_from_slice(&[0x00; 8]);
    let mut doc = TiffDoc::open(build(&[Spec::new(64, 64, tags::CCITT_G4, 0, data)])).unwrap();
    let r = doc.render(0, 64, 0).unwrap();
    assert!(is_black(&r, 0, 1), "the frame's first rows are there");
}

#[test]
fn uncompressed_one_bit_pages_are_read() {
    // 1 = white with BlackIsZero; rows start on a byte.
    let mut doc = TiffDoc::open(build(&[Spec::new(10, 2, 1, 1, vec![0b1010_0000, 0b0100_0000, 0xFF, 0xC0])])).unwrap();
    let img = doc.decode(0).unwrap();
    assert_eq!(img.pixels, Pixels::Bilevel(vec![0b1010_0000, 0b0100_0000, 0xFF, 0xC0]));
    // WhiteIsZero: the same bits mean the opposite.
    let mut doc = TiffDoc::open(build(&[Spec::new(8, 1, 1, 0, vec![0b1111_0000])])).unwrap();
    assert_eq!(doc.decode(0).unwrap().pixels, Pixels::Bilevel(vec![0b0000_1111]));
}

fn encoded<C: tiff::encoder::colortype::ColorType<Inner = u8>>(compression: tiff::encoder::Compression, pages: &[(u32, u32, Vec<u8>)]) -> Vec<u8>
where
    [u8]: tiff::encoder::TiffValue,
{
    let mut out = Cursor::new(Vec::new());
    let mut enc = tiff::encoder::TiffEncoder::new(&mut out).unwrap().with_compression(compression);
    for (w, h, data) in pages {
        let mut im = enc.new_image::<C>(*w, *h).unwrap();
        im.resolution(tiff::tags::ResolutionUnit::Inch, tiff::encoder::Rational { n: 150, d: 1 });
        im.write_data(data).unwrap();
    }
    out.into_inner()
}

#[test]
fn lzw_grey_and_rgb_pages_are_read() {
    use tiff::encoder::{Compression, colortype};
    let grey: Vec<u8> = (0..64 * 32).map(|i| (i % 64 * 4) as u8).collect();
    let file = encoded::<colortype::Gray8>(Compression::Lzw, &[(64, 32, grey.clone()), (64, 32, vec![200; 64 * 32])]);
    let mut doc = TiffDoc::open(file).unwrap();
    assert_eq!(doc.page_count(), 2);
    assert_eq!(doc.page_info(0).unwrap().compression, 5);
    assert_eq!(doc.page_info(0).unwrap().dpi, (150.0, 150.0));
    assert_eq!(doc.decode(0).unwrap().pixels, Pixels::Gray(grey));
    assert_eq!(doc.decode(1).unwrap().pixels, Pixels::Gray(vec![200; 64 * 32]));

    let rgb: Vec<u8> = (0..16 * 8).flat_map(|i| [255, (i * 2) as u8, 0]).collect();
    for compression in [Compression::Lzw, Compression::Deflate(Default::default()), Compression::Packbits, Compression::Uncompressed] {
        let mut doc = TiffDoc::open(encoded::<colortype::RGB8>(compression, &[(16, 8, rgb.clone())])).unwrap();
        assert_eq!(doc.decode(0).unwrap().pixels, Pixels::Rgb(rgb.clone()));
        let r = doc.render(0, 16, 0).unwrap();
        assert_eq!(pixel(&r, 3, 0), [255, 6, 0, 255]);
    }
}

#[test]
fn palette_and_four_bit_pages_are_read() {
    // Two colours: index 0 red, 1 blue; one byte a pixel.
    let mut map = vec![0u32; 256 * 3];
    map[0] = 0xFFFF;
    map[512 + 1] = 0xFFFF;
    let mut spec = Spec::new(4, 1, 1, 3, vec![0, 1, 1, 0]);
    spec.bits = vec![8];
    spec.extra.push((320, 3, map));
    let mut doc = TiffDoc::open(build(&[spec])).unwrap();
    assert_eq!(doc.decode(0).unwrap().pixels, Pixels::Rgb(vec![255, 0, 0, 0, 0, 255, 0, 0, 255, 255, 0, 0]));
    // A palette page without a colour map is refused, not drawn as noise.
    let mut spec = Spec::new(4, 1, 1, 3, vec![0, 1, 1, 0]);
    spec.bits = vec![8];
    let mut doc = TiffDoc::open(build(&[spec])).unwrap();
    assert!(matches!(doc.decode(0), Err(ImageError::Page { page: 1, .. })));

    let mut spec = Spec::new(4, 1, 1, 1, vec![0x0F, 0x80]);
    spec.bits = vec![4];
    let mut doc = TiffDoc::open(build(&[spec])).unwrap();
    assert_eq!(doc.decode(0).unwrap().pixels, Pixels::Gray(vec![0, 255, 136, 0]));
}

#[test]
fn huge_pages_are_refused_before_decoding() {
    // Bilevel, 3.6 gigapixels (450 MB even at one bit a pixel).
    let mut doc = TiffDoc::open(build(&[Spec::new(60_000, 60_000, 1, 0, vec![0; 16])])).unwrap();
    // Grey, 3.6 GB.
    let mut spec = Spec::new(60_000, 60_000, 1, 1, vec![0; 16]);
    spec.bits = vec![8];
    let mut grey = TiffDoc::open(build(&[spec])).unwrap();
    assert_eq!(grey.render(0, 100, 0), Err(ImageError::TooLarge { page: 1, width: 60_000, height: 60_000 }));
    assert!(doc.render(0, 100, 0).is_err());
    // Asking for an enormous picture gives one within the limit.
    let rows = scan(64, 64);
    let mut doc = TiffDoc::open(build(&[Spec::new(64, 64, tags::CCITT_G4, 0, g4(&rows))])).unwrap();
    let r = doc.render(0, u32::MAX, 0).unwrap();
    assert!(u64::from(r.width) * u64::from(r.height) <= MAX_RENDER_PIXELS);
}

#[test]
fn not_a_tiff_and_no_pages_are_told_apart() {
    assert_eq!(TiffDoc::open(b"%PDF-1.4".to_vec()).err(), Some(ImageError::NotTiff));
    assert_eq!(TiffDoc::open(b"II*\0\0\0\0\0".to_vec()).err(), Some(ImageError::NoPages));
    assert_eq!(TiffDoc::open(Vec::new()).err(), Some(ImageError::NotTiff));
}

#[test]
fn a_page_becomes_a_png_and_a_pdf_page_picture() {
    let rows = scan(80, 40);
    let mut spec = Spec::new(80, 40, tags::CCITT_G4, 0, g4(&rows));
    spec.dpi = Some((200, 200));
    let mut doc = TiffDoc::open(build(&[spec])).unwrap();
    let png = doc.page_png(0, 0).unwrap();
    let dec = png::Decoder::new(Cursor::new(&png));
    let reader = dec.read_info().unwrap();
    let info = reader.info();
    assert_eq!((info.width, info.height, info.bit_depth), (80, 40, png::BitDepth::One));
    assert_eq!(info.pixel_dims.map(|d| d.xppu), Some(7874));
    // Turned: the PNG is 40×80.
    let png = doc.page_png(0, 1).unwrap();
    let reader = png::Decoder::new(Cursor::new(&png)).read_info().unwrap();
    assert_eq!((reader.info().width, reader.info().height), (40, 80));
    let (name, bytes) = doc.page_for_pdf(0).unwrap();
    assert!(name.ends_with(".png") && bytes.starts_with(b"\x89PNG"));
}

#[test]
fn rotation_moves_pixels_where_expected() {
    // 3×2 grey: row 0 = 0,1,2 ; row 1 = 3,4,5.
    let img = PageImage { width: 3, height: 2, pixels: Pixels::Gray(vec![0, 1, 2, 3, 4, 5]) };
    assert_eq!(rotate(&img, 1).unwrap().pixels, Pixels::Gray(vec![3, 0, 4, 1, 5, 2]));
    assert_eq!(rotate(&img, 2).unwrap().pixels, Pixels::Gray(vec![5, 4, 3, 2, 1, 0]));
    assert_eq!(rotate(&img, 3).unwrap().pixels, Pixels::Gray(vec![2, 5, 1, 4, 0, 3]));
    let bi = PageImage { width: 2, height: 1, pixels: Pixels::Bilevel(vec![0b1000_0000]) };
    assert_eq!(rotate(&bi, 1).unwrap().pixels, Pixels::Bilevel(vec![0b1000_0000, 0]));
}

#[test]
fn thumbnails_are_not_pages() {
    let rows = scan(32, 32);
    let mut thumb = Spec::new(32, 32, tags::CCITT_G4, 0, g4(&rows));
    thumb.extra.push((254, 4, vec![1]));
    let file = build(&[Spec::new(32, 32, tags::CCITT_G4, 0, g4(&rows)), thumb, Spec::new(32, 32, tags::CCITT_G4, 0, g4(&rows))]);
    let mut doc = TiffDoc::open(file).unwrap();
    assert_eq!(doc.page_count(), 2);
    assert!(doc.decode(1).is_ok(), "the third directory, the second page");
}
