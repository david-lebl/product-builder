package design_test

import (
	"fmt"
	"math"
	"slices"
	"strings"
	"testing"

	"mpbuilder/modules/design"
	"mpbuilder/shared"
	"mpbuilder/testkit"
	"mpbuilder/wire"
)

func TestFormatBoxes(t *testing.T) {
	f := design.PresetFormat(design.WallCalendar)
	testkit.Equal(t, design.Rect{X: -3, Y: -3, Width: 216, Height: 303}, f.BleedBox())
	// The 10 mm binding is deeper than the 8 mm safe margin.
	testkit.Equal(t, design.Rect{X: 8, Y: 10, Width: 194, Height: 279}, f.SafeBox())
	for edge, want := range map[design.BindingEdge][2]design.Rect{
		design.BindingTop:    {{X: 8, Y: 10, Width: 194, Height: 279}, {X: -3, Y: -3, Width: 216, Height: 13}},
		design.BindingBottom: {{X: 8, Y: 8, Width: 194, Height: 279}, {X: -3, Y: 287, Width: 216, Height: 13}},
		design.BindingLeft:   {{X: 10, Y: 8, Width: 192, Height: 281}, {X: -3, Y: -3, Width: 13, Height: 303}},
		design.BindingRight:  {{X: 8, Y: 8, Width: 192, Height: 281}, {X: 200, Y: -3, Width: 13, Height: 303}},
	} {
		f.Binding = &design.BindingGuide{Edge: edge, DepthMm: 10}
		testkit.Equal(t, want, [2]design.Rect{f.SafeBox(), *f.BindingZone()})
	}
}

func TestKindForCategory(t *testing.T) {
	for id, want := range map[string]design.ProductKind{
		"cat-business-cards": design.BusinessCard,
		"cat-calendars":      design.WallCalendar,
		"cat-roll-ups":       design.Poster,
		"CAT-Stickers":       design.Sticker,
		"cat-cups":           design.CustomProduct,
	} {
		if got := design.KindForCategory(id, 0); got != want {
			t.Errorf("%s: %s", id, got)
		}
	}
	if got := design.KindForCategory("cat-cups", 3); got != design.PhotoBook {
		t.Errorf("three pages: %s", got)
	}
}

func TestBlankDocuments(t *testing.T) {
	for _, kind := range design.ProductKinds {
		d := design.Blank(kind, 0)
		if problems := d.Validate(); len(problems) > 0 || !d.PagePolicy.Allows(len(d.Pages)) {
			t.Errorf("%s: %q", kind, problems)
		}
	}
	for _, c := range []struct {
		kind         design.ProductKind
		pages, count int
		policy       design.PagePolicy
		roles        string
	}{
		{design.Flyer, 0, 1, design.PagePolicy{MinPages: 1, MaxPages: 2, Step: 1}, "Single"},
		{design.Flyer, 9, 2, design.PagePolicy{MinPages: 1, MaxPages: 2, Step: 1}, "Front Back"},
		{design.CustomProduct, 3, 3, design.PagePolicy{MinPages: 1, MaxPages: 100, Step: 1}, "Cover Inner Inner"},
		{design.PhotoBook, 14, 14, design.PagePolicy{MinPages: 12, MaxPages: 60, Step: 2}, "Cover Inner"},
		// A configured page count outside the steps is fixed.
		{design.PhotoBook, 15, 15, design.PagePolicy{MinPages: 15, MaxPages: 15, Step: 1}, "Cover Inner"},
	} {
		d := design.Blank(c.kind, c.pages)
		var roles []string
		for _, p := range d.Pages {
			roles = append(roles, p.Role.CaseName())
		}
		if len(d.Pages) != c.count || d.PagePolicy != c.policy || !strings.HasPrefix(strings.Join(roles, " "), c.roles) {
			t.Errorf("%s %d: %v %v", c.kind, c.pages, d.PagePolicy, roles)
		}
	}
}

func TestTemplatesAreValid(t *testing.T) {
	for i, d := range templates(t) {
		if problems := d.Validate(); len(problems) > 0 {
			t.Errorf("template %d: %q", i, problems)
		}
	}
}

func text(content string, sizePt float64) design.Text {
	style := design.DefaultTextStyle()
	style.SizePt = sizePt
	return design.Text{Text: content, Style: style}
}

func element(id string, x, y, width, height float64, content design.ElementContentCase) design.Element {
	return design.NewElement(design.ElementId(id), design.Placement{X: x, Y: y, Width: width, Height: height}, content)
}

