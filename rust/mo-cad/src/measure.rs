//! Measuring on a drawing: the numbers a field engineer reads off it (lengths, chains, areas and
//! perimeters, angles, radii, coordinates, slopes, ΔX/ΔY) and the units they are shown in.
//!
//! Everything here is plain geometry on points the person placed (snapped by the engine, see
//! [`crate::CadDoc::snap_with`]); no document is read and nothing is written, so these functions
//! may run on any thread. Areas use the engine's own polygon area ([`cadcraft_geom::shoelace`]),
//! which measures about a local origin: a small plot far from the origin (UTM/ITRF coordinates in
//! the millions) keeps its precision.

use cadcraft_geom::{Vec2, shoelace};

/// A measured point: drawing units; `z` when the snapped object carries an elevation.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct MPoint {
    pub x: f64,
    pub y: f64,
    pub z: Option<f64>,
}

impl MPoint {
    pub fn new(x: f64, y: f64) -> Self {
        MPoint { x, y, z: None }
    }
    pub fn xy(self) -> Vec2 {
        Vec2::new(self.x, self.y)
    }
}

/// What a measurement measures, and so how many points it takes.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Kind {
    /// Two points: the straight distance.
    Distance,
    /// Two or more points: the length along them.
    Chain,
    /// Three or more points: the closed polygon's area and perimeter.
    Area,
    /// Three points (first arm, vertex, second arm): the angle at the vertex.
    Angle,
    /// Two points (centre, a point on the rim): radius and diameter.
    Radius,
    /// One point: its X, Y (and Z).
    Coordinate,
    /// Two points: rise over run (Z difference over plan distance when both have Z, else ΔY over ΔX).
    Slope,
    /// Two points: ΔX, ΔY (and ΔZ).
    Delta,
}

impl Kind {
    /// Points the measurement needs before it has a result.
    pub fn min_points(self) -> usize {
        match self {
            Kind::Coordinate => 1,
            Kind::Distance | Kind::Chain | Kind::Radius | Kind::Slope | Kind::Delta => 2,
            Kind::Area | Kind::Angle => 3,
        }
    }
    /// Points after which the measurement is complete (`None`: the person adds as many as they like).
    pub fn max_points(self) -> Option<usize> {
        match self {
            Kind::Coordinate => Some(1),
            Kind::Distance | Kind::Radius | Kind::Slope | Kind::Delta => Some(2),
            Kind::Angle => Some(3),
            Kind::Chain | Kind::Area => None,
        }
    }
}

/// A measurement's results, all in drawing units (degrees for angles); fields a kind does not
/// produce are 0 (or `None`). `ready` is false while points are missing.
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct Measured {
    pub ready: bool,
    /// Distance, chain length, or (for an area) nothing.
    pub length: f64,
    pub area: f64,
    pub perimeter: f64,
    /// The angle at the vertex, 0–180°.
    pub angle: f64,
    pub radius: f64,
    pub dx: f64,
    pub dy: f64,
    pub dz: Option<f64>,
    /// Rise over run in percent; infinite for a vertical line.
    pub slope_percent: f64,
    /// The slope's angle from the horizontal, 0–90°.
    pub slope_degrees: f64,
}

/// The straight distance between `a` and `b` in plan.
pub fn distance(a: Vec2, b: Vec2) -> f64 {
    a.dist(b)
}

/// The length along `pts` in order.
pub fn chain_length(pts: &[Vec2]) -> f64 {
    pts.windows(2).map(|w| w[0].dist(w[1])).sum()
}

/// The area and perimeter of the closed polygon through `pts` (the last point joins the first).
pub fn polygon(pts: &[Vec2]) -> (f64, f64) {
    if pts.len() < 2 {
        return (0.0, 0.0);
    }
    let closing = if pts.len() > 2 { pts[pts.len() - 1].dist(pts[0]) } else { 0.0 };
    (shoelace(pts).abs(), chain_length(pts) + closing)
}

