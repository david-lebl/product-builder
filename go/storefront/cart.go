package storefront

import (
	"context"
	"errors"
	"maps"
	"slices"

	"mpbuilder/modules/artwork"
	"mpbuilder/modules/catalog"
	"mpbuilder/modules/customers"
	"mpbuilder/modules/identity"
	"mpbuilder/modules/ordering"
	"mpbuilder/modules/pricing"
	"mpbuilder/shared"
)

type artworkIds = map[shared.ComponentKey]shared.ArtworkId

func (f *Facade) GetCart(ctx context.Context, token identity.SessionToken) (CartResponse, error) {
	id, err := f.shopperId(ctx, token)
	if err != nil {
		return CartResponse{}, err
	}
	cart, err := f.deps.Carts.GetCart(ctx, id)
	return CartResponse{cart}, wrapError(err)
}

// AddToCart configures and prices the product anew. The artworks must be drafts of the shopper for their component.
func (f *Facade) AddToCart(ctx context.Context, token identity.SessionToken, r AddToCartRequest) (*ordering.CartView, error) {
	s, err := f.shopper(ctx, token)
	if err != nil {
		return nil, err
	}
	item := QuickOrderItem(r)
	quoted, err := f.quoteLine(ctx, s, item)
	if err != nil {
		return nil, err
	}
	lineId, err := nextId[ordering.OrderLineId](ctx, f, "line")
	if err != nil {
		return nil, err
	}
	if item.ArtworkIds, err = f.artworksOfOwn(ctx, s.id, lineId, r.ArtworkIds); err != nil {
		return nil, err
	}
	return wrap(f.deps.Carts.AddLine(ctx, s.id, cartLine(lineId, quoted, item)))
}

func (f *Facade) quoteLine(ctx context.Context, s *shopper, item QuickOrderItem) (*ProductBuilderQuoteResult, error) {
	if err := f.verifyOwnDrafts(ctx, s.id, item.ArtworkIds); err != nil {
		return nil, err
	}
	return f.quoteItem(ctx, s.customer(), item)
}

func (f *Facade) quoteItem(ctx context.Context, customer *customers.View, item QuickOrderItem) (*ProductBuilderQuoteResult, error) {
	return f.quote(ctx, customer, ConfigureAndQuoteRequest{Cmd: item.Cmd, Currency: item.Currency, Speed: item.Speed, Lang: shared.En})
}

func (f *Facade) cartLine(ctx context.Context, owner shared.Shopper, id ordering.OrderLineId) (*ordering.CartLine, error) {
	cart, err := f.deps.Carts.GetCart(ctx, owner)
	if err != nil {
		return nil, wrapError(err)
	}
	if cart != nil {
		for i := range cart.Lines {
			if cart.Lines[i].LineId == id {
				return &cart.Lines[i], nil
			}
		}
	}
	return nil, wrapError(ordering.CartLineNotFound{LineId: id})
}

// GetCartLineConfiguration reopens a line in the configurator, to edit or copy it.
func (f *Facade) GetCartLineConfiguration(ctx context.Context, token identity.SessionToken, lineId ordering.OrderLineId) (*CartLineConfiguration, error) {
	id, err := f.shopperId(ctx, token)
	if err != nil {
		return nil, err
	}
	line, err := f.cartLine(ctx, id, lineId)
	if err != nil {
		return nil, err
	}
	configurationId, err := nextId[catalog.ConfigurationId](ctx, f, "cfg-line")
	if err != nil {
		return nil, err
	}
	cmd, err := f.withoutDefaultBleed(ctx, selectionOf(configurationId, line))
	if err != nil {
		return nil, err
	}
	artworks := map[shared.ComponentKey]*artwork.SubmissionView{}
	for key, artworkId := range line.ArtworkIds {
		view, err := f.findArtwork(ctx, artworkId)
		if err != nil {
			return nil, err
		}
		if view != nil {
			artworks[key] = view
		}
	}
	return &CartLineConfiguration{
		LineId: lineId, Cmd: cmd, Speed: line.Speed, Copies: line.Copies, Artworks: artworks, ProductionNote: line.ProductionNote,
	}, nil
}

