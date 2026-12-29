package pricing

import (
	"fmt"
	"strings"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

// Error is a refusal by the pricing context. Any other error it returns is an infrastructure failure.
type Error interface {
	error
	pricingError()
}

type (
	PricelistNotFound struct {
		Currency shared.Currency `json:"currency"`
	}
	MissingMaterialRate struct {
		MaterialId   shared.MaterialId   `json:"materialId"`
		ComponentKey shared.ComponentKey `json:"componentKey"`
	}
	NoMatchingAreaTier struct {
		MaterialId shared.MaterialId   `json:"materialId"`
		AreaSqM    shared.SquareMeters `json:"areaSqM"`
	}
	MissingDiscreteParam struct {
		Target       Target              `json:"target"`
		ComponentKey shared.ComponentKey `json:"componentKey"`
	}
	MissingDiscreteRate struct {
		Target     Target `json:"target"`
		ParamValue int    `json:"paramValue"`
	}
	MissingLinearLength struct {
		Target       Target              `json:"target"`
		ComponentKey shared.ComponentKey `json:"componentKey"`
	}
	CurrencyMismatch struct {
		Expected shared.Currency `json:"expected"`
		Actual   shared.Currency `json:"actual"`
	}
	PromoCodeNotFound struct {
		Code string `json:"code"`
	}
	PromoCodeInactive struct {
		Code string `json:"code"`
	}
	PromoCodeExpired struct {
		Code string `json:"code"`
	}
	PromoCodeUsageLimitReached struct {
		Code string `json:"code"`
	}
	PromoCodeNotEligible struct {
		Code   string `json:"code"`
		Reason string `json:"reason"`
	}
	// ValidationFailed collects several problems of one request.
	ValidationFailed struct {
		Errors wire.NonEmpty[wire.Sum[Error]] `json:"errors"`
	}
)

var _ = wire.Register(
	wire.Case[PricelistNotFound, Error]("PricelistNotFound"),
	wire.Case[MissingMaterialRate, Error]("MissingMaterialRate"),
	wire.Case[NoMatchingAreaTier, Error]("NoMatchingAreaTier"),
	wire.Case[MissingDiscreteParam, Error]("MissingDiscreteParam"),
	wire.Case[MissingDiscreteRate, Error]("MissingDiscreteRate"),
	wire.Case[MissingLinearLength, Error]("MissingLinearLength"),
	wire.Case[CurrencyMismatch, Error]("CurrencyMismatch"),
	wire.Case[PromoCodeNotFound, Error]("PromoCodeNotFound"),
	wire.Case[PromoCodeInactive, Error]("PromoCodeInactive"),
	wire.Case[PromoCodeExpired, Error]("PromoCodeExpired"),
	wire.Case[PromoCodeUsageLimitReached, Error]("PromoCodeUsageLimitReached"),
	wire.Case[PromoCodeNotEligible, Error]("PromoCodeNotEligible"),
	wire.Case[ValidationFailed, Error]("PricingValidationFailed"),
)

func (PricelistNotFound) pricingError()          {}
func (MissingMaterialRate) pricingError()        {}
func (NoMatchingAreaTier) pricingError()         {}
func (MissingDiscreteParam) pricingError()       {}
func (MissingDiscreteRate) pricingError()        {}
func (MissingLinearLength) pricingError()        {}
func (CurrencyMismatch) pricingError()           {}
func (PromoCodeNotFound) pricingError()          {}
func (PromoCodeInactive) pricingError()          {}
func (PromoCodeExpired) pricingError()           {}
func (PromoCodeUsageLimitReached) pricingError() {}
func (PromoCodeNotEligible) pricingError()       {}
func (ValidationFailed) pricingError()           {}

func (e PricelistNotFound) Error() string {
	return fmt.Sprintf("No active pricelist found for currency %s", e.Currency)
}

func (e MissingMaterialRate) Error() string {
	return fmt.Sprintf("No rate found for material '%s' on component '%s'", e.MaterialId, e.ComponentKey)
}

func (e NoMatchingAreaTier) Error() string {
	return fmt.Sprintf("No area tier covers %s m² for material '%s'", e.AreaSqM, e.MaterialId)
}

func (e MissingDiscreteParam) Error() string {
	return fmt.Sprintf("Discrete parameter required to price %s on '%s'", e.Target.V, e.ComponentKey)
}

func (e MissingDiscreteRate) Error() string {
	return fmt.Sprintf("No discrete rate defined for %s with value %d", e.Target.V, e.ParamValue)
}

func (e MissingLinearLength) Error() string {
	return fmt.Sprintf("Linear length (meters) required to price %s on '%s'", e.Target.V, e.ComponentKey)
}

func (e CurrencyMismatch) Error() string {
	return fmt.Sprintf("Currency mismatch: expected %s, got %s", e.Expected, e.Actual)
}

func (e PromoCodeNotFound) Error() string { return fmt.Sprintf("Promo code '%s' not found", e.Code) }

func (e PromoCodeInactive) Error() string { return fmt.Sprintf("Promo code '%s' is inactive", e.Code) }

func (e PromoCodeExpired) Error() string {
	return fmt.Sprintf("Promo code '%s' is outside its validity window", e.Code)
}

func (e PromoCodeUsageLimitReached) Error() string {
	return fmt.Sprintf("Promo code '%s' has reached its usage limit", e.Code)
}

func (e PromoCodeNotEligible) Error() string {
	return fmt.Sprintf("Promo code '%s' is not eligible: %s", e.Code, e.Reason)
}

func (e ValidationFailed) Error() string {
	messages := make([]string, len(e.Errors))
	for i, inner := range e.Errors {
		messages[i] = inner.V.Error()
	}
	return fmt.Sprintf("Pricing failed with %d error(s): %s", len(messages), strings.Join(messages, "; "))
}