/// The angle at `vertex` between the arms to `a` and `c`, in degrees (0–180); 0 when an arm has no length.
pub fn angle(a: Vec2, vertex: Vec2, c: Vec2) -> f64 {
    let (u, v) = (a - vertex, c - vertex);
    if u.len2() == 0.0 || v.len2() == 0.0 {
        return 0.0;
    }
    u.cross(v).abs().atan2(u.dot(v)).to_degrees()
}

/// Slope from `a` to `b`: (percent, degrees). With both elevations and a Z difference, rise is ΔZ
/// over the plan distance (a slope on a plan); otherwise ΔY over |ΔX| (a slope on a section).
pub fn slope(a: MPoint, b: MPoint) -> (f64, f64) {
    let (rise, run) = match (a.z, b.z) {
        (Some(za), Some(zb)) if (zb - za).abs() > 0.0 => ((zb - za).abs(), a.xy().dist(b.xy())),
        _ => ((b.y - a.y).abs(), (b.x - a.x).abs()),
    };
    if run == 0.0 {
        return if rise == 0.0 { (0.0, 0.0) } else { (f64::INFINITY, 90.0) };
    }
    (rise / run * 100.0, rise.atan2(run).to_degrees())
}

/// Measures `pts` as `kind`.
pub fn measure(kind: Kind, pts: &[MPoint]) -> Measured {
    let mut m = Measured { ready: pts.len() >= kind.min_points() && pts.iter().all(|p| p.x.is_finite() && p.y.is_finite()), ..Measured::default() };
    if !m.ready {
        return m;
    }
    let xy: Vec<Vec2> = pts.iter().map(|p| p.xy()).collect();
    let first = pts[0];
    let last = pts[pts.len() - 1];
    match kind {
        Kind::Distance | Kind::Chain => m.length = chain_length(&xy),
        Kind::Area => (m.area, m.perimeter) = polygon(&xy),
        Kind::Angle => m.angle = angle(xy[0], xy[1], xy[2]),
        Kind::Radius => m.radius = distance(xy[0], xy[1]),
        Kind::Coordinate => {}
        Kind::Slope => {
            (m.slope_percent, m.slope_degrees) = slope(first, last);
            m.length = distance(first.xy(), last.xy());
        }
        Kind::Delta => m.length = distance(first.xy(), last.xy()),
    }
    if matches!(kind, Kind::Distance | Kind::Slope | Kind::Delta) {
        m.dx = last.x - first.x;
        m.dy = last.y - first.y;
        m.dz = first.z.zip(last.z).map(|(a, b)| b - a);
    }
    m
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

/// The lengths measurements are shown in.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum LengthUnit {
    Millimeter,
    Centimeter,
    Meter,
    Kilometer,
}

impl LengthUnit {
    pub fn meters(self) -> f64 {
        match self {
            LengthUnit::Millimeter => 0.001,
            LengthUnit::Centimeter => 0.01,
            LengthUnit::Meter => 1.0,
            LengthUnit::Kilometer => 1000.0,
        }
    }
}

/// The areas measurements are shown in. A dönüm is the Turkish land unit of 1000 m² (the
/// "yeni dönüm" of the cadastre), a hectare 10 000 m².
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum AreaUnit {
    SquareMeter,
    Donum,
    Hectare,
}

impl AreaUnit {
    pub fn square_meters(self) -> f64 {
        match self {
            AreaUnit::SquareMeter => 1.0,
            AreaUnit::Donum => 1000.0,
            AreaUnit::Hectare => 10_000.0,
        }
    }
}

/// A length of `v` drawing units in `unit`, the drawing being `meters_per_unit` metres per unit
/// and every drawn length standing for `scale` times itself (1 for a drawing at full size).
pub fn length_in(v: f64, meters_per_unit: f64, scale: f64, unit: LengthUnit) -> f64 {
    v * meters_per_unit * scale / unit.meters()
}

/// An area of `a` square drawing units in `unit` (lengths scaled as in [`length_in`]).
pub fn area_in(a: f64, meters_per_unit: f64, scale: f64, unit: AreaUnit) -> f64 {
    let k = meters_per_unit * scale;
    a * k * k / unit.square_meters()
}
