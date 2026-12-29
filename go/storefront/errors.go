package storefront

import (
	"errors"
	"fmt"

	"mpbuilder/modules/artwork"
	"mpbuilder/modules/catalog"
	"mpbuilder/modules/customers"
	"mpbuilder/modules/design"
	"mpbuilder/modules/identity"
	"mpbuilder/modules/manufacturing"
	"mpbuilder/modules/ordering"
	"mpbuilder/modules/pricing"
	"mpbuilder/shared"
	"mpbuilder/wire"
)

// Error is a refusal by the storefront: one of its own, or that of a context in its wrapper. Any other error is an
// infrastructure failure.
type Error interface {
	error
	storefrontError()
}

type (
	CatalogFailure struct {
		Cause wire.Sum[catalog.Error] `json:"error"`
	}
	PricingFailure struct {
		Cause wire.Sum[pricing.Error] `json:"error"`
	}
	CustomerFailure struct {
		Cause wire.Sum[customers.Error] `json:"error"`
	}
	IdentityFailure struct {
		Cause wire.Sum[identity.Error] `json:"error"`
	}
	ArtworkFailure struct {
		Cause wire.Sum[artwork.Error] `json:"error"`
	}
	DesignFailure struct {
		Cause wire.Sum[design.Error] `json:"error"`
	}
	OrderFailure struct {
		Cause wire.Sum[ordering.Error] `json:"error"`
	}
	ManufacturingFailure struct {
		Cause wire.Sum[manufacturing.Error] `json:"error"`
	}
	CompanyLookupFailure struct {
		Cause wire.Sum[customers.CompanyLookupError] `json:"error"`
	}

	PresetNotFound struct {
		CategoryId shared.CategoryId `json:"categoryId"`
		PresetId   catalog.PresetId  `json:"presetId"`
	}
	// NotACustomerSession is a guest asking for something only an account has.
	NotACustomerSession struct{}
	NotAShopperSession  struct{}
	OrderNotOwned       struct {
		OrderId shared.OrderId `json:"orderId"`
	}
	OrderAlreadyAcceptedForArtwork struct {
		OrderId shared.OrderId       `json:"orderId"`
		Status  ordering.OrderStatus `json:"status"`
	}
	PaymentMethodNotAllowed struct {
		Method ordering.PaymentMethod `json:"method"`
		Reason string                 `json:"reason"`
	}
	UnsupportedCurrencyConversion struct {
		From shared.Currency `json:"from"`
		To   shared.Currency `json:"to"`
	}
	// DraftArtworkNotOwned also answers unknown ids, so that nobody can find out which ids exist.
	DraftArtworkNotOwned struct {
		ArtworkId shared.ArtworkId `json:"artworkId"`
	}
)

var _ = wire.Register(
	wire.Case[CatalogFailure, Error]("CatalogFailure"),
	wire.Case[PricingFailure, Error]("PricingFailure"),
	wire.Case[CustomerFailure, Error]("CustomerFailure"),
	wire.Case[IdentityFailure, Error]("IdentityFailure"),
	wire.Case[ArtworkFailure, Error]("ArtworkFailure"),
	wire.Case[DesignFailure, Error]("DesignFailure"),
	wire.Case[OrderFailure, Error]("OrderFailure"),
	wire.Case[ManufacturingFailure, Error]("ManufacturingFailure"),
	wire.Case[CompanyLookupFailure, Error]("CompanyLookupFailure"),
	wire.Case[PresetNotFound, Error]("PresetNotFound"),
	wire.Case[NotACustomerSession, Error]("NotACustomerSession"),
	wire.Case[NotAShopperSession, Error]("NotAShopperSession"),
	wire.Case[OrderNotOwned, Error]("OrderNotOwned"),
	wire.Case[OrderAlreadyAcceptedForArtwork, Error]("OrderAlreadyAcceptedForArtwork"),
	wire.Case[PaymentMethodNotAllowed, Error]("PaymentMethodNotAllowed"),
	wire.Case[UnsupportedCurrencyConversion, Error]("UnsupportedCurrencyConversion"),
	wire.Case[DraftArtworkNotOwned, Error]("DraftArtworkNotOwned"),
)

