// Package core implements the identity service over its repository ports.
package core

import (
	"context"

	"mpbuilder/modules/identity"
	"mpbuilder/shared"
)

type PasswordCredential struct {
	Email        shared.EmailAddress
	PasswordHash string
	Salt         string
	Principal    identity.Principal
	IsActive     bool
}

type OtpChallenge struct {
	Id                identity.OtpChallengeId
	Principal         identity.Principal
	CodeHash          string
	Salt              string
	MaskedDestination string
	IssuedAt          shared.Instant
	ExpiresAt         shared.Instant
	Attempts          int // failed ones
	MaxAttempts       int
	Consumed          bool
}

type StoredSession struct {
	identity.AuthSession
	Revoked bool
}

// Repositories return nil when nothing matches.
type Repositories struct {
	Credentials CredentialRepository
	Otps        OtpRepository
	Sessions    SessionRepository
}

type CredentialRepository interface {
	FindByEmail(ctx context.Context, email shared.EmailAddress) (*PasswordCredential, error)
	// ListStaff returns the credentials of employees, sorted by employee id, then by e-mail.
	ListStaff(ctx context.Context) ([]PasswordCredential, error)
	// FindStaff takes the first by e-mail when an employee has several credentials.
	FindStaff(ctx context.Context, id shared.EmployeeId) (*PasswordCredential, error)
	Save(ctx context.Context, credential PasswordCredential) error
}

type OtpRepository interface {
	FindById(ctx context.Context, id identity.OtpChallengeId) (*OtpChallenge, error)
	// Save of an existing challenge changes only its expiry, attempts and consumption.
	Save(ctx context.Context, challenge OtpChallenge) error
}

type SessionRepository interface {
	FindByToken(ctx context.Context, token identity.SessionToken) (*StoredSession, error)
	Save(ctx context.Context, session StoredSession) error
	// Revoke ignores unknown tokens.
	Revoke(ctx context.Context, token identity.SessionToken) error
	// DeleteEnded removes the sessions that are revoked or expired before now, and counts them.
	DeleteEnded(ctx context.Context, now shared.Instant) (int, error)
}
