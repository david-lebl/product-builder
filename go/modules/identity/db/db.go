// Package db stores credentials, one-time codes and sessions in PostgreSQL.
package db

import (
	"context"
	"embed"
	"fmt"
	"slices"

	"mpbuilder/modules/identity"
	"mpbuilder/modules/identity/internal/core"
	"mpbuilder/platform/db"
	"mpbuilder/shared"
)

//go:embed migrations/*.sql
var files embed.FS

var Migrations = db.Migrations("identity", files, "migrations")

// New is an identity service over d with random tokens and codes.
func New(d *db.Database, bus *shared.EventBus, lookup identity.AccountLookup, deliver identity.OtpDelivery, config identity.Config) identity.Service {
	return core.NewService(core.Dependencies{
		Repositories: repositories(d), Lookup: lookup, Deliver: deliver, Tokens: core.SecureTokens{}, Bus: bus, Config: config,
	})
}

func repositories(d *db.Database) core.Repositories {
	return core.Repositories{Credentials: credentials{d}, Otps: otps{d}, Sessions: sessions{d}}
}

// principalRow holds the principal_* columns of credentials and challenges.
type principalRow struct {
	PrincipalKind  string
	PrincipalRef   string
	PrincipalName  shared.NonEmptyString
	PrincipalEmail shared.EmailAddress
	PrincipalRoles []identity.EmployeeRole
}

const principalColumns = "principal_kind, principal_ref, principal_name, principal_email, principal_roles"

func newPrincipalRow(p identity.Principal) principalRow {
	row := principalRow{PrincipalKind: p.CaseName(), PrincipalRoles: []identity.EmployeeRole{}} // nil would be NULL
	switch p := p.V.(type) {
	case identity.Customer:
		row.PrincipalRef, row.PrincipalName, row.PrincipalEmail = string(p.CustomerId), p.DisplayName, p.Email
	case identity.Employee:
		row.PrincipalRef, row.PrincipalName, row.PrincipalEmail = string(p.EmployeeId), p.DisplayName, p.Email
		row.PrincipalRoles = append(row.PrincipalRoles, p.Roles...)
		slices.Sort(row.PrincipalRoles)
	default:
		panic(fmt.Sprintf("unknown principal %T", p))
	}
	return row
}

func (r principalRow) toDomain() identity.Principal {
	if r.PrincipalKind == "Employee" {
		return identity.Principal{V: identity.Employee{
			EmployeeId:  shared.EmployeeId(r.PrincipalRef),
			DisplayName: r.PrincipalName,
			Email:       r.PrincipalEmail,
			Roles:       r.PrincipalRoles,
		}}
	}
	return identity.Principal{V: identity.Customer{
		CustomerId: shared.CustomerId(r.PrincipalRef), DisplayName: r.PrincipalName, Email: r.PrincipalEmail,
	}}
}

type credentials struct{ db *db.Database }

type credentialRow struct {
	Email        shared.EmailAddress
	PasswordHash string
	Salt         string
	principalRow
	IsActive bool
}

const selectCredentials = "SELECT email, password_hash, salt, " + principalColumns + ", is_active FROM identity.password_credentials"

func (r credentialRow) toDomain() core.PasswordCredential {
	return core.PasswordCredential{
		Email: r.Email, PasswordHash: r.PasswordHash, Salt: r.Salt, Principal: r.principalRow.toDomain(), IsActive: r.IsActive,
	}
}

func (r credentials) find(ctx context.Context, condition string, arg any) (*core.PasswordCredential, error) {
	row, err := db.Row[credentialRow](ctx, r.db, selectCredentials+" WHERE "+condition, arg)
	if row == nil || err != nil {
		return nil, err
	}
	return shared.Ptr(row.toDomain()), nil
}

func (r credentials) FindByEmail(ctx context.Context, email shared.EmailAddress) (*core.PasswordCredential, error) {
	return r.find(ctx, "email = $1", email)
}

func (r credentials) FindStaff(ctx context.Context, id shared.EmployeeId) (*core.PasswordCredential, error) {
	return r.find(ctx, `principal_kind = 'Employee' AND principal_ref = $1 ORDER BY email COLLATE "C" LIMIT 1`, id)
}

func (r credentials) ListStaff(ctx context.Context) ([]core.PasswordCredential, error) {
	rows, err := db.Rows[credentialRow](ctx, r.db, selectCredentials+
		` WHERE principal_kind = 'Employee' ORDER BY principal_ref COLLATE "C", email COLLATE "C"`)
	if err != nil {
		return nil, err
	}
	staff := make([]core.PasswordCredential, len(rows))
	for i, row := range rows {
		staff[i] = row.toDomain()
	}
	return staff, nil
}

func (r credentials) Save(ctx context.Context, c core.PasswordCredential) error {
	p := newPrincipalRow(c.Principal)
	_, err := r.db.Exec(ctx, `
		INSERT INTO identity.password_credentials (email, password_hash, salt, `+principalColumns+`, is_active)
		VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9)
		ON CONFLICT (email) DO UPDATE SET
		  password_hash = EXCLUDED.password_hash, salt = EXCLUDED.salt, principal_kind = EXCLUDED.principal_kind,
		  principal_ref = EXCLUDED.principal_ref, principal_name = EXCLUDED.principal_name,
		  principal_email = EXCLUDED.principal_email, principal_roles = EXCLUDED.principal_roles,
		  is_active = EXCLUDED.is_active, updated_at = now()`,
		c.Email, c.PasswordHash, c.Salt, p.PrincipalKind, p.PrincipalRef, p.PrincipalName, p.PrincipalEmail,
		p.PrincipalRoles, c.IsActive)
	return err
}

type otps struct{ db *db.Database }

