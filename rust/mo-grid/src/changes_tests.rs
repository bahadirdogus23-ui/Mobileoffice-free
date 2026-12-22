use super::*;

/// A blank workbook whose first look has been taken.
fn seen() -> GridDoc {
    let mut doc = GridDoc::blank();
    assert!(doc.changes(0).sheets, "the first look reports everything");
    doc
}

#[test]
fn nothing_changed_reports_nothing() {
    let mut doc = seen();
    assert_eq!(doc.changes(0), Changes::default());
    // Moving the engine's selection and reading do not change the workbook.
    doc.execute("selection.set", r#"{"range": "C3"}"#).unwrap();
    let _ = doc.cell_texts(0, 0, 0, 10, 10).unwrap();
    assert!(!doc.changes(0).any());
}

#[test]
fn a_typed_value_reports_its_cell_and_the_formulas_it_feeds() {
    let mut doc = seen();
    doc.set_input(0, 0, "1").unwrap();
    doc.set_input(500, 3, "=A1*2").unwrap();
    let _ = doc.changes(0);
    doc.set_input(0, 0, "5").unwrap();
    let c = doc.changes(0);
    assert!(c.cells && !c.all_cells && !c.sizes && !c.sheets && !c.merges, "{c:?}");
    // The typed cell and, far below it, the formula's new result.
    assert_eq!(c.areas, vec![[0, 0, 0, 0], [500, 3, 500, 3]]);
    assert_eq!(doc.cell_texts(0, 500, 3, 1, 1).unwrap(), ["10"]);
    // Read once: the next look finds nothing new.
    assert!(!doc.changes(0).any());
}

#[test]
fn changes_add_up_until_read_and_undo_counts_as_a_change() {
    let mut doc = seen();
    doc.set_input(2, 1, "a").unwrap();
    doc.set_input(70, 4, "b").unwrap();
    let c = doc.changes(0);
    assert_eq!(c.areas, vec![[2, 1, 2, 1], [70, 4, 70, 4]]);
    doc.execute("edit.undo", "{}").unwrap();
    let c = doc.changes(0);
    assert!(c.cells, "{c:?}");
    assert_eq!(c.areas, vec![[70, 4, 70, 4]]);
}

#[test]
fn a_format_is_a_cell_change() {
    let mut doc = seen();
    doc.execute("home.bold", r#"{"range": "B2:C3", "on": true}"#).unwrap();
    let c = doc.changes(0);
    assert!(c.cells && !c.all_cells, "{c:?}");
    assert_eq!(c.areas, vec![[1, 1, 2, 2]]);
}

#[test]
fn sizes_and_hidden_lines_are_reported_as_sizes() {
    let mut doc = seen();
    doc.execute("home.columnWidth", r#"{"cols": "B:B", "width": 120}"#).unwrap();
    let c = doc.changes(0);
    assert!(c.sizes && !c.cells, "{c:?}");
    doc.execute("home.hideRows", r#"{"rows": "4:6"}"#).unwrap();
    assert!(doc.changes(0).sizes);
    let s = doc.sizes(0).unwrap();
    assert_eq!(s.rows, vec![(3, 0.0), (4, 0.0), (5, 0.0)]);
    assert_eq!(s.cols, vec![(1, 120.0)]);
}

#[test]
fn view_merges_notes_links_and_charts_are_told_apart() {
    let mut doc = seen();
    doc.execute("view.freezeTopRow", "{}").unwrap();
    let c = doc.changes(0);
    assert!(c.view && !c.cells && !c.sizes, "{c:?}");
    doc.execute("view.zoom", r#"{"percent": 150}"#).unwrap();
    assert!(doc.changes(0).view);
    doc.execute("home.mergeCenter", r#"{"range": "A1:B1"}"#).unwrap();
    assert!(doc.changes(0).merges);
    doc.execute("review.newNote", r#"{"cell": "C3", "text": "not"}"#).unwrap();
    let c = doc.changes(0);
    assert!(c.notes && !c.merges, "{c:?}");
    doc.execute("insert.link", r#"{"cell": "D4", "target": "https://example.org", "text": "x"}"#).unwrap();
    let c = doc.changes(0);
    assert!(c.links && c.all_cells && c.cells && c.areas.is_empty(), "{c:?}");
    doc.set_input(0, 5, "1").unwrap();
    doc.set_input(1, 5, "2").unwrap();
    let _ = doc.changes(0);
    doc.execute("insert.chart", r#"{"type": "column", "range": "F1:F2", "at": "H1"}"#).unwrap();
    assert!(doc.changes(0).charts);
}

#[test]
fn conditional_formats_change_every_cell() {
    let mut doc = seen();
    doc.execute("home.conditionalFormat", r#"{"range": "A1:A3", "rule": {"type": "colorScale"}}"#).unwrap();
    let c = doc.changes(0);
    assert!(c.cells && c.all_cells && c.areas.is_empty(), "{c:?}");
}

#[test]
fn sheets_and_other_sheets_are_reported() {
    let mut doc = seen();
    doc.execute("home.insertSheet", "{}").unwrap();
    assert!(doc.changes(0).sheets);
    let other = (0..doc.sheet_names().len() as u32).find(|&s| s != doc.active_sheet()).unwrap();
    // An edit on the active sheet, looked at from the other one.
    doc.set_input(0, 0, "x").unwrap();
    let c = doc.changes(other);
    assert!(c.other_sheets && !c.cells && !c.sheets, "{c:?}");
}

#[test]
fn inserting_rows_reports_the_cells_below() {
    let mut doc = seen();
    for r in [0, 100, 1000] {
        doc.set_input(r, 0, "v").unwrap();
    }
    let _ = doc.changes(0);
    doc.execute("home.insertRows", r#"{"rows": "50:50"}"#).unwrap();
    let c = doc.changes(0);
    assert!(c.cells, "{c:?}");
    let covers = |r: u32| c.all_cells || c.areas.iter().any(|a| a[0] <= r && r <= a[2]);
    // Where the values were and where they went.
    assert!([100, 101, 1000, 1001].into_iter().all(covers), "{c:?}");
    assert!(!c.areas.iter().any(|a| a[0] == 0), "row 1 did not move: {c:?}");
}

#[test]
fn sparse_sizes_match_every_line() {
    let mut doc = GridDoc::blank();
    doc.execute("home.columnWidth", r#"{"cols": "C:E", "width": 90}"#).unwrap();
    doc.execute("home.rowHeight", r#"{"rows": "10:2000", "height": 31}"#).unwrap();
    doc.execute("home.hideRows", r#"{"rows": "15:16"}"#).unwrap();
    doc.execute("home.hideColumns", r#"{"cols": "H:H"}"#).unwrap();
    doc.set_input(5, 5, "wrapped text that is long").unwrap();
    let s = doc.sizes(0).unwrap();
    let sh = &doc.wb().sheets[0];
    assert!((0..30).all(|c| s.col(c) == sh.col_width(c)), "{s:?}");
    assert!((0..3000).all(|r| s.row(r) == sh.row_height(r)));
    assert!(s.rows.len() < 2000 && s.rows.windows(2).all(|w| w[0].0 < w[1].0));
}

#[test]
fn the_remembered_used_area_follows_every_edit() {
    let mut doc = GridDoc::blank();
    let full = |doc: &GridDoc| {
        let r = doc.wb().sheets[0].used_range();
        r.map_or(UsedSize { rows: 0, cols: 0 }, |r| UsedSize { rows: r.end.row + 1, cols: r.end.col + 1 })
    };
    let steps: [&dyn Fn(&mut GridDoc); 10] = [
        &|d| d.set_input(4, 2, "a").unwrap(),
        &|d| d.set_input(9, 5, "b").unwrap(),
        &|d| d.set_input(6, 3, "c").unwrap(),
        // Inside: the area stays.
        &|d| d.set_input(6, 3, "").unwrap(),
        // On the edge: counted again.
        &|d| d.set_input(9, 5, "").unwrap(),
        &|d| {
            d.execute("home.insertRows", r#"{"rows": "1:3"}"#).unwrap();
        },
        &|d| {
            d.execute("home.bold", r#"{"range": "H20", "on": true}"#).unwrap();
        },
        &|d| {
            d.execute("edit.undo", "{}").unwrap();
        },
        &|d| {
            d.execute("home.deleteColumns", r#"{"cols": "A:B"}"#).unwrap();
        },
        &|d| {
            d.execute("edit.clearContents", r#"{"range": "A1:Z100"}"#).unwrap();
        },
    ];
    assert_eq!(doc.used_size(0).unwrap(), full(&doc));
    for step in steps {
        step(&mut doc);
        assert_eq!(doc.used_size(0).unwrap(), full(&doc));
    }
}

#[test]
fn conditional_formats_follow_a_changed_value() {
    let mut doc = GridDoc::blank();
    for (r, v) in ["1", "2", "3"].iter().enumerate() {
        doc.set_input(r as u32, 0, v).unwrap();
    }
    doc.execute("home.conditionalFormat", r#"{"range": "A1:A3", "rule": {"type": "colorScale"}}"#).unwrap();
    let before = doc.cell_looks(0, 0, 0, 3, 1).unwrap();
    // Read again unchanged: the same (from what was kept).
    assert_eq!(doc.cell_looks(0, 0, 0, 3, 1).unwrap(), before);
    // The top value becomes the lowest: its colour moves to the other end of the scale.
    doc.set_input(2, 0, "-5").unwrap();
    let after = doc.cell_looks(0, 0, 0, 3, 1).unwrap();
    assert_ne!(after[2].fill, before[2].fill);
    assert_eq!(after[2].fill, {
        let mut fresh = GridDoc::blank();
        for (r, v) in ["1", "2", "-5"].iter().enumerate() {
            fresh.set_input(r as u32, 0, v).unwrap();
        }
        fresh.execute("home.conditionalFormat", r#"{"range": "A1:A3", "rule": {"type": "colorScale"}}"#).unwrap();
        fresh.cell_looks(0, 2, 0, 1, 1).unwrap()[0].fill
    });
}
