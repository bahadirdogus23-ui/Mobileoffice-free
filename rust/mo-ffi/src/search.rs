//! Searching inside documents (VIZYON #7): the words of a file, read with the engine that opens
//! it, and a Turkish-aware folding for matching them. Nothing here writes a file.
//!
//! Folding: [`search_fold`] lower-cases with Turkish rules (`İ` → `i`, `I` → `ı`), then lets the
//! dotless and accented letters match their plain forms (`ı`/`i`, `ş`/`s`, `ğ`/`g`, `ü`/`u`,
//! `ö`/`o`, `ç`/`c`, `â`/`a`…), so "sirket" finds "Şirket" and "ISTANBUL" finds "İstanbul".
//! Combining accents (decomposed text) are dropped, so they never hide a word.

use std::panic::{AssertUnwindSafe, catch_unwind};

use mo_deck::DeckDoc;
use mo_grid::GridDoc;
use mo_pdf::PdfDoc;
use mo_word::WordDoc;

use crate::MoError;

/// The most characters [`document_text`] returns, whatever the caller asks for (about 2 MB of
/// Turkish text).
pub const MAX_SEARCH_CHARS: u32 = 2_000_000;

/// The words of a document (`name` says its kind by its extension), for searching inside files:
/// at most `max_chars` characters (and never more than [`MAX_SEARCH_CHARS`]), read with the engine
/// that opens it. A file no engine can read is an error, never a panic. Opening never writes.
#[uniffi::export]
pub fn document_text(name: String, bytes: Vec<u8>, max_chars: u32) -> Result<String, MoError> {
    let max = max_chars.min(MAX_SEARCH_CHARS) as usize;
    match catch_unwind(AssertUnwindSafe(|| extract(&name, bytes, max))) {
        Ok(r) => r,
        Err(_) => Err(MoError::Open(format!("could not read the words of {name}"))),
    }
}

/// [`document_text`] for the file behind `fd`, a descriptor the app opened for reading (Android's
/// `ParcelFileDescriptor` for a content URI), so the file's bytes never sit in the Java heap. The
/// caller keeps and closes its descriptor; nothing is written.
#[uniffi::export]
pub fn document_text_fd(name: String, fd: i32, max_chars: u32) -> Result<String, MoError> {
    document_text(name, crate::fd_io::read(fd)?, max_chars)
}

/// Collects text up to a number of characters; [`Collector::full`] says when to stop reading.
struct Collector {
    out: String,
    chars: usize,
    max: usize,
}

impl Collector {
    fn push(&mut self, s: &str) {
        if self.full() {
            return;
        }
        for c in s.chars() {
            if self.chars >= self.max {
                return;
            }
            self.out.push(c);
            self.chars += 1;
        }
        if self.chars < self.max {
            self.out.push('\n');
            self.chars += 1;
        }
    }

    fn full(&self) -> bool {
        self.chars >= self.max
    }
}

fn extract(name: &str, bytes: Vec<u8>, max: usize) -> Result<String, MoError> {
    let ext = name.rsplit('.').next().unwrap_or("").to_ascii_lowercase();
    let mut text = Collector { out: String::new(), chars: 0, max };
    match ext.as_str() {
        "pdf" => {
            let mut doc = PdfDoc::open(bytes, None)?;
            for p in 0..doc.page_count()?.min(2000) {
                if text.full() {
                    break;
                }
                // A damaged page does not hide the words of the others.
                if let Ok(t) = doc.page_text(p) {
                    text.push(&t);
                }
            }
        }
        "xlsx" | "xlsm" | "xltx" | "xltm" | "xls" | "xlsb" | "ods" | "csv" | "tsv" => {
            let doc = GridDoc::open(name, &bytes, None)?;
            for (i, sheet) in doc.sheet_names().iter().enumerate() {
                if text.full() {
                    break;
                }
                text.push(sheet);
                let size = doc.used_size(i as u32)?;
                let rows = size.rows.min(200_000 / size.cols.max(1));
                for t in doc.cell_texts(i as u32, 0, 0, rows, size.cols)? {
                    if text.full() {
                        break;
                    }
                    if !t.is_empty() {
                        text.push(&t);
                    }
                }
            }
        }
        "pptx" | "ppsx" | "potx" | "ppt" | "pps" | "odp" => {
            let doc = DeckDoc::open(&bytes)?;
            for s in 0..doc.slide_count() {
                if text.full() {
                    break;
                }
                for t in doc.text_shapes(s)? {
                    text.push(&t.text);
                }
            }
        }
        "txt" | "log" | "json" | "xml" | "ini" | "md" | "srt" | "vtt" | "yaml" | "yml" | "sql" => text.push(&mo_word::plain_text(&bytes)),
        // DOCX, DOC, ODT, RTF, UDF, HTML, EPUB, e-mail, vCard… whatever WordCraft opens.
        _ => {
            let doc = WordDoc::open(name, &bytes, None)?;
            for t in doc.page_texts() {
                if text.full() {
                    break;
                }
                text.push(&t);
            }
        }
    }
    Ok(text.out)
}

