//! Black-out marks on scanned pages as scanners, phones and copiers store them: every way a page
//! picture is commonly drawn and coded. Each case is drawn before and after the marks are applied
//! (by PdfCraft's renderer, independently of the code under test), with the marks' black box left
//! out so the picture itself shows: inside the mark the picture must be black, outside it the
//! page must look as before, and other pages must not change at all.

#![allow(clippy::too_many_arguments, clippy::type_complexity)]

use std::sync::Arc;

use pdfcraft_cos::{Dict, Document, ObjRef, Object, PdfString, SaveOptions, Stream};
use pdfcraft_render::{PageRenderer, RenderRequest, RequestKind};

use crate::{PdfDoc, PdfError};

const PW: f64 = 595.0;
const PH: f64 = 842.0;
/// Device pixels per point the checks draw at.
const SCALE: f32 = 0.5;

/// A grey scan: a light, slightly uneven paper with dark lines of "text".
fn paper(w: usize, h: usize) -> Vec<u8> {
    let mut px = Vec::with_capacity(w * h);
    for y in 0..h {
        for x in 0..w {
            let line = (y * 40 / h) % 2 == 1 && x > w / 12 && x < w - w / 12 && (x * 30 / w) % 4 != 3;
            px.push(if line { 35 } else { 215 + ((x + y) * 25 / (w + h)) as u8 });
        }
    }
    px
}

/// The same scan in colour: bluish paper, dark brown text.
fn paper_rgb(w: usize, h: usize) -> Vec<u8> {
    paper(w, h).into_iter().flat_map(|g| if g < 100 { [60, 40, 30] } else { [g - 20, g - 5, g] }).collect()
}

/// The same scan in CMYK (values as ink: 0 none, 255 full).
fn paper_cmyk(w: usize, h: usize) -> Vec<u8> {
    paper(w, h).into_iter().flat_map(|g| if g < 100 { [40, 60, 70, 220] } else { [20, 5, 0, 255 - g] }).collect()
}

fn jpeg(px: &[u8], w: usize, h: usize, ct: jpeg_encoder::ColorType, progressive: bool) -> Vec<u8> {
    let mut out = Vec::new();
    let mut enc = jpeg_encoder::Encoder::new(&mut out, 90);
    enc.set_progressive(progressive);
    enc.encode(px, w as u16, h as u16, ct).unwrap();
    out
}

fn image(doc: &mut Document, w: usize, h: usize, cs: Object, bpc: i64, filter: Option<&str>, raw: Vec<u8>, extra: &[(&str, Object)]) -> ObjRef {
    let mut d = Dict::new();
    d.set(b"Type".to_vec(), Object::name("XObject"));
    d.set(b"Subtype".to_vec(), Object::name("Image"));
    d.set(b"Width".to_vec(), Object::Int(w as i64));
    d.set(b"Height".to_vec(), Object::Int(h as i64));
    if !matches!(cs, Object::Null) {
        d.set(b"ColorSpace".to_vec(), cs);
    }
    d.set(b"BitsPerComponent".to_vec(), Object::Int(bpc));
    if let Some(f) = filter {
        d.set(b"Filter".to_vec(), Object::name(f));
    }
    for (k, v) in extra {
        d.set(k.as_bytes().to_vec(), v.clone());
    }
    let s = if filter.is_none() { Stream::flate(d, &raw) } else { Stream::from_raw(d, raw) };
    doc.add(Object::Stream(s))
}

fn nums(v: &[f64]) -> Object {
    Object::Array(v.iter().map(|x| Object::Real(*x)).collect())
}

fn xobjects(list: &[(&str, ObjRef)]) -> Dict {
    let mut xo = Dict::new();
    for (name, r) in list {
        xo.set(name.as_bytes().to_vec(), Object::Ref(*r));
    }
    let mut res = Dict::new();
    res.set(b"XObject".to_vec(), Object::Dict(xo));
    res
}

/// Page `i` draws `content` with `list` as its XObjects; `more` sets anything else.
fn page(doc: &mut Document, i: usize, content: &str, list: &[(&str, ObjRef)], more: impl FnOnce(&mut Dict)) {
    let p = pdfcraft_annot::page_refs(doc).unwrap()[i];
    let c = doc.add(Object::Stream(Stream::flate(Dict::new(), content.as_bytes())));
    let res = xobjects(list);
    doc.update_dict(p, |d| {
        d.set(b"Resources".to_vec(), Object::Dict(res));
        d.set(b"Contents".to_vec(), Object::Ref(c));
        more(d);
    })
    .unwrap();
}

fn saved(doc: &Document) -> Vec<u8> {
    pdfcraft_cos::write_full(doc, &SaveOptions::default()).unwrap()
}

