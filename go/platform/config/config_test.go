package config

import (
	"testing"
	"time"

	"mpbuilder/shared"
	"mpbuilder/testkit"
)

func TestBlankIsUnset(t *testing.T) {
	r := New(map[string]string{"A": "  ", "B": "", "C": "  hello  "})
	for key, want := range map[string]*string{"A": nil, "B": nil, "C": shared.Ptr("hello"), "D": nil} {
		testkit.Equal(t, want, Optional(r, key, String))
	}
	testkit.Equal(t, "fallback", Default(r, "A", "fallback", String))
	if err := r.Err(); err != nil {
		t.Error(err)
	}
}

func TestTypedValues(t *testing.T) {
	r := New(map[string]string{
		"PORT": "8080", "FLAG": "TRUE", "TIMEOUT": "30s", "LIST": " a , b , , c ", "LEVEL": "WARN", "MAIL": " Jan@Example.cz",
	})
	testkit.Equal(t, "default", Default(r, "NAME", "default", String))
	testkit.Equal(t, 8080, Required(r, "PORT", "", Int))
	testkit.Equal(t, true, Default(r, "FLAG", false, Bool))
	testkit.Equal(t, 30*time.Second, Default(r, "TIMEOUT", time.Second, Duration))
	testkit.Equal(t, []string{"a", "b", "c"}, r.Csv("LIST"))
	testkit.Equal(t, "warn", r.OneOf("LEVEL", "info", "debug", "info", "warn"))
	testkit.Equal(t, shared.EmailAddress("jan@example.cz"), Required(r, "MAIL", "", shared.NewEmailAddress))
	if err := r.Err(); err != nil {
		t.Error(err)
	}
}

func TestEveryErrorIsReported(t *testing.T) {
	r := New(map[string]string{"PORT": "99999", "SEED": "maybe", "MODE": "z", "POOL": "x"})
	Required(r, "DB_URL", "e.g. postgresql://…", String)
	port := Default(r, "PORT", 8080, Int)
	r.Check(port < 65536, "Invalid PORT '%d'", port)
	Default(r, "SEED", true, Bool)
	if mode := r.OneOf("MODE", "a", "a", "b"); mode != "" {
		t.Errorf("unknown mode read as %q", mode)
	}
	pool := Default(r, "POOL", 10, Int)
	r.Check(pool > 0, "reported twice")
	Required(r, "HOST", "", String)
	want := "DB_URL is not set (e.g. postgresql://…); Invalid PORT '99999'; Invalid SEED 'maybe'; " +
		"Unknown MODE 'z' (expected one of: a, b); Invalid POOL 'x'; HOST is not set"
	if err := r.Err(); err == nil || err.Error() != want {
		t.Errorf("got %v\nwant %s", err, want)
	}
}

func TestParsers(t *testing.T) {
	for raw, want := range map[string]time.Duration{
		"PT30S": 30 * time.Second, "p1dt2h": 26 * time.Hour, "PT1M0.5S": time.Minute + 500*time.Millisecond, "-PT5S": -5 * time.Second,
		"5 minutes": 5 * time.Minute, "1.5h": 90 * time.Minute, "250ms": 250 * time.Millisecond, "2d": 48 * time.Hour,
	} {
		if got, err := Duration(raw); err != nil || got != want {
			t.Errorf("%s: %v, %v", raw, got, err)
		}
	}
	for _, raw := range []string{"P", "PT", "P1DT", "30", "s", "5 parsecs", "1e30d", "999999999d"} {
		if got, err := Duration(raw); err == nil {
			t.Errorf("%s accepted as %v", raw, got)
		}
	}
	for raw, want := range map[string]bool{"yes": true, "On": true, "1": true, "no": false, "OFF": false, "0": false} {
		if got, err := Bool(raw); err != nil || got != want {
			t.Errorf("%s: %v, %v", raw, got, err)
		}
	}
	for _, raw := range []string{"2147483648", "1.0", "0x10", "1_000"} {
		if got, err := Int(raw); err == nil {
			t.Errorf("%s accepted as %d", raw, got)
		}
	}
}
