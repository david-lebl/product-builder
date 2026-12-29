// Package memory keeps the ordering data in process memory (demo and showcase servers, tests).
package memory

import (
	"context"
	"maps"
	"slices"
	"sync"

	"mpbuilder/modules/ordering"
	"mpbuilder/modules/ordering/internal/core"
	"mpbuilder/shared"
)

// New are ordering services starting with data.
func New(bus *shared.EventBus, data ordering.InitialData) ordering.Services {
	return core.NewServices(Repositories(data), bus)
}

func Repositories(data ordering.InitialData) core.Repositories {
	orders := &orders{byId: map[shared.OrderId]*core.Order{}}
	for _, o := range data.Orders {
		orders.byId[o.Id] = shared.Ptr(core.Order(o))
	}
	delivery := &deliveryCatalog{
		locations: slices.Clone(data.PickupLocations),
		couriers:  map[shared.Currency][]ordering.CourierServiceOption{},
		accounts:  map[shared.Currency]ordering.BankAccountConfig{},
	}
	maps.Copy(delivery.couriers, data.CourierOptions)
	maps.Copy(delivery.accounts, data.BankAccounts)
	return core.Repositories{
		Carts:    &carts{byOwner: map[shared.Shopper]*core.Cart{}},
		Orders:   orders,
		Delivery: delivery,
	}
}

type carts struct {
	mu      sync.RWMutex
	byOwner map[shared.Shopper]*core.Cart
}

func (r *carts) Find(_ context.Context, owner shared.Shopper) (*core.Cart, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	return r.byOwner[owner], nil
}

func (r *carts) Update(_ context.Context, owner shared.Shopper, change func(*core.Cart) (*core.Cart, error)) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	updated, err := change(r.byOwner[owner])
	if err != nil {
		return err
	}
	if updated == nil {
		delete(r.byOwner, owner)
	} else {
		r.byOwner[owner] = updated
	}
	return nil
}

func (r *carts) Move(_ context.Context, from, to shared.Shopper, merge func(source, into *core.Cart) *core.Cart) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	if source := r.byOwner[from]; source != nil {
		r.byOwner[to] = merge(source, r.byOwner[to])
		delete(r.byOwner, from)
	}
	return nil
}

type orders struct {
	mu   sync.RWMutex
	byId map[shared.OrderId]*core.Order
}

func (r *orders) FindById(_ context.Context, id shared.OrderId) (*core.Order, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	return r.byId[id], nil
}

func (r *orders) FindByAccessKey(_ context.Context, key ordering.OrderAccessKey) (*core.Order, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	for _, o := range r.byId {
		if o.AccessKey != nil && *o.AccessKey == key {
			return o, nil
		}
	}
	return nil, nil
}

func (r *orders) Search(_ context.Context, filter ordering.OrderFilter) ([]*core.Order, error) {
	r.mu.RLock()
	all := slices.Collect(maps.Values(r.byId))
	r.mu.RUnlock()
	return core.Search(filter, all), nil
}

func (r *orders) Save(_ context.Context, order *core.Order) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.byId[order.Id] = order
	return nil
}

func (r *orders) Update(_ context.Context, id shared.OrderId, change func(*core.Order) (*core.Order, error)) (*core.Order, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	order := r.byId[id]
	if order == nil {
		return nil, nil
	}
	updated, err := change(order)
	if err != nil {
		return nil, err
	}
	r.byId[id] = updated
	return updated, nil
}

// deliveryCatalog replaces its slices on every write, so readers keep the slice they got.
type deliveryCatalog struct {
	mu        sync.RWMutex
	locations []ordering.ShopPickupLocation
	couriers  map[shared.Currency][]ordering.CourierServiceOption
	accounts  map[shared.Currency]ordering.BankAccountConfig
}

func (r *deliveryCatalog) PickupLocations(context.Context) ([]ordering.ShopPickupLocation, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	return r.locations, nil
}

// SavePickupLocation moves a changed location to the end of the list.
func (r *deliveryCatalog) SavePickupLocation(_ context.Context, location ordering.ShopPickupLocation) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.locations = append(withoutLocation(r.locations, location.Id), location)
	return nil
}

func (r *deliveryCatalog) DeletePickupLocation(_ context.Context, id ordering.DeliveryOptionId) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.locations = withoutLocation(r.locations, id)
	return nil
}

func withoutLocation(all []ordering.ShopPickupLocation, id ordering.DeliveryOptionId) []ordering.ShopPickupLocation {
	return slices.DeleteFunc(slices.Clone(all), func(l ordering.ShopPickupLocation) bool { return l.Id == id })
}

func (r *deliveryCatalog) CourierOptions(_ context.Context, currency shared.Currency) ([]ordering.CourierServiceOption, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	return r.couriers[currency], nil
}

func (r *deliveryCatalog) AllCourierOptions(context.Context) ([]ordering.CourierServiceOption, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	var all []ordering.CourierServiceOption
	for _, currency := range shared.Currencies {
		all = append(all, r.couriers[currency]...)
	}
	return all, nil
}

// SaveCourierOption moves a changed option to the end of its currency's list.
func (r *deliveryCatalog) SaveCourierOption(_ context.Context, option ordering.CourierServiceOption) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.couriers[option.Currency] = append(withoutCourier(r.couriers[option.Currency], option.Id), option)
	return nil
}

func (r *deliveryCatalog) DeleteCourierOption(_ context.Context, id ordering.DeliveryOptionId, currency shared.Currency) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.couriers[currency] = withoutCourier(r.couriers[currency], id)
	return nil
}

func withoutCourier(all []ordering.CourierServiceOption, id ordering.DeliveryOptionId) []ordering.CourierServiceOption {
	return slices.DeleteFunc(slices.Clone(all), func(o ordering.CourierServiceOption) bool { return o.Id == id })
}

func (r *deliveryCatalog) BankAccount(_ context.Context, currency shared.Currency) (*ordering.BankAccountConfig, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	if account, ok := r.accounts[currency]; ok {
		return &account, nil
	}
	return nil, nil
}

func (r *deliveryCatalog) AllBankAccounts(context.Context) (map[shared.Currency]ordering.BankAccountConfig, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	return maps.Clone(r.accounts), nil
}

func (r *deliveryCatalog) SaveBankAccount(_ context.Context, currency shared.Currency, account ordering.BankAccountConfig) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.accounts[currency] = account
	return nil
}
