//! Passwords of Word, Excel and PowerPoint files. A document opened with one goes back into its
//! file locked with it: saving never takes a file's protection away unasked.

use std::borrow::Cow;
use std::sync::{Mutex, MutexGuard, PoisonError};

use mo_word::locked;

use crate::MoError;

/// The password a document's file has, if any. In memory only, never written anywhere.
#[derive(Default)]
pub(crate) struct Lock(Mutex<State>);

#[derive(Default)]
struct State {
    password: Option<String>,
    /// Set, changed or taken away since the document was opened or saved: there is something to save.
    changed: bool,
}

impl Lock {
    pub(crate) fn new(password: Option<String>) -> Lock {
        Lock(Mutex::new(State { password: password.filter(|p| !p.is_empty()), changed: false }))
    }

    fn state(&self) -> MutexGuard<'_, State> {
        self.0.lock().unwrap_or_else(PoisonError::into_inner)
    }

    pub(crate) fn is_set(&self) -> bool {
        self.state().password.is_some()
    }

    pub(crate) fn set(&self, password: Option<String>) {
        let password = password.filter(|p| !p.is_empty());
        let mut state = self.state();
        state.changed |= state.password != password;
        state.password = password;
    }

    pub(crate) fn is_changed(&self) -> bool {
        self.state().changed
    }

    pub(crate) fn saved(&self) {
        self.state().changed = false;
    }

    /// `bytes` as they go into the file `name`: locked when the document has a password and the
    /// format can carry one (a PDF, a CSV or a text made from it cannot).
    pub(crate) fn seal(&self, name: &str, bytes: Vec<u8>) -> Result<Vec<u8>, MoError> {
        match self.state().password.as_deref() {
            Some(p) if locked::can_lock(name) => Ok(locked::lock(&bytes, p)?),
            _ => Ok(bytes),
        }
    }
}

/// The package in `bytes`, unlocked with `password` when it is a locked one, and whether it was.
pub(crate) fn unlocked<'a>(bytes: &'a [u8], password: Option<&str>) -> Result<(Cow<'a, [u8]>, bool), MoError> {
    if locked::is_locked(bytes) { Ok((Cow::Owned(locked::unlock(bytes, password)?), true)) } else { Ok((Cow::Borrowed(bytes), false)) }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{SheetDocument, SlidesDocument, TextPage, WordDocument};

    const PASSWORD: &str = "Gizli İş 7";

    fn page() -> TextPage {
        TextPage { width_pt: 595.0, height_pt: 842.0, landscape: false, margin_pt: 56.0, font: "Carlito".into(), size_pt: 11.0 }
    }

    /// Asked for without one, refused with a wrong one.
    fn asks<T>(open: impl Fn(Option<String>) -> Result<T, MoError>) {
        assert!(matches!(open(None), Err(MoError::NeedsPassword(_))));
        assert!(matches!(open(Some(String::new())), Err(MoError::NeedsPassword(_))));
        assert!(matches!(open(Some("yanlış".into())), Err(MoError::WrongPassword(_))));
    }

    #[test]
    fn a_word_file_keeps_its_password() {
        let plain = WordDocument::from_text("Gizli sözleşme".into(), page()).export("a.docx".into()).unwrap();
        let file = locked::lock(&plain, PASSWORD).unwrap();
        asks(|p| WordDocument::open("a.docx".into(), file.clone(), p));
        let doc = WordDocument::open("a.docx".into(), file, Some(PASSWORD.into())).unwrap();
        assert!(doc.has_password());
        // Read whole, as the file inside is: it may be saved over.
        assert!(!doc.opened_incomplete());
        doc.execute("caret.docEnd".into(), String::new()).unwrap();
        doc.execute("text.insert".into(), r#"{"text": " ve ekleri"}"#.into()).unwrap();
        let saved = doc.export("a.docx".into()).unwrap();
        assert!(locked::is_locked(&saved));
        let again = WordDocument::open("a.docx".into(), saved, Some(PASSWORD.into())).unwrap();
        assert!(String::from_utf8(again.export("a.txt".into()).unwrap()).unwrap().contains("Gizli sözleşme ve ekleri"));
        // A PDF of it is an ordinary PDF; without its password the file is an ordinary DOCX.
        assert!(again.export("a.pdf".into()).unwrap().starts_with(b"%PDF"));
        assert!(!again.is_dirty());
        again.set_password(None);
        assert!(!again.has_password() && again.is_dirty(), "a password taken away is a change to save");
        again.mark_saved();
        assert!(!again.is_dirty());
        assert!(again.export("a.docx".into()).unwrap().starts_with(b"PK"));
    }

    #[test]
    fn a_workbook_keeps_its_password() {
        let new = SheetDocument::blank_named("Sayfa1".into()).unwrap();
        new.set_input(0, 0, "=6*7".into()).unwrap();
        new.set_password(Some(PASSWORD.into()));
        let file = new.save("b.xlsx".into()).unwrap();
        assert!(locked::is_locked(&file));
        asks(|p| SheetDocument::open("b.xlsx".into(), file.clone(), p));
        let doc = SheetDocument::open("b.xlsx".into(), file, Some(PASSWORD.into())).unwrap();
        assert!(doc.has_password() && !doc.opened_incomplete());
        // The engine's own remark on it (in English, with its name) is not the app's to repeat.
        assert!(doc.warnings().is_empty(), "{:?}", doc.warnings());
        doc.set_input(1, 0, "=A1+1".into()).unwrap();
        let again = SheetDocument::open("b.xlsx".into(), doc.save("b.xlsx".into()).unwrap(), Some(PASSWORD.into())).unwrap();
        assert_eq!(again.edit_text(0, 1, 0).unwrap(), "=A1+1");
        assert!(!locked::is_locked(&again.save("b.csv".into()).unwrap()));
    }

    #[test]
    fn a_presentation_keeps_its_password() {
        let file = locked::lock(include_bytes!("../../mo-deck/testdata/grouped-text.pptx"), PASSWORD).unwrap();
        asks(|p| SlidesDocument::open(file.clone(), p));
        let doc = SlidesDocument::open(file, Some(PASSWORD.into())).unwrap();
        let slides = doc.slide_count();
        assert!(doc.has_password() && slides > 0);
        let saved = doc.save("c.pptx".into()).unwrap();
        assert!(locked::is_locked(&saved));
        assert_eq!(SlidesDocument::open(saved, Some(PASSWORD.into())).unwrap().slide_count(), slides);
    }

    #[test]
    fn ordinary_files_have_none() {
        let doc = WordDocument::from_text("Açık".into(), page());
        assert!(!doc.has_password());
        let file = doc.export("a.docx".into()).unwrap();
        assert!(file.starts_with(b"PK"));
        // A password given for a file that has none is not put on it.
        let doc = WordDocument::open("a.docx".into(), file, Some(PASSWORD.into())).unwrap();
        assert!(!doc.has_password());
        assert!(doc.export("a.docx".into()).unwrap().starts_with(b"PK"));
    }
}
