use crate::CadDoc;
use crate::measure::*;
use crate::pick::SnapModes;
use cadcraft_geom::Vec2;

fn close(a: f64, b: f64, tol: f64) -> bool {
    (a - b).abs() <= tol
}

fn dxf(entities: &str) -> CadDoc {
    let s = format!("0\nSECTION\n2\nENTITIES\n{entities}0\nENDSEC\n0\nEOF\n");
    CadDoc::open("m.dxf", s.as_bytes()).unwrap()
}

fn line(a: (f64, f64), b: (f64, f64)) -> String {
    format!("0\nLINE\n8\n0\n10\n{}\n20\n{}\n30\n0\n11\n{}\n21\n{}\n31\n0\n", a.0, a.1, b.0, b.1)
}

fn lwpolyline(pts: &[(f64, f64)], closed: bool) -> String {
    let mut s = format!("0\nLWPOLYLINE\n8\n0\n90\n{}\n70\n{}\n", pts.len(), u8::from(closed));
    for (x, y) in pts {
        s += &format!("10\n{x}\n20\n{y}\n");
    }
    s
}

/// A crossing of two lines, a circle, an arc, an open and a closed polyline (all apart).
fn sample() -> CadDoc {
    let mut s = line((0.0, 0.0), (100.0, 100.0));
    s += &line((0.0, 100.0), (100.0, 0.0));
    s += "0\nCIRCLE\n8\n0\n10\n300\n20\n50\n30\n0\n40\n25\n";
    s += "0\nARC\n8\n0\n10\n500\n20\n50\n30\n0\n40\n40\n50\n0\n51\n90\n";
    s += &lwpolyline(&[(0.0, 300.0), (50.0, 300.0), (50.0, 350.0), (100.0, 350.0)], false);
    s += &lwpolyline(&[(200.0, 300.0), (240.0, 300.0), (240.0, 330.0), (200.0, 330.0)], true);
    dxf(&s)
}

fn snap(doc: &CadDoc, x: f64, y: f64, ap: f64, modes: SnapModes) -> Option<(f64, f64, String)> {
    doc.snap_with(0, x, y, ap, modes).unwrap().map(|s| (s.x, s.y, s.kind))
}

const NONE: SnapModes = SnapModes { endpoint: false, midpoint: false, center: false, intersection: false, nearest: false, vertex: false };

#[test]
fn snaps_find_each_kind() {
    let doc = sample();
    let all = SnapModes::ALL;
    assert_eq!(snap(&doc, 1.0, 1.5, 4.0, all), Some((0.0, 0.0, "Endpoint".into())));
    assert_eq!(snap(&doc, 26.0, 24.0, 4.0, SnapModes { midpoint: true, ..NONE }), None, "no middle there");
    let (x, y, k) = snap(&doc, 51.0, 49.0, 4.0, all).unwrap();
    assert!(close(x, 50.0, 1e-9) && close(y, 50.0, 1e-9) && k == "Intersection", "{x} {y} {k}");
    let (x, y, k) = snap(&doc, 301.0, 49.0, 4.0, all).unwrap();
    assert_eq!((x, y, k.as_str()), (300.0, 50.0, "Center"));
    let (x, y, k) = snap(&doc, 501.0, 51.0, 3.0, SnapModes { center: true, ..NONE }).unwrap();
    assert_eq!((x, y, k.as_str()), (500.0, 50.0, "Center"));
    // The polyline's inner corner is a vertex, its open end an endpoint.
    assert_eq!(snap(&doc, 51.0, 301.0, 3.0, all), Some((50.0, 300.0, "Vertex".into())));
    assert_eq!(snap(&doc, 1.0, 301.0, 3.0, all), Some((0.0, 300.0, "Endpoint".into())));
    // Every corner of a closed polyline is a vertex.
    assert_eq!(snap(&doc, 201.0, 301.0, 3.0, all), Some((200.0, 300.0, "Vertex".into())));
    // A midpoint of a polyline side.
    assert_eq!(snap(&doc, 26.0, 301.0, 3.0, all), Some((25.0, 300.0, "Midpoint".into())));
    // Nearest: a point on the line, when nothing specific is close.
    let (x, y, k) = snap(&doc, 20.0, 21.0, 3.0, SnapModes { nearest: true, ..NONE }).unwrap();
    assert!(k == "Nearest" && close(x, y, 1e-9) && close(x, 20.5, 1e-9), "{x} {y} {k}");
}

