//! The geometry the server reaches: `DesignGeometry.rotateAround` / `imagePlacement` / `effectiveDpi` (used by
//! [`Placement`] and preflight) and the analytic die-cut geometry of Scala `CutGeometry.scala` (used by
//! [`crate::preflight`]): shape contours, sampling, point-in-path, corner angles, shaped safe-area checks and the
//! white-ink choke inset. Pure functions, all values in mm / degrees. (The SVG path serializer `toSvgPathD` and the
//! editor's interaction geometry — resize / rotate / snapping — are UI-only and not ported.)

use crate::model::{
    CutKind, CutShape, CutSpec, DesignFormat, ImageCrop, ImageFit, PathSegment, Placement, Point,
    Rect, Units, VectorContour, VectorPath,
};

/// Java `Math.round(double)` (half up, towards +∞), as `f64`.
pub(crate) fn java_round(x: f64) -> f64 {
    if x.is_nan() {
        return 0.0;
    }
    let f = x.floor();
    if x - f >= 0.5 { f + 1.0 } else { f }
}

pub fn rotate_around(p: Point, center: Point, degrees: f64) -> Point {
    if degrees == 0.0 {
        p
    } else {
        let rad = degrees.to_radians();
        let (sin, cos) = (rad.sin(), rad.cos());
        let dx = p.x - center.x;
        let dy = p.y - center.y;
        Point::new(
            center.x + dx * cos - dy * sin,
            center.y + dx * sin + dy * cos,
        )
    }
}

/// Image placement inside its frame (frame-local mm): drawn size and offset of the full bitmap.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct ImagePlacement {
    pub x: f64,
    pub y: f64,
    pub width: f64,
    pub height: f64,
}

pub fn image_placement(
    frame: &Placement,
    crop: &ImageCrop,
    pixel_width: i32,
    pixel_height: i32,
) -> ImagePlacement {
    let pw = pixel_width.max(1) as f64;
    let ph = pixel_height.max(1) as f64;
    let base = match crop.fit {
        ImageFit::Cover => (frame.width / pw).max(frame.height / ph),
        ImageFit::Contain => (frame.width / pw).min(frame.height / ph),
    };
    let scale = base * crop.zoom.max(0.1);
    let w = pw * scale;
    let h = ph * scale;
    let fx = crop.focus_x.clamp(0.0, 1.0);
    let fy = crop.focus_y.clamp(0.0, 1.0);
    ImagePlacement {
        x: (frame.width - w) * fx,
        y: (frame.height - h) * fy,
        width: w,
        height: h,
    }
}

/// Effective print resolution of an image as placed (pixels per inch of printed size).
pub fn effective_dpi(
    frame: &Placement,
    crop: &ImageCrop,
    pixel_width: i32,
    pixel_height: i32,
) -> i32 {
    let placement = image_placement(frame, crop, pixel_width, pixel_height);
    if placement.width <= 0.0 {
        0
    } else {
        java_round(pixel_width as f64 / (placement.width / Units::MM_PER_INCH)) as i32
    }
}

// ── CutGeometry ─────────────────────────────────────────────────────────────

/// Cubic Bézier control-point factor for a quarter-circle arc: `4 * (sqrt(2) - 1) / 3`.
const KAPPA: f64 = 0.5522847498307936;

fn r3(v: f64) -> f64 {
    java_round(v * 1000.0) / 1000.0
}

fn pt(x: f64, y: f64) -> Point {
    Point::new(r3(x), r3(y))
}

fn line(to: Point) -> PathSegment {
    PathSegment::LineTo { to }
}

fn cubic(c1: Point, c2: Point, to: Point) -> PathSegment {
    PathSegment::CubicTo { c1, c2, to }
}

/// Resolves `format.cut` to its closed vector path in mm (trim-box coordinates).
pub fn resolve_path(format: &DesignFormat) -> Option<VectorPath> {
    format
        .cut
        .as_ref()
        .map(|spec| shape_path(&spec.shape, format.trim_box()))
}

