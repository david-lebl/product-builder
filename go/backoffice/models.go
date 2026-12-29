package backoffice

import (
	"encoding/json/jsontext"
	"encoding/json/v2"

	"mpbuilder/modules/artwork"
	"mpbuilder/modules/catalog"
	"mpbuilder/modules/customers"
	"mpbuilder/modules/design"
	"mpbuilder/modules/identity"
	"mpbuilder/modules/ordering"
	"mpbuilder/modules/pricing"
	"mpbuilder/shared"
)

type StaffAuthResult struct {
	Session  identity.AuthSession `json:"session"`
	Employee identity.Employee    `json:"employee"`
}

type DashboardSummary struct {
	TotalOrders            int                   `json:"totalOrders"`
	OrdersAwaitingIntake   int                   `json:"ordersAwaitingIntake"`
	OrdersAwaitingPayment  int                   `json:"ordersAwaitingPayment"`
	OrdersAccepted         int                   `json:"ordersAccepted"`
	OrdersInProduction     int                   `json:"ordersInProduction"`
	OrdersReadyForDispatch int                   `json:"ordersReadyForDispatch"`
	OrdersOnHold           int                   `json:"ordersOnHold"`
	OrdersCompleted        int                   `json:"ordersCompleted"`
	PendingB2BCustomers    int                   `json:"pendingB2BCustomers"`
	TotalCustomers         int                   `json:"totalCustomers"`
	ActivePromoCodes       int                   `json:"activePromoCodes"`
	CatalogCategoryCount   int                   `json:"catalogCategoryCount"`
	CatalogMaterialCount   int                   `json:"catalogMaterialCount"`
	RecentOrders           []*ordering.OrderView `json:"recentOrders"`
	PendingCustomers       []*customers.View     `json:"pendingCustomers"`
}

// CustomerArtworkEntry is an artwork with the order line it belongs to.
type CustomerArtworkEntry struct {
	Artwork     *artwork.SubmissionView `json:"artwork"`
	OrderId     shared.OrderId          `json:"orderId"`
	OrderNumber ordering.OrderNumber    `json:"orderNumber"`
	OrderStatus ordering.OrderStatus    `json:"orderStatus"`
	LineIndex   int                     `json:"lineIndex"`
	ProductName shared.LocalizedString  `json:"productName"`
}

type CustomerDetailView struct {
	Customer   *customers.View                   `json:"customer"`
	Orders     []*ordering.OrderView             `json:"orders"`
	Agreements []*pricing.CustomerPriceAgreement `json:"agreements"`
	Artworks   []CustomerArtworkEntry            `json:"artworks"` // newest first
}

// StaffArtworkUploadPayload names the staged uploads to claim and what staff know about the file. Its name, format and
// size come from the verified upload.
type StaffArtworkUploadPayload struct {
	File          artwork.FileUpload `json:"file"`
	ResolutionDpi int                `json:"resolutionDpi" wire:"default"`
	BleedMm       int                `json:"bleedMm" wire:"default"`
	ColorSpace    artwork.ColorSpace `json:"colorSpace" wire:"default"`
	PageCount     *int               `json:"pageCount,omitzero"`
	FontsEmbedded bool               `json:"fontsEmbedded" wire:"default"`
}

// NewStaffArtworkUploadPayload describes a file that is ready for print: 300 DPI, 3 mm bleed, CMYK, embedded fonts.
func NewStaffArtworkUploadPayload(file artwork.FileUpload) StaffArtworkUploadPayload {
	return StaffArtworkUploadPayload{
		File: file, ResolutionDpi: 300, BleedMm: 3, ColorSpace: artwork.ColorSpaceCMYK, FontsEmbedded: true,
	}
}

func (x *StaffArtworkUploadPayload) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain StaffArtworkUploadPayload
	*x = NewStaffArtworkUploadPayload(artwork.FileUpload{})
	return json.UnmarshalDecode(dec, (*plain)(x))
}