func photo(id design.AssetId, width, height int) design.ImageAsset {
	return design.ImageAsset{
		Id: id, FileName: "photo.jpg", MimeType: "image/jpeg", PixelWidth: width, PixelHeight: height, SizeBytes: 1000,
		Storage: wire.Of[design.AssetStorageCase](design.DeviceOnly{}),
	}
}

func onPage(kind design.ProductKind, elements ...design.Element) design.Document {
	d := design.Blank(kind, 0)
	d.Pages[0].Elements = elements
	return d
}

func withCut(shape design.CutShapeCase) design.Document {
	d := design.Blank(design.Sticker, 0)
	d.Format.Cut.Shape = wire.Of(shape)
	return d
}

func contourOf(points ...design.Point) design.VectorPath {
	var segments []design.PathSegment
	for _, p := range points[1:] {
		segments = append(segments, wire.Of[design.PathSegmentCase](design.LineTo{To: p}))
	}
	return design.VectorPath{Contours: []design.VectorContour{{Start: points[0], Segments: segments}}}
}

func TestValidation(t *testing.T) {
	nan, inf := math.NaN(), math.Inf(1)
	change := func(f func(*design.Document)) design.Document {
		d := onPage(design.Flyer, element("e", 0, 0, 10, 10, design.Shape{Kind: design.ShapeLine, Fill: wire.Of[design.FillCase](design.NoFill{})}))
		f(&d)
		return d
	}
	content := func(c design.ElementContentCase) design.Document {
		return change(func(d *design.Document) { d.Pages[0].Elements[0].Content = wire.Of(c) })
	}
	contour := func(f func(*design.AutoContour)) design.Document {
		c := design.NewAutoContour(design.VectorPath{})
		f(&c)
		return withCut(c)
	}
	cases := []struct {
		doc  design.Document
		want string
	}{
		{change(func(*design.Document) {}), ""},
		{change(func(d *design.Document) { d.FormatVersion = 2 }), "Unsupported format version 2"},
		{change(func(d *design.Document) { d.Format.TrimWidthMm = 0 }), "Trim width out of range"},
		{change(func(d *design.Document) { d.Format.TrimWidthMm = 3000 }), ""},
		{change(func(d *design.Document) { d.Format.TrimWidthMm = 3000.1 }), "Trim width out of range"},
		{change(func(d *design.Document) { d.Format.TrimHeightMm = nan }), "Trim height out of range"},
		{change(func(d *design.Document) { d.Format.BleedMm = 25.5 }), "Bleed out of range"},
		{change(func(d *design.Document) { d.Format.SafeMarginMm = -1 }), "Safe margin out of range"},
		{change(func(d *design.Document) { d.PagePolicy.Step = 0 }), "Invalid page policy"},
		{change(func(d *design.Document) { d.PagePolicy.MaxPages = 201 }), "Invalid page policy"},
		{change(func(d *design.Document) { d.Pages = nil }), "A design needs at least one page"},
		{change(func(d *design.Document) { d.Pages = pages(200) }), ""},
		{change(func(d *design.Document) { d.Pages = pages(201) }), "At most 200 pages"},
		{change(func(d *design.Document) { d.Pages = append(d.Pages, design.NewPage("page-1", design.BackPage{})) }), "Duplicate page ids"},
		{change(func(d *design.Document) { d.Assets = photos(1001) }), "At most 1000 images"},
		{change(func(d *design.Document) { d.Assets = append(photos(1), photos(1)...) }), "Duplicate asset ids"},
		{change(func(d *design.Document) {
			d.Pages = append(d.Pages, design.NewPage("page-2", design.BackPage{}, d.Pages[0].Elements[0]))
		}), "Duplicate element ids"},
		{change(func(d *design.Document) { d.Pages[0].Elements = elements(300) }), ""},
		{change(func(d *design.Document) { d.Pages[0].Elements = elements(301) }), "Page page-1 has more than 300 elements"},
		{change(func(d *design.Document) { d.Pages[0].Elements[0].Frame.Width = 0 }), "Element e has an invalid frame"},
		{change(func(d *design.Document) { d.Pages[0].Elements[0].Frame.Rotation = inf }), "Element e has an invalid frame"},
		{change(func(d *design.Document) { d.Pages[0].Elements[0].Opacity = 1.1 }), "Element e opacity out of range"},
		{content(text(strings.Repeat("ž", 5000), 10)), ""},
		{content(text(strings.Repeat("ž", 5001), 10)), "Element e text too long"},
		{content(text(strings.Repeat("🙂", 2501), 10)), "Element e text too long"},
		{content(text("a", 0)), "Element e font size out of range"},
		{content(design.Text{Style: design.TextStyle{SizePt: 1, FontKey: "comic"}}), "Element e uses unknown font 'comic'"},
		{content(design.NewImage(nil)), ""},
		{content(design.NewImage(shared.Ptr[design.AssetId]("gone"))), "Element e references missing image gone"},
		{content(design.Image{Crop: design.ImageCrop{Zoom: 0.05}}), "Element e zoom out of range"},
		{content(design.Calendar{Spec: design.NewCalendarSpec(2027, 13)}), "Element e has an invalid calendar month"},
		{content(design.Calendar{Spec: design.NewCalendarSpec(1899, 1)}), "Element e has an invalid calendar month"},
		{content(design.Calendar{Spec: design.CalendarSpec{Year: 2027, Month: 1}}), "Element e uses unknown font ''"},

		{withCut(design.RectangleCut{CornerRadiusMm: -2}), "Cut corner radius must be non-negative"},
		{withCut(design.PolygonCut{Sides: 2}), "Cut polygon sides out of range"},
		{withCut(design.PolygonCut{Sides: 32, CornerRadiusMm: inf}), "Cut polygon corner radius must be non-negative"},
		{withCut(design.StarCut{Points: 33, InnerRatio: 0.5}), "Cut star points out of range"},
		{withCut(design.StarCut{Points: 5, InnerRatio: 1.5}), "Cut star inner ratio out of range"},
		{withCut(design.ScallopedBadgeCut{Scallops: 3}), "Cut badge scallops out of range"},
		{contour(func(*design.AutoContour) {}), ""},
		{contour(func(c *design.AutoContour) { c.OffsetMm = 31 }), "Auto-contour offset out of range"},
		{contour(func(c *design.AutoContour) { c.SmoothingMm = 0 }), "Auto-contour smoothing out of range"},
		{contour(func(c *design.AutoContour) { c.BridgeGapsMm = nan }), "Auto-contour gap bridge out of range"},
		{contour(func(c *design.AutoContour) { c.CachedPath.Contours = make([]design.VectorContour, 201) }), "At most 200 cut contours"},
		{contour(func(c *design.AutoContour) { c.CachedPath = contourOf(make([]design.Point, 5001)...) }), ""},
		{contour(func(c *design.AutoContour) { c.CachedPath = contourOf(make([]design.Point, 5002)...) }), "At most 5000 cut segments"},
		{contour(func(c *design.AutoContour) { c.CachedPath = contourOf(design.Point{X: nan}, design.Point{X: 1}) }), "Auto-contour contains non-finite coordinates"},
	}
	for i, c := range cases {
		if got := strings.Join(c.doc.Validate(), "; "); got != c.want {
			t.Errorf("case %d: want %q, got %q", i, c.want, got)
		}
	}
	cut := design.Blank(design.Sticker, 0)
	cut.Format.Cut.BackingPaddingMm = 51
	testkit.Equal(t, []string{"Cut backing padding out of range"}, cut.Validate())
	curve := design.VectorPath{Contours: []design.VectorContour{{Segments: []design.PathSegment{
		wire.Of[design.PathSegmentCase](design.CubicTo{C2: design.Point{Y: inf}}),
	}}}}
	testkit.Equal(t, []string{"Auto-contour contains non-finite coordinates"}, new(withCut(design.NewAutoContour(curve))).Validate())
}

