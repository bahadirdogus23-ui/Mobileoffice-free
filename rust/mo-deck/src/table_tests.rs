//! Table editing: styles, style options, rows and columns, merged cells and cell formatting, each
//! drawn at once, saved, reopened and taken back.

use super::tests::{entry, with_entry};
use super::*;

const DECK: &[u8] = include_bytes!("../testdata/grouped-text.pptx");
/// The 2×2 table on grouped-text.pptx's slide.
const TABLE: u32 = 6;
/// The theme's accents (Office 2007).
const ACCENTS: [u32; 6] = [0x4F81BD, 0xC0504D, 0x9BBB59, 0x8064A2, 0x4BACC6, 0xF79646];

fn rgb(c: u32) -> [u8; 3] {
    [(c >> 16) as u8, (c >> 8) as u8, c as u8]
}

/// The colour drawn in the left margin of cell (`row`, `col`), halfway down it.
fn cell_pixel(d: &DeckDoc, row: u32, col: u32) -> [u8; 3] {
    let cell = d.text_shapes(0).unwrap().into_iter().find(|t| t.id == TABLE && t.cell == Some((row, col))).expect("cell");
    let r = d.render_slide(0, 1.0).unwrap();
    let (x, y) = ((cell.x + 3.0) as u32, (cell.y + cell.h / 2.0) as u32);
    let p = &r.pixels[((y * r.width + x) * 4) as usize..][..4];
    [p[0], p[1], p[2]]
}

fn near(a: [u8; 3], b: [u8; 3]) -> bool {
    a.iter().zip(b).all(|(x, y)| x.abs_diff(y) <= 3)
}

fn slide_xml(bytes: &[u8]) -> String {
    String::from_utf8(entry(bytes, "ppt/slides/slide1.xml")).unwrap()
}

fn styles_xml(bytes: &[u8]) -> String {
    String::from_utf8(entry(bytes, "ppt/tableStyles.xml")).unwrap()
}

fn all() -> CellRange {
    CellRange { r0: 0, c0: 0, r1: 99, c1: 99 }
}

