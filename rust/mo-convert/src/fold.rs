//! Turkish-aware folding for searching text: lower case with Turkish rules (`İ` → `i`,
//! `I` → `ı`), then the dotless and accented letters matching their plain forms (`ı`/`i`,
//! `ş`/`s`, `ğ`/`g`, `ü`/`u`, `ö`/`o`, `ç`/`c`, `â`/`a`…), so "sirket" finds "Şirket" and
//! "ISTANBUL" finds "İstanbul". Combining accents (decomposed text) are dropped. Shared by the
//! search inside files (mo-ffi) and find in the presentation bridge (mo-deck).

/// One letter lower-cased with Turkish rules: `İ` → `i`, `I` → `ı`. Always one letter (the rare
/// letters whose lower case is longer keep the first), so folded text lines up with the original.
pub fn turkish_lower(c: char) -> char {
    match c {
        'I' => 'ı',
        'İ' => 'i',
        c if c.is_ascii() => c.to_ascii_lowercase(),
        c => c.to_lowercase().next().unwrap_or(c),
    }
}

/// A lower-case letter without its accent, `ı` as `i`; None for a combining accent (dropped).
pub fn plain(c: char) -> Option<char> {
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
pub fn turkish_lowercase(text: &str) -> String {
    text.chars().map(turkish_lower).collect()
}

/// The form of `text` searches compare: Turkish lower case, then accents and the dotless `ı`
/// dropped ("Şirket", "ŞİRKET", "şırket" and "sirket" all fold to "sirket").
pub fn search_fold(text: &str) -> String {
    fold(text, true).0
}

/// `text` folded (strictly: Turkish lower case only; loosely: [`search_fold`]), with each folded
/// byte's offset in `text`, and one more entry for the end. A run of white space (a line break,
/// a tab, two spaces) folds to one space, so a phrase is found across a line break.
pub fn fold(text: &str, loose: bool) -> (String, Vec<usize>) {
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn folds_turkish_letters() {
        assert_eq!(search_fold("ŞİRKET"), "sirket");
        assert_eq!(search_fold("şırket"), "sirket");
        assert_eq!(turkish_lowercase("İSTANBUL ILICA"), "istanbul ılıca");
        let (f, at) = fold("Aİ b", true);
        assert_eq!(f, "ai b");
        assert_eq!(at, vec![0, 1, 3, 4, 5]);
    }
}
