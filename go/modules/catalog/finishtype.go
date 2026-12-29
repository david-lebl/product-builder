package catalog

import "mpbuilder/wire"

type FinishCategory string

const (
	FinishCategorySurface     FinishCategory = "Surface"
	FinishCategoryDecorative  FinishCategory = "Decorative"
	FinishCategoryStructural  FinishCategory = "Structural"
	FinishCategoryLargeFormat FinishCategory = "LargeFormat"
	FinishCategoryAssembly    FinishCategory = "Assembly"
	FinishCategoryPackaging   FinishCategory = "Packaging"
)

var FinishCategories = []FinishCategory{
	FinishCategorySurface, FinishCategoryDecorative, FinishCategoryStructural, FinishCategoryLargeFormat,
	FinishCategoryAssembly, FinishCategoryPackaging,
}

func (x *FinishCategory) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "FinishCategory", b, FinishCategories)
}

type FinishType string

const (
	FinishLamination          FinishType = "Lamination"
	FinishOverlamination      FinishType = "Overlamination"
	FinishUVCoating           FinishType = "UVCoating"
	FinishAqueousCoating      FinishType = "AqueousCoating"
	FinishSoftTouchCoating    FinishType = "SoftTouchCoating"
	FinishVarnish             FinishType = "Varnish"
	FinishEmbossing           FinishType = "Embossing"
	FinishDebossing           FinishType = "Debossing"
	FinishFoilStamping        FinishType = "FoilStamping"
	FinishThermography        FinishType = "Thermography"
	FinishEdgePainting        FinishType = "EdgePainting"
	FinishEmbroidery          FinishType = "Embroidery"
	FinishDieCut              FinishType = "DieCut"
	FinishContourCut          FinishType = "ContourCut"
	FinishKissCut             FinishType = "KissCut"
	FinishScoring             FinishType = "Scoring"
	FinishPerforation         FinishType = "Perforation"
	FinishRoundCorners        FinishType = "RoundCorners"
	FinishDrilling            FinishType = "Drilling"
	FinishNumbering           FinishType = "Numbering"
	FinishMounting            FinishType = "Mounting"
	FinishGrommets            FinishType = "Grommets"
	FinishHem                 FinishType = "Hem"
	FinishPolePocket          FinishType = "PolePocket"
	FinishRopeAccessory       FinishType = "RopeAccessory"
	FinishHeatTransfer        FinishType = "HeatTransfer"
	FinishHardwareAttachment  FinishType = "HardwareAttachment"
	FinishProtectivePackaging FinishType = "ProtectivePackaging"
)

var FinishTypes = []FinishType{
	FinishLamination, FinishOverlamination, FinishUVCoating, FinishAqueousCoating, FinishSoftTouchCoating,
	FinishVarnish, FinishEmbossing, FinishDebossing, FinishFoilStamping, FinishThermography, FinishEdgePainting,
	FinishEmbroidery, FinishDieCut, FinishContourCut, FinishKissCut, FinishScoring, FinishPerforation,
	FinishRoundCorners, FinishDrilling, FinishNumbering, FinishMounting, FinishGrommets, FinishHem, FinishPolePocket,
	FinishRopeAccessory, FinishHeatTransfer, FinishHardwareAttachment, FinishProtectivePackaging,
}

func (x *FinishType) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "FinishType", b, FinishTypes)
}

func (x FinishType) Category() FinishCategory {
	switch x {
	case FinishLamination, FinishOverlamination, FinishUVCoating, FinishAqueousCoating, FinishSoftTouchCoating:
		return FinishCategorySurface
	case FinishEmbossing, FinishDebossing, FinishFoilStamping, FinishThermography, FinishEdgePainting, FinishVarnish,
		FinishEmbroidery:
		return FinishCategoryDecorative
	case FinishDieCut, FinishContourCut, FinishKissCut, FinishScoring, FinishPerforation, FinishRoundCorners,
		FinishDrilling, FinishNumbering, FinishMounting:
		return FinishCategoryStructural
	case FinishGrommets, FinishHem, FinishPolePocket, FinishRopeAccessory:
		return FinishCategoryLargeFormat
	case FinishHeatTransfer, FinishHardwareAttachment:
		return FinishCategoryAssembly
	case FinishProtectivePackaging:
		return FinishCategoryPackaging
	default:
		panic("catalog: finish type without a category: " + string(x))
	}
}
