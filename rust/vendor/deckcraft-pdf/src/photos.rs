//! The photos on a slide's raster, written as JPEG. A slide is put into the PDF as pixels, and
//! without loss those of a photo take about ten times the room: 66 slides with a photo each made a
//! PDF of 150 MB. Letters, lines and flat colours beside them stay as they are, without loss.
//!
//! A JPEG goes over the raster it was taken from and covers its box whole, what lies on the photo
//! included. Nothing shows through it, so there is no seam: with the photos under holes in the
//! raster, viewers mixed the holes' empty pixels into the edges, a dark line around each.

/// Side of the blocks a raster is looked at in, pixels: the unit of a JPEG with halved colour detail.
const SIDE: usize = 16;

/// A pixel is restless when it is neither the colour of the one on its left nor of the one above it.
/// Half of a photo's are, and more: the grain of the picture. Of letters it is their soft edges, a
/// third at most, and of a gradient that runs along the slide none. (Of blocks of photos 26 to 95 in
/// 100 are half restless, of grey ones 13 to 85, of letters of 8 points 1 in 1000.) A block with fewer
/// than this is flat: a ground, a frame.
const FEW: usize = 8;

/// Of fewer colours than this it is a pattern, however restless.
const SHADES: usize = 8;

/// Where no pixel is further than this from those beside it, a block is smooth: the sky of a photo.
const NEAR: u8 = 24;

/// Blocks of texture that make a JPEG worth it (a stamp of 2 cm at 200 dpi).
const WORTH: usize = 80;

/// About the quality phones save their photos at, and enough for the letters on one.
const QUALITY: u8 = 90;

/// Pixels along the edges of a photo's box that stay as they were under it: a viewer places the
/// JPEG to a pixel of the screen, and what is under it can show for a line.
const RIM: usize = 3;

/// A photo taken out of a raster, and where on it it goes (left, top, width and height, pixels).
pub(crate) struct Photo {
    pub(crate) jpeg: Vec<u8>,
    pub(crate) at: [usize; 4],
}

/// Premultiplied RGBA.
type Pixel = [u8; 4];

/// Takes the photos out of `raster` (premultiplied RGBA, `w` × `h`), which is drawn over `under`
/// (opaque; `None` when it is opaque itself). They are to be drawn over it. Under them, but for a
/// rim, it is left flat, each block its mean colour, or empty: both take next to no room.
pub(crate) fn take(raster: &mut [u8], under: Option<&[u8]>, w: usize, h: usize) -> Vec<Photo> {
    if raster.len() != w * h * 4 || under.is_some_and(|u| u.len() != raster.len()) {
        return Vec::new();
    }
    let mut pixels = Vec::with_capacity(SIDE * SIDE);
    let across = w.div_ceil(SIDE);
    let kinds: Vec<Kind> = (0..across * h.div_ceil(SIDE))
        .map(|i| {
            let at = (i % across, i / across);
            block(raster, w, h, at, &mut pixels);
            kind(&pixels, SIDE.min(w - at.0 * SIDE))
        })
        .collect();
    let mut out = Vec::new();
    for [x0, y0, x1, y1] in boxes(&kinds, across) {
        let at = [x0 * SIDE, y0 * SIDE, (x1 * SIDE).min(w) - x0 * SIDE, (y1 * SIDE).min(h) - y0 * SIDE];
        let Some(jpeg) = jpeg(raster, under, w, at) else { continue };
        out.push(Photo { jpeg, at });
        for (bx, by) in (y0..y1).flat_map(|by| (x0..x1).map(move |bx| (bx, by))) {
            block(raster, w, h, (bx, by), &mut pixels);
            let drawn = pixels.iter().filter(|px| px[3] != 0).count().max(1);
            let mean: [u8; 3] = std::array::from_fn(|c| (pixels.iter().map(|px| usize::from(px[c])).sum::<usize>() / drawn) as u8);
            let within =
                |from: usize, edge: usize, long: usize| (from * SIDE).max(edge + RIM)..(from * SIDE + SIDE).min((edge + long).saturating_sub(RIM));
            let (xs, ys) = (within(bx, at[0], at[2]), within(by, at[1], at[3]));
            for y in ys {
                if let Some(run) = raster.get_mut((y * w + xs.start) * 4..(y * w + xs.end) * 4) {
                    run.as_chunks_mut::<4>().0.iter_mut().filter(|px| px[3] != 0).for_each(|px| *px = [mean[0], mean[1], mean[2], 255]);
                }
            }
        }
        clear_edges(raster, w, h, at);
    }
    out
}

