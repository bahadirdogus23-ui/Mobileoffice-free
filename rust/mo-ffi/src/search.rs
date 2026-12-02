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
/// byte's offset in `text`, and one more entry for the end.
fn fold(text: &str, loose: bool) -> (String, Vec<usize>) {
    let mut out = String::with_capacity(text.len());
    let mut at = Vec::with_capacity(text.len() + 1);
    for (i, c) in text.char_indices() {
        let lower = turkish_lower(c);
        let Some(f) = (if loose { plain(lower) } else { Some(lower) }) else { continue };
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
    let context = context as usize;
    let before = &text[..start];
    let after = &text[end..];
    let mut from = before.char_indices().rev().nth(context.saturating_sub(1)).map_or(0, |(i, _)| i);
    if from > 0 && !before[..from].ends_with(char::is_whitespace) {
        // Start at a word: after the first space in the part shown, when there is one.
        if let Some(sp) = before[from..].find(char::is_whitespace) {
            from += sp + before[from..][sp..].chars().next().map_or(0, char::len_utf8);
        }
    }
    let mut to = after.char_indices().nth(context).map_or(after.len(), |(i, _)| i);
    if to < after.len() && !after[to..].starts_with(char::is_whitespace) {
        if let Some(sp) = after[..to].rfind(char::is_whitespace) {
            to = sp;
        }
    }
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
