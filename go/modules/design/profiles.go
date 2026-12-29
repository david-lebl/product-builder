package design

import "slices"

var (
	magenta = CmykPreview{0, 1, 0, 0}
	cyan    = CmykPreview{1, 0, 0, 0}
	green   = CmykPreview{1, 0, 1, 0}
	orange  = CmykPreview{0, 0.65, 1, 0}
)

func cutLayer(name string, preview CmykPreview) SpotLayerSpec {
	return namedCutLayer(name, name, preview)
}

func namedCutLayer(spot, layer string, preview CmykPreview) SpotLayerSpec {
	return SpotLayerSpec{SpotColorName: spot, LayerName: layer, PreviewCmyk: preview, StrokeWidthPt: 0.25, Overprint: true}
}

func whiteInk(spot, layer string) SpotLayerSpec {
	return SpotLayerSpec{SpotColorName: spot, LayerName: layer, PreviewCmyk: CmykPreview{C: 0.15}, Overprint: true, ChokeMm: 0.15}
}

func varnish(spot, layer string) SpotLayerSpec {
	return SpotLayerSpec{SpotColorName: spot, LayerName: layer, PreviewCmyk: CmykPreview{M: 0.15, Y: 0.35}, Overprint: true}
}

func primer(name string) SpotLayerSpec {
	return SpotLayerSpec{SpotColorName: name, LayerName: name, PreviewCmyk: CmykPreview{C: 0.5, M: 1}, Overprint: true}
}

var goSignCuts = map[CutRole]SpotLayerSpec{
	RoleKissCut:    cutLayer("Kiss-cut", magenta),
	RoleThruCut:    cutLayer("Thru-cut", cyan),
	RoleBackingCut: cutLayer("Thru-cut", cyan),
	RolePerfCut:    cutLayer("FlexCut", orange),
	RoleCrease:     cutLayer("Crease", green),
}

var numberedSpotInks = map[SpecialInkRole]SpotLayerSpec{
	InkWhite:   whiteInk("Spot1", "White"),
	InkVarnish: varnish("Spot2", "Varnish"),
}

const (
	ProfileGenericPress   ProductionProfileId = "press-pdfx4"
	ProfileRasterLink     ProductionProfileId = "rip-rasterlink"
	ProfileGoSignCombined ProductionProfileId = "rip-gosign-combined"
	ProfileGoSignSplit    ProductionProfileId = "rip-gosign-split"
	ProfileVersaWorks     ProductionProfileId = "rip-versaworks"
	ProfileOnyxCaldera    ProductionProfileId = "rip-onyx-caldera"
)

