//! TIFF scans (docs/TIFF.md): pages drawn for the paged viewer, saved as PNG, or turned into a
//! PDF (searchable when recognised words are given) through mo-pdf's picture pages.

use std::panic::{AssertUnwindSafe, catch_unwind};
use std::sync::{Arc, Mutex, MutexGuard};

use mo_image::{ImageError, TiffDoc};

use crate::{FileBytes, MoError, OcrPage, Raster};

impl From<ImageError> for MoError {
    fn from(e: ImageError) -> MoError {
        match e {
            e @ (ImageError::NotTiff | ImageError::TooLarge { .. } | ImageError::Page { .. }) => MoError::Open(e.to_string()),
            e @ ImageError::NoPages => MoError::NoPages(e.to_string()),
            e @ ImageError::NoPage(_) => MoError::NotFound(e.to_string()),
            ImageError::Encode(m) => MoError::Save(m),
        }
    }
}

/// A panic that escapes the decoders (they guard their own work too) comes back as an error.
fn guarded<T>(what: &str, f: impl FnOnce() -> Result<T, MoError>) -> Result<T, MoError> {
    catch_unwind(AssertUnwindSafe(f)).unwrap_or_else(|_| Err(MoError::Open(format!("{what}: the TIFF reader stopped on damaged data"))))
}

/// One page of a TIFF.
#[derive(uniffi::Record)]
pub struct TiffPageInfo {
    pub width_px: u32,
    pub height_px: u32,
    pub dpi_x: f64,
    pub dpi_y: f64,
    /// The page's size in points, from its pixels and resolution.
    pub width_pt: f32,
    pub height_pt: f32,
    /// TIFF compression code (4 CCITT Group 4, 5 LZW, 7 JPEG…).
    pub compression: u16,
    /// Black and white, one bit a pixel.
    pub bilevel: bool,
}

/// A TIFF open for viewing and converting; opening reads the directories only and never writes.
#[derive(uniffi::Object)]
pub struct TiffDocument {
    doc: Mutex<TiffDoc>,
}

impl TiffDocument {
    fn doc(&self) -> MutexGuard<'_, TiffDoc> {
        self.doc.lock().unwrap_or_else(std::sync::PoisonError::into_inner)
    }
}

#[uniffi::export]
impl TiffDocument {
    /// Opens TIFF bytes (classic or BigTIFF, any number of pages).
    #[uniffi::constructor]
    pub fn open(bytes: Vec<u8>) -> Result<Self, MoError> {
        guarded("open", || Ok(TiffDocument { doc: Mutex::new(TiffDoc::open(bytes)?) }))
    }

    /// [`TiffDocument::open`] of a `file` handed over in native memory (nothing is left in it).
    #[uniffi::constructor]
    pub fn open_file(file: Arc<FileBytes>) -> Result<Self, MoError> {
        Self::open(file.take())
    }

    pub fn page_count(&self) -> u32 {
        self.doc().page_count()
    }

    pub fn page_info(&self, page: u32) -> Result<TiffPageInfo, MoError> {
        let doc = self.doc();
        let i = doc.page_info(page)?;
        let (w, h) = i.size_pt();
        Ok(TiffPageInfo {
            width_px: i.width,
            height_px: i.height,
            dpi_x: i.dpi.0,
            dpi_y: i.dpi.1,
            width_pt: w as f32,
            height_pt: h as f32,
            compression: i.compression,
            bilevel: i.is_bilevel(),
        })
    }

    /// Page `page` drawn `width` pixels wide, turned `turns` quarter turns clockwise.
    pub fn render_page(&self, page: u32, width: u32, turns: u32) -> Result<Raster, MoError> {
        guarded("render", || {
            let r = self.doc().render(page, width, (turns % 4) as u8)?;
            Ok(Raster { width: r.width, height: r.height, pixels: r.pixels })
        })
    }

    /// Page `page` as a PNG file of its own, turned `turns` quarter turns clockwise.
    pub fn page_png(&self, page: u32, turns: u32) -> Result<Vec<u8>, MoError> {
        guarded("png", || Ok(self.doc().page_png(page, (turns % 4) as u8)?))
    }

