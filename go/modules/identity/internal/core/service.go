package core

import (
	"context"
	"slices"
	"time"

	"mpbuilder/modules/identity"
	"mpbuilder/shared"
)

type Dependencies struct {
	Repositories
	Lookup  identity.AccountLookup
	Deliver identity.OtpDelivery
	Tokens  Tokens
	Bus     *shared.EventBus
	Config  identity.Config
}

type service struct{ Dependencies }

func NewService(d Dependencies) identity.Service { return &service{d} }

func (s *service) StartGuestSession(ctx context.Context) (identity.AuthSession, error) {
	guest := identity.Guest{GuestId: s.Tokens.GuestId()}
	return s.storeSession(ctx, guest, shared.Now(ctx), s.Config.GuestSessionTtl)
}

func (s *service) RegisterPasswordCredential(ctx context.Context, cmd identity.RegisterPasswordCmd) error {
	existing, err := s.Credentials.FindByEmail(ctx, cmd.Email)
	if err != nil {
		return err
	}
	if existing != nil {
		return identity.CredentialAlreadyExists{Email: cmd.Email}
	}
	salt := s.Tokens.Salt()
	return s.Credentials.Save(ctx, PasswordCredential{
		Email:        cmd.Email,
		PasswordHash: hashSecret(string(cmd.RawPassword), salt),
		Salt:         salt,
		Principal:    cmd.Principal,
		IsActive:     true,
	})
}

func (s *service) LoginWithPassword(ctx context.Context, email shared.EmailAddress, rawPassword shared.NonEmptyString) (identity.AuthSession, error) {
	c, err := s.Credentials.FindByEmail(ctx, email)
	switch {
	case err != nil:
		return identity.AuthSession{}, err
	case c == nil:
		return identity.AuthSession{}, identity.InvalidCredentials{}
	case !c.IsActive:
		return identity.AuthSession{}, identity.AccountNotActive{Reason: "Account is disabled"}
	case !verifySecret(string(rawPassword), c.Salt, c.PasswordHash):
		return identity.AuthSession{}, identity.InvalidCredentials{}
	}
	return s.logIn(ctx, c.Principal, identity.MethodPassword)
}

func (s *service) RequestCustomerOtp(ctx context.Context, identifier identity.LoginIdentifier, language shared.Language) (identity.OtpChallengeView, error) {
	account, err := s.Lookup(ctx, identifier)
	if err != nil {
		return identity.OtpChallengeView{}, err
	}
	if account == nil {
		return identity.OtpChallengeView{}, identity.AccountNotFound{Identifier: identifier}
	}
	if !account.IsActive {
		reason := account.InactiveReason
		if reason == "" {
			reason = "Account not active"
		}
		return identity.OtpChallengeView{}, identity.AccountNotActive{Reason: reason}
	}
	now := shared.Now(ctx)
	id, code, salt := s.Tokens.OtpChallengeId(), s.Tokens.OtpCode(), s.Tokens.Salt()
	challenge := OtpChallenge{
		Id:                id,
		Principal:         account.Principal,
		CodeHash:          hashSecret(string(code), salt),
		Salt:              salt,
		MaskedDestination: maskEmail(identity.PrincipalEmail(account.Principal)),
		IssuedAt:          now,
		ExpiresAt:         now.Plus(s.Config.OtpTtl),
		MaxAttempts:       s.Config.OtpMaxAttempts,
	}
	if err := s.Otps.Save(ctx, challenge); err != nil {
		return identity.OtpChallengeView{}, err
	}
	s.Deliver(ctx, identity.OtpMessage{
		ChallengeId: id, Principal: account.Principal, Code: code, Language: language, Ttl: s.Config.OtpTtl,
	})
	s.Bus.Publish(ctx, identity.OtpRequested{ChallengeId: id, Principal: account.Principal, At: now})
	return identity.OtpChallengeView{
		ChallengeId:       id,
		Principal:         challenge.Principal,
		MaskedDestination: challenge.MaskedDestination,
		ExpiresAt:         challenge.ExpiresAt,
	}, nil
}

func (s *service) VerifyOtp(ctx context.Context, id identity.OtpChallengeId, code identity.OtpCode) (identity.AuthSession, error) {
	c, err := s.Otps.FindById(ctx, id)
	switch {
	case err != nil:
		return identity.AuthSession{}, err
	case c == nil:
		return identity.AuthSession{}, identity.OtpChallengeNotFound{ChallengeId: id}
	case c.Consumed:
		return identity.AuthSession{}, identity.OtpAlreadyUsed{ChallengeId: id}
	case shared.Now(ctx).After(c.ExpiresAt):
		return identity.AuthSession{}, identity.OtpExpired{ChallengeId: id}
	case c.Attempts >= c.MaxAttempts:
		return identity.AuthSession{}, identity.OtpTooManyAttempts{ChallengeId: id}
	}
	updated := *c
	if !verifySecret(string(code), c.Salt, c.CodeHash) {
		updated.Attempts++
		if err := s.Otps.Save(ctx, updated); err != nil {
			return identity.AuthSession{}, err
		}
		if remaining := c.MaxAttempts - updated.Attempts; remaining > 0 {
			return identity.AuthSession{}, identity.OtpInvalid{RemainingAttempts: remaining}
		}
		return identity.AuthSession{}, identity.OtpTooManyAttempts{ChallengeId: id}
	}
	updated.Consumed = true
	if err := s.Otps.Save(ctx, updated); err != nil {
		return identity.AuthSession{}, err
	}
	return s.logIn(ctx, c.Principal, identity.MethodOtp)
}

