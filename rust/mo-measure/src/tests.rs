use crate::scale::*;
use crate::*;

fn close(a: f64, b: f64, tol: f64) -> bool {
    (a - b).abs() <= tol
}

fn p(x: f64, y: f64) -> Point {
    Point::new(x, y)
}

#[test]
fn polygons_have_exact_areas_wherever_they_are() {
    // A 40×30 rectangle, both ways round, near the origin and far from it (UTM-like).
    let rect = [(0.0, 0.0), (40.0, 0.0), (40.0, 30.0), (0.0, 30.0)];
    assert_eq!(polygon(&rect), (1200.0, 140.0));
    let cw: Vec<_> = rect.iter().rev().copied().collect();
    assert_eq!(polygon(&cw), (1200.0, 140.0));
    let far: Vec<_> = rect.iter().map(|(x, y)| (x + 500_000.0, y + 4_400_000.0)).collect();
    assert_eq!(polygon(&far), (1200.0, 140.0));
    // A right triangle and an L-shaped (concave) plot.
    assert_eq!(polygon_area(&[(0.0, 0.0), (6.0, 0.0), (0.0, 8.0)]), 24.0);
    let l = [(0.0, 0.0), (20.0, 0.0), (20.0, 10.0), (10.0, 10.0), (10.0, 30.0), (0.0, 30.0)];
    assert_eq!(polygon(&l), (400.0, 100.0));
    // Too few corners: no area.
    assert_eq!(polygon_area(&[(0.0, 0.0), (1.0, 1.0)]), 0.0);
    assert_eq!(polygon(&[(0.0, 0.0)]), (0.0, 0.0));
}

#[test]
fn measures_every_kind() {
    let d = measure(Kind::Distance, &[p(0.0, 0.0), p(3.0, 4.0)]);
    assert!(d.ready && d.length == 5.0 && d.dx == 3.0 && d.dy == 4.0 && d.dz.is_none());
    assert!(!measure(Kind::Distance, &[p(0.0, 0.0)]).ready);
    assert_eq!(measure(Kind::Chain, &[p(0.0, 0.0), p(3.0, 4.0), p(3.0, 10.0)]).length, 11.0);
    let a = measure(Kind::Area, &[p(0.0, 0.0), p(40.0, 0.0), p(40.0, 30.0), p(0.0, 30.0)]);
    assert_eq!((a.area, a.perimeter), (1200.0, 140.0));
    assert!(!measure(Kind::Area, &[p(0.0, 0.0), p(1.0, 0.0)]).ready);
    assert!(close(measure(Kind::Angle, &[p(10.0, 0.0), p(0.0, 0.0), p(0.0, 5.0)]).angle, 90.0, 1e-12));
    assert!(close(measure(Kind::Angle, &[p(10.0, 0.0), p(0.0, 0.0), p(-1.0, 1.0)]).angle, 135.0, 1e-12));
    assert!(close(angle((1.0, 0.0), (0.0, 0.0), (-1.0, 0.0)), 180.0, 1e-12));
    assert_eq!(angle((0.0, 0.0), (0.0, 0.0), (1.0, 0.0)), 0.0);
    assert_eq!(measure(Kind::Radius, &[p(300.0, 50.0), p(325.0, 50.0)]).radius, 25.0);
    let s = measure(Kind::Slope, &[p(0.0, 0.0), p(20.0, 1.0)]);
    assert!(close(s.slope_percent, 5.0, 1e-12));
    let s = measure(Kind::Slope, &[Point { x: 0.0, y: 0.0, z: Some(12.0) }, Point { x: 60.0, y: 80.0, z: Some(10.0) }]);
    assert!(close(s.slope_percent, 2.0, 1e-12) && s.dz == Some(-2.0));
    let delta = measure(Kind::Delta, &[p(10.0, 20.0), p(4.0, 28.0)]);
    assert_eq!((delta.dx, delta.dy, delta.length), (-6.0, 8.0, 10.0));
    assert!(!measure(Kind::Distance, &[p(f64::NAN, 0.0), p(1.0, 1.0)]).ready);
}

#[test]
fn areas_convert_to_square_metres_donum_and_hectare() {
    // 1 dönüm = 1000 m², 1 ha = 10 000 m² = 10 dönüm.
    assert!(close(area_in(1000.0, 1.0, 1.0, AreaUnit::Donum), 1.0, 1e-12));
    assert!(close(area_in(25_000.0, 1.0, 1.0, AreaUnit::Hectare), 2.5, 1e-12));
    assert!(close(area_in(25_000.0, 1.0, 1.0, AreaUnit::Donum), 25.0, 1e-12));
    // Area scales with the square of the length scale.
    assert!(close(area_in(10.0, 1.0, 10.0, AreaUnit::SquareMeter), 1000.0, 1e-9));
    assert!(close(length_in(35.0, 0.001, 100.0, LengthUnit::Meter), 3.5, 1e-12));
}

