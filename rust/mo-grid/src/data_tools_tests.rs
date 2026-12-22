use super::*;

fn texts(doc: &GridDoc, range: (u32, u32, u32, u32)) -> Vec<String> {
    doc.cell_texts(0, range.0, range.1, range.2, range.3).unwrap()
}

fn hidden_rows(doc: &GridDoc) -> Vec<u32> {
    let mut rows: Vec<u32> = doc.wb().sheets[0].rows.iter().filter(|(_, r)| r.hidden).map(|(n, _)| *n).collect();
    rows.sort_unstable();
    rows
}

#[test]
fn sorts_only_the_table_around_the_cell_by_several_keys() {
    let mut doc = GridDoc::blank();
    doc.set_turkish(true);
    // A note above the table and a second table beside it, one empty column away.
    doc.set_input(0, 0, "Rapor").unwrap();
    for (r, row) in [["Ad", "Şehir", "Puan"], ["Zeynep", "İzmir", "5"], ["Ahmet", "Ankara", "7"], ["Çiğdem", "İzmir", "9"], ["Şule", "Ankara", "8"]]
        .iter()
        .enumerate()
    {
        for (c, v) in row.iter().enumerate() {
            doc.set_input(r as u32 + 2, c as u32, v).unwrap();
        }
    }
    doc.set_input(2, 4, "3").unwrap();
    doc.set_input(3, 4, "1").unwrap();
    assert_eq!(doc.current_region(4, 1), [2, 0, 6, 2]);
    assert_eq!(doc.current_region(2, 4), [2, 4, 3, 4]);
    // An empty cell far away is its own region: nothing to sort.
    assert_eq!(doc.current_region(20, 20), [20, 20, 20, 20]);
    assert!(!doc.sort_column(20, 20, true).unwrap());
    // By city, then by score high to low, the header row kept on top.
    doc.sort_range("A3:C7", Some(true), &[SortKey { col: 1, descending: false }, SortKey { col: 2, descending: true }]).unwrap();
    assert_eq!(texts(&doc, (2, 0, 5, 1)), ["Ad", "Şule", "Ahmet", "Çiğdem", "Zeynep"]);
    assert_eq!(texts(&doc, (0, 0, 1, 1)), ["Rapor"]);
    assert_eq!(texts(&doc, (2, 4, 2, 1)), ["3", "1"], "the table beside it stays as it was");
    // The quick sort works on the region too, in Turkish alphabet order.
    assert!(doc.sort_column(4, 0, true).unwrap());
    assert_eq!(texts(&doc, (3, 0, 4, 1)), ["Ahmet", "Çiğdem", "Şule", "Zeynep"]);
    assert_eq!(texts(&doc, (2, 4, 2, 1)), ["3", "1"]);
}