/// A whole-page picture drawn straight on each of `n` pages.
fn full_page(n: usize, make: impl Fn(&mut Document) -> ObjRef) -> Vec<u8> {
    let mut doc = pdfcraft_create::blank(PW, PH, n).unwrap();
    for i in 0..n {
        let im = make(&mut doc);
        page(&mut doc, i, "q 595 0 0 842 0 0 cm /Im0 Do Q\n", &[("Im0", im)], |_| {});
    }
    saved(&doc)
}

struct Raster {
    w: usize,
    h: usize,
    /// Grey levels, composited on white.
    px: Vec<u8>,
}

fn render(bytes: &[u8], page: usize) -> Raster {
    let mut r = PageRenderer::new(Arc::new(bytes.to_vec()), Default::default());
    let out = r.render(RenderRequest { page, kind: RequestKind::Pixels, tile: None, scale: SCALE, tag: 0, preview: false });
    assert!(out.error.is_none(), "page {page} not drawn: {:?}", out.error);
    let px = out
        .rgba
        .as_chunks::<4>()
        .0
        .iter()
        .map(|p| {
            let white = 255 - u32::from(p[3]);
            let c = |v: u8| u32::from(v) + white;
            ((c(p[0]) * 3 + c(p[1]) * 6 + c(p[2])) / 10).min(255) as u8
        })
        .collect();
    Raster { w: out.width as usize, h: out.height as usize, px }
}

/// The marks of `doc` without their black box, so the checks see the picture under them.
fn without_boxes(doc: &mut PdfDoc) {
    let pages = pdfcraft_annot::page_refs(&doc.doc).unwrap();
    for p in pages {
        let Some(Object::Array(list)) = doc.doc.get(p).as_dict().and_then(|d| d.get(b"Annots").cloned()) else { continue };
        for a in list.iter().filter_map(Object::as_ref) {
            if doc.doc.get(a).as_dict().is_some_and(|d| d.name(b"Subtype") == Some(b"Redact".as_slice())) {
                doc.doc
                    .update_dict(a, |d| {
                        d.remove(b"IC");
                    })
                    .unwrap();
            }
        }
    }
}

/// What applying the marks did to a page, as drawn.
struct Outcome {
    /// Share of the pixels well inside the mark that are black.
    black: f64,
    /// Mean difference of the pixels well outside the mark.
    outside_diff: f64,
    /// Share of the pixels outside the mark that are near what they were.
    outside_kept: f64,
    /// Share of the page outside the mark that is not white paper (the page still has content).
    content: f64,
}

fn outcome(before: &Raster, after: &Raster, mark: [f64; 4]) -> Outcome {
    assert_eq!((before.w, before.h), (after.w, after.h));
    let (w, h) = (before.w as f64, before.h as f64);
    let (mut inside, mut black, mut out, mut diff, mut kept, mut content) = (0usize, 0usize, 0usize, 0u64, 0usize, 0usize);
    for y in 0..before.h {
        for x in 0..before.w {
            let (fx, fy) = ((x as f64 + 0.5) / w, (y as f64 + 0.5) / h);
            let m = 3.0 / w;
            let i = y * before.w + x;
            if fx > mark[0] + m && fx < mark[2] - m && fy > mark[1] + m && fy < mark[3] - m {
                inside += 1;
                black += usize::from(after.px[i] < 40);
            } else if fx < mark[0] - m || fx > mark[2] + m || fy < mark[1] - m || fy > mark[3] + m {
                out += 1;
                let d = before.px[i].abs_diff(after.px[i]);
                diff += u64::from(d);
                kept += usize::from(d <= 40);
                content += usize::from(after.px[i] < 245);
            }
        }
    }
    Outcome {
        black: black as f64 / inside.max(1) as f64,
        outside_diff: diff as f64 / out.max(1) as f64,
        outside_kept: kept as f64 / out.max(1) as f64,
        content: content as f64 / out.max(1) as f64,
    }
}

/// Marks `mark` (fractions of the displayed page) on `page` of `bytes` over the word "Gizli" laid
/// there as hidden text (and "Kalacak" elsewhere), applies it and checks the outcome: the page
/// picture blackened under the mark and kept elsewhere, the word gone, every `other` page the
/// same. Returns the saved result.
fn redacts(name: &str, bytes: Vec<u8>, page: u32, mark: [f64; 4], others: &[usize]) -> Vec<u8> {
    if std::env::var("MO_SCAN_REPORT").is_ok() {
        let n = name.to_string();
        let r = std::panic::catch_unwind(move || redacts_checked(&n, bytes, page, mark, others.to_vec()));
        return match r {
            Ok(v) => {
                eprintln!("SCAN OK   {name}");
                v
            }
            Err(e) => {
                let msg = e.downcast_ref::<String>().cloned().or_else(|| e.downcast_ref::<&str>().map(|s| s.to_string())).unwrap_or_default();
                eprintln!("SCAN FAIL {name}: {msg}");
                Vec::new()
            }
        };
    }
    redacts_checked(name, bytes, page, mark, others.to_vec())
}