/// One letter lower-cased with Turkish rules: `İ` → `i`, `I` → `ı`. Always one letter (the rare
/// letters whose lower case is longer keep the first), so folded text lines up with the original.
fn turkish_lower(c: char) -> char {
    match c {
        'I' => 'ı',
        'İ' => 'i',
        c if c.is_ascii() => c.to_ascii_lowercase(),
        c => c.to_lowercase().next().unwrap_or(c),
    }
}

/// A lower-case letter without its accent, `ı` as `i`; None for a combining accent (dropped).
fn plain(c: char) -> Option<char> {
    Some(match c {
        '\u{300}'..='\u{36f}' => return None,
        'ı' => 'i',
        'à' | 'á' | 'â' | 'ã' | 'ä' | 'å' | 'ā' | 'ă' | 'ą' => 'a',
        'ç' | 'ć' | 'ĉ' | 'ċ' | 'č' => 'c',
        'ď' | 'đ' => 'd',
        'è' | 'é' | 'ê' | 'ë' | 'ē' | 'ĕ' | 'ė' | 'ę' | 'ě' => 'e',
        'ĝ' | 'ğ' | 'ġ' | 'ģ' => 'g',
        'ĥ' | 'ħ' => 'h',
        'ì' | 'í' | 'î' | 'ï' | 'ĩ' | 'ī' | 'ĭ' | 'į' => 'i',
        'ĵ' => 'j',
        'ķ' => 'k',
        'ĺ' | 'ļ' | 'ľ' | 'ŀ' | 'ł' => 'l',
        'ñ' | 'ń' | 'ņ' | 'ň' => 'n',
        'ò' | 'ó' | 'ô' | 'õ' | 'ö' | 'ø' | 'ō' | 'ŏ' | 'ő' => 'o',
        'ŕ' | 'ŗ' | 'ř' => 'r',
        'ś' | 'ŝ' | 'ş' | 'š' | 'ș' => 's',
        'ţ' | 'ť' | 'ŧ' | 'ț' => 't',
        'ù' | 'ú' | 'û' | 'ü' | 'ũ' | 'ū' | 'ŭ' | 'ů' | 'ű' | 'ų' => 'u',
        'ŵ' => 'w',
        'ý' | 'ÿ' | 'ŷ' => 'y',
        'ź' | 'ż' | 'ž' => 'z',
        // Typographic apostrophes and dashes match the plain ones people type.
        '\u{2018}' | '\u{2019}' | '\u{02bc}' => '\'',
        '\u{2010}' | '\u{2011}' | '\u{2013}' | '\u{2014}' => '-',
        '\u{a0}' => ' ',
        c => c,
    })
}

/// `text` lower-cased with Turkish rules: "İSTANBUL ILICA" → "istanbul ılıca".
#[uniffi::export]
pub fn turkish_lowercase(text: String) -> String {
    text.chars().map(turkish_lower).collect()
}

/// The form of `text` searches compare: Turkish lower case, then accents and the dotless `ı`
/// dropped ("Şirket", "ŞİRKET", "şırket" and "sirket" all fold to "sirket").
#[uniffi::export]
pub fn search_fold(text: String) -> String {
    fold(&text, true).0
}

