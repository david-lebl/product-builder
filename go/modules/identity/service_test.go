package identity_test

import (
	"context"
	"testing"
	"time"

	"mpbuilder/modules/identity"
	"mpbuilder/modules/identity/memory"
	"mpbuilder/shared"
	"mpbuilder/testkit"
	"mpbuilder/wire"
)

var (
	start    = shared.MustInstant("2026-04-01T10:00:00Z")
	customer = wire.Of[identity.PrincipalCase](identity.Customer{
		CustomerId: "cust-1", DisplayName: "Jan Novák", Email: "jan@printshoppro.cz",
	})
	employee = wire.Of[identity.PrincipalCase](identity.Employee{
		EmployeeId: "emp-1", DisplayName: "Admin Operator", Email: "admin@printshop.cz",
		Roles: []identity.EmployeeRole{identity.RoleAdmin, identity.RoleOperator},
	})
	config = identity.Config{
		OtpTtl: 5 * time.Minute, OtpMaxAttempts: 3, SessionTtl: time.Hour, GuestSessionTtl: 30 * 24 * time.Hour,
	}
)

func byEmail(e shared.EmailAddress) identity.LoginIdentifier {
	return identity.LoginIdentifier{V: identity.Email{Email: e}}
}

func lookup(_ context.Context, by identity.LoginIdentifier) (*identity.ResolvedAccount, error) {
	switch by.V {
	case identity.Email{Email: "jan@printshoppro.cz"},
		identity.CompanyRegNo{RegistrationNumber: "12345601"},
		identity.VatId{VatId: "CZ12345601"}:
		return &identity.ResolvedAccount{Principal: customer, IsActive: true}, nil
	case identity.Email{Email: "karel@suspendedco.cz"}:
		return &identity.ResolvedAccount{Principal: customer, InactiveReason: "Account is Suspended"}, nil
	case identity.Email{Email: "closed@x.cz"}:
		return &identity.ResolvedAccount{Principal: customer}, nil
	}
	return nil, nil
}

type fixture struct {
	identity.Service
	t      *testing.T
	ctx    context.Context
	clock  *shared.ManualClock
	events *shared.Recorder
	inbox  memory.OtpInbox
	sent   []identity.OtpMessage
}

func newFixture(t *testing.T) *fixture {
	f := &fixture{t: t}
	f.ctx, f.clock = shared.WithManualClock(t.Context(), start)
	bus := shared.NewEventBus()
	f.events = bus.Record()
	deliver := f.inbox.Recording(func(_ context.Context, m identity.OtpMessage) { f.sent = append(f.sent, m) })
	f.Service = memory.New(bus, lookup, deliver, config)
	return f
}

func (f *fixture) register(p identity.Principal, password shared.NonEmptyString) {
	f.t.Helper()
	if err := f.RegisterPasswordCredential(f.ctx, identity.RegisterPasswordCmd{
		Principal: p, Email: identity.PrincipalEmail(p), RawPassword: password,
	}); err != nil {
		f.t.Fatal(err)
	}
}

func (f *fixture) must(s identity.AuthSession, err error) identity.AuthSession {
	f.t.Helper()
	if err != nil {
		f.t.Fatal(err)
	}
	return s
}

func (f *fixture) refused(want identity.Error) func(identity.AuthSession, error) {
	return func(s identity.AuthSession, err error) {
		f.t.Helper()
		if err != want || s.Token != "" {
			f.t.Errorf("got %+v, %v; want %v", s, err, want)
		}
	}
}

func (f *fixture) challenge(by identity.LoginIdentifier) (identity.OtpChallengeView, identity.OtpCode) {
	f.t.Helper()
	c, err := f.RequestCustomerOtp(f.ctx, by, shared.Cs)
	if err != nil {
		f.t.Fatal(err)
	}
	code, ok := f.inbox.CodeFor(c.ChallengeId)
	if !ok {
		f.t.Fatal("no code was sent")
	}
	return c, code
}

