package mpbuilder.design

/** Pure geometry for die-cut and kiss-cut contours (all coordinates in mm, trim-box origin).
  *
  * Shared by the SVG renderer (`DesignSvg`), live preflight (`DesignPreflight`), canvas guides,
  * and the future server-side PDF spot-color `CutContour` exporter.
  */
object CutGeometry:

  /** Cubic Bézier control-point factor for a quarter-circle arc: `4 * (sqrt(2) - 1) / 3`. */
  private val Kappa: Double = 0.5522847498307936

  private def r3(v: Double): Double           = math.round(v * 1000.0) / 1000.0
  private def pt(x: Double, y: Double): Point = Point(r3(x), r3(y))

  /** Resolves `format.cut` to its closed vector path in mm (trim-box coordinates). */
  def resolvePath(format: DesignFormat): Option[VectorPath] =
    format.cut.map(spec => shapePath(spec.shape, format.trimBox))

  /** Outer backing liner rectangle for `CutKind.KissCut`, or `None` for through-cut / non-cut products. */
  def backingRect(format: DesignFormat): Option[Rect] =
    format.cut.collect { case CutSpec(CutKind.KissCut, _, _, pad) =>
      val p = math.max(0.0, pad)
      Rect(-p, -p, format.trimWidthMm + 2 * p, format.trimHeightMm + 2 * p)
    }

  /** Analytical closed vector path for a [[CutShape]] fitting inside `box` (mm). */
  def shapePath(shape: CutShape, box: Rect): VectorPath = shape match
    case CutShape.Rectangle(r)          => VectorPath(Vector(roundedRect(box, r)))
    case CutShape.Ellipse               => VectorPath(Vector(ellipse(box)))
    case CutShape.Pill                  => VectorPath(Vector(roundedRect(box, math.min(box.width, box.height) / 2.0)))
    case CutShape.Polygon(sides, r)     => VectorPath(Vector(regularPolygon(box, math.max(3, sides), r)))
    case CutShape.Star(points, inner)   => VectorPath(Vector(star(box, math.max(3, points), inner)))
    case CutShape.Heart                 => VectorPath(Vector(heart(box)))
    case CutShape.Arch                  => VectorPath(Vector(arch(box)))
    case CutShape.ScallopedBadge(count) => VectorPath(Vector(scallopedBadge(box, math.max(4, count))))
    case ac: CutShape.AutoContour       => ac.cachedPath

  // ── Parametric contour builders ──────────────────────────────────────────

  def roundedRect(box: Rect, cornerRadiusMm: Double): VectorContour =
    val x = box.x
    val y = box.y
    val w = box.width
    val h = box.height
    val r = math.max(0.0, math.min(cornerRadiusMm, math.min(w, h) / 2.0))
    if r <= 1e-4 then
      VectorContour(
        pt(x, y),
        Vector(
          PathSegment.LineTo(pt(x + w, y)),
          PathSegment.LineTo(pt(x + w, y + h)),
          PathSegment.LineTo(pt(x, y + h)),
          PathSegment.LineTo(pt(x, y))
        )
      )
    else
      val k    = r * Kappa
      val segs = Vector.newBuilder[PathSegment]
      // Start at top edge after TL corner, go clockwise.
      segs += PathSegment.LineTo(pt(x + w - r, y))
      segs += PathSegment.CubicTo(pt(x + w - r + k, y), pt(x + w, y + r - k), pt(x + w, y + r))
      if h > 2 * r + 1e-4 then segs += PathSegment.LineTo(pt(x + w, y + h - r))
      segs += PathSegment.CubicTo(pt(x + w, y + h - r + k), pt(x + w - r + k, y + h), pt(x + w - r, y + h))
      if w > 2 * r + 1e-4 then segs += PathSegment.LineTo(pt(x + r, y + h))
      segs += PathSegment.CubicTo(pt(x + r - k, y + h), pt(x, y + h - r + k), pt(x, y + h - r))
      if h > 2 * r + 1e-4 then segs += PathSegment.LineTo(pt(x, y + r))
      segs += PathSegment.CubicTo(pt(x, y + r - k), pt(x + r - k, y), pt(x + r, y))
      VectorContour(pt(x + r, y), segs.result())

  def ellipse(box: Rect): VectorContour =
    val cx = box.centerX
    val cy = box.centerY
    val rx = box.width / 2.0
    val ry = box.height / 2.0
    val kx = rx * Kappa
    val ky = ry * Kappa
    VectorContour(
      pt(cx, cy - ry),
      Vector(
        PathSegment.CubicTo(pt(cx + kx, cy - ry), pt(cx + rx, cy - ky), pt(cx + rx, cy)),
        PathSegment.CubicTo(pt(cx + rx, cy + ky), pt(cx + kx, cy + ry), pt(cx, cy + ry)),
        PathSegment.CubicTo(pt(cx - kx, cy + ry), pt(cx - rx, cy + ky), pt(cx - rx, cy)),
        PathSegment.CubicTo(pt(cx - rx, cy - ky), pt(cx - kx, cy - ry), pt(cx, cy - ry))
      )
    )

  def regularPolygon(box: Rect, sides: Int, cornerRadiusMm: Double): VectorContour =
    val n = math.max(3, sides)
    // Start at top (-pi/2) for odd polygons, flat top (-pi/2 + pi/n) for even polygons (e.g. hexagon/octagon).
    val angle0 = if n % 2 == 0 then -math.Pi / 2.0 + math.Pi / n else -math.Pi / 2.0
    val raw    = (0 until n).toVector.map { i =>
      val a = angle0 + 2.0 * math.Pi * i / n
      Point(math.cos(a), math.sin(a))
    }
    val verts = fitPointsToBox(raw, box)
    if cornerRadiusMm <= 1e-4 then polygonContour(verts)
    else roundedPolygonContour(verts, cornerRadiusMm)

  def star(box: Rect, points: Int, innerRatio: Double): VectorContour =
    val n     = math.max(3, points)
    val ratio = math.max(0.15, math.min(0.95, innerRatio))
    val raw   = (0 until 2 * n).toVector.map { i =>
      val a = -math.Pi / 2.0 + math.Pi * i / n
      val r = if i % 2 == 0 then 1.0 else ratio
      Point(math.cos(a) * r, math.sin(a) * r)
    }
    polygonContour(fitPointsToBox(raw, box))

  def heart(box: Rect): VectorContour =
    // Symmetric 4-cubic heart normalized to [0..1] x [0..1], then mapped into box.
    def m(nx: Double, ny: Double): Point = pt(box.x + nx * box.width, box.y + ny * box.height)
    VectorContour(
      m(0.50, 0.22),
      Vector(
        PathSegment.CubicTo(m(0.62, 0.00), m(0.98, 0.02), m(1.00, 0.32)),
        PathSegment.CubicTo(m(1.00, 0.58), m(0.76, 0.78), m(0.50, 1.00)),
        PathSegment.CubicTo(m(0.24, 0.78), m(0.00, 0.58), m(0.00, 0.32)),
        PathSegment.CubicTo(m(0.02, 0.02), m(0.38, 0.00), m(0.50, 0.22))
      )
    )

  def arch(box: Rect): VectorContour =
    val x    = box.x
    val y    = box.y
    val w    = box.width
    val h    = box.height
    val rx   = w / 2.0
    val ry   = math.min(rx, h)
    val kx   = rx * Kappa
    val ky   = ry * Kappa
    val segs = Vector.newBuilder[PathSegment]
    segs += PathSegment.CubicTo(pt(x + rx + kx, y), pt(x + w, y + ry - ky), pt(x + w, y + ry))
    if h > ry + 1e-4 then segs += PathSegment.LineTo(pt(x + w, y + h))
    segs += PathSegment.LineTo(pt(x, y + h))
    if h > ry + 1e-4 then segs += PathSegment.LineTo(pt(x, y + ry))
    segs += PathSegment.CubicTo(pt(x, y + ry - ky), pt(x + rx - kx, y), pt(x + rx, y))
    VectorContour(pt(x + rx, y), segs.result())

  def scallopedBadge(box: Rect, scallops: Int): VectorContour =
    val n                                           = math.max(4, scallops)
    val cx                                          = box.centerX
    val cy                                          = box.centerY
    val rx                                          = box.width / 2.0
    val ry                                          = box.height / 2.0
    val depth                                       = 0.085
    val rIn                                         = 1.0 - depth
    val rPeak                                       = 1.0 + depth * 0.35
    val step                                        = 2.0 * math.Pi / n
    def onOval(angle: Double, scale: Double): Point =
      pt(cx + math.cos(angle) * rx * scale, cy + math.sin(angle) * ry * scale)
    val start = onOval(-math.Pi / 2.0, rIn)
    val segs  = (0 until n).toVector.map { i =>
      val a0 = -math.Pi / 2.0 + i * step
      val a1 = a0 + step
      val c1 = onOval(a0 + step * 0.28, rPeak)
      val c2 = onOval(a0 + step * 0.72, rPeak)
      val to = onOval(a1, rIn)
      PathSegment.CubicTo(c1, c2, to)
    }
    VectorContour(start, segs)

  private def fitPointsToBox(raw: Vector[Point], box: Rect): Vector[Point] =
    val minX  = raw.map(_.x).min
    val maxX  = raw.map(_.x).max
    val minY  = raw.map(_.y).min
    val maxY  = raw.map(_.y).max
    val spanX = math.max(1e-6, maxX - minX)
    val spanY = math.max(1e-6, maxY - minY)
    raw.map(p => pt(box.x + (p.x - minX) / spanX * box.width, box.y + (p.y - minY) / spanY * box.height))

  private def polygonContour(verts: Vector[Point]): VectorContour =
    if verts.isEmpty then VectorContour(Point(0, 0), Vector.empty)
    else
      val segs = (verts.drop(1) :+ verts.head).map(PathSegment.LineTo(_))
      VectorContour(verts.head, segs)

  private def roundedPolygonContour(verts: Vector[Point], radiusMm: Double): VectorContour =
    val n = verts.size
    if n < 3 then polygonContour(verts)
    else
      // For each corner, compute entry & exit points inset along adjacent edges, joined by a cubic Bézier.
      val corners = (0 until n).toVector.map { i =>
        val prev = verts((i + n - 1) % n)
        val curr = verts(i)
        val next = verts((i + 1) % n)
        val v1   = prev - curr
        val v2   = next - curr
        val l1   = math.hypot(v1.x, v1.y)
        val l2   = math.hypot(v2.x, v2.y)
        val maxD = math.min(l1, l2) * 0.45
        val d    = math.min(radiusMm, maxD)
        val pIn  = if l1 > 1e-6 then pt(curr.x + v1.x / l1 * d, curr.y + v1.y / l1 * d) else curr
        val pOut = if l2 > 1e-6 then pt(curr.x + v2.x / l2 * d, curr.y + v2.y / l2 * d) else curr
        // Elevate quadratic (pIn, curr, pOut) to cubic: c1 = pIn + 2/3 (curr - pIn), c2 = pOut + 2/3 (curr - pOut)
        val c1 = pt(pIn.x + (curr.x - pIn.x) * (2.0 / 3.0), pIn.y + (curr.y - pIn.y) * (2.0 / 3.0))
        val c2 = pt(pOut.x + (curr.x - pOut.x) * (2.0 / 3.0), pOut.y + (curr.y - pOut.y) * (2.0 / 3.0))
        (pIn, c1, c2, pOut)
      }
      val start = corners.head._1
      val segs  = Vector.newBuilder[PathSegment]
      corners.indices.foreach { i =>
        val (_, c1, c2, pOut) = corners(i)
        val (nextIn, _, _, _) = corners((i + 1) % n)
        segs += PathSegment.CubicTo(c1, c2, pOut)
        if math.hypot(nextIn.x - pOut.x, nextIn.y - pOut.y) > 1e-4 then segs += PathSegment.LineTo(nextIn)
      }
      VectorContour(start, segs.result())

  // ── SVG serialization ────────────────────────────────────────────────────

  /** Serializes a [[VectorPath]] into an SVG `d` path string scaled by `scale` (default `DesignSvg.U`). */
  def toSvgPathD(path: VectorPath, scale: Double = DesignSvg.U): String =
    val sb                   = new StringBuilder
    def f(v: Double): String = DesignSvg.num(v * scale)
    path.contours.foreach { c =>
      if c.nonEmpty then
        if sb.nonEmpty then sb.append(' ')
        sb.append('M').append(f(c.start.x)).append(' ').append(f(c.start.y))
        c.segments.foreach {
          case PathSegment.LineTo(to) =>
            sb.append(" L").append(f(to.x)).append(' ').append(f(to.y))
          case PathSegment.CubicTo(c1, c2, to) =>
            sb.append(" C")
              .append(f(c1.x))
              .append(' ')
              .append(f(c1.y))
              .append(' ')
              .append(f(c2.x))
              .append(' ')
              .append(f(c2.y))
              .append(' ')
              .append(f(to.x))
              .append(' ')
              .append(f(to.y))
        }
        sb.append('Z')
    }
    sb.toString

  // ── Sampling & geometric queries ─────────────────────────────────────────

  /** Flattens a contour into a closed sequence of vertices (without duplicating the closing point). */
  def sampleContour(contour: VectorContour, samplesPerCubic: Int = 12): Vector[Point] =
    if contour.isEmpty then Vector.empty
    else
      val n   = math.max(2, samplesPerCubic)
      val out = Vector.newBuilder[Point]
      var cur = contour.start
      out += cur
      contour.segments.foreach {
        case PathSegment.LineTo(to) =>
          out += to
          cur = to
        case PathSegment.CubicTo(c1, c2, to) =>
          var i = 1
          while i <= n do
            val t  = i.toDouble / n
            val mt = 1.0 - t
            val x  = mt * mt * mt * cur.x + 3 * mt * mt * t * c1.x + 3 * mt * t * t * c2.x + t * t * t * to.x
            val y  = mt * mt * mt * cur.y + 3 * mt * mt * t * c1.y + 3 * mt * t * t * c2.y + t * t * t * to.y
            out += Point(x, y)
            i += 1
          cur = to
      }
      val pts = out.result()
      if pts.size > 1 && dist(pts.head, pts.last) < 1e-4 then pts.dropRight(1) else pts

  def bounds(path: VectorPath): Option[Rect] =
    val pts = path.contours.flatMap(sampleContour(_, 8))
    if pts.isEmpty then None
    else
      val minX = pts.map(_.x).min
      val maxX = pts.map(_.x).max
      val minY = pts.map(_.y).min
      val maxY = pts.map(_.y).max
      Some(Rect(minX, minY, maxX - minX, maxY - minY))

  /** Shoelace signed area in mm² (positive for CW in screen Y-down coordinates, negative for CCW). */
  def signedArea(pts: Vector[Point]): Double =
    val n = pts.size
    if n < 3 then 0.0
    else
      var sum = 0.0
      var i   = 0
      while i < n do
        val a = pts(i)
        val b = pts((i + 1) % n)
        sum += a.x * b.y - b.x * a.y
        i += 1
      sum * 0.5

  def area(contour: VectorContour): Double = math.abs(signedArea(sampleContour(contour)))

  /** Ray-casting point-in-polygon test. */
  def pointInPolygon(pts: Vector[Point], p: Point): Boolean =
    val n = pts.size
    if n < 3 then false
    else
      var inside = false
      var j      = n - 1
      var i      = 0
      while i < n do
        val pi         = pts(i)
        val pj         = pts(j)
        val intersects = ((pi.y > p.y) != (pj.y > p.y)) &&
          (p.x < (pj.x - pi.x) * (p.y - pi.y) / (pj.y - pi.y) + pi.x)
        if intersects then inside = !inside
        j = i
        i += 1
      inside

  /** Even-odd point-in-path test (handles outer islands and inner holes). */
  def containsPoint(path: VectorPath, p: Point): Boolean =
    path.contours.count(c => pointInPolygon(sampleContour(c), p)) % 2 == 1

  /** Minimum Euclidean distance from `p` to any edge of `pts`. */
  def distanceToPolygon(pts: Vector[Point], p: Point): Double =
    val n = pts.size
    if n == 0 then Double.PositiveInfinity
    else if n == 1 then dist(pts.head, p)
    else
      var best = Double.PositiveInfinity
      var i    = 0
      while i < n do
        val d = distToSegment(p, pts(i), pts((i + 1) % n))
        if d < best then best = d
        i += 1
      best

  /** Counts top-level outer loops (loops nested inside an even number of other loops). */
  def outerLoopCount(path: VectorPath): Int =
    val sampled = path.contours.filter(_.nonEmpty).map(sampleContour(_, 8)).filter(_.size >= 3)
    if sampled.size <= 1 then sampled.size
    else
      sampled.indices.count { i =>
        val probe = sampled(i).head
        val depth = sampled.indices.count(j => j != i && pointInPolygon(sampled(j), probe))
        depth % 2 == 0
      }

  /** Minimum corner angle (degrees, 0..180) found at sharp vertices of a contour.
    *
    * Evaluates tangent continuity at segment joins (where two segments meet at a cusp or polyline corner)
    * so smooth cubic curves report ~180° while acute spikes (e.g. narrow star tips or sharp corners) report
    * their true angle.
    */
  def minCornerAngleDeg(contour: VectorContour): Double =
    val segs = contour.segments
    if segs.size < 2 then 180.0
    else
      // Collect incoming and outgoing unit tangents at each segment join.
      val starts = Vector.newBuilder[Point]
      var cur    = contour.start
      segs.foreach { s =>
        starts += cur
        cur = segmentEnd(s)
      }
      val startPts = starts.result()
      val n        = segs.size
      var minAngle = 180.0
      var i        = 0
      while i < n do
        val prevIdx = (i + n - 1) % n
        val inTan   = endTangent(startPts(prevIdx), segs(prevIdx))
        val outTan  = startTangent(startPts(i), segs(i))
        for
          (ix, iy) <- inTan
          (ox, oy) <- outTan
        do
          // Interior corner angle between backward incoming edge (-inTan) and forward outgoing edge (+outTan).
          val dot   = math.max(-1.0, math.min(1.0, (-ix) * ox + (-iy) * oy))
          val angle = math.toDegrees(math.acos(dot))
          if angle < minAngle then minAngle = angle
        i += 1
      minAngle

  /** Checks whether a rotated frame stays strictly inside `path` with at least `safeMarginMm` clearance. */
  def isFrameInsideSafe(path: VectorPath, frame: Placement, safeMarginMm: Double, epsilon: Double = 0.05): Boolean =
    val polys = path.contours.filter(_.nonEmpty).map(sampleContour(_, 10)).filter(_.size >= 3)
    if polys.isEmpty then true
    else
      val corners = frame.corners
      val probes  = corners ++ (0 until 4).map { i =>
        val a = corners(i)
        val b = corners((i + 1) % 4)
        Point((a.x + b.x) * 0.5, (a.y + b.y) * 0.5)
      } :+ frame.center
      val required = math.max(0.0, safeMarginMm - epsilon)
      probes.forall { p =>
        val inside = polys.count(poly => pointInPolygon(poly, p)) % 2 == 1
        inside && polys.map(poly => distanceToPolygon(poly, p)).min >= required
      }

  /** Inwardly offsets every contour in `path` by `insetMm` (used for White / special-ink underprint choke).
    * Preserves holes (inner contours are expanded outward slightly? No — for even-odd fill, inner holes expand
    * away from the printed area by offsetting each contour along its own inward normal relative to its signed area;
    * outer loops shrink, and degenerate contours smaller than `2 * insetMm` are dropped).
    */
  def insetPath(path: VectorPath, insetMm: Double): VectorPath =
    if insetMm <= 1e-4 then path
    else VectorPath(path.contours.flatMap(c => insetContour(c, insetMm)))

  /** Offsets a single closed contour inward by `insetMm` using miter-clamped edge normals. */
  def insetContour(contour: VectorContour, insetMm: Double): Option[VectorContour] =
    if insetMm <= 1e-4 then Some(contour)
    else
      val raw = sampleContour(contour, samplesPerCubic = 16)
      // Deduplicate consecutive near-identical vertices so edge normals are well-defined.
      val verts = raw.foldLeft(Vector.empty[Point]) { (acc, p) =>
        if acc.lastOption.exists(prev => dist(prev, p) < 1e-4) then acc else acc :+ p
      }
      val cleaned =
        if verts.size >= 2 && dist(verts.head, verts.last) < 1e-4 then verts.dropRight(1) else verts
      val n = cleaned.size
      if n < 3 then None
      else
        val area2 = signedArea2(cleaned)
        if math.abs(area2) < 1e-4 then None
        else
          // In Y-down mm coords: area2 > 0 is clockwise -> inward normal of (dx, dy) is (-dy, dx)/len.
          val sign        = if area2 > 0.0 then 1.0 else -1.0
          val edgeNormals = (0 until n).toVector.map { i =>
            val a  = cleaned(i)
            val b  = cleaned((i + 1) % n)
            val dx = b.x - a.x
            val dy = b.y - a.y
            val l  = math.hypot(dx, dy)
            if l <= 1e-6 then (0.0, 0.0) else (sign * (-dy / l), sign * (dx / l))
          }
          val maxMiter = insetMm * 2.5
          val shifted  = (0 until n).toVector.map { i =>
            val (n1x, n1y) = edgeNormals((i + n - 1) % n)
            val (n2x, n2y) = edgeNormals(i)
            val bx         = n1x + n2x
            val by         = n1y + n2y
            val bLen       = math.hypot(bx, by)
            val (ox, oy)   =
              if bLen <= 1e-6 then (n2x * insetMm, n2y * insetMm)
              else
                val ux  = bx / bLen
                val uy  = by / bLen
                val cos = math.max(0.25, n1x * ux + n1y * uy)
                val d   = math.min(maxMiter, insetMm / cos)
                (ux * d, uy * d)
            pt(cleaned(i).x + ox, cleaned(i).y + oy)
          }
          val newArea2 = signedArea2(shifted)
          // Drop if the inset collapsed, inverted, or flipped edge directions past the center.
          val reversedEdges = (0 until n).count { i =>
            val next = (i + 1) % n
            val odx  = cleaned(next).x - cleaned(i).x
            val ody  = cleaned(next).y - cleaned(i).y
            val sdx  = shifted(next).x - shifted(i).x
            val sdy  = shifted(next).y - shifted(i).y
            odx * sdx + ody * sdy <= 0.0
          }
          if newArea2 * area2 <= 0.0 || math.abs(newArea2) >= math.abs(area2) || math.abs(newArea2) < 1e-2 ||
            reversedEdges > n / 2
          then None
          else Some(polygonContour(shifted))

  private def signedArea2(verts: Vector[Point]): Double =
    val n = verts.size
    var s = 0.0
    var i = 0
    while i < n do
      val a = verts(i)
      val b = verts((i + 1) % n)
      s += a.x * b.y - b.x * a.y
      i += 1
    s

  private def segmentEnd(s: PathSegment): Point = s match
    case PathSegment.LineTo(to)        => to
    case PathSegment.CubicTo(_, _, to) => to

  private def startTangent(start: Point, seg: PathSegment): Option[(Double, Double)] =
    val target = seg match
      case PathSegment.LineTo(to)          => to
      case PathSegment.CubicTo(c1, c2, to) =>
        if dist(start, c1) > 1e-5 then c1
        else if dist(start, c2) > 1e-5 then c2
        else to
    unitVec(target.x - start.x, target.y - start.y)

  private def endTangent(start: Point, seg: PathSegment): Option[(Double, Double)] =
    val (from, to) = seg match
      case PathSegment.LineTo(t)          => (start, t)
      case PathSegment.CubicTo(c1, c2, t) =>
        if dist(c2, t) > 1e-5 then (c2, t)
        else if dist(c1, t) > 1e-5 then (c1, t)
        else (start, t)
    unitVec(to.x - from.x, to.y - from.y)

  private def unitVec(dx: Double, dy: Double): Option[(Double, Double)] =
    val len = math.hypot(dx, dy)
    if len <= 1e-6 then None else Some((dx / len, dy / len))

  private def dist(a: Point, b: Point): Double = math.hypot(a.x - b.x, a.y - b.y)

  private def distToSegment(p: Point, a: Point, b: Point): Double =
    val dx = b.x - a.x
    val dy = b.y - a.y
    val l2 = dx * dx + dy * dy
    if l2 <= 1e-12 then dist(p, a)
    else
      val t  = math.max(0.0, math.min(1.0, ((p.x - a.x) * dx + (p.y - a.y) * dy) / l2))
      val px = a.x + t * dx
      val py = a.y + t * dy
      math.hypot(p.x - px, p.y - py)
