//! PowerPoint's built-in table styles: the 74 of Table Design's gallery (No Style and Themed,
//! Light 1–3, Medium 1–4, Dark 1–2, each plain and in the theme's six accents), with the GUIDs
//! Office gives them.
//!
//! DeckCraft draws only a few of them by name (it maps eight GUIDs to its own "medium2-…" ids and
//! draws any other GUID as Medium Style 2 - Accent 1), but it draws any style defined in
//! `tableStyles.xml` faithfully. So a table naming one of these GUIDs gets a definition made here,
//! the way PowerPoint itself writes the built-in styles a deck uses: drawn at once, written into
//! `tableStyles.xml` on saving, and read the same by PowerPoint, LibreOffice and DeckCraft.
//!
//! The definitions follow Office's preset table styles (ECMA-376 `presetTableStyles.xml`) part by
//! part: which part is filled with which theme colour and tint, its borders and its text. The
//! theme's line and fill style references of the Themed styles are written as plain lines and
//! fills in the same colours.

use std::sync::Arc;

use deckcraft_model::table::{TableBorder, TablePart, TablePartStyle, TableStyleDef};
use deckcraft_model::{ColorRef, ColorTransform, Fill, Line, Presentation, Rgba, SchemeSlot, Shape, ShapeKind, Table};

/// The families of the gallery, in its order.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Family {
    /// "No Style, No Grid" plain; "Themed Style 1" in an accent.
    Themed1,
    /// "No Style, Table Grid" plain; "Themed Style 2" in an accent.
    Themed2,
    Light1,
    Light2,
    Light3,
    Medium1,
    Medium2,
    Medium3,
    Medium4,
    Dark1,
    Dark2,
}

impl Family {
    pub const ALL: [Family; 11] = [
        Family::Themed1,
        Family::Themed2,
        Family::Light1,
        Family::Light2,
        Family::Light3,
        Family::Medium1,
        Family::Medium2,
        Family::Medium3,
        Family::Medium4,
        Family::Dark1,
        Family::Dark2,
    ];

    /// The id prefix: "medium2" in "medium2-accent3".
    pub fn key(self) -> &'static str {
        match self {
            Family::Themed1 => "themed1",
            Family::Themed2 => "themed2",
            Family::Light1 => "light1",
            Family::Light2 => "light2",
            Family::Light3 => "light3",
            Family::Medium1 => "medium1",
            Family::Medium2 => "medium2",
            Family::Medium3 => "medium3",
            Family::Medium4 => "medium4",
            Family::Dark1 => "dark1",
            Family::Dark2 => "dark2",
        }
    }

    fn label(self) -> &'static str {
        match self {
            Family::Themed1 => "Themed Style 1",
            Family::Themed2 => "Themed Style 2",
            Family::Light1 => "Light Style 1",
            Family::Light2 => "Light Style 2",
            Family::Light3 => "Light Style 3",
            Family::Medium1 => "Medium Style 1",
            Family::Medium2 => "Medium Style 2",
            Family::Medium3 => "Medium Style 3",
            Family::Medium4 => "Medium Style 4",
            Family::Dark1 => "Dark Style 1",
            Family::Dark2 => "Dark Style 2",
        }
    }
}

/// One built-in table style.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Builtin {
    pub family: Family,
    /// 0 for the plain style, else the accent (1–6). Dark Style 2 has 1, 3 and 5 (accent pairs).
    pub accent: u8,
    /// Office's GUID (upper case, with braces).
    pub guid: &'static str,
}

