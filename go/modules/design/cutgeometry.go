package design

import (
	"fmt"
	"math"

	"mpbuilder/wire"
)

// kappa places the control points of a cubic curve that approximates a quarter circle: 4(√2−1)/3.
const kappa = 0.5522847498307936

// Contours are cut to the micrometre.
func mmPoint(x, y float64) Point { return Point{round(x*1000) / 1000, round(y*1000) / 1000} }

func line(to Point) PathSegment { return wire.Of[PathSegmentCase](LineTo{to}) }

func curve(c1, c2, to Point) PathSegment { return wire.Of[PathSegmentCase](CubicTo{c1, c2, to}) }

// CutPath is the cut line of the product, or nil when it is cut to its trim box.
func (f Format) CutPath() *VectorPath {
	if f.Cut == nil {
		return nil
	}
	path := shapePath(f.Cut.Shape.V, f.TrimBox())
	return &path
}

// shapePath fits a shape into box.
func shapePath(shape CutShapeCase, box Rect) VectorPath {
	var c VectorContour
	switch s := shape.(type) {
	case RectangleCut:
		c = roundedRect(box, s.CornerRadiusMm)
	case EllipseCut:
		c = ellipse(box)
	case PillCut:
		c = roundedRect(box, min(box.Width, box.Height)/2)
	case PolygonCut:
		c = regularPolygon(box, s.Sides, s.CornerRadiusMm)
	case StarCut:
		c = star(box, s.Points, s.InnerRatio)
	case HeartCut:
		c = heart(box)
	case ArchCut:
		c = arch(box)
	case ScallopedBadgeCut:
		c = scallopedBadge(box, s.Scallops)
	case AutoContour:
		return s.CachedPath
	default:
		panic(fmt.Sprintf("unknown cut shape %T", shape))
	}
	return VectorPath{[]VectorContour{c}}
}

// roundedRect runs clockwise from the end of the top left corner.
func roundedRect(box Rect, cornerRadiusMm float64) VectorContour {
	x, y, w, h := box.X, box.Y, box.Width, box.Height
	r := max(0, min(cornerRadiusMm, min(w, h)/2))
	if r <= 1e-4 {
		return polygon([]Point{mmPoint(x, y), mmPoint(x+w, y), mmPoint(x+w, y+h), mmPoint(x, y+h)})
	}
	k := r * kappa
	horizontal, vertical := w > 2*r+1e-4, h > 2*r+1e-4
	segments := []PathSegment{
		line(mmPoint(x+w-r, y)),
		curve(mmPoint(x+w-r+k, y), mmPoint(x+w, y+r-k), mmPoint(x+w, y+r)),
	}
	if vertical {
		segments = append(segments, line(mmPoint(x+w, y+h-r)))
	}
	segments = append(segments, curve(mmPoint(x+w, y+h-r+k), mmPoint(x+w-r+k, y+h), mmPoint(x+w-r, y+h)))
	if horizontal {
		segments = append(segments, line(mmPoint(x+r, y+h)))
	}
	segments = append(segments, curve(mmPoint(x+r-k, y+h), mmPoint(x, y+h-r+k), mmPoint(x, y+h-r)))
	if vertical {
		segments = append(segments, line(mmPoint(x, y+r)))
	}
	segments = append(segments, curve(mmPoint(x, y+r-k), mmPoint(x+r-k, y), mmPoint(x+r, y)))
	return VectorContour{mmPoint(x+r, y), segments}
}

func ellipse(box Rect) VectorContour {
	cx, cy := box.CenterX(), box.CenterY()
	rx, ry := box.Width/2, box.Height/2
	kx, ky := rx*kappa, ry*kappa
	return VectorContour{mmPoint(cx, cy-ry), []PathSegment{
		curve(mmPoint(cx+kx, cy-ry), mmPoint(cx+rx, cy-ky), mmPoint(cx+rx, cy)),
		curve(mmPoint(cx+rx, cy+ky), mmPoint(cx+kx, cy+ry), mmPoint(cx, cy+ry)),
		curve(mmPoint(cx-kx, cy+ry), mmPoint(cx-rx, cy+ky), mmPoint(cx-rx, cy)),
		curve(mmPoint(cx-rx, cy-ky), mmPoint(cx-kx, cy-ry), mmPoint(cx, cy-ry)),
	}}
}

func regularPolygon(box Rect, sides int, cornerRadiusMm float64) VectorContour {
	n := max(3, sides)
	first := -math.Pi / 2 // a corner on top; an even polygon gets a flat top instead
	if n%2 == 0 {
		first += math.Pi / float64(n)
	}
	corners := make([]Point, n)
	for i := range corners {
		sin, cos := math.Sincos(first + 2*math.Pi*float64(i)/float64(n))
		corners[i] = Point{cos, sin}
	}
	fitToBox(corners, box)
	if cornerRadiusMm <= 1e-4 {
		return polygon(corners)
	}
	return roundedPolygon(corners, cornerRadiusMm)
}

