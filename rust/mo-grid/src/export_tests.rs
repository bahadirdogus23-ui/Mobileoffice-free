//! Workbooks built from measurements and document tables (export.rs): they reopen through the
//! engine, numbers are numbers, formulas compute and Turkish table values are read right.

use gridcraft_engine::core::Value;

use super::export::*;
use super::*;

fn words() -> MeasureWords {
    MeasureWords {
        sheet: "Ölçümler".into(),
        points_sheet: "Noktalar".into(),
        no: "No".into(),
        name: "Ad".into(),
        kind: "Tür".into(),
        page: "Sayfa".into(),
        value: "Değer".into(),
        unit: "Birim".into(),
        area_m2: "Alan m²".into(),
        donum: "Dönüm".into(),
        hectare: "Hektar".into(),
        perimeter: "Çevre (m)".into(),
        scale: "Ölçek".into(),
        points: "Noktalar".into(),
        total: "Toplam".into(),
        point_no: "Nokta".into(),
        x: "X".into(),
        y: "Y".into(),
        z: "Z".into(),
    }
}

fn sample(with_pages: bool) -> MeasureExport {
    let row = |no: u32, kind: &str, value: f64, unit: &str, is_length: bool| MeasureRow {
        no,
        name: format!("{kind} {no}"),
        kind: kind.into(),
        page: with_pages.then_some(no),
        value: Some(value),
        unit: unit.into(),
        value_decimals: 2,
        is_length,
        scale: "1:100".into(),
        points_text: "0 0 | 3 4".into(),
        points: vec![(0.0, 0.0, None), (3.0, 4.0, None)],
        ..Default::default()
    };
    let mut area = row(3, "Alan", 1250.0, "m²", false);
    area.area_m2 = Some(1250.0);
    area.perimeter = Some(150.0);
    area.points = vec![(0.0, 0.0, None), (50.0, 0.0, None), (50.0, 25.0, None), (0.0, 25.0, None)];
    let mut area2 = row(5, "Alan", 750.5, "m²", false);
    area2.area_m2 = Some(750.5);
    area2.perimeter = Some(110.0);
    MeasureExport {
        words: words(),
        with_pages,
        decimals: 2,
        point_decimals: 3,
        rows: vec![row(1, "Mesafe", 5.0, "m", true), row(2, "Zincir \"uzunluk\"", 12.25, "m", true), area, row(4, "Açı", 90.0, "°", false), area2],
    }
}

fn value(doc: &GridDoc, sheet: usize, a1: &str) -> Value {
    let sh = &doc.wb().sheets[sheet];
    sh.value(gridcraft_engine::core::CellRef::parse(a1).unwrap())
}

fn number(doc: &GridDoc, sheet: usize, a1: &str) -> f64 {
    match value(doc, sheet, a1) {
        Value::Number(n) => n,
        other => panic!("{a1} is not a number: {other:?}"),
    }
}