// withoutDefaultBleed drops a requested bleed that equals the product's default, so that the bleed keeps following the
// default when the customer changes the printing method.
func (f *Facade) withoutDefaultBleed(ctx context.Context, cmd catalog.ConfigureProductCmd) (catalog.ConfigureProductCmd, error) {
	auto := cmd
	auto.Specs.Bleed = nil
	configured, err := f.deps.Catalog.Configure(ctx, auto)
	if _, refused := errors.AsType[catalog.Error](err); refused {
		return cmd, nil
	}
	if err != nil {
		return cmd, err
	}
	if defaultBleed(&configured.Product).Equal(*cmd.Specs.Bleed) {
		return auto, nil
	}
	return cmd, nil
}

// UpdateCartLineConfiguration configures and prices a line anew, keeping its id, position and copies. It deletes the
// artworks the line no longer uses.
func (f *Facade) UpdateCartLineConfiguration(ctx context.Context, token identity.SessionToken, lineId ordering.OrderLineId, r UpdateCartLineRequest) (*ordering.CartView, error) {
	s, err := f.shopper(ctx, token)
	if err != nil {
		return nil, err
	}
	existing, err := f.cartLine(ctx, s.id, lineId)
	if err != nil {
		return nil, err
	}
	item := QuickOrderItem{
		Cmd: r.Cmd, Currency: r.Currency, Speed: r.Speed, Copies: existing.Copies, ArtworkIds: r.ArtworkIds,
		ProductionNote: r.ProductionNote,
	}
	quoted, err := f.quoteLine(ctx, s, item)
	if err != nil {
		return nil, err
	}
	if item.ArtworkIds, err = f.artworksOfOwn(ctx, s.id, lineId, r.ArtworkIds); err != nil {
		return nil, err
	}
	cart, err := f.deps.Carts.ReplaceLine(ctx, s.id, cartLine(lineId, quoted, item))
	if err != nil {
		return nil, wrapError(err)
	}
	kept := slices.Collect(maps.Values(item.ArtworkIds))
	for _, artworkId := range existing.ArtworkIds {
		if slices.Contains(kept, artworkId) {
			continue
		}
		// A refusal means the draft is already gone or ordered.
		if err := f.deps.Artwork.DeleteDraft(ctx, artworkId); err != nil {
			if _, refused := errors.AsType[artwork.Error](err); !refused {
				return nil, err
			}
		}
	}
	return cart, nil
}

func (f *Facade) UpdateCartLineCopies(ctx context.Context, token identity.SessionToken, lineId ordering.OrderLineId, r UpdateCopiesRequest) (*ordering.CartView, error) {
	id, err := f.shopperId(ctx, token)
	if err != nil {
		return nil, err
	}
	return wrap(f.deps.Carts.UpdateLineCopies(ctx, id, lineId, r.Copies))
}

func (f *Facade) RemoveCartLine(ctx context.Context, token identity.SessionToken, lineId ordering.OrderLineId) (CartResponse, error) {
	id, err := f.shopperId(ctx, token)
	if err != nil {
		return CartResponse{}, err
	}
	cart, err := f.deps.Carts.RemoveLine(ctx, id, lineId)
	return CartResponse{cart}, wrapError(err)
}

func (f *Facade) ClearCart(ctx context.Context, token identity.SessionToken) error {
	id, err := f.shopperId(ctx, token)
	if err != nil {
		return err
	}
	return wrapError(f.deps.Carts.ClearCart(ctx, id))
}

func (f *Facade) ApplyCartPromo(ctx context.Context, token identity.SessionToken, r ApplyPromoRequest) (*ordering.CartView, error) {
	s, err := f.shopper(ctx, token)
	if err != nil {
		return nil, err
	}
	cart, err := f.deps.Carts.GetCart(ctx, s.id)
	if err != nil {
		return nil, wrapError(err)
	}
	if cart == nil {
		return nil, wrapError(ordering.EmptyCart{})
	}
	promo, err := f.evaluatePromo(ctx, r.Code, cart.Lines, cart.Currency, s.customer())
	if err != nil {
		return nil, err
	}
	return wrap(f.deps.Carts.ApplyPromo(ctx, s.id, *promo))
}

