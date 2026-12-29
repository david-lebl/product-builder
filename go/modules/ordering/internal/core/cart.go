package core

import (
	"maps"
	"slices"

	"mpbuilder/modules/ordering"
	"mpbuilder/shared"
)

// Cart belongs to one shopper, who has no other. It always has a line, and all its lines are in one currency. An artwork
// backs at most one line, because checkout moves each artwork to exactly one order line.
//
// Its methods return a changed copy.
type Cart struct {
	Owner        shared.Shopper
	Lines        []ordering.CartLine
	AppliedPromo *ordering.AppliedPromoSnapshot
}

func startCart(owner shared.Shopper, line ordering.CartLine) *Cart {
	return &Cart{Owner: owner, Lines: []ordering.CartLine{normalized(line)}}
}

func normalized(line ordering.CartLine) ordering.CartLine {
	line.ProductionNote = ordering.NormalizeProductionNote(line.ProductionNote)
	return line
}

func (c *Cart) currency() shared.Currency { return c.Lines[0].Price.Currency }

func (c *Cart) withLines(lines []ordering.CartLine) *Cart {
	return &Cart{Owner: c.Owner, Lines: lines, AppliedPromo: c.AppliedPromo}
}

func (c *Cart) withPromo(promo *ordering.AppliedPromoSnapshot) *Cart {
	return &Cart{Owner: c.Owner, Lines: c.Lines, AppliedPromo: promo}
}

func (c *Cart) indexOf(id ordering.OrderLineId) (int, error) {
	i := slices.IndexFunc(c.Lines, func(l ordering.CartLine) bool { return l.LineId == id })
	if i < 0 {
		return i, ordering.CartLineNotFound{LineId: id}
	}
	return i, nil
}

func (c *Cart) addLine(line ordering.CartLine) (*Cart, error) {
	if line.Price.Currency != c.currency() {
		return nil, ordering.CurrencyMismatch{Expected: c.currency(), Actual: line.Price.Currency}
	}
	if err := c.checkArtworks(line); err != nil {
		return nil, err
	}
	return c.withLines(append(slices.Clip(c.Lines), normalized(line))), nil
}

func (c *Cart) replaceLine(line ordering.CartLine) (*Cart, error) {
	i, err := c.indexOf(line.LineId)
	if err != nil {
		return nil, err
	}
	for _, other := range c.Lines {
		if other.LineId != line.LineId && other.Price.Currency != line.Price.Currency {
			return nil, ordering.CurrencyMismatch{Expected: other.Price.Currency, Actual: line.Price.Currency}
		}
	}
	if err := c.checkArtworks(line); err != nil {
		return nil, err
	}
	lines := slices.Clone(c.Lines)
	lines[i] = normalized(line)
	return c.withLines(lines), nil
}

func (c *Cart) withCopies(id ordering.OrderLineId, copies shared.Quantity) (*Cart, error) {
	i, err := c.indexOf(id)
	if err != nil {
		return nil, err
	}
	lines := slices.Clone(c.Lines)
	lines[i].Copies = copies
	return c.withLines(lines), nil
}

// removeLine returns nil when no line is left.
func (c *Cart) removeLine(id ordering.OrderLineId) (*Cart, error) {
	i, err := c.indexOf(id)
	if err != nil {
		return nil, err
	}
	if len(c.Lines) == 1 {
		return nil, nil
	}
	return c.withLines(slices.Delete(slices.Clone(c.Lines), i, i+1)), nil
}

// absorb adds the lines of other and returns those that are in another currency and could not join.
func (c *Cart) absorb(other *Cart) (merged *Cart, dropped []ordering.CartLine) {
	lines := slices.Clip(c.Lines)
	for _, l := range other.Lines {
		if l.Price.Currency == c.currency() {
			lines = append(lines, l)
		} else {
			dropped = append(dropped, l)
		}
	}
	return c.withLines(lines), dropped
}

// checkArtworks refuses a line with an artwork that another line uses.
func (c *Cart) checkArtworks(line ordering.CartLine) error {
	taken := map[shared.ArtworkId]bool{}
	for _, other := range c.Lines {
		if other.LineId != line.LineId {
			for _, id := range other.ArtworkIds {
				taken[id] = true
			}
		}
	}
	for _, component := range slices.Sorted(maps.Keys(line.ArtworkIds)) {
		if id := line.ArtworkIds[component]; taken[id] {
			return ordering.ArtworkAlreadyInCart{ArtworkId: id}
		}
	}
	return nil
}

// View is nil for a nil cart.
func (c *Cart) View() *ordering.CartView {
	if c == nil {
		return nil
	}
	amounts := make([]taxedAmount, len(c.Lines))
	weight, weightKnown := shared.Zero, true
	for i := range c.Lines {
		l := &c.Lines[i]
		amounts[i] = taxedAmount{l.LineNetTotal(), l.Price.TaxRate}
		if w := l.TotalWeightGrams(); w != nil {
			weight = weight.Add(*w)
		} else {
			weightKnown = false
		}
	}
	net, discount, tax := linesTotals(amounts, c.AppliedPromo)
	discounted := net.Sub(discount).Rounded()
	view := &ordering.CartView{
		Owner:            c.Owner,
		Currency:         c.currency(),
		Lines:            c.Lines,
		AppliedPromo:     c.AppliedPromo,
		LinesNetTotal:    net,
		PromoDiscountNet: discount,
		NetTotal:         discounted,
		TaxTotal:         tax,
		GrossTotal:       discounted.Add(tax).Rounded(),
	}
	if weightKnown {
		view.TotalWeightGrams = &weight
	}
	return view
}
