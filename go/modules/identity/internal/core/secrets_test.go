package core

import (
	"regexp"
	"strings"
	"testing"

	"mpbuilder/modules/identity"
	"mpbuilder/shared"
)

func TestHashFormat(t *testing.T) {
	// printf '<salt>:<secret>' | shasum -a 256
	for _, tc := range []struct{ secret, salt, want string }{
		{"demo1234", "sample-salt-1", "f0c24aa7bc5a6f57c15c7229a4bbc5c93d9f9e91b85253a2fd4f3e14ce68da1f"},
		{"", "", "e7ac0786668e0ff0f02b62bd04f45ff636fd82db63b1104601c975dc005f3a67"},
		{"heslo€", "salt-ž", "85237b9b7282d942ff37ea55313bf034c139882520805177d95ad1bd475d94d7"},
	} {
		if got := hashSecret(tc.secret, tc.salt); got != tc.want {
			t.Errorf("%q with %q: %s", tc.secret, tc.salt, got)
		}
	}
}

func TestVerifySecret(t *testing.T) {
	h := hashSecret("secret123", "salt-1")
	if !verifySecret("secret123", "salt-1", h) {
		t.Error("the right secret was refused")
	}
	for _, tc := range [][3]string{
		{"secret124", "salt-1", h}, {"secret123", "salt-2", h}, {"secret123", "salt-1", "short"},
		{"secret123", "salt-1", ""}, {"secret123", "salt-1", strings.ToUpper(h)},
	} {
		if verifySecret(tc[0], tc[1], tc[2]) {
			t.Errorf("accepted %q", tc)
		}
	}
}

func TestMaskEmail(t *testing.T) {
	for email, want := range map[shared.EmailAddress]string{
		"jan@printshoppro.cz": "ja***@printshoppro.cz",
		"ab@x.cz":             "a***@x.cz",
		"a@x.cz":              "a***@x.cz",
		"žížala@x.cz":         "ží***@x.cz",
		"@x.cz":               "***",
		"nobody":              "***",
	} {
		if got := maskEmail(email); got != want {
			t.Errorf("%s: %s", email, got)
		}
	}
}

func TestSecureTokenFormats(t *testing.T) {
	const uuid = `[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$`
	generate := map[string]func() string{
		`^[A-Za-z0-9_-]{43}$`: func() string { return string(SecureTokens{}.SessionToken()) },
		`^guest-` + uuid:      func() string { return string(SecureTokens{}.GuestId()) },
		`^otp-` + uuid:        func() string { return string(SecureTokens{}.OtpChallengeId()) },
		`^[0-9a-f]{32}$`:      func() string { return SecureTokens{}.Salt() },
	}
	for pattern, next := range generate {
		seen := map[string]bool{}
		for range 50 {
			v := next()
			if !regexp.MustCompile(pattern).MatchString(v) || seen[v] {
				t.Errorf("%s: %s", pattern, v)
			}
			seen[v] = true
		}
	}
	codes := map[identity.OtpCode]bool{}
	for range 200 {
		code := SecureTokens{}.OtpCode()
		if _, err := identity.NewOtpCode(string(code)); err != nil || code[0] == '0' {
			t.Errorf("%s: %v", code, err)
		}
		codes[code] = true
	}
	if len(codes) < 190 {
		t.Errorf("only %d different codes out of 200", len(codes))
	}
}