/// Empties `raster` along those edges of the box `at` that have nothing drawn beside them. The colour
/// of an empty pixel is black, and a viewer that makes the page smaller mixes it into the last drawn
/// ones: a dark line, which would show at the edge of the photo that is drawn over them.
fn clear_edges(raster: &mut [u8], w: usize, h: usize, [x, y, long, high]: [usize; 4]) {
    let mut clear = |beside: Option<(usize, usize)>, from: (usize, usize), step: (usize, usize), most: usize| {
        let at = |(x, y): (usize, usize)| (y * w + x) * 4;
        if beside.is_some_and(|b| raster.get(at(b) + 3) == Some(&0)) {
            for i in 0..SIDE.min(most) {
                if let Some(px) = raster.get_mut(at((from.0 + step.0 * i, from.1 + step.1 * i))..).and_then(|r| r.first_chunk_mut::<4>()) {
                    *px = [0; 4];
                }
            }
        }
    };
    for x in x..x + long {
        clear(y.checked_sub(1).map(|y| (x, y)), (x, y), (0, 1), high);
        clear((y + high < h).then_some((x, y + high)), (x, (y + high).saturating_sub(SIDE).max(y)), (0, 1), high);
    }
    for y in y..y + high {
        clear(x.checked_sub(1).map(|x| (x, y)), (x, y), (1, 0), long);
        clear((x + long < w).then_some((x + long, y)), ((x + long).saturating_sub(SIDE).max(x), y), (1, 0), long);
    }
}

/// The boxes of the photos, in blocks (left, top, right, bottom): blocks of texture with the smooth
/// ones that hang together with them, when they are many enough.
fn boxes(kinds: &[Kind], across: usize) -> Vec<[usize; 4]> {
    let down = kinds.len() / across.max(1);
    let is = |x: usize, y: usize, of: &dyn Fn(Kind) -> bool| x < across && y < down && kinds.get(y * across + x).copied().is_some_and(of);
    let mut seen = vec![false; kinds.len()];
    let mut found: Vec<[usize; 4]> = Vec::new();
    for start in 0..kinds.len() {
        if seen[start] || kinds[start] != Kind::Texture {
            continue;
        }
        seen[start] = true;
        let (mut texture, mut open) = (0usize, vec![(start % across, start / across)]);
        let mut b = [start % across, start / across, start % across + 1, start / across + 1];
        while let Some((x, y)) = open.pop() {
            texture += usize::from(kinds[y * across + x] == Kind::Texture);
            b = [b[0].min(x), b[1].min(y), b[2].max(x + 1), b[3].max(y + 1)];
            for (nx, ny) in (y.saturating_sub(1)..=y + 1).flat_map(|ny| (x.saturating_sub(1)..=x + 1).map(move |nx| (nx, ny))) {
                if is(nx, ny, &|k| matches!(k, Kind::Texture | Kind::Smooth)) && !std::mem::replace(&mut seen[ny * across + nx], true) {
                    open.push((nx, ny));
                }
            }
        }
        if texture < WORTH {
            continue;
        }
        // The strip of the photo in the blocks its edges run through has too few colours to be told.
        let any = |k: Kind| !matches!(k, Kind::Empty | Kind::Flat);
        let ([x0, y0, x1, y1], mut b) = (b, b);
        b[0] -= usize::from(x0 > 0 && (y0..y1).any(|y| is(x0 - 1, y, &any)));
        b[1] -= usize::from(y0 > 0 && (x0..x1).any(|x| is(x, y0 - 1, &any)));
        b[2] += usize::from((y0..y1).any(|y| is(x1, y, &any)));
        b[3] += usize::from((x0..x1).any(|x| is(x, y1, &any)));
        found.push(b);
    }
    // Boxes that lie over each other become one.
    while let Some((i, j)) = (0..found.len())
        .flat_map(|i| (i + 1..found.len()).map(move |j| (i, j)))
        .find(|&(i, j)| found[i][0] < found[j][2] && found[j][0] < found[i][2] && found[i][1] < found[j][3] && found[j][1] < found[i][3])
    {
        let b = found.swap_remove(j);
        found[i] = [found[i][0].min(b[0]), found[i][1].min(b[1]), found[i][2].max(b[2]), found[i][3].max(b[3])];
    }
    found
}