/// Outer backing liner rectangle for `CutKind::KissCut`, `None` for through-cut / non-cut products.
pub fn backing_rect(format: &DesignFormat) -> Option<Rect> {
    match &format.cut {
        Some(CutSpec {
            kind: CutKind::KissCut,
            backing_padding_mm,
            ..
        }) => {
            let p = backing_padding_mm.max(0.0);
            Some(Rect::new(
                -p,
                -p,
                format.trim_width_mm + 2.0 * p,
                format.trim_height_mm + 2.0 * p,
            ))
        }
        _ => None,
    }
}

/// Analytical closed vector path for a [`CutShape`] fitting inside `bx` (mm).
pub fn shape_path(shape: &CutShape, bx: Rect) -> VectorPath {
    let one = |c| VectorPath::new(vec![c]);
    match shape {
        CutShape::Rectangle { corner_radius_mm } => one(rounded_rect(bx, *corner_radius_mm)),
        CutShape::Ellipse {} => one(ellipse(bx)),
        CutShape::Pill {} => one(rounded_rect(bx, bx.width.min(bx.height) / 2.0)),
        CutShape::Polygon {
            sides,
            corner_radius_mm,
        } => one(regular_polygon(bx, (*sides).max(3), *corner_radius_mm)),
        CutShape::Star {
            points,
            inner_ratio,
        } => one(star(bx, (*points).max(3), *inner_ratio)),
        CutShape::Heart {} => one(heart(bx)),
        CutShape::Arch {} => one(arch(bx)),
        CutShape::ScallopedBadge { scallops } => one(scalloped_badge(bx, (*scallops).max(4))),
        CutShape::AutoContour { cached_path, .. } => cached_path.clone(),
    }
}

pub fn rounded_rect(bx: Rect, corner_radius_mm: f64) -> VectorContour {
    let (x, y, w, h) = (bx.x, bx.y, bx.width, bx.height);
    let r = corner_radius_mm.min(w.min(h) / 2.0).max(0.0);
    if r <= 1e-4 {
        VectorContour {
            start: pt(x, y),
            segments: vec![
                line(pt(x + w, y)),
                line(pt(x + w, y + h)),
                line(pt(x, y + h)),
                line(pt(x, y)),
            ],
        }
    } else {
        let k = r * KAPPA;
        let mut segs = vec![
            line(pt(x + w - r, y)),
            cubic(pt(x + w - r + k, y), pt(x + w, y + r - k), pt(x + w, y + r)),
        ];
        if h > 2.0 * r + 1e-4 {
            segs.push(line(pt(x + w, y + h - r)));
        }
        segs.push(cubic(
            pt(x + w, y + h - r + k),
            pt(x + w - r + k, y + h),
            pt(x + w - r, y + h),
        ));
        if w > 2.0 * r + 1e-4 {
            segs.push(line(pt(x + r, y + h)));
        }
        segs.push(cubic(
            pt(x + r - k, y + h),
            pt(x, y + h - r + k),
            pt(x, y + h - r),
        ));
        if h > 2.0 * r + 1e-4 {
            segs.push(line(pt(x, y + r)));
        }
        segs.push(cubic(pt(x, y + r - k), pt(x + r - k, y), pt(x + r, y)));
        VectorContour {
            start: pt(x + r, y),
            segments: segs,
        }
    }
}

pub fn ellipse(bx: Rect) -> VectorContour {
    let (cx, cy) = (bx.center_x(), bx.center_y());
    let (rx, ry) = (bx.width / 2.0, bx.height / 2.0);
    let (kx, ky) = (rx * KAPPA, ry * KAPPA);
    VectorContour {
        start: pt(cx, cy - ry),
        segments: vec![
            cubic(pt(cx + kx, cy - ry), pt(cx + rx, cy - ky), pt(cx + rx, cy)),
            cubic(pt(cx + rx, cy + ky), pt(cx + kx, cy + ry), pt(cx, cy + ry)),
            cubic(pt(cx - kx, cy + ry), pt(cx - rx, cy + ky), pt(cx - rx, cy)),
            cubic(pt(cx - rx, cy - ky), pt(cx - kx, cy - ry), pt(cx, cy - ry)),
        ],
    }
}

