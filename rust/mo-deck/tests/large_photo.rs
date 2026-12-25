//! Photos of a phone's largest sizes on a slide are drawn, and never held whole. In a process of
//! its own: its memory is what is measured.

use mo_deck::DeckDoc;
use mo_fuzz::{memory, photo};

#[test]
fn a_photo_of_200_megapixels_is_drawn_without_being_held_whole() {
    // (Another decoder reads the small one.)
    for (w, h) in [(800, 600), (8160, 6120), (16320, 12240)] {
        let mut doc = DeckDoc::blank().unwrap();
        doc.add_picture(0, photo(w, h), w.into(), h.into()).unwrap();
        let o = doc.objects(0).unwrap().pop().unwrap();
        let (before, _) = memory();
        let r = doc.render_slide(0, 1.0).unwrap();
        let (_, most) = memory();
        let shade = |x: f32, y: f32| {
            // Drawn a pixel for each point.
            let at = (o.y + o.h * y) as usize * r.width as usize + (o.x + o.w * x) as usize;
            r.pixels[at * 4]
        };
        for y in [0.05, 0.5, 0.95] {
            assert!(shade(0.05, y) > 240 && shade(0.45, y) > 240, "{w} × {h}: light on the left ({}, {})", shade(0.05, y), shade(0.45, y));
            assert!(shade(0.55, y) < 16 && shade(0.95, y) < 16, "{w} × {h}: dark on the right ({}, {})", shade(0.55, y), shade(0.95, y));
        }
        // Whole, it is 800 MB.
        assert!(most < before + 200, "{w} × {h}: {before} MB, then {most} MB");
    }

    // One that claims to be as large as a JPEG can be does not take the memory for it.
    let mut claims = photo(800, 600);
    let at = claims.windows(2).position(|w| w == [0xFF, 0xC0]).unwrap() + 5;
    claims[at..at + 4].fill(0xFF);
    let mut doc = DeckDoc::blank().unwrap();
    doc.add_picture(0, claims, 400, 300).unwrap();
    let (_, before) = memory();
    for scale in [0.5, 1.0, 16.0] {
        doc.render_tile(0, scale, 0.0, 0.0, 100, 100).unwrap();
    }
    let (_, most) = memory();
    assert!(most < before + 50, "{before} MB, then {most} MB");
}
