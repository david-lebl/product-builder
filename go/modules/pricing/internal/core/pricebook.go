package core

import (
	"fmt"
	"slices"

	"mpbuilder/modules/pricing"
	"mpbuilder/shared"
)

// priceBook is a pricelist with its entries indexed by what they price.
type priceBook struct {
	*pricing.Pricelist
	entries map[entryKey][]*pricing.PriceEntry // most specific scope first
}

// entryKey identifies a target and phase. Unlike a pricing.Target it compares by value: MaterialRate holds a pointer.
type entryKey struct {
	phase     pricing.ChargePhase
	kind      targetKind
	id        string
	detail    string // stock format, or front ink
	back      string // back ink
	bothSides bool
}

type targetKind uint8

const (
	materialKind targetKind = iota
	inkKind
	finishKind
	finishTypeKind
	methodKind
	processKind
	foldKind
	bindingKind
	categoryKind
	cuttingKind
	versionKind
)

func newPriceBook(p *pricing.Pricelist) *priceBook {
	b := &priceBook{p, make(map[entryKey][]*pricing.PriceEntry, len(p.Entries))}
	for i := range p.Entries {
		e := &p.Entries[i]
		k := keyOf(e.Target.V, e.Phase)
		b.entries[k] = append(b.entries[k], e)
	}
	for _, candidates := range b.entries {
		slices.SortStableFunc(candidates, func(a, b *pricing.PriceEntry) int {
			return b.Scope.Specificity() - a.Scope.Specificity()
		})
	}
	return b
}

func keyOf(target pricing.TargetCase, phase pricing.ChargePhase) entryKey {
	k := entryKey{phase: phase}
	switch t := target.(type) {
	case pricing.MaterialRate:
		k.kind, k.id = materialKind, string(t.MaterialId)
		if t.StockFormatId != nil {
			k.detail = string(*t.StockFormatId)
		}
	case pricing.InkRate:
		k.kind, k.id = inkKind, string(t.PrintingMethodId)
		k.detail, k.back = t.InkKey.FrontNotation, t.InkKey.BackNotation
	case pricing.FinishRate:
		k.kind, k.id, k.bothSides = finishKind, string(t.FinishId), t.MultiplyBySides
	case pricing.FinishTypeRate:
		k.kind, k.id, k.bothSides = finishTypeKind, t.FinishTypeKey, t.MultiplyBySides
	case pricing.PrintingMethodRate:
		k.kind, k.id = methodKind, string(t.PrintingMethodId)
	case pricing.PrintingProcessRate:
		k.kind, k.id = processKind, t.ProcessKey
	case pricing.FoldRate:
		k.kind, k.id = foldKind, t.FoldKey
	case pricing.BindingRate:
		k.kind, k.id = bindingKind, t.BindingKey
	case pricing.CategoryRate:
		k.kind, k.id = categoryKind, string(t.CategoryId)
	case pricing.GuillotineCutting:
		k.kind = cuttingKind
	case pricing.VersionChange:
		k.kind = versionKind
	default:
		panic(fmt.Sprintf("unknown pricing target %T", t))
	}
	return k
}

// offer is a priceBook as seen by one customer ordering from one category.
type offer struct {
	*priceBook
	category  shared.CategoryId
	agreement *pricing.CustomerPriceAgreement // nil when none applies
}

func newOffer(book *priceBook, category shared.CategoryId, agreement *pricing.CustomerPriceAgreement) offer {
	if agreement != nil && agreement.Currency != book.Currency {
		agreement = nil
	}
	return offer{book, category, agreement}
}

// price is the entry chosen for a charge, with the customer's rate.
type price struct {
	target pricing.Target
	rate   pricing.RateModelCase
}

// find returns the most specific price of the first target that has one. The method is that of the component, or the
// product's primary one for order-level charges.
func (o offer) find(phase pricing.ChargePhase, method *shared.PrintingMethodId, targets ...pricing.TargetCase) (price, bool) {
	for _, t := range targets {
		for _, e := range o.entries[keyOf(t, phase)] {
			if e.Scope.Matches(o.category, method) {
				return price{e.Target, o.agreedRate(e)}, true
			}
		}
	}
	return price{}, false
}

func (o offer) volumeCurves() []pricing.VolumeCurve {
	if o.agreement != nil && o.agreement.CustomVolumeCurves != nil {
		return o.agreement.CustomVolumeCurves
	}
	return o.VolumeCurves
}

func (o offer) minimumOrderNet() *shared.Money {
	if o.agreement != nil && o.agreement.MinimumOrderOverride != nil {
		return o.agreement.MinimumOrderOverride
	}
	return o.MinimumOrderNet
}