/// `text` folded (strictly: Turkish lower case only; loosely: [`search_fold`]), with each folded
/// byte's offset in `text`, and one more entry for the end. A run of white space (a line break,
/// a tab, two spaces) folds to one space, so a phrase is found across a line break.
fn fold(text: &str, loose: bool) -> (String, Vec<usize>) {
    let mut out = String::with_capacity(text.len());
    let mut at = Vec::with_capacity(text.len() + 1);
    let mut space = false;
    for (i, c) in text.char_indices() {
        let lower = turkish_lower(c);
        let Some(mut f) = (if loose { plain(lower) } else { Some(lower) }) else { continue };
        if f.is_whitespace() {
            if space {
                continue;
            }
            f = ' ';
        }
        space = f == ' ';
        for _ in 0..f.len_utf8() {
            at.push(i);
        }
        out.push(f);
    }
    at.push(text.len());
    (out, at)
}

/// Where `query` is found in a document's text, with a little of the text around it, for the
/// result list: `before` + `matched` + `after` is the line shown, `matched` highlighted.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct SearchSnippet {
    pub before: String,
    /// The words as they are written in the document ("Şirket" for the query "sirket").
    pub matched: String,
    pub after: String,
    /// The text has the query with its own letters (only the case differs, Turkish rules); false
    /// when only the accent-free match found it. Results that are exact come first.
    pub exact: bool,
}

/// The first place `text` contains `query` (an exact match, Turkish case aside, is preferred to
/// an accent-free one), with about `context` characters on each side cut at a word; None when
/// it does not contain it or the query has fewer than one letter.
#[uniffi::export]
pub fn search_snippet(text: String, query: String, context: u32) -> Option<SearchSnippet> {
    let query = query.trim();
    if query.is_empty() {
        return None;
    }
    let found = |loose: bool| {
        let (needle, _) = fold(query, loose);
        if needle.is_empty() {
            return None;
        }
        let (hay, at) = fold(&text, loose);
        let start = hay.find(&needle)?;
        let end = start + needle.len();
        // The end is the start of the folded letter after the match (or the end of the text).
        Some((at[start], at[end]))
    };
    let (start, end, exact) = match found(false) {
        Some((s, e)) => (s, e, true),
        None => {
            let (s, e) = found(true)?;
            (s, e, false)
        }
    };
    let (from, to) = bounds(&text, start, end, context as usize);
    let before = &text[..start];
    let after = &text[end..];
    let (from, to) = (from, to - end);
    let flat = |s: &str| s.split_whitespace().collect::<Vec<_>>().join(" ");
    let mut b = flat(&before[from..]);
    if before[from..].ends_with(char::is_whitespace) && !b.is_empty() {
        b.push(' ');
    }
    if from > 0 {
        b.insert(0, '…');
    }
    let mut a = flat(&after[..to]);
    if after[..to].starts_with(char::is_whitespace) && !a.is_empty() {
        a.insert(0, ' ');
    }
    if to < after.len() {
        a.push('…');
    }
    Some(SearchSnippet { before: b, matched: flat(&text[start..end]), after: a, exact })
}

/// The terms of a search: each word on its own, or a "quoted phrase" kept whole (straight or
/// typographic quotes; an unclosed quote runs to the end). Also says whether any were quoted.
fn split_query(query: &str) -> (Vec<String>, bool) {
    let mut terms = Vec::new();
    let mut current = String::new();
    let mut quoted = false;
    let mut any_quote = false;
    let push = |current: &mut String, terms: &mut Vec<String>| {
        let t = current.split_whitespace().collect::<Vec<_>>().join(" ");
        if !t.is_empty() {
            terms.push(t);
        }
        current.clear();
    };
    for c in query.chars() {
        match c {
            '"' | '\u{201c}' | '\u{201d}' | '\u{201e}' | '\u{ab}' | '\u{bb}' => {
                push(&mut current, &mut terms);
                quoted = !quoted;
                any_quote = true;
            }
            c if c.is_whitespace() && !quoted => push(&mut current, &mut terms),
            c => current.push(c),
        }
    }
    push(&mut current, &mut terms);
    (terms, any_quote)
}

/// The most terms a query is matched with; further words are ignored.
const MAX_TERMS: usize = 16;
/// The most places kept per term for picking the passages shown (all of them are counted).
const MAX_PLACES: usize = 4000;
/// Words at most this many bytes apart (about a sentence) are "close together".
const NEAR: usize = 120;

/// A search term folded: `loose` as [`search_fold`] writes it, `strict` only lower-cased with
/// Turkish rules (for telling exact matches).
struct Term {
    loose: String,
    strict: String,
}

