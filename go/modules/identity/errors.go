package identity

import (
	"fmt"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

// Error is a refusal by the identity context. Any other error it returns is an infrastructure failure.
type Error interface {
	error
	identityError()
}

type (
	InvalidCredentials struct{}
	AccountNotActive   struct {
		Reason string `json:"reason"`
	}
	AccountNotFound struct {
		Identifier LoginIdentifier `json:"identifier"`
	}
	CredentialAlreadyExists struct {
		Email shared.EmailAddress `json:"email"`
	}
	StaffNotFound struct {
		EmployeeId shared.EmployeeId `json:"employeeId"`
	}
	OtpChallengeNotFound struct {
		ChallengeId OtpChallengeId `json:"challengeId"`
	}
	OtpExpired struct {
		ChallengeId OtpChallengeId `json:"challengeId"`
	}
	OtpAlreadyUsed struct {
		ChallengeId OtpChallengeId `json:"challengeId"`
	}
	OtpInvalid struct {
		RemainingAttempts int `json:"remainingAttempts"`
	}
	OtpTooManyAttempts struct {
		ChallengeId OtpChallengeId `json:"challengeId"`
	}
	SessionNotFound struct{}
	SessionExpired  struct{}
)

var _ = wire.Register(
	wire.Case[InvalidCredentials, Error]("InvalidCredentials"),
	wire.Case[AccountNotActive, Error]("AccountNotActive"),
	wire.Case[AccountNotFound, Error]("AccountNotFound"),
	wire.Case[CredentialAlreadyExists, Error]("CredentialAlreadyExists"),
	wire.Case[StaffNotFound, Error]("StaffNotFound"),
	wire.Case[OtpChallengeNotFound, Error]("OtpChallengeNotFound"),
	wire.Case[OtpExpired, Error]("OtpExpired"),
	wire.Case[OtpAlreadyUsed, Error]("OtpAlreadyUsed"),
	wire.Case[OtpInvalid, Error]("OtpInvalid"),
	wire.Case[OtpTooManyAttempts, Error]("OtpTooManyAttempts"),
	wire.Case[SessionNotFound, Error]("SessionNotFound"),
	wire.Case[SessionExpired, Error]("SessionExpired"),
)

func (InvalidCredentials) identityError()      {}
func (AccountNotActive) identityError()        {}
func (AccountNotFound) identityError()         {}
func (CredentialAlreadyExists) identityError() {}
func (StaffNotFound) identityError()           {}
func (OtpChallengeNotFound) identityError()    {}
func (OtpExpired) identityError()              {}
func (OtpAlreadyUsed) identityError()          {}
func (OtpInvalid) identityError()              {}
func (OtpTooManyAttempts) identityError()      {}
func (SessionNotFound) identityError()         {}
func (SessionExpired) identityError()          {}

func (InvalidCredentials) Error() string { return "Invalid email or password" }

func (e AccountNotActive) Error() string { return "Account is not active: " + e.Reason }

func (e AccountNotFound) Error() string {
	return "No account found for identifier " + shared.ShowCase(e.Identifier)
}

func (e CredentialAlreadyExists) Error() string {
	return fmt.Sprintf("Credentials already exist for '%s'", e.Email)
}

func (e StaffNotFound) Error() string {
	return fmt.Sprintf("Staff member '%s' not found", e.EmployeeId)
}

func (e OtpChallengeNotFound) Error() string {
	return fmt.Sprintf("OTP challenge '%s' not found", e.ChallengeId)
}

func (e OtpExpired) Error() string {
	return fmt.Sprintf("OTP challenge '%s' has expired", e.ChallengeId)
}

func (e OtpAlreadyUsed) Error() string {
	return fmt.Sprintf("OTP challenge '%s' has already been used", e.ChallengeId)
}

func (e OtpInvalid) Error() string {
	return fmt.Sprintf("Invalid OTP code (%d attempts remaining)", e.RemainingAttempts)
}

func (e OtpTooManyAttempts) Error() string {
	return fmt.Sprintf("Too many failed OTP attempts for challenge '%s'", e.ChallengeId)
}

func (SessionNotFound) Error() string { return "Session not found or has been revoked" }

func (SessionExpired) Error() string { return "Session has expired" }
