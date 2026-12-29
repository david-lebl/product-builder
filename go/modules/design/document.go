package design

import (
	"encoding/json/jsontext"
	"encoding/json/v2"
	"slices"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

type PageRole = wire.Sum[PageRoleCase]

type PageRoleCase interface{ pageRole() }

type (
	SinglePage    struct{}
	FrontPage     struct{}
	BackPage      struct{}
	CoverPage     struct{}
	BackCoverPage struct{}
	MonthPage     struct {
		Month int `json:"month"`
	}
	InnerPage struct{}
)

func (SinglePage) pageRole()    {}
func (FrontPage) pageRole()     {}
func (BackPage) pageRole()      {}
func (CoverPage) pageRole()     {}
func (BackCoverPage) pageRole() {}
func (MonthPage) pageRole()     {}
func (InnerPage) pageRole()     {}

var _ = wire.Register(
	wire.Case[SinglePage, PageRoleCase]("Single"),
	wire.Case[FrontPage, PageRoleCase]("Front"),
	wire.Case[BackPage, PageRoleCase]("Back"),
	wire.Case[CoverPage, PageRoleCase]("Cover"),
	wire.Case[BackCoverPage, PageRoleCase]("BackCover"),
	wire.Case[MonthPage, PageRoleCase]("Month"),
	wire.Case[InnerPage, PageRoleCase]("Inner"),
)

type Page struct {
	Id         PageId    `json:"id"`
	Role       PageRole  `json:"role"`
	Background Fill      `json:"background" wire:"default"`
	Elements   []Element `json:"elements"`
}

// NewPage has a white background.
func NewPage(id PageId, role PageRoleCase, elements ...Element) Page {
	return Page{id, wire.Of(role), wire.Of[FillCase](SolidFill{White}), elements}
}

func (x *Page) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain Page
	*x = Page{Background: wire.Of[FillCase](SolidFill{White})}
	return json.UnmarshalDecode(dec, (*plain)(x))
}

type BindingEdge string

const (
	BindingTop    BindingEdge = "Top"
	BindingLeft   BindingEdge = "Left"
	BindingRight  BindingEdge = "Right"
	BindingBottom BindingEdge = "Bottom"
)

var BindingEdges = []BindingEdge{BindingTop, BindingLeft, BindingRight, BindingBottom}

func (x *BindingEdge) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "BindingEdge", b, BindingEdges)
}

// BindingGuide is the strip kept free for binding holes.
type BindingGuide struct {
	Edge    BindingEdge `json:"edge"`
	DepthMm float64     `json:"depthMm"`
}

// Format is the physical page of the product.
type Format struct {
	TrimWidthMm  float64       `json:"trimWidthMm"`
	TrimHeightMm float64       `json:"trimHeightMm"`
	BleedMm      float64       `json:"bleedMm" wire:"default"`
	SafeMarginMm float64       `json:"safeMarginMm" wire:"default"`
	Binding      *BindingGuide `json:"binding,omitzero"`
	Cut          *CutSpec      `json:"cut,omitzero"`
}

func (x *Format) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain Format
	*x = Format{BleedMm: 3, SafeMarginMm: 4}
	return json.UnmarshalDecode(dec, (*plain)(x))
}

func (f Format) TrimBox() Rect { return Rect{0, 0, f.TrimWidthMm, f.TrimHeightMm} }

func (f Format) BleedBox() Rect {
	return Rect{-f.BleedMm, -f.BleedMm, f.TrimWidthMm + 2*f.BleedMm, f.TrimHeightMm + 2*f.BleedMm}
}

// SafeBox is where text belongs: inside the safe margin and clear of the binding strip.
func (f Format) SafeBox() Rect {
	box := f.TrimBox().inset(f.SafeMarginMm)
	if f.Binding == nil {
		return box
	}
	extra := max(0, f.Binding.DepthMm-f.SafeMarginMm)
	switch f.Binding.Edge {
	case BindingTop:
		box.Y += extra
		box.Height = max(0, box.Height-extra)
	case BindingBottom:
		box.Height = max(0, box.Height-extra)
	case BindingLeft:
		box.X += extra
		box.Width = max(0, box.Width-extra)
	case BindingRight:
		box.Width = max(0, box.Width-extra)
	}
	return box
}

// BindingZone is the binding strip including the bleed, or nil.
func (f Format) BindingZone() *Rect {
	if f.Binding == nil {
		return nil
	}
	zone, depth := f.BleedBox(), f.Binding.DepthMm
	switch f.Binding.Edge {
	case BindingTop:
		zone.Height = depth + f.BleedMm
	case BindingBottom:
		zone.Y, zone.Height = f.TrimHeightMm-depth, depth+f.BleedMm
	case BindingLeft:
		zone.Width = depth + f.BleedMm
	case BindingRight:
		zone.X, zone.Width = f.TrimWidthMm-depth, depth+f.BleedMm
	}
	return &zone
}

