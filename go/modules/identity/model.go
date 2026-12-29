// Package identity is the bounded context of authentication: credentials, one-time codes, sessions and the staff
// directory.
package identity

import (
	"fmt"
	"regexp"
	"strings"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

// SessionToken is a bearer token. Whoever has it acts as the subject of its session.
type SessionToken string

func NewSessionToken(raw string) (SessionToken, error) {
	return wire.NonBlank[SessionToken]("SessionToken", raw)
}

func (x *SessionToken) UnmarshalText(b []byte) error {
	return wire.DecodeText(x, "SessionToken", b, NewSessionToken)
}

type OtpChallengeId string

func NewOtpChallengeId(raw string) (OtpChallengeId, error) {
	return wire.NonBlank[OtpChallengeId]("OtpChallengeId", raw)
}

func (x *OtpChallengeId) UnmarshalText(b []byte) error {
	return wire.DecodeText(x, "OtpChallengeId", b, NewOtpChallengeId)
}

// OtpCode is a one-time code of six digits.
type OtpCode string

var otpCodePattern = regexp.MustCompile(`^[0-9]{6}$`)

func NewOtpCode(raw string) (OtpCode, error) {
	t := strings.TrimSpace(raw)
	if !otpCodePattern.MatchString(t) {
		return "", fmt.Errorf("OtpCode must be exactly 6 digits, got '%s'", raw)
	}
	return OtpCode(t), nil
}

func (x *OtpCode) UnmarshalText(b []byte) error { return wire.DecodeText(x, "OtpCode", b, NewOtpCode) }

type EmployeeRole string

const (
	RoleOperator EmployeeRole = "Operator"
	RolePrepress EmployeeRole = "Prepress"
	RoleManager  EmployeeRole = "Manager"
	RoleAdmin    EmployeeRole = "Admin"
)

var EmployeeRoles = []EmployeeRole{RoleOperator, RolePrepress, RoleManager, RoleAdmin}

func (x *EmployeeRole) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "EmployeeRole", b, EmployeeRoles)
}

type AuthMethod string

const (
	MethodPassword AuthMethod = "Password"
	MethodOtp      AuthMethod = "Otp"
)

var AuthMethods = []AuthMethod{MethodPassword, MethodOtp}

func (x *AuthMethod) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "AuthMethod", b, AuthMethods)
}

// Principal is an authenticated person. Do not compare principals with ==: an Employee contains a slice.
type Principal = wire.Sum[PrincipalCase]

type PrincipalCase interface{ principal() }

type (
	Customer struct {
		CustomerId  shared.CustomerId     `json:"customerId"`
		DisplayName shared.NonEmptyString `json:"displayName"`
		Email       shared.EmailAddress   `json:"email"`
	}
	Employee struct {
		EmployeeId  shared.EmployeeId     `json:"employeeId"`
		DisplayName shared.NonEmptyString `json:"displayName"`
		Email       shared.EmailAddress   `json:"email"`
		// Roles is a set.
		Roles []EmployeeRole `json:"roles"`
	}
)

func (Customer) principal() {}
func (Employee) principal() {}

var _ = wire.Register(
	wire.Case[Customer, PrincipalCase]("Customer"),
	wire.Case[Employee, PrincipalCase]("Employee"),
)

func PrincipalEmail(p Principal) shared.EmailAddress {
	switch p := p.V.(type) {
	case Customer:
		return p.Email
	case Employee:
		return p.Email
	default:
		panic(fmt.Sprintf("unknown principal %T", p))
	}
}

func PrincipalName(p Principal) shared.NonEmptyString {
	switch p := p.V.(type) {
	case Customer:
		return p.DisplayName
	case Employee:
		return p.DisplayName
	default:
		panic(fmt.Sprintf("unknown principal %T", p))
	}
}

// LoginIdentifier is what a customer asks for a one-time code with.
type LoginIdentifier = wire.Sum[LoginIdentifierCase]

type LoginIdentifierCase interface{ loginIdentifier() }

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

func (Email) loginIdentifier()        {}
func (CompanyRegNo) loginIdentifier() {}
func (VatId) loginIdentifier()        {}

var _ = wire.Register(
	wire.Case[Email, LoginIdentifierCase]("Email"),
	wire.Case[CompanyRegNo, LoginIdentifierCase]("CompanyRegNo"),
	wire.Case[VatId, LoginIdentifierCase]("VatId"),
)

// SessionSubject is who a session acts for.
type SessionSubject = wire.Sum[SessionSubjectCase]

type SessionSubjectCase interface{ sessionSubject() }

type (
	// Guest is an anonymous storefront visitor.
	Guest struct {
		GuestId shared.GuestId `json:"guestId"`
	}
	Authenticated struct {
		Principal Principal  `json:"principal"`
		Method    AuthMethod `json:"method"`
	}
)

func (Guest) sessionSubject()         {}
func (Authenticated) sessionSubject() {}

var _ = wire.Register(
	wire.Case[Guest, SessionSubjectCase]("Guest"),
	wire.Case[Authenticated, SessionSubjectCase]("Authenticated"),
)

// AuthSession is a bearer session. Every storefront client has one, a guest's until sign-in; staff only have
// authenticated ones.
type AuthSession struct {
	Token     SessionToken   `json:"token"`
	Subject   SessionSubject `json:"subject"`
	IssuedAt  shared.Instant `json:"issuedAt"`
	ExpiresAt shared.Instant `json:"expiresAt"`
}

// Principal is nil for a guest.
func (s AuthSession) Principal() *Principal {
	if a, ok := s.Subject.V.(Authenticated); ok {
		return &a.Principal
	}
	return nil
}

// Customer is nil unless a customer is signed in.
func (s AuthSession) Customer() *Customer {
	if p := s.Principal(); p != nil {
		if c, ok := p.V.(Customer); ok {
			return &c
		}
	}
	return nil
}

// Employee is nil unless an employee is signed in.
func (s AuthSession) Employee() *Employee {
	if p := s.Principal(); p != nil {
		if e, ok := p.V.(Employee); ok {
			return &e
		}
	}
	return nil
}

// Shopper is nil for staff, who never own carts or drafts.
func (s AuthSession) Shopper() *shared.Shopper {
	if g, ok := s.Subject.V.(Guest); ok {
		return shared.Ptr(shared.GuestShopper(g.GuestId))
	}
	if c := s.Customer(); c != nil {
		return shared.Ptr(shared.CustomerShopper(c.CustomerId))
	}
	return nil
}

type OtpChallengeView struct {
	ChallengeId       OtpChallengeId `json:"challengeId"`
	Principal         Principal      `json:"principal"`
	MaskedDestination string         `json:"maskedDestination"`
	ExpiresAt         shared.Instant `json:"expiresAt"`
}

type RegisterPasswordCmd struct {
	Principal   Principal             `json:"principal"`
	Email       shared.EmailAddress   `json:"email"`
	RawPassword shared.NonEmptyString `json:"rawPassword"`
}

type StaffMemberView struct {
	EmployeeId  shared.EmployeeId     `json:"employeeId"`
	DisplayName shared.NonEmptyString `json:"displayName"`
	Email       shared.EmailAddress   `json:"email"`
	Roles       []EmployeeRole        `json:"roles"`
	IsActive    bool                  `json:"isActive"`
}

type CreateStaffCmd struct {
	EmployeeId      shared.EmployeeId     `json:"employeeId"`
	DisplayName     shared.NonEmptyString `json:"displayName"`
	Email           shared.EmailAddress   `json:"email"`
	Roles           []EmployeeRole        `json:"roles"`
	InitialPassword shared.NonEmptyString `json:"initialPassword"`
}