    /// A PDF of `pages` (in that order), each page its picture's size at the scan's resolution,
    /// turned `turns[i]` quarter turns clockwise (missing: not turned). Words in `ocr` (page
    /// indexes of the new PDF) are laid over their pages as invisible text, so it can be searched.
    pub fn to_pdf(&self, title: String, pages: Vec<u32>, turns: Vec<u32>, ocr: Vec<OcrPage>) -> Result<Vec<u8>, MoError> {
        guarded("pdf", || {
            let mut doc = self.doc();
            let ocr: Vec<_> = ocr.into_iter().map(OcrPage::into_core).collect();
            let count = pages.len();
            Ok(mo_pdf::pictures_to_pdf(
                &title,
                count,
                |i| {
                    let (name, bytes) = doc.page_for_pdf(pages[i]).map_err(|e| mo_pdf::PdfError::Edit(e.to_string()))?;
                    let turn = turns.get(i).copied().unwrap_or(0) % 4;
                    Ok((name, bytes, turn as i32 * 90))
                },
                &ocr,
            )?)
        })
    }

    /// [`TiffDocument::to_pdf`] into native memory.
    pub fn to_pdf_file(&self, title: String, pages: Vec<u32>, turns: Vec<u32>, ocr: Vec<OcrPage>) -> Result<Arc<FileBytes>, MoError> {
        Ok(FileBytes::of(self.to_pdf(title, pages, turns, ocr)?))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A two-page little-endian TIFF of 16×8 uncompressed one-bit pages at 200 dpi, black left half.
    fn two_pages() -> Vec<u8> {
        let mut out = b"II*\0".to_vec();
        out.extend_from_slice(&0u32.to_le_bytes());
        let mut link = 4;
        for _ in 0..2 {
            let strip = out.len() as u32;
            for _ in 0..8 {
                out.extend_from_slice(&[0x00, 0xFF]);
            }
            let res = out.len() as u32;
            out.extend_from_slice(&[200, 0, 0, 0, 1, 0, 0, 0]);
            let ifd = out.len() as u32;
            out[link..link + 4].copy_from_slice(&ifd.to_le_bytes());
            let entries: [(u16, u16, u32); 11] = [
                (256, 3, 16),
                (257, 3, 8),
                (258, 3, 1),
                (259, 3, 1),
                (262, 3, 1),
                (273, 4, strip),
                (277, 3, 1),
                (278, 3, 8),
                (279, 4, 16),
                (282, 5, res),
                (283, 5, res),
            ];
            out.extend_from_slice(&(entries.len() as u16).to_le_bytes());
            for (tag, ty, v) in entries {
                out.extend_from_slice(&tag.to_le_bytes());
                out.extend_from_slice(&ty.to_le_bytes());
                out.extend_from_slice(&1u32.to_le_bytes());
                out.extend_from_slice(&v.to_le_bytes());
            }
            link = out.len();
            out.extend_from_slice(&0u32.to_le_bytes());
        }
        out
    }

    #[test]
    fn a_tiff_is_drawn_and_becomes_a_pdf() {
        let doc = TiffDocument::open(two_pages()).unwrap();
        assert_eq!(doc.page_count(), 2);
        let info = doc.page_info(1).unwrap();
        assert_eq!((info.width_px, info.dpi_x, info.bilevel), (16, 200.0, true));
        assert!((info.width_pt - 5.76).abs() < 1e-3);
        let r = doc.render_page(0, 32, 0).unwrap();
        assert_eq!((r.width, r.height), (32, 16));
        assert_eq!(&r.pixels[..4], &[0, 0, 0, 255]);
        assert!(doc.page_png(0, 1).unwrap().starts_with(b"\x89PNG"));
        let pdf = doc.to_pdf("tarama".into(), vec![1, 0], vec![1], Vec::new()).unwrap();
        assert!(pdf.starts_with(b"%PDF"));
        let opened = mo_pdf::PdfDoc::open(pdf, None).unwrap();
        assert_eq!(opened.page_count().unwrap(), 2);
        assert_eq!(opened.rotation(0).unwrap(), 90);
        assert!(matches!(doc.render_page(5, 10, 0), Err(MoError::NotFound(_))));
        assert!(matches!(TiffDocument::open(b"not a tiff".to_vec()), Err(MoError::Open(_))));
    }
}