pub fn regular_polygon(bx: Rect, sides: i32, corner_radius_mm: f64) -> VectorContour {
    let n = sides.max(3);
    let pi = std::f64::consts::PI;
    let angle0 = if n % 2 == 0 {
        -pi / 2.0 + pi / n as f64
    } else {
        -pi / 2.0
    };
    let raw: Vec<Point> = (0..n)
        .map(|i| {
            let a = angle0 + 2.0 * pi * i as f64 / n as f64;
            Point::new(a.cos(), a.sin())
        })
        .collect();
    let verts = fit_points_to_box(&raw, bx);
    if corner_radius_mm <= 1e-4 {
        polygon_contour(&verts)
    } else {
        rounded_polygon_contour(&verts, corner_radius_mm)
    }
}

pub fn star(bx: Rect, points: i32, inner_ratio: f64) -> VectorContour {
    let n = points.max(3);
    let ratio = inner_ratio.clamp(0.15, 0.95);
    let pi = std::f64::consts::PI;
    let raw: Vec<Point> = (0..2 * n)
        .map(|i| {
            let a = -pi / 2.0 + pi * i as f64 / n as f64;
            let r = if i % 2 == 0 { 1.0 } else { ratio };
            Point::new(a.cos() * r, a.sin() * r)
        })
        .collect();
    polygon_contour(&fit_points_to_box(&raw, bx))
}

pub fn heart(bx: Rect) -> VectorContour {
    let m = |nx: f64, ny: f64| pt(bx.x + nx * bx.width, bx.y + ny * bx.height);
    VectorContour {
        start: m(0.50, 0.22),
        segments: vec![
            cubic(m(0.62, 0.00), m(0.98, 0.02), m(1.00, 0.32)),
            cubic(m(1.00, 0.58), m(0.76, 0.78), m(0.50, 1.00)),
            cubic(m(0.24, 0.78), m(0.00, 0.58), m(0.00, 0.32)),
            cubic(m(0.02, 0.02), m(0.38, 0.00), m(0.50, 0.22)),
        ],
    }
}

pub fn arch(bx: Rect) -> VectorContour {
    let (x, y, w, h) = (bx.x, bx.y, bx.width, bx.height);
    let rx = w / 2.0;
    let ry = rx.min(h);
    let (kx, ky) = (rx * KAPPA, ry * KAPPA);
    let mut segs = vec![cubic(
        pt(x + rx + kx, y),
        pt(x + w, y + ry - ky),
        pt(x + w, y + ry),
    )];
    if h > ry + 1e-4 {
        segs.push(line(pt(x + w, y + h)));
    }
    segs.push(line(pt(x, y + h)));
    if h > ry + 1e-4 {
        segs.push(line(pt(x, y + ry)));
    }
    segs.push(cubic(pt(x, y + ry - ky), pt(x + rx - kx, y), pt(x + rx, y)));
    VectorContour {
        start: pt(x + rx, y),
        segments: segs,
    }
}

pub fn scalloped_badge(bx: Rect, scallops: i32) -> VectorContour {
    let n = scallops.max(4);
    let (cx, cy) = (bx.center_x(), bx.center_y());
    let (rx, ry) = (bx.width / 2.0, bx.height / 2.0);
    let depth = 0.085;
    let r_in = 1.0 - depth;
    let r_peak = 1.0 + depth * 0.35;
    let pi = std::f64::consts::PI;
    let step = 2.0 * pi / n as f64;
    let on_oval =
        |angle: f64, scale: f64| pt(cx + angle.cos() * rx * scale, cy + angle.sin() * ry * scale);
    let start = on_oval(-pi / 2.0, r_in);
    let segments = (0..n)
        .map(|i| {
            let a0 = -pi / 2.0 + i as f64 * step;
            let a1 = a0 + step;
            cubic(
                on_oval(a0 + step * 0.28, r_peak),
                on_oval(a0 + step * 0.72, r_peak),
                on_oval(a1, r_in),
            )
        })
        .collect();
    VectorContour { start, segments }
}

