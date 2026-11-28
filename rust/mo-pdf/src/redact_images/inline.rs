//! Inline images (`BI … ID … EI`) turned into image XObjects drawn the same way.
//!
//! PdfCraft's redaction removes an inline image a mark touches whole; some scanners and phone
//! apps store the whole page picture inline, so a small mark blanked the page. An inline image
//! and an image XObject drawn with `Do` in the same place paint the same pixels (both fill the
//! unit square of the current matrix, ISO 32000-2 §8.9.7), so before the marks are applied each
//! inline image of a marked page, and of the forms with resources of their own it draws, becomes
//! an XObject; then it is redacted like any other picture. Only the inline image's bytes in the
//! content are replaced; everything else in the stream is kept byte for byte.

use std::collections::HashSet;

use pdfcraft_content::{Op, Pieces};
use pdfcraft_cos::{Dict, Document, ObjRef, Object, Stream};

/// Inline images smaller than this (pixels) stay inline: a mark touching one removes it whole,
/// which loses next to nothing, and text drawn as thousands of tiny images would otherwise become
/// thousands of objects.
const MIN_PIXELS: i64 = 1024;
/// Inline images turned into XObjects per content stream at most.
const MAX_PER_STREAM: usize = 2000;
/// Forms followed below a page.
const MAX_DEPTH: usize = 8;
/// Decoded content read per stream at most.
const MAX_CONTENT: usize = 256 << 20;

/// Turns the inline images of `page` (and of the forms it draws) into XObjects. Returns how many.
/// A stream that can't be read, or whose inline images the parser isn't sure of, is left as it
/// is (the engine then removes such an image whole if a mark touches it).
pub(super) fn to_xobjects(doc: &mut Document, page: ObjRef) -> usize {
    let Some(pd) = doc.get(page).as_dict().cloned() else { return 0 };
    let contents: Vec<ObjRef> = match pd.get(b"Contents") {
        Some(Object::Ref(r)) => match &*doc.get(*r) {
            Object::Array(a) => a.iter().filter_map(Object::as_ref).collect(),
            _ => vec![*r],
        },
        Some(Object::Array(a)) => a.iter().filter_map(Object::as_ref).collect(),
        _ => Vec::new(),
    };
    let Some(mut res) = super::page_resources(doc, page) else { return 0 };
    let mut done = 0;
    if let Some((pieces, n)) = convert(doc, &contents, &mut res) {
        // The page's own resources (copied from its parents when inherited) get the images.
        let refs: Vec<Object> = contents
            .iter()
            .zip(pieces)
            .map(|(r, bytes)| {
                let old = doc.get(*r);
                let mut dict = old.as_dict().cloned().unwrap_or_default();
                for k in [b"Filter".as_slice(), b"DecodeParms", b"Length", b"DL"] {
                    dict.remove(k);
                }
                Object::Ref(doc.add(Object::Stream(Stream::flate(dict, &bytes))))
            })
            .collect();
        let contents = if refs.len() == 1 { refs.into_iter().next().unwrap_or(Object::Null) } else { Object::Array(refs) };
        let _ = doc.update_dict(page, |d| {
            d.set(b"Contents".to_vec(), contents);
            d.set(b"Resources".to_vec(), Object::Dict(res.clone()));
        });
        done += n;
    }
    // Forms with resources of their own (a form using its caller's would need them changed for
    // every page drawing it).
    let mut seen = HashSet::new();
    done + forms(doc, &res, 0, &mut seen)
}

fn forms(doc: &mut Document, res: &Dict, depth: usize, seen: &mut HashSet<ObjRef>) -> usize {
    let Some(xobjects) = res.get(b"XObject").and_then(|x| doc.resolve(x).as_dict().cloned()) else { return 0 };
    let mut done = 0;
    for (_, v) in xobjects.iter() {
        let Some(r) = v.as_ref() else { continue };
        if depth >= MAX_DEPTH || !seen.insert(r) {
            continue;
        }
        let obj = doc.get(r);
        let Object::Stream(s) = &*obj else { continue };
        if s.dict.name(b"Subtype") != Some(b"Form".as_slice()) {
            continue;
        }
        let Some(mut own) = s.dict.get(b"Resources").and_then(|x| doc.resolve(x).as_dict().cloned()) else { continue };
        if let Some((pieces, n)) = convert(doc, &[r], &mut own) {
            let mut dict = s.dict.clone();
            for k in [b"Filter".as_slice(), b"DecodeParms", b"Length", b"DL"] {
                dict.remove(k);
            }
            dict.set(b"Resources".to_vec(), Object::Dict(own.clone()));
            let bytes = pieces.into_iter().next().unwrap_or_default();
            doc.set(r, Object::Stream(Stream::flate(dict, &bytes)));
            done += n;
        }
        done += forms(doc, &own, depth + 1, seen);
    }
    done
}