/// Every built-in style, in the gallery's order: family by family, plain first.
pub const BUILTINS: [Builtin; 74] = {
    use Family::*;
    const fn b(family: Family, accent: u8, guid: &'static str) -> Builtin {
        Builtin { family, accent, guid }
    }
    [
        b(Themed1, 0, "{2D5ABB26-0587-4C30-8999-92F81FD0307C}"),
        b(Themed1, 1, "{3C2FFA5D-87B4-456A-9821-1D502468CF0F}"),
        b(Themed1, 2, "{284E427A-3D55-4303-BF80-6455036E1DE7}"),
        b(Themed1, 3, "{69C7853C-536D-4A76-A0AE-DD22124D55A5}"),
        b(Themed1, 4, "{775DCB02-9BB8-47FD-8907-85C794F793BA}"),
        b(Themed1, 5, "{35758FB7-9AC5-4552-8A53-C91805E547FA}"),
        b(Themed1, 6, "{08FB837D-C827-4EFA-A057-4D05807E0F7C}"),
        b(Themed2, 0, "{5940675A-B579-460E-94D1-54222C63F5DA}"),
        b(Themed2, 1, "{D113A9D2-9D6B-4929-AA2D-F23B5EE8CBE7}"),
        b(Themed2, 2, "{18603FDC-E32A-4AB5-989C-0864C3EAD2B8}"),
        b(Themed2, 3, "{306799F8-075E-4A3A-A7F6-7FBC6576F1A4}"),
        b(Themed2, 4, "{E269D01E-BC32-4049-B463-5C60D7B0CCD2}"),
        b(Themed2, 5, "{327F97BB-C833-4FB7-BDE5-3F7075034690}"),
        b(Themed2, 6, "{638B1855-1B75-4FBE-930C-398BA8C253C6}"),
        b(Light1, 0, "{9D7B26C5-4107-4FEC-AEDC-1716B250EE53}"),
        b(Light1, 1, "{3B4B98B0-60AC-42C2-AFA5-B58CD77FA1E5}"),
        b(Light1, 2, "{0E3FDE45-AF77-4B5C-9715-49D594BDF05E}"),
        b(Light1, 3, "{C083E6E3-FA7D-4D7B-A595-EF9225AFEA82}"),
        b(Light1, 4, "{D27102A9-8310-4765-A935-A1911B00CA55}"),
        b(Light1, 5, "{5FD0F851-EC5A-4D38-B0AD-8093EC10F338}"),
        b(Light1, 6, "{68D230F3-CF80-4859-8CE7-A43EE81993B5}"),
        b(Light2, 0, "{7E9639D4-E3E2-4D34-9284-5A2195B3D0D7}"),
        b(Light2, 1, "{69012ECD-51FC-41F1-AA8D-1B2483CD663E}"),
        b(Light2, 2, "{72833802-FEF1-4C79-8D5D-14CF1EAF98D9}"),
        b(Light2, 3, "{F2DE63D5-997A-4646-A377-4702673A728D}"),
        b(Light2, 4, "{17292A2E-F333-43FB-9621-5CBBE7FDCDCB}"),
        b(Light2, 5, "{5A111915-BE36-4E01-A7E5-04B1672EAD27}"),
        b(Light2, 6, "{912C8C85-51F0-491E-9774-3900AFEF0FD7}"),
        b(Light3, 0, "{616DA210-FB5B-4158-B5E0-FEB733F419BA}"),
        b(Light3, 1, "{BC89EF96-8CEA-46FF-86C4-4CE0E7609802}"),
        b(Light3, 2, "{5DA37D80-6434-44D0-A028-1B22A696006F}"),
        b(Light3, 3, "{8799B23B-EC83-4686-B30A-512413B5E67A}"),
        b(Light3, 4, "{ED083AE6-46FA-4A59-8FB0-9F97EB10719F}"),
        b(Light3, 5, "{BDBED569-4797-4DF1-A0F4-6AAB3CD982D8}"),
        b(Light3, 6, "{E8B1032C-EA38-4F05-BA0D-38AFFFC7BED3}"),
        b(Medium1, 0, "{793D81CF-94F2-401A-BA57-92F5A7B2D0C5}"),
        b(Medium1, 1, "{B301B821-A1FF-4177-AEE7-76D212191A09}"),
        b(Medium1, 2, "{9DCAF9ED-07DC-4A11-8D7F-57B35C25682E}"),
        b(Medium1, 3, "{1FECB4D8-DB02-4DC6-A0A2-4F2EBAE1DC90}"),
        b(Medium1, 4, "{1E171933-4619-4E11-9A3F-F7608DF75F80}"),
        b(Medium1, 5, "{FABFCF23-3B69-468F-B69F-88F6DE6A72F2}"),
        b(Medium1, 6, "{10A1B5D5-9B99-4C35-A422-299274C87663}"),
        b(Medium2, 0, "{073A0DAA-6AF3-43AB-8588-CEC1D06C72B9}"),
        b(Medium2, 1, "{5C22544A-7EE6-4342-B048-85BDC9FD1C3A}"),
        b(Medium2, 2, "{21E4AEA4-8DFA-4A89-87EB-49C32662AFE8}"),
        b(Medium2, 3, "{F5AB1C69-6EDB-4FF4-983F-18BD219EF322}"),
        b(Medium2, 4, "{00A15C55-8517-42AA-B614-E9B94910E393}"),
        b(Medium2, 5, "{7DF18680-E054-41AD-8BC1-D1AEF772440D}"),
        b(Medium2, 6, "{93296810-A885-4BE3-A3E7-6D5BEEA58F35}"),
        b(Medium3, 0, "{8EC20E35-A176-4012-BC5E-935CFFF8708E}"),
        b(Medium3, 1, "{6E25E649-3F16-4E02-A733-19D2CDBF48F0}"),
        b(Medium3, 2, "{85BE263C-DBD7-4A20-BB59-AAB30ACAA65A}"),
        b(Medium3, 3, "{EB344D84-9AFB-497E-A393-DC336BA19D2E}"),
        b(Medium3, 4, "{EB9631B5-78F2-41C9-869B-9F39066F8104}"),
        b(Medium3, 5, "{74C1A8A3-306A-4EB7-A6B1-4F7E0EB9C5D6}"),
        b(Medium3, 6, "{2A488322-F2BA-4B5B-9748-0D474271808F}"),
        b(Medium4, 0, "{D7AC3CCA-C797-4891-BE02-D94E43425B78}"),
        b(Medium4, 1, "{69CF1AB2-1976-4502-BF36-3FF5EA218861}"),
        b(Medium4, 2, "{8A107856-5554-42FB-B03E-39F5DBC370BA}"),
        b(Medium4, 3, "{0505E3EF-67EA-436B-97B2-0124C06EBD24}"),
        b(Medium4, 4, "{C4B1156A-380E-4F78-BDF5-A606A8083BF9}"),
        b(Medium4, 5, "{22838BEF-8BB2-4498-84A7-C5851F593DF1}"),
        b(Medium4, 6, "{16D9F66E-5EB9-4882-86FB-DCBF35E3C3E4}"),
        b(Dark1, 0, "{E8034E78-7F5D-4C2E-B375-FC64B27BC917}"),
        b(Dark1, 1, "{125E5076-3810-47DD-B79F-674D7AD40C01}"),
        b(Dark1, 2, "{37CE84F3-28C3-443E-9E96-99CF82512B78}"),
        b(Dark1, 3, "{D03447BB-5D67-496B-8E87-E561075AD55C}"),
        b(Dark1, 4, "{E929F9F4-4A8F-4326-A1B4-22849713DDAB}"),
        b(Dark1, 5, "{8FD4443E-F989-4FC4-A0C8-D5A2AF1F390B}"),
        b(Dark1, 6, "{AF606853-7671-496A-8E4F-DF71F8EC918B}"),
        b(Dark2, 0, "{5202B0CA-FC54-4496-8BCA-5EF66A818D29}"),
        b(Dark2, 1, "{0660B408-B3CF-4A94-85FC-2B1E0A45F4A2}"),
        b(Dark2, 3, "{91EBBBCC-DAD2-459C-BE2E-F6DE35CF9A28}"),
        b(Dark2, 5, "{46F890A9-2807-4EBB-B81D-B2AA78EC7F39}"),
    ]
};

