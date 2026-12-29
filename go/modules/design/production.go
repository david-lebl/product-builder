package design

import (
	"context"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"strings"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

// RipProvider is the press or cutter software that reads the PDF.
type RipProvider string

const (
	RipGenericPress RipProvider = "GenericPress"
	RipRasterLink   RipProvider = "RasterLink"
	RipGoSign       RipProvider = "GoSign"
	RipVersaWorks   RipProvider = "VersaWorks"
	RipOnyxCaldera  RipProvider = "OnyxCaldera"
	RipCustom       RipProvider = "Custom"
)

var RipProviders = []RipProvider{RipGenericPress, RipRasterLink, RipGoSign, RipVersaWorks, RipOnyxCaldera, RipCustom}

func (x *RipProvider) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "RipProvider", b, RipProviders)
}

type PdfStandard string

const (
	PdfX4  PdfStandard = "PdfX4"
	PdfX1a PdfStandard = "PdfX1a"
	Pdf17  PdfStandard = "Pdf17"
)

var PdfStandards = []PdfStandard{PdfX4, PdfX1a, Pdf17}

func (x *PdfStandard) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "PdfStandard", b, PdfStandards)
}

type ColorProfile string

const (
	Fogra51     ColorProfile = "Fogra51"
	Fogra39     ColorProfile = "Fogra39"
	SwopV2      ColorProfile = "SwopV2"
	PreserveRgb ColorProfile = "PreserveRgb"
)

var ColorProfiles = []ColorProfile{Fogra51, Fogra39, SwopV2, PreserveRgb}

func (x *ColorProfile) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "ColorProfile", b, ColorProfiles)
}

// OutputPackaging is how artwork and cut lines are divided into files.
type OutputPackaging string

const (
	CombinedPdf         OutputPackaging = "CombinedPdf"
	SeparatePrintAndCut OutputPackaging = "SeparatePrintAndCut"
	PrintOnly           OutputPackaging = "PrintOnly"
	CutOnly             OutputPackaging = "CutOnly"
)

var OutputPackagings = []OutputPackaging{CombinedPdf, SeparatePrintAndCut, PrintOnly, CutOnly}

func (x *OutputPackaging) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "OutputPackaging", b, OutputPackagings)
}

// CutRole is a cutting action; a profile maps it to the layer names its RIP knows.
type CutRole string

const (
	RoleThruCut    CutRole = "ThruCut"
	RoleKissCut    CutRole = "KissCut"
	RoleBackingCut CutRole = "BackingCut"
	RolePerfCut    CutRole = "PerfCut"
	RoleCrease     CutRole = "Crease"
)

var CutRoles = []CutRole{RoleThruCut, RoleKissCut, RoleBackingCut, RolePerfCut, RoleCrease}

func (x *CutRole) UnmarshalText(b []byte) error { return wire.DecodeEnum(x, "CutRole", b, CutRoles) }

type SpecialInkRole string

const (
	InkWhite    SpecialInkRole = "White"
	InkVarnish  SpecialInkRole = "Varnish"
	InkPrimer   SpecialInkRole = "Primer"
	InkMetallic SpecialInkRole = "Metallic"
)

var SpecialInkRoles = []SpecialInkRole{InkWhite, InkVarnish, InkPrimer, InkMetallic}

func (x *SpecialInkRole) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "SpecialInkRole", b, SpecialInkRoles)
}

// CmykPreview is how a spot colour looks on screen; each channel runs from 0 to 1.
type CmykPreview struct {
	C float64 `json:"c"`
	M float64 `json:"m"`
	Y float64 `json:"y"`
	K float64 `json:"k"`
}

// SpotLayerSpec is the spot colour and PDF layer of a cut or special ink.
type SpotLayerSpec struct {
	SpotColorName string      `json:"spotColorName"`
	LayerName     string      `json:"layerName"`
	PreviewCmyk   CmykPreview `json:"previewCmyk"`
	StrokeWidthPt float64     `json:"strokeWidthPt" wire:"default"`
	Overprint     bool        `json:"overprint" wire:"default"`
	// ChokeMm shrinks the area so that white ink never shows at the edges.
	ChokeMm float64 `json:"chokeMm" wire:"default"`
}

func (x *SpotLayerSpec) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain SpotLayerSpec
	*x = SpotLayerSpec{StrokeWidthPt: 0.25, Overprint: true}
	return json.UnmarshalDecode(dec, (*plain)(x))
}

type ProductionMarks struct {
	CropMarks         bool `json:"cropMarks" wire:"default"`
	BleedMarks        bool `json:"bleedMarks" wire:"default"`
	RegistrationMarks bool `json:"registrationMarks" wire:"default"`
	PageInfoSlug      bool `json:"pageInfoSlug" wire:"default"`
}