#[test]
fn snaps_turned_off_are_not_used() {
    let doc = sample();
    // Vertex off, endpoint on: the inner corner is not taken, but the side's middle is near enough.
    let modes = SnapModes { vertex: false, ..SnapModes::ALL };
    let hit = snap(&doc, 50.5, 300.5, 3.0, modes);
    assert!(hit.as_ref().is_none_or(|h| h.2 != "Vertex"), "{hit:?}");
    // Endpoint off, vertex on: the open end is not taken.
    let hit = snap(&doc, 0.5, 300.5, 3.0, SnapModes { endpoint: false, nearest: false, midpoint: false, ..SnapModes::ALL });
    assert_eq!(hit, None);
    // Everything off: nothing.
    assert_eq!(snap(&doc, 1.0, 1.0, 4.0, NONE), None);
    // Intersection off: the crossing is not offered as one.
    let hit = snap(&doc, 50.5, 49.5, 2.0, SnapModes { intersection: false, nearest: false, ..SnapModes::ALL });
    assert!(hit.as_ref().is_none_or(|h| h.2 != "Intersection"), "{hit:?}");
}

#[test]
fn snapped_points_carry_their_elevation() {
    let doc = dxf("0\nLINE\n8\n0\n10\n0\n20\n0\n30\n10\n11\n100\n21\n0\n31\n30\n0\nPOINT\n8\n0\n10\n200\n20\n5\n30\n123.5\n");
    let end = doc.snap_with(0, 99.0, 0.5, 3.0, SnapModes::ALL).unwrap().unwrap();
    assert_eq!((end.x, end.z), (100.0, Some(30.0)));
    let mid = doc.snap_with(0, 50.5, 0.5, 3.0, SnapModes::ALL).unwrap().unwrap();
    assert_eq!((mid.kind.as_str(), mid.z), ("Midpoint", Some(20.0)));
    let node = doc.snap_with(0, 200.5, 5.5, 3.0, SnapModes::ALL).unwrap().unwrap();
    assert_eq!((node.kind.as_str(), node.z), ("Node", Some(123.5)));
}

#[test]
fn tapping_objects_gives_radius_and_area() {
    let doc = sample();
    let c = doc.pick_shape(0, 325.5, 50.0, 2.0).unwrap().unwrap();
    assert_eq!((c.kind, c.center, c.radius), ("Circle", Vec2::new(300.0, 50.0), 25.0));
    assert!(close(c.area, std::f64::consts::PI * 625.0, 1e-9));
    let a = doc.pick_shape(0, 540.5, 50.0, 2.0).unwrap().unwrap();
    assert_eq!((a.kind, a.radius), ("Arc", 40.0));
    assert!(close(a.length, std::f64::consts::FRAC_PI_2 * 40.0, 1e-9), "{}", a.length);
    let p = doc.pick_shape(0, 220.0, 300.5, 2.0).unwrap().unwrap();
    assert_eq!((p.kind, p.closed, p.editable, p.points.len()), ("Polyline", true, true, 4));
    assert!(close(p.area, 1200.0, 1e-9) && close(p.perimeter, 140.0, 1e-9), "{} {}", p.area, p.perimeter);
    let open = doc.pick_shape(0, 25.0, 300.5, 2.0).unwrap().unwrap();
    assert!(!open.closed && close(open.length, 150.0, 1e-9));
    assert!(doc.pick_shape(0, 150.0, 200.0, 2.0).unwrap().is_none());
}