func (s *service) ValidateSession(ctx context.Context, token identity.SessionToken) (identity.AuthSession, error) {
	session, err := s.Sessions.FindByToken(ctx, token)
	switch {
	case err != nil:
		return identity.AuthSession{}, err
	case session == nil || session.Revoked:
		return identity.AuthSession{}, identity.SessionNotFound{}
	case shared.Now(ctx).After(session.ExpiresAt):
		return identity.AuthSession{}, identity.SessionExpired{}
	}
	return session.AuthSession, nil
}

func (s *service) Logout(ctx context.Context, token identity.SessionToken) error {
	session, err := s.Sessions.FindByToken(ctx, token)
	if err != nil {
		return err
	}
	if err := s.Sessions.Revoke(ctx, token); err != nil {
		return err
	}
	if session == nil || session.Revoked {
		return nil
	}
	if p := session.Principal(); p != nil {
		s.Bus.Publish(ctx, identity.UserLoggedOut{Principal: *p, At: shared.Now(ctx)})
	}
	return nil
}

func (s *service) PurgeEndedSessions(ctx context.Context) (int, error) {
	return s.Sessions.DeleteEnded(ctx, shared.Now(ctx))
}

func (s *service) logIn(ctx context.Context, p identity.Principal, method identity.AuthMethod) (identity.AuthSession, error) {
	now := shared.Now(ctx)
	session, err := s.storeSession(ctx, identity.Authenticated{Principal: p, Method: method}, now, s.Config.SessionTtl)
	if err != nil {
		return identity.AuthSession{}, err
	}
	s.Bus.Publish(ctx, identity.UserLoggedIn{Principal: p, Method: method, At: now})
	return session, nil
}

func (s *service) storeSession(ctx context.Context, subject identity.SessionSubjectCase, now shared.Instant, ttl time.Duration) (identity.AuthSession, error) {
	session := identity.AuthSession{
		Token:     s.Tokens.SessionToken(),
		Subject:   identity.SessionSubject{V: subject},
		IssuedAt:  now,
		ExpiresAt: now.Plus(ttl),
	}
	if err := s.Sessions.Save(ctx, StoredSession{AuthSession: session}); err != nil {
		return identity.AuthSession{}, err
	}
	return session, nil
}

func (s *service) ListStaffMembers(ctx context.Context) ([]identity.StaffMemberView, error) {
	staff, err := s.Credentials.ListStaff(ctx)
	if err != nil {
		return nil, err
	}
	views := make([]identity.StaffMemberView, len(staff))
	for i, c := range staff {
		views[i] = staffView(c)
	}
	return views, nil
}

func staffView(c PasswordCredential) identity.StaffMemberView {
	e := c.Principal.V.(identity.Employee)
	return identity.StaffMemberView{
		EmployeeId: e.EmployeeId, DisplayName: e.DisplayName, Email: c.Email, Roles: e.Roles, IsActive: c.IsActive,
	}
}

func (s *service) CreateStaffMember(ctx context.Context, cmd identity.CreateStaffCmd) (identity.StaffMemberView, error) {
	e := identity.Employee{
		EmployeeId: cmd.EmployeeId, DisplayName: cmd.DisplayName, Email: cmd.Email, Roles: distinct(cmd.Roles),
	}
	p := identity.Principal{V: e}
	if err := s.RegisterPasswordCredential(ctx, identity.RegisterPasswordCmd{Principal: p, Email: cmd.Email, RawPassword: cmd.InitialPassword}); err != nil {
		return identity.StaffMemberView{}, err
	}
	return staffView(PasswordCredential{Email: cmd.Email, Principal: p, IsActive: true}), nil
}

func (s *service) changeStaff(ctx context.Context, id shared.EmployeeId, change func(*PasswordCredential)) (identity.StaffMemberView, error) {
	c, err := s.Credentials.FindStaff(ctx, id)
	if err != nil {
		return identity.StaffMemberView{}, err
	}
	if c == nil {
		return identity.StaffMemberView{}, identity.StaffNotFound{EmployeeId: id}
	}
	updated := *c
	change(&updated)
	if err := s.Credentials.Save(ctx, updated); err != nil {
		return identity.StaffMemberView{}, err
	}
	return staffView(updated), nil
}

func (s *service) UpdateStaffRoles(ctx context.Context, id shared.EmployeeId, roles []identity.EmployeeRole) (identity.StaffMemberView, error) {
	return s.changeStaff(ctx, id, func(c *PasswordCredential) {
		e := c.Principal.V.(identity.Employee)
		e.Roles = distinct(roles)
		c.Principal.V = e
	})
}

func (s *service) SetStaffActive(ctx context.Context, id shared.EmployeeId, active bool) (identity.StaffMemberView, error) {
	return s.changeStaff(ctx, id, func(c *PasswordCredential) { c.IsActive = active })
}

func (s *service) ResetPassword(ctx context.Context, email shared.EmailAddress, newRawPassword shared.NonEmptyString) error {
	c, err := s.Credentials.FindByEmail(ctx, email)
	if err != nil {
		return err
	}
	if c == nil {
		return identity.AccountNotFound{Identifier: identity.LoginIdentifier{V: identity.Email{Email: email}}}
	}
	updated := *c
	updated.Salt = s.Tokens.Salt()
	updated.PasswordHash = hashSecret(string(newRawPassword), updated.Salt)
	return s.Credentials.Save(ctx, updated)
}

func distinct(set []identity.EmployeeRole) []identity.EmployeeRole {
	var out []identity.EmployeeRole
	for _, r := range set {
		if !slices.Contains(out, r) {
			out = append(out, r)
		}
	}
	return out
}
