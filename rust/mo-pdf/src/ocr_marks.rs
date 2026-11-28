//! Finding what to black out among the words text recognition read on a scanned page (a page
//! without a text layer): the words are joined into lines of text, searched as a page's text is
//! (Turkish dotted and dotless i, accents and case ignored; ID numbers, IBANs, phone numbers and
//! e-mail addresses found by their shape), and each find becomes the boxes of the words it
//! touches, one box a line, a little larger than the letters (recognition boxes hug the ink).

use std::ops::Range;

use crate::text::{self, Sensitive};

/// How much a box grows on each side, as a share of its height: recognition boxes hug the ink,
/// and a letter's anti-aliased edge or a descender cut off would still show.
const PAD: f64 = 0.2;
/// The least a box grows on each side (a fraction of the page): about 1 pt on A4.
const MIN_PAD: f64 = 0.0015;
/// Search terms at least this long (folded) also match with one letter read wrong.
const FUZZY_FROM: usize = 6;

/// The finds of `kinds` and `terms` among `words` (text and box, fractions of the page, in
/// reading order): for each find, its boxes (left, top, right, bottom), one a line it spans.
pub(crate) fn find(words: &[(String, [f64; 4])], kinds: &[Sensitive], terms: &[String]) -> Vec<Vec<[f64; 4]>> {
    let words: Vec<(&str, [f64; 4])> = words
        .iter()
        .map(|(t, r)| (t.trim(), *r))
        .filter(|(t, r)| !t.is_empty() && r.iter().all(|v| v.is_finite()) && r[2] > r[0] && r[3] > r[1])
        .collect();
    if words.is_empty() {
        return Vec::new();
    }
    let (chars, owner, line_of) = joined(&words);
    let mut ranges: Vec<Range<usize>> = kinds.iter().flat_map(|k| text::find_sensitive(*k, &chars)).collect();
    // A name may run on to the next line: words searched for match across line breaks.
    let flat: Vec<char> = chars.iter().map(|c| if *c == '\n' { ' ' } else { *c }).collect();
    for term in terms.iter().map(|t| t.trim()).filter(|t| !t.is_empty()) {
        let exact = text::find_folded(&flat, term);
        let near = near_matches(&flat, term, &exact);
        ranges.extend(exact);
        ranges.extend(near);
    }
    ranges.sort_by_key(|r| (r.start, std::cmp::Reverse(r.end)));
    let mut merged: Vec<Range<usize>> = Vec::new();
    for r in ranges {
        match merged.last_mut() {
            Some(last) if r.start < last.end => last.end = last.end.max(r.end),
            _ => merged.push(r),
        }
    }
    merged
        .into_iter()
        .filter_map(|r| {
            let mut touched: Vec<usize> = owner[r].iter().flatten().copied().collect();
            touched.dedup();
            let mut boxes: Vec<(usize, [f64; 4])> = Vec::new();
            for w in touched {
                let b = words[w].1;
                match boxes.last_mut() {
                    Some((line, u)) if *line == line_of[w] => *u = [u[0].min(b[0]), u[1].min(b[1]), u[2].max(b[2]), u[3].max(b[3])],
                    _ => boxes.push((line_of[w], b)),
                }
            }
            let rects: Vec<[f64; 4]> = boxes.into_iter().map(|(_, b)| padded(b)).collect();
            (!rects.is_empty()).then_some(rects)
        })
        .collect()
}

/// `b` grown by [`PAD`] of its height on each side, within the page.
fn padded(b: [f64; 4]) -> [f64; 4] {
    let pad = ((b[3] - b[1]) * PAD).max(MIN_PAD);
    [(b[0] - pad).max(0.0), (b[1] - pad).max(0.0), (b[2] + pad).min(1.0), (b[3] + pad).min(1.0)]
}

/// The words as text: words of a line apart by a space, lines by a line break. With each char,
/// the word it belongs to (none for the breaks), and each word's line.
fn joined(words: &[(&str, [f64; 4])]) -> (Vec<char>, Vec<Option<usize>>, Vec<usize>) {
    let mut chars = Vec::new();
    let mut owner = Vec::new();
    let mut line_of = Vec::with_capacity(words.len());
    let mut line = 0usize;
    for (i, (t, b)) in words.iter().enumerate() {
        if i > 0 {
            let p = words[i - 1].1;
            let mid = (b[1] + b[3]) / 2.0;
            // A new line: this word's middle is outside the last one's height, or it starts
            // back at the left.
            let new_line = mid < p[1] || mid > p[3] || b[0] < p[0];
            if new_line {
                line += 1;
            }
            chars.push(if new_line { '\n' } else { ' ' });
            owner.push(None);
        }
        for c in t.chars() {
            chars.push(c);
            owner.push(Some(i));
        }
        line_of.push(line);
    }
    (chars, owner, line_of)
}