/// The terms of `query` (see [`search_terms`]) and, for two or more unquoted words, the whole
/// query as a phrase, which ranks first when the text has it.
fn parse_query(query: &str) -> (Vec<Term>, Option<Term>) {
    let (raw, any_quote) = split_query(query);
    let term = |t: &str| Term { loose: fold(t, true).0.trim().to_string(), strict: fold(t, false).0.trim().to_string() };
    let mut terms: Vec<Term> = Vec::new();
    for t in raw.iter().map(|t| term(t)) {
        if !t.loose.is_empty() && !terms.iter().any(|u| u.loose == t.loose) && terms.len() < MAX_TERMS {
            terms.push(t);
        }
    }
    let phrase = (!any_quote && terms.len() >= 2).then(|| term(&raw.join(" ")));
    (terms, phrase)
}

/// The folded terms of a search, as [`search_fold`] writes them: every word of `query` on its
/// own, a "quoted phrase" whole, repeats dropped. A text matches when its folded form has all
/// of them ("ankara şirket" → ["ankara", "sirket"]; "\"Ankara Şubesi\" kira" → ["ankara subesi", "kira"]).
#[uniffi::export]
pub fn search_terms(query: String) -> Vec<String> {
    parse_query(&query).0.into_iter().map(|t| t.loose).collect()
}

/// One piece of a passage shown in the results; the words found are highlighted.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct SearchPart {
    pub text: String,
    pub highlight: bool,
}

/// A little of the text around some of the words found, written as in the document.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct SearchPassage {
    pub parts: Vec<SearchPart>,
}

/// How a document's text matches a search ([`search_matches`]).
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct SearchMatches {
    /// How many times the terms appear in the text (a quoted phrase is one term).
    pub count: u32,
    /// 0: the query is in the text as written (one word, or all the words in order as a
    /// phrase); 1: all its words close together (about a sentence); 2: farther apart.
    pub rank: u32,
    /// Every term appears with its own letters somewhere (only the case differs, Turkish
    /// rules); false when some were only found without their accents.
    pub exact: bool,
    /// The best places, best first; each holds as many of the words as it can.
    pub passages: Vec<SearchPassage>,
    /// What to look for when the document is opened, as the document writes it: the first
    /// highlighted words of the best passage (the phrase, when it is there).
    pub find: String,
}

/// One place a term (or the whole phrase: `term` == the number of terms) was found, in bytes.
struct Place {
    start: usize,
    end: usize,
    term: usize,
    exact: bool,
}

