package design

import (
	"fmt"
	"math"
	"testing"
)

func near(a, b, tolerance float64) bool { return math.Abs(a-b) <= tolerance }

func sameRect(a, b Rect) bool {
	return near(a.X, b.X, 1e-9) && near(a.Y, b.Y, 1e-9) && near(a.Width, b.Width, 1e-9) && near(a.Height, b.Height, 1e-9)
}

func TestRotatedBounds(t *testing.T) {
	b := Placement{Width: 20, Height: 10, Rotation: 90}.Bounds()
	if !sameRect(b, Rect{5, -5, 10, 20}) {
		t.Errorf("%+v", b)
	}
	// Clockwise: the top left corner of a turned box lies to the right.
	if c := (Placement{Width: 20, Height: 10, Rotation: 90}).Corners()[0]; !near(c.X, 15, 1e-9) || !near(c.Y, -5, 1e-9) {
		t.Errorf("top left corner at %+v", c)
	}
}

func TestImagePlacementAndDpi(t *testing.T) {
	frame := Placement{Width: 100, Height: 50}
	crop := DefaultImageCrop()
	if p := imagePlacement(frame, crop, 2000, 2000); !sameRect(p, Rect{0, -25, 100, 100}) {
		t.Errorf("cover: %+v", p)
	}
	if dpi := effectiveDpi(frame, crop, 2000, 2000); dpi != 508 {
		t.Errorf("%d dpi", dpi)
	}
	crop.Zoom = 2
	if dpi := effectiveDpi(frame, crop, 2000, 2000); dpi != 254 {
		t.Errorf("%d dpi when zoomed", dpi)
	}
	contain := ImageCrop{Fit: FitContain, Zoom: 1, FocusX: 1, FocusY: 7}
	if p := imagePlacement(frame, contain, 2000, 2000); !sameRect(p, Rect{50, 0, 50, 50}) {
		t.Errorf("contain: %+v", p)
	}
}

func TestRoundIsHalfUp(t *testing.T) {
	for v, want := range map[float64]float64{2.5: 3, -2.5: -2, 2.4: 2, 0.49999999999999994: 0} {
		if got := round(v); got != want {
			t.Errorf("round(%v) = %v", v, got)
		}
	}
}

func area(c VectorContour) (sum float64) {
	points := sampleContour(c, 12)
	for i, a := range points {
		b := points[(i+1)%len(points)]
		sum += a.X*b.Y - b.X*a.Y
	}
	return sum / 2
}

func TestCutShapesFillTheTrimBox(t *testing.T) {
	box := Rect{10, 20, 80, 60}
	for _, c := range []struct {
		shape CutShapeCase
		area  float64
	}{
		{RectangleCut{}, 4800},
		{RectangleCut{8}, 4800 - (4-math.Pi)*64},
		{EllipseCut{}, math.Pi * 40 * 30},
		{PillCut{}, 1200 + math.Pi*900},
		{PolygonCut{6, 0}, 4800 * 0.75},
		{PolygonCut{4, 0}, 4800},
		{PolygonCut{6, 4}, 0},
		{StarCut{5, 0.5}, 0},
		{HeartCut{}, 0},
		{ArchCut{}, 0},
		{ScallopedBadgeCut{12}, 0},
	} {
		t.Run(fmt.Sprintf("%T%v", c.shape, c.shape), func(t *testing.T) {
			path := shapePath(c.shape, box)
			if n := islands(path); n != 1 {
				t.Fatalf("%d islands", n)
			}
			contour := path.Contours[0]
			if end := contour.Segments[len(contour.Segments)-1].V.end(); distance(end, contour.Start) > 1e-9 {
				t.Errorf("open contour: %v to %v", contour.Start, end)
			}
			b, _ := boundsOf(sampleContour(contour, 12))
			if !near(b.X, 10, 3) || !near(b.Y, 20, 5) || !near(b.Width, 80, 5) || !near(b.Height, 60, 5) {
				t.Errorf("bounds %+v", b)
			}
			if !inside(samplePath(path, 12), Point{50, 50}) {
				t.Error("the centre is outside")
			}
			if c.area > 0 && !near(area(contour), c.area, c.area*0.005) {
				t.Errorf("area %v, want %v", area(contour), c.area)
			}
		})
	}
	if !near(area(shapePath(ArchCut{}, Rect{0, 0, 60, 100}).Contours[0]), 60*70+math.Pi*450, 20) {
		t.Error("an arch is a half circle on a rectangle")
	}
}

func TestRoundedCornersStayWithinHalfTheSide(t *testing.T) {
	pill, over := shapePath(PillCut{}, Rect{0, 0, 80, 60}), shapePath(RectangleCut{500}, Rect{0, 0, 80, 60})
	if fmt.Sprint(pill) != fmt.Sprint(over) {
		t.Errorf("%v\n%v", pill, over)
	}
}

func TestHolesAreNotIslands(t *testing.T) {
	path := VectorPath{[]VectorContour{
		roundedRect(Rect{0, 0, 50, 50}, 0), roundedRect(Rect{10, 10, 30, 30}, 2), roundedRect(Rect{20, 20, 10, 10}, 0), {},
	}}
	if n := islands(path); n != 2 {
		t.Errorf("%d islands, want the frame and the piece in its hole", n)
	}
	polygons := samplePath(path, 8)
	for p, want := range map[Point]bool{{5, 5}: true, {15, 15}: false, {25, 25}: true, {60, 25}: false} {
		if inside(polygons, p) != want {
			t.Errorf("%v inside: %v", p, !want)
		}
	}
	if d := distanceToEdge(polygons, Point{5, 25}); !near(d, 5, 1e-9) {
		t.Errorf("distance %v", d)
	}
	if d := distanceToEdge(polygons, Point{-3, -4}); !near(d, 5, 1e-9) {
		t.Errorf("distance to a corner %v", d)
	}
}

func TestSharpestCorner(t *testing.T) {
	for _, c := range []struct {
		name    string
		contour VectorContour
		want    float64
	}{
		{"square", roundedRect(Rect{0, 0, 10, 10}, 0), 90},
		{"ellipse", ellipse(Rect{0, 0, 10, 20}), 180},
		{"rounded square", roundedRect(Rect{0, 0, 10, 10}, 2), 180},
		{"needle", polygon([]Point{{0, 0}, {10, 0}, {0, 1}}), math.Atan(0.1) / degree},
		{"coinciding control points", VectorContour{Point{}, []PathSegment{
			curve(Point{}, Point{10, 0}, Point{10, 0}), curve(Point{10, 0}, Point{10, 10}, Point{10, 10}), line(Point{}),
		}}, 45},
		{"empty", VectorContour{}, 180},
	} {
		if got := sharpestCorner(c.contour); !near(got, c.want, 0.1) {
			t.Errorf("%s: %v, want %v", c.name, got, c.want)
		}
	}
}

func TestFrameInsideCut(t *testing.T) {
	box := shapePath(RectangleCut{}, Rect{0, 0, 100, 100})
	for _, c := range []struct {
		frame Placement
		want  bool
	}{
		{Placement{X: 5, Y: 5, Width: 90, Height: 90}, true},
		{Placement{X: 4, Y: 5, Width: 90, Height: 90}, false},
		{Placement{X: 5, Y: 5, Width: 90, Height: 90, Rotation: 10}, false},
		{Placement{X: 200, Y: 200, Width: 10, Height: 10}, false},
	} {
		if got := frameInsideCut(box, c.frame, 5); got != c.want {
			t.Errorf("%+v: %v", c.frame, got)
		}
	}
}