func TestPasswordLogin(t *testing.T) {
	f := newFixture(t)
	f.register(customer, "secret123")
	f.register(employee, "empPass!")

	f.refused(identity.InvalidCredentials{})(f.LoginWithPassword(f.ctx, "jan@printshoppro.cz", "wrong"))
	f.refused(identity.InvalidCredentials{})(f.LoginWithPassword(f.ctx, "jan@printshoppro.cz", "empPass!"))
	f.refused(identity.InvalidCredentials{})(f.LoginWithPassword(f.ctx, "nobody@x.cz", "secret123"))
	if n := len(f.events.Drain()); n != 0 {
		t.Errorf("%d events before a login", n)
	}

	c := f.must(f.LoginWithPassword(f.ctx, "jan@printshoppro.cz", "secret123"))
	e := f.must(f.LoginWithPassword(f.ctx, "admin@printshop.cz", "empPass!"))
	testkit.Equal(t, identity.SessionSubject{V: identity.Authenticated{Principal: customer, Method: identity.MethodPassword}}, c.Subject)
	testkit.Equal(t, shared.Ptr(shared.CustomerShopper("cust-1")), c.Shopper())
	testkit.Equal(t, &employee, e.Principal())
	if !c.ExpiresAt.Equal(start.Plus(time.Hour)) || c.Token == e.Token || c.Customer().CustomerId != "cust-1" ||
		c.Employee() != nil || e.Employee().EmployeeId != "emp-1" || e.Customer() != nil || e.Shopper() != nil {
		t.Errorf("%+v\n%+v", c, e)
	}
	testkit.Equal(t, c, f.must(f.ValidateSession(f.ctx, c.Token)))
	testkit.Equal(t, []shared.DomainEvent{
		identity.UserLoggedIn{Principal: customer, Method: identity.MethodPassword, At: start},
		identity.UserLoggedIn{Principal: employee, Method: identity.MethodPassword, At: start},
	}, f.events.Drain())
}

func TestLogout(t *testing.T) {
	f := newFixture(t)
	f.register(customer, "secret123")
	s := f.must(f.LoginWithPassword(f.ctx, "jan@printshoppro.cz", "secret123"))
	f.events.Drain()
	for _, token := range []identity.SessionToken{s.Token, s.Token, "unknown"} {
		if err := f.Logout(f.ctx, token); err != nil {
			t.Error(err)
		}
	}
	testkit.Equal(t, []shared.DomainEvent{identity.UserLoggedOut{Principal: customer, At: start}}, f.events.Drain())
	f.refused(identity.SessionNotFound{})(f.ValidateSession(f.ctx, s.Token))
	f.refused(identity.SessionNotFound{})(f.ValidateSession(f.ctx, "unknown"))
}

func TestSessionExpiry(t *testing.T) {
	f := newFixture(t)
	f.register(customer, "secret123")
	s := f.must(f.LoginWithPassword(f.ctx, "jan@printshoppro.cz", "secret123"))
	f.clock.Advance(time.Hour)
	f.must(f.ValidateSession(f.ctx, s.Token))
	f.clock.Advance(time.Millisecond)
	f.refused(identity.SessionExpired{})(f.ValidateSession(f.ctx, s.Token))
}

func TestGuestSessions(t *testing.T) {
	f := newFixture(t)
	a, b := f.must(f.StartGuestSession(f.ctx)), f.must(f.StartGuestSession(f.ctx))
	if a.Subject == b.Subject || a.Token == b.Token || a.Principal() != nil || a.Customer() != nil || a.Employee() != nil {
		t.Errorf("%+v\n%+v", a, b)
	}
	testkit.Equal(t, shared.Ptr(shared.GuestShopper(a.Subject.V.(identity.Guest).GuestId)), a.Shopper())
	f.clock.Advance(29 * 24 * time.Hour)
	testkit.Equal(t, a, f.must(f.ValidateSession(f.ctx, a.Token)))
	f.clock.Advance(2 * 24 * time.Hour)
	f.refused(identity.SessionExpired{})(f.ValidateSession(f.ctx, a.Token))
	if err := f.Logout(f.ctx, b.Token); err != nil {
		t.Error(err)
	}
	f.refused(identity.SessionNotFound{})(f.ValidateSession(f.ctx, b.Token))
	if n := len(f.events.Drain()); n != 0 {
		t.Errorf("%d events", n)
	}
}

func TestPurgingEndedSessions(t *testing.T) {
	f := newFixture(t)
	f.register(customer, "secret123")
	f.must(f.LoginWithPassword(f.ctx, "jan@printshoppro.cz", "secret123"))
	live, left := f.must(f.StartGuestSession(f.ctx)), f.must(f.StartGuestSession(f.ctx))
	if err := f.Logout(f.ctx, left.Token); err != nil {
		t.Fatal(err)
	}
	f.clock.Advance(2 * time.Hour)
	for _, want := range []int{2, 0} {
		if n, err := f.PurgeEndedSessions(f.ctx); n != want || err != nil {
			t.Error(n, err)
		}
	}
	f.must(f.ValidateSession(f.ctx, live.Token))
}