// ProductionProfile describes the PDF a certain press or RIP expects.
type ProductionProfile struct {
	Id                 ProductionProfileId              `json:"id"`
	Name               string                           `json:"name"`
	Description        string                           `json:"description"`
	RipProvider        RipProvider                      `json:"ripProvider"`
	Packaging          OutputPackaging                  `json:"packaging"`
	PdfStandard        PdfStandard                      `json:"pdfStandard"`
	ColorProfile       ColorProfile                     `json:"colorProfile"`
	CutMappings        map[CutRole]SpotLayerSpec        `json:"cutMappings"`
	SpecialInkMappings map[SpecialInkRole]SpotLayerSpec `json:"specialInkMappings"`
	Marks              ProductionMarks                  `json:"marks" wire:"default"`
	SupportsCutPaths   bool                             `json:"supportsCutPaths" wire:"default"`
}

type ProductionFileRole string

const (
	FileCombined ProductionFileRole = "Combined"
	FilePrint    ProductionFileRole = "Print"
	FileCut      ProductionFileRole = "Cut"
)

var ProductionFileRoles = []ProductionFileRole{FileCombined, FilePrint, FileCut}

func (x *ProductionFileRole) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "ProductionFileRole", b, ProductionFileRoles)
}

// Slug is the role in file names.
func (x ProductionFileRole) Slug() string { return strings.ToLower(string(x)) }

type ProductionFile struct {
	Role     ProductionFileRole    `json:"role"`
	FileName shared.NonEmptyString `json:"fileName"`
	BlobKey  shared.BlobKey        `json:"blobKey"`
	Format   shared.FileFormat     `json:"format"`
	Size     shared.ByteSize       `json:"size"`
	Sha256   shared.Sha256Digest   `json:"sha256"`
}

type ProductionOutputStatus = wire.Sum[ProductionOutputStatusCase]

type ProductionOutputStatusCase interface{ productionOutputStatus() }

type (
	Queued     struct{}
	Generating struct{}
	Ready      struct{}
	Failed     struct {
		Reason string `json:"reason"`
	}
)

func (Queued) productionOutputStatus()     {}
func (Generating) productionOutputStatus() {}
func (Ready) productionOutputStatus()      {}
func (Failed) productionOutputStatus()     {}

var _ = wire.Register(
	wire.Case[Queued, ProductionOutputStatusCase]("Queued"),
	wire.Case[Generating, ProductionOutputStatusCase]("Generating"),
	wire.Case[Ready, ProductionOutputStatusCase]("Ready"),
	wire.Case[Failed, ProductionOutputStatusCase]("Failed"),
)

// ProductionOutput is one export of a snapshot for a profile, from its queueing to the finished files.
type ProductionOutput struct {
	Id                     ProductionOutputId      `json:"id"`
	SnapshotId             shared.DesignSnapshotId `json:"snapshotId"`
	OrderId                shared.OrderId          `json:"orderId"`
	LineIndex              int                     `json:"lineIndex"`
	ComponentKey           shared.ComponentKey     `json:"componentKey"`
	ArtworkId              shared.ArtworkId        `json:"artworkId"`
	ProfileId              ProductionProfileId     `json:"profileId"`
	ProfileName            string                  `json:"profileName"`
	RipProvider            RipProvider             `json:"ripProvider"`
	Packaging              OutputPackaging         `json:"packaging"`
	Status                 ProductionOutputStatus  `json:"status"`
	Files                  []ProductionFile        `json:"files"`
	RequestedBy            *shared.EmployeeId      `json:"requestedBy,omitzero"`
	CreatedAt              shared.Instant          `json:"createdAt"`
	CompletedAt            *shared.Instant         `json:"completedAt,omitzero"`
	IncludeWhiteUnderprint bool                    `json:"includeWhiteUnderprint" wire:"default"`
}

type DispatchReport struct{ Processed, Ready, Failed int }

type RenderRequest struct {
	Snapshot *Snapshot
	Profile  *ProductionProfile
	// Assets has the photos in use that were uploaded.
	Assets                 map[AssetId]AssetRecord
	IncludeWhiteUnderprint bool
}

type RenderedPdfFile struct {
	Role     ProductionFileRole
	FileName shared.NonEmptyString
	Bytes    []byte
}

// PdfRenderer is the outbound port to the PDF engine. The message of its error becomes the reason of a Failed output,
// which staff can read.
type PdfRenderer interface {
	Render(ctx context.Context, req RenderRequest) ([]RenderedPdfFile, error)
}