func star(box Rect, points int, innerRatio float64) VectorContour {
	n := max(3, points)
	inner := max(0.15, min(0.95, innerRatio))
	corners := make([]Point, 2*n)
	for i := range corners {
		sin, cos := math.Sincos(-math.Pi/2 + math.Pi*float64(i)/float64(n))
		if i%2 == 1 {
			sin, cos = sin*inner, cos*inner
		}
		corners[i] = Point{cos, sin}
	}
	fitToBox(corners, box)
	return polygon(corners)
}

func heart(box Rect) VectorContour {
	at := func(x, y float64) Point { return mmPoint(box.X+x*box.Width, box.Y+y*box.Height) }
	return VectorContour{at(0.50, 0.22), []PathSegment{
		curve(at(0.62, 0.00), at(0.98, 0.02), at(1.00, 0.32)),
		curve(at(1.00, 0.58), at(0.76, 0.78), at(0.50, 1.00)),
		curve(at(0.24, 0.78), at(0.00, 0.58), at(0.00, 0.32)),
		curve(at(0.02, 0.02), at(0.38, 0.00), at(0.50, 0.22)),
	}}
}

func arch(box Rect) VectorContour {
	x, y, w, h := box.X, box.Y, box.Width, box.Height
	rx := w / 2
	ry := min(rx, h)
	kx, ky := rx*kappa, ry*kappa
	legs := h > ry+1e-4
	segments := []PathSegment{curve(mmPoint(x+rx+kx, y), mmPoint(x+w, y+ry-ky), mmPoint(x+w, y+ry))}
	if legs {
		segments = append(segments, line(mmPoint(x+w, y+h)))
	}
	segments = append(segments, line(mmPoint(x, y+h)))
	if legs {
		segments = append(segments, line(mmPoint(x, y+ry)))
	}
	segments = append(segments, curve(mmPoint(x, y+ry-ky), mmPoint(x+rx-kx, y), mmPoint(x+rx, y)))
	return VectorContour{mmPoint(x+rx, y), segments}
}

func scallopedBadge(box Rect, scallops int) VectorContour {
	const (
		depth  = 0.085
		valley = 1 - depth
		peak   = 1 + depth*0.35
	)
	n := max(4, scallops)
	step := 2 * math.Pi / float64(n)
	onOval := func(angle, scale float64) Point {
		sin, cos := math.Sincos(angle)
		return mmPoint(box.CenterX()+cos*box.Width/2*scale, box.CenterY()+sin*box.Height/2*scale)
	}
	segments := make([]PathSegment, n)
	for i := range segments {
		from := -math.Pi/2 + float64(i)*step
		segments[i] = curve(onOval(from+step*0.28, peak), onOval(from+step*0.72, peak), onOval(from+step, valley))
	}
	return VectorContour{onOval(-math.Pi/2, valley), segments}
}

// fitToBox stretches points so that their bounds become box.
func fitToBox(points []Point, box Rect) {
	b, _ := boundsOf(points)
	w, h := max(1e-6, b.Width), max(1e-6, b.Height)
	for i, p := range points {
		points[i] = mmPoint(box.X+(p.X-b.X)/w*box.Width, box.Y+(p.Y-b.Y)/h*box.Height)
	}
}

func polygon(corners []Point) VectorContour {
	segments := make([]PathSegment, len(corners))
	for i := range corners {
		segments[i] = line(corners[(i+1)%len(corners)])
	}
	return VectorContour{corners[0], segments}
}

func roundedPolygon(corners []Point, radiusMm float64) VectorContour {
	n := len(corners)
	type rounded struct{ in, c1, c2, out Point }
	round := make([]rounded, n)
	for i, corner := range corners {
		toPrevious, toNext := corners[(i+n-1)%n].sub(corner), corners[(i+1)%n].sub(corner)
		l1, l2 := math.Hypot(toPrevious.X, toPrevious.Y), math.Hypot(toNext.X, toNext.Y)
		inset := min(radiusMm, min(l1, l2)*0.45)
		towards := func(v Point, length float64) Point {
			if length <= 1e-6 {
				return corner
			}
			return mmPoint(corner.X+v.X/length*inset, corner.Y+v.Y/length*inset)
		}
		// The quadratic curve in → corner → out, raised to a cubic one.
		control := func(p Point) Point {
			return mmPoint(p.X+(corner.X-p.X)*(2.0/3), p.Y+(corner.Y-p.Y)*(2.0/3))
		}
		in, out := towards(toPrevious, l1), towards(toNext, l2)
		round[i] = rounded{in, control(in), control(out), out}
	}
	var segments []PathSegment
	for i, r := range round {
		segments = append(segments, curve(r.c1, r.c2, r.out))
		if next := round[(i+1)%n].in; distance(next, r.out) > 1e-4 {
			segments = append(segments, line(next))
		}
	}
	return VectorContour{round[0].in, segments}
}
