//! What measuring asks of the drawing: object snaps of the kinds the person turned on, the
//! elevation under a snapped point, and the circle, arc or closed outline under a tap.
//!
//! Every query goes through the engine's spatial index (its object snap and pick do), so it looks
//! only at the objects around the touch: on a 20 MB drawing a query costs what the neighbourhood
//! costs, not what the drawing does. [`CadDoc::prepare_snaps`] builds that index ahead of the first
//! touch.

use cadcraft_doc::{EntityKind, Space};
use cadcraft_geom::{PI, Polyline, TAU, Vec2};

use crate::measure::MPoint;
use crate::{CadDoc, CadError};

/// The object snaps measuring may use (the person turns each on or off: "Yakalama").
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct SnapModes {
    /// Ends of lines and arcs, a polyline's open ends, and point objects (survey points).
    pub endpoint: bool,
    pub midpoint: bool,
    /// The centre of a circle, an arc or an ellipse.
    pub center: bool,
    pub intersection: bool,
    /// The nearest point on a line or curve (when nothing more specific is near).
    pub nearest: bool,
    /// A polyline's vertices between its ends (and all of a closed one's).
    pub vertex: bool,
}

impl SnapModes {
    pub const ALL: SnapModes = SnapModes { endpoint: true, midpoint: true, center: true, intersection: true, nearest: true, vertex: true };
}

/// A point an object snap found, with its elevation when the object has one.
#[derive(Clone, Debug, PartialEq)]
pub struct MeasureSnap {
    pub x: f64,
    pub y: f64,
    pub z: Option<f64>,
    /// "Endpoint", "Vertex", "Midpoint", "Center", "Intersection", "Nearest", "Node", "Quadrant" or "Insertion".
    pub kind: String,
}

/// An object measuring can take whole: tap a circle for its radius, a closed polyline or a hatch
/// for its area.
#[derive(Clone, Debug, PartialEq)]
pub struct Shape {
    /// "Circle", "Arc", "Polyline", "Hatch", "Ellipse" or "Region".
    pub kind: &'static str,
    pub center: Vec2,
    pub radius: f64,
    /// Area and perimeter of a closed shape (an open polyline: area as if closed, its own length).
    pub area: f64,
    pub perimeter: f64,
    /// Length along the object (an arc's, a polyline's).
    pub length: f64,
    pub closed: bool,
    /// Whether `points` are the object's exact corners (straight sides only), so they can be
    /// moved like any measured point; otherwise they only draw its outline.
    pub editable: bool,
    pub points: Vec<MPoint>,
}

/// Most outline points a shape hands over for drawing.
const MAX_OUTLINE: usize = 4000;
/// Most corners a polyline may have to be measured point by point (each a drag handle).
const MAX_EDITABLE: usize = 500;

impl CadDoc {
    /// The drawing's `INSUNITS` (0 when it does not say).
    pub fn insunits(&self) -> i64 {
        self.drawing.header.i64("INSUNITS", 0)
    }

    /// Builds the spatial index snaps and picks use for `space` (it is cached), so the first
    /// touch does not wait for it. The number of objects indexed (0 for a drawing small enough to
    /// search whole).
    pub fn prepare_snaps(&self, space: u32) -> Result<u32, CadError> {
        let (_, sp) = self.spaces.get(space as usize).ok_or(CadError::NoSpace(space))?;
        Ok(cadcraft_engine::spatial::index(&self.drawing, sp).map_or(0, |ix| ix.len() as u32))
    }

    /// The object snap nearest world point (`x`, `y`) within `aperture` drawing units among the
    /// kinds `modes` turns on; specific snaps (an end, a centre) win over Nearest.
    pub fn snap_with(&self, space: u32, x: f64, y: f64, aperture: f64, modes: SnapModes) -> Result<Option<MeasureSnap>, CadError> {
        use cadcraft_engine::snap::mode;
        let (_, sp) = self.spaces.get(space as usize).ok_or(CadError::NoSpace(space))?;
        let mut bits = 0;
        if modes.endpoint || modes.vertex {
            bits |= mode::END;
        }
        if modes.endpoint {
            bits |= mode::NOD;
        }
        if modes.midpoint {
            bits |= mode::MID;
        }
        if modes.center {
            bits |= mode::CEN;
        }
        if modes.intersection {
            bits |= mode::INT;
        }
        if modes.nearest {
            bits |= mode::NEA;
        }
        let cursor = Vec2::new(x, y);
        let find = |bits: u32| cadcraft_engine::snap::osnap(&self.drawing, sp, cursor, aperture, bits, None, false);
        let mut hit = find(bits);
        let mut kind = hit.map(|h| h.name);
        if let Some(h) = hit
            && h.mode == mode::END
        {
            let vertex = self.is_polyline_vertex(sp, h.point, aperture);
            kind = Some(if vertex { "Vertex" } else { "Endpoint" });
            // An end the person turned off: look again without ends.
            if (vertex && !modes.vertex) || (!vertex && !modes.endpoint) {
                hit = find(bits & !mode::END);
                kind = hit.map(|h| h.name);
            }
        }
        Ok(hit.zip(kind).map(|(h, kind)| MeasureSnap { x: h.point.x, y: h.point.y, z: self.z_at(sp, h.point, aperture), kind: kind.to_string() }))
    }

