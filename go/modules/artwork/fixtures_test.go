package artwork_test

import (
	"encoding/json/v2"
	"os"
	"testing"

	"mpbuilder/modules/artwork"
	"mpbuilder/shared"
	"mpbuilder/testkit"
	"mpbuilder/wire"
)

func TestFixtures(t *testing.T) {
	testkit.RoundTrips(t, "artwork", map[string]testkit.Codec{
		"ArtworkError":          testkit.Of[wire.Sum[artwork.Error]](),
		"ArtworkOwner":          testkit.Of[artwork.Owner](),
		"ArtworkRevision":       testkit.Of[artwork.Revision](),
		"ArtworkSource":         testkit.Of[artwork.Source](),
		"ArtworkStatus":         testkit.Of[artwork.Status](),
		"ArtworkSubmissionView": testkit.Of[artwork.SubmissionView](),
		"AssetFileMetadata":     testkit.Of[artwork.AssetFileMetadata](),
		"CheckOutcome":          testkit.Of[artwork.CheckOutcome](),
		"ColorSpace":            testkit.Of[artwork.ColorSpace](),
		"ExtractedFileSpecs":    testkit.Of[artwork.ExtractedFileSpecs](),
		"FileUpload":            testkit.Of[artwork.FileUpload](),
		"PartNumber":            testkit.Of[artwork.PartNumber](),
		"PreflightCheckKind":    testkit.Of[artwork.PreflightCheckKind](),
		"PreflightReport":       testkit.Of[artwork.PreflightReport](),
		"ReceivedUpload":        testkit.Of[artwork.ReceivedUpload](),
		"StoredFile":            testkit.Of[artwork.StoredFile](),
		"UploadId":              testkit.Of[artwork.UploadId](),
		"UploadOwner":           testkit.Of[artwork.UploadOwner](),
		"UploadPurpose":         testkit.Of[artwork.UploadPurpose](),
		"UploadTarget":          testkit.Of[artwork.UploadTarget](),
		"UploadTicket":          testkit.Of[artwork.UploadTicket](),
	}, "PreflightRequirement")
}

func TestErrorMessages(t *testing.T) {
	testkit.Messages[artwork.Error](t, "artwork/ArtworkError.messages.json")
}

func TestPreflightRequirementFixture(t *testing.T) {
	defaults := []any{"CMYK", "Grayscale", "CMYKWithSpot"}
	for _, sample := range testkit.Samples(t, "artwork/PreflightRequirement.json") {
		r, err := wire.Decode[artwork.PreflightRequirement](sample)
		if err != nil {
			t.Fatal(err)
		}
		want := testkit.JSON(t, sample).(map[string]any)
		if len(want["allowedColorSpaces"].([]any)) == 0 {
			want["allowedColorSpaces"] = defaults
		}
		testkit.EqualJSON(t, "requirement", testkit.Encode(t, want), testkit.Encode(t, r))
	}
	minimal := []byte(`{"expectedTrimSize":{"width":"10","height":"20"},"requiredBleed":"3"}`)
	r, err := wire.Decode[artwork.PreflightRequirement](minimal)
	if err != nil {
		t.Fatal(err)
	}
	testkit.Equal(t, artwork.NewPreflightRequirement(shared.Dim(10, 20), shared.UncheckedNonNegativeMm(shared.Dec(3))), r)
}

func TestMissingFieldsTakeTheirDefaults(t *testing.T) {
	revision := `{"revisionNumber":1,"file":{"fileName":"a.pdf","original":{"key":"a/b","format":"pdf","size":1,"sha256":"` +
		string(shared.Sha256Of(nil)) + `"}},"extractedSpecs":{"resolutionDpi":300,"trimSize":{"width":"1","height":"1"},"bleed":"0",
		"colorSpace":"RGB","pageCount":1,"fontsEmbedded":true},"uploadedAt":"2026-01-01T00:00:00Z"}`
	v, err := wire.Decode[artwork.SubmissionView]([]byte(`{"id":"a","owner":{"OrderLineRef":{"orderId":"o","lineIndex":0}},
		"componentKey":"main","versionIndex":1,"status":{"Uploaded":{}},"latestRevision":` + revision + `,"revisionCount":1}`))
	if err != nil {
		t.Fatal(err)
	}
	if v.CreatedAt.String() != "1970-01-01T00:00:00Z" || v.Source.V != (artwork.CustomerUpload{}) {
		t.Errorf("createdAt %s, source %v", v.CreatedAt, v.Source)
	}
	if all := v.AllRevisions(); len(all) != 1 || all[0].File.FileName != "a.pdf" {
		t.Errorf("revisions %v", all)
	}
}