func (CatalogFailure) storefrontError()                 {}
func (PricingFailure) storefrontError()                 {}
func (CustomerFailure) storefrontError()                {}
func (IdentityFailure) storefrontError()                {}
func (ArtworkFailure) storefrontError()                 {}
func (DesignFailure) storefrontError()                  {}
func (OrderFailure) storefrontError()                   {}
func (ManufacturingFailure) storefrontError()           {}
func (CompanyLookupFailure) storefrontError()           {}
func (PresetNotFound) storefrontError()                 {}
func (NotACustomerSession) storefrontError()            {}
func (NotAShopperSession) storefrontError()             {}
func (OrderNotOwned) storefrontError()                  {}
func (OrderAlreadyAcceptedForArtwork) storefrontError() {}
func (PaymentMethodNotAllowed) storefrontError()        {}
func (UnsupportedCurrencyConversion) storefrontError()  {}
func (DraftArtworkNotOwned) storefrontError()           {}

func (e CatalogFailure) Error() string       { return e.Cause.V.Error() }
func (e PricingFailure) Error() string       { return e.Cause.V.Error() }
func (e CustomerFailure) Error() string      { return e.Cause.V.Error() }
func (e IdentityFailure) Error() string      { return e.Cause.V.Error() }
func (e ArtworkFailure) Error() string       { return e.Cause.V.Error() }
func (e DesignFailure) Error() string        { return e.Cause.V.Error() }
func (e OrderFailure) Error() string         { return e.Cause.V.Error() }
func (e ManufacturingFailure) Error() string { return e.Cause.V.Error() }
func (e CompanyLookupFailure) Error() string { return e.Cause.V.Error() }

func (e PresetNotFound) Error() string {
	return fmt.Sprintf("Preset '%s' not found in category '%s'", e.PresetId, e.CategoryId)
}

func (NotACustomerSession) Error() string {
	return "This requires signing in with a customer account"
}

func (NotAShopperSession) Error() string {
	return "Staff sessions cannot use the storefront; continue as a guest or sign in as a customer"
}

func (e OrderNotOwned) Error() string {
	return fmt.Sprintf("Order '%s' does not belong to the signed-in customer", e.OrderId)
}

func (e OrderAlreadyAcceptedForArtwork) Error() string {
	return fmt.Sprintf("Artwork uploads are locked for order '%s' because it is already in status %s",
		e.OrderId, shared.ShowCase(e.Status))
}

func (e PaymentMethodNotAllowed) Error() string {
	return fmt.Sprintf("Payment method %s is not allowed: %s", e.Method, e.Reason)
}

func (e UnsupportedCurrencyConversion) Error() string {
	return fmt.Sprintf("Currency conversion from %s to %s is not supported", e.From, e.To)
}

func (e DraftArtworkNotOwned) Error() string {
	return fmt.Sprintf("Artwork '%s' is not a draft of this session", e.ArtworkId)
}

// wrapError puts a context's refusal into its wrapper. It leaves nil, the storefront's own errors and infrastructure
// failures alone.
func wrapError(err error) error {
	if err == nil {
		return nil
	}
	if _, ok := errors.AsType[Error](err); ok {
		return err
	}
	if e, ok := errors.AsType[catalog.Error](err); ok {
		return CatalogFailure{wire.Of(e)}
	}
	if e, ok := errors.AsType[pricing.Error](err); ok {
		return PricingFailure{wire.Of(e)}
	}
	if e, ok := errors.AsType[customers.Error](err); ok {
		return CustomerFailure{wire.Of(e)}
	}
	if e, ok := errors.AsType[identity.Error](err); ok {
		return IdentityFailure{wire.Of(e)}
	}
	if e, ok := errors.AsType[artwork.Error](err); ok {
		return ArtworkFailure{wire.Of(e)}
	}
	if e, ok := errors.AsType[design.Error](err); ok {
		return DesignFailure{wire.Of(e)}
	}
	if e, ok := errors.AsType[ordering.Error](err); ok {
		return OrderFailure{wire.Of(e)}
	}
	if e, ok := errors.AsType[manufacturing.Error](err); ok {
		return ManufacturingFailure{wire.Of(e)}
	}
	if e, ok := errors.AsType[customers.CompanyLookupError](err); ok {
		return CompanyLookupFailure{wire.Of(e)}
	}
	return err
}

// wrap applies [wrapError] to the results of a service call.
func wrap[A any](v A, err error) (A, error) { return v, wrapError(err) }