/// Every one of the 74 built-in styles can be given to a table: it is defined in
/// `tableStyles.xml` under Office's GUID and name, read back as the same style, and the header
/// row is drawn the colour the style gives it.
#[test]
fn every_built_in_style_is_defined_saved_and_reopened() {
    let mut d = DeckDoc::open(DECK).unwrap();
    let choices = d.table_style_choices(0, Some(TABLE)).unwrap();
    assert_eq!(choices.len(), 74);
    let families: std::collections::BTreeSet<&str> = choices.iter().map(|c| c.family.as_str()).collect();
    assert_eq!(families.len(), 13, "{families:?}");
    for b in TABLE_STYLES {
        let id = b.id();
        d.set_table_style(0, TABLE, &id).unwrap();
        assert_eq!(d.table_info(0, TABLE).unwrap().style, id);
        let bytes = d.save("x.pptx").unwrap();
        let slide = slide_xml(&bytes);
        assert!(slide.contains(&format!("<a:tableStyleId>{}</a:tableStyleId>", b.guid)), "{id}: {slide}");
        if id != "none" && id != "grid" {
            let styles = styles_xml(&bytes);
            assert!(styles.contains(&format!(r#"<a:tblStyle styleId="{}" styleName="{}">"#, b.guid, b.name())), "{id}: {styles}");
        }
        // Only the style in use is defined: styles tried before are not left behind.
        assert!(styles_xml(&bytes).matches("<a:tblStyle ").count() <= 1, "{id}");
        let again = DeckDoc::open(&bytes).unwrap();
        let info = again.table_info(0, TABLE).unwrap();
        assert_eq!((info.style.as_str(), info.style_name.as_str()), (id.as_str(), b.name().as_str()));
        assert_eq!(cell_pixel(&again, 0, 1), cell_pixel(&d, 0, 1), "{id} drawn the same after reopening");
    }
    // Header rows as the styles fill them.
    let header = |d: &mut DeckDoc, id: &str| {
        d.set_table_style(0, TABLE, id).unwrap();
        cell_pixel(d, 0, 1)
    };
    assert!(near(header(&mut d, "light2-accent4"), rgb(ACCENTS[3])));
    assert!(near(header(&mut d, "medium1-accent5"), rgb(ACCENTS[4])));
    assert!(near(header(&mut d, "medium3-accent6"), rgb(ACCENTS[5])));
    // Dark Style 2 heads the table in the pair's second accent.
    assert!(near(header(&mut d, "dark2-accent1"), rgb(ACCENTS[1])));
    // Themed Style 2 fills the whole table behind its cells.
    assert!(near(header(&mut d, "themed2-accent6"), rgb(ACCENTS[5])));
    // Light Style 1 leaves the header unfilled; Dark Style 1 fills it with the dark colour.
    assert_eq!(header(&mut d, "light1-accent2"), [255, 255, 255]);
    assert_eq!(header(&mut d, "dark1-accent1"), [0, 0, 0]);
    assert!(d.set_table_style(0, TABLE, "medium5-accent1").is_err());
}

/// A file naming a built-in style DeckCraft has no name for, without defining it (as python-pptx
/// and other writers do), is drawn in that style, not as Medium Style 2 - Accent 1; so are
/// GUIDs in lower case and the variant spelling some software writes.
#[test]
fn built_in_styles_the_file_only_names_are_drawn_as_themselves() {
    let slide = slide_xml(DECK);
    let medium2_accent1 = "{5C22544A-7EE6-4342-B048-85BDC9FD1C3A}";
    for (guid, id, header) in [
        // Light Style 2 - Accent 4: the header in accent 4.
        ("{17292A2E-F333-43FB-9621-5CBBE7FDCDCB}", "light2-accent4", rgb(ACCENTS[3])),
        ("{17292a2e-f333-43fb-9621-5cbbe7fdcdcb}", "light2-accent4", rgb(ACCENTS[3])),
        // Medium Style 2 - Accent 2 as LibreOffice spells it.
        ("{21E4AEA4-8DFA-4A89-87EB-49C32662AFE0}", "medium2-accent2", rgb(ACCENTS[1])),
        // Medium Style 1 - Accent 6.
        ("{10A1B5D5-9B99-4C35-A422-299274C87663}", "medium1-accent6", rgb(ACCENTS[5])),
    ] {
        let deck = with_entry(DECK, "ppt/slides/slide1.xml", slide.replace(medium2_accent1, guid).as_bytes());
        let mut d = DeckDoc::open(&deck).unwrap();
        assert_eq!(d.table_info(0, TABLE).unwrap().style, id, "{guid}");
        assert!(near(cell_pixel(&d, 0, 1), header), "{guid}: {:?}", cell_pixel(&d, 0, 1));
        // Saved under the style's own GUID, defined.
        let bytes = d.save("x.pptx").unwrap();
        let b = TABLE_STYLES.iter().find(|b| b.id() == id).unwrap();
        assert!(slide_xml(&bytes).contains(b.guid) && styles_xml(&bytes).contains(b.guid));
    }
    // A style of the file's own is left as it is.
    let mut d = DeckDoc::open(DECK).unwrap();
    assert_eq!(d.table_info(0, TABLE).unwrap().style, "medium2-accent1");
    assert!(near(cell_pixel(&d, 0, 1), rgb(ACCENTS[0])));
    assert!(d.save("x.pptx").is_ok());
}

/// Header row, total row, banded rows, first and last column, banded columns: each turns its
/// part of the style on and off, is written into `a:tblPr`, read back, and taken back by undo.
/// The gallery's previews follow the table's options.
#[test]
fn style_options_turn_parts_of_the_style_on_and_off() {
    let mut d = DeckDoc::open(DECK).unwrap();
    d.set_table_style(0, TABLE, "medium2-accent1").unwrap();
    let opts = d.table_info(0, TABLE).unwrap().options;
    assert_eq!(opts, TableOptions { first_row: true, band_row: true, ..Default::default() });
    assert!(near(cell_pixel(&d, 0, 1), rgb(ACCENTS[0])));
    let preview_header = |d: &DeckDoc| {
        let c = d.table_style_choices(0, Some(TABLE)).unwrap();
        c.iter().find(|c| c.id == "medium2-accent1").unwrap().preview[1].fill
    };
    assert_eq!(preview_header(&d), 0xFF4F81BD);

    // Three columns, so the middle one is in none of the first and last columns.
    d.edit_table(0, TABLE, CellRange::cell(0, 0), TableEdit::InsertColRight).unwrap();
    let on = TableOptions { first_row: false, last_row: true, band_row: false, first_col: true, last_col: true, band_col: true };
    d.set_table_options(0, TABLE, on).unwrap();
    assert_eq!(d.table_info(0, TABLE).unwrap().options, on);
    // No header: the top middle cell is a plain body cell; the first and last columns and the
    // total row are strong.
    assert!(!near(cell_pixel(&d, 0, 1), rgb(ACCENTS[0])));
    assert!(near(cell_pixel(&d, 0, 0), rgb(ACCENTS[0])) && near(cell_pixel(&d, 0, 2), rgb(ACCENTS[0])));
    assert!(near(cell_pixel(&d, 1, 1), rgb(ACCENTS[0])));
    assert_ne!(preview_header(&d), 0xFF4F81BD);
    let bytes = d.save("x.pptx").unwrap();
    let slide = slide_xml(&bytes);
    assert!(slide.contains(r#"<a:tblPr firstCol="1" lastRow="1" lastCol="1" bandCol="1">"#), "{slide}");
    assert_eq!(DeckDoc::open(&bytes).unwrap().table_info(0, TABLE).unwrap().options, on);
    assert!(d.undo());
    assert!(d.table_info(0, TABLE).unwrap().options.first_row);
    assert!(d.redo());
    assert_eq!(d.table_info(0, TABLE).unwrap().options, on);
}

/// Rows and columns are added next to the selection (formatted like their neighbours) and
/// deleted; cells merge and split; rows and columns even out. The frame follows the grid, the
/// file keeps it all, and each step is taken back by undo.
#[test]
fn rows_columns_and_merges_change_and_round_trip() {
    let mut d = DeckDoc::open(DECK).unwrap();
    d.place_object(0, TABLE, -300.0, -400.0, 1.0, 0.0).unwrap();
    let frame = |d: &DeckDoc| d.objects(0).unwrap().into_iter().find(|o| o.id == TABLE).unwrap();
    let w0 = frame(&d).w;
    d.format_cells(0, TABLE, CellRange::cell(1, 0), &CellFormat::Fill(Some(0x00FF00))).unwrap();

    let sel = d.edit_table(0, TABLE, CellRange::cell(1, 0), TableEdit::InsertRowBelow).unwrap();
    assert_eq!(sel, CellRange::cell(2, 0));
    // The new row is filled like the row above it.
    assert_eq!(d.cell_state(0, TABLE, 2, 0).unwrap().fill, Some(0x00FF00));
    let sel = d.edit_table(0, TABLE, CellRange::cell(0, 0), TableEdit::InsertRowAbove).unwrap();
    assert_eq!(sel, CellRange::cell(0, 0));
    let sel = d.edit_table(0, TABLE, CellRange::cell(0, 1), TableEdit::InsertColRight).unwrap();
    assert_eq!(sel, CellRange::cell(0, 2));
    d.edit_table(0, TABLE, CellRange::cell(0, 0), TableEdit::InsertColLeft).unwrap();
    let info = d.table_info(0, TABLE).unwrap();
    assert_eq!((info.rows, info.cols), (4, 4));
    assert!((frame(&d).w - w0 * 2.0).abs() < 0.5, "the frame grows with the columns: {} vs {w0}", frame(&d).w);
    // The text that was in the top left cell moved with its row and column.
    assert_eq!(d.text_shapes(0).unwrap().iter().find(|t| t.cell == Some((1, 1))).unwrap().text, "Tablo hücresi");

    d.set_cell_text(0, TABLE, 2, 2, "B").unwrap();
    let merged = d.edit_table(0, TABLE, CellRange { r0: 1, c0: 1, r1: 2, c1: 2 }, TableEdit::Merge).unwrap();
    assert_eq!(merged, CellRange { r0: 1, c0: 1, r1: 2, c1: 2 });
    let st = d.cell_state(0, TABLE, 1, 1).unwrap();
    assert_eq!((st.row_span, st.col_span), (2, 2));
    assert_eq!(d.text_shapes(0).unwrap().iter().find(|t| t.cell == Some((1, 1))).unwrap().text, "Tablo hücresi\nB");
    assert!(d.edit_table(0, TABLE, CellRange::cell(0, 0), TableEdit::Merge).is_err(), "one cell does not merge");
    let cells = d.table_cells(0, TABLE).unwrap();
    assert_eq!((cells.rows, cells.cols), (4, 4));
    assert_eq!(cells.cells[5], "Tablo hücresi\nB");
    assert_eq!(cells.cells[6], "", "covered by the merge");
    assert!(cells.merges.contains(&[1, 1, 2, 2]), "{:?}", cells.merges);

    let bytes = d.save("x.pptx").unwrap();
    let slide = slide_xml(&bytes);
    assert!(slide.contains(r#"gridSpan="2" rowSpan="2""#) && slide.contains(r#"hMerge="1""#) && slide.contains(r#"vMerge="1""#), "{slide}");
    assert_eq!(slide.matches("<a:gridCol ").count(), 4);
    assert_eq!(slide.matches("<a:tr ").count(), 4);
    let mut again = DeckDoc::open(&bytes).unwrap();
    assert_eq!((again.cell_state(0, TABLE, 1, 1).unwrap().row_span, again.table_info(0, TABLE).unwrap().cols), (2, 4));

    // A cell inside the merge selects all of it for splitting.
    again.edit_table(0, TABLE, CellRange::cell(2, 2), TableEdit::Split).unwrap();
    assert_eq!(again.cell_state(0, TABLE, 1, 1).unwrap().row_span, 1);
    assert!(again.edit_table(0, TABLE, CellRange::cell(2, 2), TableEdit::Split).is_err());

    // Even out: columns 0–1 made equally wide, then every row equally tall.
    let widths = |d: &DeckDoc| {
        let mut w: Vec<f32> = d.text_shapes(0).unwrap().iter().filter(|t| t.cell.is_some_and(|c| c.0 == 0)).map(|t| t.w).collect();
        w.truncate(4);
        w
    };
    again.edit_table(0, TABLE, CellRange { r0: 0, c0: 0, r1: 0, c1: 3 }, TableEdit::DistributeCols).unwrap();
    let w = widths(&again);
    assert!(w.iter().all(|x| (x - w[0]).abs() < 0.01), "{w:?}");
    again.set_cell_text(0, TABLE, 3, 0, "çok\nsatırlı\nbir\nhücre").unwrap();
    again.edit_table(0, TABLE, CellRange::cell(0, 0), TableEdit::DistributeRows).unwrap();
    let hs: Vec<f32> = again.text_shapes(0).unwrap().iter().filter(|t| t.cell.is_some_and(|c| c.1 == 1)).map(|t| t.h).collect();
    assert!(hs.iter().all(|h| (h - hs[0]).abs() < 0.5), "{hs:?}");

    // Deleting: the selected rows and columns go; the last row or column cannot.
    let sel = again.edit_table(0, TABLE, CellRange { r0: 1, c0: 0, r1: 2, c1: 0 }, TableEdit::DeleteRows).unwrap();
    assert_eq!(sel, CellRange::cell(1, 0));
    again.edit_table(0, TABLE, CellRange { r0: 0, c0: 2, r1: 0, c1: 3 }, TableEdit::DeleteCols).unwrap();
    let info = again.table_info(0, TABLE).unwrap();
    assert_eq!((info.rows, info.cols), (2, 2));
    assert!(again.edit_table(0, TABLE, all(), TableEdit::DeleteRows).is_err());
    assert!(again.edit_table(0, TABLE, all(), TableEdit::DeleteCols).is_err());

    // Undo goes back step by step to the table as opened.
    while d.undo() {}
    let info = d.table_info(0, TABLE).unwrap();
    assert_eq!((info.rows, info.cols), (2, 2));
    assert_eq!(d.save("y.pptx").unwrap().len(), DeckDoc::open(DECK).unwrap().save("z.pptx").unwrap().len());
}

/// Fill, borders, alignment, margins and the text's colour, weight, slant and size apply to the
/// selected cells only, are drawn and saved as PowerPoint writes them, and read back.
#[test]
fn cell_formatting_applies_to_the_selection() {
    let mut d = DeckDoc::open(DECK).unwrap();
    // Up on the slide, so a third row still shows.
    d.place_object(0, TABLE, 0.0, -300.0, 1.0, 0.0).unwrap();
    d.edit_table(0, TABLE, CellRange::cell(1, 1), TableEdit::InsertRowBelow).unwrap();
    d.edit_table(0, TABLE, CellRange::cell(1, 1), TableEdit::InsertColRight).unwrap();
    let bottom_right = CellRange { r0: 1, c0: 1, r1: 2, c1: 2 };
    d.format_cells(0, TABLE, bottom_right, &CellFormat::Fill(Some(0xFF0000))).unwrap();
    assert_eq!(cell_pixel(&d, 2, 2), [255, 0, 0]);
    assert_eq!(cell_pixel(&d, 1, 1), [255, 0, 0]);
    assert_ne!(cell_pixel(&d, 1, 0), [255, 0, 0], "outside the selection");
    d.format_cells(0, TABLE, CellRange::cell(1, 0), &CellFormat::Fill(None)).unwrap();
    assert_eq!(cell_pixel(&d, 1, 0), [255, 255, 255], "no fill: the slide shows through");

    d.format_cells(0, TABLE, bottom_right, &CellFormat::Borders { set: BorderSet::Outer, color: 0x0000FF, width: 3.0 }).unwrap();
    d.format_cells(0, TABLE, bottom_right, &CellFormat::NoBorders(BorderSet::Inner)).unwrap();
    d.format_cells(0, TABLE, bottom_right, &CellFormat::AlignH(1)).unwrap();
    d.format_cells(0, TABLE, bottom_right, &CellFormat::AlignV(2)).unwrap();
    d.format_cells(0, TABLE, bottom_right, &CellFormat::Margins([10.0, 10.0, 5.0, 5.0])).unwrap();
    d.set_cell_text(0, TABLE, 1, 1, "Biçimli").unwrap();
    d.format_cells(0, TABLE, bottom_right, &CellFormat::TextColor(0x00B050)).unwrap();
    d.format_cells(0, TABLE, bottom_right, &CellFormat::Bold(true)).unwrap();
    d.format_cells(0, TABLE, bottom_right, &CellFormat::Italic(true)).unwrap();
    d.format_cells(0, TABLE, bottom_right, &CellFormat::TextSize(6.0)).unwrap();
    let st = d.cell_state(0, TABLE, 1, 1).unwrap();
    assert!(st.bold && st.italic && st.align_h == 1 && st.align_v == 2 && st.margins == [10.0, 10.0, 5.0, 5.0], "{st:?}");
    assert!(d.format_cells(0, TABLE, bottom_right, &CellFormat::Borders { set: BorderSet::All, color: 0, width: -1.0 }).is_err());

    let bytes = d.save("x.pptx").unwrap();
    let slide = slide_xml(&bytes);
    // Blue 3 pt lines around the selection (and on the neighbours' facing sides), none inside.
    assert!(slide.matches(r#"w="38100""#).count() >= 8, "{slide}");
    assert!(slide.contains(r#"<a:srgbClr val="0000FF"/>"#) && slide.contains("<a:noFill/>"), "{slide}");
    assert!(slide.contains(r#"anchor="b""#) && slide.contains(r#"algn="ctr""#) && slide.contains(r#"marL="127000""#), "{slide}");
    assert!(slide.contains(r#"sz="2400""#) && slide.contains(r#"b="1""#) && slide.contains(r#"i="1""#) && slide.contains("00B050"), "{slide}");
    let mut again = DeckDoc::open(&bytes).unwrap();
    assert_eq!(again.cell_state(0, TABLE, 2, 2).unwrap(), d.cell_state(0, TABLE, 2, 2).unwrap());
    assert_eq!(cell_pixel(&again, 2, 2), [255, 0, 0]);

    // Back to the style's own fill and lines.
    again.format_cells(0, TABLE, all(), &CellFormat::ClearFormatting).unwrap();
    assert_eq!(again.cell_state(0, TABLE, 2, 2).unwrap().fill, None);
    assert_ne!(cell_pixel(&again, 2, 2), [255, 0, 0]);
    let slide = slide_xml(&again.save("y.pptx").unwrap());
    assert!(!slide.contains("FF0000") && !slide.contains("0000FF"), "{slide}");
    assert!(again.undo());
    assert_eq!(cell_pixel(&again, 2, 2), [255, 0, 0]);
}