/// What is seen in the box `at` of `raster` over `under`, as a JPEG.
fn jpeg(raster: &[u8], under: Option<&[u8]>, w: usize, at: [usize; 4]) -> Option<Vec<u8>> {
    let mut rgb = vec![0u8; at[2] * at[3] * 3];
    for (y, out) in (at[1]..).zip(rgb.chunks_exact_mut(at[2] * 3)) {
        let row = (y * w + at[0]) * 4..(y * w + at[0] + at[2]) * 4;
        let (top, below) = (raster.get(row.clone())?, under.unwrap_or(raster).get(row)?);
        for ((o, t), u) in out.as_chunks_mut::<3>().0.iter_mut().zip(top.as_chunks::<4>().0).zip(below.as_chunks::<4>().0) {
            *o = if t[3] == 255 { [t[0], t[1], t[2]] } else { over(*t, *u) };
        }
    }
    let mut out = Vec::new();
    let mut encoder = jpeg_encoder::Encoder::new(&mut out, QUALITY);
    let halved = !fine_colours(&rgb, at[2]);
    encoder.set_sampling_factor(if halved { jpeg_encoder::SamplingFactor::F_2_2 } else { jpeg_encoder::SamplingFactor::F_1_1 });
    // Not with tables made for it: the encoder then writes each colour in a scan of its own, and
    // zune-jpeg, which reads PDFs back in some programs, makes green stripes of that.
    encoder.encode(&rgb, u16::try_from(at[2]).ok()?, u16::try_from(at[3]).ok()?, jpeg_encoder::ColorType::Rgb).ok()?;
    Some(out)
}

/// Whether much of `rgb`, `w` pixels wide, has colours that change from one pixel to the next, as a
/// pattern of thin red lines does. A JPEG with halved colour detail would mix them; a photo has few.
fn fine_colours(rgb: &[u8], w: usize) -> bool {
    let hue = |px: &[u8; 3]| [i16::from(px[0]) - i16::from(px[1]), i16::from(px[2]) - i16::from(px[1])];
    let (mut fine, mut all) = (0usize, 0usize);
    for rows in rgb.chunks_exact(w * 6) {
        let (above, below) = rows.split_at(w * 3);
        for (a, b) in above.as_chunks::<3>().0.chunks_exact(2).zip(below.as_chunks::<3>().0.chunks_exact(2)) {
            let four = [hue(&a[0]), hue(&a[1]), hue(&b[0]), hue(&b[1])];
            all += 1;
            fine += usize::from((0..2).any(|c| {
                let (low, high) = four.iter().fold((i16::MAX, i16::MIN), |(low, high), h| (low.min(h[c]), high.max(h[c])));
                high - low > 64
            }));
        }
    }
    // Photos have up to 17 in 1000, thin coloured lines on one 30, a pattern half.
    fine * 50 > all
}

/// The colour of `top` over opaque `under`.
fn over(top: Pixel, under: Pixel) -> [u8; 3] {
    let k = 255 - u32::from(top[3]);
    std::array::from_fn(|c| (u32::from(top[c]) + (u32::from(under[c]) * k + 127) / 255).min(255) as u8)
}

