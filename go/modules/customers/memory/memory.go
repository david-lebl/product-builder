// Package memory keeps the customers in process memory (demo and showcase servers, tests).
package memory

import (
	"context"
	"maps"
	"slices"
	"sync"

	"mpbuilder/modules/customers"
	"mpbuilder/modules/customers/internal/core"
	"mpbuilder/shared"
)

// New is a customers service starting with initial.
func New(bus *shared.EventBus, initial []*customers.View) customers.Service {
	return core.NewService(Repository(initial), bus)
}

func Repository(initial []*customers.View) core.Repository {
	r := &repository{byId: map[shared.CustomerId]*customers.View{}}
	for _, c := range initial {
		r.byId[c.Id] = c
	}
	return r
}

type repository struct {
	mu   sync.RWMutex
	byId map[shared.CustomerId]*customers.View
}

func (r *repository) FindById(_ context.Context, id shared.CustomerId) (*customers.View, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	return r.byId[id], nil
}

func (r *repository) all() []*customers.View {
	r.mu.RLock()
	defer r.mu.RUnlock()
	return slices.Collect(maps.Values(r.byId))
}

// find is the matching customer with the lowest id.
func (r *repository) find(match func(*customers.View) bool) (*customers.View, error) {
	var found *customers.View
	for _, c := range r.all() {
		if (found == nil || c.Id < found.Id) && match(c) {
			found = c
		}
	}
	return found, nil
}

func (r *repository) FindByEmail(_ context.Context, email shared.EmailAddress) (*customers.View, error) {
	return r.find(func(c *customers.View) bool { return c.Contact.Email == email })
}

func (r *repository) FindByRegistrationNumber(_ context.Context, regNo shared.NonEmptyString) (*customers.View, error) {
	wanted := customers.StripSpace(string(regNo))
	return r.find(func(c *customers.View) bool {
		return c.Company != nil && customers.StripSpace(string(c.Company.RegistrationNumber)) == wanted
	})
}

func (r *repository) FindByVatId(_ context.Context, vatId shared.NonEmptyString) (*customers.View, error) {
	wanted := customers.CompactCompanyId(string(vatId))
	return r.find(func(c *customers.View) bool {
		return c.Company != nil && c.Company.VatId != nil && customers.CompactCompanyId(string(*c.Company.VatId)) == wanted
	})
}

func (r *repository) Search(_ context.Context, filter customers.Filter) ([]*customers.View, error) {
	return core.Search(filter, r.all()), nil
}

func (r *repository) Save(_ context.Context, c *customers.View) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.byId[c.Id] = c
	return nil
}
