package storefront

import (
	"encoding/json/jsontext"
	"encoding/json/v2"

	"mpbuilder/modules/artwork"
	"mpbuilder/modules/catalog"
	"mpbuilder/modules/design"
	"mpbuilder/modules/identity"
	"mpbuilder/modules/ordering"
	"mpbuilder/shared"
	"mpbuilder/wire"
)

type CompatibleFinishesRequest struct {
	CategoryId               shared.CategoryId        `json:"categoryId"`
	ComponentKey             shared.ComponentKey      `json:"componentKey"`
	MaterialId               shared.MaterialId        `json:"materialId"`
	PrintingMethodId         *shared.PrintingMethodId `json:"printingMethodId,omitzero"`
	AlreadySelectedFinishIds []shared.FinishId        `json:"alreadySelectedFinishIds"`
}

type FinishLimitsRequest struct {
	CategoryId       shared.CategoryId        `json:"categoryId"`
	ComponentKey     shared.ComponentKey      `json:"componentKey"`
	MaterialId       shared.MaterialId        `json:"materialId"`
	PrintingMethodId *shared.PrintingMethodId `json:"printingMethodId,omitzero"`
}

type ConfigureAndQuoteRequest struct {
	Cmd       catalog.ConfigureProductCmd `json:"cmd"`
	Currency  shared.Currency             `json:"currency"`
	Speed     shared.ManufacturingSpeed   `json:"speed" wire:"default"`
	PromoCode *string                     `json:"promoCode,omitzero"`
	Lang      shared.Language             `json:"lang" wire:"default"`
}

func (x *ConfigureAndQuoteRequest) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain ConfigureAndQuoteRequest
	*x = ConfigureAndQuoteRequest{Speed: shared.SpeedStandard, Lang: shared.En}
	return json.UnmarshalDecode(dec, (*plain)(x))
}

type PricePresetRequest struct {
	CategoryId    shared.CategoryId         `json:"categoryId"`
	PresetId      catalog.PresetId          `json:"presetId"`
	Currency      shared.Currency           `json:"currency"`
	Speed         shared.ManufacturingSpeed `json:"speed" wire:"default"`
	SpecsOverride *catalog.ProductSpecs     `json:"specsOverride,omitzero"`
	Lang          shared.Language           `json:"lang" wire:"default"`
}

func (x *PricePresetRequest) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain PricePresetRequest
	*x = PricePresetRequest{Speed: shared.SpeedStandard, Lang: shared.En}
	return json.UnmarshalDecode(dec, (*plain)(x))
}

// PriceMatrixRequest without quantities asks for the tiers around the quantity of the product.
type PriceMatrixRequest struct {
	Cmd        catalog.ConfigureProductCmd `json:"cmd"`
	Quantities []shared.Quantity           `json:"quantities"`
	Currency   shared.Currency             `json:"currency"`
	PromoCode  *string                     `json:"promoCode,omitzero"`
}

type PasswordLoginRequest struct {
	Email    shared.EmailAddress   `json:"email"`
	Password shared.NonEmptyString `json:"password"`
}

type OtpRequest struct {
	Identifier identity.LoginIdentifier `json:"identifier"`
	Language   shared.Language          `json:"language" wire:"default"`
}

func (x *OtpRequest) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain OtpRequest
	*x = OtpRequest{Language: shared.En}
	return json.UnmarshalDecode(dec, (*plain)(x))
}

type OtpVerifyRequest struct {
	ChallengeId identity.OtpChallengeId `json:"challengeId"`
	Code        identity.OtpCode        `json:"code"`
}

// AddToCartRequest attaches artwork by draft id. A draft already on another line of the cart is copied.
type AddToCartRequest struct {
	Cmd            catalog.ConfigureProductCmd              `json:"cmd"`
	Currency       shared.Currency                          `json:"currency"`
	Speed          shared.ManufacturingSpeed                `json:"speed" wire:"default"`
	Copies         shared.Quantity                          `json:"copies" wire:"default"`
	ArtworkIds     map[shared.ComponentKey]shared.ArtworkId `json:"artworkIds"`
	ProductionNote *string                                  `json:"productionNote,omitzero"`
}

