//! Dates, times, error names, fill lists and CSV files the Turkish way (Turkish mode on), and
//! the English way unchanged (Turkish mode off).

use super::*;
use gridcraft_engine::core::Value;
use gridcraft_engine::core::date::{DateSystem, datetime_from_serial};

/// The value of a cell of the first sheet.
fn value(doc: &GridDoc, row: u32, col: u32) -> Value {
    doc.wb().sheets[0].value(gridcraft_engine::cell(row, col))
}

/// (year, month, day, hour, minute) of a date cell; panics when it holds no number.
fn ymdhm(doc: &GridDoc, row: u32, col: u32) -> (i32, u32, u32, u32, u32) {
    let Value::Number(n) = value(doc, row, col) else { panic!("not a number: {:?}", value(doc, row, col)) };
    let d = datetime_from_serial(DateSystem::D1900, n).unwrap();
    (d.year, d.month, d.day, d.hour, d.minute)
}

fn shown(doc: &GridDoc, row: u32, col: u32) -> String {
    doc.cell_texts(0, row, col, 1, 1).unwrap().remove(0)
}

fn turkish() -> GridDoc {
    let mut doc = GridDoc::blank();
    doc.set_turkish(true);
    doc
}

#[test]
fn dates_typed_day_first_are_read_day_first() {
    let mut doc = turkish();
    doc.set_input(0, 0, "05.03.2026").unwrap();
    assert_eq!(ymdhm(&doc, 0, 0), (2026, 3, 5, 0, 0), "5 March, not 3 May");
    doc.set_input(1, 0, "31.10.2026").unwrap();
    assert_eq!(ymdhm(&doc, 1, 0), (2026, 10, 31, 0, 0), "a date, not text");
    doc.set_input(2, 0, "1.3.26").unwrap();
    assert_eq!(ymdhm(&doc, 2, 0), (2026, 3, 1, 0, 0));
    doc.set_input(3, 0, "31/10/2026").unwrap();
    assert_eq!(ymdhm(&doc, 3, 0), (2026, 10, 31, 0, 0));
    doc.set_input(4, 0, "14:30").unwrap();
    assert!(matches!(value(&doc, 4, 0), Value::Number(n) if (n - 14.5 / 24.0).abs() < 1e-9));
    doc.set_input(5, 0, "31.10.2026 14:30").unwrap();
    assert_eq!(ymdhm(&doc, 5, 0), (2026, 10, 31, 14, 30));
    doc.set_input(6, 0, "05-03-2026").unwrap();
    assert_eq!(ymdhm(&doc, 6, 0), (2026, 3, 5, 0, 0));
    // Shown and edited the Turkish way.
    assert_eq!(shown(&doc, 0, 0), "05.03.2026");
    assert_eq!(shown(&doc, 1, 0), "31.10.2026");
    assert_eq!(shown(&doc, 4, 0), "14:30");
    assert_eq!(shown(&doc, 5, 0), "31.10.2026 14:30");
    assert_eq!(doc.edit_text(0, 0, 0).unwrap(), "05.03.2026");
    assert_eq!(doc.edit_text(0, 5, 0).unwrap(), "31.10.2026 14:30");
    assert_eq!(doc.edit_text(0, 4, 0).unwrap(), "14:30");
    // Typing the edit text back keeps the value.
    let before = value(&doc, 5, 0);
    let again = doc.edit_text(0, 5, 0).unwrap();
    doc.set_input(5, 0, &again).unwrap();
    assert_eq!(value(&doc, 5, 0), before);
    // Files keep the standard short date, which Excel shows in each reader's own way.
    assert!(doc.execute("cell.get", r#"{"cell":"A1"}"#).unwrap().contains("m/d/yyyy"));
}

#[test]
fn things_that_only_look_like_dates_stay_as_they_were() {
    let mut doc = turkish();
    for (r, text) in ["1.2.3", "10.0.1", "32.01.2026", "29.02.2027", "192.168.1.1", "0.5.2026"].iter().enumerate() {
        doc.set_input(r as u32, 0, text).unwrap();
        assert_eq!(value(&doc, r as u32, 0), Value::text(*text), "{text}");
    }
    // Numbers keep reading as numbers.
    doc.set_input(10, 0, "1.250.000").unwrap();
    assert_eq!(value(&doc, 10, 0), Value::Number(1_250_000.0));
    // Codes with leading zeros behave as before.
    let mut english = GridDoc::blank();
    english.set_input(0, 0, "007").unwrap();
    doc.set_input(11, 0, "007").unwrap();
    assert_eq!(value(&doc, 11, 0), value(&english, 0, 0));
    // A cell formatted as text keeps what was typed.
    doc.execute("home.numberFormat", r#"{"range":"B1","format":"Text"}"#).unwrap();
    doc.set_input(0, 1, "05.03.2026").unwrap();
    assert_eq!(value(&doc, 0, 1), Value::text("05.03.2026"));
    doc.set_input(0, 1, "1.250,5").unwrap();
    assert_eq!(value(&doc, 0, 1), Value::text("1.250,5"));
}

#[test]
fn english_mode_reads_dates_as_before() {
    let mut doc = GridDoc::blank();
    doc.set_input(0, 0, "05.03.2026").unwrap();
    assert_eq!(ymdhm(&doc, 0, 0), (2026, 5, 3, 0, 0), "month first, as the engine reads it");
    doc.set_input(1, 0, "3/5/2026").unwrap();
    assert_eq!(shown(&doc, 1, 0), "3/5/2026");
    assert_eq!(doc.edit_text(0, 1, 0).unwrap(), "3/5/2026");
}

#[test]
fn default_date_formats_show_the_turkish_way() {
    let mut doc = GridDoc::blank();
    // 5 March 2026, 14:30 in each of Excel's built-in date and time formats.
    let formats = [
        ("m/d/yyyy", "05.03.2026", "3/5/2026"),
        ("m/d/yy", "05.03.26", "3/5/26"),
        ("d-mmm-yy", "05.Mar.26", "5-Mar-26"),
        ("d-mmm", "05.Mar", "5-Mar"),
        ("mmm-yy", "Mar.26", "Mar-26"),
        ("m/d/yyyy h:mm", "05.03.2026 14:30", "3/5/2026 14:30"),
        ("h:mm AM/PM", "14:30", "2:30 PM"),
        ("h:mm:ss AM/PM", "14:30:00", "2:30:00 PM"),
    ];
    for (r, (code, _, _)) in formats.iter().enumerate() {
        doc.set_input(r as u32, 0, "=DATE(2026,3,5)+TIME(14,30,0)").unwrap();
        let params = serde_json::json!({ "range": format!("A{}", r + 1), "code": code });
        doc.execute("home.numberFormat", &params.to_string()).unwrap();
    }
    for (r, (code, _, en)) in formats.iter().enumerate() {
        assert_eq!(shown(&doc, r as u32, 0), *en, "{code}");
    }
    doc.set_turkish(true);
    for (r, (code, tr, _)) in formats.iter().enumerate() {
        assert_eq!(shown(&doc, r as u32, 0), *tr, "{code}");
    }
    // Month names in Turkish.
    doc.set_input(10, 0, "=TARİH(2026;8;5)").unwrap();
    doc.execute("home.numberFormat", r#"{"range":"A11","code":"d-mmm-yy"}"#).unwrap();
    assert_eq!(shown(&doc, 10, 0), "05.Ağu.26");
    // A format someone chose stays as chosen; the file never changes.
    doc.execute("home.numberFormat", r#"{"range":"A1","code":"yyyy-mm-dd"}"#).unwrap();
    assert_eq!(shown(&doc, 0, 0), "2026-03-05");
    // =BUGÜN() gets the short date, shown day first.
    doc.set_input(11, 0, "=TARİH(2026;12;1)").unwrap();
    assert_eq!(shown(&doc, 11, 0), "01.12.2026");
}

#[test]
fn errors_are_named_in_turkish() {
    let mut doc = turkish();
    doc.set_input(0, 0, "=1/0").unwrap();
    doc.set_input(1, 0, "=DÜŞEYARA(\"x\";C1:D2;2;YANLIŞ)").unwrap();
    doc.set_input(2, 0, "=TOPLA(\"a\"+1)").unwrap();
    doc.set_input(3, 0, "=BILINMEZ(1)").unwrap();
    doc.set_input(4, 0, "#YOK").unwrap();
    assert_eq!(doc.cell_texts(0, 0, 0, 5, 1).unwrap(), ["#BÖL/0!", "#YOK", "#DEĞER!", "#AD?", "#YOK"]);
    assert_eq!(value(&doc, 4, 0), Value::Error(gridcraft_engine::core::CellError::NA));
    assert_eq!(doc.edit_text(0, 4, 0).unwrap(), "#YOK");
    // In formulas both ways.
    doc.set_input(5, 0, "=EĞERHATA(A1;#YOK)").unwrap();
    assert!(doc.execute("cell.get", r#"{"cell":"A6"}"#).unwrap().contains("IFERROR(A1,#N/A)"));
    assert_eq!(doc.edit_text(0, 5, 0).unwrap(), "=EĞERHATA(A1;#YOK)");
    doc.set_turkish(false);
    assert_eq!(shown(&doc, 0, 0), "#DIV/0!");
}

#[test]
fn turkish_function_names_round_trip() {
    let mut doc = turkish();
    for r in 0..5 {
        doc.set_input(r, 1, &(5 - r).to_string()).unwrap();
    }
    let formulas = [
        "=ÇAPRAZEŞLEŞTİR(3;B1:B5)",
        "=RANK.EŞİT(B1;B1:B5)",
        "=ALTTOPLAM(9;B1:B5)",
        "=TOPLAMA(9;6;B1:B5)",
        "=ELEMAN(2;\"a\";\"b\")",
        "=STDSAPMA.S(B1:B5)",
        "=KUVVET(2;10)",
        "=ÜS(0)",
        "=YILORAN(TARİH(2026;1;1);TARİH(2026;7;1))",
        "=İÇ_VERİM_ORANI(C1:C3)",
        "=KÖPRÜ(\"https://example.com\";\"bağlantı\")",
        "=TOPLA(SIRALI(3))",
        "=İNDİS(SIRALAÖLÇÜT(B1:B5;B1:B5;1);1)",
        "=İNDİS(DEVRİK_DÖNÜŞÜM(B1:B5);1;2)",
        "=İNDİS(METİNBÖL(\"a b\";\" \");1;2)",
    ];
    for (r, f) in formulas.iter().enumerate() {
        doc.set_input(r as u32, 4, f).unwrap();
        assert_eq!(doc.edit_text(0, r as u32, 4).unwrap(), *f);
    }
    let shown = doc.cell_texts(0, 0, 4, formulas.len() as u32, 1).unwrap();
    assert_eq!(shown[0], "3");
    assert_eq!(shown[1], "1");
    assert_eq!(shown[2], "15");
    assert_eq!(shown[4], "b");
    assert_eq!(shown[6], "1024");
    assert_eq!(shown[7], "1");
    assert_eq!(shown[11], "6");
    assert_eq!(shown[12], "1");
    assert_eq!(shown[13], "4");
    assert_eq!(shown[14], "b");
    // The file keeps the English names.
    assert!(doc.execute("cell.get", r#"{"cell":"E1"}"#).unwrap().contains("XMATCH(3,B1:B5)"));
}

#[test]
fn autofill_continues_turkish_months_and_days() {
    let mut doc = turkish();
    doc.set_input(0, 0, "Ocak").unwrap();
    doc.set_input(0, 1, "Pazartesi").unwrap();
    doc.set_input(0, 2, "Oca").unwrap();
    doc.set_input(0, 3, "Pzt").unwrap();
    doc.set_input(0, 4, "Mar").unwrap();
    doc.execute("edit.autoFill", r#"{"source":"A1:E1","target":"A1:E4"}"#).unwrap();
    let texts = doc.cell_texts(0, 0, 0, 4, 5).unwrap();
    let col = |c: usize| (0..4).map(|r| texts[r * 5 + c].clone()).collect::<Vec<_>>();
    assert_eq!(col(0), ["Ocak", "Şubat", "Mart", "Nisan"]);
    assert_eq!(col(1), ["Pazartesi", "Salı", "Çarşamba", "Perşembe"]);
    assert_eq!(col(2), ["Oca", "Şub", "Mar", "Nis"]);
    assert_eq!(col(3), ["Pzt", "Sal", "Çar", "Per"]);
    assert_eq!(col(4), ["Mar", "Nis", "May", "Haz"]);
    assert!(doc.is_dirty());
    // The lists are a setting, not part of the file: a fresh document is not changed by them.
    let fresh = turkish();
    assert!(!fresh.is_dirty());
    // English mode keeps the English lists.
    let mut en = GridDoc::blank();
    en.set_input(0, 0, "Mar").unwrap();
    en.execute("edit.autoFill", r#"{"source":"A1","target":"A1:A2"}"#).unwrap();
    assert_eq!(en.cell_texts(0, 1, 0, 1, 1).unwrap()[0], "Apr");
    // Undo keeps them too.
    doc.execute("edit.undo", "{}").unwrap();
    doc.set_input(5, 0, "Aralık").unwrap();
    doc.execute("edit.autoFill", r#"{"source":"A6","target":"A6:A7"}"#).unwrap();
    assert_eq!(shown(&doc, 6, 0), "Ocak");
}

#[test]
fn semicolon_csv_opens_with_turkish_numbers_and_dates() {
    let csv = "Tarih;Tutar;Kod;Not\n05.03.2026;1.234,56;007;Ankara, Çankaya\n31.10.2026;-12,5;1.2.3;%20\n";
    let mut doc = GridDoc::open("rapor.csv", csv.as_bytes(), None).unwrap();
    doc.set_turkish(true);
    assert!(!doc.is_dirty(), "opening never counts as a change");
    assert_eq!(ymdhm(&doc, 1, 0), (2026, 3, 5, 0, 0));
    assert_eq!(ymdhm(&doc, 2, 0), (2026, 10, 31, 0, 0));
    assert_eq!(value(&doc, 1, 1), Value::Number(1234.56));
    assert_eq!(value(&doc, 2, 1), Value::Number(-12.5));
    assert_eq!(value(&doc, 2, 2), Value::text("1.2.3"));
    assert_eq!(value(&doc, 1, 3), Value::text("Ankara, Çankaya"));
    assert_eq!(value(&doc, 2, 3), Value::Number(0.2));
    assert_eq!(shown(&doc, 1, 0), "05.03.2026");
    assert_eq!(shown(&doc, 1, 1), "1234,56");
    // Saved for Turkish Excel: `;` between fields, decimal comma, day-first dates.
    let out = String::from_utf8(doc.save_turkish_csv().unwrap()).unwrap();
    let out = out.trim_start_matches('\u{feff}');
    let lines: Vec<&str> = out.lines().collect();
    assert_eq!(lines[0], "Tarih;Tutar;Kod;Not");
    assert_eq!(lines[1], "05.03.2026;1234,56;7;Ankara, Çankaya");
    assert_eq!(lines[2], "31.10.2026;-12,5;1.2.3;20%");
    // And reads back the same.
    let mut again = GridDoc::open("rapor.csv", out.as_bytes(), None).unwrap();
    again.set_turkish(true);
    for (r, c) in [(1, 0), (1, 1), (2, 0), (2, 1), (2, 2)] {
        assert_eq!(value(&again, r, c), value(&doc, r, c), "{r},{c}");
    }
    // A comma CSV and English mode read as before.
    let en = GridDoc::open("rapor.csv", csv.as_bytes(), None).unwrap();
    assert_eq!(value(&en, 1, 1), Value::text("1.234,56"));
    let comma = GridDoc::open("r.csv", b"a,b\n\"1,5\",2\n", None).unwrap();
    let mut comma_tr = GridDoc::open("r.csv", b"a,b\n\"1,5\",2\n", None).unwrap();
    comma_tr.set_turkish(true);
    assert_eq!(value(&comma_tr, 1, 0), value(&comma, 1, 0));
}

#[test]
fn csv_quotes_fields_that_hold_the_separator() {
    let mut doc = turkish();
    doc.set_input(0, 0, "a;b").unwrap();
    doc.set_input(0, 1, "\"tırnak\"").unwrap();
    doc.set_input(0, 2, "2,5").unwrap();
    let out = String::from_utf8(doc.save_turkish_csv().unwrap()).unwrap();
    assert!(out.starts_with('\u{feff}'), "a BOM, so Excel reads UTF-8");
    assert_eq!(out.trim_start_matches('\u{feff}').lines().next().unwrap(), "\"a;b\";\"\"\"tırnak\"\"\";2,5");
}