fn redacts_checked(name: &str, bytes: Vec<u8>, page: u32, mark: [f64; 4], others: Vec<usize>) -> Vec<u8> {
    let mut doc = PdfDoc::open(bytes, None).unwrap();
    let inner = [mark[0] + 0.01, mark[1] + 0.01, mark[2] - 0.01, mark[3] - 0.01];
    doc.add_ocr_words(page, &[("Gizli".to_string(), inner), ("Kalacak".to_string(), [0.05, 0.90, 0.25, 0.93])]).unwrap();
    let before = doc.save().unwrap();
    doc.mark_redaction_area(page, mark).unwrap();
    without_boxes(&mut doc);
    let applied = doc.apply_redactions();
    assert_eq!(applied, Ok(1), "{name}: the mark is not applied");
    let after = doc.save().unwrap();
    let mut again = PdfDoc::open(after.clone(), None).unwrap();
    let text = again.page_text(page).unwrap();
    assert!(!text.contains("Gizli") && text.contains("Kalacak"), "{name}: text {text:?}");
    let (rb, ra) = (render(&before, page as usize), render(&after, page as usize));
    let o = outcome(&rb, &ra, mark);
    let had = outcome(&rb, &rb, mark).content;
    assert!(o.black > 0.97, "{name}: only {:.1} % of the marked place is black", o.black * 100.0);
    assert!(o.content > had * 0.95, "{name}: the page lost its picture ({:.1} % not white, was {:.1} %)", o.content * 100.0, had * 100.0);
    assert!(
        o.outside_kept > 0.97 && o.outside_diff < 8.0,
        "{name}: the page changed outside the mark: {:.1} % kept, mean {:.1}",
        o.outside_kept * 100.0,
        o.outside_diff
    );
    for &p in &others {
        let (b, a) = (render(&before, p), render(&after, p));
        let diff: u64 = b.px.iter().zip(&a.px).map(|(x, y)| u64::from(x.abs_diff(*y))).sum();
        assert_eq!(diff, 0, "{name}: page {p} changed");
    }
    after
}

const MARK: [f64; 4] = [0.30, 0.20, 0.70, 0.35];

#[test]
fn a_phone_photo_made_into_a_pdf() {
    // As "Pictures to PDF" makes it from a phone photo: a JPEG with an ICC profile, fitted on A4.
    let (w, h) = (600, 800);
    let mut enc_out = Vec::new();
    {
        use image::ImageEncoder;
        let mut enc = image::codecs::jpeg::JpegEncoder::new_with_quality(&mut enc_out, 90);
        let srgb = include_bytes!("../../testdata/srgb-tiny.icc");
        enc.set_icc_profile(srgb.to_vec()).unwrap();
        enc.write_image(&paper_rgb(w, h), w as u32, h as u32, image::ExtendedColorType::Rgb8).unwrap();
    }
    for fit in [true, false] {
        let bytes = crate::images_to_pdf(&[("foto.jpg".to_string(), enc_out.clone()), ("foto2.jpg".to_string(), enc_out.clone())], fit).unwrap();
        redacts(&format!("photo fit={fit}"), bytes, 0, MARK, &[1]);
    }
}