func TestOtpLogin(t *testing.T) {
	f := newFixture(t)
	c, code := f.challenge(identity.LoginIdentifier{V: identity.CompanyRegNo{RegistrationNumber: "12345601"}})
	testkit.Equal(t, identity.OtpChallengeView{
		ChallengeId: c.ChallengeId, Principal: customer, MaskedDestination: "ja***@printshoppro.cz", ExpiresAt: start.Plus(5 * time.Minute),
	}, c)
	testkit.Equal(t, []identity.OtpMessage{{
		ChallengeId: c.ChallengeId, Principal: customer, Code: code, Language: shared.Cs, Ttl: 5 * time.Minute,
	}}, f.sent)

	f.refused(identity.OtpInvalid{RemainingAttempts: 2})(f.VerifyOtp(f.ctx, c.ChallengeId, "000000"))
	s := f.must(f.VerifyOtp(f.ctx, c.ChallengeId, code))
	testkit.Equal(t, identity.SessionSubject{V: identity.Authenticated{Principal: customer, Method: identity.MethodOtp}}, s.Subject)
	f.refused(identity.OtpAlreadyUsed{ChallengeId: c.ChallengeId})(f.VerifyOtp(f.ctx, c.ChallengeId, code))
	f.refused(identity.OtpChallengeNotFound{ChallengeId: "unknown"})(f.VerifyOtp(f.ctx, "unknown", code))
	testkit.Equal(t, []shared.DomainEvent{
		identity.OtpRequested{ChallengeId: c.ChallengeId, Principal: customer, At: start},
		identity.UserLoggedIn{Principal: customer, Method: identity.MethodOtp, At: start},
	}, f.events.Drain())
}

func TestOtpExpiry(t *testing.T) {
	f := newFixture(t)
	early, earlyCode := f.challenge(byEmail("jan@printshoppro.cz"))
	late, lateCode := f.challenge(identity.LoginIdentifier{V: identity.VatId{VatId: "CZ12345601"}})
	f.clock.Advance(5 * time.Minute)
	f.must(f.VerifyOtp(f.ctx, early.ChallengeId, earlyCode))
	f.clock.Advance(time.Millisecond)
	f.refused(identity.OtpExpired{ChallengeId: late.ChallengeId})(f.VerifyOtp(f.ctx, late.ChallengeId, lateCode))
}

func TestOtpAttemptLimit(t *testing.T) {
	f := newFixture(t)
	c, code := f.challenge(byEmail("jan@printshoppro.cz"))
	tooMany := identity.OtpTooManyAttempts{ChallengeId: c.ChallengeId}
	for _, want := range []identity.Error{identity.OtpInvalid{RemainingAttempts: 2}, identity.OtpInvalid{RemainingAttempts: 1}, tooMany} {
		f.refused(want)(f.VerifyOtp(f.ctx, c.ChallengeId, "000000"))
	}
	f.refused(tooMany)(f.VerifyOtp(f.ctx, c.ChallengeId, code))
}

func TestOtpIsRefusedForUnknownAndInactiveAccounts(t *testing.T) {
	f := newFixture(t)
	for email, want := range map[shared.EmailAddress]identity.Error{
		"nobody@x.cz":          identity.AccountNotFound{Identifier: byEmail("nobody@x.cz")},
		"karel@suspendedco.cz": identity.AccountNotActive{Reason: "Account is Suspended"},
		"closed@x.cz":          identity.AccountNotActive{Reason: "Account not active"},
	} {
		if _, err := f.RequestCustomerOtp(f.ctx, byEmail(email), shared.En); err != want {
			t.Errorf("%s: %v", email, err)
		}
	}
	if len(f.sent) != 0 || len(f.events.Drain()) != 0 {
		t.Error("a refused request had effects")
	}
}

func TestCredentialsAreUniquePerEmail(t *testing.T) {
	f := newFixture(t)
	f.register(customer, "secret123")
	err := f.RegisterPasswordCredential(f.ctx, identity.RegisterPasswordCmd{Principal: employee, Email: "jan@printshoppro.cz", RawPassword: "stolen"})
	if err != (identity.CredentialAlreadyExists{Email: "jan@printshoppro.cz"}) {
		t.Error(err)
	}
	f.must(f.LoginWithPassword(f.ctx, "jan@printshoppro.cz", "secret123"))
}

