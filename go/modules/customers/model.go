// Package customers is the bounded context of customer accounts: B2C and B2B profiles, their lifecycle, payment terms
// and the lookup of companies in the public registry.
package customers

import (
	"encoding/json/jsontext"
	"encoding/json/v2"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

type Status string

const (
	PendingApproval Status = "PendingApproval"
	Active          Status = "Active"
	Suspended       Status = "Suspended"
	Deactivated     Status = "Deactivated"
)

var Statuses = []Status{PendingApproval, Active, Suspended, Deactivated}

func (x *Status) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "CustomerStatus", b, Statuses)
}

type CompanyProfile struct {
	LegalName          shared.NonEmptyString  `json:"legalName"`
	RegistrationNumber shared.NonEmptyString  `json:"registrationNumber"`
	VatId              *shared.NonEmptyString `json:"vatId,omitzero"`
	ContactPerson      shared.NonEmptyString  `json:"contactPerson"`
}

func (a CompanyProfile) Equal(b CompanyProfile) bool {
	return a.LegalName == b.LegalName && a.RegistrationNumber == b.RegistrationNumber &&
		equalPtr(a.VatId, b.VatId) && a.ContactPerson == b.ContactPerson
}

type ContactPerson struct {
	FirstName shared.NonEmptyString  `json:"firstName"`
	LastName  shared.NonEmptyString  `json:"lastName"`
	Email     shared.EmailAddress    `json:"email"`
	Phone     *shared.NonEmptyString `json:"phone,omitzero"`
	RoleTitle *shared.NonEmptyString `json:"roleTitle,omitzero"`
}

func (a ContactPerson) Equal(b ContactPerson) bool {
	return a.FirstName == b.FirstName && a.LastName == b.LastName && a.Email == b.Email &&
		equalPtr(a.Phone, b.Phone) && equalPtr(a.RoleTitle, b.RoleTitle)
}

func (a ContactPerson) FullName() string { return string(a.FirstName + " " + a.LastName) }

func equalPtr[T comparable](a, b *T) bool {
	return a == b || a != nil && b != nil && *a == *b
}

type PaymentTerms = wire.Sum[PaymentTermsCase]

type PaymentTermsCase interface{ paymentTerms() }

type (
	PrepaidOnly struct{}
	// NetInvoice lets an active Business or Agency customer pay after delivery.
	NetInvoice struct {
		DueDays     int          `json:"dueDays"`
		CreditLimit shared.Price `json:"creditLimit"`
	}
)

func (PrepaidOnly) paymentTerms() {}
func (NetInvoice) paymentTerms()  {}

var _ = wire.Register(
	wire.Case[PrepaidOnly, PaymentTermsCase]("PrepaidOnly"),
	wire.Case[NetInvoice, PaymentTermsCase]("NetInvoice"),
)

// Actor is who changed an account.
type Actor = wire.Sum[ActorCase]

type ActorCase interface{ customerActor() }

type (
	System       struct{}
	CustomerSelf struct {
		CustomerId shared.CustomerId     `json:"customerId"`
		Name       shared.NonEmptyString `json:"name"`
	}
	Employee struct {
		EmployeeId shared.EmployeeId      `json:"employeeId"`
		Name       *shared.NonEmptyString `json:"name,omitzero"`
	}
)

func (System) customerActor()       {}
func (CustomerSelf) customerActor() {}
func (Employee) customerActor()     {}

var _ = wire.Register(
	wire.Case[System, ActorCase]("System"),
	wire.Case[CustomerSelf, ActorCase]("CustomerSelf"),
	wire.Case[Employee, ActorCase]("Employee"),
)

var SystemActor = Actor{V: System{}}

type AuditEntry struct {
	Action     string         `json:"action"`
	Summary    string         `json:"summary"`
	Actor      Actor          `json:"actor"`
	OccurredAt shared.Instant `json:"occurredAt"`
}

type AccountNote struct {
	Text      shared.NonEmptyString `json:"text"`
	CreatedAt shared.Instant        `json:"createdAt"`
	AuthorId  *shared.EmployeeId    `json:"authorId,omitzero"`
}

// View is a customer account. It is also the form in which accounts are stored and seeded; the rules for changing one
// live in the service. Pricing data and credentials belong to other contexts.
type View struct {
	Id                shared.CustomerId      `json:"id"`
	Segment           shared.CustomerSegment `json:"segment"`
	Status            Status                 `json:"status"`
	Tier              shared.CustomerTier    `json:"tier"`
	Company           *CompanyProfile        `json:"company,omitzero"`
	Contact           ContactPerson          `json:"contact"`
	BillingAddress    shared.Address         `json:"billingAddress"`
	ShippingAddresses []shared.Address       `json:"shippingAddresses"`
	PaymentTerms      PaymentTerms           `json:"paymentTerms"`
	// Tags is a set.
	Tags               []string        `json:"tags"`
	CreatedAt          shared.Instant  `json:"createdAt"`
	Notes              []AccountNote   `json:"notes"`
	AdditionalContacts []ContactPerson `json:"additionalContacts"`
	// DefaultShippingIndex points into ShippingAddresses.
	DefaultShippingIndex *int         `json:"defaultShippingIndex,omitzero"`
	AuditLog             []AuditEntry `json:"auditLog"`
}