#[test]
fn jpeg_scans_in_every_colour_space() {
    let (w, h): (usize, usize) = (300, 420);
    let cases: Vec<(&str, Box<dyn Fn(&mut Document) -> ObjRef>)> = vec![
        (
            "grey",
            Box::new(move |d| {
                image(d, w, h, Object::name("DeviceGray"), 8, Some("DCTDecode"), jpeg(&paper(w, h), w, h, jpeg_encoder::ColorType::Luma, false), &[])
            }),
        ),
        (
            "rgb",
            Box::new(move |d| {
                image(
                    d,
                    w,
                    h,
                    Object::name("DeviceRGB"),
                    8,
                    Some("DCTDecode"),
                    jpeg(&paper_rgb(w, h), w, h, jpeg_encoder::ColorType::Rgb, false),
                    &[],
                )
            }),
        ),
        (
            "progressive",
            Box::new(move |d| {
                image(d, w, h, Object::name("DeviceRGB"), 8, Some("DCTDecode"), jpeg(&paper_rgb(w, h), w, h, jpeg_encoder::ColorType::Rgb, true), &[])
            }),
        ),
        (
            "negative grey",
            Box::new(move |d| {
                let neg: Vec<u8> = paper(w, h).iter().map(|v| 255 - v).collect();
                image(
                    d,
                    w,
                    h,
                    Object::name("DeviceGray"),
                    8,
                    Some("DCTDecode"),
                    jpeg(&neg, w, h, jpeg_encoder::ColorType::Luma, false),
                    &[("Decode", nums(&[1.0, 0.0]))],
                )
            }),
        ),
        (
            "cmyk (Adobe, inverted)",
            Box::new(move |d| {
                // jpeg-encoder stores CMYK inverted, as Photoshop does; the decode array says so.
                image(
                    d,
                    w,
                    h,
                    Object::name("DeviceCMYK"),
                    8,
                    Some("DCTDecode"),
                    jpeg(&paper_cmyk(w, h), w, h, jpeg_encoder::ColorType::Cmyk, false),
                    &[("Decode", nums(&[1.0, 0.0, 1.0, 0.0, 1.0, 0.0, 1.0, 0.0]))],
                )
            }),
        ),
        (
            "ycck",
            Box::new(move |d| {
                image(
                    d,
                    w,
                    h,
                    Object::name("DeviceCMYK"),
                    8,
                    Some("DCTDecode"),
                    jpeg(&paper_cmyk(w, h), w, h, jpeg_encoder::ColorType::CmykAsYcck, false),
                    &[("Decode", nums(&[1.0, 0.0, 1.0, 0.0, 1.0, 0.0, 1.0, 0.0]))],
                )
            }),
        ),
        (
            "icc rgb",
            Box::new(move |d| {
                let mut icc = Dict::new();
                icc.set(b"N".to_vec(), Object::Int(3));
                icc.set(b"Alternate".to_vec(), Object::name("DeviceRGB"));
                let icc = d.add(Object::Stream(Stream::flate(icc, include_bytes!("../../testdata/srgb-tiny.icc"))));
                let cs = Object::Array(vec![Object::name("ICCBased"), Object::Ref(icc)]);
                image(d, w, h, cs, 8, Some("DCTDecode"), jpeg(&paper_rgb(w, h), w, h, jpeg_encoder::ColorType::Rgb, false), &[])
            }),
        ),
        (
            "icc cmyk",
            Box::new(move |d| {
                let mut icc = Dict::new();
                icc.set(b"N".to_vec(), Object::Int(4));
                icc.set(b"Alternate".to_vec(), Object::name("DeviceCMYK"));
                let icc = d.add(Object::Stream(Stream::flate(icc, b"not a real profile")));
                let cs = Object::Array(vec![Object::name("ICCBased"), Object::Ref(icc)]);
                image(
                    d,
                    w,
                    h,
                    cs,
                    8,
                    Some("DCTDecode"),
                    jpeg(&paper_cmyk(w, h), w, h, jpeg_encoder::ColorType::Cmyk, false),
                    &[("Decode", nums(&[1.0, 0.0, 1.0, 0.0, 1.0, 0.0, 1.0, 0.0]))],
                )
            }),
        ),
    ];
    for (name, make) in cases {
        redacts(name, full_page(2, make), 0, MARK, &[1]);
    }
}

#[test]
fn lossless_scans_in_every_colour_space() {
    let (w, h): (usize, usize) = (300, 420);
    let bilevel = |neg: bool| -> Vec<u8> {
        let g = paper(w, h);
        let row = w.div_ceil(8);
        let mut bits = vec![0u8; row * h];
        for y in 0..h {
            for x in 0..w {
                // 1 = white unless `neg`.
                if (g[y * w + x] > 128) != neg {
                    bits[y * row + x / 8] |= 0x80 >> (x % 8);
                }
            }
        }
        bits
    };
    let cases: Vec<(&str, Box<dyn Fn(&mut Document) -> ObjRef>)> = vec![
        (
            "indexed",
            Box::new(move |d| {
                let palette = Object::String(PdfString::literal(vec![250, 250, 245, 30, 30, 40, 200, 200, 210, 120, 120, 130]));
                let cs = Object::Array(vec![Object::name("Indexed"), Object::name("DeviceRGB"), Object::Int(3), palette]);
                let idx: Vec<u8> = paper(w, h)
                    .iter()
                    .map(|v| {
                        if *v < 100 {
                            1
                        } else if *v > 225 {
                            0
                        } else {
                            2
                        }
                    })
                    .collect();
                image(d, w, h, cs, 8, None, idx, &[])
            }),
        ),
        (
            "indexed, 4 bits, bright black last",
            Box::new(move |d| {
                let palette = Object::String(PdfString::literal(vec![255, 255, 255, 230, 230, 230, 0, 0, 0]));
                let cs = Object::Array(vec![Object::name("Indexed"), Object::name("DeviceRGB"), Object::Int(2), palette]);
                let idx: Vec<u8> = paper(w, h)
                    .iter()
                    .map(|v| {
                        if *v < 100 {
                            2
                        } else if *v > 225 {
                            0
                        } else {
                            1
                        }
                    })
                    .collect();
                let mut packed = vec![0u8; w.div_ceil(2) * h];
                for y in 0..h {
                    for x in 0..w {
                        packed[y * w.div_ceil(2) + x / 2] |= idx[y * w + x] << if x % 2 == 0 { 4 } else { 0 };
                    }
                }
                image(d, w, h, cs, 4, None, packed, &[])
            }),
        ),
        ("cmyk flate", Box::new(move |d| image(d, w, h, Object::name("DeviceCMYK"), 8, None, paper_cmyk(w, h), &[]))),
        (
            "negative grey flate",
            Box::new(move |d| {
                image(d, w, h, Object::name("DeviceGray"), 8, None, paper(w, h).iter().map(|v| 255 - v).collect(), &[("Decode", nums(&[1.0, 0.0]))])
            }),
        ),
        (
            "ccitt group 4",
            Box::new(move |d| {
                let g4 = pdfcraft_filters::encode_g4(&bilevel(false), w as u32, h as u32).unwrap();
                let mut parms = Dict::new();
                parms.set(b"K".to_vec(), Object::Int(-1));
                parms.set(b"Columns".to_vec(), Object::Int(w as i64));
                parms.set(b"Rows".to_vec(), Object::Int(h as i64));
                image(d, w, h, Object::name("DeviceGray"), 1, Some("CCITTFaxDecode"), g4, &[("DecodeParms", Object::Dict(parms))])
            }),
        ),
        (
            "ccitt group 4, black is 1",
            Box::new(move |d| {
                let g4 = pdfcraft_filters::encode_g4(&bilevel(false), w as u32, h as u32).unwrap();
                let mut parms = Dict::new();
                parms.set(b"K".to_vec(), Object::Int(-1));
                parms.set(b"Columns".to_vec(), Object::Int(w as i64));
                parms.set(b"Rows".to_vec(), Object::Int(h as i64));
                parms.set(b"BlackIs1".to_vec(), Object::Bool(true));
                image(
                    d,
                    w,
                    h,
                    Object::name("DeviceGray"),
                    1,
                    Some("CCITTFaxDecode"),
                    g4,
                    &[("DecodeParms", Object::Dict(parms)), ("Decode", nums(&[1.0, 0.0]))],
                )
            }),
        ),
        (
            "jbig2",
            Box::new(move |d| {
                let jb = pdfcraft_filters::encode_jbig2(&bilevel(true), w as u32, h as u32).unwrap();
                image(d, w, h, Object::name("DeviceGray"), 1, Some("JBIG2Decode"), jb, &[])
            }),
        ),
    ];
    for (name, make) in cases {
        redacts(name, full_page(2, make), 0, MARK, &[1]);
    }
}

