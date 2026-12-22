use super::*;

fn look(doc: &GridDoc, row: u32, col: u32) -> CellLook {
    doc.cell_looks(0, row, col, 1, 1).unwrap().remove(0)
}

#[test]
fn cell_looks_carry_font_size_face_strike_rotation_and_indent() {
    let mut doc = GridDoc::blank();
    doc.set_input(0, 0, "Başlık").unwrap();
    let plain = look(&doc, 0, 0);
    assert_eq!(plain.font_size, 11.0);
    assert_eq!(plain.font_name, "Calibri");
    assert!(!plain.strike && plain.rotation == 0 && plain.indent == 0 && !plain.link);

    doc.execute("home.fontSize", r#"{"range":"A1","size":18}"#).unwrap();
    doc.execute("home.fontName", r#"{"range":"A1","name":"Times New Roman"}"#).unwrap();
    doc.execute("home.strikethrough", r#"{"range":"A1","on":true}"#).unwrap();
    doc.execute("home.orientation", r#"{"range":"A1","angle":90}"#).unwrap();
    doc.execute("home.increaseIndent", r#"{"range":"A1"}"#).unwrap();
    doc.execute("home.increaseIndent", r#"{"range":"A1"}"#).unwrap();
    let l = look(&doc, 0, 0);
    assert_eq!(l.font_size, 18.0);
    assert_eq!(l.font_name, "Times New Roman");
    assert!(l.strike);
    assert_eq!(l.rotation, 90);
    assert_eq!(l.indent, 2);

    doc.execute("home.orientation", r#"{"range":"A1","angle":-45}"#).unwrap();
    doc.execute("home.decreaseIndent", r#"{"range":"A1"}"#).unwrap();
    let l = look(&doc, 0, 0);
    assert_eq!(l.rotation, -45);
    assert_eq!(l.indent, 1);
    doc.execute("home.orientation", r#"{"range":"A1","angle":"vertical"}"#).unwrap();
    assert_eq!(look(&doc, 0, 0).rotation, 255);
}

#[test]
fn cell_looks_carry_each_border_style_and_colour() {
    let mut doc = GridDoc::blank();
    doc.execute("home.borders", r##"{"range":"B2","preset":"all","style":"dashed","color":"#FF0000"}"##).unwrap();
    let l = look(&doc, 1, 1);
    assert_eq!(l.border_styles, 0x0404_0404);
    assert_eq!(l.borders, 0x0101_0101, "the weights stay as they were");
    assert_eq!([l.left_color, l.right_color, l.top_color, l.bottom_color], [0xFFFF_0000; 4]);

    doc.execute("home.borders", r##"{"range":"B2","preset":"bottom","style":"double","color":"#0000FF"}"##).unwrap();
    let l = look(&doc, 1, 1);
    assert_eq!(l.border_styles >> 24, 6, "double bottom");
    assert_eq!(l.border_styles & 0xFF, 4, "the dashed left stays");
    assert_eq!(l.bottom_color, 0xFF00_00FF);
    assert_eq!(l.left_color, 0xFFFF_0000);

    for (style, code) in [("thin", 1), ("medium", 2), ("thick", 3), ("dotted", 5), ("hair", 7)] {
        doc.execute("home.borders", &format!(r#"{{"range":"C3","preset":"left","style":"{style}"}}"#)).unwrap();
        let l = look(&doc, 2, 2);
        assert_eq!(l.border_styles & 0xFF, code, "{style}");
        assert_eq!(l.left_color, 0, "automatic colour");
    }
    doc.execute("home.borders", r#"{"range":"C3","preset":"none"}"#).unwrap();
    assert_eq!(look(&doc, 2, 2).border_styles, 0);
}

#[test]
fn reads_sheet_tabs_and_changes_them_through_commands() {
    let mut doc = GridDoc::blank();
    doc.execute("home.insertSheet", "{}").unwrap();
    let names = doc.sheet_names();
    assert_eq!(doc.sheet_infos().iter().map(|s| s.name.clone()).collect::<Vec<_>>(), names);
    assert!(doc.sheet_infos().iter().all(|s| !s.hidden && s.tab_color == 0));

    doc.execute("sheet.tabColor", r##"{"sheet":1,"color":"#00B050"}"##).unwrap();
    assert_eq!(doc.sheet_infos()[1].tab_color, 0xFF00_B050);
    doc.execute("sheet.tabColor", r#"{"sheet":1,"color":"none"}"#).unwrap();
    assert_eq!(doc.sheet_infos()[1].tab_color, 0);

    // Move left, duplicate, hide and unhide, as the sheet menu does.
    doc.execute("sheet.move", r#"{"sheet":1,"to":0}"#).unwrap();
    assert_eq!(doc.sheet_names(), [names[1].clone(), names[0].clone()]);
    doc.execute("sheet.move", r#"{"sheet":0,"to":1,"copy":true}"#).unwrap();
    assert_eq!(doc.sheet_names().len(), 3);
    assert_eq!(doc.sheet_names()[1], format!("{} (2)", names[1]));
    assert_eq!(doc.active_sheet(), 1, "the copy is shown");
    doc.execute("sheet.hide", r#"{"sheet":2}"#).unwrap();
    assert_eq!(doc.sheet_infos().iter().map(|s| s.hidden).collect::<Vec<_>>(), [false, false, true]);
    doc.execute("sheet.unhide", r#"{"sheet":2}"#).unwrap();
    assert!(doc.sheet_infos().iter().all(|s| !s.hidden));
}

#[test]
fn reads_links_and_tells_their_kinds() {
    let mut doc = GridDoc::blank();
    doc.execute("home.insertSheet", r#"{"name":"Özet"}"#).unwrap();
    doc.set_active_sheet(0).unwrap();
    doc.execute("insert.link", r#"{"sheet":0,"cell":"A1","target":"https://example.org/fiyat","tooltip":"Fiyatlar"}"#).unwrap();
    doc.execute("insert.link", r#"{"sheet":0,"cell":"A2","target":"mailto:muhasebe@example.org","text":"Muhasebe"}"#).unwrap();
    doc.execute("insert.link", r#"{"sheet":0,"cell":"A3","target":"'Özet'!C5"}"#).unwrap();
    doc.execute("insert.link", r#"{"sheet":0,"cell":"A4","target":"javascript:alert(1)"}"#).unwrap();
    doc.execute("insert.link", r#"{"sheet":0,"cell":"A5","target":"Rapor.xlsx"}"#).unwrap();
    let links = doc.links(0).unwrap();
    let kinds: Vec<(u32, u8)> = links.iter().map(|l| (l.row, l.kind)).collect();
    assert_eq!(kinds, [(0, 1), (1, 1), (2, 0), (3, 2), (4, 2)]);
    assert_eq!(links[0].tooltip, "Fiyatlar");
    assert_eq!(doc.cell_texts(0, 1, 0, 1, 1).unwrap(), ["Muhasebe"]);
    assert!(look(&doc, 0, 0).link && look(&doc, 0, 0).underline, "a linked cell looks like one");
    assert!(!look(&doc, 5, 0).link);
    assert!(doc.links(9).is_err());

    // Removing it leaves the cell's text.
    doc.execute("insert.link", r#"{"sheet":0,"cell":"A2","remove":true}"#).unwrap();
    assert_eq!(doc.links(0).unwrap().len(), 4);
    assert_eq!(doc.cell_texts(0, 1, 0, 1, 1).unwrap(), ["Muhasebe"]);
}

#[test]
fn follows_links_inside_the_workbook_only() {
    let mut doc = GridDoc::blank();
    doc.execute("home.insertSheet", r#"{"name":"Özet"}"#).unwrap();
    doc.set_active_sheet(0).unwrap();
    let saved = doc.is_dirty();
    let place = doc.follow_link("'Özet'!C5:D7").unwrap();
    assert_eq!(place, LinkPlace { sheet: 1, row: 4, col: 2, end_row: 6, end_col: 3 });
    assert_eq!(doc.follow_link("#Sheet1!B2").unwrap(), LinkPlace { sheet: 0, row: 1, col: 1, end_row: 1, end_col: 1 });
    assert_eq!(doc.is_dirty(), saved, "going somewhere changes nothing");
    assert!(doc.follow_link("https://example.org").is_err());
    assert!(doc.follow_link("file:///etc/passwd").is_err());
    assert!(doc.follow_link("Yok!A1").is_err());
}

#[test]
fn link_kinds_follow_the_engine_rules() {
    assert_eq!(sheets_links::link_kind("HTTPS://example.org", true), 1);
    assert_eq!(sheets_links::link_kind("Sheet2!A1", false), 0);
    assert_eq!(sheets_links::link_kind("#Sheet2!A1", true), 0);
    assert_eq!(sheets_links::link_kind("Book.xlsx", true), 2);
    assert_eq!(sheets_links::link_kind("smb://host/x", true), 2);
}
