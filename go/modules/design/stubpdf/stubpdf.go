// Package stubpdf stands in for the PDF engine, which exists only on the JVM. Its files are valid one-page PDFs that
// describe the job as text.
package stubpdf

import (
	"bytes"
	"context"
	"fmt"
	"regexp"
	"strconv"
	"strings"
	"unicode/utf16"

	"mpbuilder/modules/design"
	"mpbuilder/shared"
)

type Renderer struct{}

var rolesOf = map[design.OutputPackaging][]design.ProductionFileRole{
	design.CombinedPdf:         {design.FileCombined},
	design.SeparatePrintAndCut: {design.FilePrint, design.FileCut},
	design.PrintOnly:           {design.FilePrint},
	design.CutOnly:             {design.FileCut},
}

func (Renderer) Render(_ context.Context, req design.RenderRequest) ([]design.RenderedPdfFile, error) {
	snapshot, profile := req.Snapshot, req.Profile
	format := snapshot.Document.Format
	description := []string{
		fmt.Sprintf("Snapshot: %s (design %s r%d)", snapshot.Id, snapshot.DesignId, snapshot.SourceRevision),
		fmt.Sprintf("Order: %s line %d (%s)", snapshot.OrderId, snapshot.LineIndex+1, snapshot.ComponentKey),
		fmt.Sprintf("Profile: %s [%s]", profile.Name, profile.RipProvider),
		fmt.Sprintf("Trim: %sx%s mm, Bleed: %s mm, Pages: %d", decimal(format.TrimWidthMm, 1),
			decimal(format.TrimHeightMm, 1), decimal(format.BleedMm, 1), len(snapshot.Document.Pages)),
		fmt.Sprintf("Assets: %d, White underprint: %t", len(req.Assets), req.IncludeWhiteUnderprint),
		"Cut: " + cutLayer(format.Cut, profile),
	}
	bleed := format.BleedBox()
	width, height := max(72, design.MmToPt(bleed.Width)), max(72, design.MmToPt(bleed.Height))
	base := fmt.Sprintf("%s-%s-%s", snapshot.OrderId, slug(snapshot.Name), profile.Id)

	roles := rolesOf[profile.Packaging]
	files := make([]design.RenderedPdfFile, len(roles))
	for i, role := range roles {
		name := base
		if len(roles) > 1 {
			name += "-" + role.Slug()
		}
		lines := append([]string{"Role: " + strings.ToUpper(role.Slug())}, description...)
		files[i] = design.RenderedPdfFile{
			Role:     role,
			FileName: shared.NonEmptyString(name + ".pdf"),
			Bytes:    minimalPdf(fmt.Sprintf("%s (%s)", profile.Name, role.Slug()), lines, width, height),
		}
	}
	return files, nil
}

func cutLayer(cut *design.CutSpec, profile *design.ProductionProfile) string {
	if cut == nil {
		return "none"
	}
	layer := "none"
	if spec, ok := profile.CutMappings[design.CutRole(cut.Kind)]; ok {
		layer = spec.SpotColorName + "/" + spec.LayerName
	}
	return fmt.Sprintf("%s -> %s", cut.Kind, layer)
}

// decimal rounds like Java's %.nf: half up on the shortest decimal form, where fmt rounds the exact binary value.
func decimal(v float64, places int) string {
	return shared.MustDec(strconv.FormatFloat(v, 'f', -1, 64)).Round(places).String()
}

// plainText replaces what a PDF string literal could not hold unescaped.
func plainText(raw string) string {
	var b strings.Builder
	for _, r := range raw {
		if r >= ' ' && r <= '~' && !strings.ContainsRune(`()\`, r) {
			b.WriteRune(r)
		} else {
			b.WriteString(strings.Repeat(" ", utf16.RuneLen(r)))
		}
	}
	return b.String()
}

var notInSlug = regexp.MustCompile(`[^a-z0-9._-]+`)

func slug(name string) string {
	s := notInSlug.ReplaceAllString(strings.ToLower(strings.TrimSpace(name)), "-")
	s = strings.TrimSuffix(strings.TrimPrefix(s, "-"), "-")
	if s == "" {
		return "design"
	}
	return s[:min(len(s), 48)]
}

func minimalPdf(title string, lines []string, width, height float64) []byte {
	text := make([]string, len(lines))
	for i, line := range lines {
		y := max(18, height-28-float64(i)*14)
		text[i] = fmt.Sprintf("BT /F1 9 Tf 18 %s Td (%s) Tj ET", decimal(y, 2), plainText(line))
	}
	stream := strings.Join(text, "\n")
	objects := []string{
		"<< /Type /Catalog /Pages 2 0 R >>",
		"<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
		fmt.Sprintf("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 %s %s] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>",
			decimal(width, 2), decimal(height, 2)),
		"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
		fmt.Sprintf("<< /Length %d >>\nstream\n%s\nendstream", len(stream), stream),
	}

	var b bytes.Buffer
	fmt.Fprintf(&b, "%%PDF-1.4\n%% PrintCraft Stub Manufacturing PDF (%s)\n", plainText(title))
	offsets := make([]int, len(objects))
	for i, object := range objects {
		offsets[i] = b.Len()
		fmt.Fprintf(&b, "%d 0 obj\n%s\nendobj\n", i+1, object)
	}
	xref := b.Len()
	fmt.Fprintf(&b, "xref\n0 %d\n0000000000 65535 f \n", len(objects)+1)
	for _, offset := range offsets {
		fmt.Fprintf(&b, "%010d 00000 n \n", offset)
	}
	fmt.Fprintf(&b, "trailer\n<< /Size %d /Root 1 0 R >>\nstartxref\n%d\n%%%%EOF\n", len(objects)+1, xref)
	return b.Bytes()
}
