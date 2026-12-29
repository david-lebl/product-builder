// Package core implements the customers service over its repository port.
package core

import (
	"cmp"
	"context"
	"slices"
	"strings"

	"mpbuilder/modules/customers"
	"mpbuilder/shared"
	"mpbuilder/wire"
)

// Repository returns shared values, which must not be modified. A lookup returns nil when nothing matches.
type Repository interface {
	FindById(ctx context.Context, id shared.CustomerId) (*customers.View, error)
	FindByEmail(ctx context.Context, email shared.EmailAddress) (*customers.View, error)
	// FindByRegistrationNumber ignores whitespace. Several customers can share a company; the lowest id wins.
	FindByRegistrationNumber(ctx context.Context, regNo shared.NonEmptyString) (*customers.View, error)
	// FindByVatId ignores whitespace and case. The lowest id wins.
	FindByVatId(ctx context.Context, vatId shared.NonEmptyString) (*customers.View, error)
	// Search returns what [Search] returns.
	Search(ctx context.Context, filter customers.Filter) ([]*customers.View, error)
	Save(ctx context.Context, customer *customers.View) error
}

// Needle is the normalized free text of a filter, "" when there is none.
func Needle(f customers.Filter) string {
	if f.Query == nil {
		return ""
	}
	return strings.ToLower(wire.Trim(*f.Query))
}

// Search is the reference for [Repository.Search]: matching customers, newest first.
func Search(f customers.Filter, all []*customers.View) []*customers.View {
	needle := Needle(f)
	var found []*customers.View
	for _, c := range all {
		if matches(f, needle, c) {
			found = append(found, c)
		}
	}
	slices.SortFunc(found, func(a, b *customers.View) int {
		return cmp.Or(b.CreatedAt.Compare(a.CreatedAt), cmp.Compare(b.Id, a.Id))
	})
	return found
}

func matches(f customers.Filter, needle string, c *customers.View) bool {
	if f.Status != nil && *f.Status != c.Status ||
		f.Segment != nil && *f.Segment != c.Segment ||
		f.Tier != nil && *f.Tier != c.Tier {
		return false
	}
	if needle == "" {
		return true
	}
	texts := append([]string{string(c.Id)}, c.Tags...)
	for _, p := range append([]customers.ContactPerson{c.Contact}, c.AdditionalContacts...) {
		texts = append(texts, string(p.Email), p.FullName())
	}
	if co := c.Company; co != nil {
		texts = append(texts, string(co.LegalName), string(co.RegistrationNumber))
		if co.VatId != nil {
			texts = append(texts, string(*co.VatId))
		}
	}
	return slices.ContainsFunc(texts, func(s string) bool { return strings.Contains(strings.ToLower(s), needle) })
}
