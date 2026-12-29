// Package shared is the kernel every bounded context builds on: identifiers, money, measurements, time, the event bus
// and the blob storage port.
package shared

import (
	"encoding/json/jsontext"
	"encoding/json/v2"
	"errors"
	"fmt"
	"regexp"
	"strings"

	"mpbuilder/wire"
)

type Language string

const (
	En Language = "En"
	Cs Language = "Cs"
)

var Languages = []Language{En, Cs}

func (x *Language) UnmarshalText(b []byte) error { return wire.DecodeEnum(x, "Language", b, Languages) }

func (x Language) Code() string { return strings.ToLower(string(x)) }

func LanguageFromCode(code string) (Language, error) {
	switch c := strings.ToLower(wire.Trim(code)); c {
	case "en":
		return En, nil
	case "cs":
		return Cs, nil
	default:
		return "", fmt.Errorf("Unsupported language code: '%s'", c)
	}
}

// LocalizedString holds translations by language, at least one of them non-blank. JSON: {"En":"…","Cs":"…"} with only
// the present languages; a present translation may be blank.
type LocalizedString struct{ en, cs translation }

type translation struct {
	text    string
	present bool
}

func Localized(en, cs string) LocalizedString {
	return LocalizedString{translation{en, true}, translation{cs, true}}
}

func LocalizedEn(en string) LocalizedString { return LocalizedString{en: translation{en, true}} }

func NewLocalizedString(byLanguage map[Language]string) (LocalizedString, error) {
	var s LocalizedString
	s.en.text, s.en.present = byLanguage[En]
	s.cs.text, s.cs.present = byLanguage[Cs]
	if wire.Trim(s.en.text) == "" && wire.Trim(s.cs.text) == "" {
		return LocalizedString{}, errors.New("LocalizedString must contain at least one non-empty translation")
	}
	return s, nil
}

// In is the translation for lang, else English, else Czech.
func (s LocalizedString) In(lang Language) string {
	if lang == Cs && s.cs.present || !s.en.present {
		return s.cs.text
	}
	return s.en.text
}

func (s LocalizedString) ToMap() map[Language]string {
	m := map[Language]string{}
	if s.en.present {
		m[En] = s.en.text
	}
	if s.cs.present {
		m[Cs] = s.cs.text
	}
	return m
}

func (s LocalizedString) Equal(o LocalizedString) bool { return s == o }

func (s LocalizedString) MarshalJSONTo(enc *jsontext.Encoder) error {
	if err := enc.WriteToken(jsontext.BeginObject); err != nil {
		return err
	}
	for _, t := range [...]struct {
		lang Language
		translation
	}{{En, s.en}, {Cs, s.cs}} {
		if !t.present {
			continue
		}
		if err := enc.WriteToken(jsontext.String(string(t.lang))); err != nil {
			return err
		}
		if err := enc.WriteToken(jsontext.String(t.text)); err != nil {
			return err
		}
	}
	return enc.WriteToken(jsontext.EndObject)
}

func (s *LocalizedString) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	var texts map[Language]*string
	if err := json.UnmarshalDecode(dec, &texts); err != nil {
		return err
	}
	m := make(map[Language]string, len(texts))
	for language, text := range texts {
		if text == nil {
			return errors.New(`expected '"'`)
		}
		m[language] = *text
	}
	v, err := NewLocalizedString(m)
	if err != nil {
		return fmt.Errorf("Invalid LocalizedString: %w", err)
	}
	*s = v
	return nil
}

type NonEmptyString string

func NewNonEmptyString(raw string) (NonEmptyString, error) {
	return wire.NonBlank[NonEmptyString]("String", raw)
}

func (x *NonEmptyString) UnmarshalText(b []byte) error {
	return wire.DecodeText(x, "NonEmptyString", b, NewNonEmptyString)
}

// EmailAddress is trimmed and lower-cased.
type EmailAddress string

var emailPattern = regexp.MustCompile(`^[^@\s]+@[^@\s]+\.[^@\s]+$`)

func NewEmailAddress(raw string) (EmailAddress, error) {
	normalized := strings.ToLower(wire.Trim(raw))
	if !emailPattern.MatchString(normalized) {
		return "", fmt.Errorf("Invalid email address: '%s'", raw)
	}
	return EmailAddress(normalized), nil
}

func (x *EmailAddress) UnmarshalText(b []byte) error {
	return wire.DecodeText(x, "EmailAddress", b, NewEmailAddress)
}

// Version is a document version label.
type Version string

func NewVersion(raw string) (Version, error) { return wire.NonBlank[Version]("Version", raw) }

func (x *Version) UnmarshalText(b []byte) error { return wire.DecodeText(x, "Version", b, NewVersion) }

// ManufacturingSpeed is the customer-facing turnaround tier.
type ManufacturingSpeed string

const (
	SpeedExpress  ManufacturingSpeed = "Express"
	SpeedStandard ManufacturingSpeed = "Standard"
	SpeedEconomy  ManufacturingSpeed = "Economy"
)

var ManufacturingSpeeds = []ManufacturingSpeed{SpeedExpress, SpeedStandard, SpeedEconomy}

func (x *ManufacturingSpeed) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "ManufacturingSpeed", b, ManufacturingSpeeds)
}

type CustomerTier string

const (
	TierStandard CustomerTier = "Standard"
	TierSilver   CustomerTier = "Silver"
	TierGold     CustomerTier = "Gold"
	TierPlatinum CustomerTier = "Platinum"
)

var CustomerTiers = []CustomerTier{TierStandard, TierSilver, TierGold, TierPlatinum}

func (x *CustomerTier) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "CustomerTier", b, CustomerTiers)
}

type CustomerSegment string

const (
	SegmentIndividual CustomerSegment = "Individual"
	SegmentBusiness   CustomerSegment = "Business"
	SegmentAgency     CustomerSegment = "Agency"
)

var CustomerSegments = []CustomerSegment{SegmentIndividual, SegmentBusiness, SegmentAgency}

func (x CustomerSegment) IsB2B() bool { return x != SegmentIndividual }

func (x *CustomerSegment) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "CustomerSegment", b, CustomerSegments)
}

type Address struct {
	Street      NonEmptyString `json:"street"`
	City        NonEmptyString `json:"city"`
	PostalCode  NonEmptyString `json:"postalCode"`
	CountryCode NonEmptyString `json:"countryCode"`
}

// ShopperCase is who owns storefront state (cart, draft artwork): [Guest] or [Customer].
type ShopperCase interface{ shopper() }

type Shopper = wire.Sum[ShopperCase]

type Guest struct {
	GuestId GuestId `json:"guestId"`
}

type Customer struct {
	CustomerId CustomerId `json:"customerId"`
}

func (Guest) shopper()    {}
func (Customer) shopper() {}

var _ = wire.Register(wire.Case[Guest, ShopperCase]("Guest"), wire.Case[Customer, ShopperCase]("Customer"))

func GuestShopper(id GuestId) Shopper { return wire.Of[ShopperCase](Guest{id}) }

func CustomerShopper(id CustomerId) Shopper { return wire.Of[ShopperCase](Customer{id}) }

// ShopperCustomerId is the customer id, if the shopper is a customer.
func ShopperCustomerId(s Shopper) (CustomerId, bool) {
	c, ok := s.V.(Customer)
	return c.CustomerId, ok
}

// ShopperRef is the owner's id; with s.CaseName() it is the key adapters index owners by.
func ShopperRef(s Shopper) string {
	switch v := s.V.(type) {
	case Guest:
		return string(v.GuestId)
	case Customer:
		return string(v.CustomerId)
	}
	panic("empty shopper")
}