fn min_of(it: impl Iterator<Item = f64>) -> f64 {
    it.fold(f64::INFINITY, f64::min)
}

fn max_of(it: impl Iterator<Item = f64>) -> f64 {
    it.fold(f64::NEG_INFINITY, f64::max)
}

fn fit_points_to_box(raw: &[Point], bx: Rect) -> Vec<Point> {
    let min_x = min_of(raw.iter().map(|p| p.x));
    let max_x = max_of(raw.iter().map(|p| p.x));
    let min_y = min_of(raw.iter().map(|p| p.y));
    let max_y = max_of(raw.iter().map(|p| p.y));
    let span_x = (max_x - min_x).max(1e-6);
    let span_y = (max_y - min_y).max(1e-6);
    raw.iter()
        .map(|p| {
            pt(
                bx.x + (p.x - min_x) / span_x * bx.width,
                bx.y + (p.y - min_y) / span_y * bx.height,
            )
        })
        .collect()
}

fn polygon_contour(verts: &[Point]) -> VectorContour {
    if verts.is_empty() {
        VectorContour {
            start: Point::new(0.0, 0.0),
            segments: Vec::new(),
        }
    } else {
        let segments = verts[1..]
            .iter()
            .chain(std::iter::once(&verts[0]))
            .map(|p| line(*p))
            .collect();
        VectorContour {
            start: verts[0],
            segments,
        }
    }
}

fn rounded_polygon_contour(verts: &[Point], radius_mm: f64) -> VectorContour {
    let n = verts.len();
    if n < 3 {
        return polygon_contour(verts);
    }
    let corners: Vec<(Point, Point, Point, Point)> = (0..n)
        .map(|i| {
            let prev = verts[(i + n - 1) % n];
            let curr = verts[i];
            let next = verts[(i + 1) % n];
            let v1 = prev - curr;
            let v2 = next - curr;
            let l1 = v1.x.hypot(v1.y);
            let l2 = v2.x.hypot(v2.y);
            let max_d = l1.min(l2) * 0.45;
            let d = radius_mm.min(max_d);
            let p_in = if l1 > 1e-6 {
                pt(curr.x + v1.x / l1 * d, curr.y + v1.y / l1 * d)
            } else {
                curr
            };
            let p_out = if l2 > 1e-6 {
                pt(curr.x + v2.x / l2 * d, curr.y + v2.y / l2 * d)
            } else {
                curr
            };
            let c1 = pt(
                p_in.x + (curr.x - p_in.x) * (2.0 / 3.0),
                p_in.y + (curr.y - p_in.y) * (2.0 / 3.0),
            );
            let c2 = pt(
                p_out.x + (curr.x - p_out.x) * (2.0 / 3.0),
                p_out.y + (curr.y - p_out.y) * (2.0 / 3.0),
            );
            (p_in, c1, c2, p_out)
        })
        .collect();
    let start = corners[0].0;
    let mut segs = Vec::new();
    for i in 0..n {
        let (_, c1, c2, p_out) = corners[i];
        let next_in = corners[(i + 1) % n].0;
        segs.push(cubic(c1, c2, p_out));
        if (next_in.x - p_out.x).hypot(next_in.y - p_out.y) > 1e-4 {
            segs.push(line(next_in));
        }
    }
    VectorContour {
        start,
        segments: segs,
    }
}

// ── Sampling & geometric queries ────────────────────────────────────────────

