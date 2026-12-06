//! Damaged and hostile TIFFs: opening, drawing and converting each must return (an error is
//! fine) without a panic, within time and memory limits (see `mo-fuzz`).

use mo_fuzz::{iterations, mutate, run};

use super::tests::{Spec, build, g4, scan};
use super::*;

const TIFF_TOKENS: &[&[u8]] = &[
    b"II*\0",
    b"MM\0*",
    b"II+\0\x08\0\0\0",
    b"\0\0\0\0",
    b"\xff\xff\xff\xff",
    b"\x01\x01\x04\0\x01\0\0\0",
    b"\x00\x01\x04\0\x01\0\0\0",
    b"\x03\x01\x03\0\x01\0\0\0\x03\0",
    b"\x03\x01\x03\0\x01\0\0\0\x07\0",
    b"\x06\x01\x03\0\x01\0\0\0\x03\0",
    b"\x11\x01\x04\0\xff\xff\0\0",
    b"\x40\x01\x03\0\0\x03\0\0",
    b"\x00\x00\x00\x00\x00\x00\x00\x00\x00\x00\x00\x01",
];

fn seeds() -> Vec<Vec<u8>> {
    use tiff::encoder::{Compression, TiffEncoder, colortype};
    let rows = scan(96, 64);
    let mut fax = Spec::new(96, 64, tags::CCITT_G4, 0, g4(&rows));
    fax.dpi = Some((204, 98));
    let eol = "000000000001";
    let g3: Vec<u8> = format!("{eol}1011011{eol}10011{eol}")
        .as_bytes()
        .chunks(8)
        .map(|c| c.iter().enumerate().fold(0u8, |a, (i, &b)| a | (u8::from(b == b'1') << (7 - i))))
        .collect();
    let mut map = vec![0u32; 16 * 3];
    map[3] = 0xFFFF;
    let mut palette = Spec::new(8, 2, 1, 3, vec![0x01, 0x23, 0x45, 0x67, 0x89, 0xAB, 0xCD, 0xEF]);
    palette.bits = vec![4];
    palette.extra.push((320, 3, map));
    let mut lzw = std::io::Cursor::new(Vec::new());
    {
        let mut enc = TiffEncoder::new(&mut lzw).unwrap().with_compression(Compression::Lzw);
        enc.write_image::<colortype::RGB8>(8, 8, &[90; 8 * 8 * 3]).unwrap();
        enc.write_image::<colortype::Gray8>(8, 8, &[30; 64]).unwrap();
    }
    vec![build(&[fax, Spec::new(8, 2, tags::CCITT_G3, 0, g3), palette]), lzw.into_inner()]
}

#[test]
fn damaged_tiffs_are_refused_or_read() {
    let seeds = seeds();
    run(
        "tiff",
        iterations(400),
        move |rng, _| {
            let i = rng.below(seeds.len());
            mutate(rng, &seeds[i], TIFF_TOKENS)
        },
        |b| {
            let Ok(mut doc) = TiffDoc::open(b.to_vec()) else { return };
            for page in 0..doc.page_count().min(4) {
                let _ = doc.page_info(page).map(PageInfo::size_pt);
                let _ = doc.render(page, 64, (page % 4) as u8);
                let _ = doc.page_png(page, 1);
                let _ = doc.page_for_pdf(page);
            }
        },
    );
}