/// GUIDs other software writes for some of the styles (one digit group read differently),
/// accepted on reading.
const ALIASES: [(&str, &str); 3] = [
    ("{9D7B26C5-4107-4FEC-AEDC-1716B250A1EF}", "{9D7B26C5-4107-4FEC-AEDC-1716B250EE53}"),
    ("{5A111915-BE36-4E01-A7E5-04B1672EAD32}", "{5A111915-BE36-4E01-A7E5-04B1672EAD27}"),
    ("{21E4AEA4-8DFA-4A89-87EB-49C32662AFE0}", "{21E4AEA4-8DFA-4A89-87EB-49C32662AFE8}"),
];

impl Builtin {
    /// The id the app uses for it: "medium2-accent3", "light1-tx1"; the two No Style ones are
    /// "none" and "grid" (DeckCraft's own ids for them).
    pub fn id(&self) -> String {
        match (self.family, self.accent) {
            (Family::Themed1, 0) => "none".into(),
            (Family::Themed2, 0) => "grid".into(),
            (f, 0) => format!("{}-tx1", f.key()),
            (f, a) => format!("{}-accent{a}", f.key()),
        }
    }

    /// Office's English name, written as `styleName`.
    pub fn name(&self) -> String {
        match (self.family, self.accent) {
            (Family::Themed1, 0) => "No Style, No Grid".into(),
            (Family::Themed2, 0) => "No Style, Table Grid".into(),
            (f, 0) => f.label().into(),
            (Family::Dark2, a) => format!("Dark Style 2 - Accent {a}/Accent {}", a + 1),
            (f, a) => format!("{} - Accent {a}", f.label()),
        }
    }

    /// The style by the app's id, or by a DeckCraft id naming the same style.
    pub fn by_id(id: &str) -> Option<Builtin> {
        BUILTINS.iter().copied().find(|b| b.id() == id)
    }

    /// The style a table's style names: an app id or a GUID (any case, or a variant spelling).
    pub fn of(style: &str) -> Option<Builtin> {
        let s = style.trim();
        if !s.starts_with('{') {
            return Builtin::by_id(s);
        }
        let up = s.to_ascii_uppercase();
        let up = ALIASES.iter().find(|(a, _)| *a == up).map_or(up.as_str(), |(_, g)| *g).to_string();
        BUILTINS.iter().copied().find(|b| b.guid == up)
    }

    /// The colour the style is made from: its accent, the dark text colour for a plain style.
    pub fn main_slot(&self) -> SchemeSlot {
        match self.accent {
            0 => match self.family {
                Family::Themed1 | Family::Themed2 | Family::Light1 | Family::Light2 | Family::Light3 => SchemeSlot::Tx1,
                _ => SchemeSlot::Dk1,
            },
            a => accent_slot(a),
        }
    }