/// Places where a long `term` occurs with one letter read wrong ("Yi1maz" for "Yılmaz"), not
/// overlapping `exact` finds; only letters may differ, so numbers are never matched loosely.
fn near_matches(chars: &[char], term: &str, exact: &[Range<usize>]) -> Vec<Range<usize>> {
    let q: Vec<char> = term.chars().map(text::fold).collect();
    if q.len() < FUZZY_FROM || q.iter().any(|c| c.is_ascii_digit()) {
        return Vec::new();
    }
    let t: Vec<char> = chars.iter().map(|c| text::fold(*c)).collect();
    let mut out: Vec<Range<usize>> = Vec::new();
    let mut i = 0;
    while i + q.len() <= t.len() {
        let window = &t[i..i + q.len()];
        let differ = window.iter().zip(&q).filter(|(a, b)| a != b).count();
        let whole = window.iter().all(|c| !c.is_whitespace());
        let r = i..i + q.len();
        if differ == 1 && whole && !exact.iter().any(|e| e.start < r.end && r.start < e.end) {
            out.push(r);
            i += q.len();
        } else {
            i += 1;
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn w(t: &str, l: f64, top: f64, r: f64, b: f64) -> (String, [f64; 4]) {
        (t.to_string(), [l, top, r, b])
    }

    fn page() -> Vec<(String, [f64; 4])> {
        vec![
            w("Adı:", 0.10, 0.10, 0.18, 0.12),
            w("ŞULE", 0.20, 0.10, 0.30, 0.12),
            w("YILMAZ", 0.32, 0.10, 0.45, 0.12),
            w("T.C.", 0.10, 0.15, 0.16, 0.17),
            w("Kimlik:", 0.17, 0.15, 0.27, 0.17),
            w("10000000146", 0.28, 0.15, 0.45, 0.17),
            w("IBAN:", 0.10, 0.20, 0.18, 0.22),
            w("TR33", 0.20, 0.20, 0.26, 0.22),
            w("0006", 0.27, 0.20, 0.33, 0.22),
            w("1005", 0.34, 0.20, 0.40, 0.22),
            w("1978", 0.41, 0.20, 0.47, 0.22),
            w("6457", 0.48, 0.20, 0.54, 0.22),
            w("8413", 0.55, 0.20, 0.61, 0.22),
            w("26", 0.62, 0.20, 0.65, 0.22),
        ]
    }

    #[test]
    fn a_name_is_found_ignoring_turkish_case_and_dots() {
        let hits = find(&page(), &[], &["şule yılmaz".to_string()]);
        assert_eq!(hits.len(), 1);
        let r = hits[0][0];
        // Both words, padded a fifth of their height.
        assert!((r[0] - 0.196).abs() < 1e-9 && (r[2] - 0.454).abs() < 1e-9, "{r:?}");
        assert!(r[1] < 0.10 && r[3] > 0.12);
        // "Sule" without the cedilla and "yilmaz" with a dotted i match too.
        assert_eq!(find(&page(), &[], &["Sule".to_string()]).len(), 1);
        assert_eq!(find(&page(), &[], &["yilmaz".to_string()]).len(), 1);
    }

    #[test]
    fn ids_and_ibans_are_found_across_words() {
        let hits = find(&page(), &[Sensitive::TurkishId, Sensitive::Iban], &[]);
        assert_eq!(hits.len(), 2, "{hits:?}");
        // The IBAN spans its seven groups.
        let iban = hits[1][0];
        assert!(iban[0] < 0.20 && iban[2] > 0.65, "{iban:?}");
        // The label before it stays.
        assert!(iban[0] > 0.18);
    }

    #[test]
    fn a_find_on_two_lines_gets_a_box_on_each() {
        let words = vec![w("Ayşe", 0.70, 0.10, 0.80, 0.12), w("Demir", 0.10, 0.13, 0.20, 0.15)];
        let hits = find(&words, &[], &["ayşe demir".to_string()]);
        assert_eq!(hits.len(), 1);
        assert_eq!(hits[0].len(), 2);
    }

    #[test]
    fn one_letter_read_wrong_still_matches_a_long_name() {
        let words = vec![w("Yi1maz", 0.1, 0.1, 0.2, 0.12), w("1000000014", 0.3, 0.1, 0.4, 0.12)];
        assert_eq!(find(&words, &[], &["Yılmaz".to_string()]).len(), 1);
        // Never numbers, and never short words.
        assert!(find(&words, &[], &["10000000146".to_string()]).is_empty());
        assert!(find(&[w("Ali", 0.1, 0.1, 0.2, 0.12)], &[], &["Alp".to_string()]).is_empty());
    }

    #[test]
    fn boxes_stay_on_the_page() {
        let hits = find(&[w("Gizli", 0.0, 0.0, 0.1, 0.05)], &[], &["gizli".to_string()]);
        assert_eq!(hits[0][0][0], 0.0);
        assert_eq!(hits[0][0][1], 0.0);
        assert!(find(&[w("x", f64::NAN, 0.0, 0.1, 0.1)], &[], &["x".to_string()]).is_empty());
    }
}
