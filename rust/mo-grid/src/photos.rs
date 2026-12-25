//! The photos of a PDF. The engine draws a sheet's pictures into it at 150 dots an inch, and decodes
//! each whole for that: a phone's photo takes it a tenth of a second and more, and one past 60
//! megapixels is left out. It is handed smaller copies instead. The workbook keeps the photos
//! themselves.

use std::sync::Arc;

use gridcraft_engine::Session;
use mo_convert::photos::smaller_copies;

/// Dots an inch a copy has at least: half as many again as the engine draws, so that what it makes
/// of the copy is as good as what it makes of the photo.
const DPI: f32 = 225.0;

/// Puts smaller copies of its photos into the workbook of `session`, which is there to make a PDF of
/// all its sheets, or of the one numbered `only`.
pub(crate) fn for_pdf(session: &mut Session, only: Option<usize>) {
    let Ok(doc) = session.doc_mut() else { return };
    let printed = |i: usize| only.is_none_or(|sheet| sheet == i);
    let sheets = doc.wb.sheets.iter().enumerate().filter(|(i, _)| printed(*i));
    let photos: Vec<_> = sheets
        .flat_map(|(_, sheet)| {
            // 96 pixels of a sheet are an inch; it is printed at up to its scale, or made to fit.
            let scale = (f32::from(sheet.print.scale) / 100.0).clamp(1.0, 4.0) / 96.0 * DPI;
            sheet
                .images
                .iter()
                .map(move |image| (image.data.as_slice(), [image.anchor.width, image.anchor.height].map(|side| (side * scale).ceil() as u32)))
        })
        .collect();
    let mut copies = smaller_copies(&photos).into_iter();
    if copies.as_slice().iter().all(Option::is_none) {
        return;
    }
    for (_, sheet) in Arc::make_mut(&mut doc.wb).sheets.iter_mut().enumerate().filter(|(i, _)| printed(*i)) {
        let of_sheet: Vec<_> = copies.by_ref().take(sheet.images.len()).collect();
        if of_sheet.iter().all(Option::is_none) {
            continue;
        }
        for (image, copy) in Arc::make_mut(sheet).images.iter_mut().zip(of_sheet) {
            if let Some(copy) = copy {
                image.data = Arc::new(copy);
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use gridcraft_engine::io::base64_encode;

    use crate::GridDoc;

    fn with_photo(photo: &[u8]) -> GridDoc {
        let mut doc = GridDoc::blank();
        let picture = serde_json::json!({ "base64": base64_encode(photo), "mime": "image/jpeg", "at": "B2", "width": 320, "height": 240 });
        doc.execute("insert.picture", &picture.to_string()).unwrap();
        doc
    }

    fn pictures(pdf: &[u8], size: &str) -> usize {
        let what = format!("/Subtype /Image {size}");
        pdf.windows(what.len()).filter(|w| *w == what.as_bytes()).count()
    }

    #[test]
    fn a_photo_of_200_megapixels_is_in_the_pdf() {
        let photo = mo_fuzz::photo(16320, 12240);
        let doc = with_photo(&photo);
        let pdf = doc.export_pdf_with(&[0], "{}", "{}", true, None, false).unwrap();
        // 320 × 240 pixels of the sheet at 150 dots an inch.
        assert_eq!(pictures(&pdf, "/Width 500 /Height 375"), 1);
        assert_eq!(doc.picture_bytes(0, 0).unwrap(), photo, "the workbook keeps it");
    }

    #[test]
    fn a_sheet_printed_larger_gets_larger_copies() {
        // At 300 % the photo takes 1500 × 1125 dots: it has as many, a half of it does not.
        let doc = with_photo(&mo_fuzz::photo(2400, 1800));
        let large = doc.export_pdf_with(&[0], r#"{"scale":300}"#, "{}", true, None, false).unwrap();
        assert!(pictures(&large, "/Width 1500 /Height 1125") >= 1);
        // Only the sheet that is printed is looked at.
        let mut doc = with_photo(&mo_fuzz::photo(2400, 1800));
        doc.execute("home.insertSheet", "{}").unwrap();
        doc.set_active_sheet(1).unwrap();
        doc.set_input(0, 0, "İkinci").unwrap();
        let second = doc.export_pdf_with(&[1], "{}", "{}", false, None, false).unwrap();
        assert_eq!(pictures(&second, "/Width"), 0);
    }
}