/// Flattens a contour into a closed sequence of vertices (without duplicating the closing point).
pub fn sample_contour(contour: &VectorContour, samples_per_cubic: usize) -> Vec<Point> {
    if contour.is_empty() {
        return Vec::new();
    }
    let n = samples_per_cubic.max(2);
    let mut out = vec![contour.start];
    let mut cur = contour.start;
    for s in &contour.segments {
        match *s {
            PathSegment::LineTo { to } => {
                out.push(to);
                cur = to;
            }
            PathSegment::CubicTo { c1, c2, to } => {
                for i in 1..=n {
                    let t = i as f64 / n as f64;
                    let mt = 1.0 - t;
                    let x = mt * mt * mt * cur.x
                        + 3.0 * mt * mt * t * c1.x
                        + 3.0 * mt * t * t * c2.x
                        + t * t * t * to.x;
                    let y = mt * mt * mt * cur.y
                        + 3.0 * mt * mt * t * c1.y
                        + 3.0 * mt * t * t * c2.y
                        + t * t * t * to.y;
                    out.push(Point::new(x, y));
                }
                cur = to;
            }
        }
    }
    if out.len() > 1 && dist(out[0], out[out.len() - 1]) < 1e-4 {
        out.pop();
    }
    out
}

pub fn bounds(path: &VectorPath) -> Option<Rect> {
    let pts: Vec<Point> = path
        .contours
        .iter()
        .flat_map(|c| sample_contour(c, 8))
        .collect();
    if pts.is_empty() {
        return None;
    }
    let min_x = min_of(pts.iter().map(|p| p.x));
    let max_x = max_of(pts.iter().map(|p| p.x));
    let min_y = min_of(pts.iter().map(|p| p.y));
    let max_y = max_of(pts.iter().map(|p| p.y));
    Some(Rect::new(min_x, min_y, max_x - min_x, max_y - min_y))
}

/// Shoelace signed area in mm² (positive for CW in screen Y-down coordinates).
pub fn signed_area(pts: &[Point]) -> f64 {
    if pts.len() < 3 {
        0.0
    } else {
        signed_area2(pts) * 0.5
    }
}

pub fn area(contour: &VectorContour) -> f64 {
    signed_area(&sample_contour(contour, 12)).abs()
}

/// Ray-casting point-in-polygon test.
pub fn point_in_polygon(pts: &[Point], p: Point) -> bool {
    let n = pts.len();
    if n < 3 {
        return false;
    }
    let mut inside = false;
    let mut j = n - 1;
    for i in 0..n {
        let pi = pts[i];
        let pj = pts[j];
        let intersects = ((pi.y > p.y) != (pj.y > p.y))
            && (p.x < (pj.x - pi.x) * (p.y - pi.y) / (pj.y - pi.y) + pi.x);
        if intersects {
            inside = !inside;
        }
        j = i;
    }
    inside
}

/// Even-odd point-in-path test (handles outer islands and inner holes).
pub fn contains_point(path: &VectorPath, p: Point) -> bool {
    path.contours
        .iter()
        .filter(|c| point_in_polygon(&sample_contour(c, 12), p))
        .count()
        % 2
        == 1
}

/// Minimum Euclidean distance from `p` to any edge of `pts`.
pub fn distance_to_polygon(pts: &[Point], p: Point) -> f64 {
    let n = pts.len();
    if n == 0 {
        f64::INFINITY
    } else if n == 1 {
        dist(pts[0], p)
    } else {
        (0..n)
            .map(|i| dist_to_segment(p, pts[i], pts[(i + 1) % n]))
            .fold(f64::INFINITY, |best, d| if d < best { d } else { best })
    }
}

/// Counts top-level outer loops (loops nested inside an even number of other loops).
pub fn outer_loop_count(path: &VectorPath) -> usize {
    let sampled: Vec<Vec<Point>> = path
        .contours
        .iter()
        .filter(|c| c.non_empty())
        .map(|c| sample_contour(c, 8))
        .filter(|s| s.len() >= 3)
        .collect();
    if sampled.len() <= 1 {
        return sampled.len();
    }
    (0..sampled.len())
        .filter(|&i| {
            let probe = sampled[i][0];
            let depth = (0..sampled.len())
                .filter(|&j| j != i && point_in_polygon(&sampled[j], probe))
                .count();
            depth % 2 == 0
        })
        .count()
}