#[test]
fn measurement_workbook_reopens_with_numbers_and_computed_totals() {
    let bytes = measurements_xlsx(&sample(false)).unwrap();
    assert!(bytes.starts_with(b"PK"));
    let doc = GridDoc::open("olcumler.xlsx", &bytes, None).unwrap();
    assert_eq!(doc.sheet_names(), vec!["Ölçümler", "Noktalar"]);
    // Header, five measurements, the totals row.
    assert_eq!(doc.used_size(0).unwrap(), UsedSize { rows: 7, cols: 11 });
    let header = doc.cell_texts(0, 0, 0, 1, 11).unwrap();
    assert_eq!(header, ["No", "Ad", "Tür", "Değer", "Birim", "Alan m²", "Dönüm", "Hektar", "Çevre (m)", "Ölçek", "Noktalar"]);

    // Real numbers, not text.
    assert_eq!(number(&doc, 0, "A2"), 1.0);
    assert_eq!(number(&doc, 0, "D3"), 12.25);
    assert_eq!(number(&doc, 0, "F4"), 1250.0);
    assert_eq!(number(&doc, 0, "G4"), 1.25);
    assert_eq!(number(&doc, 0, "H4"), 0.125);
    assert_eq!(value(&doc, 0, "B2"), Value::Text("Mesafe 1".into()));
    // Lengths add up by kind (the angle is left out), areas and perimeters by column.
    assert_eq!(doc.edit_text(0, 6, 3).unwrap(), "=SUMIF(C2:C6,\"Mesafe\",D2:D6)+SUMIF(C2:C6,\"Zincir \"\"uzunluk\"\"\",D2:D6)");
    assert!((number(&doc, 0, "D7") - 17.25).abs() < 1e-9);
    assert!((number(&doc, 0, "F7") - 2000.5).abs() < 1e-9);
    assert!((number(&doc, 0, "G7") - 2.0005).abs() < 1e-9);
    assert!((number(&doc, 0, "I7") - 260.0).abs() < 1e-9);
    assert_eq!(doc.cell_texts(0, 6, 1, 1, 1).unwrap(), ["Toplam"]);

    // Number formats with thousands grouping (shown "1.250,00" the Turkish way).
    let mut tr = GridDoc::open("olcumler.xlsx", &bytes, None).unwrap();
    tr.set_turkish(true);
    assert_eq!(tr.cell_texts(0, 3, 5, 1, 1).unwrap(), ["1.250,00"]);
    assert_eq!(tr.cell_texts(0, 6, 5, 1, 1).unwrap(), ["2.000,50"]);

    // The header is bold and frozen, with an AutoFilter over the measurements only.
    let sh = &doc.wb().sheets[0];
    assert_eq!(sh.freeze, Some((1, 0)));
    let filter = sh.autofilter.as_ref().expect("an AutoFilter");
    assert_eq!(filter.range.a1(), "A1:K6");
    let looks = doc.cell_looks(0, 0, 0, 1, 1).unwrap();
    assert!(looks[0].bold, "the header is bold");
    assert!(doc.cell_looks(0, 6, 1, 1, 1).unwrap()[0].bold, "the totals row is bold");
    assert!(!doc.cell_looks(0, 1, 1, 1, 1).unwrap()[0].bold);

    // One row per point.
    assert_eq!(doc.used_size(1).unwrap(), UsedSize { rows: 1 + 2 + 2 + 4 + 2 + 2, cols: 5 });
    assert_eq!(doc.cell_texts(1, 0, 0, 1, 5).unwrap(), ["No", "Ad", "Nokta", "X", "Y"]);
    assert_eq!(number(&doc, 1, "A6"), 3.0);
    assert_eq!(number(&doc, 1, "C8"), 3.0);
    assert_eq!(number(&doc, 1, "D7"), 50.0);
    assert_eq!(number(&doc, 1, "E8"), 25.0);
}

#[test]
fn pdf_measurements_have_a_page_column() {
    let bytes = measurements_xlsx(&sample(true)).unwrap();
    let doc = GridDoc::open("olcumler.xlsx", &bytes, None).unwrap();
    assert_eq!(doc.used_size(0).unwrap().cols, 12);
    assert_eq!(doc.cell_texts(0, 0, 3, 1, 1).unwrap(), ["Sayfa"]);
    assert_eq!(number(&doc, 0, "D4"), 3.0);
    assert!((number(&doc, 0, "E7") - 17.25).abs() < 1e-9);
    assert!((number(&doc, 0, "G7") - 2000.5).abs() < 1e-9);
}

#[test]
fn no_measurements_still_make_a_workbook() {
    let mut e = sample(false);
    e.rows.clear();
    let doc = GridDoc::open("x.xlsx", &measurements_xlsx(&e).unwrap(), None).unwrap();
    assert_eq!(doc.used_size(0).unwrap(), UsedSize { rows: 1, cols: 11 });
}