#[test]
fn jbig2_pages_sharing_globals() {
    // A copier's JBIG2: the pages share one symbol dictionary.
    let (w, h): (usize, usize) = (300, 420);
    // Lines of small identical "letters", which a symbol dictionary stores once.
    let row = w.div_ceil(8);
    let mut bits = vec![0u8; row * h];
    for y in 0..h {
        for x in 0..w {
            let (cx, cy) = (x % 10, y % 16);
            let letter = x > 20
                && x < w - 20
                && (y / 16) % 2 == 1
                && (2..8).contains(&cx)
                && (3..13).contains(&cy)
                && match (x / 10) % 3 {
                    0 => cx == 2 || cy == 3 || cy == 8,
                    1 => cx == 7 || cy == 12,
                    _ => cy == 3 || cx == 4,
                };
            if letter {
                bits[y * row + x / 8] |= 0x80 >> (x % 8);
            }
        }
    }
    // As PDF samples: 0 is black.
    for b in &mut bits {
        *b = !*b;
    }
    let shared = pdfcraft_filters::encode_jbig2_shared(&[(&bits, w as u32, h as u32), (&bits, w as u32, h as u32)]).unwrap().expect("shared marks");
    let mut doc = pdfcraft_create::blank(PW, PH, 2).unwrap();
    let globals = doc.add(Object::Stream(Stream::from_raw(Dict::new(), shared.globals.clone())));
    for (i, coded) in shared.images.iter().enumerate() {
        let data = coded.clone().expect("coded with the globals");
        let mut parms = Dict::new();
        parms.set(b"JBIG2Globals".to_vec(), Object::Ref(globals));
        let im = image(&mut doc, w, h, Object::name("DeviceGray"), 1, Some("JBIG2Decode"), data, &[("DecodeParms", Object::Dict(parms))]);
        page(&mut doc, i, "q 595 0 0 842 0 0 cm /Im0 Do Q\n", &[("Im0", im)], |_| {});
    }
    redacts("jbig2 with globals", saved(&doc), 0, MARK, &[1]);
}

