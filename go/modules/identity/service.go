package identity

import (
	"context"
	"time"

	"mpbuilder/shared"
)

type OtpRequested struct {
	ChallengeId OtpChallengeId
	Principal   Principal
	At          shared.Instant
}

type UserLoggedIn struct {
	Principal Principal
	Method    AuthMethod
	At        shared.Instant
}

type UserLoggedOut struct {
	Principal Principal
	At        shared.Instant
}

func (e OtpRequested) OccurredAt() shared.Instant  { return e.At }
func (e UserLoggedIn) OccurredAt() shared.Instant  { return e.At }
func (e UserLoggedOut) OccurredAt() shared.Instant { return e.At }

// ResolvedAccount is a customer account as far as signing in is concerned.
type ResolvedAccount struct {
	Principal Principal
	IsActive  bool
	// InactiveReason is shown to the customer; "" has a generic text.
	InactiveReason string
}

// AccountLookup finds the customer account behind an identifier; nil when there is none.
type AccountLookup func(ctx context.Context, identifier LoginIdentifier) (*ResolvedAccount, error)

// OtpMessage carries a one-time code in clear text. Do not store or log it.
type OtpMessage struct {
	ChallengeId OtpChallengeId
	Principal   Principal
	Code        OtpCode
	Language    shared.Language
	Ttl         time.Duration
}

// OtpDelivery sends a code to the customer. It handles its own failures: the customer can ask for another code.
type OtpDelivery func(ctx context.Context, m OtpMessage)

type Config struct {
	OtpTtl         time.Duration
	OtpMaxAttempts int
	SessionTtl     time.Duration
	// GuestSessionTtl is longer: guests keep their cart and drafts between visits.
	GuestSessionTtl time.Duration
}

func DefaultConfig() Config {
	return Config{
		OtpTtl:          5 * time.Minute,
		OtpMaxAttempts:  5,
		SessionTtl:      24 * time.Hour,
		GuestSessionTtl: 30 * 24 * time.Hour,
	}
}

// Service is the public API of the identity context. Refusals are [Error]s.
type Service interface {
	// StartGuestSession gives a new storefront visitor an anonymous session.
	StartGuestSession(ctx context.Context) (AuthSession, error)
	RegisterPasswordCredential(ctx context.Context, cmd RegisterPasswordCmd) error
	LoginWithPassword(ctx context.Context, email shared.EmailAddress, rawPassword shared.NonEmptyString) (AuthSession, error)
	// RequestCustomerOtp sends a one-time code to the e-mail address of the account.
	RequestCustomerOtp(ctx context.Context, identifier LoginIdentifier, language shared.Language) (OtpChallengeView, error)
	VerifyOtp(ctx context.Context, challengeId OtpChallengeId, code OtpCode) (AuthSession, error)
	ValidateSession(ctx context.Context, token SessionToken) (AuthSession, error)
	// Logout ignores unknown tokens.
	Logout(ctx context.Context, token SessionToken) error
	// PurgeEndedSessions deletes expired and revoked sessions and counts them. Every guest visit leaves one, so run it
	// periodically.
	PurgeEndedSessions(ctx context.Context) (int, error)

	// ListStaffMembers sorts by employee id.
	ListStaffMembers(ctx context.Context) ([]StaffMemberView, error)
	CreateStaffMember(ctx context.Context, cmd CreateStaffCmd) (StaffMemberView, error)
	// UpdateStaffRoles and SetStaffActive apply from the next login; running sessions keep their roles.
	UpdateStaffRoles(ctx context.Context, id shared.EmployeeId, roles []EmployeeRole) (StaffMemberView, error)
	SetStaffActive(ctx context.Context, id shared.EmployeeId, active bool) (StaffMemberView, error)
	ResetPassword(ctx context.Context, email shared.EmailAddress, newRawPassword shared.NonEmptyString) error
}
