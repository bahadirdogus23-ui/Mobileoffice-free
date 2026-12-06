//! Find (and replace) in a presentation: the text of every slide's shapes, table cells and
//! grouped shapes, then its speaker notes, matched with the same Turkish folding as the search
//! inside files (`mo_convert::fold`): "sirket" finds "Şirket", "ISTANBUL" finds "İstanbul".

use std::sync::Arc;

use deckcraft_model::text::TextBody;
use deckcraft_model::{Presentation, Shape, ShapeKind};
use mo_convert::fold::fold;

use crate::edit;

/// Characters of context on each side of a match in [`FindHit`]'s snippet.
const CONTEXT: usize = 32;

/// One place a search matched.
#[derive(Debug, Clone, PartialEq)]
pub struct FindHit {
    pub slide: u32,
    /// The shape whose text matched (for a table cell, the table); 0 in the speaker notes.
    pub id: u32,
    /// For a table cell: its row and column.
    pub cell: Option<(u32, u32)>,
    /// The match is in the slide's speaker notes.
    pub notes: bool,
    /// The shape's (or cell's) box in slide points; all 0 in the notes.
    pub x: f32,
    pub y: f32,
    pub w: f32,
    pub h: f32,
    /// Where the match is in the shape's text (as [`crate::DeckDoc::text_shapes`] or
    /// [`crate::DeckDoc::notes`] give it), in characters (Unicode scalar values), end excluded.
    pub start: u32,
    pub end: u32,
    /// A short line around the match: `before` + `matched` + `after`, white space flattened.
    pub before: String,
    /// The words as the slide writes them ("Şirket" for "sirket").
    pub matched: String,
    pub after: String,
}

/// The folded form of `query` a text is searched for; None when it has no letters.
fn needle(query: &str) -> Option<String> {
    let n = fold(query.trim(), true).0;
    (!n.is_empty()).then_some(n)
}

/// Every place `needle` (folded) is in `text`, as byte ranges of `text`, not overlapping.
fn matches(text: &str, needle: &str) -> Vec<(usize, usize)> {
    let (hay, at) = fold(text, true);
    let mut out = Vec::new();
    let mut from = 0;
    while let Some(i) = hay[from..].find(needle) {
        let s = from + i;
        let e = s + needle.len();
        out.push((at[s], at[e]));
        from = e;
    }
    out
}

/// White space runs as one space.
fn flat(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    let mut space = false;
    for c in s.chars() {
        if c.is_whitespace() {
            if !space {
                out.push(' ');
            }
            space = true;
        } else {
            out.push(c);
            space = false;
        }
    }
    out
}

/// About [`CONTEXT`] characters before and after the match `s..e` of `text`, cut at a word.
fn snippet(text: &str, s: usize, e: usize) -> (String, String, String) {
    let before = &text[..s];
    let chars = before.chars().count();
    let mut b = if chars > CONTEXT {
        let cut: String = before.chars().skip(chars - CONTEXT).collect();
        let word = cut.find(char::is_whitespace).map_or(cut.as_str(), |i| &cut[i..]);
        format!("…{}", flat(word).trim_start())
    } else {
        flat(before).trim_start().to_string()
    };
    if b == "…" {
        b.clear();
    }
    let after = &text[e..];
    let a = if after.chars().count() > CONTEXT {
        let cut: String = after.chars().take(CONTEXT).collect();
        let word = cut.rfind(char::is_whitespace).map_or(cut.as_str(), |i| &cut[..i]);
        format!("{}…", flat(word).trim_end())
    } else {
        flat(after).trim_end().to_string()
    };
    (b, flat(&text[s..e]), a)
}