#[test]
fn scans_drawn_through_forms_shared_or_inherited() {
    let (w, h): (usize, usize) = (300, 420);
    let rgb = |d: &mut Document| {
        image(d, w, h, Object::name("DeviceRGB"), 8, Some("DCTDecode"), jpeg(&paper_rgb(w, h), w, h, jpeg_encoder::ColorType::Rgb, false), &[])
    };
    let form = |d: &mut Document, content: &str, list: &[(&str, ObjRef)], matrix: Option<[f64; 6]>| {
        let mut fd = Dict::new();
        fd.set(b"Type".to_vec(), Object::name("XObject"));
        fd.set(b"Subtype".to_vec(), Object::name("Form"));
        fd.set(b"BBox".to_vec(), nums(&[0.0, 0.0, 2.0 * PW, 2.0 * PH]));
        if let Some(m) = matrix {
            fd.set(b"Matrix".to_vec(), nums(&m));
        }
        fd.set(b"Resources".to_vec(), Object::Dict(xobjects(list)));
        d.add(Object::Stream(Stream::flate(fd, content.as_bytes())))
    };

    // In a form, and in a form in a form drawn at half size and moved.
    let mut doc = pdfcraft_create::blank(PW, PH, 2).unwrap();
    for i in 0..2 {
        let im = rgb(&mut doc);
        let f = form(&mut doc, "q 595 0 0 842 0 0 cm /Im0 Do Q", &[("Im0", im)], None);
        page(&mut doc, i, "/Fm0 Do", &[("Fm0", f)], |_| {});
    }
    redacts("form", saved(&doc), 0, MARK, &[1]);
    let mut doc = pdfcraft_create::blank(PW, PH, 2).unwrap();
    for i in 0..2 {
        let im = rgb(&mut doc);
        let inner = form(&mut doc, "q 595 0 0 842 0 0 cm /Im0 Do Q", &[("Im0", im)], Some([2.0, 0.0, 0.0, 2.0, 0.0, 0.0]));
        let outer = form(&mut doc, "/In Do", &[("In", inner)], Some([0.5, 0.0, 0.0, 0.5, 0.0, 0.0]));
        page(&mut doc, i, "/Fm0 Do", &[("Fm0", outer)], |_| {});
    }
    redacts("nested forms", saved(&doc), 0, MARK, &[1]);

    // One picture drawn on both pages (a scanner's repeated letterhead, or a duplicated page).
    let mut doc = pdfcraft_create::blank(PW, PH, 2).unwrap();
    let im = rgb(&mut doc);
    for i in 0..2 {
        page(&mut doc, i, "q 595 0 0 842 0 0 cm /Im0 Do Q", &[("Im0", im)], |_| {});
    }
    redacts("shared picture", saved(&doc), 0, MARK, &[1]);
    // The same picture twice on one page: under the mark once, beside it once.
    let mut doc = pdfcraft_create::blank(PW, PH, 1).unwrap();
    let im = rgb(&mut doc);
    page(&mut doc, 0, "q 297 0 0 421 0 421 cm /Im0 Do Q q 297 0 0 421 298 0 cm /Im0 Do Q", &[("Im0", im)], |_| {});
    redacts("one picture drawn twice", saved(&doc), 0, [0.05, 0.10, 0.40, 0.30], &[]);
    // Resources inherited from the page tree, one picture each.
    let mut doc = pdfcraft_create::blank(PW, PH, 2).unwrap();
    let (a, b) = (rgb(&mut doc), rgb(&mut doc));
    let pages = pdfcraft_annot::page_refs(&doc).unwrap();
    let root = doc.get(pages[0]).as_dict().unwrap().reference(b"Parent").unwrap();
    doc.update_dict(root, |d| d.set(b"Resources".to_vec(), Object::Dict(xobjects(&[("Im0", a), ("Im1", b)])))).unwrap();
    for (i, name) in ["Im0", "Im1"].iter().enumerate() {
        let c = doc.add(Object::Stream(Stream::flate(Dict::new(), format!("q 595 0 0 842 0 0 cm /{name} Do Q").as_bytes())));
        doc.update_dict(pages[i], |d| {
            d.remove(b"Resources");
            d.set(b"Contents".to_vec(), Object::Ref(c));
        })
        .unwrap();
    }
    redacts("inherited resources", saved(&doc), 0, MARK, &[1]);
}

#[test]
fn inline_page_pictures() {
    let (w, h): (usize, usize) = (300, 420);
    let flate = Stream::flate(Dict::new(), &paper(w, h)).raw.to_vec();
    let dct = jpeg(&paper(w, h), w, h, jpeg_encoder::ColorType::Luma, false);
    for (name, filter, data) in [("inline flate", "/Fl", flate), ("inline jpeg", "/DCT", dct)] {
        let mut doc = pdfcraft_create::blank(PW, PH, 2).unwrap();
        for i in 0..2 {
            let mut c = format!("q 595 0 0 842 0 0 cm BI /W {w} /H {h} /CS /G /BPC 8 /F {filter} /L {} ID ", data.len()).into_bytes();
            c.extend_from_slice(&data);
            c.extend_from_slice(b"\nEI Q\n");
            let p = pdfcraft_annot::page_refs(&doc).unwrap()[i];
            let s = doc.add(Object::Stream(Stream::flate(Dict::new(), &c)));
            doc.update_dict(p, |d| d.set(b"Contents".to_vec(), Object::Ref(s))).unwrap();
        }
        redacts(name, saved(&doc), 0, MARK, &[1]);
    }
}