    /// The style's definition, as PowerPoint writes it into `tableStyles.xml`.
    pub fn definition(&self) -> TableStyleDef {
        let spec = spec(self);
        let mut def = TableStyleDef { id: self.guid.to_string(), name: self.name(), ..Default::default() };
        def.background = spec.bg.map(|c| TablePartStyle { fill: Some(Fill::solid(c.color_ref())), ..Default::default() });
        for p in &spec.parts {
            def.parts.push((p.kind, p.style()));
        }
        def.raw = spec.xml(self);
        def
    }
}

fn accent_slot(a: u8) -> SchemeSlot {
    match a {
        2 => SchemeSlot::Accent2,
        3 => SchemeSlot::Accent3,
        4 => SchemeSlot::Accent4,
        5 => SchemeSlot::Accent5,
        6 => SchemeSlot::Accent6,
        _ => SchemeSlot::Accent1,
    }
}

fn slot_xml(s: SchemeSlot) -> &'static str {
    match s {
        SchemeSlot::Accent1 => "accent1",
        SchemeSlot::Accent2 => "accent2",
        SchemeSlot::Accent3 => "accent3",
        SchemeSlot::Accent4 => "accent4",
        SchemeSlot::Accent5 => "accent5",
        SchemeSlot::Accent6 => "accent6",
        SchemeSlot::Lt1 => "lt1",
        SchemeSlot::Tx1 => "tx1",
        SchemeSlot::Bg1 => "bg1",
        _ => "dk1",
    }
}

/// A theme colour with at most one change.
#[derive(Clone, Copy, Debug)]
struct Clr {
    slot: SchemeSlot,
    tint: Option<i32>,
    shade: Option<i32>,
    alpha: Option<i32>,
}

