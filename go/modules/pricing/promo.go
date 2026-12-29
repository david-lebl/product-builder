package pricing

import (
	"encoding/json/jsontext"
	"encoding/json/v2"
	"time"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

// PromoBenefit is what a promo code grants.
type PromoBenefit = wire.Sum[PromoBenefitCase]

type PromoBenefitCase interface{ promoBenefit() }

type (
	PercentageOff struct {
		Percent shared.Percentage `json:"percent"`
	}
	FixedAmountOff struct {
		Amount shared.Price `json:"amount"`
	}
	FreeDelivery struct{}
)

var _ = wire.Register(
	wire.Case[PercentageOff, PromoBenefitCase]("PercentageOff"),
	wire.Case[FixedAmountOff, PromoBenefitCase]("FixedAmountOff"),
	wire.Case[FreeDelivery, PromoBenefitCase]("FreeDelivery"),
)

func (PercentageOff) promoBenefit()  {}
func (FixedAmountOff) promoBenefit() {}
func (FreeDelivery) promoBenefit()   {}

// PromoConstraints limit the use of a promo code. An absent limit or an empty list restricts nothing.
type PromoConstraints struct {
	ValidFrom          *shared.Instant          `json:"validFrom,omitzero"`
	ValidUntil         *shared.Instant          `json:"validUntil,omitzero"`
	MaxUses            *int                     `json:"maxUses,omitzero"`
	CurrentUses        int                      `json:"currentUses" wire:"default"`
	MinimumOrderNet    *shared.Money            `json:"minimumOrderNet,omitzero"`
	AllowedCategories  []shared.CategoryId      `json:"allowedCategories"`
	AllowedSegments    []shared.CustomerSegment `json:"allowedSegments"`
	AllowedCustomerIds []shared.CustomerId      `json:"allowedCustomerIds"`
}

type PromoLifecycleStatus string

const (
	PromoActive    PromoLifecycleStatus = "Active"
	PromoExpired   PromoLifecycleStatus = "Expired"
	PromoExhausted PromoLifecycleStatus = "Exhausted"
	PromoInactive  PromoLifecycleStatus = "Inactive"
)

var PromoLifecycleStatuses = []PromoLifecycleStatus{PromoActive, PromoExpired, PromoExhausted, PromoInactive}

func (x *PromoLifecycleStatus) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "PromoLifecycleStatus", b, PromoLifecycleStatuses)
}

// Epoch as PromoCode.CreatedAt means "not known": saving the code fills it in.
var Epoch = shared.InstantOf(time.Unix(0, 0))

type PromoCode struct {
	Id          shared.DiscountCodeId `json:"id"`
	Code        shared.NonEmptyString `json:"code"`
	Benefit     PromoBenefit          `json:"benefit"`
	Constraints PromoConstraints      `json:"constraints"`
	IsActive    bool                  `json:"isActive"`
	CreatedAt   shared.Instant        `json:"createdAt" wire:"default"`
}

func (x *PromoCode) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain PromoCode
	v := plain{CreatedAt: Epoch}
	if err := json.UnmarshalDecode(dec, &v); err != nil {
		return err
	}
	*x = PromoCode(v)
	return nil
}

func (p PromoCode) LifecycleStatus(now shared.Instant) PromoLifecycleStatus {
	c := p.Constraints
	switch {
	case !p.IsActive:
		return PromoInactive
	case c.ValidUntil != nil && c.ValidUntil.Before(now):
		return PromoExpired
	case c.MaxUses != nil && c.CurrentUses >= *c.MaxUses:
		return PromoExhausted
	}
	return PromoActive
}

// PromoEvaluation is the effect of a promo code on a net subtotal.
type PromoEvaluation struct {
	CodeId       shared.DiscountCodeId `json:"codeId"`
	Code         shared.NonEmptyString `json:"code"`
	Benefit      PromoBenefit          `json:"benefit"`
	DiscountNet  shared.Money          `json:"discountNet"`
	FreeDelivery bool                  `json:"freeDelivery"`
}
