package db

import (
	"context"
	"slices"

	"github.com/jackc/pgx/v5"

	"mpbuilder/modules/ordering"
	"mpbuilder/modules/ordering/internal/core"
	"mpbuilder/platform/db"
	"mpbuilder/shared"
)

type cartRow struct {
	OwnerKind         string
	OwnerRef          string
	PromoCodeId       *shared.DiscountCodeId
	PromoCode         *shared.NonEmptyString
	PromoDiscountNet  *shared.Money
	PromoFreeDelivery *bool
}

type cartLineRow struct {
	CartKey string
	lineRow
}

type loadedCartLine struct {
	cartLineRow
	ArtworkIds artworkIds
}

// cartKey is the generated column the line tables refer to.
func cartKey(owner shared.Shopper) string { return owner.CaseName() + ":" + shared.ShopperRef(owner) }

type carts struct{ db *db.Database }

func (r carts) Find(ctx context.Context, owner shared.Shopper) (*core.Cart, error) {
	return findCart(ctx, r.db, owner)
}

// Update locks the key instead of the row, which does not exist before the first line.
func (r carts) Update(ctx context.Context, owner shared.Shopper, change func(*core.Cart) (*core.Cart, error)) error {
	return r.db.Tx(ctx, func(tx pgx.Tx) error {
		if err := lockCarts(ctx, tx, owner); err != nil {
			return err
		}
		cart, err := findCart(ctx, tx, owner)
		if err != nil {
			return err
		}
		if cart, err = change(cart); err != nil {
			return err
		}
		if cart == nil {
			return deleteCart(ctx, tx, owner)
		}
		return saveCart(ctx, tx, cart)
	})
}

func (r carts) Move(ctx context.Context, from, to shared.Shopper, merge func(source, into *core.Cart) *core.Cart) error {
	return r.db.Tx(ctx, func(tx pgx.Tx) error {
		if err := lockCarts(ctx, tx, from, to); err != nil {
			return err
		}
		source, err := findCart(ctx, tx, from)
		if source == nil || err != nil {
			return err
		}
		into, err := findCart(ctx, tx, to)
		if err != nil {
			return err
		}
		if err := saveCart(ctx, tx, merge(source, into)); err != nil {
			return err
		}
		return deleteCart(ctx, tx, from)
	})
}

// lockCarts holds the carts until the transaction ends. The fixed order prevents deadlocks.
func lockCarts(ctx context.Context, tx pgx.Tx, owners ...shared.Shopper) error {
	var keys []string
	for _, o := range owners {
		keys = append(keys, cartKey(o))
	}
	slices.Sort(keys)
	for _, key := range keys {
		if _, err := tx.Exec(ctx, "SELECT pg_advisory_xact_lock(hashtextextended('ordering.carts:' || $1, 0))", key); err != nil {
			return err
		}
	}
	return nil
}

func findCart(ctx context.Context, q db.Querier, owner shared.Shopper) (*core.Cart, error) {
	key := cartKey(owner)
	row, err := db.Row[cartRow](ctx, q, "SELECT "+columns[cartRow]()+" FROM ordering.carts WHERE cart_key = $1", key)
	if row == nil || err != nil {
		return nil, err
	}
	lines, err := db.Rows[loadedCartLine](ctx, q, "SELECT "+columns[cartLineRow]()+", "+
		artworksColumn("ordering.cart_line_artworks", "cart_key")+
		" FROM ordering.cart_lines l WHERE cart_key = $1 ORDER BY position", key)
	if len(lines) == 0 || err != nil { // without lines the cart was deleted between the two queries
		return nil, err
	}
	cart := &core.Cart{
		Owner:        owner,
		Lines:        make([]ordering.CartLine, len(lines)),
		AppliedPromo: promo(row.PromoCodeId, row.PromoCode, row.PromoDiscountNet, row.PromoFreeDelivery),
	}
	for i, l := range lines {
		cart.Lines[i] = ordering.CartLine{
			LineId:         l.LineId,
			Product:        l.Product,
			RunQuantity:    l.RunQuantity,
			VersionCount:   l.VersionCount,
			Speed:          l.Speed,
			Price:          l.price(),
			ArtworkIds:     l.ArtworkIds,
			Copies:         l.Copies,
			WeightGrams:    l.WeightGrams,
			ProductionNote: l.ProductionNote,
		}
	}
	return cart, nil
}

// promo relies on the check constraint that the promo columns are set together.
func promo(id *shared.DiscountCodeId, code *shared.NonEmptyString, discount *shared.Money, freeDelivery *bool) *ordering.AppliedPromoSnapshot {
	if id == nil {
		return nil
	}
	return &ordering.AppliedPromoSnapshot{CodeId: *id, Code: *code, DiscountNet: *discount, FreeDelivery: *freeDelivery}
}

func deleteCart(ctx context.Context, tx pgx.Tx, owner shared.Shopper) error {
	_, err := tx.Exec(ctx, "DELETE FROM ordering.carts WHERE cart_key = $1", cartKey(owner))
	return err
}

// saveCart replaces all lines.
func saveCart(ctx context.Context, tx pgx.Tx, cart *core.Cart) error {
	row := cartRow{OwnerKind: cart.Owner.CaseName(), OwnerRef: shared.ShopperRef(cart.Owner)}
	if p := cart.AppliedPromo; p != nil {
		row.PromoCodeId, row.PromoCode, row.PromoDiscountNet, row.PromoFreeDelivery = &p.CodeId, &p.Code, &p.DiscountNet, &p.FreeDelivery
	}
	key := cartKey(cart.Owner)
	var b pgx.Batch
	b.Queue(upsert[cartRow]("ordering.carts", "owner_kind, owner_ref"), values(row)...)
	b.Queue("DELETE FROM ordering.cart_lines WHERE cart_key = $1", key)
	for i, l := range cart.Lines {
		line := cartLineRow{key, lineRow{
			LineId:         l.LineId,
			Position:       i,
			Product:        l.Product,
			RunQuantity:    l.RunQuantity,
			VersionCount:   l.VersionCount,
			Speed:          l.Speed,
			Copies:         l.Copies,
			WeightGrams:    l.WeightGrams,
			ProductionNote: l.ProductionNote,
		}}
		line.setPrice(l.Price)
		b.Queue(insert[cartLineRow]("ordering.cart_lines"), values(line)...)
		queueArtworks(&b, "ordering.cart_line_artworks", "cart_key", key, l.LineId, l.ArtworkIds)
	}
	return tx.SendBatch(ctx, &b).Close()
}
