package db

import (
	"context"
	"testing"
	"time"

	"mpbuilder/modules/identity"
	"mpbuilder/modules/identity/internal/core"
	"mpbuilder/modules/identity/memory"
	"mpbuilder/platform/db"
	"mpbuilder/shared"
	"mpbuilder/testkit"
)

var (
	now      = shared.MustInstant("2026-01-10T10:00:00.123456Z")
	employee = identity.Principal{V: identity.Employee{
		EmployeeId: "emp-9", DisplayName: "Contract Tester", Email: "tester@printshop.cz",
		Roles: []identity.EmployeeRole{identity.RoleAdmin, identity.RolePrepress},
	}}
	customer = identity.Principal{V: identity.Customer{CustomerId: "emp-9", DisplayName: "Jan", Email: "jan@example.cz"}}
)

func must(t *testing.T, err error) {
	t.Helper()
	if err != nil {
		t.Fatal(err)
	}
}

func get[T any](t *testing.T) func(T, error) T {
	return func(v T, err error) T {
		t.Helper()
		must(t, err)
		return v
	}
}

func TestContract(t *testing.T) {
	adapters := map[string]func(*testing.T) core.Repositories{
		"memory":   func(*testing.T) core.Repositories { return memory.Repositories() },
		"postgres": func(t *testing.T) core.Repositories { return repositories(testkit.Database(t, Migrations)) },
	}
	contract := map[string]func(*testing.T, core.Repositories){
		"credentials":    credentialContract,
		"staff":          staffContract,
		"otp challenges": otpContract,
		"sessions":       sessionContract,
		"ended sessions": endedSessionContract,
	}
	for adapter, fresh := range adapters {
		for name, check := range contract {
			t.Run(adapter+"/"+name, func(t *testing.T) {
				t.Parallel()
				check(t, fresh(t))
			})
		}
	}
}

func credentialContract(t *testing.T, r core.Repositories) {
	ctx, one := t.Context(), get[*core.PasswordCredential](t)
	forEmployee := core.PasswordCredential{Email: "login@printshop.cz", PasswordHash: "hash", Salt: "salt", Principal: employee, IsActive: true}
	forCustomer := core.PasswordCredential{Email: "jan@example.cz", PasswordHash: "h2", Salt: "s2", Principal: customer, IsActive: true}
	must(t, r.Credentials.Save(ctx, forEmployee))
	must(t, r.Credentials.Save(ctx, forCustomer))
	testkit.Equal(t, &forEmployee, one(r.Credentials.FindByEmail(ctx, forEmployee.Email)))
	testkit.Equal(t, &forCustomer, one(r.Credentials.FindByEmail(ctx, forCustomer.Email)))

	changed := core.PasswordCredential{Email: forEmployee.Email, PasswordHash: "hash-2", Salt: "salt-2", Principal: customer}
	must(t, r.Credentials.Save(ctx, changed))
	testkit.Equal(t, &changed, one(r.Credentials.FindByEmail(ctx, forEmployee.Email)))
	if c := one(r.Credentials.FindByEmail(ctx, "nobody@example.cz")); c != nil {
		t.Errorf("found %s", c.Email)
	}
}

func staffContract(t *testing.T, r core.Repositories) {
	ctx, one := t.Context(), get[*core.PasswordCredential](t)
	credential := func(email shared.EmailAddress, p identity.Principal) core.PasswordCredential {
		return core.PasswordCredential{Email: email, PasswordHash: "h", Salt: "s", Principal: p}
	}
	other := identity.Principal{V: identity.Employee{
		EmployeeId: "emp-10", DisplayName: "Eva", Email: "eva@printshop.cz", Roles: []identity.EmployeeRole{identity.RoleManager},
	}}
	a, b, c := credential("a@x.cz", employee), credential("b@x.cz", employee), credential("c@x.cz", other)
	for _, each := range []core.PasswordCredential{b, credential("0@x.cz", customer), c, a} {
		must(t, r.Credentials.Save(ctx, each))
	}
	testkit.Equal(t, []core.PasswordCredential{c, a, b}, get[[]core.PasswordCredential](t)(r.Credentials.ListStaff(ctx)))
	testkit.Equal(t, &a, one(r.Credentials.FindStaff(ctx, "emp-9")))
	testkit.Equal(t, &c, one(r.Credentials.FindStaff(ctx, "emp-10")))
	if found := one(r.Credentials.FindStaff(ctx, "emp-1")); found != nil {
		t.Errorf("found %s", found.Email)
	}
}

func otpContract(t *testing.T, r core.Repositories) {
	ctx, one := t.Context(), get[*core.OtpChallenge](t)
	c := core.OtpChallenge{
		Id: "otp-1", Principal: customer, CodeHash: "codehash", Salt: "salt", MaskedDestination: "ja***@example.cz",
		IssuedAt: now, ExpiresAt: now.Plus(5 * time.Minute), MaxAttempts: 5,
	}
	must(t, r.Otps.Save(ctx, c))
	testkit.Equal(t, &c, one(r.Otps.FindById(ctx, "otp-1")))
	c.Attempts, c.Consumed = 2, true
	must(t, r.Otps.Save(ctx, c))
	testkit.Equal(t, &c, one(r.Otps.FindById(ctx, "otp-1")))
	if c := one(r.Otps.FindById(ctx, "otp-2")); c != nil {
		t.Errorf("found %s", c.Id)
	}
}