/// Whether `text` has every term of `query` (Turkish case, accents and ı/i folded; a "quoted
/// phrase" as one term, the other words anywhere and in any order), and how: how many times,
/// how well (the exact phrase first, then all words close together, then the rest) and up to
/// `max_passages` passages with about `context` characters around the words, each holding as
/// many of the words as it can, all of them highlighted. None when a term is missing or the
/// query has no letters.
#[uniffi::export]
pub fn search_matches(text: String, query: String, context: u32, max_passages: u32) -> Option<SearchMatches> {
    let (terms, phrase) = parse_query(&query);
    if terms.is_empty() {
        return None;
    }
    let (hay, at) = fold(&text, true);
    let words = terms.len();
    let mut places = Vec::new();
    let mut count = 0u32;
    let mut exact_terms = vec![false; words];
    for (k, t) in terms.iter().chain(phrase.iter()).enumerate() {
        let mut found = 0usize;
        for (s, _) in hay.match_indices(t.loose.as_str()) {
            found += 1;
            if found > MAX_PLACES {
                continue;
            }
            let (start, end) = (at[s], at[s + t.loose.len()]);
            let exact = fold(&text[start..end], false).0.trim() == t.strict;
            if k < words {
                exact_terms[k] |= exact;
            }
            places.push(Place { start, end, term: k, exact });
        }
        if k < words {
            if found == 0 {
                return None;
            }
            count = count.saturating_add(u32::try_from(found).unwrap_or(u32::MAX));
        }
    }
    places.sort_by_key(|p| (p.start, p.term));
    let has_phrase = places.iter().any(|p| p.term == words);
    // For each place, the window of places from it spanning at most NEAR bytes, scored by how
    // many of the words it holds, then whether it holds the phrase, then how many exact places.
    let mut windows = Vec::with_capacity(places.len());
    let mut held = vec![0usize; words + 1];
    let (mut j, mut exacts) = (0usize, 0usize);
    for i in 0..places.len() {
        // A place longer than NEAR (a long phrase) still makes a window of its own.
        while j < places.len() && (j == i || places[j].end.saturating_sub(places[i].start) <= NEAR) {
            held[places[j].term] += 1;
            exacts += usize::from(places[j].exact);
            j += 1;
        }
        let phrase_in = held[words] > 0;
        let covered = if phrase_in { words } else { held[..words].iter().filter(|&&n| n > 0).count() };
        windows.push((covered, phrase_in, exacts, i, j));
        held[places[i].term] -= 1;
        exacts -= usize::from(places[i].exact);
    }
    let best_cover = windows.iter().map(|w| w.0).max().unwrap_or(0);
    let rank = if has_phrase || (words == 1 && phrase.is_none()) {
        0
    } else if best_cover == words {
        1
    } else {
        2
    };
    // The best windows first; earlier ones among equals.
    windows.sort_by(|a, b| (b.0, b.1, b.2).cmp(&(a.0, a.1, a.2)).then(a.3.cmp(&b.3)));
    let context = context as usize;
    let mut shown: Vec<(usize, usize)> = Vec::new();
    let mut passages = Vec::new();
    for &(_, _, _, i, end) in &windows {
        if passages.len() >= max_passages.max(1) as usize {
            break;
        }
        let start = places[i].start;
        let stop = places[i..end].iter().map(|p| p.end).max().unwrap_or(start);
        let (from, to) = bounds(&text, start, stop, context);
        // Passages never show the same text twice.
        if shown.iter().any(|&(f, t)| from < t && f < to) {
            continue;
        }
        shown.push((from, to));
        let mut marks: Vec<(usize, usize)> = places.iter().filter(|p| p.start >= from && p.end <= to).map(|p| (p.start, p.end)).collect();
        marks.sort_unstable();
        let mut merged: Vec<(usize, usize)> = Vec::new();
        for (s, e) in marks {
            match merged.last_mut() {
                Some(last) if s <= last.1 => last.1 = last.1.max(e),
                _ => merged.push((s, e)),
            }
        }
        passages.push(SearchPassage { parts: passage(&text, from, to, &merged) });
    }
    let find = passages
        .first()
        .and_then(|p| p.parts.iter().find(|part| part.highlight))
        .map(|part| part.text.trim().to_string())
        .unwrap_or_default();
    Some(SearchMatches { count, rank, exact: exact_terms.iter().all(|&e| e), passages, find })
}

/// `text[from..to]` as pieces with `marks` (sorted, apart) highlighted, white space shown as one
/// space, and "…" where the text goes on.
fn passage(text: &str, from: usize, to: usize, marks: &[(usize, usize)]) -> Vec<SearchPart> {
    let mut parts: Vec<SearchPart> = Vec::new();
    let mut add = |s: &str, highlight: bool| match parts.last_mut() {
        Some(last) if last.highlight == highlight => last.text.push_str(s),
        _ => parts.push(SearchPart { text: s.to_string(), highlight }),
    };
    if from > 0 {
        add("…", false);
    }
    let marked = |i: usize| marks.iter().any(|&(s, e)| s <= i && i < e);
    let mut space: Option<bool> = None;
    let mut started = false;
    for (off, c) in text[from..to].char_indices() {
        let i = from + off;
        if c.is_whitespace() {
            if started && space.is_none() {
                space = Some(marked(i));
            }
            continue;
        }
        let hl = marked(i);
        // A space inside a highlighted phrase stays highlighted.
        if let Some(s) = space.take() {
            add(" ", s && hl);
        }
        add(c.encode_utf8(&mut [0u8; 4]), hl);
        started = true;
    }
    if to < text.len() {
        add("…", false);
    }
    parts
}

