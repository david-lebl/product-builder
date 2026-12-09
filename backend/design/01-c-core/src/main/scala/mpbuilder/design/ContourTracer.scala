package mpbuilder.design

import scala.collection.mutable

/** Binary/alpha raster mask mapped onto physical page space (mm, trim-box origin). */
final case class AlphaMask(
    width: Int,
    height: Int,
    /** Row-major alpha bytes (`0..255`, unsigned) of length `width * height`. */
    alpha: Array[Byte],
    /** Physical rectangle covered by this mask in mm (trim-box coordinates). */
    boundsMm: Rect
)

/** Parameters for automatic die-cut contour tracing. */
final case class TraceOptions(
    /** Outward offset around opaque artwork (mm). */
    offsetMm: Double = 2.5,
    /** Simplification tolerance (mm) — higher values produce fewer, smoother curve segments. */
    smoothingMm: Double = 0.25,
    /** Morphological closing radius (mm) used to bridge narrow gaps and merge nearby islands/letters. */
    bridgeGapsMm: Double = 2.0,
    /** Whether to retain interior cutout holes (usually `false` for stickers). */
    includeHoles: Boolean = false,
    /** Minimum alpha (`0..255`) considered opaque foreground. */
    alphaThreshold: Int = 16,
    /** Minimum enclosed loop area (mm²) kept; smaller noise specks are discarded. */
    minLoopAreaMm2: Double = 2.0
) derives CanEqual

/** Result of tracing an [[AlphaMask]] into a smooth closed [[VectorPath]]. */
final case class TraceResult(
    path: VectorPath,
    /** Number of top-level outer loops (`1` = single contiguous sticker; `> 1` = disconnected pieces). */
    islandCount: Int,
    /** Number of retained inner cutout holes. */
    holeCount: Int,
    /** `true` when the source mask contained transparent pixels (not a solid opaque rectangle). */
    hasTransparency: Boolean
) derives CanEqual

/** Precomputed padded Euclidean distance field for a raster mask.
  *
  * Caching this allows the browser editor to update the border-width slider interactively in < 5 ms
  * without recomputing the distance transform on every drag event.
  */
final case class CachedDistanceField(
    paddedWidth: Int,
    paddedHeight: Int,
    padPx: Int,
    pxPerMmX: Double,
    pxPerMmY: Double,
    boundsMm: Rect,
    distToForeground: Array[Double],
    hasOpaque: Boolean,
    hasTransparency: Boolean
)

/** Pure-Scala automatic die-cut contour tracer (JVM + Scala.js, zero external dependencies).
  *
  * Pipeline:
  *   1. Threshold alpha into a padded foreground mask (so offset borders never clip at image edges).
  *   2. Exact 2D Euclidean Distance Transform (Felzenszwalb & Huttenlocher, O(W·H)) for rounded offsets.
  *   3. Optional morphological closing (`bridgeGapsMm`) to merge detached letters/islands into one sticker.
  *   4. Marching Squares iso-contouring with sub-pixel interpolation and saddle disambiguation.
  *   5. Nesting classification (outer islands vs. inner holes) + small-speck filtering.
  *   6. Closed-loop Ramer–Douglas–Peucker simplification + corner-preserving Catmull–Rom cubic Bézier fit.
  */