func (x *AddToCartRequest) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain AddToCartRequest
	*x = AddToCartRequest{Speed: shared.SpeedStandard, Copies: 1}
	return json.UnmarshalDecode(dec, (*plain)(x))
}

// UpdateCartLineRequest reconfigures a line; its copies stay.
type UpdateCartLineRequest struct {
	Cmd            catalog.ConfigureProductCmd              `json:"cmd"`
	Currency       shared.Currency                          `json:"currency"`
	Speed          shared.ManufacturingSpeed                `json:"speed" wire:"default"`
	ArtworkIds     map[shared.ComponentKey]shared.ArtworkId `json:"artworkIds"`
	ProductionNote *string                                  `json:"productionNote,omitzero"`
}

func (x *UpdateCartLineRequest) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain UpdateCartLineRequest
	*x = UpdateCartLineRequest{Speed: shared.SpeedStandard}
	return json.UnmarshalDecode(dec, (*plain)(x))
}

type UpdateCopiesRequest struct {
	Copies shared.Quantity `json:"copies"`
}

// ProductionNoteRequest without a note, or with a blank one, clears it.
type ProductionNoteRequest struct {
	Note *string `json:"note,omitzero"`
}

type ApplyPromoRequest struct {
	Code string `json:"code"`
}

// QuickOrderItem is a "buy now" item. It has no price: the server configures and prices it on every call, so a client
// cannot tamper with either.
type QuickOrderItem struct {
	Cmd            catalog.ConfigureProductCmd              `json:"cmd"`
	Currency       shared.Currency                          `json:"currency"`
	Speed          shared.ManufacturingSpeed                `json:"speed" wire:"default"`
	Copies         shared.Quantity                          `json:"copies" wire:"default"`
	ArtworkIds     map[shared.ComponentKey]shared.ArtworkId `json:"artworkIds"`
	ProductionNote *string                                  `json:"productionNote,omitzero"`
}

func (x *QuickOrderItem) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain QuickOrderItem
	*x = QuickOrderItem{Speed: shared.SpeedStandard, Copies: 1}
	return json.UnmarshalDecode(dec, (*plain)(x))
}

// CheckoutSource is what is ordered: the shopper's cart, which is empty afterwards, or a single quick item.
type CheckoutSource = wire.Sum[CheckoutSourceCase]

type CheckoutSourceCase interface{ checkoutSource() }

type (
	FromCart        struct{}
	QuickSingleLine struct {
		Item QuickOrderItem `json:"item"`
	}
)

func (FromCart) checkoutSource()        {}
func (QuickSingleLine) checkoutSource() {}

var _ = wire.Register(
	wire.Case[FromCart, CheckoutSourceCase]("FromCart"),
	wire.Case[QuickSingleLine, CheckoutSourceCase]("QuickSingleLine"),
)

type CheckoutOptionsRequest struct {
	Source    CheckoutSource  `json:"source"`
	Currency  shared.Currency `json:"currency"`
	PromoCode *string         `json:"promoCode,omitzero"`
}

type CheckoutPreviewRequest struct {
	Source         CheckoutSource                 `json:"source"`
	Currency       shared.Currency                `json:"currency"`
	DeliveryChoice *ordering.DeliveryOptionChoice `json:"deliveryChoice,omitzero"`
	PromoCode      *string                        `json:"promoCode,omitzero"`
}

type SubmitCheckoutCmd struct {
	Source         CheckoutSource                 `json:"source"`
	Customer       ordering.OrderCustomerSnapshot `json:"customer"`
	BillingAddress shared.Address                 `json:"billingAddress"`
	DeliveryChoice ordering.DeliveryOptionChoice  `json:"deliveryChoice"`
	PaymentMethod  ordering.PaymentMethod         `json:"paymentMethod"`
	PromoCode      *string                        `json:"promoCode,omitzero"`
	CustomerNote   *string                        `json:"customerNote,omitzero"`
}

