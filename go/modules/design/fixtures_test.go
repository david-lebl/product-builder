package design_test

import (
	"encoding/json/v2"
	"strings"
	"testing"

	"mpbuilder/modules/design"
	"mpbuilder/shared"
	"mpbuilder/testkit"
	"mpbuilder/wire"
)

func TestFixtures(t *testing.T) {
	testkit.RoundTrips(t, "design", map[string]testkit.Codec{
		"AssetId":                testkit.Of[design.AssetId](),
		"AssetStorage":           testkit.Of[design.AssetStorage](),
		"BindingEdge":            testkit.Of[design.BindingEdge](),
		"BindingGuide":           testkit.Of[design.BindingGuide](),
		"BorderFill":             testkit.Of[design.BorderFill](),
		"CalendarSpec":           testkit.Of[design.CalendarSpec](),
		"ClipartKind":            testkit.Of[design.ClipartKind](),
		"CmykPreview":            testkit.Of[design.CmykPreview](),
		"ColorProfile":           testkit.Of[design.ColorProfile](),
		"ContourSource":          testkit.Of[design.ContourSource](),
		"CutKind":                testkit.Of[design.CutKind](),
		"CutRole":                testkit.Of[design.CutRole](),
		"CutShape":               testkit.Of[design.CutShape](),
		"CutSpec":                testkit.Of[design.CutSpec](),
		"DesignAssetRecord":      testkit.Of[design.AssetRecord](),
		"DesignColor":            testkit.Of[design.Color](),
		"DesignDocument":         testkit.Of[design.Document](),
		"DesignElement":          testkit.Of[design.Element](),
		"DesignError":            testkit.Of[wire.Sum[design.Error]](),
		"DesignFormat":           testkit.Of[design.Format](),
		"DesignPage":             testkit.Of[design.Page](),
		"DesignProductKind":      testkit.Of[design.ProductKind](),
		"DesignProject":          testkit.Of[design.Project](),
		"DesignSnapshot":         testkit.Of[design.Snapshot](),
		"DesignStatus":           testkit.Of[design.Status](),
		"DesignSummary":          testkit.Of[design.Summary](),
		"ElementContent":         testkit.Of[design.ElementContent](),
		"ElementId":              testkit.Of[design.ElementId](),
		"Fill":                   testkit.Of[design.Fill](),
		"HolidaySet":             testkit.Of[design.HolidaySet](),
		"ImageAsset":             testkit.Of[design.ImageAsset](),
		"ImageCrop":              testkit.Of[design.ImageCrop](),
		"ImageFilter":            testkit.Of[design.ImageFilter](),
		"ImageFit":               testkit.Of[design.ImageFit](),
		"IssueKind":              testkit.Of[design.IssueKind](),
		"IssueSeverity":          testkit.Of[design.IssueSeverity](),
		"OutputPackaging":        testkit.Of[design.OutputPackaging](),
		"PageId":                 testkit.Of[design.PageId](),
		"PagePolicy":             testkit.Of[design.PagePolicy](),
		"PageRole":               testkit.Of[design.PageRole](),
		"PathSegment":            testkit.Of[design.PathSegment](),
		"PdfStandard":            testkit.Of[design.PdfStandard](),
		"Placement":              testkit.Of[design.Placement](),
		"Point":                  testkit.Of[design.Point](),
		"ProductBinding":         testkit.Of[design.ProductBinding](),
		"ProductionFile":         testkit.Of[design.ProductionFile](),
		"ProductionFileRole":     testkit.Of[design.ProductionFileRole](),
		"ProductionMarks":        testkit.Of[design.ProductionMarks](),
		"ProductionOutput":       testkit.Of[design.ProductionOutput](),
		"ProductionOutputId":     testkit.Of[design.ProductionOutputId](),
		"ProductionOutputStatus": testkit.Of[design.ProductionOutputStatus](),
		"ProductionProfile":      testkit.Of[design.ProductionProfile](),
		"ProductionProfileId":    testkit.Of[design.ProductionProfileId](),
		"RipProvider":            testkit.Of[design.RipProvider](),
		"ShapeKind":              testkit.Of[design.ShapeKind](),
		"SpecialInkRole":         testkit.Of[design.SpecialInkRole](),
		"SpotLayerSpec":          testkit.Of[design.SpotLayerSpec](),
		"Stroke":                 testkit.Of[design.Stroke](),
		"StrokeDash":             testkit.Of[design.StrokeDash](),
		"TextHAlign":             testkit.Of[design.TextHAlign](),
		"TextStyle":              testkit.Of[design.TextStyle](),
		"TextVAlign":             testkit.Of[design.TextVAlign](),
		"VectorContour":          testkit.Of[design.VectorContour](),
		"VectorPath":             testkit.Of[design.VectorPath](),
		"WeekStart":              testkit.Of[design.WeekStart](),
	})
}

