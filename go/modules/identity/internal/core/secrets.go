package core

import (
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/base64"
	"encoding/hex"
	"math/big"
	"strconv"
	"strings"
	"uuid"

	"mpbuilder/modules/identity"
	"mpbuilder/shared"
)

// hashSecret is the format of the stored password and code hashes. The Scala server reads the same tables, so it
// cannot be changed on this side alone.
func hashSecret(secret, salt string) string {
	digest := sha256.Sum256([]byte(salt + ":" + secret))
	return hex.EncodeToString(digest[:])
}

func verifySecret(secret, salt, expectedHash string) bool {
	return subtle.ConstantTimeCompare([]byte(hashSecret(secret, salt)), []byte(expectedHash)) == 1
}

// maskEmail shows at most two characters of the local part: "ja***@example.cz".
func maskEmail(email shared.EmailAddress) string {
	local, domain, ok := strings.Cut(string(email), "@")
	name := []rune(local)
	if !ok || len(name) == 0 {
		return "***"
	}
	shown := 1
	if len(name) > 2 {
		shown = 2
	}
	return string(name[:shown]) + "***@" + domain
}

// Tokens generates identifiers and secrets.
type Tokens interface {
	SessionToken() identity.SessionToken
	GuestId() shared.GuestId
	OtpChallengeId() identity.OtpChallengeId
	OtpCode() identity.OtpCode
	Salt() string
}

// SecureTokens draws from the operating system's random source.
type SecureTokens struct{}

func randomBytes(n int) []byte {
	b := make([]byte, n)
	_, _ = rand.Read(b) // never fails: it aborts the program instead
	return b
}

func (SecureTokens) SessionToken() identity.SessionToken {
	return identity.SessionToken(base64.RawURLEncoding.EncodeToString(randomBytes(32)))
}

func (SecureTokens) GuestId() shared.GuestId {
	return shared.GuestId("guest-" + uuid.NewV4().String())
}

func (SecureTokens) OtpChallengeId() identity.OtpChallengeId {
	return identity.OtpChallengeId("otp-" + uuid.NewV4().String())
}

// OtpCode is between 100000 and 999999.
func (SecureTokens) OtpCode() identity.OtpCode {
	n, err := rand.Int(rand.Reader, big.NewInt(900_000))
	if err != nil {
		panic(err) // rand.Reader never fails
	}
	return identity.OtpCode(strconv.FormatInt(100_000+n.Int64(), 10))
}

func (SecureTokens) Salt() string { return hex.EncodeToString(randomBytes(16)) }
