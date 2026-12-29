package core

import (
	"cmp"
	"slices"
	"strings"

	"mpbuilder/modules/ordering"
	"mpbuilder/wire"
)

// Needle is the normalized search text of a filter, "" when there is none.
func Needle(f ordering.OrderFilter) string {
	if f.Query == nil {
		return ""
	}
	return strings.ToLower(wire.Trim(*f.Query))
}

// Search defines what a filter means: the matching orders, newest first. The PostgreSQL adapter expresses the same in SQL.
func Search(f ordering.OrderFilter, orders []*Order) []*Order {
	var found []*Order
	for _, o := range orders {
		if matches(f, o) {
			found = append(found, o)
		}
	}
	slices.SortFunc(found, func(a, b *Order) int {
		return cmp.Or(b.PlacedAt.Compare(a.PlacedAt), cmp.Compare(b.Id, a.Id))
	})
	return found
}

func matches(f ordering.OrderFilter, o *Order) bool {
	c := &o.Customer
	switch {
	case len(f.Statuses) > 0 && !slices.Contains(f.Statuses, o.kind()):
		return false
	case f.PaymentStatus != nil && *f.PaymentStatus != o.Payment.Status:
		return false
	case f.CustomerId != nil && (c.CustomerId == nil || *f.CustomerId != *c.CustomerId):
		return false
	}
	needle := Needle(f)
	contains := func(s string) bool { return strings.Contains(strings.ToLower(s), needle) }
	return contains(string(o.OrderNumber)) || contains(string(c.FullName)) || contains(string(c.Email)) ||
		c.CompanyName != nil && contains(string(*c.CompanyName)) ||
		c.CompanyRegNo != nil && contains(string(*c.CompanyRegNo))
}