func session(token identity.SessionToken, subject identity.SessionSubjectCase, expiresAt shared.Instant) core.StoredSession {
	return core.StoredSession{AuthSession: identity.AuthSession{
		Token: token, Subject: identity.SessionSubject{V: subject}, IssuedAt: now, ExpiresAt: expiresAt,
	}}
}

func sessionContract(t *testing.T, r core.Repositories) {
	ctx, one := t.Context(), get[*core.StoredSession](t)
	later := now.Plus(time.Hour)
	all := []core.StoredSession{
		session("tok-1", identity.Authenticated{Principal: employee, Method: identity.MethodPassword}, later),
		session("tok-2", identity.Authenticated{Principal: customer, Method: identity.MethodOtp}, later),
		session("tok-3", identity.Guest{GuestId: "guest-1"}, later),
	}
	for _, s := range all {
		must(t, r.Sessions.Save(ctx, s))
	}
	for _, s := range all {
		testkit.Equal(t, &s, one(r.Sessions.FindByToken(ctx, s.Token)))
	}
	must(t, r.Sessions.Revoke(ctx, "tok-1"))
	must(t, r.Sessions.Revoke(ctx, "missing"))
	all[0].Revoked = true
	for _, s := range all {
		testkit.Equal(t, &s, one(r.Sessions.FindByToken(ctx, s.Token)))
	}
	if s := one(r.Sessions.FindByToken(ctx, "missing")); s != nil {
		t.Error("found a session for an unknown token")
	}
}

func endedSessionContract(t *testing.T, r core.Repositories) {
	ctx := t.Context()
	guest := func(token identity.SessionToken, expiresAt shared.Instant) {
		must(t, r.Sessions.Save(ctx, session(token, identity.Guest{GuestId: shared.GuestId(token)}, expiresAt)))
	}
	guest("live", now.Plus(time.Hour))
	guest("ending", now)
	guest("expired", now.Plus(-time.Second))
	guest("revoked", now.Plus(time.Hour))
	must(t, r.Sessions.Revoke(ctx, "revoked"))
	if n := get[int](t)(r.Sessions.DeleteEnded(ctx, now)); n != 2 {
		t.Errorf("deleted %d", n)
	}
	for token, kept := range map[identity.SessionToken]bool{"live": true, "ending": true, "expired": false, "revoked": false} {
		if found := get[*core.StoredSession](t)(r.Sessions.FindByToken(ctx, token)); (found != nil) != kept {
			t.Errorf("%s: kept %v", token, found != nil)
		}
	}
}

func TestServiceOverPostgres(t *testing.T) {
	ctx, d := t.Context(), testkit.Database(t, Migrations)
	var code identity.OtpCode
	service := func(d *db.Database) identity.Service {
		return New(d, shared.NewEventBus(),
			func(context.Context, identity.LoginIdentifier) (*identity.ResolvedAccount, error) {
				return &identity.ResolvedAccount{Principal: customer, IsActive: true}, nil
			},
			func(_ context.Context, m identity.OtpMessage) { code = m.Code },
			identity.DefaultConfig())
	}
	s := service(d)
	must(t, s.RegisterPasswordCredential(ctx, identity.RegisterPasswordCmd{Principal: employee, Email: "tester@printshop.cz", RawPassword: "pw"}))
	loggedIn := get[identity.AuthSession](t)(s.LoginWithPassword(ctx, "tester@printshop.cz", "pw"))
	if _, err := s.LoginWithPassword(ctx, "tester@printshop.cz", "PW"); err != (identity.InvalidCredentials{}) {
		t.Error(err)
	}
	before := get[*core.PasswordCredential](t)(repositories(d).Credentials.FindByEmail(ctx, "tester@printshop.cz"))
	must(t, s.ResetPassword(ctx, "tester@printshop.cz", "pw"))
	after := get[*core.PasswordCredential](t)(repositories(d).Credentials.FindByEmail(ctx, "tester@printshop.cz"))
	if len(after.Salt) != 32 || after.Salt == before.Salt || after.PasswordHash == before.PasswordHash {
		t.Error("a password reset kept the salt")
	}
	challenge := get[identity.OtpChallengeView](t)(s.RequestCustomerOtp(ctx, identity.LoginIdentifier{V: identity.Email{Email: "jan@example.cz"}}, shared.En))
	get[identity.AuthSession](t)(s.VerifyOtp(ctx, challenge.ChallengeId, code))
	// Another instance sees the same state.
	testkit.Equal(t, loggedIn, get[identity.AuthSession](t)(service(d).ValidateSession(ctx, loggedIn.Token)))
	if _, err := service(d).VerifyOtp(ctx, challenge.ChallengeId, code); err != (identity.OtpAlreadyUsed{ChallengeId: challenge.ChallengeId}) {
		t.Error(err)
	}
}