/// The pixels of block (`bx`, `by`), row by row.
fn block(raster: &[u8], w: usize, h: usize, (bx, by): (usize, usize), out: &mut Vec<Pixel>) {
    out.clear();
    for y in by * SIDE..(by * SIDE + SIDE).min(h) {
        let run = (y * w + bx * SIDE) * 4..(y * w + (bx * SIDE + SIDE).min(w)) * 4;
        out.extend_from_slice(raster.get(run).unwrap_or_default().as_chunks::<4>().0);
    }
}

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
enum Kind {
    /// Nothing drawn.
    Empty,
    /// A ground, a frame, a gradient along the slide.
    Flat,
    /// Letters, or a strip of a photo.
    Plain,
    /// The sky of a photo, or a slanting gradient.
    Smooth,
    /// The rest of a photo.
    Texture,
}

/// What a block, `width` pixels wide, is part of. What shows through its empty pixels does not count:
/// letters over a photo in the background are letters.
fn kind(pixels: &[Pixel], width: usize) -> Kind {
    if pixels.iter().all(|px| px[3] == 0) {
        return Kind::Empty;
    }
    // Every pixel with the one on its left and the one above it.
    let rows = || pixels.chunks_exact(width.max(1));
    let beside = || rows().zip(rows().skip(1)).flat_map(|(above, row)| row.iter().skip(1).zip(row).zip(above.iter().skip(1)));
    let restless = beside().filter(|((px, left), up)| px != left && px != up).count();
    let near = |a: &Pixel, b: &Pixel| a.iter().zip(b).all(|(a, b)| a.abs_diff(*b) <= NEAR);
    if restless < FEW {
        Kind::Flat
    } else if restless * 2 >= beside().count() && many_colours(pixels) {
        Kind::Texture
    } else if beside().all(|((px, left), up)| near(px, left) && near(px, up)) {
        Kind::Smooth
    } else {
        Kind::Plain
    }
}

