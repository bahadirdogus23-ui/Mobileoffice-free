//! The pictures the renderer keeps for drawing a slide again. One test in a process of its own: they
//! are shared by every presentation open in it.

use deckcraft_render::kept_pictures;
use mo_deck::DeckDoc;

/// The photos' width and height.
const SIDE: u32 = 800;

fn crc32(data: &[u8]) -> u32 {
    !data.iter().fold(u32::MAX, |c, b| (0..8).fold(c ^ *b as u32, |c, _| if c & 1 == 1 { (c >> 1) ^ 0xEDB8_8320 } else { c >> 1 }))
}

/// A photo of `side` pixels each way, as an uncompressed PNG: a sweep of colours with a dark square in it.
fn photo(side: u32, tint: u8) -> Vec<u8> {
    let mut rows = Vec::new();
    for y in 0..side {
        rows.push(0);
        for x in 0..side {
            let square = (side / 4..side / 2).contains(&x) && (side / 4..side / 2).contains(&y);
            rows.extend_from_slice(&if square { [20, 20, 20] } else { [(x * 255 / side) as u8, (y * 255 / side) as u8, tint] });
        }
    }
    let mut packed = vec![0x78, 0x01];
    let blocks = rows.chunks(65_535).count();
    for (i, block) in rows.chunks(65_535).enumerate() {
        packed.push((i + 1 == blocks) as u8);
        packed.extend_from_slice(&(block.len() as u16).to_le_bytes());
        packed.extend_from_slice(&(!(block.len() as u16)).to_le_bytes());
        packed.extend_from_slice(block);
    }
    let (a, b) = rows.iter().fold((1u32, 0u32), |(a, b), v| {
        let a = (a + *v as u32) % 65_521;
        (a, (a + b) % 65_521)
    });
    packed.extend_from_slice(&(b << 16 | a).to_be_bytes());
    let header = [side.to_be_bytes().as_slice(), &side.to_be_bytes(), &[8, 2, 0, 0, 0]].concat();
    let mut png = b"\x89PNG\r\n\x1a\n".to_vec();
    for (kind, data) in [(b"IHDR", header), (b"IDAT", packed), (b"IEND", Vec::new())] {
        let chunk = [kind.as_slice(), &data].concat();
        png.extend_from_slice(&(data.len() as u32).to_be_bytes());
        png.extend_from_slice(&chunk);
        png.extend_from_slice(&crc32(&chunk).to_be_bytes());
    }
    png
}

fn deck(photos: &[Vec<u8>]) -> DeckDoc {
    let mut doc = DeckDoc::blank().unwrap();
    for (i, p) in photos.iter().enumerate() {
        if i > 0 {
            doc.new_slide(i as u32 - 1).unwrap();
        }
        doc.add_picture(i as u32, p.clone(), SIDE, SIDE).unwrap();
    }
    doc
}

#[test]
fn kept_pictures_are_bounded_reused_and_let_go_of() {
    let photos: Vec<_> = (0..3).map(|i| photo(SIDE, i * 80)).collect();
    assert_eq!(kept_pictures(), (0, 0));
    let doc = deck(&photos);

    // A thumbnail made from the slide drawn before it looks as one made from the photo itself.
    let thumb = 0.2;
    let fresh = doc.render_slide(0, thumb).unwrap();
    drop(doc);
    assert_eq!(kept_pictures(), (0, 0), "closing the last presentation lets go of its pictures");
    let doc = deck(&photos);
    doc.render_slide(0, 1.0).unwrap();
    let (count, large) = kept_pictures();
    assert_eq!(count, 1);
    let reused = doc.render_slide(0, thumb).unwrap();
    assert!(kept_pictures().1 < large + large / 2, "the small one is small");
    assert_eq!((fresh.width, fresh.height), (reused.width, reused.height));
    let far = fresh.pixels.iter().zip(&reused.pixels).map(|(a, b)| a.abs_diff(*b)).max().unwrap();
    let mean = fresh.pixels.iter().zip(&reused.pixels).map(|(a, b)| a.abs_diff(*b) as u64).sum::<u64>() as f64 / fresh.pixels.len() as f64;
    assert!(mean < 1.0 && far < 64, "mean difference {mean}, largest {far}");

    // Bounded: those drawn longest ago go, the one on screen stays.
    mo_deck::keep_pictures(large * 2);
    for slide in 0..3 {
        doc.render_slide(slide, 1.0).unwrap();
        assert!(kept_pictures().1 <= large * 2, "{:?}", kept_pictures());
    }
    mo_deck::keep_pictures(0);
    assert_eq!(kept_pictures().0, 1);

    // Another presentation still open keeps them.
    let other = deck(&photos[..1]);
    drop(doc);
    assert_eq!(kept_pictures().0, 1);
    drop(other);
    assert_eq!(kept_pictures(), (0, 0));
}
