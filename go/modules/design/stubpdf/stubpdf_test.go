package stubpdf

import (
	"bytes"
	"encoding/json/v2"
	"testing"

	"mpbuilder/modules/design"
	"mpbuilder/shared"
	"mpbuilder/testkit"
)

func sample[T any](t *testing.T, file string, i int) (v T) {
	t.Helper()
	if err := json.Unmarshal(testkit.Samples(t, "design/"+file)[i], &v); err != nil {
		t.Fatal(err)
	}
	return v
}

func render(t *testing.T, req design.RenderRequest) []design.RenderedPdfFile {
	t.Helper()
	files, err := Renderer{}.Render(t.Context(), req)
	if err != nil {
		t.Fatal(err)
	}
	return files
}

func TestFilesMatchTheRecordedOnes(t *testing.T) {
	snapshot := sample[design.Snapshot](t, "DesignSnapshot.json", 0)
	asset := sample[design.AssetRecord](t, "DesignAssetRecord.json", 0)
	recorded := 0
	for _, profile := range []design.ProductionProfileId{design.ProfileRasterLink, design.ProfileGoSignSplit} {
		for _, got := range render(t, design.RenderRequest{
			Snapshot: &snapshot, Profile: design.FindProductionProfile(profile),
			Assets: map[design.AssetId]design.AssetRecord{asset.Id: asset},
		}) {
			want := sample[design.ProductionFile](t, "ProductionFile.json", recorded)
			recorded++
			if got.Role != want.Role || got.FileName != want.FileName || len(got.Bytes) != int(want.Size) ||
				shared.Sha256Of(got.Bytes) != want.Sha256 {
				t.Errorf("%s %s has %d bytes, want %+v\n%s", got.Role, got.FileName, len(got.Bytes), want, got.Bytes)
			}
		}
	}
	if recorded != 3 {
		t.Errorf("rendered %d files", recorded)
	}
}

func TestRequestChangesTheFile(t *testing.T) {
	snapshot := sample[design.Snapshot](t, "DesignSnapshot.json", 0)
	req := design.RenderRequest{Snapshot: &snapshot, Profile: design.FindProductionProfile(design.ProfileRasterLink)}
	plain := render(t, req)[0].Bytes
	req.IncludeWhiteUnderprint = true
	if white := render(t, req)[0].Bytes; !bytes.Contains(white, []byte("White underprint: true")) || bytes.Equal(white, plain) {
		t.Errorf("%s", white)
	}
}