func TestPasswordReset(t *testing.T) {
	f := newFixture(t)
	f.register(customer, "old")
	if err := f.ResetPassword(f.ctx, "jan@printshoppro.cz", "new"); err != nil {
		t.Fatal(err)
	}
	f.refused(identity.InvalidCredentials{})(f.LoginWithPassword(f.ctx, "jan@printshoppro.cz", "old"))
	f.must(f.LoginWithPassword(f.ctx, "jan@printshoppro.cz", "new"))
	if err := f.ResetPassword(f.ctx, "nobody@x.cz", "new"); err != (identity.AccountNotFound{Identifier: byEmail("nobody@x.cz")}) {
		t.Error(err)
	}
}

func TestStaffDirectory(t *testing.T) {
	f := newFixture(t)
	f.register(customer, "secret123")
	f.register(employee, "empPass!")
	operator := []identity.EmployeeRole{identity.RoleOperator}
	eva, err := f.CreateStaffMember(f.ctx, identity.CreateStaffCmd{
		EmployeeId: "emp-0", DisplayName: "Eva", Email: "eva@printshop.cz", InitialPassword: "evaPass!",
		Roles: []identity.EmployeeRole{identity.RoleOperator, identity.RoleOperator},
	})
	want := identity.StaffMemberView{EmployeeId: "emp-0", DisplayName: "Eva", Email: "eva@printshop.cz", Roles: operator, IsActive: true}
	if err != nil {
		t.Fatal(err)
	}
	testkit.Equal(t, want, eva)

	staff, err := f.ListStaffMembers(f.ctx)
	if err != nil {
		t.Fatal(err)
	}
	testkit.Equal(t, []identity.StaffMemberView{want, {
		EmployeeId: "emp-1", DisplayName: "Admin Operator", Email: "admin@printshop.cz",
		Roles: []identity.EmployeeRole{identity.RoleAdmin, identity.RoleOperator}, IsActive: true,
	}}, staff)

	want.Roles = []identity.EmployeeRole{identity.RoleManager, identity.RolePrepress}
	eva, err = f.UpdateStaffRoles(f.ctx, "emp-0", want.Roles)
	testkit.Equal(t, want, eva)
	if session := f.must(f.LoginWithPassword(f.ctx, "eva@printshop.cz", "evaPass!")); err != nil {
		t.Error(err)
	} else {
		testkit.Equal(t, want.Roles, session.Employee().Roles)
	}

	want.IsActive = false
	eva, err = f.SetStaffActive(f.ctx, "emp-0", false)
	testkit.Equal(t, want, eva)
	if err != nil {
		t.Error(err)
	}
	f.refused(identity.AccountNotActive{Reason: "Account is disabled"})(f.LoginWithPassword(f.ctx, "eva@printshop.cz", "evaPass!"))
	if _, err := f.SetStaffActive(f.ctx, "emp-0", true); err != nil {
		t.Error(err)
	}
	f.must(f.LoginWithPassword(f.ctx, "eva@printshop.cz", "evaPass!"))

	if _, err := f.UpdateStaffRoles(f.ctx, "cust-1", nil); err != (identity.StaffNotFound{EmployeeId: "cust-1"}) {
		t.Error(err)
	}
	if _, err := f.SetStaffActive(f.ctx, "nobody", true); err != (identity.StaffNotFound{EmployeeId: "nobody"}) {
		t.Error(err)
	}
}

func TestDemoCredentialsLogIn(t *testing.T) {
	f := newFixture(t)
	for _, cmd := range demoCredentials(t) {
		if err := f.RegisterPasswordCredential(f.ctx, cmd); err != nil {
			t.Fatal(err)
		}
		s := f.must(f.LoginWithPassword(f.ctx, cmd.Email, cmd.RawPassword))
		testkit.Equal(t, &cmd.Principal, s.Principal())
	}
}

func TestDemoTokensAreNumberedFrom1001(t *testing.T) {
	f := newFixture(t)
	s := f.must(f.StartGuestSession(f.ctx))
	if s.Token != "sess-token-1002" || s.Subject.V != (identity.Guest{GuestId: "guest-1001"}) {
		t.Errorf("%+v", s)
	}
	c, code := f.challenge(byEmail("jan@printshoppro.cz"))
	if c.ChallengeId != "otp-ch-1003" || code != "224460" {
		t.Error(c.ChallengeId, code)
	}
}
