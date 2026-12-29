// Package memory keeps credentials and sessions in process memory (demo and showcase servers, tests).
package memory

import (
	"cmp"
	"context"
	"fmt"
	"maps"
	"slices"
	"sync"
	"sync/atomic"

	"mpbuilder/modules/identity"
	"mpbuilder/modules/identity/internal/core"
	"mpbuilder/shared"
)

// New is an identity service with predictable tokens and codes. Never use it for a real deployment.
func New(bus *shared.EventBus, lookup identity.AccountLookup, deliver identity.OtpDelivery, config identity.Config) identity.Service {
	tokens := &sequentialTokens{}
	tokens.last.Store(1000)
	return core.NewService(core.Dependencies{
		Repositories: Repositories(), Lookup: lookup, Deliver: deliver, Tokens: tokens, Bus: bus, Config: config,
	})
}

func Repositories() core.Repositories {
	return core.Repositories{
		Credentials: &credentials{byEmail: map[shared.EmailAddress]core.PasswordCredential{}},
		Otps:        &otps{byId: map[identity.OtpChallengeId]core.OtpChallenge{}},
		Sessions:    &sessions{byToken: map[identity.SessionToken]core.StoredSession{}},
	}
}

type credentials struct {
	mu      sync.RWMutex
	byEmail map[shared.EmailAddress]core.PasswordCredential
}

func (r *credentials) FindByEmail(_ context.Context, email shared.EmailAddress) (*core.PasswordCredential, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	if c, ok := r.byEmail[email]; ok {
		return &c, nil
	}
	return nil, nil
}

func (r *credentials) ListStaff(context.Context) ([]core.PasswordCredential, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	var staff []core.PasswordCredential
	for _, c := range r.byEmail {
		if _, ok := c.Principal.V.(identity.Employee); ok {
			staff = append(staff, c)
		}
	}
	slices.SortFunc(staff, func(a, b core.PasswordCredential) int {
		return cmp.Or(cmp.Compare(employeeId(a), employeeId(b)), cmp.Compare(a.Email, b.Email))
	})
	return staff, nil
}

func employeeId(c core.PasswordCredential) shared.EmployeeId {
	return c.Principal.V.(identity.Employee).EmployeeId
}

func (r *credentials) FindStaff(ctx context.Context, id shared.EmployeeId) (*core.PasswordCredential, error) {
	staff, _ := r.ListStaff(ctx) // never fails
	for _, c := range staff {
		if employeeId(c) == id {
			return &c, nil
		}
	}
	return nil, nil
}

func (r *credentials) Save(_ context.Context, c core.PasswordCredential) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.byEmail[c.Email] = c
	return nil
}

type otps struct {
	mu   sync.RWMutex
	byId map[identity.OtpChallengeId]core.OtpChallenge
}

func (r *otps) FindById(_ context.Context, id identity.OtpChallengeId) (*core.OtpChallenge, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	if c, ok := r.byId[id]; ok {
		return &c, nil
	}
	return nil, nil
}

func (r *otps) Save(_ context.Context, c core.OtpChallenge) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.byId[c.Id] = c
	return nil
}

type sessions struct {
	mu      sync.RWMutex
	byToken map[identity.SessionToken]core.StoredSession
}

func (r *sessions) FindByToken(_ context.Context, token identity.SessionToken) (*core.StoredSession, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	if s, ok := r.byToken[token]; ok {
		return &s, nil
	}
	return nil, nil
}

func (r *sessions) Save(_ context.Context, s core.StoredSession) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.byToken[s.Token] = s
	return nil
}

func (r *sessions) Revoke(_ context.Context, token identity.SessionToken) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	if s, ok := r.byToken[token]; ok {
		s.Revoked = true
		r.byToken[token] = s
	}
	return nil
}

func (r *sessions) DeleteEnded(_ context.Context, now shared.Instant) (int, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	before := len(r.byToken)
	maps.DeleteFunc(r.byToken, func(_ identity.SessionToken, s core.StoredSession) bool {
		return s.Revoked || s.ExpiresAt.Before(now)
	})
	return before - len(r.byToken), nil
}

// sequentialTokens numbers everything from one counter; the recorded HTTP transcripts depend on the numbers.
type sequentialTokens struct{ last atomic.Int64 }

func (s *sequentialTokens) SessionToken() identity.SessionToken {
	return identity.SessionToken(fmt.Sprintf("sess-token-%d", s.last.Add(1)))
}

func (s *sequentialTokens) GuestId() shared.GuestId {
	return shared.GuestId(fmt.Sprintf("guest-%d", s.last.Add(1)))
}

func (s *sequentialTokens) OtpChallengeId() identity.OtpChallengeId {
	return identity.OtpChallengeId(fmt.Sprintf("otp-ch-%d", s.last.Add(1)))
}

func (s *sequentialTokens) OtpCode() identity.OtpCode {
	return identity.OtpCode(fmt.Sprintf("%06d", (123456+s.last.Add(1))%900000+100000))
}

func (s *sequentialTokens) Salt() string { return fmt.Sprintf("sample-salt-%d", s.last.Add(1)) }

// OtpInbox remembers every code sent, so that demos and tests can read them. The zero value is ready to use.
type OtpInbox struct {
	mu    sync.Mutex
	codes map[identity.OtpChallengeId]identity.OtpCode
}

func (b *OtpInbox) CodeFor(id identity.OtpChallengeId) (identity.OtpCode, bool) {
	b.mu.Lock()
	defer b.mu.Unlock()
	code, ok := b.codes[id]
	return code, ok
}

// Recording is a delivery that records each code before forwarding it to next.
func (b *OtpInbox) Recording(next identity.OtpDelivery) identity.OtpDelivery {
	return func(ctx context.Context, m identity.OtpMessage) {
		b.record(m)
		next(ctx, m)
	}
}

func (b *OtpInbox) record(m identity.OtpMessage) {
	b.mu.Lock()
	defer b.mu.Unlock()
	if b.codes == nil {
		b.codes = map[identity.OtpChallengeId]identity.OtpCode{}
	}
	b.codes[m.ChallengeId] = m.Code
}
