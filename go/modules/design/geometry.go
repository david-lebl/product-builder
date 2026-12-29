package design

import "math"

const (
	mmPerInch = 25.4
	mmPerPt   = 25.4 / 72.0

	degree = math.Pi / 180
)

func MmToPt(mm float64) float64 { return mm / mmPerPt }

// round is Java's Math.round: half up, also for negative numbers.
func round(v float64) float64 {
	floor := math.Floor(v)
	if v-floor >= 0.5 {
		return floor + 1
	}
	return floor
}

type Point struct {
	X float64 `json:"x"`
	Y float64 `json:"y"`
}

func (p Point) sub(o Point) Point { return Point{p.X - o.X, p.Y - o.Y} }

func distance(a, b Point) float64 { return math.Hypot(a.X-b.X, a.Y-b.Y) }

func rotateAround(p, center Point, degrees float64) Point {
	if degrees == 0 {
		return p
	}
	sin, cos := math.Sincos(degrees * degree)
	d := p.sub(center)
	return Point{center.X + d.X*cos - d.Y*sin, center.Y + d.X*sin + d.Y*cos}
}

// Rect is an axis-aligned rectangle.
type Rect struct{ X, Y, Width, Height float64 }

func (r Rect) Right() float64   { return r.X + r.Width }
func (r Rect) Bottom() float64  { return r.Y + r.Height }
func (r Rect) CenterX() float64 { return r.X + r.Width/2 }
func (r Rect) CenterY() float64 { return r.Y + r.Height/2 }

func (r Rect) Intersects(o Rect) bool {
	return r.X < o.Right() && r.Right() > o.X && r.Y < o.Bottom() && r.Bottom() > o.Y
}

func (r Rect) inset(d float64) Rect {
	return Rect{r.X + d, r.Y + d, max(0, r.Width-2*d), max(0, r.Height-2*d)}
}

// boundsOf returns false when there are no points.
func boundsOf(points []Point) (Rect, bool) {
	if len(points) == 0 {
		return Rect{}, false
	}
	minX, minY := math.Inf(1), math.Inf(1)
	maxX, maxY := math.Inf(-1), math.Inf(-1)
	for _, p := range points {
		minX, maxX = min(minX, p.X), max(maxX, p.X)
		minY, maxY = min(minY, p.Y), max(maxY, p.Y)
	}
	return Rect{minX, minY, maxX - minX, maxY - minY}, true
}

// Placement is an unrotated box plus a clockwise rotation around its centre.
type Placement struct {
	X        float64 `json:"x"`
	Y        float64 `json:"y"`
	Width    float64 `json:"width"`
	Height   float64 `json:"height"`
	Rotation float64 `json:"rotation" wire:"default"`
}

func (p Placement) Center() Point { return Point{p.X + p.Width/2, p.Y + p.Height/2} }

// Corners are the rotated corners: top left, top right, bottom right, bottom left.
func (p Placement) Corners() [4]Point {
	corners := [4]Point{{p.X, p.Y}, {p.X + p.Width, p.Y}, {p.X + p.Width, p.Y + p.Height}, {p.X, p.Y + p.Height}}
	for i, c := range corners {
		corners[i] = rotateAround(c, p.Center(), p.Rotation)
	}
	return corners
}

// Bounds is the axis-aligned bounding box of the rotated frame.
func (p Placement) Bounds() Rect {
	if p.Rotation == 0 {
		return Rect{p.X, p.Y, p.Width, p.Height}
	}
	corners := p.Corners()
	r, _ := boundsOf(corners[:])
	return r
}

// imagePlacement is where the whole bitmap lies relative to its frame; the frame crops it.
func imagePlacement(frame Placement, crop ImageCrop, pixelWidth, pixelHeight int) Rect {
	pw, ph := float64(max(1, pixelWidth)), float64(max(1, pixelHeight))
	base := max(frame.Width/pw, frame.Height/ph)
	if crop.Fit == FitContain {
		base = min(frame.Width/pw, frame.Height/ph)
	}
	scale := base * max(0.1, crop.Zoom)
	w, h := pw*scale, ph*scale
	unit := func(v float64) float64 { return max(0, min(1, v)) }
	return Rect{(frame.Width - w) * unit(crop.FocusX), (frame.Height - h) * unit(crop.FocusY), w, h}
}

// effectiveDpi is the print resolution of an image as placed.
func effectiveDpi(frame Placement, crop ImageCrop, pixelWidth, pixelHeight int) int {
	width := imagePlacement(frame, crop, pixelWidth, pixelHeight).Width
	if width <= 0 {
		return 0
	}
	return int(round(float64(pixelWidth) / (width / mmPerInch)))
}