impl Clr {
    fn of(slot: SchemeSlot) -> Clr {
        Clr { slot, tint: None, shade: None, alpha: None }
    }
    fn tint(self, v: i32) -> Clr {
        Clr { tint: Some(v), ..self }
    }
    fn shade(self, v: i32) -> Clr {
        Clr { shade: Some(v), ..self }
    }
    fn alpha(self, v: i32) -> Clr {
        Clr { alpha: Some(v), ..self }
    }
    fn color_ref(self) -> ColorRef {
        let mut c = ColorRef::scheme(self.slot);
        if let Some(v) = self.tint {
            c = c.with(ColorTransform::Tint(v));
        }
        if let Some(v) = self.shade {
            c = c.with(ColorTransform::Shade(v));
        }
        if let Some(v) = self.alpha {
            c = c.with(ColorTransform::Alpha(v));
        }
        c
    }
    fn xml(self, out: &mut String) {
        let mods: Vec<(&str, i32)> =
            [("tint", self.tint), ("shade", self.shade), ("alpha", self.alpha)].into_iter().filter_map(|(n, v)| v.map(|v| (n, v))).collect();
        if mods.is_empty() {
            out.push_str(&format!(r#"<a:schemeClr val="{}"/>"#, slot_xml(self.slot)));
            return;
        }
        out.push_str(&format!(r#"<a:schemeClr val="{}">"#, slot_xml(self.slot)));
        for (n, v) in mods {
            out.push_str(&format!(r#"<a:{n} val="{v}"/>"#));
        }
        out.push_str("</a:schemeClr>");
    }
}

/// Border sides of a part, in `TablePartStyle::borders` order.
const LEFT: usize = 0;
const RIGHT: usize = 1;
const TOP: usize = 2;
const BOTTOM: usize = 3;
const INSIDE_H: usize = 4;
const INSIDE_V: usize = 5;
const OUTER: [usize; 4] = [LEFT, RIGHT, TOP, BOTTOM];
const ALL: [usize; 6] = [LEFT, RIGHT, TOP, BOTTOM, INSIDE_H, INSIDE_V];

/// One part of a style: its text, fill and borders (colour and width in EMU).
#[derive(Clone, Debug)]
struct Part {
    kind: TablePart,
    bold: bool,
    text: Option<Clr>,
    fill: Option<Clr>,
    borders: [Option<(Clr, i64)>; 6],
}

impl Part {
    fn new(kind: TablePart) -> Part {
        Part { kind, bold: false, text: None, fill: None, borders: [None; 6] }
    }
    fn bold(mut self) -> Part {
        self.bold = true;
        self
    }
    fn text(mut self, c: Clr) -> Part {
        self.text = Some(c);
        self
    }
    fn fill(mut self, c: Clr) -> Part {
        self.fill = Some(c);
        self
    }
    fn lines(mut self, sides: &[usize], c: Clr, w: i64) -> Part {
        for &s in sides {
            self.borders[s] = Some((c, w));
        }
        self
    }

    fn style(&self) -> TablePartStyle {
        let mut s = TablePartStyle {
            fill: self.fill.map(|c| Fill::solid(c.color_ref())),
            text_color: self.text.map(Clr::color_ref),
            bold: self.bold.then_some(true),
            ..Default::default()
        };
        for (i, b) in self.borders.iter().enumerate() {
            if let Some((c, w)) = b {
                s.borders[i] = Some(TableBorder::Line { line: Line::solid(c.color_ref(), *w as f64 / 12700.0) });
            }
        }
        s
    }

    fn xml(&self, out: &mut String) {
        let tag = self.kind.xml();
        out.push_str(&format!("<a:{tag}>"));
        if self.bold || self.text.is_some() {
            out.push_str(if self.bold { r#"<a:tcTxStyle b="on">"# } else { "<a:tcTxStyle>" });
            if let Some(c) = self.text {
                out.push_str(r#"<a:fontRef idx="minor"><a:prstClr val="black"/></a:fontRef>"#);
                c.xml(out);
            }
            out.push_str("</a:tcTxStyle>");
        }
        out.push_str("<a:tcStyle><a:tcBdr>");
        for (i, side) in ["left", "right", "top", "bottom", "insideH", "insideV"].iter().enumerate() {
            if let Some(Some((c, w))) = self.borders.get(i) {
                out.push_str(&format!(r#"<a:{side}><a:ln w="{w}" cmpd="sng"><a:solidFill>"#));
                c.xml(out);
                out.push_str(&format!("</a:solidFill></a:ln></a:{side}>"));
            }
        }
        out.push_str("</a:tcBdr>");
        if let Some(c) = self.fill {
            out.push_str("<a:fill><a:solidFill>");
            c.xml(out);
            out.push_str("</a:solidFill></a:fill>");
        }
        out.push_str("</a:tcStyle>");
        out.push_str(&format!("</a:{tag}>"));
    }
}

struct Spec {
    bg: Option<Clr>,
    parts: Vec<Part>,
}

impl Spec {
    /// The `a:tblStyle` element, parts in the schema's order.
    fn xml(&self, b: &Builtin) -> String {
        const ORDER: [TablePart; 13] = [
            TablePart::WholeTbl,
            TablePart::Band1H,
            TablePart::Band2H,
            TablePart::Band1V,
            TablePart::Band2V,
            TablePart::LastCol,
            TablePart::FirstCol,
            TablePart::LastRow,
            TablePart::SeCell,
            TablePart::SwCell,
            TablePart::FirstRow,
            TablePart::NeCell,
            TablePart::NwCell,
        ];
        let mut out = format!(r#"<a:tblStyle styleId="{}" styleName="{}">"#, b.guid, b.name());
        if let Some(c) = self.bg {
            out.push_str("<a:tblBg><a:solidFill>");
            c.xml(&mut out);
            out.push_str("</a:solidFill></a:tblBg>");
        }
        for kind in ORDER {
            if let Some(p) = self.parts.iter().find(|p| p.kind == kind) {
                p.xml(&mut out);
            }
        }
        out.push_str("</a:tblStyle>");
        out
    }
}

const THIN: i64 = 12700;
const DOUBLE: i64 = 28575;
const THICK: i64 = 38100;
const MEDIUM: i64 = 25400;

/// The parts of a built-in style.
fn spec(b: &Builtin) -> Spec {
    use TablePart::*;
    let a = Clr::of(b.main_slot());
    let (dk1, lt1, tx1, bg1) = (Clr::of(SchemeSlot::Dk1), Clr::of(SchemeSlot::Lt1), Clr::of(SchemeSlot::Tx1), Clr::of(SchemeSlot::Bg1));
    let plain = b.accent == 0;
    // Bold text in the header, total row and first and last columns, as in every built-in style.
    let strong = |k: TablePart| Part::new(k).bold();
    let parts = match b.family {
        Family::Themed1 if plain => vec![Part::new(WholeTbl).text(tx1), strong(FirstRow), strong(LastRow), strong(FirstCol), strong(LastCol)],
        Family::Themed1 => vec![
            Part::new(WholeTbl).text(dk1).lines(&ALL, a, THIN),
            Part::new(Band1H).fill(a.alpha(40000)),
            Part::new(Band1V).fill(a.alpha(40000)),
            strong(LastCol).lines(&[LEFT, RIGHT, TOP, BOTTOM, INSIDE_H], a, THIN),
            strong(FirstCol).lines(&[LEFT, RIGHT, TOP, BOTTOM, INSIDE_H], a, THIN),
            strong(LastRow).lines(&OUTER, a, THIN).lines(&[TOP], a, MEDIUM),
            strong(FirstRow).text(lt1).fill(a).lines(&[LEFT, RIGHT, TOP], a, THIN).lines(&[BOTTOM], lt1, THIN),
        ],
        Family::Themed2 if plain => {
            vec![Part::new(WholeTbl).text(tx1).lines(&ALL, tx1, THIN), strong(FirstRow), strong(LastRow), strong(FirstCol), strong(LastCol)]
        }
        Family::Themed2 => vec![
            Part::new(WholeTbl).text(lt1).lines(&OUTER, a.tint(50000), THIN),
            Part::new(Band1H).fill(lt1.alpha(20000)),
            Part::new(Band1V).fill(lt1.alpha(20000)),
            strong(LastCol).lines(&[LEFT], lt1, THIN),
            strong(FirstCol).lines(&[RIGHT], lt1, THIN),
            strong(LastRow).lines(&[TOP], lt1, MEDIUM),
            strong(FirstRow).text(lt1).lines(&[BOTTOM], lt1, MEDIUM),
        ],
        Family::Light1 => vec![
            Part::new(WholeTbl).text(tx1).lines(&[TOP, BOTTOM], a, THIN),
            Part::new(Band1H).fill(a.alpha(20000)),
            Part::new(Band1V).fill(a.alpha(20000)),
            strong(LastCol),
            strong(FirstCol),
            strong(LastRow).lines(&[TOP], a, THIN),
            strong(FirstRow).lines(&[BOTTOM], a, THIN),
        ],
        Family::Light2 => vec![
            Part::new(WholeTbl).text(tx1).lines(&OUTER, a, THIN),
            Part::new(Band1H).lines(&[TOP, BOTTOM], a, THIN),
            Part::new(Band2H).lines(&[TOP, BOTTOM], a, THIN),
            Part::new(Band1V).lines(&[LEFT, RIGHT], a, THIN),
            Part::new(Band2V).lines(&[LEFT, RIGHT], a, THIN),
            strong(LastCol),
            strong(FirstCol),
            strong(LastRow).lines(&[TOP], a, DOUBLE),
            strong(FirstRow).text(bg1).fill(a),
        ],
        Family::Light3 => vec![
            Part::new(WholeTbl).text(tx1).lines(&ALL, a, THIN),
            Part::new(Band1H).fill(a.alpha(20000)),
            Part::new(Band1V).fill(a.alpha(20000)),
            strong(LastCol),
            strong(FirstCol),
            strong(LastRow).lines(&[TOP], a, DOUBLE),
            strong(FirstRow).text(a).lines(&[BOTTOM], a, THIN),
        ],
        Family::Medium1 => vec![
            Part::new(WholeTbl).text(dk1).fill(lt1).lines(&[LEFT, RIGHT, TOP, BOTTOM, INSIDE_H], a, THIN),
            Part::new(Band1H).fill(a.tint(20000)),
            Part::new(Band1V).fill(a.tint(20000)),
            strong(LastCol),
            strong(FirstCol),
            strong(LastRow).fill(lt1).lines(&[TOP], a, DOUBLE),
            strong(FirstRow).text(lt1).fill(a),
        ],
        Family::Medium2 => vec![
            Part::new(WholeTbl).text(dk1).fill(a.tint(20000)).lines(&ALL, lt1, THIN),
            Part::new(Band1H).fill(a.tint(40000)),
            Part::new(Band1V).fill(a.tint(40000)),
            strong(LastCol).text(lt1).fill(a),
            strong(FirstCol).text(lt1).fill(a),
            strong(LastRow).text(lt1).fill(a).lines(&[TOP], lt1, THICK),
            strong(FirstRow).text(lt1).fill(a).lines(&[BOTTOM], lt1, THICK),
        ],
        Family::Medium3 => vec![
            Part::new(WholeTbl).text(dk1).fill(lt1).lines(&[TOP, BOTTOM], dk1, DOUBLE),
            Part::new(Band1H).fill(dk1.tint(20000)),
            Part::new(Band1V).fill(dk1.tint(20000)),
            strong(LastCol).text(lt1).fill(a),
            strong(FirstCol).text(lt1).fill(a),
            strong(LastRow).fill(lt1).lines(&[TOP], dk1, DOUBLE),
            strong(FirstRow).text(lt1).fill(a).lines(&[BOTTOM], dk1, DOUBLE),
        ],
        Family::Medium4 => vec![
            Part::new(WholeTbl).text(dk1).fill(a.tint(20000)).lines(&ALL, a, THIN),
            Part::new(Band1H).fill(a.tint(40000)),
            Part::new(Band1V).fill(a.tint(40000)),
            strong(LastCol),
            strong(FirstCol),
            strong(LastRow).fill(dk1.tint(20000)).lines(&[TOP], dk1, MEDIUM),
            strong(FirstRow).text(a).fill(a.tint(20000)),
        ],
        // White text on dark cells. The plain style is made from the dark text colour, lightened
        // (a shade of black would stay black).
        Family::Dark1 => {
            let (whole, band, side) =
                if plain { (dk1.tint(80000), dk1.tint(65000), dk1.tint(50000)) } else { (a.shade(20000), a.shade(40000), a.shade(60000)) };
            vec![
                Part::new(WholeTbl).text(lt1).fill(whole),
                Part::new(Band1H).fill(band),
                Part::new(Band1V).fill(band),
                strong(LastCol).fill(side).lines(&[LEFT], lt1, MEDIUM),
                strong(FirstCol).fill(side).lines(&[RIGHT], lt1, MEDIUM),
                strong(LastRow).fill(whole).lines(&[TOP], lt1, MEDIUM),
                strong(FirstRow).fill(dk1).lines(&[BOTTOM], lt1, MEDIUM),
            ]
        }
        // The header in the pair's second accent.
        Family::Dark2 => {
            let head = if plain { dk1 } else { Clr::of(accent_slot(b.accent + 1)) };
            vec![
                Part::new(WholeTbl).text(dk1).fill(a.tint(20000)),
                Part::new(Band1H).fill(a.tint(40000)),
                Part::new(Band1V).fill(a.tint(40000)),
                strong(LastCol),
                strong(FirstCol),
                strong(LastRow).fill(a.tint(20000)).lines(&[TOP], dk1, DOUBLE),
                strong(FirstRow).text(lt1).fill(head),
            ]
        }
    };
    Spec { bg: (b.family == Family::Themed2 && !plain).then_some(a), parts }
}

/// Gives every table of `pres` naming a built-in style (by GUID in any spelling, or by a
/// DeckCraft id such as "medium2-accent3") that style's GUID, and the presentation a definition
/// of it unless it has one (a definition the file brings stays as the file has it). "none" and
/// "grid" are left as they are: DeckCraft draws and writes them as Office does. Returns whether
/// anything changed.
pub fn define_used(pres: &mut Presentation) -> bool {
    let defined: Vec<String> = pres.table_styles.iter().map(|d| d.id.to_ascii_uppercase()).collect();
    let mut missing = Vec::new();
    let mut changed = false;
    for i in 0..pres.slides.len() {
        collect(&pres.slides[i].shapes, &mut missing, &defined);
        // Only a slide with a table to rename is copied.
        if needs_rename(&pres.slides[i].shapes) {
            rename(&mut Arc::make_mut(&mut pres.slides[i]).shapes);
            changed = true;
        }
    }
    for b in missing {
        pres.table_styles.push(b.definition());
        changed = true;
    }
    changed
}

/// Takes out of `pres` the definitions of built-in styles that the app added (as [`define_used`]
/// writes them) and no table uses any more: trying styles in the gallery leaves none behind.
/// Definitions the file brought stay. Returns whether anything was taken out.
pub fn drop_unused(pres: &mut Presentation) -> bool {
    fn used(shapes: &[Shape], out: &mut Vec<String>) {
        for s in shapes {
            match &s.kind {
                ShapeKind::Table(t) => out.push(t.style.to_ascii_uppercase()),
                ShapeKind::Group { children, .. } => used(children, out),
                _ => {}
            }
        }
    }
    let mut styles = Vec::new();
    for slide in &pres.slides {
        used(&slide.shapes, &mut styles);
    }
    let before = pres.table_styles.len();
    pres.table_styles.retain(|d| {
        let ours = Builtin::of(&d.id).is_some_and(|b| b.guid == d.id && d.raw == b.definition().raw);
        !ours || styles.contains(&d.id)
    });
    pres.table_styles.len() != before
}

/// The built-in style table `t` names ("none" and "grid" excepted).
fn named(t: &Table) -> Option<Builtin> {
    if t.style == "none" || t.style == "grid" { None } else { Builtin::of(&t.style) }
}

/// Whether a table among `shapes` names a built-in style other than by its GUID.
fn needs_rename(shapes: &[Shape]) -> bool {
    shapes.iter().any(|s| match &s.kind {
        ShapeKind::Table(t) => named(t).is_some_and(|b| b.guid != t.style),
        ShapeKind::Group { children, .. } => needs_rename(children),
        _ => false,
    })
}

fn rename(shapes: &mut [Shape]) {
    for s in shapes {
        match &mut s.kind {
            ShapeKind::Table(t) => {
                if let Some(b) = named(t) {
                    t.style = b.guid.to_string();
                }
            }
            ShapeKind::Group { children, .. } => rename(children),
            _ => {}
        }
    }
}

/// The built-in styles tables among `shapes` name that `defined` lacks, added to `out`.
fn collect(shapes: &[Shape], out: &mut Vec<Builtin>, defined: &[String]) {
    for s in shapes {
        match &s.kind {
            ShapeKind::Table(t) => {
                if let Some(b) = named(t)
                    && !defined.iter().any(|g| g == b.guid)
                    && !out.contains(&b)
                {
                    out.push(b);
                }
            }
            ShapeKind::Group { children, .. } => collect(children, out, defined),
            _ => {}
        }
    }
}

/// How a cell of a small sample table looks in a style, for the gallery's previews: its fill
/// (0xAARRGGBB, over white), its text colour, and its four border colours (left, right, top,
/// bottom; alpha 0 for none).
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct PreviewCell {
    pub fill: u32,
    pub text: u32,
    pub borders: [u32; 4],
}

/// Which parts of a table are on (Table Design's check boxes).
#[derive(Clone, Copy, Debug, PartialEq, Eq, Default)]
pub struct TableOptions {
    pub first_row: bool,
    pub last_row: bool,
    pub band_row: bool,
    pub first_col: bool,
    pub last_col: bool,
    pub band_col: bool,
}

impl TableOptions {
    pub fn of(t: &Table) -> TableOptions {
        TableOptions {
            first_row: t.first_row,
            last_row: t.last_row,
            band_row: t.band_row,
            first_col: t.first_col,
            last_col: t.last_col,
            band_col: t.band_col,
        }
    }
}

/// Rows and columns of the preview sample.
pub const PREVIEW_ROWS: usize = 5;
pub const PREVIEW_COLS: usize = 4;

/// The sample table in style `b` with `opts`, colours resolved with `color` (a theme), row by row.
pub fn preview(b: &Builtin, opts: TableOptions, color: &dyn Fn(&ColorRef) -> Rgba) -> Vec<PreviewCell> {
    let spec = spec(b);
    let (rows, cols) = (PREVIEW_ROWS, PREVIEW_COLS);
    let bg = spec.bg.map(|c| color(&c.color_ref()));
    let mut out = Vec::with_capacity(rows * cols);
    for r in 0..rows {
        for c in 0..cols {
            let header = opts.first_row && r == 0;
            let total = opts.last_row && r == rows - 1;
            let first_col = opts.first_col && c == 0;
            let last_col = opts.last_col && c == cols - 1;
            let body_r = r.saturating_sub(usize::from(opts.first_row));
            let body_c = c.saturating_sub(usize::from(opts.first_col));
            let mut fill: Option<Rgba> = None;
            let mut text: Option<Rgba> = None;
            let mut borders: [Option<Rgba>; 4] = [None; 4];
            for part in TablePart::ALL {
                let (on, (r0, r1, c0, c1)) = match part {
                    TablePart::WholeTbl => (true, (0, rows - 1, 0, cols - 1)),
                    TablePart::Band1H => (opts.band_row && !header && !total && body_r % 2 == 0, (r, r, 0, cols - 1)),
                    TablePart::Band2H => (opts.band_row && !header && !total && body_r % 2 == 1, (r, r, 0, cols - 1)),
                    TablePart::Band1V => (opts.band_col && !first_col && !last_col && body_c % 2 == 0, (0, rows - 1, c, c)),
                    TablePart::Band2V => (opts.band_col && !first_col && !last_col && body_c % 2 == 1, (0, rows - 1, c, c)),
                    TablePart::LastCol => (last_col, (0, rows - 1, c, c)),
                    TablePart::FirstCol => (first_col, (0, rows - 1, 0, 0)),
                    TablePart::LastRow => (total, (r, r, 0, cols - 1)),
                    TablePart::FirstRow => (header, (0, 0, 0, cols - 1)),
                    _ => (false, (0, 0, 0, 0)),
                };
                let Some(p) = spec.parts.iter().find(|p| p.kind == part).filter(|_| on) else { continue };
                if let Some(f) = p.fill {
                    fill = Some(color(&f.color_ref()));
                }
                if let Some(t) = p.text {
                    text = Some(color(&t.color_ref()));
                }
                let pick = [
                    if c == c0 { LEFT } else { INSIDE_V },
                    if c == c1 { RIGHT } else { INSIDE_V },
                    if r == r0 { TOP } else { INSIDE_H },
                    if r == r1 { BOTTOM } else { INSIDE_H },
                ];
                for (side, i) in pick.iter().enumerate() {
                    if let Some((bc, _)) = p.borders[*i] {
                        borders[side] = Some(color(&bc.color_ref()));
                    }
                }
            }
            let under = bg.map(|b| over(b, Rgba::WHITE)).unwrap_or(Rgba::WHITE);
            let shown = fill.map(|f| over(f, under)).unwrap_or(under);
            let text = text.map(|t| over(t, shown)).unwrap_or_else(|| color(&ColorRef::scheme(SchemeSlot::Tx1)));
            out.push(PreviewCell { fill: argb(shown), text: argb(text), borders: borders.map(|b| b.map(|b| argb(over(b, shown))).unwrap_or(0)) });
        }
    }
    out
}

/// `top` laid over the opaque `under`.
fn over(top: Rgba, under: Rgba) -> Rgba {
    let a = top.a as u32;
    let mix = |t: u8, u: u8| ((t as u32 * a + u as u32 * (255 - a) + 127) / 255) as u8;
    Rgba { r: mix(top.r, under.r), g: mix(top.g, under.g), b: mix(top.b, under.b), a: 255 }
}

fn argb(c: Rgba) -> u32 {
    (c.a as u32) << 24 | (c.r as u32) << 16 | (c.g as u32) << 8 | c.b as u32
}
