//! Scales: how many metres on the ground one unit of the sheet stands for.
//!
//! A PDF page measures in points (1/72 inch). A scanned plan says nothing about its scale, so the
//! person sets it, in one of two ways:
//!
//! * **from a known length**: two points on a dimension whose real length they know (a 5 m
//!   dimension line, a grid square) — [`from_reference`];
//! * **from the drawing's ratio** (1:50, 1:100, 1:500…), which works when the page is the paper
//!   the plan was drawn on (an A1 sheet scanned as an A1 page) — [`from_ratio`].
//!
//! Either way the result is one number, metres per sheet unit, which the measuring code then uses
//! as it uses a drawing's unit ([`crate::length_in`], [`crate::area_in`] with scale 1).

use crate::{LengthUnit, distance};

/// One PDF point (1/72 inch) in metres.
pub const PDF_POINT_METERS: f64 = 0.0254 / 72.0;

/// One PDF point in millimetres (≈ 0.3528 mm).
pub const PDF_POINT_MM: f64 = 25.4 / 72.0;

/// Metres per sheet unit for a drawing at `1 : ratio`, the sheet unit being `paper_unit_meters`
/// long on paper (a PDF point: [`PDF_POINT_METERS`]). `None` for a ratio that is not a positive
/// finite number.
pub fn from_ratio(ratio: f64, paper_unit_meters: f64) -> Option<f64> {
    (ratio.is_finite() && ratio > 0.0 && paper_unit_meters.is_finite() && paper_unit_meters > 0.0).then_some(paper_unit_meters * ratio)
}

/// Metres per sheet unit when the straight line from `a` to `b` (sheet units) is `real_length`
/// `unit`s long on the ground. `None` when the two points coincide or the length is not a positive
/// finite number.
pub fn from_reference(a: (f64, f64), b: (f64, f64), real_length: f64, unit: LengthUnit) -> Option<f64> {
    let d = distance(a, b);
    let ok = d.is_finite() && d > 0.0 && real_length.is_finite() && real_length > 0.0;
    ok.then_some(real_length * unit.meters() / d).filter(|m| m.is_finite() && *m > 0.0)
}

/// The ratio a scale amounts to (the 100 of 1:100), the sheet unit being `paper_unit_meters` long
/// on paper. A scale set from a known length is shown as "≈ 1:ratio" with this.
pub fn ratio_of(meters_per_unit: f64, paper_unit_meters: f64) -> f64 {
    meters_per_unit / paper_unit_meters
}

/// The ISO 216 A-series sheet (A0–A6) a page of `width_mm` × `height_mm` is, either way round,
/// within 3 mm; `None` for any other size.
pub fn iso_sheet(width_mm: f64, height_mm: f64) -> Option<&'static str> {
    const SHEETS: [(&str, f64, f64); 7] = [
        ("A0", 841.0, 1189.0),
        ("A1", 594.0, 841.0),
        ("A2", 420.0, 594.0),
        ("A3", 297.0, 420.0),
        ("A4", 210.0, 297.0),
        ("A5", 148.0, 210.0),
        ("A6", 105.0, 148.0),
    ];
    let (short, long) = if width_mm <= height_mm { (width_mm, height_mm) } else { (height_mm, width_mm) };
    SHEETS.iter().find(|(_, s, l)| (short - s).abs() <= 3.0 && (long - l).abs() <= 3.0).map(|(name, _, _)| *name)
}
