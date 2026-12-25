//! Whole files in native memory.
//!
//! Android gives an app's Java heap a fixed limit (256 MB on most phones, however much memory the
//! phone has), and one presentation full of photos can be as large as that by itself. So a file
//! never sits whole in the Java heap: the app hands it over, and takes it back, in chunks through
//! [`FileBytes`].

use std::sync::{Arc, Mutex, MutexGuard, PoisonError};

use crate::MoError;

/// The most that is set aside at once for a file on the word of the app that keeps it. A larger
/// file still grows past it as it is read.
const MAX_RESERVE: u64 = 1 << 30;

/// A file's bytes in native memory: filled by the app and handed to a document that opens it, or
/// made by a document being saved and written out by the app.
#[derive(uniffi::Object)]
pub struct FileBytes(Mutex<Vec<u8>>);

fn no_room(size: u64) -> MoError {
    MoError::TooLarge(format!("no memory for a file of {size} bytes"))
}

impl FileBytes {
    pub(crate) fn of(bytes: Vec<u8>) -> Arc<FileBytes> {
        Arc::new(FileBytes(Mutex::new(bytes)))
    }

    /// The bytes themselves, leaving none here: an engine lets go of a file once it has read it.
    pub(crate) fn take(&self) -> Vec<u8> {
        std::mem::take(&mut *self.bytes())
    }

    fn bytes(&self) -> MutexGuard<'_, Vec<u8>> {
        self.0.lock().unwrap_or_else(PoisonError::into_inner)
    }
}

#[uniffi::export]
impl FileBytes {
    /// For a file said to hold `size` bytes (0: not known); empty until [`FileBytes::append`]. The
    /// size only saves copying, and may be wrong: a file that does not fit is told as it grows.
    #[uniffi::constructor]
    pub fn new(size: u64) -> Self {
        let mut bytes = Vec::new();
        let _ = bytes.try_reserve_exact(usize::try_from(size.min(MAX_RESERVE)).unwrap_or(0));
        FileBytes(Mutex::new(bytes))
    }

    /// Adds the file's next bytes.
    pub fn append(&self, chunk: Vec<u8>) -> Result<(), MoError> {
        let mut bytes = self.bytes();
        // Room for as much again, so that most chunks need no new room; else for this one alone.
        if bytes.try_reserve(chunk.len()).is_err() {
            let size = (bytes.len() + chunk.len()) as u64;
            bytes.try_reserve_exact(chunk.len()).map_err(|_| no_room(size))?;
        }
        bytes.extend_from_slice(&chunk);
        Ok(())
    }

    pub fn size(&self) -> u64 {
        self.bytes().len() as u64
    }