    /// Whether `p` is a corner of a polyline near it other than an open polyline's two ends.
    fn is_polyline_vertex(&self, sp: &Space, p: Vec2, aperture: f64) -> bool {
        let tol = (aperture * 1e-3).max(1e-9);
        cadcraft_engine::select::pick_all(&self.drawing, sp, p, tol).into_iter().filter_map(|h| self.drawing.entity(h)).any(|e| {
            let (pts, closed): (Vec<Vec2>, bool) = match &e.kind {
                EntityKind::LwPolyline(pl) => (pl.vertices.iter().map(|v| v.p).collect(), pl.closed),
                EntityKind::Polyline3d(pl) => (pl.points.iter().map(|v| v.xy()).collect(), pl.closed),
                _ => return false,
            };
            let n = pts.len();
            pts.iter().enumerate().any(|(i, q)| q.near(p, tol) && (closed || (i > 0 && i + 1 < n)))
        })
    }

    /// The elevation of the object under snapped point `p`, when it has one: a 3D line or polyline
    /// (interpolated along it), a point object, a circle's or arc's plane, a polyline's elevation.
    fn z_at(&self, sp: &Space, p: Vec2, aperture: f64) -> Option<f64> {
        let tol = (aperture * 1e-3).max(1e-9);
        let along = |a: cadcraft_geom::Vec3, b: cadcraft_geom::Vec3| -> Option<f64> {
            let (a2, b2) = (a.xy(), b.xy());
            let len2 = (b2 - a2).len2();
            if a2.near(p, tol) {
                return Some(a.z);
            }
            if b2.near(p, tol) {
                return Some(b.z);
            }
            if len2 == 0.0 {
                return None;
            }
            let t = (p - a2).dot(b2 - a2) / len2;
            let foot = a2.lerp(b2, t);
            ((0.0..=1.0).contains(&t) && foot.near(p, tol)).then_some(a.z + (b.z - a.z) * t)
        };
        for h in cadcraft_engine::select::pick_all(&self.drawing, sp, p, tol) {
            let Some(e) = self.drawing.entity(h) else { continue };
            let z = match &e.kind {
                EntityKind::Line(l) => along(l.a, l.b),
                EntityKind::Point(pt) => Some(pt.p.z),
                EntityKind::Circle(c) => Some(c.center.z),
                EntityKind::Arc(a) => Some(a.center.z),
                EntityKind::LwPolyline(pl) => Some(pl.elevation),
                EntityKind::Polyline3d(pl) => {
                    let n = pl.points.len();
                    let segs = if pl.closed { n } else { n.saturating_sub(1) };
                    (0..segs).find_map(|i| along(pl.points[i], pl.points[(i + 1) % n]))
                }
                _ => None,
            };
            if let Some(z) = z.filter(|z| z.is_finite()) {
                return Some(z);
            }
        }
        None
    }

    /// The circle, arc, polyline, hatch, ellipse or region within `aperture` of (`x`, `y`), the
    /// nearest first; `None` when the object there has no radius or area (or is inside a block).
    pub fn pick_shape(&self, space: u32, x: f64, y: f64, aperture: f64) -> Result<Option<Shape>, CadError> {
        let (_, sp) = self.spaces.get(space as usize).ok_or(CadError::NoSpace(space))?;
        let p = Vec2::new(x, y);
        for h in cadcraft_engine::select::pick_all(&self.drawing, sp, p, aperture) {
            if let Some(shape) = self.drawing.entity(h).and_then(|e| shape_of(&e.kind)) {
                return Ok(Some(shape));
            }
        }
        Ok(None)
    }
}

fn empty(kind: &'static str) -> Shape {
    Shape { kind, center: Vec2::ZERO, radius: 0.0, area: 0.0, perimeter: 0.0, length: 0.0, closed: false, editable: false, points: Vec::new() }
}

/// An outline tessellated finely enough to look right at any zoom, at most [`MAX_OUTLINE`] points.
fn outline(pts: Vec<Vec2>) -> Vec<MPoint> {
    let step = pts.len().div_ceil(MAX_OUTLINE).max(1);
    pts.into_iter().step_by(step).map(|p| MPoint::new(p.x, p.y)).collect()
}

fn tolerance(size: f64) -> f64 {
    (size / 2000.0).max(1e-9)
}