/// Minimum corner angle (degrees, 0..180) found at the segment joins of a contour: smooth curves report ~180°,
/// acute spikes their true angle.
pub fn min_corner_angle_deg(contour: &VectorContour) -> f64 {
    let segs = &contour.segments;
    if segs.len() < 2 {
        return 180.0;
    }
    let mut start_pts = Vec::with_capacity(segs.len());
    let mut cur = contour.start;
    for s in segs {
        start_pts.push(cur);
        cur = s.end();
    }
    let n = segs.len();
    let mut min_angle = 180.0;
    for i in 0..n {
        let prev = (i + n - 1) % n;
        let in_tan = end_tangent(start_pts[prev], &segs[prev]);
        let out_tan = start_tangent(start_pts[i], &segs[i]);
        if let (Some((ix, iy)), Some((ox, oy))) = (in_tan, out_tan) {
            let dot = ((-ix) * ox + (-iy) * oy).clamp(-1.0, 1.0);
            let angle = dot.acos().to_degrees();
            if angle < min_angle {
                min_angle = angle;
            }
        }
    }
    min_angle
}

/// Whether a rotated frame stays strictly inside `path` with at least `safe_margin_mm` clearance.
pub fn is_frame_inside_safe(
    path: &VectorPath,
    frame: &Placement,
    safe_margin_mm: f64,
    epsilon: f64,
) -> bool {
    let polys: Vec<Vec<Point>> = path
        .contours
        .iter()
        .filter(|c| c.non_empty())
        .map(|c| sample_contour(c, 10))
        .filter(|s| s.len() >= 3)
        .collect();
    if polys.is_empty() {
        return true;
    }
    let corners = frame.corners();
    let mut probes = corners.clone();
    for i in 0..4 {
        let a = corners[i];
        let b = corners[(i + 1) % 4];
        probes.push(Point::new((a.x + b.x) * 0.5, (a.y + b.y) * 0.5));
    }
    probes.push(frame.center());
    let required = (safe_margin_mm - epsilon).max(0.0);
    probes.iter().all(|&p| {
        let inside = polys
            .iter()
            .filter(|poly| point_in_polygon(poly, p))
            .count()
            % 2
            == 1;
        inside
            && polys
                .iter()
                .map(|poly| distance_to_polygon(poly, p))
                .fold(f64::INFINITY, f64::min)
                >= required
    })
}

/// Inwardly offsets every contour in `path` by `inset_mm` (white / special-ink underprint choke); contours that
/// collapse are dropped.
pub fn inset_path(path: &VectorPath, inset_mm: f64) -> VectorPath {
    if inset_mm <= 1e-4 {
        path.clone()
    } else {
        VectorPath::new(
            path.contours
                .iter()
                .filter_map(|c| inset_contour(c, inset_mm))
                .collect(),
        )
    }
}

