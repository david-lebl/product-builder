package pricing

import (
	"mpbuilder/shared"
	"mpbuilder/wire"
)

// AgreementTarget is who an agreement is for. Values are comparable with ==.
type AgreementTarget = wire.Sum[AgreementTargetCase]

type AgreementTargetCase interface{ agreementTarget() }

type (
	SpecificCustomer struct {
		CustomerId shared.CustomerId `json:"customerId"`
	}
	TierDefault struct {
		Tier shared.CustomerTier `json:"tier"`
	}
)

var _ = wire.Register(
	wire.Case[SpecificCustomer, AgreementTargetCase]("SpecificCustomer"),
	wire.Case[TierDefault, AgreementTargetCase]("TierDefault"),
)

func (SpecificCustomer) agreementTarget() {}
func (TierDefault) agreementTarget()      {}

// CustomerPriceAgreement changes a pricelist for one customer or tier. The most specific discount applies alone:
// fixed material rate, then material or finish, then category, then global. Setup fees are never discounted.
type CustomerPriceAgreement struct {
	Target             AgreementTarget                         `json:"target"`
	Currency           shared.Currency                         `json:"currency"`
	GlobalDiscount     *shared.Percentage                      `json:"globalDiscount,omitzero"`
	CategoryDiscounts  map[shared.CategoryId]shared.Percentage `json:"categoryDiscounts"`
	MaterialDiscounts  map[shared.MaterialId]shared.Percentage `json:"materialDiscounts"`
	FixedMaterialRates map[shared.MaterialId]RateModel         `json:"fixedMaterialRates"`
	FinishDiscounts    map[shared.FinishId]shared.Percentage   `json:"finishDiscounts"`
	// CustomVolumeCurves replace those of the pricelist, unless nil. An empty list removes them.
	CustomVolumeCurves   []VolumeCurve `json:"customVolumeCurves,omitzero"`
	MinimumOrderOverride *shared.Money `json:"minimumOrderOverride,omitzero"`
}
