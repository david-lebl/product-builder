package customers

import (
	"fmt"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

// Error is a refusal by the customers service. Any other error it returns is an infrastructure failure.
type Error interface {
	error
	customerError()
}

type (
	NotFound struct {
		Id shared.CustomerId `json:"id"`
	}
	NotFoundByIdentifier struct {
		Identifier Identifier `json:"identifier"`
	}
	EmailAlreadyRegistered struct {
		Email shared.EmailAddress `json:"email"`
	}
	CustomerIdAlreadyExists struct {
		Id shared.CustomerId `json:"id"`
	}
	CompanyProfileRequired struct {
		Segment shared.CustomerSegment `json:"segment"`
	}
	MultipleContactsNotAllowed struct {
		Segment shared.CustomerSegment `json:"segment"`
	}
	InvalidStatusTransition struct {
		Id   shared.CustomerId `json:"id"`
		From Status            `json:"from"`
		To   Status            `json:"to"`
	}
	NetInvoiceNotEligible struct {
		Id     shared.CustomerId `json:"id"`
		Reason string            `json:"reason"`
	}
	InvalidCreditTerms struct {
		Detail string `json:"detail"`
	}
	InvalidCompanyIdentifier struct {
		Detail string `json:"detail"`
	}
)

var _ = wire.Register(
	wire.Case[NotFound, Error]("NotFound"),
	wire.Case[NotFoundByIdentifier, Error]("NotFoundByIdentifier"),
	wire.Case[EmailAlreadyRegistered, Error]("EmailAlreadyRegistered"),
	wire.Case[CustomerIdAlreadyExists, Error]("CustomerIdAlreadyExists"),
	wire.Case[CompanyProfileRequired, Error]("CompanyProfileRequired"),
	wire.Case[MultipleContactsNotAllowed, Error]("MultipleContactsNotAllowed"),
	wire.Case[InvalidStatusTransition, Error]("InvalidStatusTransition"),
	wire.Case[NetInvoiceNotEligible, Error]("NetInvoiceNotEligible"),
	wire.Case[InvalidCreditTerms, Error]("InvalidCreditTerms"),
	wire.Case[InvalidCompanyIdentifier, Error]("InvalidCompanyIdentifier"),
)

func (NotFound) customerError()                   {}
func (NotFoundByIdentifier) customerError()       {}
func (EmailAlreadyRegistered) customerError()     {}
func (CustomerIdAlreadyExists) customerError()    {}
func (CompanyProfileRequired) customerError()     {}
func (MultipleContactsNotAllowed) customerError() {}
func (InvalidStatusTransition) customerError()    {}
func (NetInvoiceNotEligible) customerError()      {}
func (InvalidCreditTerms) customerError()         {}
func (InvalidCompanyIdentifier) customerError()   {}

func (e NotFound) Error() string { return fmt.Sprintf("Customer '%s' not found", e.Id) }

func (e NotFoundByIdentifier) Error() string {
	return "Customer not found for identifier " + shared.ShowCase(e.Identifier)
}

func (e EmailAlreadyRegistered) Error() string {
	return fmt.Sprintf("Email '%s' is already registered", e.Email)
}

func (e CustomerIdAlreadyExists) Error() string {
	return fmt.Sprintf("Customer ID '%s' is already in use", e.Id)
}

func (e CompanyProfileRequired) Error() string {
	return fmt.Sprintf("Company profile is required for %s customers", e.Segment)
}

func (e MultipleContactsNotAllowed) Error() string {
	return fmt.Sprintf("Additional contact persons are only supported for Business and Agency accounts (got %s)", e.Segment)
}

func (e InvalidStatusTransition) Error() string {
	return fmt.Sprintf("Cannot transition customer '%s' from %s to %s", e.Id, e.From, e.To)
}

func (e NetInvoiceNotEligible) Error() string {
	return fmt.Sprintf("Customer '%s' is not eligible for NetInvoice terms: %s", e.Id, e.Reason)
}

func (e InvalidCreditTerms) Error() string { return "Invalid credit terms: " + e.Detail }

func (e InvalidCompanyIdentifier) Error() string { return "Invalid company identifier: " + e.Detail }

// CompanyLookupError is a failed look-up in a [CompanyRegistry].
type CompanyLookupError interface {
	error
	companyLookupError()
}

type (
	InvalidIdentifier struct {
		Input  string `json:"input"`
		Reason string `json:"reason"`
	}
	// NotResolvable is the DIČ of a natural person: it contains a birth number, not the IČO the registry needs.
	NotResolvable struct {
		Input string `json:"input"`
	}
	CompanyNotFound struct {
		RegistrationNumber string `json:"registrationNumber"`
	}
	RegistryUnavailable struct {
		Detail string `json:"detail"`
	}
)

var _ = wire.Register(
	wire.Case[InvalidIdentifier, CompanyLookupError]("InvalidIdentifier"),
	wire.Case[NotResolvable, CompanyLookupError]("NotResolvable"),
	wire.Case[CompanyNotFound, CompanyLookupError]("NotFound"),
	wire.Case[RegistryUnavailable, CompanyLookupError]("RegistryUnavailable"),
)

func (InvalidIdentifier) companyLookupError()   {}
func (NotResolvable) companyLookupError()       {}
func (CompanyNotFound) companyLookupError()     {}
func (RegistryUnavailable) companyLookupError() {}

func (e InvalidIdentifier) Error() string {
	return fmt.Sprintf("'%s' is not a valid IČO or DIČ: %s", e.Input, e.Reason)
}

func (e NotResolvable) Error() string {
	return fmt.Sprintf("DIČ '%s' belongs to a natural person; search by IČO instead", e.Input)
}

func (e CompanyNotFound) Error() string {
	return fmt.Sprintf("No company with IČO '%s' is registered", e.RegistrationNumber)
}

func (e RegistryUnavailable) Error() string {
	return "The company registry is unavailable: " + e.Detail
}
