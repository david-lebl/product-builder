package customers

import (
	"fmt"
	"regexp"
	"strings"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

// Ico is a Czech company registration number (IČO): 8 digits, the last of which is a mod-11 check digit.
type Ico string

var (
	icoPattern = regexp.MustCompile(`^[0-9]{8}$`)
	dicPattern = regexp.MustCompile(`^CZ[0-9]{8,10}$`)
)

func NewIco(raw string) (Ico, error) {
	s := CompactCompanyId(raw)
	if !icoPattern.MatchString(s) {
		return "", fmt.Errorf("IČO must have exactly 8 digits, got '%s'", raw)
	}
	sum := 0
	for i := range 7 {
		sum += int(s[i]-'0') * (8 - i)
	}
	if check := (11 - sum%11) % 10; int(s[7]-'0') != check {
		return "", fmt.Errorf("IČO '%s' has an invalid check digit", s)
	}
	return Ico(s), nil
}

// StripSpace removes all ASCII whitespace.
func StripSpace(s string) string {
	return strings.Map(func(r rune) rune {
		if strings.ContainsRune(" \t\n\v\f\r", r) {
			return -1
		}
		return r
	}, s)
}

// CompactCompanyId removes whitespace and upper-cases ("cz 2707 4358" → "CZ27074358").
func CompactCompanyId(raw string) string { return strings.ToUpper(StripSpace(raw)) }

func IsCzech(countryCode string) bool { return strings.EqualFold(wire.Trim(countryCode), "CZ") }

// ValidateDic returns the compacted Czech VAT id (DIČ): CZ and 8 digits for a legal entity (its IČO), 9–10 for a
// natural person.
func ValidateDic(raw string) (string, error) {
	s := CompactCompanyId(raw)
	if !dicPattern.MatchString(s) {
		return "", fmt.Errorf("DIČ must be 'CZ' followed by 8–10 digits, got '%s'", raw)
	}
	return s, nil
}

// NormalizeCompany compacts the identifiers of a company billed in countryCode. Czech ones must be valid; the rules of
// other countries are not known.
func NormalizeCompany(company CompanyProfile, countryCode string) (CompanyProfile, error) {
	if !IsCzech(countryCode) {
		company.RegistrationNumber = shared.NonEmptyString(CompactCompanyId(string(company.RegistrationNumber)))
		if company.VatId != nil {
			company.VatId = shared.Ptr(shared.NonEmptyString(CompactCompanyId(string(*company.VatId))))
		}
		return company, nil
	}
	ico, err := NewIco(string(company.RegistrationNumber))
	if err != nil {
		return CompanyProfile{}, InvalidCompanyIdentifier{err.Error()}
	}
	company.RegistrationNumber = shared.NonEmptyString(ico)
	if company.VatId != nil {
		dic, err := ValidateDic(string(*company.VatId))
		if err != nil {
			return CompanyProfile{}, InvalidCompanyIdentifier{err.Error()}
		}
		company.VatId = shared.Ptr(shared.NonEmptyString(dic))
	}
	return company, nil
}