type UpdateAddressesRequest struct {
	BillingAddress       shared.Address   `json:"billingAddress"`
	ShippingAddresses    []shared.Address `json:"shippingAddresses"`
	DefaultShippingIndex *int             `json:"defaultShippingIndex,omitzero"`
}

// ArtworkUploadPayload claims staged uploads and carries what the client measured. Name, format and size come from the
// verified upload instead.
type ArtworkUploadPayload struct {
	File                       artwork.FileUpload  `json:"file"`
	ResolutionDpi              int                 `json:"resolutionDpi" wire:"default"`
	BleedMm                    int                 `json:"bleedMm" wire:"default"`
	ColorSpace                 artwork.ColorSpace  `json:"colorSpace" wire:"default"`
	PageCount                  *int                `json:"pageCount,omitzero"`
	FontsEmbedded              bool                `json:"fontsEmbedded" wire:"default"`
	HasUnflattenedTransparency bool                `json:"hasUnflattenedTransparency" wire:"default"`
	TrimSizeOverride           *shared.Dimension2D `json:"trimSizeOverride,omitzero"`
	DesignId                   *shared.DesignId    `json:"designId,omitzero"` // the Design Studio project the file was made from
}

// NewArtworkUploadPayload describes a print-ready CMYK file.
func NewArtworkUploadPayload(file artwork.FileUpload) ArtworkUploadPayload {
	return ArtworkUploadPayload{
		File: file, ResolutionDpi: 300, BleedMm: 3, ColorSpace: artwork.ColorSpaceCMYK, FontsEmbedded: true,
	}
}

func (x *ArtworkUploadPayload) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain ArtworkUploadPayload
	*x = NewArtworkUploadPayload(artwork.FileUpload{})
	return json.UnmarshalDecode(dec, (*plain)(x))
}

// extractedSpecs falls back to the given trim size and page count where the client measured none.
func (x *ArtworkUploadPayload) extractedSpecs(trimSize shared.Dimension2D, pageCount int) artwork.ExtractedFileSpecs {
	if x.TrimSizeOverride != nil {
		trimSize = *x.TrimSizeOverride
	}
	if x.PageCount != nil {
		pageCount = *x.PageCount
	}
	return artwork.ExtractedFileSpecs{
		ResolutionDpi:              x.ResolutionDpi,
		TrimSize:                   trimSize,
		Bleed:                      shared.UncheckedNonNegativeMm(shared.Dec(int64(max(x.BleedMm, 0)))),
		ColorSpace:                 x.ColorSpace,
		PageCount:                  pageCount,
		FontsEmbedded:              x.FontsEmbedded,
		HasUnflattenedTransparency: x.HasUnflattenedTransparency,
	}
}

type DraftArtworkRequest struct {
	ComponentKey      shared.ComponentKey  `json:"componentKey"`
	ExpectedTrimSize  shared.Dimension2D   `json:"expectedTrimSize"`
	ExpectedPageCount *int                 `json:"expectedPageCount,omitzero"`
	Payload           ArtworkUploadPayload `json:"payload"`
}

type OrderLineArtworkRequest struct {
	LineIndex    int                  `json:"lineIndex"`
	ComponentKey shared.ComponentKey  `json:"componentKey"`
	Payload      ArtworkUploadPayload `json:"payload"`
}

type CreateDesignRequest struct {
	Id       shared.DesignId `json:"id"`
	Name     string          `json:"name"`
	Document design.Document `json:"document"`
}

// SaveDesignRequest names the revision the edit started from; a newer one in the store is a conflict.
type SaveDesignRequest struct {
	ExpectedRevision int64           `json:"expectedRevision"`
	Name             string          `json:"name"`
	Document         design.Document `json:"document"`
}

type RenameDesignRequest struct {
	Name string `json:"name"`
}

type DuplicateDesignRequest struct {
	Name string `json:"name"`
}

type CheckDesignAssetsRequest struct {
	Sha256s []shared.Sha256Digest `json:"sha256s"`
}

type RegisterDesignAssetRequest struct {
	UploadId    artwork.UploadId `json:"uploadId"`
	PixelWidth  int              `json:"pixelWidth"`
	PixelHeight int              `json:"pixelHeight"`
}