func pages(n int) []design.Page {
	out := make([]design.Page, n)
	for i := range out {
		out[i] = design.NewPage(design.PageId(fmt.Sprint("p", i)), design.InnerPage{})
	}
	return out
}

func photos(n int) []design.ImageAsset {
	out := make([]design.ImageAsset, n)
	for i := range out {
		out[i] = photo(design.AssetId(fmt.Sprint("a", i)), 1, 1)
	}
	return out
}

func elements(n int) []design.Element {
	out := make([]design.Element, n)
	for i := range out {
		out[i] = element(fmt.Sprint("e", i), 0, 0, 1, 1, design.NewImage(nil))
	}
	return out
}

// issues renders issues as "element severity kind", with "-" for the page.
func issues(d design.Document, uploads bool) []string {
	var out []string
	for _, i := range design.Preflight(&d, uploads) {
		id := design.ElementId("-")
		if i.ElementId != nil {
			id = *i.ElementId
		}
		out = append(out, fmt.Sprintf("%s %s %s", id, i.Severity, wire.CaseName(i.Kind.V)))
	}
	return out
}

func TestPreflightOfElements(t *testing.T) {
	asset := shared.Ptr[design.AssetId]("low")
	black := design.Shape{Kind: design.ShapeRectangle, Fill: wire.Of[design.FillCase](design.SolidFill{Color: design.Black})}
	d := onPage(design.Flyer,
		element("slot", 10, 10, 50, 40, design.NewImage(nil)),
		element("blurry", 10, 60, 120, 90, design.NewImage(asset)),
		element("soft", 10, 60, 48, 36, design.NewImage(asset)),
		element("gone", 10, 60, 40, 30, design.NewImage(shared.Ptr[design.AssetId]("gone"))),
		element("tiny", 1, 160, 100, 20, text("Hello", 5)),
		element("empty", 20, 160, 100, 20, text(" \n", 10)),
		element("short", 0, 190, 148, 20, black),
		element("bleeding", -3, 190, 154, 23, black),
		element("inner", 20, 20, 20, 20, black),
		element("outside", 200, 20, 20, 20, text("not printed", 10)),
	)
	d.Assets = []design.ImageAsset{photo("low", 400, 300)}
	want := []string{
		"slot Warning EmptyPhotoSlot",
		"blurry Error VeryLowResolution",
		"soft Warning LowResolution",
		"gone Error MissingImage",
		"tiny Warning TextTooSmall", "tiny Warning OutsideSafeArea",
		"empty Info EmptyText",
		"short Warning ExtendToBleed",
	}
	testkit.Equal(t, want, issues(d, false))
	if got := issues(d, true); !slices.Contains(got, "blurry Info NotUploaded") {
		t.Errorf("upload state is missing: %q", got)
	}
	// 400 px on 120 mm.
	if dpi := d.MinimumDpi(); dpi == nil || *dpi != 85 {
		t.Errorf("minimum dpi %v", dpi)
	}
	if dpi := new(design.Blank(design.Flyer, 0)).MinimumDpi(); dpi != nil {
		t.Errorf("a blank page has %d dpi", *dpi)
	}
}