func TestDemoSubmissionsRoundTrip(t *testing.T) {
	b, err := os.ReadFile("../../demodata/data/artwork-submissions.json")
	if err != nil {
		t.Fatal(err)
	}
	subs, err := wire.Decode[[]*artwork.Submission](b)
	if err != nil {
		t.Fatal(err)
	}
	testkit.EqualJSON(t, "submissions", b, testkit.Encode(t, subs))
	if json.Unmarshal([]byte(`{"revisions":[]}`), &artwork.Submission{}) == nil {
		t.Error("a submission without revisions was accepted")
	}
}

func TestUploadParts(t *testing.T) {
	parts := artwork.UploadParts{Total: 10, PartSize: 4}
	for n, want := range []struct {
		size   shared.ByteSize
		exists bool
		last   bool
	}{{4, true, false}, {4, true, false}, {2, true, true}, {0, false, false}} {
		size, exists := parts.SizeOf(artwork.PartNumber(n))
		if size != want.size || exists != want.exists || parts.IsLast(artwork.PartNumber(n)) != want.last {
			t.Errorf("part %d: size %d, exists %t", n, size, exists)
		}
	}
	if parts.OffsetOf(2) != 8 {
		t.Error(parts.OffsetOf(2))
	}
	for want, p := range map[int]artwork.UploadParts{
		3: parts, 2: {Total: 8, PartSize: 4}, 1: {Total: 1, PartSize: 8 * shared.MiB}, 13: {Total: 100 * shared.MiB, PartSize: 8 * shared.MiB},
	} {
		if p.Count() != want {
			t.Errorf("%v has %d parts, want %d", p, p.Count(), want)
		}
	}
}

func TestParsing(t *testing.T) {
	if n, err := artwork.ParsePartNumber("12"); n != 12 || err != nil {
		t.Error(n, err)
	}
	for _, raw := range []string{"-1", "+1", "x", "", "2147483648", "1_0"} {
		if _, err := artwork.ParsePartNumber(raw); err == nil || err.Error() != "Invalid part number: '"+raw+"'" {
			t.Errorf("%q: %v", raw, err)
		}
	}
	for _, raw := range []string{"", "upl_1", "upl_0123456789ABCDEF0123456789abcdef", "upl_0123456789abcdef0123456789abcdef0"} {
		if _, err := artwork.NewUploadId(raw); err == nil || err.Error() != "Invalid upload id: '"+raw+"'" {
			t.Errorf("%q: %v", raw, err)
		}
	}
	a, b := artwork.RandomUploadId(), artwork.RandomUploadId()
	if _, err := artwork.NewUploadId(string(a)); err != nil || a == b {
		t.Error(a, b, err)
	}
}

func TestStagedKeysAreRecognisedInAnyCase(t *testing.T) {
	for key, want := range map[shared.BlobKey]bool{
		"staging/upl_1": true, "Staging/upl_1.part0": true, "STAGING/x": true, "staging": true,
		"artwork/staging/x": false, "stagingx/y": false,
	} {
		if artwork.IsStaged(key) != want {
			t.Errorf("%s: %t", key, !want)
		}
	}
}

func TestDefaultPolicy(t *testing.T) {
	p := artwork.DefaultStoragePolicy()
	for _, c := range []struct {
		purpose  artwork.UploadPurpose
		uploader artwork.Uploader
		want     shared.ByteSize
	}{
		{artwork.PurposeOriginal, artwork.UploaderStandard, 50 * shared.MiB},
		{artwork.PurposeOriginal, artwork.UploaderB2b, 100 * shared.MiB},
		{artwork.PurposeOriginal, artwork.UploaderStaff, 100 * shared.MiB},
		{artwork.PurposeDesignAsset, artwork.UploaderB2b, 100 * shared.MiB},
		{artwork.PurposePreview, artwork.UploaderStaff, 2 * shared.MiB},
	} {
		if got := p.MaxFileBytes(c.purpose, c.uploader); got != c.want {
			t.Errorf("%s by %s: %s", c.purpose, c.uploader, got)
		}
	}
	if n, capped := p.RevisionCap(artwork.UploaderB2b); n != 25 || !capped {
		t.Error(n, capped)
	}
	if _, capped := p.RevisionCap(artwork.UploaderStaff); capped {
		t.Error("staff are capped")
	}
	for purpose, formats := range map[artwork.UploadPurpose][]shared.FileFormat{
		artwork.PurposeOriginal: p.AllowedFormats, artwork.PurposePreview: p.PreviewFormats, artwork.PurposeDesignAsset: p.PreviewFormats,
	} {
		size := shared.MiB
		testkit.Equal(t, shared.ContentRules{AllowedFormats: formats, MaxSize: size, DeclaredSize: &size, MaxSvgSize: 5 * shared.MiB},
			p.ContentRules(purpose, size))
	}
	if p.UploadPartSize < shared.SniffBytes {
		t.Error("the first part is too small to detect the format")
	}
}