func (f *Facade) RemoveCartPromo(ctx context.Context, token identity.SessionToken) (CartResponse, error) {
	id, err := f.shopperId(ctx, token)
	if err != nil {
		return CartResponse{}, err
	}
	cart, err := f.deps.Carts.RemovePromo(ctx, id)
	return CartResponse{cart}, wrapError(err)
}

func (f *Facade) evaluatePromo(ctx context.Context, code string, lines []ordering.CartLine, currency shared.Currency, customer *customers.View) (*ordering.AppliedPromoSnapshot, error) {
	cmd := pricing.EvaluatePromoCmd{Code: code, OrderNetTotal: itemsNet(lines), Currency: currency}
	for i := range lines {
		if id := lines[i].Product.CategoryId; !slices.Contains(cmd.CategoryIds, id) {
			cmd.CategoryIds = append(cmd.CategoryIds, id)
		}
	}
	if customer != nil {
		cmd.CustomerId, cmd.CustomerSegment = &customer.Id, &customer.Segment
	}
	e, err := f.deps.Pricing.EvaluatePromoCode(ctx, cmd)
	if err != nil {
		return nil, wrapError(err)
	}
	return &ordering.AppliedPromoSnapshot{CodeId: e.CodeId, Code: e.Code, DiscountNet: e.DiscountNet, FreeDelivery: e.FreeDelivery}, nil
}

func itemsNet(lines []ordering.CartLine) shared.Money {
	var total shared.Money
	for i := range lines {
		total = total.Add(lines[i].LineNetTotal())
	}
	return total.Rounded()
}

// byComponent lists artworks in a fixed order.
func byComponent(ids artworkIds) []shared.ComponentKey { return slices.Sorted(maps.Keys(ids)) }

// artworksOfOwn replaces every artwork that is on another line of the cart by a copy: an artwork belongs to one line,
// and a line copied as an alternative names those of the original.
func (f *Facade) artworksOfOwn(ctx context.Context, owner shared.Shopper, lineId ordering.OrderLineId, ids artworkIds) (artworkIds, error) {
	if len(ids) == 0 {
		return nil, nil
	}
	cart, err := f.deps.Carts.GetCart(ctx, owner)
	if err != nil {
		return nil, wrapError(err)
	}
	own := artworkIds{}
	for _, key := range byComponent(ids) {
		own[key] = ids[key]
		if !usedInCart(cart, ids[key], lineId) {
			continue
		}
		copyId, err := nextId[shared.ArtworkId](ctx, f, "art")
		if err != nil {
			return nil, err
		}
		if _, err := f.deps.Artwork.CopyDraft(ctx, ids[key], copyId); err != nil {
			return nil, wrapError(err)
		}
		own[key] = copyId
	}
	return own, nil
}

// usedInCart ignores the line except.
func usedInCart(cart *ordering.CartView, id shared.ArtworkId, except ordering.OrderLineId) bool {
	if cart == nil {
		return false
	}
	for i := range cart.Lines {
		if cart.Lines[i].LineId == except {
			continue
		}
		for _, used := range cart.Lines[i].ArtworkIds {
			if used == id {
				return true
			}
		}
	}
	return false
}

// findArtwork is nil for an unknown id.
func (f *Facade) findArtwork(ctx context.Context, id shared.ArtworkId) (*artwork.SubmissionView, error) {
	view, err := f.deps.Artwork.GetById(ctx, id)
	if _, unknown := errors.AsType[artwork.NotFound](err); unknown {
		return nil, nil
	}
	return view, wrapError(err)
}

// verifyOwnDrafts refuses artworks that are not drafts of the owner for the component they are attached to.
func (f *Facade) verifyOwnDrafts(ctx context.Context, owner shared.Shopper, ids artworkIds) error {
	for _, key := range byComponent(ids) {
		view, err := f.findArtwork(ctx, ids[key])
		if err != nil {
			return err
		}
		if view == nil || view.ComponentKey != key || view.Owner != artwork.DraftOf(owner) {
			return DraftArtworkNotOwned{ids[key]}
		}
	}
	return nil
}