type otpRow struct {
	Id identity.OtpChallengeId
	principalRow
	CodeHash          string
	Salt              string
	MaskedDestination string
	IssuedAt          shared.Instant
	ExpiresAt         shared.Instant
	Attempts          int
	MaxAttempts       int
	Consumed          bool
}

func (r otps) FindById(ctx context.Context, id identity.OtpChallengeId) (*core.OtpChallenge, error) {
	row, err := db.Row[otpRow](ctx, r.db, `
		SELECT id, `+principalColumns+`, code_hash, salt, masked_destination, issued_at, expires_at, attempts,
		       max_attempts, consumed
		FROM identity.otp_challenges WHERE id = $1`, id)
	if row == nil || err != nil {
		return nil, err
	}
	return &core.OtpChallenge{
		Id:                row.Id,
		Principal:         row.principalRow.toDomain(),
		CodeHash:          row.CodeHash,
		Salt:              row.Salt,
		MaskedDestination: row.MaskedDestination,
		IssuedAt:          row.IssuedAt,
		ExpiresAt:         row.ExpiresAt,
		Attempts:          row.Attempts,
		MaxAttempts:       row.MaxAttempts,
		Consumed:          row.Consumed,
	}, nil
}

func (r otps) Save(ctx context.Context, c core.OtpChallenge) error {
	p := newPrincipalRow(c.Principal)
	_, err := r.db.Exec(ctx, `
		INSERT INTO identity.otp_challenges
		  (id, `+principalColumns+`, code_hash, salt, masked_destination, issued_at, expires_at, attempts, max_attempts, consumed)
		VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13, $14)
		ON CONFLICT (id) DO UPDATE SET
		  expires_at = EXCLUDED.expires_at, attempts = EXCLUDED.attempts, consumed = EXCLUDED.consumed`,
		c.Id, p.PrincipalKind, p.PrincipalRef, p.PrincipalName, p.PrincipalEmail, p.PrincipalRoles, c.CodeHash, c.Salt,
		c.MaskedDestination, c.IssuedAt, c.ExpiresAt, c.Attempts, c.MaxAttempts, c.Consumed)
	return err
}

type sessions struct{ db *db.Database }

// sessionRow has no principal and no method for a guest.
type sessionRow struct {
	Token          identity.SessionToken
	SubjectKind    string
	SubjectRef     string
	PrincipalName  *shared.NonEmptyString
	PrincipalEmail *shared.EmailAddress
	PrincipalRoles []identity.EmployeeRole
	Method         *identity.AuthMethod
	IssuedAt       shared.Instant
	ExpiresAt      shared.Instant
	Revoked        bool
}

// subject relies on the check constraint: principal and method are set together.
func (r sessionRow) subject() identity.SessionSubject {
	if r.Method == nil {
		return identity.SessionSubject{V: identity.Guest{GuestId: shared.GuestId(r.SubjectRef)}}
	}
	p := principalRow{r.SubjectKind, r.SubjectRef, *r.PrincipalName, *r.PrincipalEmail, r.PrincipalRoles}
	return identity.SessionSubject{V: identity.Authenticated{Principal: p.toDomain(), Method: *r.Method}}
}

func (r sessions) FindByToken(ctx context.Context, token identity.SessionToken) (*core.StoredSession, error) {
	row, err := db.Row[sessionRow](ctx, r.db, `
		SELECT token, subject_kind, subject_ref, principal_name, principal_email, principal_roles, method, issued_at,
		       expires_at, revoked
		FROM identity.sessions WHERE token = $1`, token)
	if row == nil || err != nil {
		return nil, err
	}
	return &core.StoredSession{
		AuthSession: identity.AuthSession{
			Token: row.Token, Subject: row.subject(), IssuedAt: row.IssuedAt, ExpiresAt: row.ExpiresAt,
		},
		Revoked: row.Revoked,
	}, nil
}

func (r sessions) Save(ctx context.Context, s core.StoredSession) error {
	row := sessionRow{SubjectKind: s.Subject.CaseName(), PrincipalRoles: []identity.EmployeeRole{}}
	switch subject := s.Subject.V.(type) {
	case identity.Guest:
		row.SubjectRef = string(subject.GuestId)
	case identity.Authenticated:
		p := newPrincipalRow(subject.Principal)
		row.SubjectKind, row.SubjectRef, row.PrincipalRoles = p.PrincipalKind, p.PrincipalRef, p.PrincipalRoles
		row.PrincipalName, row.PrincipalEmail, row.Method = &p.PrincipalName, &p.PrincipalEmail, &subject.Method
	default:
		panic(fmt.Sprintf("unknown session subject %T", subject))
	}
	_, err := r.db.Exec(ctx, `
		INSERT INTO identity.sessions
		  (token, subject_kind, subject_ref, principal_name, principal_email, principal_roles, method, issued_at,
		   expires_at, revoked)
		VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10)
		ON CONFLICT (token) DO UPDATE SET expires_at = EXCLUDED.expires_at, revoked = EXCLUDED.revoked`,
		s.Token, row.SubjectKind, row.SubjectRef, row.PrincipalName, row.PrincipalEmail, row.PrincipalRoles, row.Method,
		s.IssuedAt, s.ExpiresAt, s.Revoked)
	return err
}

func (r sessions) Revoke(ctx context.Context, token identity.SessionToken) error {
	_, err := r.db.Exec(ctx, "UPDATE identity.sessions SET revoked = TRUE WHERE token = $1", token)
	return err
}

func (r sessions) DeleteEnded(ctx context.Context, now shared.Instant) (int, error) {
	tag, err := r.db.Exec(ctx, "DELETE FROM identity.sessions WHERE revoked OR expires_at < $1", now)
	return int(tag.RowsAffected()), err
}