// DefaultShippingAddress falls back to the first address; nil when there is none.
func (v *View) DefaultShippingAddress() *shared.Address {
	if len(v.ShippingAddresses) == 0 {
		return nil
	}
	if i := v.DefaultShippingIndex; i != nil && *i >= 0 && *i < len(v.ShippingAddresses) {
		return &v.ShippingAddresses[*i]
	}
	return &v.ShippingAddresses[0]
}

// IsActiveB2b reports whether the customer gets B2B terms (higher artwork limits, agreements, …).
func (v *View) IsActiveB2b() bool { return v.Status == Active && v.Segment.IsB2B() }

// Filter selects the customers matching every field that is set. Query is a case-insensitive substring of the id, a
// contact's name or e-mail, the company's name, IČO or DIČ, or a tag.
type Filter struct {
	Status  *Status                 `json:"status,omitzero"`
	Segment *shared.CustomerSegment `json:"segment,omitzero"`
	Tier    *shared.CustomerTier    `json:"tier,omitzero"`
	Query   *string                 `json:"query,omitzero"`
}

type RegisterCmd struct {
	Id                   shared.CustomerId      `json:"id"`
	Segment              shared.CustomerSegment `json:"segment"`
	Company              *CompanyProfile        `json:"company,omitzero"`
	Contact              ContactPerson          `json:"contact"`
	BillingAddress       shared.Address         `json:"billingAddress"`
	AdditionalContacts   []ContactPerson        `json:"additionalContacts"`
	ShippingAddresses    []shared.Address       `json:"shippingAddresses"`
	DefaultShippingIndex *int                   `json:"defaultShippingIndex,omitzero"`
}

type UpdateProfileCmd struct {
	Id             shared.CustomerId `json:"id"`
	Company        *CompanyProfile   `json:"company,omitzero"`
	Contact        ContactPerson     `json:"contact"`
	BillingAddress shared.Address    `json:"billingAddress"`
	Tags           []string          `json:"tags"`
	// AdditionalContacts and ShippingAddresses: nil keeps the current list, an empty one clears it.
	AdditionalContacts   []ContactPerson  `json:"additionalContacts,omitzero"`
	ShippingAddresses    []shared.Address `json:"shippingAddresses,omitzero"`
	DefaultShippingIndex *int             `json:"defaultShippingIndex,omitzero"`
	Actor                Actor            `json:"actor" wire:"default"`
}

func (x *UpdateProfileCmd) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain UpdateProfileCmd
	v := plain{Actor: SystemActor}
	if err := json.UnmarshalDecode(dec, &v); err != nil {
		return err
	}
	*x = UpdateProfileCmd(v)
	return nil
}

type UpdateAddressesCmd struct {
	Id                   shared.CustomerId `json:"id"`
	BillingAddress       shared.Address    `json:"billingAddress"`
	ShippingAddresses    []shared.Address  `json:"shippingAddresses"`
	DefaultShippingIndex *int              `json:"defaultShippingIndex,omitzero"`
	Actor                Actor             `json:"actor" wire:"default"`
}

func (x *UpdateAddressesCmd) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain UpdateAddressesCmd
	v := plain{Actor: SystemActor}
	if err := json.UnmarshalDecode(dec, &v); err != nil {
		return err
	}
	*x = UpdateAddressesCmd(v)
	return nil
}

// Identifier is what a customer can be found by.
type Identifier = wire.Sum[IdentifierCase]

type IdentifierCase interface{ customerIdentifier() }

type (
	Email struct {
		Email shared.EmailAddress `json:"email"`
	}
	CompanyRegNo struct {
		RegistrationNumber shared.NonEmptyString `json:"registrationNumber"`
	}
	VatId struct {
		VatId shared.NonEmptyString `json:"vatId"`
	}
)

func (Email) customerIdentifier()        {}
func (CompanyRegNo) customerIdentifier() {}
func (VatId) customerIdentifier()        {}

var _ = wire.Register(
	wire.Case[Email, IdentifierCase]("Email"),
	wire.Case[CompanyRegNo, IdentifierCase]("CompanyRegNo"),
	wire.Case[VatId, IdentifierCase]("VatId"),
)
