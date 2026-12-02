//! Measuring on a drawing: the numbers a field engineer reads off it (lengths, chains, areas and
//! perimeters, angles, radii, coordinates, slopes, ΔX/ΔY) and the units they are shown in.
//!
//! The geometry itself is shared with the PDF viewer's measuring and lives in `mo-measure`;
//! this module adds what only drawings have (the `INSUNITS` table) and takes the engine's own
//! points ([`Vec2`]). Everything here is plain geometry on points the person placed (snapped by
//! the engine, see [`crate::CadDoc::snap_with`]); no document is read and nothing is written, so
//! these functions may run on any thread. Areas are measured about a local origin: a small plot
//! far from the origin (UTM/ITRF coordinates in the millions) keeps its precision.

use cadcraft_geom::Vec2;

pub use mo_measure::{AreaUnit, Kind, LengthUnit, Measured, Point as MPoint, area_in, length_in, measure, slope};

fn xy(p: Vec2) -> (f64, f64) {
    (p.x, p.y)
}

/// The straight distance between `a` and `b` in plan.
pub fn distance(a: Vec2, b: Vec2) -> f64 {
    mo_measure::distance(xy(a), xy(b))
}

/// The length along `pts` in order.
pub fn chain_length(pts: &[Vec2]) -> f64 {
    mo_measure::chain_length(&pts.iter().copied().map(xy).collect::<Vec<_>>())
}

/// The area and perimeter of the closed polygon through `pts` (the last point joins the first).
pub fn polygon(pts: &[Vec2]) -> (f64, f64) {
    mo_measure::polygon(&pts.iter().copied().map(xy).collect::<Vec<_>>())
}

/// The angle at `vertex` between the arms to `a` and `c`, in degrees (0–180); 0 when an arm has no length.
pub fn angle(a: Vec2, vertex: Vec2, c: Vec2) -> f64 {
    mo_measure::angle(xy(a), xy(vertex), xy(c))
}

/// Metres per drawing unit for the drawing's `INSUNITS` code; `None` when the drawing says
/// "unitless" (0) or gives a code AutoCAD does not define.
pub fn insunits_meters(code: i64) -> Option<f64> {
    Some(match code {
        1 => 0.0254,
        2 => 0.3048,
        3 => 1609.344,
        4 => 0.001,
        5 => 0.01,
        6 => 1.0,
        7 => 1000.0,
        8 => 2.54e-8,
        9 => 2.54e-5,
        10 => 0.9144,
        11 => 1e-10,
        12 => 1e-9,
        13 => 1e-6,
        14 => 0.1,
        15 => 10.0,
        16 => 100.0,
        17 => 1e9,
        18 => 1.495_978_707e11,
        19 => 9.460_730_472_580_8e15,
        20 => 3.085_677_581_491_367e16,
        21 => 1200.0 / 3937.0,
        _ => return None,
    })
}