func (x StaffArtworkUploadPayload) extractedSpecs(trimSize shared.Dimension2D, pageCount int) artwork.ExtractedFileSpecs {
	return artwork.ExtractedFileSpecs{
		ResolutionDpi: x.ResolutionDpi,
		TrimSize:      trimSize,
		Bleed:         shared.UncheckedNonNegativeMm(shared.Dec(int64(max(0, x.BleedMm)))),
		ColorSpace:    x.ColorSpace,
		PageCount:     pageCount,
		FontsEmbedded: x.FontsEmbedded,
	}
}

// MarginSimulationCmd prices a preset of the catalog as if a customer had ordered it.
type MarginSimulationCmd struct {
	CategoryId   shared.CategoryId         `json:"categoryId"`
	PresetId     catalog.PresetId          `json:"presetId"`
	Quantity     shared.Quantity           `json:"quantity"`
	Currency     shared.Currency           `json:"currency"`
	Speed        shared.ManufacturingSpeed `json:"speed" wire:"default"`
	CustomerId   *shared.CustomerId        `json:"customerId,omitzero"`
	CustomerTier *shared.CustomerTier      `json:"customerTier,omitzero"`
	PromoCode    *string                   `json:"promoCode,omitzero"`
}

func (x *MarginSimulationCmd) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain MarginSimulationCmd
	*x = MarginSimulationCmd{Speed: shared.SpeedStandard}
	return json.UnmarshalDecode(dec, (*plain)(x))
}

type MarginSimulationResult struct {
	Quote           *pricing.PriceQuote     `json:"quote"`
	Margin          *pricing.MarginAnalysis `json:"margin"`
	SheetsUsedTotal int                     `json:"sheetsUsedTotal"`
}

type StoreDeliverySettingsView struct {
	PickupLocations    []ordering.ShopPickupLocation                       `json:"pickupLocations"`
	CouriersByCurrency map[shared.Currency][]ordering.CourierServiceOption `json:"couriersByCurrency"`
	BankAccounts       map[shared.Currency]ordering.BankAccountConfig      `json:"bankAccounts"`
}

// Request bodies.
type (
	StaffLoginRequest struct {
		Email    shared.EmailAddress   `json:"email"`
		Password shared.NonEmptyString `json:"password"`
	}
	NoteRequest struct {
		Note *shared.NonEmptyString `json:"note,omitzero"`
	}
	ReasonRequest struct {
		Reason shared.NonEmptyString `json:"reason"`
	}
	TextRequest struct {
		Text shared.NonEmptyString `json:"text"`
	}
	AdvanceStageRequest struct {
		Target ordering.OrderStatus   `json:"target"`
		Note   *shared.NonEmptyString `json:"note,omitzero"`
	}
	PaymentStatusRequest struct {
		Status ordering.PaymentStatus `json:"status"`
		Note   *shared.NonEmptyString `json:"note,omitzero"`
	}
	ApproveArtworkRequest struct {
		OverrideFailures bool `json:"overrideFailures" wire:"default"`
	}
	StaffOrderLineArtworkRequest struct {
		LineIndex    int                       `json:"lineIndex"`
		ComponentKey shared.ComponentKey       `json:"componentKey"`
		Payload      StaffArtworkUploadPayload `json:"payload"`
	}
	DeleteAgreementRequest struct {
		Target   pricing.AgreementTarget `json:"target"`
		Currency shared.Currency         `json:"currency"`
	}
	ActiveRequest struct {
		Active bool `json:"active"`
	}
	TierRequest struct {
		Tier shared.CustomerTier `json:"tier"`
	}
	RolesRequest struct {
		Roles []identity.EmployeeRole `json:"roles"`
	}
	PasswordResetRequest struct {
		Email       shared.EmailAddress   `json:"email"`
		NewPassword shared.NonEmptyString `json:"newPassword"`
	}
	GenerateProductionPdfRequest struct {
		SnapshotId shared.DesignSnapshotId    `json:"snapshotId"`
		ProfileId  design.ProductionProfileId `json:"profileId"`
	}
)