/// Where `query` is found on the slides of `pres`, slide by slide: the shapes in reading order
/// (top to bottom, then left to right; table cells and grouped shapes on their own), then the
/// speaker notes. At most `max` places.
pub fn find(pres: &Presentation, query: &str, max: usize) -> Vec<FindHit> {
    let Some(needle) = needle(query) else { return Vec::new() };
    let mut out = Vec::new();
    for (index, slide) in pres.slides.iter().enumerate() {
        let mut shapes = edit::text_shapes(pres, index).unwrap_or_default();
        shapes.sort_by(|a, b| a.y.total_cmp(&b.y).then(a.x.total_cmp(&b.x)));
        let notes = slide.notes.text();
        let places = shapes.iter().map(|t| (t.text.as_str(), t.id, t.cell, false, (t.x, t.y, t.w, t.h))).chain(std::iter::once((
            notes.as_str(),
            0,
            None,
            true,
            (0.0, 0.0, 0.0, 0.0),
        )));
        for (text, id, cell, notes, (x, y, w, h)) in places {
            for (s, e) in matches(text, &needle) {
                if out.len() >= max {
                    return out;
                }
                let start = text[..s].chars().count();
                let (before, matched, after) = snippet(text, s, e);
                out.push(FindHit {
                    slide: index as u32,
                    id,
                    cell,
                    notes,
                    x,
                    y,
                    w,
                    h,
                    start: start as u32,
                    end: (start + text[s..e].chars().count()) as u32,
                    before,
                    matched,
                    after,
                });
            }
        }
    }
    out
}

/// Every match of `needle` in `body` replaced by `with`, last first; the text around keeps its
/// formatting and `with` takes the formatting of the match's first letter. Returns how many.
fn replace_in(body: &mut TextBody, needle: &str, with: &str) -> usize {
    use deckcraft_model::edit::{delete, insert, props_at};
    let text = body.text();
    let found = matches(&text, needle);
    for &(s, e) in found.iter().rev() {
        let cs = text[..s].chars().count();
        let ce = cs + text[s..e].chars().count();
        let (a, b) = (pos_of_char(body, cs), pos_of_char(body, ce));
        // The run holding the first matched letter (the run before the caret after it).
        let props = props_at(body, pos_of_char(body, cs + 1));
        let at = delete(body, a, b);
        if !with.is_empty() {
            insert(body, at, with, Some(props));
        }
    }
    found.len()
}

/// The paragraph and character of the `n`th character of `body.text()` (`\n` between paragraphs).
fn pos_of_char(body: &TextBody, mut n: usize) -> (usize, usize) {
    for (pi, p) in body.paragraphs.iter().enumerate() {
        let len = p.char_len();
        if n <= len {
            return (pi, n);
        }
        n -= len + 1;
    }
    let pi = body.paragraphs.len().saturating_sub(1);
    (pi, body.paragraphs.get(pi).map_or(0, |p| p.char_len()))
}

/// The shapes [`find`] looks into (those [`edit::text_shapes`] lists), with `with` for `needle`.
fn replace_in_shapes(shapes: &mut [Shape], needle: &str, with: &str) -> usize {
    let mut n = 0;
    for s in shapes.iter_mut().filter(|s| !s.hidden) {
        match &mut s.kind {
            ShapeKind::Shape => {
                if let Some(body) = s.text.as_mut() {
                    n += replace_in(body, needle, with);
                }
            }
            ShapeKind::Table(t) => {
                for cell in t.rows.iter_mut().flat_map(|r| r.cells.iter_mut()).filter(|c| !c.is_covered()) {
                    n += replace_in(&mut cell.text, needle, with);
                }
            }
            ShapeKind::Group { children, .. } => n += replace_in_shapes(children, needle, with),
            _ => {}
        }
    }
    n
}

/// Every place [`find`] finds `query` made to read `with` (shapes, table cells, groups and
/// speaker notes). Returns how many places changed.
pub fn replace_all(pres: &mut Presentation, query: &str, with: &str) -> usize {
    let Some(needle) = needle(query) else { return 0 };
    let slides: Vec<u32> = {
        let mut s: Vec<u32> = find(pres, query, usize::MAX).into_iter().map(|h| h.slide).collect();
        s.dedup();
        s
    };
    let mut n = 0;
    for index in slides {
        let Some(slide) = pres.slides.get_mut(index as usize) else { continue };
        let slide = Arc::make_mut(slide);
        n += replace_in_shapes(&mut slide.shapes, &needle, with);
        n += replace_in(&mut slide.notes, &needle, with);
    }
    n
}