#[test]
fn pdf_page_setup_leaves_the_workbook_alone() {
    let mut doc = GridDoc::blank();
    doc.set_input(0, 0, "Gelir").unwrap();
    let saved = doc.save("a.xlsx").unwrap();
    let mut doc = GridDoc::open("a.xlsx", &saved, None).unwrap();
    let history = doc.execute("history.list", "{}").unwrap();
    let page = r#"{"orientation":"landscape","paper":"A3","gridlines":true,"titleRows":"1:1","fitWidth":1,"fitHeight":0}"#;
    let pdf = doc.export_pdf_with(&[0], page, r#"{"preset":"wide"}"#, true, None, false).unwrap();
    assert!(pdf.starts_with(b"%PDF"));
    assert!(!doc.is_dirty(), "making a PDF is no edit");
    assert_eq!(doc.execute("history.list", "{}").unwrap(), history);
    let again = doc.save("a.xlsx").unwrap();
    let back = GridDoc::open("a.xlsx", &again, None).unwrap();
    let sh = &back.wb().sheets[0];
    let original = GridDoc::open("a.xlsx", &saved, None).unwrap().wb().sheets[0].print.clone();
    assert_eq!(sh.print, original, "the saved page setup is the one the file had");
}

#[test]
fn finds_and_replaces_with_options() {
    let mut doc = GridDoc::blank();
    doc.set_input(0, 0, "Ankara").unwrap();
    doc.set_input(1, 0, "ankara merkez").unwrap();
    doc.set_input(2, 0, "=LEN(A1)").unwrap();
    doc.execute("home.insertSheet", "{}").unwrap();
    doc.set_input(0, 0, "ANKARA").unwrap();
    doc.set_active_sheet(0).unwrap();
    let at = |hits: Vec<CellHit>| hits.iter().map(|h| (h.sheet, h.row, h.col)).collect::<Vec<_>>();
    let all = FindOptions { workbook: true, ..FindOptions::default() };
    assert_eq!(at(doc.find_cells_with("ankara", &all).unwrap()), [(0, 0, 0), (0, 1, 0), (1, 0, 0)]);
    assert_eq!(at(doc.find_cells_with("ankara", &FindOptions { match_case: true, ..all }).unwrap()), [(0, 1, 0)]);
    assert_eq!(at(doc.find_cells_with("ankara", &FindOptions { whole_cell: true, ..all }).unwrap()), [(0, 0, 0), (1, 0, 0)]);
    assert_eq!(at(doc.find_cells_with("ankara", &FindOptions::default()).unwrap()), [(0, 0, 0), (0, 1, 0)], "this sheet only");
    // The formula's text is looked in only when asked; its value (6) otherwise.
    assert!(doc.find_cells_with("LEN", &all).unwrap().is_empty());
    assert_eq!(at(doc.find_cells_with("LEN", &FindOptions { formulas: true, ..all }).unwrap()), [(0, 2, 0)]);
    assert_eq!(at(doc.find_cells_with("6", &all).unwrap()), [(0, 2, 0)]);
    // Replace: whole cells only, as typed, on this sheet.
    let n = doc.replace_all_with("Ankara", "İzmir", &FindOptions { whole_cell: true, match_case: true, ..FindOptions::default() }).unwrap();
    assert_eq!(n, 1);
    assert_eq!(texts(&doc, (0, 0, 2, 1)), ["İzmir", "ankara merkez"]);
    assert_eq!(doc.cell_texts(1, 0, 0, 1, 1).unwrap(), ["ANKARA"]);
    // In formulas too when asked.
    assert_eq!(doc.replace_all_with("A1", "A2", &FindOptions { formulas: true, ..FindOptions::default() }).unwrap(), 1);
    assert_eq!(doc.edit_text(0, 2, 0).unwrap(), "=LEN(A2)");
}

#[test]
fn filters_by_condition_with_turkish_numbers() {
    let mut doc = GridDoc::blank();
    doc.set_turkish(true);
    for (r, (name, n)) in [("Ad", "Tutar"), ("a", "1,5"), ("b", "2,5"), ("c", "10"), ("d", "0,5")].iter().enumerate() {
        doc.set_input(r as u32, 0, name).unwrap();
        doc.set_input(r as u32, 1, n).unwrap();
    }
    doc.filter_rule(1, r#"{"custom":{"op":">","value":"1,5"}}"#).unwrap();
    assert!(doc.has_filter());
    assert_eq!(hidden_rows(&doc), [1, 4]);
    doc.filter_rule(1, r#"{"custom":{"op":">=","value":"1","op2":"<=","value2":"2,5","and":true}}"#).unwrap();
    assert_eq!(hidden_rows(&doc), [3, 4]);
    doc.filter_rule(1, r#"{"top":{"count":1}}"#).unwrap();
    assert_eq!(hidden_rows(&doc), [1, 2, 4]);
    doc.filter_rule(0, r#"{"custom":{"op":"contains","value":"b"}}"#).unwrap();
    assert_eq!(hidden_rows(&doc), [1, 2, 3, 4]);
    doc.remove_filter().unwrap();
    assert!(hidden_rows(&doc).is_empty());
}

#[test]
fn validation_rules_read_back_and_check_typed_values() {
    let mut doc = GridDoc::blank();
    doc.set_turkish(true);
    assert_eq!(doc.engine_value("1,5"), "1.5");
    assert_eq!(doc.engine_value("1.250"), "1250");
    assert_eq!(doc.engine_value("%20"), "0.2");
    assert_eq!(doc.engine_value("01.02.2026"), "46054");
    assert_eq!(doc.engine_value("Ankara"), "Ankara");
    assert_eq!(doc.engine_value("=TOPLA(A1;2)"), "=SUM(A1,2)");
    let rule = serde_json::json!({
        "range": "B2:B9", "type": "decimal", "operator": "between",
        "formula1": doc.engine_value("0,5"), "formula2": doc.engine_value("10"),
        "inputTitle": "Tutar", "inputMessage": "0,5 ile 10 arası", "errorStyle": "stop", "errorMessage": "Olmaz",
    });
    doc.execute("data.validation", &rule.to_string()).unwrap();
    let v = doc.validation_at(3, 1).unwrap();
    assert_eq!((v.kind.as_str(), v.operator.as_str(), v.formula1.as_str(), v.formula2.as_str()), ("decimal", "between", "0,5", "10"));
    assert_eq!((v.ranges.as_str(), v.input_message.as_str(), v.error_style.as_str()), ("B2:B9", "0,5 ile 10 arası", "stop"));
    assert!(doc.validation_at(0, 0).is_none());
    assert_eq!(doc.validate_input(3, 1, "2,5"), None);
    let refused = doc.validate_input(3, 1, "12").unwrap();
    assert!(refused.stop);
    assert_eq!(refused.message, "Olmaz");
    // A date rule shows its limit day first.
    let date = serde_json::json!({ "range": "C1", "type": "date", "operator": "greaterOrEqual", "formula1": doc.engine_value("01.02.2026"), "errorStyle": "warning" });
    doc.execute("data.validation", &date.to_string()).unwrap();
    let d = doc.validation_at(0, 2).unwrap();
    assert_eq!(d.formula1, "01.02.2026");
    assert!(!doc.validate_input(0, 2, "15.01.2026").unwrap().stop);
    assert_eq!(doc.validate_input(0, 2, "15.02.2026"), None);
    // A literal list without its quotes.
    doc.execute("data.validation", r#"{"range":"D1","type":"list","formula1":"Evet,Hayır"}"#).unwrap();
    assert_eq!(doc.validation_at(0, 3).unwrap().formula1, "Evet,Hayır");
    doc.execute("data.validation", r#"{"range":"B2:B9","clear":true}"#).unwrap();
    assert!(doc.validation_at(3, 1).is_none());
}

#[test]
fn names_the_error_a_cell_shows() {
    let mut doc = GridDoc::blank();
    doc.set_input(0, 0, "=1/0").unwrap();
    doc.set_input(0, 1, "5").unwrap();
    assert_eq!(doc.cell_error(0, 0, 0).unwrap().as_deref(), Some("#DIV/0!"));
    assert_eq!(doc.cell_error(0, 0, 1).unwrap(), None);
    assert!(doc.cell_error(3, 0, 0).is_err());
}

#[test]
fn tells_which_sheets_are_hidden() {
    let mut doc = GridDoc::blank();
    doc.execute("home.insertSheet", "{}").unwrap();
    assert_eq!(doc.hidden_sheets(), [false, false]);
    doc.execute("sheet.hide", r#"{"sheet":0}"#).unwrap();
    assert_eq!(doc.hidden_sheets(), [true, false]);
}