#[test]
fn hatch_area_leaves_out_its_islands() {
    // A 100×100 hatch with a 20×20 island: 9600.
    let mut s = String::from("0\nHATCH\n8\n0\n10\n0\n20\n0\n30\n0\n2\nSOLID\n70\n1\n71\n0\n91\n2\n");
    for (x0, y0, x1, y1, flag) in [(0, 0, 100, 100, 3), (40, 40, 60, 60, 2)] {
        s += &format!("92\n{flag}\n72\n0\n73\n1\n93\n4\n10\n{x0}\n20\n{y0}\n10\n{x1}\n20\n{y0}\n10\n{x1}\n20\n{y1}\n10\n{x0}\n20\n{y1}\n97\n0\n");
    }
    s += "75\n0\n76\n1\n98\n0\n";
    let doc = dxf(&s);
    let h = doc.pick_shape(0, 50.0, 0.5, 2.0).unwrap().expect("the hatch");
    assert_eq!(h.kind, "Hatch");
    assert!(close(h.area, 9600.0, 1e-6), "{}", h.area);
    assert!(close(h.perimeter, 480.0, 1e-6), "{}", h.perimeter);
}

#[test]
fn snap_queries_stay_local_on_a_large_drawing() {
    // 160 000 short lines: a query near one corner must not cost what the drawing costs.
    let mut s = String::new();
    for i in 0..400 {
        for j in 0..400 {
            let (x, y) = (f64::from(i) * 10.0, f64::from(j) * 10.0);
            s += &line((x, y), (x + 6.0, y + 3.0));
        }
    }
    let doc = dxf(&s);
    assert!(doc.prepare_snaps(0).unwrap() > 100_000);
    let started = std::time::Instant::now();
    for k in 0..50 {
        let x = 1000.0 + f64::from(k) * 10.0;
        let hit = doc.snap_with(0, x + 0.4, 1000.3, 2.0, SnapModes::ALL).unwrap().unwrap();
        assert_eq!((hit.x, hit.y, hit.kind.as_str()), (x, 1000.0, "Endpoint"));
    }
    let per_query = started.elapsed() / 50;
    // Debug builds included; a scan of every object takes far longer.
    assert!(per_query < std::time::Duration::from_millis(50), "{per_query:?} per query");
}

#[test]
fn measures_lengths_areas_angles_and_slopes() {
    let p = |x, y| MPoint::new(x, y);
    let d = measure(Kind::Distance, &[p(0.0, 0.0), p(3.0, 4.0)]);
    assert!(d.ready && d.length == 5.0 && d.dx == 3.0 && d.dy == 4.0 && d.dz.is_none());
    assert!(!measure(Kind::Distance, &[p(0.0, 0.0)]).ready);
    let c = measure(Kind::Chain, &[p(0.0, 0.0), p(3.0, 4.0), p(3.0, 10.0)]);
    assert_eq!(c.length, 11.0);
    // A 40×30 rectangle, far from the origin (UTM-like coordinates): area exact.
    let (x0, y0) = (500_000.0, 4_400_000.0);
    let a = measure(Kind::Area, &[p(x0, y0), p(x0 + 40.0, y0), p(x0 + 40.0, y0 + 30.0), p(x0, y0 + 30.0)]);
    assert_eq!((a.area, a.perimeter), (1200.0, 140.0));
    // The same clockwise.
    let cw = measure(Kind::Area, &[p(0.0, 0.0), p(0.0, 30.0), p(40.0, 30.0), p(40.0, 0.0)]);
    assert_eq!(cw.area, 1200.0);
    assert!(!measure(Kind::Area, &[p(0.0, 0.0), p(1.0, 0.0)]).ready);
    let right = measure(Kind::Angle, &[p(10.0, 0.0), p(0.0, 0.0), p(0.0, 5.0)]);
    assert!(close(right.angle, 90.0, 1e-12));
    let obtuse = measure(Kind::Angle, &[p(10.0, 0.0), p(0.0, 0.0), p(-1.0, 1.0)]);
    assert!(close(obtuse.angle, 135.0, 1e-12), "{}", obtuse.angle);
    assert!(close(angle(Vec2::new(1.0, 0.0), Vec2::ZERO, Vec2::new(-1.0, 0.0)), 180.0, 1e-12));
    let r = measure(Kind::Radius, &[p(300.0, 50.0), p(325.0, 50.0)]);
    assert_eq!(r.radius, 25.0);
    // Slope on a section: 1 up over 20 along is 5 %.
    let s = measure(Kind::Slope, &[p(0.0, 0.0), p(20.0, 1.0)]);
    assert!(close(s.slope_percent, 5.0, 1e-12) && close(s.slope_degrees, 0.05f64.atan().to_degrees(), 1e-12));
    // Slope on a plan with elevations: 2 m down over 100 m is 2 %.
    let s = measure(Kind::Slope, &[MPoint { x: 0.0, y: 0.0, z: Some(12.0) }, MPoint { x: 60.0, y: 80.0, z: Some(10.0) }]);
    assert!(close(s.slope_percent, 2.0, 1e-12) && s.dz == Some(-2.0));
    assert_eq!(measure(Kind::Slope, &[p(5.0, 0.0), p(5.0, 3.0)]).slope_degrees, 90.0);
    let delta = measure(Kind::Delta, &[p(10.0, 20.0), p(4.0, 28.0)]);
    assert_eq!((delta.dx, delta.dy, delta.length), (-6.0, 8.0, 10.0));
    assert!(measure(Kind::Coordinate, &[p(1.0, 2.0)]).ready);
    assert!(!measure(Kind::Distance, &[p(f64::NAN, 0.0), p(1.0, 1.0)]).ready);
}