#[test]
fn ratio_scales_follow_the_paper() {
    assert!(close(PDF_POINT_MM, 0.352_777_777_777_777_8, 1e-15));
    assert!(close(PDF_POINT_METERS * 1000.0, PDF_POINT_MM, 1e-15));
    // 1:100 on a PDF page: 72 pt (an inch, 25.4 mm on paper) is 2.54 m on the ground.
    let k = from_ratio(100.0, PDF_POINT_METERS).unwrap();
    assert!(close(length_in(72.0, k, 1.0, LengthUnit::Meter), 2.54, 1e-12));
    // 1:500: 1 cm on paper (72/2.54 pt) is 5 m.
    let k = from_ratio(500.0, PDF_POINT_METERS).unwrap();
    assert!(close(length_in(72.0 / 2.54, k, 1.0, LengthUnit::Meter), 5.0, 1e-12));
    // 1:1000: a 10 cm × 10 cm square on paper is 100 m × 100 m = 10 000 m² = 10 dönüm = 1 ha.
    let k = from_ratio(1000.0, PDF_POINT_METERS).unwrap();
    let side = 100.0 * 72.0 / 25.4;
    let sq = [(0.0, 0.0), (side, 0.0), (side, side), (0.0, side)];
    let (area, perimeter) = polygon(&sq);
    assert!(close(area_in(area, k, 1.0, AreaUnit::SquareMeter), 10_000.0, 1e-6));
    assert!(close(area_in(area, k, 1.0, AreaUnit::Donum), 10.0, 1e-9));
    assert!(close(area_in(area, k, 1.0, AreaUnit::Hectare), 1.0, 1e-9));
    assert!(close(length_in(perimeter, k, 1.0, LengthUnit::Meter), 400.0, 1e-9));
    // 1:50 and 1:200 are 1:100 halved and doubled.
    let k100 = from_ratio(100.0, PDF_POINT_METERS).unwrap();
    assert!(close(from_ratio(50.0, PDF_POINT_METERS).unwrap() * 2.0, k100, 1e-18));
    assert!(close(from_ratio(200.0, PDF_POINT_METERS).unwrap(), 2.0 * k100, 1e-18));
    // And back: the ratio a scale stands for.
    assert!(close(ratio_of(k100, PDF_POINT_METERS), 100.0, 1e-9));
    for bad in [0.0, -100.0, f64::NAN, f64::INFINITY] {
        assert_eq!(from_ratio(bad, PDF_POINT_METERS), None, "{bad}");
    }
    assert_eq!(from_ratio(100.0, 0.0), None);
}

#[test]
fn reference_scales_come_from_a_known_length() {
    // A 5 m dimension line drawn 200 pt long: 2.5 cm per point.
    let k = from_reference((100.0, 100.0), (300.0, 100.0), 5.0, LengthUnit::Meter).unwrap();
    assert!(close(k, 0.025, 1e-15));
    // The same in other units, and slanted (a 3-4-5 triangle of 40×30 pt = 50 pt).
    let mm = from_reference((0.0, 0.0), (40.0, 30.0), 1250.0, LengthUnit::Millimeter).unwrap();
    assert!(close(mm, 0.025, 1e-15));
    let cm = from_reference((0.0, 0.0), (40.0, 30.0), 125.0, LengthUnit::Centimeter).unwrap();
    assert!(close(cm, 0.025, 1e-15));
    let km = from_reference((0.0, 0.0), (0.0, 50.0), 0.00125, LengthUnit::Kilometer).unwrap();
    assert!(close(km, 0.025, 1e-15));
    // Measuring with it: 120 pt is 3 m; a 80×40 pt rectangle is 2 m × 1 m = 2 m².
    assert!(close(length_in(120.0, k, 1.0, LengthUnit::Meter), 3.0, 1e-12));
    let (area, _) = polygon(&[(0.0, 0.0), (80.0, 0.0), (80.0, 40.0), (0.0, 40.0)]);
    assert!(close(area_in(area, k, 1.0, AreaUnit::SquareMeter), 2.0, 1e-12));
    // A reference that matches a ratio: 1 cm on paper standing for 1 m is 1:100.
    let paper_cm = 72.0 / 2.54;
    let r = from_reference((0.0, 0.0), (paper_cm, 0.0), 1.0, LengthUnit::Meter).unwrap();
    assert!(close(ratio_of(r, PDF_POINT_METERS), 100.0, 1e-9));
    // Nothing to scale from.
    assert_eq!(from_reference((1.0, 1.0), (1.0, 1.0), 5.0, LengthUnit::Meter), None);
    assert_eq!(from_reference((0.0, 0.0), (1.0, 0.0), 0.0, LengthUnit::Meter), None);
    assert_eq!(from_reference((0.0, 0.0), (1.0, 0.0), -2.0, LengthUnit::Meter), None);
    assert_eq!(from_reference((0.0, 0.0), (1.0, 0.0), f64::NAN, LengthUnit::Meter), None);
    assert_eq!(from_reference((0.0, 0.0), (f64::INFINITY, 0.0), 1.0, LengthUnit::Meter), None);
}

#[test]
fn iso_sheets_are_recognised_either_way_round() {
    let mm = |pt: f64| pt * PDF_POINT_MM;
    assert_eq!(iso_sheet(mm(595.0), mm(842.0)), Some("A4"));
    assert_eq!(iso_sheet(mm(842.0), mm(595.0)), Some("A4"));
    assert_eq!(iso_sheet(841.0, 594.0), Some("A1"));
    assert_eq!(iso_sheet(1189.0, 841.0), Some("A0"));
    assert_eq!(iso_sheet(mm(612.0), mm(792.0)), None, "US Letter");
    assert_eq!(iso_sheet(500.0, 500.0), None);
}