fn shape_of(kind: &EntityKind) -> Option<Shape> {
    Some(match kind {
        EntityKind::Circle(c) => {
            let r = c.radius;
            Shape { center: c.center.xy(), radius: r, area: PI * r * r, perimeter: TAU * r, length: TAU * r, closed: true, ..empty("Circle") }
        }
        EntityKind::Arc(a) => {
            let arc = cadcraft_geom::Arc::new(a.center.xy(), a.radius, a.start, a.end);
            let mut pts = Vec::new();
            arc.tessellate(tolerance(a.radius), &mut pts);
            Shape { center: a.center.xy(), radius: a.radius, length: arc.len(), points: outline(pts), ..empty("Arc") }
        }
        EntityKind::LwPolyline(pl) => {
            let explicit =
                pl.closed || pl.vertices.len() > 2 && pl.vertices.first().zip(pl.vertices.last()).is_some_and(|(a, b)| a.p.near(b.p, 1e-9));
            let area_geom = Polyline { vertices: pl.vertices.clone(), closed: true };
            let drawn = Polyline { vertices: pl.vertices.clone(), closed: pl.closed };
            let straight = pl.vertices.iter().all(|v| v.bulge == 0.0);
            let editable = straight && pl.vertices.len() <= MAX_EDITABLE;
            let points = if editable {
                let mut v: Vec<MPoint> = pl.vertices.iter().map(|v| MPoint { x: v.p.x, y: v.p.y, z: Some(pl.elevation) }).collect();
                // A polyline drawn closed by repeating its first point: the repeat is not a corner.
                if !pl.closed && explicit {
                    v.pop();
                }
                v
            } else {
                let b = cadcraft_geom::Bounds2::from_points(pl.vertices.iter().map(|v| v.p));
                outline(drawn.tessellate(tolerance(b.width().max(b.height()))))
            };
            Shape {
                area: area_geom.area().abs(),
                perimeter: drawn.len(),
                length: drawn.len(),
                closed: explicit,
                editable,
                points,
                ..empty("Polyline")
            }
        }
        EntityKind::Polyline3d(pl) => {
            let pts: Vec<Vec2> = pl.points.iter().map(|p| p.xy()).collect();
            let (area, closed_len) = crate::measure::polygon(&pts);
            let open_len = crate::measure::chain_length(&pts);
            let explicit = pl.closed || pts.len() > 2 && pts.first().zip(pts.last()).is_some_and(|(a, b)| a.near(*b, 1e-9));
            let editable = pts.len() <= MAX_EDITABLE;
            let mut points: Vec<MPoint> = pl.points.iter().map(|p| MPoint { x: p.x, y: p.y, z: Some(p.z) }).collect();
            if !pl.closed && explicit {
                points.pop();
            }
            if !editable {
                points = outline(pts);
            }
            Shape {
                area,
                perimeter: if pl.closed { closed_len } else { open_len },
                length: open_len,
                closed: explicit,
                editable,
                points,
                ..empty("Polyline")
            }
        }
        EntityKind::Hatch(h) => {
            // Odd parity, as the engine fills it: a loop inside an odd number of others is an island.
            let geoms: Vec<Polyline> = h.loops.iter().map(|l| Polyline { vertices: l.vertices.clone(), closed: true }).collect();
            if geoms.is_empty() {
                return None;
            }
            let probe_polys: Vec<Vec<Vec2>> = geoms.iter().map(|g| g.tessellate(1e-3)).collect();
            let (mut area, mut perimeter) = (0.0, 0.0);
            for (i, g) in geoms.iter().enumerate() {
                let probe = probe_polys.get(i).and_then(|p| p.first().copied());
                let depth =
                    probe.map_or(0, |pt| probe_polys.iter().enumerate().filter(|(j, q)| *j != i && cadcraft_geom::point_in_polygon(q, pt)).count());
                area += if depth % 2 == 0 { g.area().abs() } else { -g.area().abs() };
                perimeter += g.len();
            }
            // The outline drawn is the largest loop.
            let largest = geoms.iter().max_by(|a, b| a.area().abs().total_cmp(&b.area().abs()))?;
            let b = cadcraft_geom::Bounds2::from_points(largest.vertices.iter().map(|v| v.p));
            let pts = largest.tessellate(tolerance(b.width().max(b.height())));
            Shape { area: area.abs(), perimeter, length: perimeter, closed: true, points: outline(pts), ..empty("Hatch") }
        }
        EntityKind::Ellipse(el) => {
            let e = cadcraft_geom::Ellipse { center: el.center.xy(), major: el.major.xy(), ratio: el.ratio, start: el.start, end: el.end };
            if !e.is_full() {
                return None;
            }
            let a = el.major.xy().len();
            let mut pts = Vec::new();
            e.tessellate(tolerance(a), &mut pts);
            let perimeter = crate::measure::polygon(&pts).1;
            Shape {
                center: e.center,
                area: PI * a * a * el.ratio,
                perimeter,
                length: perimeter,
                closed: true,
                points: outline(pts),
                ..empty("Ellipse")
            }
        }
        EntityKind::Region(r) => {
            let mut pts = Vec::new();
            for s in r.segments() {
                s.tessellate(1e-3_f64.max(r.perimeter() / 4000.0), &mut pts);
            }
            Shape { area: r.area(), perimeter: r.perimeter(), length: r.perimeter(), closed: true, points: outline(pts), ..empty("Region") }
        }
        _ => return None,
    })
}
