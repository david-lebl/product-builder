package identity_test

import (
	"encoding/json/v2"
	"os"
	"testing"

	"mpbuilder/modules/identity"
	"mpbuilder/testkit"
	"mpbuilder/wire"
)

func TestFixtures(t *testing.T) {
	testkit.RoundTrips(t, "identity", map[string]testkit.Codec{
		"AuthMethod":       testkit.Of[identity.AuthMethod](),
		"AuthSession":      testkit.Of[identity.AuthSession](),
		"CreateStaffCmd":   testkit.Of[identity.CreateStaffCmd](),
		"EmployeeRole":     testkit.Of[identity.EmployeeRole](),
		"IdentityError":    testkit.Of[wire.Sum[identity.Error]](),
		"LoginIdentifier":  testkit.Of[identity.LoginIdentifier](),
		"OtpChallengeId":   testkit.Of[identity.OtpChallengeId](),
		"OtpChallengeView": testkit.Of[identity.OtpChallengeView](),
		"OtpCode":          testkit.Of[identity.OtpCode](),
		"Principal":        testkit.Of[identity.Principal](),
		"SessionSubject":   testkit.Of[identity.SessionSubject](),
		"SessionToken":     testkit.Of[identity.SessionToken](),
		"StaffMemberView":  testkit.Of[identity.StaffMemberView](),
	})
}

func TestErrorMessages(t *testing.T) {
	testkit.Messages[identity.Error](t, "identity/IdentityError.messages.json")
}

func demoCredentials(t *testing.T) []identity.RegisterPasswordCmd {
	t.Helper()
	b, err := os.ReadFile("../../demodata/data/demo-credentials.json")
	if err != nil {
		t.Fatal(err)
	}
	cmds, err := wire.Decode[[]identity.RegisterPasswordCmd](b)
	if err != nil {
		t.Fatal(err)
	}
	testkit.EqualJSON(t, "demo-credentials.json", b, testkit.Encode(t, cmds))
	return cmds
}

func TestMalformedSecretsAreRefused(t *testing.T) {
	for _, raw := range []string{"12345", "1234567", "12345a", "", "١٢٣٤٥٦"} {
		if _, err := identity.NewOtpCode(raw); err == nil || err.Error() != "OtpCode must be exactly 6 digits, got '"+raw+"'" {
			t.Errorf("%q: %v", raw, err)
		}
	}
	if code, err := identity.NewOtpCode(" 123456 "); code != "123456" || err != nil {
		t.Error(code, err)
	}
	var token identity.SessionToken
	if err := json.Unmarshal([]byte(`" "`), &token); err == nil {
		t.Error("a blank token was accepted")
	}
	var id identity.OtpChallengeId
	if err := json.Unmarshal([]byte(`""`), &id); err == nil {
		t.Error("a blank challenge id was accepted")
	}
}
