package design

import "math"

// sampleContour flattens a contour into the corners of a polygon, without repeating the first one.
func sampleContour(c VectorContour, samplesPerCurve int) []Point {
	if len(c.Segments) == 0 {
		return nil
	}
	points := []Point{c.Start}
	from := c.Start
	for _, segment := range c.Segments {
		if s, ok := segment.V.(CubicTo); ok {
			for i := 1; i <= samplesPerCurve; i++ {
				points = append(points, s.at(from, float64(i)/float64(samplesPerCurve)))
			}
		} else {
			points = append(points, segment.V.end())
		}
		from = segment.V.end()
	}
	if last := len(points) - 1; distance(points[0], points[last]) < 1e-4 {
		return points[:last]
	}
	return points
}

func (s CubicTo) at(from Point, t float64) Point {
	u := 1 - t
	bezier := func(p0, p1, p2, p3 float64) float64 { return u*u*u*p0 + 3*u*u*t*p1 + 3*u*t*t*p2 + t*t*t*p3 }
	return Point{bezier(from.X, s.C1.X, s.C2.X, s.To.X), bezier(from.Y, s.C1.Y, s.C2.Y, s.To.Y)}
}

// samplePath drops contours that enclose nothing.
func samplePath(path VectorPath, samplesPerCurve int) [][]Point {
	var polygons [][]Point
	for _, c := range path.Contours {
		if points := sampleContour(c, samplesPerCurve); len(points) >= 3 {
			polygons = append(polygons, points)
		}
	}
	return polygons
}

func pointInPolygon(polygon []Point, p Point) bool {
	inside := false
	b := polygon[len(polygon)-1]
	for _, a := range polygon {
		if (a.Y > p.Y) != (b.Y > p.Y) && p.X < (b.X-a.X)*(p.Y-a.Y)/(b.Y-a.Y)+a.X {
			inside = !inside
		}
		b = a
	}
	return inside
}

// inside applies the even-odd rule: a contour within a contour is a hole.
func inside(polygons [][]Point, p Point) bool {
	in := false
	for _, polygon := range polygons {
		if pointInPolygon(polygon, p) {
			in = !in
		}
	}
	return in
}

// distanceToEdge is the distance from p to the nearest edge of any polygon.
func distanceToEdge(polygons [][]Point, p Point) float64 {
	best := math.Inf(1)
	for _, polygon := range polygons {
		for i, a := range polygon {
			best = min(best, distanceToSegment(p, a, polygon[(i+1)%len(polygon)]))
		}
	}
	return best
}

func distanceToSegment(p, a, b Point) float64 {
	d := b.sub(a)
	squared := d.X*d.X + d.Y*d.Y
	if squared <= 1e-12 {
		return distance(p, a)
	}
	t := max(0, min(1, ((p.X-a.X)*d.X+(p.Y-a.Y)*d.Y)/squared))
	return distance(p, Point{a.X + t*d.X, a.Y + t*d.Y})
}

// islands counts the separate pieces a path cuts out: the contours that are not holes.
func islands(path VectorPath) (n int) {
	polygons := samplePath(path, 8)
	for i, polygon := range polygons {
		hole := false
		for j, other := range polygons {
			if i != j && pointInPolygon(other, polygon[0]) {
				hole = !hole
			}
		}
		if !hole {
			n++
		}
	}
	return n
}

// sharpestCorner is the smallest angle between consecutive segments, in degrees; smooth joints count as 180.
func sharpestCorner(c VectorContour) float64 {
	sharpest := 180.0
	n := len(c.Segments)
	if n < 2 {
		return sharpest
	}
	starts := make([]Point, n)
	at := c.Start
	for i, s := range c.Segments {
		starts[i], at = at, s.V.end()
	}
	for i := range n {
		previous := (i + n - 1) % n
		in, ok1 := direction(leaving(starts[previous], c.Segments[previous].V))
		out, ok2 := direction(entering(starts[i], c.Segments[i].V))
		if ok1 && ok2 {
			cos := max(-1, min(1, -in.X*out.X-in.Y*out.Y))
			sharpest = min(sharpest, math.Acos(cos)/degree)
		}
	}
	return sharpest
}

// entering returns two points on the tangent at the start of a segment, leaving on the tangent at its end. Control
// points that coincide with the end point say nothing about the direction and are skipped.
func entering(start Point, segment PathSegmentCase) (from, to Point) {
	if s, ok := segment.(CubicTo); ok {
		for _, control := range []Point{s.C1, s.C2} {
			if distance(start, control) > 1e-5 {
				return start, control
			}
		}
	}
	return start, segment.end()
}

func leaving(start Point, segment PathSegmentCase) (from, to Point) {
	if s, ok := segment.(CubicTo); ok {
		for _, control := range []Point{s.C2, s.C1} {
			if distance(control, s.To) > 1e-5 {
				return control, s.To
			}
		}
	}
	return start, segment.end()
}

func direction(from, to Point) (Point, bool) {
	length := distance(from, to)
	if length <= 1e-6 {
		return Point{}, false
	}
	d := to.sub(from)
	return Point{d.X / length, d.Y / length}, true
}

// frameInsideCut reports whether a frame keeps clearanceMm from the cut line. A path that encloses nothing has no
// inside to leave.
func frameInsideCut(path VectorPath, frame Placement, clearanceMm float64) bool {
	polygons := samplePath(path, 10)
	if len(polygons) == 0 {
		return true
	}
	corners := frame.Corners()
	probes := []Point{frame.Center()}
	for i, a := range corners {
		b := corners[(i+1)%4]
		probes = append(probes, a, Point{(a.X + b.X) / 2, (a.Y + b.Y) / 2})
	}
	for _, p := range probes {
		if !inside(polygons, p) || distanceToEdge(polygons, p) < clearanceMm {
			return false
		}
	}
	return true
}