func TestErrorMessages(t *testing.T) {
	testkit.Messages[design.Error](t, "design/DesignError.messages.json")
}

func TestBuiltInProfilesMatchTheRecordedOnes(t *testing.T) {
	recorded := testkit.Samples(t, "design/ProductionProfile.json")
	for i, p := range design.ProductionProfiles() {
		testkit.EqualJSON(t, string(p.Id), recorded[i], testkit.Encode(t, p))
	}
}

func TestMissingFieldsTakeTheirDefaults(t *testing.T) {
	check := func(name string, decode func([]byte) (any, error), in, want string) {
		t.Helper()
		v, err := decode([]byte(in))
		if err != nil {
			t.Errorf("%s: %v", name, err)
			return
		}
		testkit.EqualJSON(t, name, []byte(want), testkit.Encode(t, v))
	}
	const style = `{"fontKey":"inter","sizePt":12,"weight":400,"italic":false,"color":"#1f2937","align":"Left",
		"verticalAlign":"Top","lineHeight":1.25,"letterSpacingEm":0,"uppercase":false,"underline":false}`
	check("element", decoder[design.Element](), `{"id":"e","frame":{"x":0,"y":0,"width":1,"height":1},"content":{"Text":{"text":"","style":{}}}}`,
		`{"id":"e","frame":{"x":0,"y":0,"width":1,"height":1,"rotation":0},"opacity":1,"locked":false,"content":{"Text":{"text":"","style":`+style+`}}}`)
	check("image", decoder[design.ElementContent](), `{"Image":{"stroke":{"color":"#ABC","widthMm":1}}}`,
		`{"Image":{"crop":{"fit":"Cover","zoom":1,"focusX":0.5,"focusY":0.5},"cornerRadiusMm":0,"filter":"Original",
		  "stroke":{"color":"#aabbcc","widthMm":1,"dash":"Solid"}}}`)
	check("shape", decoder[design.ElementContent](), `{"Shape":{"kind":"Line","fill":{"NoFill":{}}}}`,
		`{"Shape":{"kind":"Line","fill":{"NoFill":{}},"cornerRadiusMm":0}}`)
	check("calendar", decoder[design.CalendarSpec](), `{"year":2027,"month":2}`,
		`{"year":2027,"month":2,"language":"En","weekStart":"Monday","holidays":"NoHolidays","showHeader":true,"showWeekdays":true,
		  "showWeekNumbers":false,"showGrid":false,"fontKey":"inter","textColor":"#1f2937","weekendColor":"#dc2626",
		  "headerColor":"#1f2937","mutedColor":"#9ca3af"}`)
	check("page", decoder[design.Page](), `{"id":"p","role":{"Single":{}}}`,
		`{"id":"p","role":{"Single":{}},"background":{"Solid":{"color":"#ffffff"}},"elements":[]}`)
	check("format", decoder[design.Format](), `{"trimWidthMm":1,"trimHeightMm":2,"cut":{}}`,
		`{"trimWidthMm":1,"trimHeightMm":2,"bleedMm":3,"safeMarginMm":4,
		  "cut":{"kind":"ThruCut","shape":{"Rectangle":{"cornerRadiusMm":0}},"borderFill":{"Material":{}},"backingPaddingMm":4}}`)
	check("polygon", decoder[design.CutShape](), `{"Polygon":{}}`, `{"Polygon":{"sides":6,"cornerRadiusMm":0}}`)
	check("star", decoder[design.CutShape](), `{"Star":{}}`, `{"Star":{"points":5,"innerRatio":0.5}}`)
	check("badge", decoder[design.CutShape](), `{"ScallopedBadge":{}}`, `{"ScallopedBadge":{"scallops":12}}`)
	check("contour", decoder[design.CutShape](), `{"AutoContour":{}}`,
		`{"AutoContour":{"source":{"WholePage":{}},"offsetMm":2.5,"smoothingMm":0.25,"bridgeGapsMm":2,"includeHoles":false,"cachedPath":{"contours":[]}}}`)
	check("policy", decoder[design.PagePolicy](), `{"minPages":1,"maxPages":2}`, `{"minPages":1,"maxPages":2,"step":1}`)
	check("asset", decoder[design.ImageAsset](), `{"id":"a","fileName":"","mimeType":"","pixelWidth":1,"pixelHeight":1,"sizeBytes":1}`,
		`{"id":"a","fileName":"","mimeType":"","pixelWidth":1,"pixelHeight":1,"sizeBytes":1,"storage":{"DeviceOnly":{}}}`)
	check("spot", decoder[design.SpotLayerSpec](), `{"spotColorName":"a","layerName":"b","previewCmyk":{"c":0,"m":0,"y":0,"k":0}}`,
		`{"spotColorName":"a","layerName":"b","previewCmyk":{"c":0,"m":0,"y":0,"k":0},"strokeWidthPt":0.25,"overprint":true,"chokeMm":0}`)
}