#[test]
fn turkish_table_values_become_numbers() {
    let n = |t: &str| match table_cell(t) {
        OutCell::Number { value, format } => (value, format),
        other => panic!("{t:?} is not a number: {other:?}"),
    };
    let close = |a: f64, b: f64| (a - b).abs() < 1e-12;
    let (v, f) = n("1.234,56");
    assert!(close(v, 1234.56));
    assert_eq!(f.as_deref(), Some("#,##0.00"));
    let (v, f) = n("%20");
    assert!(close(v, 0.2));
    assert_eq!(f.as_deref(), Some("0%"));
    let (v, f) = n("%12,5");
    assert!(close(v, 0.125));
    assert_eq!(f.as_deref(), Some("0.0%"));
    let (v, f) = n("12,5 ₺");
    assert!(close(v, 12.5));
    assert_eq!(f.as_deref(), Some("#,##0.0 \"₺\""));
    let (v, f) = n("₺1.250");
    assert!(close(v, 1250.0));
    assert_eq!(f.as_deref(), Some("#,##0 \"₺\""));
    let (v, _) = n("1.250.000 TL");
    assert!(close(v, 1_250_000.0));
    let (v, f) = n("-3,75");
    assert!(close(v, -3.75));
    assert_eq!(f.as_deref(), Some("#,##0.00"));
    let (v, f) = n("2026");
    assert!(close(v, 2026.0));
    assert_eq!(f, None);
    let (v, _) = n("1\u{a0}250,5");
    assert!(close(v, 1250.5));
    // Text stays text: dates, codes with a leading zero, English decimals, words.
    for t in ["31.10.2026", "0532 123 45 67", "007", "1.5", "Toplam", "12,5 ₺ fazlası", "A-12", "%", "₺", "1,2,3"] {
        assert!(matches!(table_cell(t), OutCell::Text(_)), "{t:?} should stay text: {:?}", table_cell(t));
    }
    assert_eq!(table_cell("  "), OutCell::Empty);
}

#[test]
fn table_workbook_keeps_texts_numbers_and_merges() {
    // | Kalem (merged over two columns) | Tutar |
    // | Çimento | 50 kg   | 1.250,00 ₺ |
    // | KDV     | %20     | =formül    |
    let table = DocTable {
        rows: 3,
        cols: 3,
        cells: ["Kalem", "", "Tutar", "Çimento", "50 kg", "1.250,00 ₺", "KDV", "%20", "=SUM(A1)"].map(String::from).to_vec(),
        merges: vec![[0, 0, 1, 2], [5, 5, 2, 2]],
    };
    let bytes = table_xlsx("Tablo", &table).unwrap();
    let doc = GridDoc::open("tablo.xlsx", &bytes, None).unwrap();
    assert_eq!(doc.sheet_names(), vec!["Tablo"]);
    assert_eq!(doc.merges(0).unwrap(), vec![[0, 0, 0, 1]]);
    assert_eq!(value(&doc, 0, "A2"), Value::Text("Çimento".into()));
    assert_eq!(value(&doc, 0, "B2"), Value::Text("50 kg".into()));
    assert_eq!(number(&doc, 0, "C2"), 1250.0);
    assert!((number(&doc, 0, "B3") - 0.2).abs() < 1e-12);
    // Text that looks like a formula stays text.
    assert_eq!(value(&doc, 0, "C3"), Value::Text("=SUM(A1)".into()));
    let mut tr = GridDoc::open("tablo.xlsx", &bytes, None).unwrap();
    tr.set_turkish(true);
    assert_eq!(tr.cell_texts(0, 1, 2, 1, 1).unwrap(), ["1.250,00 ₺"]);
    assert_eq!(tr.cell_texts(0, 2, 1, 1, 1).unwrap(), ["20%"]);
    assert!(doc.cell_looks(0, 0, 2, 1, 1).unwrap()[0].bold, "the first row is a header");
    assert!(table_xlsx("x", &DocTable::default()).is_err());
}

#[test]
fn sheet_names_are_made_valid_and_unique() {
    let sheets = [
        OutSheet { name: "A/B: [özet]".into(), ..Default::default() },
        OutSheet { name: "ab [ÖZET]".into(), ..Default::default() },
        OutSheet { name: "".into(), ..Default::default() },
    ];
    let doc = GridDoc::open("x.xlsx", &workbook_xlsx(&sheets).unwrap(), None).unwrap();
    let names = doc.sheet_names();
    assert_eq!(names[0], "AB özet");
    assert_eq!(names.len(), 3);
    assert_ne!(names[0].to_lowercase(), names[1].to_lowercase());
}