/// Offsets a single closed contour inward by `inset_mm` using miter-clamped edge normals.
pub fn inset_contour(contour: &VectorContour, inset_mm: f64) -> Option<VectorContour> {
    if inset_mm <= 1e-4 {
        return Some(contour.clone());
    }
    let raw = sample_contour(contour, 16);
    let mut verts: Vec<Point> = Vec::new();
    for p in raw {
        if verts.last().is_some_and(|prev| dist(*prev, p) < 1e-4) {
            continue;
        }
        verts.push(p);
    }
    if verts.len() >= 2 && dist(verts[0], verts[verts.len() - 1]) < 1e-4 {
        verts.pop();
    }
    let cleaned = verts;
    let n = cleaned.len();
    if n < 3 {
        return None;
    }
    let area2 = signed_area2(&cleaned);
    if area2.abs() < 1e-4 {
        return None;
    }
    let sign = if area2 > 0.0 { 1.0 } else { -1.0 };
    let edge_normals: Vec<(f64, f64)> = (0..n)
        .map(|i| {
            let a = cleaned[i];
            let b = cleaned[(i + 1) % n];
            let (dx, dy) = (b.x - a.x, b.y - a.y);
            let l = dx.hypot(dy);
            if l <= 1e-6 {
                (0.0, 0.0)
            } else {
                (sign * (-dy / l), sign * (dx / l))
            }
        })
        .collect();
    let max_miter = inset_mm * 2.5;
    let shifted: Vec<Point> = (0..n)
        .map(|i| {
            let (n1x, n1y) = edge_normals[(i + n - 1) % n];
            let (n2x, n2y) = edge_normals[i];
            let (bx, by) = (n1x + n2x, n1y + n2y);
            let b_len = bx.hypot(by);
            let (ox, oy) = if b_len <= 1e-6 {
                (n2x * inset_mm, n2y * inset_mm)
            } else {
                let (ux, uy) = (bx / b_len, by / b_len);
                let cos = (n1x * ux + n1y * uy).max(0.25);
                let d = max_miter.min(inset_mm / cos);
                (ux * d, uy * d)
            };
            pt(cleaned[i].x + ox, cleaned[i].y + oy)
        })
        .collect();
    let new_area2 = signed_area2(&shifted);
    let reversed_edges = (0..n)
        .filter(|&i| {
            let next = (i + 1) % n;
            let odx = cleaned[next].x - cleaned[i].x;
            let ody = cleaned[next].y - cleaned[i].y;
            let sdx = shifted[next].x - shifted[i].x;
            let sdy = shifted[next].y - shifted[i].y;
            odx * sdx + ody * sdy <= 0.0
        })
        .count();
    if new_area2 * area2 <= 0.0
        || new_area2.abs() >= area2.abs()
        || new_area2.abs() < 1e-2
        || reversed_edges > n / 2
    {
        None
    } else {
        Some(polygon_contour(&shifted))
    }
}

fn signed_area2(verts: &[Point]) -> f64 {
    let n = verts.len();
    let mut s = 0.0;
    for i in 0..n {
        let a = verts[i];
        let b = verts[(i + 1) % n];
        s += a.x * b.y - b.x * a.y;
    }
    s
}

fn start_tangent(start: Point, seg: &PathSegment) -> Option<(f64, f64)> {
    let target = match *seg {
        PathSegment::LineTo { to } => to,
        PathSegment::CubicTo { c1, c2, to } => {
            if dist(start, c1) > 1e-5 {
                c1
            } else if dist(start, c2) > 1e-5 {
                c2
            } else {
                to
            }
        }
    };
    unit_vec(target.x - start.x, target.y - start.y)
}

fn end_tangent(start: Point, seg: &PathSegment) -> Option<(f64, f64)> {
    let (from, to) = match *seg {
        PathSegment::LineTo { to } => (start, to),
        PathSegment::CubicTo { c1, c2, to } => {
            if dist(c2, to) > 1e-5 {
                (c2, to)
            } else if dist(c1, to) > 1e-5 {
                (c1, to)
            } else {
                (start, to)
            }
        }
    };
    unit_vec(to.x - from.x, to.y - from.y)
}

fn unit_vec(dx: f64, dy: f64) -> Option<(f64, f64)> {
    let len = dx.hypot(dy);
    if len <= 1e-6 {
        None
    } else {
        Some((dx / len, dy / len))
    }
}

fn dist(a: Point, b: Point) -> f64 {
    (a.x - b.x).hypot(a.y - b.y)
}

fn dist_to_segment(p: Point, a: Point, b: Point) -> f64 {
    let (dx, dy) = (b.x - a.x, b.y - a.y);
    let l2 = dx * dx + dy * dy;
    if l2 <= 1e-12 {
        dist(p, a)
    } else {
        let t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / l2).clamp(0.0, 1.0);
        let px = a.x + t * dx;
        let py = a.y + t * dy;
        (p.x - px).hypot(p.y - py)
    }
}