// PagePolicy limits the page count; pages come in groups of Step (2 for sheets printed on both sides).
type PagePolicy struct {
	MinPages int `json:"minPages"`
	MaxPages int `json:"maxPages"`
	Step     int `json:"step" wire:"default"`
}

func (x *PagePolicy) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain PagePolicy
	*x = PagePolicy{Step: 1}
	return json.UnmarshalDecode(dec, (*plain)(x))
}

func (p PagePolicy) Allows(count int) bool {
	return count >= p.MinPages && count <= p.MaxPages && (count-p.MinPages)%max(1, p.Step) == 0
}

type ProductKind string

const (
	BusinessCard  ProductKind = "BusinessCard"
	Flyer         ProductKind = "Flyer"
	Poster        ProductKind = "Poster"
	Postcard      ProductKind = "Postcard"
	WallCalendar  ProductKind = "WallCalendar"
	DeskCalendar  ProductKind = "DeskCalendar"
	PhotoBook     ProductKind = "PhotoBook"
	Sticker       ProductKind = "Sticker"
	CustomProduct ProductKind = "Custom"
)

var ProductKinds = []ProductKind{
	BusinessCard, Flyer, Poster, Postcard, WallCalendar, DeskCalendar, PhotoBook, Sticker, CustomProduct,
}

func (x *ProductKind) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "DesignProductKind", b, ProductKinds)
}

// ProductBinding links the document to the storefront configuration it was opened from.
type ProductBinding struct {
	Kind         ProductKind          `json:"kind"`
	CategoryId   *shared.CategoryId   `json:"categoryId,omitzero"`
	ComponentKey *shared.ComponentKey `json:"componentKey,omitzero"`
	Label        *string              `json:"label,omitzero"`
}

type AssetStorage = wire.Sum[AssetStorageCase]

type AssetStorageCase interface{ assetStorage() }

type (
	// DeviceOnly images exist only in the customer's browser and must be uploaded before ordering.
	DeviceOnly struct{}
	Uploaded   struct {
		StorageKey string `json:"storageKey"`
	}
	// Builtin images ship with the application.
	Builtin struct {
		Url string `json:"url"`
	}
)

func (DeviceOnly) assetStorage() {}
func (Uploaded) assetStorage()   {}
func (Builtin) assetStorage()    {}

var _ = wire.Register(
	wire.Case[DeviceOnly, AssetStorageCase]("DeviceOnly"),
	wire.Case[Uploaded, AssetStorageCase]("Uploaded"),
	wire.Case[Builtin, AssetStorageCase]("Builtin"),
)

type ImageAsset struct {
	Id          AssetId      `json:"id"`
	FileName    string       `json:"fileName"`
	MimeType    string       `json:"mimeType"`
	PixelWidth  int          `json:"pixelWidth"`
	PixelHeight int          `json:"pixelHeight"`
	SizeBytes   int64        `json:"sizeBytes"`
	Sha256      *string      `json:"sha256,omitzero"`
	Storage     AssetStorage `json:"storage" wire:"default"`
}

func (x *ImageAsset) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain ImageAsset
	*x = ImageAsset{Storage: wire.Of[AssetStorageCase](DeviceOnly{})}
	return json.UnmarshalDecode(dec, (*plain)(x))
}

// CurrentFormatVersion changes only with a breaking change of [Document] and needs a migration of stored documents.
const CurrentFormatVersion = 1

// Document is a design. It never holds image bytes, only metadata of the images its elements refer to.
type Document struct {
	FormatVersion int            `json:"formatVersion"`
	Product       ProductBinding `json:"product"`
	Format        Format         `json:"format"`
	PagePolicy    PagePolicy     `json:"pagePolicy"`
	Pages         []Page         `json:"pages"`
	Assets        []ImageAsset   `json:"assets"`
}

func (d *Document) asset(id AssetId) *ImageAsset {
	for i := range d.Assets {
		if d.Assets[i].Id == id {
			return &d.Assets[i]
		}
	}
	return nil
}

// UsedAssetIds is the set of images placed on a page.
func (d *Document) UsedAssetIds() map[AssetId]bool {
	used := map[AssetId]bool{}
	for _, page := range d.Pages {
		for _, e := range page.Elements {
			if img, ok := e.Content.V.(Image); ok && img.Asset != nil {
				used[*img.Asset] = true
			}
		}
	}
	return used
}

// PruneAssets returns the document without the images no element uses.
func (d Document) PruneAssets() Document {
	used := d.UsedAssetIds()
	d.Assets = slices.DeleteFunc(slices.Clone(d.Assets), func(a ImageAsset) bool { return !used[a.Id] })
	return d
}

// PendingUploads lists the images in use that are not on the server yet.
func (d *Document) PendingUploads() []AssetId {
	var pending []AssetId
	used := d.UsedAssetIds()
	for _, a := range d.Assets {
		if _, local := a.Storage.V.(DeviceOnly); local && used[a.Id] {
			pending = append(pending, a.Id)
		}
	}
	return pending
}