object ContourTracer:

  private val Inf: Double = 1e18

  /** One-shot trace from an [[AlphaMask]] to a smooth cubic-Bézier [[VectorPath]]. */
  def trace(mask: AlphaMask, opts: TraceOptions = TraceOptions()): TraceResult =
    val maxPadMm = math.max(0.0, opts.offsetMm) + math.max(0.0, opts.bridgeGapsMm)
    val field    = buildDistanceField(mask, maxPadMm, opts.alphaThreshold)
    traceFromField(field, opts)

  /** Builds a reusable padded distance field supporting offsets up to `maxExpandMm`. */
  def buildDistanceField(
      mask: AlphaMask,
      maxExpandMm: Double = 12.0,
      alphaThreshold: Int = 16
  ): CachedDistanceField =
    val w = mask.width
    val h = mask.height
    if w <= 0 || h <= 0 || mask.alpha.length < w * h || mask.boundsMm.width <= 0 || mask.boundsMm.height <= 0 then
      CachedDistanceField(
        0,
        0,
        0,
        1.0,
        1.0,
        mask.boundsMm,
        Array.emptyDoubleArray,
        hasOpaque = false,
        hasTransparency = false
      )
    else
      val pxPerMmX    = w.toDouble / mask.boundsMm.width
      val pxPerMmY    = h.toDouble / mask.boundsMm.height
      val pxPerMm     = math.max(pxPerMmX, pxPerMmY)
      val padPx       = math.ceil(math.max(0.0, maxExpandMm) * pxPerMm).toInt + 3
      val pw          = w + 2 * padPx
      val ph          = h + 2 * padPx
      val fg          = new Array[Boolean](pw * ph)
      var opaqueCount = 0
      var y           = 0
      while y < h do
        val srcRow = y * w
        val dstRow = (y + padPx) * pw + padPx
        var x      = 0
        while x < w do
          val a = mask.alpha(srcRow + x) & 0xff
          if a >= alphaThreshold then
            fg(dstRow + x) = true
            opaqueCount += 1
          x += 1
        y += 1
      val total           = w * h
      val hasOpaque       = opaqueCount > 0
      val hasTransparency = opaqueCount < total
      val dist            = if hasOpaque then edt2d(fg, pw, ph) else Array.fill(pw * ph)(Inf)
      CachedDistanceField(pw, ph, padPx, pxPerMmX, pxPerMmY, mask.boundsMm, dist, hasOpaque, hasTransparency)

  /** Traces contours from a precomputed [[CachedDistanceField]]. */
  def traceFromField(field: CachedDistanceField, opts: TraceOptions = TraceOptions()): TraceResult =
    if !field.hasOpaque || field.paddedWidth <= 1 || field.paddedHeight <= 1 then
      TraceResult(VectorPath(), islandCount = 0, holeCount = 0, hasTransparency = field.hasTransparency)
    else
      val pw       = field.paddedWidth
      val ph       = field.paddedHeight
      val pxPerMm  = (field.pxPerMmX + field.pxPerMmY) * 0.5
      val offsetPx = math.max(0.0, opts.offsetMm) * pxPerMm
      val bridgePx = math.max(0.0, opts.bridgeGapsMm) * pxPerMm

      // Signed scalar field: positive inside the target sticker contour, negative outside.
      val scalar = new Array[Double](pw * ph)
      if bridgePx >= 1.0 then
        val expanded = new Array[Boolean](pw * ph)
        val thresh   = offsetPx + bridgePx
        var i        = 0
        while i < expanded.length do
          expanded(i) = field.distToForeground(i) <= thresh
          i += 1
        // Compute distance to background (cells where expanded == false).
        val bg = new Array[Boolean](pw * ph)
        i = 0
        while i < bg.length do
          bg(i) = !expanded(i)
          i += 1
        val distToBg = edt2d(bg, pw, ph)
        i = 0
        while i < scalar.length do
          scalar(i) = distToBg(i) - bridgePx
          i += 1
      else
        // For offset == 0, shift iso-level slightly (+0.5 px) so opaque pixel centres sit cleanly inside.
        val effectiveOffset = offsetPx + 0.5
        var i               = 0
        while i < scalar.length do
          scalar(i) = effectiveOffset - field.distToForeground(i)
          i += 1

      // Ensure outer border of the padded grid is strictly negative so all contours close cleanly.
      var x = 0
      while x < pw do
        scalar(x) = -1.0
        scalar((ph - 1) * pw + x) = -1.0
        x += 1
      var y = 0
      while y < ph do
        scalar(y * pw) = -1.0
        scalar(y * pw + pw - 1) = -1.0
        y += 1

      val rawLoopsPx = marchingSquares(scalar, pw, ph)
      // Convert pixel-center coordinates back to mm (trim-box origin) and filter small noise loops.
      val loopsMm = rawLoopsPx
        .map { loop =>
          loop.map { p =>
            Point(
              field.boundsMm.x + (p.x - field.padPx + 0.5) / field.pxPerMmX,
              field.boundsMm.y + (p.y - field.padPx + 0.5) / field.pxPerMmY
            )
          }
        }
        .filter(pts => pts.size >= 3 && math.abs(CutGeometry.signedArea(pts)) >= math.max(0.0, opts.minLoopAreaMm2))

      // Classify outer islands vs. inner holes by nesting depth.
      val classified = loopsMm.indices.map { i =>
        val probe = loopsMm(i).head
        val depth = loopsMm.indices.count(j => j != i && CutGeometry.pointInPolygon(loopsMm(j), probe))
        (loopsMm(i), depth % 2 == 0)
      }
      val outers = classified.collect { case (pts, true) => pts }.toVector
      val holes  = if opts.includeHoles then classified.collect { case (pts, false) => pts }.toVector else Vector.empty

      val eps      = math.max(0.04, opts.smoothingMm)
      val contours = (outers ++ holes).map(pts => fitSmoothContour(simplifyClosedRdp(pts, eps))).filter(_.nonEmpty)

      TraceResult(
        path = VectorPath(contours),
        islandCount = outers.size,
        holeCount = holes.size,
        hasTransparency = field.hasTransparency
      )

  // ── 2D Euclidean Distance Transform (Felzenszwalb & Huttenlocher) ────────

  /** Exact squared Euclidean distance transform in 1D (O(n)). */
  private def edt1d(f: Array[Double], n: Int, d: Array[Double], v: Array[Int], z: Array[Double]): Unit =
    var k = 0
    v(0) = 0
    z(0) = Double.NegativeInfinity
    z(1) = Double.PositiveInfinity
    var q = 1
    while q < n do
      var s = ((f(q) + q.toDouble * q) - (f(v(k)) + v(k).toDouble * v(k))) / (2.0 * (q - v(k)))
      while k > 0 && s <= z(k) do
        k -= 1
        s = ((f(q) + q.toDouble * q) - (f(v(k)) + v(k).toDouble * v(k))) / (2.0 * (q - v(k)))
      k += 1
      v(k) = q
      z(k) = s
      z(k + 1) = Double.PositiveInfinity
      q += 1
    k = 0
    q = 0
    while q < n do
      while z(k + 1) < q do k += 1
      val diff = q - v(k)
      d(q) = diff.toDouble * diff + f(v(k))
      q += 1

  /** Exact 2D Euclidean distance to the nearest `true` pixel in `mask`. */
  private[design] def edt2d(mask: Array[Boolean], w: Int, h: Int): Array[Double] =
    val grid = new Array[Double](w * h)
    var i    = 0
    while i < mask.length do
      grid(i) = if mask(i) then 0.0 else Inf
      i += 1
    val maxDim = math.max(w, h)
    val f      = new Array[Double](maxDim)
    val d      = new Array[Double](maxDim)
    val v      = new Array[Int](maxDim)
    val z      = new Array[Double](maxDim + 1)

    // Pass 1: transform along columns.
    var x = 0
    while x < w do
      var y = 0
      while y < h do
        f(y) = grid(y * w + x)
        y += 1
      edt1d(f, h, d, v, z)
      y = 0
      while y < h do
        grid(y * w + x) = d(y)
        y += 1
      x += 1

    // Pass 2: transform along rows.
    var y = 0
    while y < h do
      val row = y * w
      x = 0
      while x < w do
        f(x) = grid(row + x)
        x += 1
      edt1d(f, w, d, v, z)
      x = 0
      while x < w do
        grid(row + x) = math.sqrt(math.max(0.0, d(x)))
        x += 1
      y += 1

    grid

  // ── Marching Squares ─────────────────────────────────────────────────────

  private final case class Seg(a: Point, b: Point)

  private def interp(x0: Double, y0: Double, v0: Double, x1: Double, y1: Double, v1: Double): Point =
    val denom = v0 - v1
    val t     = if math.abs(denom) < 1e-12 then 0.5 else math.max(0.0, math.min(1.0, v0 / denom))
    Point(x0 + t * (x1 - x0), y0 + t * (y1 - y0))

  /** Extracts closed iso-0 contours from `scalar` (positive = inside, negative = outside). */
  private def marchingSquares(scalar: Array[Double], w: Int, h: Int): Vector[Vector[Point]] =
    val segs = mutable.ArrayBuffer.empty[Seg]

    var y = 0
    while y < h - 1 do
      val r0 = y * w
      val r1 = (y + 1) * w
      var x  = 0
      while x < w - 1 do
        val v0 = scalar(r0 + x)     // TL (x, y)
        val v1 = scalar(r0 + x + 1) // TR (x+1, y)
        val v2 = scalar(r1 + x + 1) // BR (x+1, y+1)
        val v3 = scalar(r1 + x)     // BL (x, y+1)

        var code = 0
        if v0 >= 0.0 then code |= 8
        if v1 >= 0.0 then code |= 4
        if v2 >= 0.0 then code |= 2
        if v3 >= 0.0 then code |= 1

        if code != 0 && code != 15 then
          // Edges: top (0-1), right (1-2), bottom (2-3), left (3-0)
          def top    = interp(x, y, v0, x + 1, y, v1)
          def right  = interp(x + 1, y, v1, x + 1, y + 1, v2)
          def bottom = interp(x + 1, y + 1, v2, x, y + 1, v3)
          def left   = interp(x, y + 1, v3, x, y, v0)

          // Directed segments keep the inside (positive) on the right (CW in Y-down coordinates).
          code match
            case 1 => segs += Seg(bottom, left)
            case 2 => segs += Seg(right, bottom)
            case 3 => segs += Seg(right, left)
            case 4 => segs += Seg(top, right)
            case 5 =>
              val center = (v0 + v1 + v2 + v3) * 0.25
              if center >= 0.0 then
                segs += Seg(top, left)
                segs += Seg(bottom, right)
              else
                segs += Seg(top, right)
                segs += Seg(bottom, left)
            case 6  => segs += Seg(top, bottom)
            case 7  => segs += Seg(top, left)
            case 8  => segs += Seg(left, top)
            case 9  => segs += Seg(bottom, top)
            case 10 =>
              val center = (v0 + v1 + v2 + v3) * 0.25
              if center >= 0.0 then
                segs += Seg(left, bottom)
                segs += Seg(right, top)
              else
                segs += Seg(left, top)
                segs += Seg(right, bottom)
            case 11 => segs += Seg(right, top)
            case 12 => segs += Seg(left, right)
            case 13 => segs += Seg(bottom, right)
            case 14 => segs += Seg(left, bottom)
            case _  => ()
        x += 1
      y += 1

    stitchSegments(segs)

  private def quantKey(p: Point): Long =
    val qx = math.round(p.x * 10000.0)
    val qy = math.round(p.y * 10000.0)
    (qx << 32) ^ (qy & 0xffffffffL)

  private def stitchSegments(segs: mutable.ArrayBuffer[Seg]): Vector[Vector[Point]] =
    if segs.isEmpty then Vector.empty
    else
      val outgoing = mutable.HashMap.empty[Long, mutable.ListBuffer[Int]]
      var i        = 0
      while i < segs.size do
        val k = quantKey(segs(i).a)
        outgoing.getOrElseUpdate(k, mutable.ListBuffer.empty) += i
        i += 1

      val used  = new Array[Boolean](segs.size)
      val loops = Vector.newBuilder[Vector[Point]]

      i = 0
      while i < segs.size do
        if !used(i) then
          val loop  = Vector.newBuilder[Point]
          var cur   = i
          val start = quantKey(segs(i).a)
          var guard = 0
          var done  = false
          while !done && guard <= segs.size do
            used(cur) = true
            loop += segs(cur).a
            val nextKey = quantKey(segs(cur).b)
            if nextKey == start then done = true
            else
              outgoing.get(nextKey).flatMap(_.find(idx => !used(idx))) match
                case Some(nextIdx) => cur = nextIdx
                case None          => done = true
            guard += 1
          val pts = loop.result()
          if pts.size >= 3 then loops += pts
        i += 1

      loops.result()

  // ── Simplification & Cubic Bézier Fitting ────────────────────────────────

  /** Closed-loop Ramer–Douglas–Peucker simplification. */
  private[design] def simplifyClosedRdp(pts: Vector[Point], epsilon: Double): Vector[Point] =
    val n = pts.size
    if n <= 4 then pts
    else
      // Pick the vertex farthest from pts(0) so the split seam is an extreme point, not an arbitrary pixel edge.
      var farIdx = 1
      var maxD2  = -1.0
      var i      = 1
      while i < n do
        val dx = pts(i).x - pts(0).x
        val dy = pts(i).y - pts(0).y
        val d2 = dx * dx + dy * dy
        if d2 > maxD2 then
          maxD2 = d2
          farIdx = i
        i += 1
      val half1  = rdpOpen(pts.slice(0, farIdx + 1), epsilon)
      val half2  = rdpOpen(pts.slice(farIdx, n) :+ pts(0), epsilon)
      val merged = half1.dropRight(1) ++ half2.dropRight(1)
      if merged.size >= 3 then merged else pts.take(3)

  private def rdpOpen(pts: Vector[Point], epsilon: Double): Vector[Point] =
    if pts.size <= 2 then pts
    else
      val a    = pts.head
      val b    = pts.last
      var idx  = 0
      var maxD = -1.0
      var i    = 1
      while i < pts.size - 1 do
        val d = perpDist(pts(i), a, b)
        if d > maxD then
          maxD = d
          idx = i
        i += 1
      if maxD > epsilon then
        val left  = rdpOpen(pts.slice(0, idx + 1), epsilon)
        val right = rdpOpen(pts.slice(idx, pts.size), epsilon)
        left.dropRight(1) ++ right
      else Vector(a, b)

  private def perpDist(p: Point, a: Point, b: Point): Double =
    val dx = b.x - a.x
    val dy = b.y - a.y
    val l2 = dx * dx + dy * dy
    if l2 <= 1e-12 then math.hypot(p.x - a.x, p.y - a.y)
    else math.abs(dy * p.x - dx * p.y + b.x * a.y - b.y * a.x) / math.sqrt(l2)

  /** Converts a simplified closed polygon into a smooth cubic-Bézier [[VectorContour]].
    *
    * Uses Catmull–Rom tangents clamped to 35% of each edge length to prevent loops or overshoot, while
    * preserving crisp corners (turn angle > 65°) as clean `LineTo` joins.
    */
  private[design] def fitSmoothContour(pts: Vector[Point], sharpTurnDeg: Double = 65.0): VectorContour =
    val n = pts.size
    if n < 3 then VectorContour(Point(0, 0), Vector.empty)
    else
      def r3(v: Double): Double           = math.round(v * 1000.0) / 1000.0
      def pt(x: Double, y: Double): Point = Point(r3(x), r3(y))

      // Detect sharp corners so rectangular / geometric shapes keep crisp vertices.
      val isSharp = Array.tabulate(n) { i =>
        val prev = pts((i + n - 1) % n)
        val curr = pts(i)
        val next = pts((i + 1) % n)
        val v1x  = curr.x - prev.x
        val v1y  = curr.y - prev.y
        val v2x  = next.x - curr.x
        val v2y  = next.y - curr.y
        val l1   = math.hypot(v1x, v1y)
        val l2   = math.hypot(v2x, v2y)
        if l1 <= 1e-6 || l2 <= 1e-6 then true
        else
          val cosTurn = math.max(-1.0, math.min(1.0, (v1x * v2x + v1y * v2y) / (l1 * l2)))
          math.toDegrees(math.acos(cosTurn)) >= sharpTurnDeg
      }

      val segs = (0 until n).toVector.map { i =>
        val p0 = pts((i + n - 1) % n)
        val p1 = pts(i)
        val p2 = pts((i + 1) % n)
        val p3 = pts((i + 2) % n)
        if isSharp(i) && isSharp((i + 1) % n) then PathSegment.LineTo(pt(p2.x, p2.y))
        else
          val edgeLen   = math.hypot(p2.x - p1.x, p2.y - p1.y)
          val maxHandle = edgeLen * 0.35

          val (t1x, t1y) =
            if isSharp(i) then ((p2.x - p1.x) / 3.0, (p2.y - p1.y) / 3.0)
            else clampVec((p2.x - p0.x) / 6.0, (p2.y - p0.y) / 6.0, maxHandle)

          val (t2x, t2y) =
            if isSharp((i + 1) % n) then ((p2.x - p1.x) / 3.0, (p2.y - p1.y) / 3.0)
            else clampVec((p3.x - p1.x) / 6.0, (p3.y - p1.y) / 6.0, maxHandle)

          PathSegment.CubicTo(
            pt(p1.x + t1x, p1.y + t1y),
            pt(p2.x - t2x, p2.y - t2y),
            pt(p2.x, p2.y)
          )
      }
      VectorContour(pt(pts.head.x, pts.head.y), segs)

  private def clampVec(vx: Double, vy: Double, maxLen: Double): (Double, Double) =
    val len = math.hypot(vx, vy)
    if len > maxLen && len > 1e-9 then (vx * maxLen / len, vy * maxLen / len)
    else (vx, vy)
