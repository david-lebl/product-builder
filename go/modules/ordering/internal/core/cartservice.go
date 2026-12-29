package core

import (
	"context"

	"mpbuilder/modules/ordering"
	"mpbuilder/shared"
)

type cartService struct{ repo CartRepository }

// update applies change to the owner's cart, which must exist: otherwise it fails with missing.
func (s *cartService) update(ctx context.Context, owner shared.Shopper, missing error, change func(*Cart) (*Cart, error)) (*ordering.CartView, error) {
	var updated *Cart
	err := s.repo.Update(ctx, owner, func(c *Cart) (_ *Cart, err error) {
		if c == nil {
			return nil, missing
		}
		updated, err = change(c)
		return updated, err
	})
	if err != nil {
		return nil, err
	}
	return updated.View(), nil
}

func (s *cartService) GetCart(ctx context.Context, owner shared.Shopper) (*ordering.CartView, error) {
	cart, err := s.repo.Find(ctx, owner)
	return cart.View(), err
}

func (s *cartService) AddLine(ctx context.Context, owner shared.Shopper, line ordering.CartLine) (*ordering.CartView, error) {
	var updated *Cart
	err := s.repo.Update(ctx, owner, func(c *Cart) (_ *Cart, err error) {
		if c == nil {
			updated = startCart(owner, line)
			return updated, nil
		}
		updated, err = c.addLine(line)
		return updated, err
	})
	if err != nil {
		return nil, err
	}
	return updated.View(), nil
}

func (s *cartService) UpdateLineCopies(ctx context.Context, owner shared.Shopper, lineId ordering.OrderLineId, copies shared.Quantity) (*ordering.CartView, error) {
	return s.update(ctx, owner, ordering.CartLineNotFound{LineId: lineId}, func(c *Cart) (*Cart, error) {
		return c.withCopies(lineId, copies)
	})
}

func (s *cartService) ReplaceLine(ctx context.Context, owner shared.Shopper, line ordering.CartLine) (*ordering.CartView, error) {
	return s.update(ctx, owner, ordering.CartLineNotFound{LineId: line.LineId}, func(c *Cart) (*Cart, error) {
		return c.replaceLine(line)
	})
}

func (s *cartService) RemoveLine(ctx context.Context, owner shared.Shopper, lineId ordering.OrderLineId) (*ordering.CartView, error) {
	return s.update(ctx, owner, ordering.CartLineNotFound{LineId: lineId}, func(c *Cart) (*Cart, error) {
		return c.removeLine(lineId)
	})
}

func (s *cartService) ClearCart(ctx context.Context, owner shared.Shopper) error {
	return s.repo.Update(ctx, owner, func(*Cart) (*Cart, error) { return nil, nil })
}

func (s *cartService) ApplyPromo(ctx context.Context, owner shared.Shopper, promo ordering.AppliedPromoSnapshot) (*ordering.CartView, error) {
	return s.update(ctx, owner, ordering.EmptyCart{}, func(c *Cart) (*Cart, error) { return c.withPromo(&promo), nil })
}

func (s *cartService) RemovePromo(ctx context.Context, owner shared.Shopper) (*ordering.CartView, error) {
	var updated *Cart
	err := s.repo.Update(ctx, owner, func(c *Cart) (*Cart, error) {
		if c != nil {
			updated = c.withPromo(nil)
		}
		return updated, nil
	})
	if err != nil {
		return nil, err
	}
	return updated.View(), nil
}

func (s *cartService) TransferCart(ctx context.Context, from, to shared.Shopper) (dropped []ordering.CartLine, err error) {
	err = s.repo.Move(ctx, from, to, func(source, into *Cart) *Cart {
		if into == nil {
			return &Cart{Owner: to, Lines: source.Lines, AppliedPromo: source.AppliedPromo}
		}
		into, dropped = into.absorb(source)
		return into
	})
	if err != nil {
		return nil, err
	}
	return dropped, nil
}