#[test]
fn copier_pages_in_strips_and_layers() {
    let (w, h): (usize, usize) = (300, 420);
    // Four strips one above the other, the mark across two of them.
    let mut doc = pdfcraft_create::blank(PW, PH, 1).unwrap();
    let all = paper_rgb(w, h);
    let mut content = String::new();
    let mut list = Vec::new();
    let names = ["S0", "S1", "S2", "S3"];
    for (k, name) in names.iter().enumerate() {
        let rows = &all[k * (h / 4) * w * 3..(k + 1) * (h / 4) * w * 3];
        let im = image(
            &mut doc,
            w,
            h / 4,
            Object::name("DeviceRGB"),
            8,
            Some("DCTDecode"),
            jpeg(rows, w, h / 4, jpeg_encoder::ColorType::Rgb, false),
            &[],
        );
        list.push((*name, im));
        content.push_str(&format!("q 595 0 0 210.5 0 {} cm /{name} Do Q\n", PH - 210.5 * (k + 1) as f64));
    }
    page(&mut doc, 0, &content, &list, |_| {});
    redacts("strips", saved(&doc), 0, [0.30, 0.15, 0.70, 0.35], &[]);

    // Mixed raster content: a JPEG background and the text as a black stencil mask over it.
    let mut doc = pdfcraft_create::blank(PW, PH, 1).unwrap();
    let bg: Vec<u8> = paper_rgb(w, h).iter().map(|v| v.saturating_add(20)).collect();
    let bg = image(&mut doc, w, h, Object::name("DeviceRGB"), 8, Some("DCTDecode"), jpeg(&bg, w, h, jpeg_encoder::ColorType::Rgb, false), &[]);
    let g = paper(w, h);
    let row = w.div_ceil(8);
    let mut bits = vec![0xFFu8; row * h];
    for y in 0..h {
        for x in 0..w {
            if g[y * w + x] < 128 {
                bits[y * row + x / 8] &= !(0x80 >> (x % 8));
            }
        }
    }
    let mut mask = Dict::new();
    mask.set(b"Type".to_vec(), Object::name("XObject"));
    mask.set(b"Subtype".to_vec(), Object::name("Image"));
    mask.set(b"Width".to_vec(), Object::Int(w as i64));
    mask.set(b"Height".to_vec(), Object::Int(h as i64));
    mask.set(b"ImageMask".to_vec(), Object::Bool(true));
    mask.set(b"BitsPerComponent".to_vec(), Object::Int(1));
    let mask = doc.add(Object::Stream(Stream::flate(mask, &bits)));
    page(&mut doc, 0, "q 595 0 0 842 0 0 cm /Bg Do Q q 0.1 0.1 0.3 rg 595 0 0 842 0 0 cm /Fg Do Q", &[("Bg", bg), ("Fg", mask)], |_| {});
    redacts("mixed raster", saved(&doc), 0, MARK, &[]);
}

#[test]
fn turned_and_cropped_pages() {
    let (w, h): (usize, usize) = (300, 420);
    let rgb = |d: &mut Document| {
        image(d, w, h, Object::name("DeviceRGB"), 8, Some("DCTDecode"), jpeg(&paper_rgb(w, h), w, h, jpeg_encoder::ColorType::Rgb, false), &[])
    };
    for turn in [90, 180, 270] {
        let mut doc = pdfcraft_create::blank(PW, PH, 2).unwrap();
        for i in 0..2 {
            let im = rgb(&mut doc);
            page(&mut doc, i, "q 595 0 0 842 0 0 cm /Im0 Do Q", &[("Im0", im)], |d| d.set(b"Rotate".to_vec(), Object::Int(turn)));
        }
        redacts(&format!("turned {turn}"), saved(&doc), 0, [0.10, 0.20, 0.45, 0.30], &[1]);
    }
    // A scan larger than the page shown through a crop box, the picture placed with a skew-free
    // but flipped matrix (some scanners draw rows bottom up).
    let mut doc = pdfcraft_create::blank(PW, PH, 1).unwrap();
    let im = rgb(&mut doc);
    page(&mut doc, 0, "q 595 0 0 -842 0 842 cm /Im0 Do Q", &[("Im0", im)], |d| {
        d.set(b"CropBox".to_vec(), nums(&[40.0, 60.0, 555.0, 800.0]));
        d.set(b"Rotate".to_vec(), Object::Int(90));
    });
    redacts("cropped, turned, flipped", saved(&doc), 0, [0.20, 0.30, 0.60, 0.50], &[]);
}

