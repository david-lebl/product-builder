package core

import (
	"slices"

	"mpbuilder/modules/pricing"
	"mpbuilder/shared"
)

// primaryMethod is the first component's printing method that is set; order-level prices are looked up by it.
func primaryMethod(s *pricing.Subject) *shared.PrintingMethodId {
	for i := range s.Components {
		if m := s.Components[i].PrintingMethodId; m != nil {
			return m
		}
	}
	return nil
}

// orderCharges are the variable charges for the product as a whole.
func (o offer) orderCharges(s *pricing.Subject, method *shared.PrintingMethodId) []pricing.ChargeLine {
	var lines []pricing.ChargeLine
	add := func(target pricing.TargetCase, kind pricing.ChargeKindCase, qty int) {
		if p, ok := o.find(pricing.PhaseVariable, method, target); ok {
			lines = append(lines, orderLine(p.rate, kind, shared.Dec(int64(qty))))
		}
	}
	qty := int(s.Quantity)

	var processes []string
	for i := range s.Components {
		if key := s.Components[i].PrintingProcessKey; key != nil && !slices.Contains(processes, *key) {
			processes = append(processes, *key)
			add(pricing.PrintingProcessRate{ProcessKey: *key}, pricing.PrintingProcessCharge{ProcessKey: *key}, qty)
		}
	}
	add(pricing.CategoryRate{CategoryId: s.CategoryId}, pricing.CategoryCharge{CategoryId: s.CategoryId}, qty)
	if s.FoldKey != nil {
		add(pricing.FoldRate{FoldKey: *s.FoldKey}, pricing.FoldCharge{FoldKey: *s.FoldKey}, qty)
	}
	if s.BindingKey != nil {
		add(pricing.BindingRate{BindingKey: *s.BindingKey}, pricing.BindingCharge{BindingKey: *s.BindingKey}, qty)
	}
	if extra := s.VersionCount.ExtraVersions(); extra > 0 {
		add(pricing.VersionChange{}, pricing.VersionChangeCharge{ExtraVersions: extra}, extra)
	}
	return lines
}

// setupFees are charged once per order, however many components need the same setup.
func (o offer) setupFees(s *pricing.Subject, method *shared.PrintingMethodId) []pricing.ChargeLine {
	lines := o.finishSetupFees(s, method)
	add := func(method *shared.PrintingMethodId, target pricing.TargetCase) {
		if p, ok := o.find(pricing.PhaseSetup, method, target); ok {
			lines = append(lines, setupFee(p))
		}
	}

	var methods []shared.PrintingMethodId
	for i := range s.Components {
		if m := s.Components[i].PrintingMethodId; m != nil && !slices.Contains(methods, *m) {
			methods = append(methods, *m)
			add(m, pricing.PrintingMethodRate{PrintingMethodId: *m})
		}
	}
	if s.FoldKey != nil {
		add(method, pricing.FoldRate{FoldKey: *s.FoldKey})
	}
	if s.BindingKey != nil {
		add(method, pricing.BindingRate{BindingKey: *s.BindingKey})
	}
	if extra := s.VersionCount.ExtraVersions(); extra > 0 {
		if p, ok := o.find(pricing.PhaseSetup, method, pricing.VersionChange{}); ok {
			unit := simpleRate(p.rate).Rounded()
			lines = append(lines, pricing.ChargeLine{
				Kind:      pricing.ChargeKind{V: pricing.VersionChangeCharge{ExtraVersions: extra}},
				UnitPrice: unit,
				Quantity:  shared.Dec(int64(extra)),
				Total:     unit.TimesInt(extra).Rounded(),
			})
		}
	}
	return lines
}

// finishSetupFees charges each finish once. The fee of a finish type applies once per type, and only when no finish of
// that type has a fee of its own.
func (o offer) finishSetupFees(s *pricing.Subject, method *shared.PrintingMethodId) []pricing.ChargeLine {
	var distinct []*pricing.Finish
	for i := range s.Components {
		finishes := s.Components[i].Finishes
		for j := range finishes {
			f := &finishes[j]
			if !slices.ContainsFunc(distinct, func(d *pricing.Finish) bool { return d.FinishId == f.FinishId }) {
				distinct = append(distinct, f)
			}
		}
	}

	var lines []pricing.ChargeLine
	var chargedTypes []string
	for _, f := range distinct {
		p, ok := o.find(pricing.PhaseSetup, method,
			pricing.FinishRate{FinishId: f.FinishId},
			pricing.FinishRate{FinishId: f.FinishId, MultiplyBySides: true})
		if ok {
			lines = append(lines, setupFee(p))
			chargedTypes = append(chargedTypes, f.FinishTypeKey)
		}
	}
	for _, f := range distinct {
		if slices.Contains(chargedTypes, f.FinishTypeKey) {
			continue
		}
		chargedTypes = append(chargedTypes, f.FinishTypeKey)
		p, ok := o.find(pricing.PhaseSetup, method,
			pricing.FinishTypeRate{FinishTypeKey: f.FinishTypeKey},
			pricing.FinishTypeRate{FinishTypeKey: f.FinishTypeKey, MultiplyBySides: true})
		if ok {
			lines = append(lines, setupFee(p))
		}
	}
	return lines
}

func setupFee(p price) pricing.ChargeLine {
	return singleLine(pricing.SetupFee{Target: p.target}, simpleRate(p.rate).Rounded())
}