/// Where the text shown around `start..end` begins and ends: about `context` characters on each
/// side, cut at a word.
fn bounds(text: &str, start: usize, end: usize, context: usize) -> (usize, usize) {
    let before = &text[..start];
    let after = &text[end..];
    let mut from = before.char_indices().rev().nth(context.saturating_sub(1)).map_or(0, |(i, _)| i);
    // Start at a word: after the first space in the part shown, when there is one.
    if from > 0
        && !before[..from].ends_with(char::is_whitespace)
        && let Some(sp) = before[from..].find(char::is_whitespace)
    {
        from += sp + before[from..][sp..].chars().next().map_or(0, char::len_utf8);
    }
    let mut to = after.char_indices().nth(context).map_or(after.len(), |(i, _)| i);
    if to < after.len()
        && !after[to..].starts_with(char::is_whitespace)
        && let Some(sp) = after[..to].rfind(char::is_whitespace)
    {
        to = sp;
    }
    (from, end + to)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::templates::template_document;

    #[test]
    fn turkish_case_rules() {
        assert_eq!(turkish_lowercase("İSTANBUL ILICA Çağ".into()), "istanbul ılıca çağ");
        assert_eq!(search_fold("ŞİRKET".into()), "sirket");
        assert_eq!(search_fold("Şirket".into()), "sirket");
        assert_eq!(search_fold("şırket".into()), "sirket");
        assert_eq!(search_fold("IĞDIR Üsküdar Ödeme".into()), "igdir uskudar odeme");
        assert_eq!(search_fold("Kâğıt".into()), "kagit");
        // Decomposed letters (s + combining cedilla) fold the same as composed ones.
        assert_eq!(search_fold("S\u{327}irket".into()), "sirket");
        assert_eq!(search_fold("Ankara’da".into()), "ankara'da");
    }

    #[test]
    fn snippet_finds_turkish_words_without_accents() {
        let text = "Bu sözleşme ile ŞİRKETİMİZ, kiracıya\nbildirir. Başka bir satır daha var burada.";
        let s = search_snippet(text.into(), "sirketimiz".into(), 20).unwrap();
        assert_eq!(s.matched, "ŞİRKETİMİZ");
        assert!(!s.exact);
        assert!(s.before.ends_with("ile "), "{s:?}");
        assert!(s.after.starts_with(", kiracıya bildirir"), "{s:?}");
        assert!(s.after.ends_with('…'));
        // Turkish case alone is an exact match: "istanbul" is "İSTANBUL" in Turkish.
        let s = search_snippet("Merkez: İSTANBUL".into(), "istanbul".into(), 40).unwrap();
        assert!(s.exact);
        assert_eq!((s.before.as_str(), s.matched.as_str(), s.after.as_str()), ("Merkez: ", "İSTANBUL", ""));
        // An exact match later in the text wins over an accent-free one earlier.
        let s = search_snippet("Isık yandı. Sonra ışık söndü.".into(), "ışık".into(), 40).unwrap();
        assert!(s.exact);
        assert_eq!(s.matched, "ışık");
        assert!(search_snippet("Ankara".into(), "izmir".into(), 10).is_none());
        assert!(search_snippet("Ankara".into(), "  ".into(), 10).is_none());
        // Decomposed accents in the document do not hide or split the word.
        let s = search_snippet("Yeni s\u{327}irket kuruldu".into(), "Şirket".into(), 3).unwrap();
        assert_eq!(s.matched, "s\u{327}irket");
    }

    #[test]
    fn snippet_cuts_long_text_at_words() {
        let text = format!("{} ödeme {}", "kelime ".repeat(200), "sonra ".repeat(200));
        let s = search_snippet(text, "ODEME".into(), 30).unwrap();
        assert_eq!(s.matched, "ödeme");
        assert!(s.before.starts_with('…') && s.after.ends_with('…'), "{s:?}");
        assert!(s.before.chars().count() <= 32 && s.after.chars().count() <= 32, "{s:?}");
        assert!(!s.before.contains("…kel ") && s.before.contains("kelime"), "{s:?}");
    }

    /// A passage as text, the highlighted pieces in [brackets].
    fn shown(p: &SearchPassage) -> String {
        p.parts.iter().map(|x| if x.highlight { format!("[{}]", x.text) } else { x.text.clone() }).collect()
    }

    fn matches(text: &str, query: &str) -> Option<SearchMatches> {
        search_matches(text.into(), query.into(), 40, 3)
    }

    #[test]
    fn query_terms() {
        assert_eq!(search_terms("ankara  şirket".into()), ["ankara", "sirket"]);
        assert_eq!(search_terms("\"Ankara Şubesi\" kira".into()), ["ankara subesi", "kira"]);
        assert_eq!(search_terms("“İLK  sözleşme” ılık".into()), ["ilk sozlesme", "ilik"]);
        // Repeats and words without letters go; an unclosed quote runs to the end.
        assert_eq!(search_terms("Ankara ANKARA - \"kira bedeli".into()), ["ankara", "-", "kira bedeli"]);
        assert!(search_terms("  \"\" ".into()).is_empty());
        // White space folds to one space, so a phrase is found across a line break.
        assert_eq!(search_fold("Ankara\n\n  Şubesi\t".into()), "ankara subesi ");
    }

    #[test]
    fn every_word_in_any_order() {
        let m = matches("Şirketin Ankara şubesi kiralandı.", "ankara şirket").unwrap();
        assert_eq!(m.rank, 1, "{m:?}");
        assert!(m.exact, "Turkish case only: {m:?}");
        assert_eq!(m.count, 2);
        assert_eq!(m.passages.len(), 1);
        assert_eq!(shown(&m.passages[0]), "[Şirket]in [Ankara] şubesi kiralandı.");
        assert_eq!(m.find, "Şirket");
        // Without its cedilla "sirket" still matches, but not with the document's own letters.
        assert!(!matches("Şirketin Ankara şubesi", "ankara sirket").unwrap().exact);
        // A word missing: no match.
        assert!(matches("Şirketin Ankara şubesi", "ankara izmir").is_none());
        // The words in order are the phrase: rank 0, highlighted as one piece.
        let m = matches("Merkez: ANKARA ŞİRKET binası", "ankara şirket").unwrap();
        assert_eq!(m.rank, 0);
        assert!(m.exact, "Turkish case only: {m:?}");
        assert_eq!(shown(&m.passages[0]), "Merkez: [ANKARA ŞİRKET] binası");
        assert_eq!(m.find, "ANKARA ŞİRKET");
        // Across a line break too.
        assert_eq!(matches("ankara\nşirket", "Ankara Şirket").unwrap().rank, 0);
        // Far apart: rank 2, and each passage shows the words it can.
        let far = format!("Ankara {} şirket", "dolgu ".repeat(60));
        let m = matches(&far, "şirket ankara").unwrap();
        assert_eq!(m.rank, 2);
        assert!(m.exact);
        assert_eq!(m.passages.len(), 2, "{m:?}");
        assert!(shown(&m.passages[0]).starts_with("[Ankara] dolgu"), "{m:?}");
        assert!(shown(&m.passages[1]).ends_with("dolgu [şirket]"), "{m:?}");
    }

    #[test]
    fn turkish_dotted_and_dotless_i() {
        // "ISPARTA" is "ısparta" in Turkish and "ILICA" is "ılıca": both exact.
        let m = matches("Isparta'daki ILICA otelleri", "ılıca ISPARTA").unwrap();
        assert!(m.exact, "{m:?}");
        assert_eq!(m.rank, 1);
        assert_eq!(shown(&m.passages[0]), "[Isparta]'daki [ILICA] otelleri");
        // "subesi" finds "ŞUBESİ" without its cedilla; the dotless "ı" finds the dotted "İ".
        let m = matches("İSTANBUL ŞUBESİ", "istanbul subesi").unwrap();
        assert_eq!(m.rank, 0);
        assert!(!m.exact);
        assert!(matches("İSTANBUL", "ıstanbul").is_some());
    }

    #[test]
    fn quoted_phrase_stays_a_phrase() {
        assert!(matches("Şirketin Ankara şubesi", "\"ankara şirket\"").is_none());
        let m = matches("Kira: Ankara Şubesi.\nAnkara merkez, şubesi yok.", "\"ankara şubesi\"").unwrap();
        assert_eq!((m.rank, m.count), (0, 1));
        assert_eq!(m.find, "Ankara Şubesi");
        // A phrase with other words: the phrase anywhere, the words anywhere.
        let m = matches("Ankara Şubesi açıldı. Uzun bir aradan sonra bedel ödendi.", "bedel \"ankara şubesi\"").unwrap();
        assert_eq!(m.rank, 1);
        assert_eq!(shown(&m.passages[0]), "[Ankara Şubesi] açıldı. Uzun bir aradan sonra [bedel] ödendi.");
    }

    #[test]
    fn counts_and_several_passages() {
        let filler = "boş söz ".repeat(30);
        let text = format!("Ödeme yapıldı. {filler} İkinci ödeme. {filler} Son ÖDEME ve fatura. {filler} ödeme");
        let m = search_matches(text.clone(), "odeme".into(), 20, 3).unwrap();
        assert_eq!(m.count, 4);
        assert_eq!(m.passages.len(), 3);
        assert!(!m.exact);
        for p in &m.passages {
            assert_eq!(p.parts.iter().filter(|x| x.highlight).count(), 1, "{}", shown(p));
        }
        // The passage holding the most words comes first, whatever its place in the text.
        let m = search_matches(text, "ödeme fatura".into(), 20, 3).unwrap();
        assert_eq!(m.rank, 1);
        assert_eq!(m.count, 5);
        assert!(shown(&m.passages[0]).contains("[ÖDEME] ve [fatura]"), "{m:?}");
        assert_eq!(m.find, "ÖDEME");
        // Overlapping words are highlighted once, and passages never repeat text.
        let m = matches("Ankara'da ankaralı bir şirket", "an ankara").unwrap();
        assert_eq!(m.passages.len(), 1);
        assert_eq!(shown(&m.passages[0]), "[Ankara]'da [ankara]lı bir şirket");
        assert_eq!(m.count, 4);
        assert!(matches("Ankara", "  ").is_none());
        assert!(matches("", "a").is_none());
    }

    #[test]
    fn reads_every_word_processing_format() {
        let docx = template_document("dilekce".into()).unwrap();
        let word = WordDoc::open("a.docx", &docx, None).unwrap();
        for ext in ["docx", "odt", "rtf", "udf", "pdf"] {
            let bytes = if ext == "docx" { docx.clone() } else { word.export(&format!("a.{ext}")).unwrap() };
            let t = document_text(format!("Dilekçe.{}", ext.to_uppercase()), bytes, 100_000).unwrap();
            assert!(search_snippet(t.clone(), "arz ederim".into(), 10).is_some(), "{ext}: {t}");
        }
    }

    #[test]
    fn reads_sheets_and_slides() {
        let xlsx = template_document("butce".into()).unwrap();
        assert!(document_text("b.xlsx".into(), xlsx.clone(), 100_000).unwrap().contains("Market"));
        let grid = GridDoc::open("b.xlsx", &xlsx, None).unwrap();
        for ext in ["csv", "tsv"] {
            let t = document_text(format!("b.{ext}"), grid.save(&format!("b.{ext}")).unwrap(), 100_000).unwrap();
            assert!(t.contains("Market"), "{ext}: {t}");
        }
        let mut deck = DeckDoc::blank().unwrap();
        let pptx = deck.save("s.pptx").unwrap();
        // A blank deck has no words, but reading it works.
        assert!(document_text("s.pptx".into(), pptx, 1000).is_ok());
    }

    #[cfg(unix)]
    #[test]
    fn reads_through_a_descriptor() {
        use std::os::fd::AsRawFd;
        let path = std::env::temp_dir().join(format!("mo-ffi-search-{}.txt", std::process::id()));
        std::fs::write(&path, "Şirketin Ödeme planı").unwrap();
        let file = std::fs::File::open(&path).unwrap();
        let t = document_text_fd("a.txt".into(), file.as_raw_fd(), 1000).unwrap();
        assert!(search_snippet(t, "odeme".into(), 10).is_some());
        drop(file);
        std::fs::remove_file(path).unwrap();
        assert!(document_text_fd("a.txt".into(), -1, 1000).is_err());
    }

    #[test]
    fn caps_the_text_and_never_panics() {
        let long = "ğ".repeat(100).into_bytes();
        assert_eq!(document_text("x.txt".into(), long, 11).unwrap().chars().count(), 11);
        assert!(document_text("x.txt".into(), "a".repeat(10).into_bytes(), u32::MAX).is_ok());
        for name in ["a.pdf", "a.docx", "a.xlsx", "a.pptx", "a.udf", "a.odt", "a.rtf", "a.doc", "a.xls", "a.odp"] {
            for bytes in [Vec::new(), b"PK\x03\x04garbage".to_vec(), vec![0xff; 4096]] {
                // An error or some text, never a crash.
                let _ = document_text(name.into(), bytes, 1000);
            }
        }
    }
}