var profiles = []ProductionProfile{
	{
		Id:           ProfileGenericPress,
		Name:         "Press PDF/X-4 (CMYK FOGRA51)",
		Description:  "Print-only CMYK PDF/X-4 with TrimBox, BleedBox, and crop marks for digital & offset presses.",
		RipProvider:  RipGenericPress,
		Packaging:    PrintOnly,
		PdfStandard:  PdfX4,
		ColorProfile: Fogra51,
		SpecialInkMappings: map[SpecialInkRole]SpotLayerSpec{
			InkWhite:   whiteInk("White", "White"),
			InkVarnish: varnish("Varnish", "Varnish"),
		},
		Marks: ProductionMarks{CropMarks: true},
	},
	{
		Id:           ProfileRasterLink,
		Name:         "Mimaki RasterLink (Print + Cut)",
		Description:  "Combined PDF/X-4 with overprinted CutContour / CutContourPerf spots and White/Clear plates; optical marks added by RasterLink.",
		RipProvider:  RipRasterLink,
		Packaging:    CombinedPdf,
		PdfStandard:  PdfX4,
		ColorProfile: Fogra51,
		CutMappings: map[CutRole]SpotLayerSpec{
			RoleKissCut:    cutLayer("CutContour", magenta),
			RoleThruCut:    cutLayer("CutContourThru", cyan),
			RoleBackingCut: cutLayer("CutContourThru", cyan),
			RolePerfCut:    cutLayer("CutContourPerf", orange),
			RoleCrease:     cutLayer("CutContourCrease", green),
		},
		SpecialInkMappings: map[SpecialInkRole]SpotLayerSpec{
			InkWhite:   whiteInk("White", "White"),
			InkVarnish: varnish("Clear", "Clear"),
			InkPrimer:  primer("Primer"),
		},
		SupportsCutPaths: true,
	},
	{
		Id:                 ProfileGoSignCombined,
		Name:               "Summa GoSign (Combined Layers)",
		Description:        "Combined PDF/X-4 with GoSign-named OCG layers & spot colors (Kiss-cut, Thru-cut, Crease) for RIPs that pass cut layers through.",
		RipProvider:        RipGoSign,
		Packaging:          CombinedPdf,
		PdfStandard:        PdfX4,
		ColorProfile:       Fogra51,
		CutMappings:        goSignCuts,
		SpecialInkMappings: numberedSpotInks,
		SupportsCutPaths:   true,
	},
	{
		Id:                 ProfileGoSignSplit,
		Name:               "Summa GoSign (Split Print + Cut)",
		Description:        "Produces two box-matched PDFs: a clean CMYK Print PDF for the printer RIP and a vector Cut PDF with GoSign OCG layers (Kiss-cut, Thru-cut).",
		RipProvider:        RipGoSign,
		Packaging:          SeparatePrintAndCut,
		PdfStandard:        PdfX4,
		ColorProfile:       Fogra51,
		CutMappings:        goSignCuts,
		SpecialInkMappings: numberedSpotInks,
		SupportsCutPaths:   true,
	},
	{
		Id:           ProfileVersaWorks,
		Name:         "Roland VersaWorks (Print + Cut)",
		Description:  "Combined PDF/X-4 using Roland VersaWorks spot names (CutContour, PerfCutContour, RDG_WHITE, RDG_GLOSS).",
		RipProvider:  RipVersaWorks,
		Packaging:    CombinedPdf,
		PdfStandard:  PdfX4,
		ColorProfile: Fogra51,
		CutMappings: map[CutRole]SpotLayerSpec{
			RoleKissCut:    cutLayer("CutContour", magenta),
			RoleThruCut:    cutLayer("PerfCutContour", cyan),
			RoleBackingCut: cutLayer("PerfCutContour", cyan),
			RolePerfCut:    cutLayer("PerfCutContour", orange),
			RoleCrease:     cutLayer("Crease", green),
		},
		SpecialInkMappings: map[SpecialInkRole]SpotLayerSpec{
			InkWhite:   whiteInk("RDG_WHITE", "RDG_WHITE"),
			InkVarnish: varnish("RDG_GLOSS", "RDG_GLOSS"),
			InkPrimer:  primer("RDG_PRIMER"),
		},
		SupportsCutPaths: true,
	},
	{
		Id:           ProfileOnyxCaldera,
		Name:         "Onyx / Caldera (Print + Cut)",
		Description:  "Combined PDF/X-4 with CutContour / Thru-cut / Kiss-cut spot colors and OCG layers for large-format RIP workflows.",
		RipProvider:  RipOnyxCaldera,
		Packaging:    CombinedPdf,
		PdfStandard:  PdfX4,
		ColorProfile: Fogra51,
		CutMappings: map[CutRole]SpotLayerSpec{
			RoleKissCut:    namedCutLayer("CutContour", "Kiss-cut", magenta),
			RoleThruCut:    cutLayer("Thru-cut", cyan),
			RoleBackingCut: cutLayer("Thru-cut", cyan),
			RolePerfCut:    cutLayer("PerfCut", orange),
			RoleCrease:     cutLayer("Crease", green),
		},
		SpecialInkMappings: numberedSpotInks,
		SupportsCutPaths:   true,
	},
}

// ProductionProfiles lists the built-in profiles. The mappings are shared and must not be modified.
func ProductionProfiles() []ProductionProfile { return slices.Clone(profiles) }

// FindProductionProfile returns nil for an unknown id.
func FindProductionProfile(id ProductionProfileId) *ProductionProfile {
	for _, p := range profiles {
		if p.Id == id {
			return &p
		}
	}
	return nil
}

// RecommendProfile picks the RasterLink profile for products with a cut line and the press profile for the rest.
func RecommendProfile(d *Document) *ProductionProfile {
	if d.Format.Cut != nil {
		return FindProductionProfile(ProfileRasterLink)
	}
	return FindProductionProfile(ProfileGenericPress)
}
