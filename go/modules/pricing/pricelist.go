// Package pricing prices configured products: pricelists, customer agreements, promo codes, quotes and margins. It
// knows nothing about the catalog; callers describe what is billed with a [Subject].
package pricing

import (
	"encoding/json/jsontext"
	"encoding/json/v2"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

type PriceEntryId string

func NewPriceEntryId(raw string) (PriceEntryId, error) {
	return wire.NonBlank[PriceEntryId]("PriceEntryId", raw)
}

func (x *PriceEntryId) UnmarshalText(b []byte) error {
	return wire.DecodeText(x, "PriceEntryId", b, NewPriceEntryId)
}

// Scope restricts a rate or a volume curve to a category, a printing method, or both. The zero value applies
// everywhere.
type Scope struct {
	CategoryId       *shared.CategoryId       `json:"categoryId,omitzero"`
	PrintingMethodId *shared.PrintingMethodId `json:"printingMethodId,omitzero"`
}

func (s Scope) Matches(category shared.CategoryId, method *shared.PrintingMethodId) bool {
	return (s.CategoryId == nil || *s.CategoryId == category) &&
		(s.PrintingMethodId == nil || method != nil && *s.PrintingMethodId == *method)
}

// Specificity ranks matching scopes, the highest wins: category and method 3, method 2, category 1, global 0.
func (s Scope) Specificity() int {
	n := 0
	if s.CategoryId != nil {
		n++
	}
	if s.PrintingMethodId != nil {
		n += 2
	}
	return n
}

type ChargePhase string

const (
	// PhaseVariable charges are subject to volume curves and speed multipliers.
	PhaseVariable ChargePhase = "VariableDiscountable"
	// PhaseSetup charges are one-time fees added after the volume discount and the speed multiplier.
	PhaseSetup ChargePhase = "OneTimeSetup"
)

var ChargePhases = []ChargePhase{PhaseVariable, PhaseSetup}

func (x *ChargePhase) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "ChargePhase", b, ChargePhases)
}

// PriceEntry says what something costs, where that applies, and when it is added.
type PriceEntry struct {
	Id     PriceEntryId `json:"id"`
	Target Target       `json:"target"`
	Scope  Scope        `json:"scope" wire:"default"`
	Phase  ChargePhase  `json:"phase" wire:"default"`
	Rate   RateModel    `json:"rate"`
}

func (x *PriceEntry) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain PriceEntry
	v := plain{Phase: PhaseVariable}
	if err := json.UnmarshalDecode(dec, &v); err != nil {
		return err
	}
	*x = PriceEntry(v)
	return nil
}

// VolumeBasis is the quantity a volume curve is looked up by.
type VolumeBasis string

const (
	BasisFinishedUnits    VolumeBasis = "FinishedUnits"
	BasisTotalPressSheets VolumeBasis = "TotalPressSheets"
	BasisTotalAreaSqM     VolumeBasis = "TotalAreaSqM"
)

var VolumeBases = []VolumeBasis{BasisFinishedUnits, BasisTotalPressSheets, BasisTotalAreaSqM}

func (x *VolumeBasis) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "VolumeBasis", b, VolumeBases)
}

// VolumeTier applies from MinThreshold to MaxThreshold, both included.
type VolumeTier struct {
	MinThreshold shared.Decimal  `json:"minThreshold"`
	MaxThreshold *shared.Decimal `json:"maxThreshold,omitzero"`
	Multiplier   shared.Decimal  `json:"multiplier"`
}

func (t VolumeTier) Matches(volume shared.Decimal) bool {
	return volume.GreaterOrEqual(t.MinThreshold) && (t.MaxThreshold == nil || volume.LessOrEqual(*t.MaxThreshold))
}

type VolumeCurve struct {
	Scope Scope                     `json:"scope"`
	Basis VolumeBasis               `json:"basis"`
	Tiers wire.NonEmpty[VolumeTier] `json:"tiers"`
}

// QueueThreshold raises the price once the shop's utilisation reaches MinUtilisation. All reached thresholds add up.
type QueueThreshold struct {
	MinUtilisation       shared.Decimal `json:"minUtilisation"`
	AdditionalMultiplier shared.Decimal `json:"additionalMultiplier"`
}

type SpeedSurchargePolicy struct {
	Speed           shared.ManufacturingSpeed `json:"speed"`
	BaseMultiplier  shared.Decimal            `json:"baseMultiplier"`
	QueueThresholds []QueueThreshold          `json:"queueThresholds"`
	SubjectToSurge  bool                      `json:"subjectToSurge" wire:"default"`
}

func (x *SpeedSurchargePolicy) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain SpeedSurchargePolicy
	v := plain{SubjectToSurge: true}
	if err := json.UnmarshalDecode(dec, &v); err != nil {
		return err
	}
	*x = SpeedSurchargePolicy(v)
	return nil
}

type TaxPolicy struct {
	DefaultRate       shared.TaxRate                       `json:"defaultRate"`
	CategoryOverrides map[shared.CategoryId]shared.TaxRate `json:"categoryOverrides"`
}

func (p TaxPolicy) RateFor(category shared.CategoryId) shared.TaxRate {
	if r, ok := p.CategoryOverrides[category]; ok {
		return r
	}
	return p.DefaultRate
}

// Pricelist is the price configuration of one currency. Pricelists are shared between requests and never modified.
type Pricelist struct {
	Id              shared.PricelistId                                 `json:"id"`
	Version         shared.Version                                     `json:"version"`
	Currency        shared.Currency                                    `json:"currency"`
	Entries         []PriceEntry                                       `json:"entries"`
	VolumeCurves    []VolumeCurve                                      `json:"volumeCurves"`
	SpeedPolicies   map[shared.ManufacturingSpeed]SpeedSurchargePolicy `json:"speedPolicies"`
	MinimumOrderNet *shared.Money                                      `json:"minimumOrderNet,omitzero"`
	TaxPolicy       TaxPolicy                                          `json:"taxPolicy"`
}
