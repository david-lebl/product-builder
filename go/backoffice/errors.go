package backoffice

import (
	"errors"
	"fmt"
	"strings"

	"mpbuilder/modules/artwork"
	"mpbuilder/modules/catalog"
	"mpbuilder/modules/customers"
	"mpbuilder/modules/design"
	"mpbuilder/modules/identity"
	"mpbuilder/modules/ordering"
	"mpbuilder/modules/pricing"
	"mpbuilder/shared"
	"mpbuilder/wire"
)

// Error is a refusal by the backoffice. Any other error it returns is an infrastructure failure.
type Error interface {
	error
	backofficeError()
}

type (
	Unauthenticated struct {
		Reason string `json:"reason"`
	}
	Forbidden struct {
		RequiredRoles []identity.EmployeeRole `json:"requiredRoles"`
		ActualRoles   []identity.EmployeeRole `json:"actualRoles"`
	}
	// NotAnEmployeeSession refuses customers and guests.
	NotAnEmployeeSession struct{}
	CatalogFailure       struct {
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
	OrderFailure struct {
		Cause wire.Sum[ordering.Error] `json:"error"`
	}
	ArtworkFailure struct {
		Cause wire.Sum[artwork.Error] `json:"error"`
	}
	DesignFailure struct {
		Cause wire.Sum[design.Error] `json:"error"`
	}
	CompanyLookupFailure struct {
		Cause wire.Sum[customers.CompanyLookupError] `json:"error"`
	}
	PresetNotFound struct {
		CategoryId shared.CategoryId `json:"categoryId"`
		PresetId   catalog.PresetId  `json:"presetId"`
	}
)

var _ = wire.Register(
	wire.Case[Unauthenticated, Error]("Unauthenticated"),
	wire.Case[Forbidden, Error]("Forbidden"),
	wire.Case[NotAnEmployeeSession, Error]("NotAnEmployeeSession"),
	wire.Case[CatalogFailure, Error]("CatalogFailure"),
	wire.Case[PricingFailure, Error]("PricingFailure"),
	wire.Case[CustomerFailure, Error]("CustomerFailure"),
	wire.Case[IdentityFailure, Error]("IdentityFailure"),
	wire.Case[OrderFailure, Error]("OrderFailure"),
	wire.Case[ArtworkFailure, Error]("ArtworkFailure"),
	wire.Case[DesignFailure, Error]("DesignFailure"),
	wire.Case[CompanyLookupFailure, Error]("CompanyLookupFailure"),
	wire.Case[PresetNotFound, Error]("PresetNotFound"),
)

func (Unauthenticated) backofficeError()      {}
func (Forbidden) backofficeError()            {}
func (NotAnEmployeeSession) backofficeError() {}
func (CatalogFailure) backofficeError()       {}
func (PricingFailure) backofficeError()       {}
func (CustomerFailure) backofficeError()      {}
func (IdentityFailure) backofficeError()      {}
func (OrderFailure) backofficeError()         {}
func (ArtworkFailure) backofficeError()       {}
func (DesignFailure) backofficeError()        {}
func (CompanyLookupFailure) backofficeError() {}
func (PresetNotFound) backofficeError()       {}

func (e Unauthenticated) Error() string { return e.Reason }
func (e Forbidden) Error() string {
	return fmt.Sprintf("Access denied: requires one of [%s], but caller has [%s]",
		roleNames(e.RequiredRoles), roleNames(e.ActualRoles))
}
func (NotAnEmployeeSession) Error() string   { return "Backoffice requires an employee account" }
func (e CatalogFailure) Error() string       { return e.Cause.V.Error() }
func (e PricingFailure) Error() string       { return e.Cause.V.Error() }
func (e CustomerFailure) Error() string      { return e.Cause.V.Error() }
func (e IdentityFailure) Error() string      { return e.Cause.V.Error() }
func (e OrderFailure) Error() string         { return e.Cause.V.Error() }
func (e ArtworkFailure) Error() string       { return e.Cause.V.Error() }
func (e DesignFailure) Error() string        { return e.Cause.V.Error() }
func (e CompanyLookupFailure) Error() string { return e.Cause.V.Error() }
func (e PresetNotFound) Error() string {
	return fmt.Sprintf("Preset '%s' not found in category '%s'", e.PresetId, e.CategoryId)
}

func roleNames(roles []identity.EmployeeRole) string {
	names := make([]string, len(roles))
	for i, r := range roles {
		names[i] = string(r)
	}
	return strings.Join(names, ", ")
}

// wrap turns a context's refusal in the results of a service call into the backoffice's error for it.
func wrap[A any](v A, err error) (A, error) { return v, wrapError(err) }

func wrapError(err error) error {
	if err == nil {
		return nil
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
	if e, ok := errors.AsType[ordering.Error](err); ok {
		return OrderFailure{wire.Of(e)}
	}
	if e, ok := errors.AsType[artwork.Error](err); ok {
		return ArtworkFailure{wire.Of(e)}
	}
	if e, ok := errors.AsType[design.Error](err); ok {
		return DesignFailure{wire.Of(e)}
	}
	if e, ok := errors.AsType[customers.CompanyLookupError](err); ok {
		return CompanyLookupFailure{wire.Of(e)}
	}
	return err
}