/// The content `streams` with their inline images replaced by `Do` of new XObjects added to
/// `res`, piece by piece, and how many; `None` when there is nothing to do or it isn't safe.
fn convert(doc: &mut Document, streams: &[ObjRef], res: &mut Dict) -> Option<(Vec<Vec<u8>>, usize)> {
    if streams.is_empty() {
        return None;
    }
    let mut data = Vec::new();
    for r in streams {
        let obj = doc.get(*r);
        let Object::Stream(s) = &*obj else { return None };
        data.push(doc.with_direct_parms(s).decoded_within(MAX_CONTENT).ok()?);
    }
    // Cheap test before parsing.
    if !data.iter().any(|d| d.windows(2).any(|w| w == b"BI")) {
        return None;
    }
    let pieces = Pieces::join(&data);
    let parsed = pieces.parse();
    if parsed.ambiguous_images > 0 {
        return None;
    }
    let mut xo = res.get(b"XObject").and_then(|x| doc.resolve(x).as_dict().cloned()).unwrap_or_default();
    let colour_spaces = res.get(b"ColorSpace").and_then(|x| doc.resolve(x).as_dict().cloned()).unwrap_or_default();
    let mut edits = Vec::new();
    let mut counter = 0usize;
    for op in parsed.ops.iter().filter(|o| o.inline.is_some()) {
        if edits.len() >= MAX_PER_STREAM {
            break;
        }
        let Some(dict) = image_dict(doc, op, &colour_spaces) else { continue };
        let Some((_, raw)) = &op.inline else { continue };
        let name = loop {
            counter += 1;
            let n = format!("MoInline{counter}").into_bytes();
            if !xo.contains(&n) {
                break n;
            }
        };
        let r = doc.add(Object::Stream(Stream::from_raw(dict, raw.clone())));
        xo.set(name.clone(), Object::Ref(r));
        let mut call = b"/".to_vec();
        call.extend_from_slice(&name);
        call.extend_from_slice(b" Do ");
        edits.push((op.span.clone(), call));
    }
    if edits.is_empty() {
        return None;
    }
    let n = edits.len();
    res.set(b"XObject".to_vec(), Object::Dict(xo));
    Some((pieces.splice(edits), n))
}

/// The image XObject dictionary of inline image `op`: abbreviated keys and names written out,
/// a named colour space looked up in `colour_spaces`. `None` for a small image or one that
/// can't be written out.
fn image_dict(doc: &Document, op: &Op, colour_spaces: &Dict) -> Option<Dict> {
    let (inline, _) = op.inline.as_ref()?;
    let mut d = Dict::new();
    d.set(b"Type".to_vec(), Object::name("XObject"));
    d.set(b"Subtype".to_vec(), Object::name("Image"));
    for (k, v) in inline.iter() {
        let key: &[u8] = match k.as_slice() {
            b"W" => b"Width",
            b"H" => b"Height",
            b"CS" => b"ColorSpace",
            b"BPC" => b"BitsPerComponent",
            b"F" => b"Filter",
            b"DP" => b"DecodeParms",
            b"D" => b"Decode",
            b"IM" => b"ImageMask",
            b"I" => b"Interpolate",
            b"L" | b"Length" => continue,
            other => other,
        };
        let value = match key {
            b"ColorSpace" => colour_space(v, colour_spaces)?,
            b"Filter" => filters(v),
            _ => v.clone(),
        };
        d.set(key.to_vec(), value);
    }
    let size = |k: &[u8]| d.get(k).map(|v| doc.resolve(v)).and_then(|v| v.as_int());
    let (w, h) = (size(b"Width")?, size(b"Height")?);
    if w <= 0 || h <= 0 || w.saturating_mul(h) < MIN_PIXELS {
        return None;
    }
    Some(d)
}

fn expand_filter(n: &[u8]) -> &[u8] {
    match n {
        b"AHx" => b"ASCIIHexDecode",
        b"A85" => b"ASCII85Decode",
        b"LZW" => b"LZWDecode",
        b"Fl" => b"FlateDecode",
        b"RL" => b"RunLengthDecode",
        b"CCF" => b"CCITTFaxDecode",
        b"DCT" => b"DCTDecode",
        other => other,
    }
}

fn filters(v: &Object) -> Object {
    match v {
        Object::Name(n) => Object::Name(expand_filter(n).to_vec()),
        Object::Array(a) => Object::Array(a.iter().map(filters).collect()),
        other => other.clone(),
    }
}

/// An inline image's colour space as an XObject's: device names written out, a resource name
/// looked up, `[/I base hival lookup]` written out.
fn colour_space(v: &Object, colour_spaces: &Dict) -> Option<Object> {
    Some(match v {
        Object::Name(n) => match n.as_slice() {
            b"G" | b"DeviceGray" => Object::name("DeviceGray"),
            b"RGB" | b"DeviceRGB" => Object::name("DeviceRGB"),
            b"CMYK" | b"DeviceCMYK" => Object::name("DeviceCMYK"),
            b"I" | b"Indexed" => return None,
            other => colour_spaces.get(other)?.clone(),
        },
        Object::Array(a) => {
            let mut a = a.clone();
            if let Some(Object::Name(first)) = a.first_mut()
                && matches!(first.as_slice(), b"I" | b"Indexed")
            {
                *first = b"Indexed".to_vec();
                if let Some(base) = a.get(1).cloned() {
                    a[1] = colour_space(&base, colour_spaces)?;
                }
            }
            Object::Array(a)
        }
        _ => return None,
    })
}