func decoder[T any]() func([]byte) (any, error) {
	return func(b []byte) (any, error) { return wire.Decode[T](b) }
}

func TestMalformedValuesAreRefused(t *testing.T) {
	for name, decode := range map[string]func() error{
		"colour name":        func() error { _, err := wire.Decode[design.Color]([]byte(`"purple"`)); return err },
		"incomplete doc":     func() error { _, err := wire.Decode[design.Document]([]byte(`{"formatVersion":1}`)); return err },
		"bare status":        func() error { _, err := wire.Decode[design.Status]([]byte(`"Draft"`)); return err },
		"null default field": func() error { _, err := wire.Decode[design.ImageCrop]([]byte(`{"zoom":null}`)); return err },
		"path as an id":      func() error { _, err := wire.Decode[design.AssetId]([]byte(`"../etc"`)); return err },
	} {
		if decode() == nil {
			t.Errorf("%s was accepted", name)
		}
	}
}

func TestIds(t *testing.T) {
	valid := map[string]design.ElementId{
		"  el-1 ":               "el-1",
		"Žluťoučký_1.b":         "Žluťoučký_1.b",
		strings.Repeat("x", 64): design.ElementId(strings.Repeat("x", 64)),
	}
	for raw, want := range valid {
		if got, err := design.NewElementId(raw); err != nil || got != want {
			t.Errorf("%q: %q, %v", raw, got, err)
		}
	}
	invalid := map[string]string{
		"  ":                    "ElementId must not be empty",
		strings.Repeat("x", 65): "ElementId must be at most 64 characters",
		"a b":                   "ElementId may only contain letters, digits, '-', '_' and '.'",
		"𝒜":                     "ElementId may only contain letters, digits, '-', '_' and '.'",
	}
	for raw, want := range invalid {
		if _, err := design.NewElementId(raw); err == nil || err.Error() != want {
			t.Errorf("%q: %v", raw, err)
		}
	}
}

func TestColors(t *testing.T) {
	for raw, want := range map[string]design.Color{"#ABC": "#aabbcc", " #4F46E5 ": "#4f46e5"} {
		if got, err := design.NewColor(raw); err != nil || got != want {
			t.Errorf("%q: %q, %v", raw, got, err)
		}
	}
	for _, raw := range []string{"red", "#12345g", "#1234", "", "aabbcc"} {
		if c, err := design.NewColor(raw); err == nil {
			t.Errorf("%q became %q", raw, c)
		}
	}
}

func TestBlobFolders(t *testing.T) {
	sha := shared.Sha256Of([]byte("photo"))
	key, err := design.AssetKey(sha)
	if err != nil || key != shared.BlobKey("designs/assets/"+sha) || !design.IsAssetKey(key) || design.IsProductionKey(key) {
		t.Errorf("asset key %s, %v", key, err)
	}
	key, err = design.ProductionFileKey("ord-1", "out-1", design.FileCut)
	if err != nil || key != "production/ord-1/out-1/cut.pdf" || !design.IsProductionKey(key) || design.IsAssetKey(key) {
		t.Errorf("production key %s, %v", key, err)
	}
	if !design.IsProductionKey("Production/x") || design.IsProductionKey("productions/x") {
		t.Error("folders are compared as a whole, ignoring case")
	}
	if _, err := design.ProductionFileKey("ord 1", "out-1", design.FileCut); err == nil {
		t.Error("an order id with a space made a key")
	}
}

// templates are the editor's built-in designs.
func templates(t *testing.T) []design.Document {
	var docs []design.Document
	for _, sample := range testkit.Samples(t, "design/DesignDocument.json")[3:16] {
		var d design.Document
		if err := json.Unmarshal(sample, &d); err != nil {
			t.Fatal(err)
		}
		docs = append(docs, d)
	}
	return docs
}