/// Whether `pixels` have [`SHADES`] colours or more.
fn many_colours(pixels: &[Pixel]) -> bool {
    let mut seen = [[0u8; 4]; SHADES];
    let mut count = 0;
    for px in pixels {
        if !seen.iter().take(count).any(|s| s == px) {
            let Some(place) = seen.get_mut(count) else { return true };
            *place = *px;
            count += 1;
        }
    }
    count == SHADES
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A raster of 640 × 480: a "photo" (noise on a sweep of colours) at (100, 100) to (420, 340),
    /// black letters-like strokes below it, nothing elsewhere.
    fn raster() -> Vec<u8> {
        let mut out = vec![0u8; 640 * 480 * 4];
        let mut noise = 7u32;
        for y in 0..480usize {
            for x in 0..640usize {
                noise = noise.wrapping_mul(1_103_515_245).wrapping_add(12_345);
                let n = (noise >> 16) as u8 % 24;
                let px = if (100..420).contains(&x) && (100..340).contains(&y) {
                    [(x / 2) as u8 + n, (y / 2) as u8 + n, 90 + n, 255]
                } else if (380..400).contains(&y) && x % 9 < 2 {
                    [0, 0, 0, 255]
                } else {
                    continue;
                };
                out[(y * 640 + x) * 4..][..4].copy_from_slice(&px);
            }
        }
        out
    }

    #[test]
    fn a_photo_leaves_the_raster_and_letters_stay() {
        let mut top = raster();
        let before = top.clone();
        let white = vec![255u8; top.len()];
        let photos = take(&mut top, Some(&white), 640, 480);
        // Whole blocks, those its edges run through included; the strokes 40 pixels below are not.
        let [Photo { jpeg, at }] = &photos[..] else { panic!("{} photos", photos.len()) };
        assert_eq!(*at, [96, 96, 336, 256]);
        assert!(jpeg.starts_with(&[0xFF, 0xD8]) && jpeg.len() < 336 * 256 * 3 / 4, "{} bytes", jpeg.len());
        assert_eq!(jpeg.windows(2).filter(|w| *w == [0xFF, 0xDA]).count(), 1, "one scan");
        for (i, (now, was)) in top.as_chunks::<4>().0.iter().zip(before.as_chunks::<4>().0).enumerate() {
            let (x, y) = (i % 640, i / 640);
            if (112..416).contains(&x) && (112..336).contains(&y) {
                assert_eq!(*now, top.as_chunks::<4>().0[y / 16 * 16 * 640 + x / 16 * 16], "flat in its block: {x} {y}");
                assert_eq!(now[3], 255);
            } else if (96..432).contains(&x) && (96..352).contains(&y) {
                assert_eq!(*now, [0; 4], "empty along edges with nothing beside them: {x} {y}");
            } else {
                assert_eq!(now, was, "{x} {y}");
            }
        }
    }

    #[test]
    fn what_goes_on_beside_a_photo_goes_on_under_its_edge() {
        // The same photo on a panel that reaches from its left to the right of it, not above it.
        let mut top = raster();
        for (i, px) in top.as_chunks_mut::<4>().0.iter_mut().enumerate() {
            if (100..340).contains(&(i / 640)) && px[3] == 0 {
                *px = [10, 20, 200, 255];
            }
        }
        let before = top.clone();
        let photos = take(&mut top, Some(&vec![255u8; before.len()]), 640, 480);
        let [Photo { at, .. }] = &photos[..] else { panic!("{} photos", photos.len()) };
        assert_eq!(*at, [96, 96, 336, 256]);
        let px = |r: &[u8], x: usize, y: usize| -> [u8; 4] { r[(y * 640 + x) * 4..][..4].try_into().unwrap() };
        for y in 112..336 {
            assert_eq!([px(&top, 97, y), px(&top, 430, y)], [px(&before, 97, y), px(&before, 430, y)], "{y}");
        }
        for x in 96..432 {
            assert_eq!([px(&top, x, 101), px(&top, x, 338)], [[0; 4]; 2], "{x}");
        }
    }

    #[test]
    fn letters_over_a_photo_of_the_background_stay_letters() {
        let mut top = vec![0u8; 640 * 480 * 4];
        for (i, px) in top.as_chunks_mut::<4>().0.iter_mut().enumerate() {
            let ink = [0, 0, 60, 160, 255, 255, 160, 60][(i % 640 + i / 640 / 5) % 8];
            *px = [ink, ink, ink, ink];
        }
        let photo: Vec<u8> = raster()
            .as_chunks::<4>()
            .0
            .iter()
            .cycle()
            .skip(200 * 640 + 200)
            .step_by(3)
            .take(640 * 480)
            .flat_map(|p| [p[0], p[1], p[2], 255])
            .collect();
        let before = top.clone();
        assert!(take(&mut top, Some(&photo), 640, 480).is_empty());
        assert_eq!(top, before);
    }

    #[test]
    fn a_raster_without_photos_is_left_alone() {
        let mut top = raster();
        for (i, px) in top.as_chunks_mut::<4>().0.iter_mut().enumerate() {
            if (100..340).contains(&(i / 640)) {
                *px = [0; 4];
            }
        }
        let before = top.clone();
        assert!(take(&mut top, Some(&vec![255u8; before.len()]), 640, 480).is_empty());
        assert_eq!(top, before);
        // The lowest raster, all of one colour.
        assert!(take(&mut vec![200u8; 640 * 480 * 4], None, 640, 480).is_empty());
        // As thin as can be, and of another size than it says.
        for (w, h) in [(1, 4000), (2, 4000), (3, 4000), (4000, 2), (17, 2000)] {
            let mut thin: Vec<u8> = raster().into_iter().cycle().skip(100 * 640 * 4 + 400).take(w * h * 4).collect();
            take(&mut thin, None, w, h);
        }
        assert!(take(&mut before.clone(), None, 640, 481).is_empty());
        assert!(take(&mut Vec::new(), None, 0, 0).is_empty());
    }

    #[test]
    fn thin_coloured_lines_keep_their_colours() {
        let of = |f: &dyn Fn(usize, usize) -> [u8; 3]| fine_colours(&(0..64 * 64).flat_map(|i| f(i % 64, i / 64)).collect::<Vec<_>>(), 64);
        assert!(of(&|x, y| if (x + y) % 5 < 2 { [200, 30, 30] } else { [255, 250, 220] }));
        // Black ones have none to lose; a photo's change slowly.
        assert!(!of(&|x, y| if (x + y) % 5 < 2 { [20; 3] } else { [255; 3] }));
        assert!(!of(&|x, y| [90 + (x * 2 + y * 7 % 5) as u8, 120 + (y * 7 % 5) as u8, 60 + y as u8]));
    }

    #[test]
    fn photos_apart_stay_apart_and_those_over_each_other_become_one() {
        let grid = |photos: &[[usize; 4]]| {
            let mut kinds = vec![Kind::Empty; 60 * 40];
            for [x0, y0, x1, y1] in photos {
                for y in *y0..*y1 {
                    kinds[y * 60 + x0..y * 60 + x1].fill(Kind::Texture);
                }
            }
            kinds
        };
        assert_eq!(boxes(&grid(&[[2, 2, 14, 12], [30, 2, 44, 12]]), 60), [[2, 2, 14, 12], [30, 2, 44, 12]]);
        // An L and a photo in its corner: their boxes lie over each other.
        assert_eq!(boxes(&grid(&[[2, 2, 6, 30], [2, 26, 40, 30], [20, 2, 34, 12]]), 60), [[2, 2, 40, 30]]);
        // Too little of it.
        assert!(boxes(&grid(&[[2, 2, 9, 9]]), 60).is_empty());
        // The sky above it (smooth), and what lies on the photo.
        let mut kinds = grid(&[[10, 10, 30, 30]]);
        kinds[8 * 60 + 10..8 * 60 + 30].fill(Kind::Smooth);
        kinds[9 * 60 + 10..9 * 60 + 30].fill(Kind::Smooth);
        kinds[20 * 60 + 15..20 * 60 + 20].fill(Kind::Plain);
        assert_eq!(boxes(&kinds, 60), [[10, 8, 30, 30]]);
        // Letters right beside it: the block they share with its edge goes with it.
        kinds[20 * 60 + 30] = Kind::Plain;
        kinds[20 * 60 + 31] = Kind::Plain;
        assert_eq!(boxes(&kinds, 60), [[10, 8, 31, 30]]);
    }

    #[test]
    fn blocks_are_told_apart() {
        let of = |f: &dyn Fn(usize, usize) -> Pixel| kind(&(0..256).map(|i| f(i % 16, i / 16)).collect::<Vec<_>>(), 16);
        assert_eq!(of(&|_, _| [0; 4]), Kind::Empty);
        assert_eq!(of(&|_, _| [250, 250, 250, 255]), Kind::Flat, "one colour");
        assert_eq!(of(&|x, y| if x == 3 || y == 5 { [0, 0, 0, 255] } else { [0; 4] }), Kind::Flat, "lines");
        assert_eq!(of(&|x, _| [40 + x as u8 * 9, 90, 200, 255]), Kind::Flat, "a gradient along the slide");
        assert_eq!(of(&|x, y| if (x + y) % 2 == 0 { [200, 0, 0, 255] } else { [255; 4] }), Kind::Plain, "a pattern");
        // Leaning strokes with soft edges, black and see-through.
        let stroke = |x: usize, y: usize| [0, 0, 0, 0, 0, 90, 255, 255, 255, 160][(x + y / 2) % 10];
        assert_eq!(of(&|x, y| [0, 0, 0, stroke(x, y)]), Kind::Plain, "letters");
        assert_eq!(of(&|x, y| [(x / 3 * 9 + y / 2 * 5) as u8, 90, 200, 255]), Kind::Smooth, "a sky");
        assert_eq!(of(&|x, y| [(x * 37 + y * 91) as u8, (x * 53) as u8, (y * 71) as u8, 255]), Kind::Texture);
        let grey = |x: usize, y: usize| 100 + ((x * x * 7 + y * 13 + x * y) % 23) as u8;
        assert_eq!(of(&|x, y| [grey(x, y), grey(x, y), grey(x, y), 255]), Kind::Texture, "a grey photo");
    }
}
