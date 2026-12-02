//! Measuring geometry shared by the drawing viewer (DWG/DXF, `mo-cad`) and the PDF viewer
//! (scanned plans and project drawings): the numbers a field engineer reads off a sheet (lengths,
//! chains, areas and perimeters, angles, radii, slopes, ΔX/ΔY), the units they are shown in, and
//! the scale that turns a length on paper into a length on the ground.
//!
//! Everything here is plain arithmetic on points the person placed. No document is read and
//! nothing is written, so these functions may run on any thread.
//!
//! Docs: `docs/CAD-OLCUM.md` (drawings) and `docs/PDF-OLCUM.md` (PDF pages).

pub mod scale;

#[cfg(test)]
mod tests;

/// A measured point in the sheet's own units (drawing units, or PDF points on a page); `z` when
/// the snapped object carries an elevation.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Point {
    pub x: f64,
    pub y: f64,
    pub z: Option<f64>,
}

impl Point {
    pub fn new(x: f64, y: f64) -> Self {
        Point { x, y, z: None }
    }
    fn plan(self) -> (f64, f64) {
        (self.x, self.y)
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

/// A measurement's results, all in the sheet's units (degrees for angles); fields a kind does
/// not produce are 0 (or `None`). `ready` is false while points are missing.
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

/// The straight distance between `a` and `b` (x, y).
pub fn distance(a: (f64, f64), b: (f64, f64)) -> f64 {
    (b.0 - a.0).hypot(b.1 - a.1)
}

/// The length along `pts` in order.
pub fn chain_length(pts: &[(f64, f64)]) -> f64 {
    pts.windows(2).map(|w| distance(w[0], w[1])).sum()
}

/// The unsigned area of the closed polygon through `pts` (the shoelace formula). Measured about
/// the first point rather than the origin, so a small plot far from the origin (UTM/ITRF
/// coordinates in the millions) keeps its precision.
pub fn polygon_area(pts: &[(f64, f64)]) -> f64 {
    if pts.len() < 3 {
        return 0.0;
    }
    let (ox, oy) = pts[0];
    let n = pts.len();
    let mut twice = 0.0;
    for i in 0..n {
        let (x0, y0) = (pts[i].0 - ox, pts[i].1 - oy);
        let (x1, y1) = (pts[(i + 1) % n].0 - ox, pts[(i + 1) % n].1 - oy);
        twice += x0 * y1 - x1 * y0;
    }
    (twice / 2.0).abs()
}

/// The area and perimeter of the closed polygon through `pts` (the last point joins the first).
pub fn polygon(pts: &[(f64, f64)]) -> (f64, f64) {
    if pts.len() < 2 {
        return (0.0, 0.0);
    }
    let closing = if pts.len() > 2 { distance(pts[pts.len() - 1], pts[0]) } else { 0.0 };
    (polygon_area(pts), chain_length(pts) + closing)
}

/// The angle at `vertex` between the arms to `a` and `c`, in degrees (0–180); 0 when an arm has no length.
pub fn angle(a: (f64, f64), vertex: (f64, f64), c: (f64, f64)) -> f64 {
    let (ux, uy) = (a.0 - vertex.0, a.1 - vertex.1);
    let (vx, vy) = (c.0 - vertex.0, c.1 - vertex.1);
    if (ux == 0.0 && uy == 0.0) || (vx == 0.0 && vy == 0.0) {
        return 0.0;
    }
    (ux * vy - uy * vx).abs().atan2(ux * vx + uy * vy).to_degrees()
}

/// Slope from `a` to `b`: (percent, degrees). With both elevations and a Z difference, rise is ΔZ
/// over the plan distance (a slope on a plan); otherwise ΔY over |ΔX| (a slope on a section).
pub fn slope(a: Point, b: Point) -> (f64, f64) {
    let (rise, run) = match (a.z, b.z) {
        (Some(za), Some(zb)) if (zb - za).abs() > 0.0 => ((zb - za).abs(), distance(a.plan(), b.plan())),
        _ => ((b.y - a.y).abs(), (b.x - a.x).abs()),
    };
    if run == 0.0 {
        return if rise == 0.0 { (0.0, 0.0) } else { (f64::INFINITY, 90.0) };
    }
    (rise / run * 100.0, rise.atan2(run).to_degrees())
}

/// Measures `pts` as `kind`.
pub fn measure(kind: Kind, pts: &[Point]) -> Measured {
    let mut m = Measured { ready: pts.len() >= kind.min_points() && pts.iter().all(|p| p.x.is_finite() && p.y.is_finite()), ..Measured::default() };
    if !m.ready {
        return m;
    }
    let xy: Vec<(f64, f64)> = pts.iter().map(|p| p.plan()).collect();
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
            m.length = distance(first.plan(), last.plan());
        }
        Kind::Delta => m.length = distance(first.plan(), last.plan()),
    }
    if matches!(kind, Kind::Distance | Kind::Slope | Kind::Delta) {
        m.dx = last.x - first.x;
        m.dy = last.y - first.y;
        m.dz = first.z.zip(last.z).map(|(a, b)| b - a);
    }
    m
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

/// A length of `v` sheet units in `unit`, the sheet being `meters_per_unit` metres per unit and
/// every drawn length standing for `scale` times itself (1 for a drawing at full size).
pub fn length_in(v: f64, meters_per_unit: f64, scale: f64, unit: LengthUnit) -> f64 {
    v * meters_per_unit * scale / unit.meters()
}

/// An area of `a` square sheet units in `unit` (lengths scaled as in [`length_in`]).
pub fn area_in(a: f64, meters_per_unit: f64, scale: f64, unit: AreaUnit) -> f64 {
    let k = meters_per_unit * scale;
    a * k * k / unit.square_meters()
}
