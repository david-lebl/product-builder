// Package core implements the ordering services over their repository ports.
package core

import (
	"context"

	"mpbuilder/modules/ordering"
	"mpbuilder/shared"
)

// Repositories hand out shared values, which must not be modified. A lookup returns nil when nothing matches.
type Repositories struct {
	Carts    CartRepository
	Orders   OrderRepository
	Delivery DeliveryCatalogRepository
}

// CartRepository changes carts atomically. The functions passed to it must be pure: they run while the cart is locked.
type CartRepository interface {
	Find(ctx context.Context, owner shared.Shopper) (*Cart, error)
	// Update replaces the owner's cart by the result of change. Nil stands for no cart in both directions. If change
	// fails, the cart stays as it is and Update returns that error.
	Update(ctx context.Context, owner shared.Shopper, change func(*Cart) (*Cart, error)) error
	// Move deletes the source's cart after replacing the target's by the result of merge. Without a source cart it does
	// nothing; into is nil when the target has no cart.
	Move(ctx context.Context, from, to shared.Shopper, merge func(source, into *Cart) *Cart) error
}

type OrderRepository interface {
	FindById(ctx context.Context, id shared.OrderId) (*Order, error)
	FindByAccessKey(ctx context.Context, key ordering.OrderAccessKey) (*Order, error)
	// Search has the semantics of [Search].
	Search(ctx context.Context, filter ordering.OrderFilter) ([]*Order, error)
	// Save inserts or replaces the order. The stored status history only grows: known entries are not rewritten.
	Save(ctx context.Context, order *Order) error
	// Update atomically replaces the order by the result of change, a pure function, and returns it: nil when there is no
	// such order.
	Update(ctx context.Context, id shared.OrderId, change func(*Order) (*Order, error)) (*Order, error)
}

type DeliveryCatalogRepository interface {
	PickupLocations(ctx context.Context) ([]ordering.ShopPickupLocation, error)
	SavePickupLocation(ctx context.Context, location ordering.ShopPickupLocation) error
	DeletePickupLocation(ctx context.Context, id ordering.DeliveryOptionId) error
	CourierOptions(ctx context.Context, currency shared.Currency) ([]ordering.CourierServiceOption, error)
	AllCourierOptions(ctx context.Context) ([]ordering.CourierServiceOption, error)
	SaveCourierOption(ctx context.Context, option ordering.CourierServiceOption) error
	DeleteCourierOption(ctx context.Context, id ordering.DeliveryOptionId, currency shared.Currency) error
	BankAccount(ctx context.Context, currency shared.Currency) (*ordering.BankAccountConfig, error)
	AllBankAccounts(ctx context.Context) (map[shared.Currency]ordering.BankAccountConfig, error)
	SaveBankAccount(ctx context.Context, currency shared.Currency, account ordering.BankAccountConfig) error
}

func NewServices(r Repositories, bus *shared.EventBus) ordering.Services {
	return ordering.Services{
		Carts:           &cartService{r.Carts},
		CheckoutOptions: &checkoutOptionsService{r.Delivery},
		Orders:          &orderService{r.Orders, bus},
	}
}