func TestPreflightOfBinding(t *testing.T) {
	d := onPage(design.WallCalendar,
		element("title", 20, 5, 100, 10, text("2027", 20)),
		element("month", 20, 50, 100, 100, design.Calendar{Spec: design.NewCalendarSpec(2027, 1)}),
	)
	testkit.Equal(t, []string{"title Warning OutsideSafeArea", "title Warning InBindingZone"}, issues(d, false))
}

func TestPreflightOfCutLines(t *testing.T) {
	testkit.Equal(t, []string{"- Error EmptyCutPath"}, issues(withCut(design.NewAutoContour(design.VectorPath{})), false))

	square := func(x float64) design.VectorContour {
		return contourOf(design.Point{X: x, Y: 25}, design.Point{X: x + 25, Y: 25}, design.Point{X: x + 25, Y: 50}, design.Point{X: x, Y: 50}, design.Point{X: x, Y: 25}).Contours[0]
	}
	apart := withCut(design.NewAutoContour(design.VectorPath{Contours: []design.VectorContour{square(5), square(50)}}))
	found := design.Preflight(&apart, false)
	if len(found) != 1 || found[0].Kind.V != (design.DisconnectedCutIslands{Count: 2}) || found[0].PageId != "page-1" {
		t.Errorf("islands: %+v", found)
	}
	apart.Format.Cut.Kind = design.KissCut
	if got := issues(apart, false); len(got) > 0 {
		t.Errorf("a kiss-cut keeps its islands on the backing, got %q", got)
	}
	testkit.Equal(t, []string{"- Warning SharpCutCorners"}, issues(withCut(design.StarCut{Points: 8, InnerRatio: 0.2}), false))
}

func TestSafeAreaFollowsTheCutLine(t *testing.T) {
	// Both lie within the safe rectangle of the 80 mm sticker, but its cut line is a circle.
	d := onPage(design.Sticker,
		element("corner", 5, 5, 12, 8, text("Hi", 10)),
		element("center", 25, 35, 30, 10, text("Ok", 10)),
		// Inside the circle, but closer to it than the 3 mm margin.
		element("edge", 2, 38, 10, 4, text("Near", 10)),
	)
	testkit.Equal(t, []string{"corner Warning OutsideSafeArea", "edge Warning OutsideSafeArea"}, issues(d, false))
}
