//! Promote inline images before redaction: the engine otherwise removes the whole BI operator
//! when any of its pixels intersects a mark. Clone rewritten forms/resources so other pages
//! sharing them keep their original content. All work happens on the redaction's private copy.

use std::collections::HashSet;

use pdfcraft_content::{Op, Pieces};
use pdfcraft_cos::{Dict, Document, ObjRef, Object, Stream};

use crate::PdfError;

const MAX_CONTENT: usize = 128 << 20;
const MAX_FORMS: usize = 20_000;
const MAX_DEPTH: usize = 50;

struct Budget {
    bytes: usize,
    forms: usize,
    names: usize,
}

fn refused() -> PdfError {
    PdfError::Edit("The page's inline pictures could not be read safely; nothing was redacted.".into())
}

fn decoded(s: &Stream, budget: &mut Budget) -> Result<Vec<u8>, PdfError> {
    let data = s.decoded_within(budget.bytes).map_err(crate::edit)?;
    budget.bytes = budget.bytes.checked_sub(data.len()).ok_or_else(refused)?;
    Ok(data)
}

/// Read content arrays as one stream, preserving token/comment boundaries like the renderer.
fn content(doc: &Document, value: &Object, budget: &mut Budget) -> Result<Vec<u8>, PdfError> {
    let value = doc.resolve(value);
    match &*value {
        Object::Stream(s) => decoded(s, budget),
        Object::Array(a) => {
            if a.len() > MAX_FORMS {
                return Err(refused());
            }
            let mut pieces = Vec::new();
            for item in a {
                let obj = doc.resolve(item);
                let Object::Stream(s) = &*obj else { return Err(refused()) };
                pieces.push(decoded(s, budget)?);
            }
            Ok(Pieces::join(&pieces).data().to_vec())
        }
        Object::Null => Ok(Vec::new()),
        _ => Err(refused()),
    }
}

fn expanded_name(name: &[u8]) -> &[u8] {
    match name {
        b"G" => b"DeviceGray",
        b"RGB" => b"DeviceRGB",
        b"CMYK" => b"DeviceCMYK",
        b"I" => b"Indexed",
        b"AHx" => b"ASCIIHexDecode",
        b"A85" => b"ASCII85Decode",
        b"LZW" => b"LZWDecode",
        b"Fl" => b"FlateDecode",
        b"RL" => b"RunLengthDecode",
        b"CCF" => b"CCITTFaxDecode",
        b"DCT" => b"DCTDecode",
        _ => name,
    }
}

fn names(value: Object) -> Object {
    match value {
        Object::Name(n) => Object::Name(expanded_name(&n).to_vec()),
        Object::Array(a) => Object::Array(a.into_iter().map(names).collect()),
        other => other,
    }
}

fn image_dict(doc: &Document, input: Dict, res: &Dict) -> Dict {
    let mut out = Dict::new();
    for (key, value) in input.iter() {
        let key: &[u8] = match key.as_slice() {
            b"W" => b"Width",
            b"H" => b"Height",
            b"BPC" => b"BitsPerComponent",
            b"CS" => b"ColorSpace",
            b"D" => b"Decode",
            b"DP" => b"DecodeParms",
            b"F" => b"Filter",
            b"IM" => b"ImageMask",
            b"I" => b"Interpolate",
            other => other,
        };
        let mut value = value.clone();
        if matches!(key, b"ColorSpace" | b"Filter") {
            value = names(value);
        }
        if key == b"ColorSpace"
            && let Some(n) = value.as_name()
            && let Some(cs) = res.get(b"ColorSpace").map(|o| doc.resolve(o))
            && let Some(found) = cs.as_dict().and_then(|d| d.get(n))
        {
            value = found.clone();
        }
        out.set(key.to_vec(), value);
    }
    out.set(b"Type".to_vec(), Object::name("XObject"));
    out.set(b"Subtype".to_vec(), Object::name("Image"));
    out
}