#[test]
fn odd_dictionaries() {
    let (w, h): (usize, usize) = (300, 420);
    let raw = jpeg(&paper_rgb(w, h), w, h, jpeg_encoder::ColorType::Rgb, false);
    // Size given by reference, and as a real number.
    let mut doc = pdfcraft_create::blank(PW, PH, 1).unwrap();
    let wr = doc.add(Object::Int(w as i64));
    let im = image(
        &mut doc,
        w,
        h,
        Object::name("DeviceRGB"),
        8,
        Some("DCTDecode"),
        raw.clone(),
        &[("Width", Object::Ref(wr)), ("Height", Object::Real(h as f64))],
    );
    page(&mut doc, 0, "q 595 0 0 842 0 0 cm /Im0 Do Q", &[("Im0", im)], |_| {});
    redacts("size by reference", saved(&doc), 0, MARK, &[]);
    // A JPEG with a soft mask (a scan cut out of its background).
    let mut doc = pdfcraft_create::blank(PW, PH, 1).unwrap();
    let alpha = image(&mut doc, w, h, Object::name("DeviceGray"), 8, None, vec![255; w * h], &[]);
    let im = image(&mut doc, w, h, Object::name("DeviceRGB"), 8, Some("DCTDecode"), raw, &[("SMask", Object::Ref(alpha))]);
    page(&mut doc, 0, "q 595 0 0 842 0 0 cm /Im0 Do Q", &[("Im0", im)], |_| {});
    redacts("jpeg with soft mask", saved(&doc), 0, MARK, &[]);
}

#[test]
fn jpeg_2000_scans_are_blackened_and_stored_losslessly() {
    // As Acrobat's "Reduce file size" stores scans: JPEG 2000, a JP2 file or a bare codestream,
    // with or without a colour space in the dictionary.
    let grey: &[u8] = include_bytes!("../../testdata/scan-grey.jp2");
    let rgb: &[u8] = include_bytes!("../../testdata/scan-rgb.jpc");
    let cases: Vec<(&str, Box<dyn Fn(&mut Document) -> ObjRef>)> = vec![
        ("jp2 grey, no colour space", Box::new(move |d| image(d, 150, 210, Object::Null, 8, Some("JPXDecode"), grey.to_vec(), &[]))),
        ("jpx rgb", Box::new(move |d| image(d, 150, 210, Object::name("DeviceRGB"), 8, Some("JPXDecode"), rgb.to_vec(), &[]))),
    ];
    for (name, make) in cases {
        let after = redacts(name, full_page(2, make), 0, MARK, &[1]);
        if after.is_empty() {
            continue;
        }
        let doc = PdfDoc::open(after, None).unwrap();
        let p = pdfcraft_annot::page_refs(&doc.doc).unwrap()[0];
        let res = super::page_resources(&doc.doc, p).unwrap();
        let xo = doc.doc.resolve(res.get(b"XObject").unwrap()).as_dict().cloned().unwrap();
        let filters: Vec<Option<Vec<u8>>> =
            xo.iter().filter_map(|(_, v)| doc.doc.resolve(v).as_dict().map(|d| d.name(b"Filter").map(<[u8]>::to_vec))).collect();
        assert_eq!(filters, vec![Some(b"FlateDecode".to_vec())], "{name}");
    }
}

#[test]
fn a_large_scan_is_blackened_through_a_coarser_stand_in() {
    // More pixels than a stand-in has (16 million): 4,200 × 4,300 grey.
    let (w, h) = (4200, 4300);
    let bytes = full_page(1, |d| {
        image(d, w, h, Object::name("DeviceGray"), 8, Some("DCTDecode"), jpeg(&paper(w, h), w, h, jpeg_encoder::ColorType::Luma, false), &[])
    });
    redacts("large", bytes, 0, MARK, &[]);
}

#[test]
fn a_picture_that_cannot_be_read_still_refuses_and_changes_nothing() {
    // Data that is no JPEG at all behind a DCT filter: nothing can be read, so nothing is
    // removed and the person is told.
    let bytes = full_page(1, |d| image(d, 300, 420, Object::name("DeviceRGB"), 8, Some("DCTDecode"), b"\xFF\xD8 not really".to_vec(), &[]));
    let mut doc = PdfDoc::open(bytes, None).unwrap();
    doc.mark_redaction_area(0, MARK).unwrap();
    let before = doc.save().unwrap();
    assert_eq!(doc.apply_redactions(), Err(PdfError::Unredactable(1)));
    assert_eq!(doc.save().unwrap(), before);
}

#[test]
fn the_smoke_tests_scanned_sample_round_trips() {
    // scripts/make_smoke_samples.py's mo-save-scan.pdf, when given (MO_SMOKE_SCAN): blacked out
    // as the emulator smoke test does it, written to MO_SMOKE_SCAN_OUT for its Poppler check.
    let (Ok(input), Ok(output)) = (std::env::var("MO_SMOKE_SCAN"), std::env::var("MO_SMOKE_SCAN_OUT")) else { return };
    let mut doc = PdfDoc::open(std::fs::read(input).unwrap(), None).unwrap();
    assert_eq!(doc.mark_redactions(&[], &["GIZLI-4815".to_string()]).unwrap().len(), 1);
    assert_eq!(doc.apply_redactions().unwrap(), 1);
    std::fs::write(output, doc.save().unwrap()).unwrap();
}