    /// At most `max` bytes from `from` on; none at the end.
    pub fn chunk(&self, from: u64, max: u32) -> Vec<u8> {
        let bytes = self.bytes();
        let start = usize::try_from(from).unwrap_or(usize::MAX).min(bytes.len());
        let end = start.saturating_add(max as usize).min(bytes.len());
        bytes[start..end].to_vec()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{
        CadDocument, NamedFile, SheetDocument, SlidesDocument, TextPage, TiffDocument, WordDocument, images_to_pdf, pictures_to_pdf_file,
        seven_zip_extract,
    };

    const PASSWORD: &str = "Gizli İş 7";

    /// `bytes` handed over the way the app does it.
    fn file(bytes: &[u8]) -> Arc<FileBytes> {
        let f = FileBytes::new(bytes.len() as u64);
        for part in bytes.chunks(1000) {
            f.append(part.to_vec()).unwrap();
        }
        Arc::new(f)
    }

    /// What the app writes from `f`, chunk by chunk.
    fn written(f: &FileBytes) -> Vec<u8> {
        let mut out = Vec::new();
        loop {
            let part = f.chunk(out.len() as u64, 777);
            if part.is_empty() {
                return out;
            }
            out.extend_from_slice(&part);
        }
    }

    #[test]
    fn a_file_comes_back_as_it_went_in() {
        let bytes: Vec<u8> = (0..5000u32).map(|i| (i % 251) as u8).collect();
        let f = file(&bytes);
        assert_eq!(f.size(), 5000);
        assert_eq!(written(&f), bytes);
        assert_eq!(f.chunk(4990, 100).len(), 10);
        assert!(f.chunk(5000, 100).is_empty() && f.chunk(u64::MAX, u32::MAX).is_empty());
        // Handed to an engine it is gone from here.
        assert_eq!(f.take(), bytes);
        assert_eq!(f.size(), 0);
        // A size that is not known, or far from the truth, only decides how much is set aside.
        for said in [0, 1, 1 << 40, u64::MAX] {
            let f = FileBytes::new(said);
            f.append(bytes.clone()).unwrap();
            assert_eq!(written(&f), bytes);
        }
    }

    #[test]
    fn a_presentation_opens_and_saves_through_native_memory() {
        let plain = include_bytes!("../../mo-deck/testdata/grouped-text.pptx");
        let f = file(plain);
        let doc = SlidesDocument::open_file(f.clone(), None).unwrap();
        assert_eq!(f.size(), 0, "the file is let go of once it is read");
        assert_eq!(doc.slide_count(), SlidesDocument::open(plain.to_vec(), None).unwrap().slide_count());
        doc.set_notes(0, "Not".into()).unwrap();
        let saved = written(&doc.save_file("a.pptx".into()).unwrap());
        assert_eq!(SlidesDocument::open(saved, None).unwrap().notes(0).unwrap(), "Not");
        assert!(written(&doc.export_pdf_file().unwrap()).starts_with(b"%PDF"));
        // Locked: asked for, refused, and saved locked again.
        doc.set_password(Some(PASSWORD.into()));
        let locked = written(&doc.save_file("a.pptx".into()).unwrap());
        assert!(matches!(SlidesDocument::open_file(file(&locked), None), Err(MoError::NeedsPassword(_))));
        assert!(matches!(SlidesDocument::open_file(file(&locked), Some("x".into())), Err(MoError::WrongPassword(_))));
        assert!(SlidesDocument::open_file(file(&locked), Some(PASSWORD.into())).unwrap().has_password());
        assert!(matches!(SlidesDocument::open_file(file(b"not a presentation"), None), Err(MoError::Open(_))));
    }

    #[test]
    fn word_files_and_workbooks_open_and_save_through_native_memory() {
        let page = TextPage { width_pt: 595.0, height_pt: 842.0, landscape: false, margin_pt: 56.0, font: "Carlito".into(), size_pt: 11.0 };
        let word = WordDocument::from_text("Şartname".into(), page);
        let docx = written(&word.export_file("a.docx".into()).unwrap());
        let again = WordDocument::open_file("a.docx".into(), file(&docx), None).unwrap();
        assert!(again.page_text(0).unwrap().contains("Şartname"));
        assert!(!again.has_password() && !again.opened_incomplete());

        let book = SheetDocument::blank_named("Sayfa1".into()).unwrap();
        book.set_input(0, 0, "=6*7".into()).unwrap();
        book.set_password(Some(PASSWORD.into()));
        let xlsx = written(&book.save_file("b.xlsx".into()).unwrap());
        assert!(matches!(SheetDocument::open_file("b.xlsx".into(), file(&xlsx), None), Err(MoError::NeedsPassword(_))));
        let again = SheetDocument::open_file("b.xlsx".into(), file(&xlsx), Some(PASSWORD.into())).unwrap();
        assert_eq!(again.edit_text(0, 0, 0).unwrap(), "=6*7");
        assert!(written(&again.save_turkish_csv_file().unwrap()).ends_with(b"42\r\n"));
        let setup = r#"{"orientation":"portrait"}"#;
        let pdf = again.export_pdf_with_file(vec![0], setup.into(), r#"{"preset":"normal"}"#.into(), false, None, false).unwrap();
        assert!(written(&pdf).starts_with(b"%PDF"));
    }

    #[test]
    fn what_cannot_be_read_is_an_error() {
        assert!(matches!(CadDocument::open_file("a.dwg".into(), file(b"AC1032 cut short")), Err(MoError::Open(_))));
        assert!(TiffDocument::open_file(file(b"no tiff")).is_err());
        assert!(matches!(WordDocument::open_file("a.docx".into(), file(b""), None), Err(MoError::Open(_))));
    }

    #[test]
    fn pictures_become_the_same_pdf() {
        // One white pixel.
        let bmp: Vec<u8> = [
            b"BM".as_slice(),
            &58u32.to_le_bytes(),
            &[0; 4],
            &54u32.to_le_bytes(),
            &40u32.to_le_bytes(),
            &1i32.to_le_bytes(),
            &1i32.to_le_bytes(),
            &1u16.to_le_bytes(),
            &24u16.to_le_bytes(),
            &[0; 24],
            &[255, 255, 255, 0],
        ]
        .concat();
        let by_bytes = images_to_pdf(vec![NamedFile { name: "a.bmp".into(), bytes: bmp.clone() }], true).unwrap();
        let by_file = pictures_to_pdf_file(vec!["a.bmp".into()], vec![file(&bmp)], true).unwrap();
        assert_eq!(written(&by_file), by_bytes);
        assert!(pictures_to_pdf_file(vec![], vec![file(&bmp)], true).is_err(), "a picture without a name");
        assert!(seven_zip_extract("/nowhere.7z".into(), "a".into(), 10).is_err());
    }
}