fn rewrite(
    doc: &mut Document,
    data: &[u8],
    mut res: Dict,
    depth: usize,
    budget: &mut Budget,
    path: &mut HashSet<ObjRef>,
) -> Result<Option<(Vec<u8>, Dict)>, PdfError> {
    if depth > MAX_DEPTH {
        return Err(refused());
    }
    let mut xo = res.get(b"XObject").map(|o| doc.resolve(o)).and_then(|o| o.as_dict().cloned()).unwrap_or_default();
    let mut changed = false;
    let parsed = pdfcraft_content::parse(data);
    let drawn: HashSet<&[u8]> = parsed.ops.iter().filter(|op| op.is("Do")).filter_map(Op::last_name).collect();
    // Work on a snapshot: rewritten children get fresh object references.
    let entries: Vec<_> = xo.iter().map(|(k, v)| (k.clone(), v.clone())).collect();
    for (name, value) in entries {
        if !drawn.contains(name.as_slice()) {
            continue;
        }
        let obj = doc.resolve(&value);
        let Object::Stream(s) = &*obj else { continue };
        if s.dict.name(b"Subtype") != Some(b"Form") {
            continue;
        }
        budget.forms = budget.forms.checked_sub(1).ok_or_else(refused)?;
        let at = value.as_ref().ok_or_else(refused)?;
        if !path.insert(at) {
            return Err(refused());
        }
        let own = s.dict.get(b"Resources").map(|o| doc.resolve(o)).and_then(|o| o.as_dict().cloned()).unwrap_or_else(|| res.clone());
        let bytes = decoded(s, budget)?;
        if let Some((bytes, resources)) = rewrite(doc, &bytes, own, depth + 1, budget, path)? {
            let mut dict = s.dict.clone();
            dict.set(b"Resources".to_vec(), Object::Dict(resources));
            let new = doc.add(Object::Stream(Stream::flate(dict, &bytes)));
            xo.set(name, Object::Ref(new));
            changed = true;
        }
        path.remove(&at);
    }
    let mut out = Vec::new();
    let mut from = 0;
    for op in &parsed.ops {
        let Some((dict, pixels)) = &op.inline else { continue };
        if parsed.skipped > 0 || parsed.ambiguous_images > 0 {
            return Err(refused());
        }
        budget.forms = budget.forms.checked_sub(1).ok_or_else(refused)?;
        let name = loop {
            let name = format!("MORedactInline{}", budget.names);
            budget.names += 1;
            if !xo.contains(name.as_bytes()) {
                break name;
            }
        };
        let image = doc.add(Object::Stream(Stream::from_raw(image_dict(doc, dict.clone(), &res), pixels.clone())));
        xo.set(name.as_bytes().to_vec(), Object::Ref(image));
        out.extend_from_slice(&data[from..op.span.start]);
        pdfcraft_content::write_op(&Op::new("Do", vec![Object::name(&name)]), &mut out);
        from = op.span.end;
        changed = true;
    }
    if !changed {
        return Ok(None);
    }
    out.extend_from_slice(&data[from..]);
    res.set(b"XObject".to_vec(), Object::Dict(xo));
    Ok(Some((out, res)))
}

pub(crate) fn promote(doc: &mut Document, pages: &HashSet<usize>) -> Result<(), PdfError> {
    let refs = pdfcraft_organize::pages(doc).map_err(crate::edit)?;
    let mut budget = Budget { bytes: MAX_CONTENT, forms: MAX_FORMS, names: 0 };
    for (_, page) in refs.iter().enumerate().filter(|(i, _)| pages.contains(i)) {
        let obj = doc.get(page.obj);
        let dict = obj.as_dict().ok_or_else(refused)?;
        let contents = dict.get(b"Contents").cloned().unwrap_or(Object::Null);
        let bytes = content(doc, &contents, &mut budget)?;
        let resources = crate::redact_images::page_resources(doc, page.obj).unwrap_or_default();
        if let Some((bytes, resources)) = rewrite(doc, &bytes, resources, 0, &mut budget, &mut HashSet::new())? {
            let new = doc.add(Object::Stream(Stream::flate(Dict::new(), &bytes)));
            doc.update_dict(page.obj, |d| {
                d.set(b"Contents".to_vec(), Object::Ref(new));
                d.set(b"Resources".to_vec(), Object::Dict(resources));
            })
            .map_err(crate::edit)?;
        }
    }
    Ok(())
}

/// OCR must also cover mixed pages (a native heading plus a photographed body). A text count
/// cannot distinguish those from a page made entirely of native text.
pub(crate) fn page_has_images(doc: &Document, page: usize) -> Result<bool, PdfError> {
    fn resources_have_images(doc: &Document, res: &Dict, budget: &mut Budget, seen: &mut HashSet<ObjRef>, depth: usize) -> Result<bool, PdfError> {
        if depth > MAX_DEPTH {
            return Err(refused());
        }
        let Some(xo) = res.get(b"XObject").map(|o| doc.resolve(o)) else { return Ok(false) };
        let Some(xo) = xo.as_dict() else { return Ok(false) };
        for (_, value) in xo.iter() {
            if let Some(at) = value.as_ref()
                && !seen.insert(at)
            {
                continue;
            }
            budget.forms = budget.forms.checked_sub(1).ok_or_else(refused)?;
            let obj = doc.resolve(value);
            let Object::Stream(s) = &*obj else { continue };
            match s.dict.name(b"Subtype") {
                Some(b"Image") => return Ok(true),
                Some(b"Form") => {
                    let data = decoded(s, budget)?;
                    if pdfcraft_content::ops(&data).any(|op| op.inline.is_some()) {
                        return Ok(true);
                    }
                    let own = s.dict.get(b"Resources").map(|o| doc.resolve(o)).and_then(|o| o.as_dict().cloned()).unwrap_or_else(|| res.clone());
                    if resources_have_images(doc, &own, budget, seen, depth + 1)? {
                        return Ok(true);
                    }
                }
                _ => {}
            }
        }
        Ok(false)
    }
    let refs = pdfcraft_organize::pages(doc).map_err(crate::edit)?;
    let page = refs.get(page).ok_or_else(refused)?;
    let mut budget = Budget { bytes: MAX_CONTENT, forms: MAX_FORMS, names: 0 };
    let resources = crate::redact_images::page_resources(doc, page.obj).unwrap_or_default();
    if resources_have_images(doc, &resources, &mut budget, &mut HashSet::new(), 0)? {
        return Ok(true);
    }
    let obj = doc.get(page.obj);
    let contents = obj.as_dict().and_then(|d| d.get(b"Contents")).cloned().unwrap_or(Object::Null);
    let data = content(doc, &contents, &mut budget)?;
    Ok(pdfcraft_content::ops(&data).any(|op| op.inline.is_some()))
}