#[test]
fn units_convert_to_metres_donum_and_hectare() {
    assert_eq!(insunits_meters(4), Some(0.001));
    assert_eq!(insunits_meters(6), Some(1.0));
    assert_eq!(insunits_meters(1), Some(0.0254));
    assert_eq!(insunits_meters(0), None);
    assert_eq!(insunits_meters(99), None);
    // 12 345 mm drawn = 12.345 m = 1234.5 cm = 0.012345 km.
    assert!(close(length_in(12_345.0, 0.001, 1.0, LengthUnit::Meter), 12.345, 1e-12));
    assert!(close(length_in(12_345.0, 0.001, 1.0, LengthUnit::Centimeter), 1234.5, 1e-9));
    assert!(close(length_in(12_345.0, 0.001, 1.0, LengthUnit::Kilometer), 0.012_345, 1e-15));
    assert!(close(length_in(2.5, 1.0, 1.0, LengthUnit::Millimeter), 2500.0, 1e-9));
    // A scale factor: a 1:100 sheet in mm, 35 mm on paper is 3.5 m.
    assert!(close(length_in(35.0, 0.001, 100.0, LengthUnit::Meter), 3.5, 1e-12));
    // 1 dönüm = 1000 m², 1 ha = 10 000 m² = 10 dönüm.
    assert!(close(area_in(1000.0, 1.0, 1.0, AreaUnit::Donum), 1.0, 1e-12));
    assert!(close(area_in(25_000.0, 1.0, 1.0, AreaUnit::Hectare), 2.5, 1e-12));
    assert!(close(area_in(25_000.0, 1.0, 1.0, AreaUnit::Donum), 25.0, 1e-12));
    // An area drawn in mm²: 2 000 000 000 mm² = 2000 m² = 2 dönüm = 0.2 ha.
    assert!(close(area_in(2e9, 0.001, 1.0, AreaUnit::SquareMeter), 2000.0, 1e-6));
    assert!(close(area_in(2e9, 0.001, 1.0, AreaUnit::Donum), 2.0, 1e-9));
    assert!(close(area_in(2e9, 0.001, 1.0, AreaUnit::Hectare), 0.2, 1e-9));
    // Area scales with the square of the scale factor.
    assert!(close(area_in(10.0, 1.0, 10.0, AreaUnit::SquareMeter), 1000.0, 1e-9));
}

#[test]
fn drawing_units_come_from_insunits() {
    let s = "0\nSECTION\n2\nHEADER\n9\n$INSUNITS\n70\n4\n0\nENDSEC\n0\nSECTION\n2\nENTITIES\n0\nLINE\n8\n0\n10\n0\n20\n0\n11\n1\n21\n0\n0\nENDSEC\n0\nEOF\n";
    let doc = CadDoc::open("u.dxf", s.as_bytes()).unwrap();
    assert_eq!(doc.insunits(), 4);
    assert_eq!(sample().insunits(), 0);
}
