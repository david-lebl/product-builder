package core

import (
	"fmt"
	"slices"
	"strings"

	"mpbuilder/modules/customers"
	"mpbuilder/shared"
)

// The functions below are the rules of the customer account. Each returns a changed copy.

func newCustomer(cmd customers.RegisterCmd, now shared.Instant) (*customers.View, error) {
	if err := checkSegment(cmd.Segment, cmd.Company, cmd.AdditionalContacts); err != nil {
		return nil, err
	}
	company, err := normalizeCompany(cmd.Company, cmd.BillingAddress)
	if err != nil {
		return nil, err
	}
	status := customers.PendingApproval
	if cmd.Segment == shared.SegmentIndividual {
		status = customers.Active
	}
	c := &customers.View{
		Id:                   cmd.Id,
		Segment:              cmd.Segment,
		Status:               status,
		Tier:                 shared.TierStandard,
		Company:              company,
		Contact:              cmd.Contact,
		BillingAddress:       cmd.BillingAddress,
		ShippingAddresses:    cmd.ShippingAddresses,
		PaymentTerms:         customers.PaymentTerms{V: customers.PrepaidOnly{}},
		CreatedAt:            now,
		AdditionalContacts:   cmd.AdditionalContacts,
		DefaultShippingIndex: defaultIndex(cmd.ShippingAddresses, cmd.DefaultShippingIndex),
	}
	audit(c, "Registered", fmt.Sprintf("Account registered (%s, initial status %s)", cmd.Segment, status),
		customers.SystemActor, now)
	return c, nil
}

func checkSegment(segment shared.CustomerSegment, company *customers.CompanyProfile, contacts []customers.ContactPerson) error {
	if segment.IsB2B() && company == nil {
		return customers.CompanyProfileRequired{Segment: segment}
	}
	if !segment.IsB2B() && len(contacts) > 0 {
		return customers.MultipleContactsNotAllowed{Segment: segment}
	}
	return nil
}

func normalizeCompany(company *customers.CompanyProfile, billing shared.Address) (*customers.CompanyProfile, error) {
	if company == nil {
		return nil, nil
	}
	normalized, err := customers.NormalizeCompany(*company, string(billing.CountryCode))
	return &normalized, err
}

// defaultIndex is wanted if it points into addresses, else the first address.
func defaultIndex(addresses []shared.Address, wanted *int) *int {
	switch {
	case len(addresses) == 0:
		return nil
	case wanted != nil && *wanted >= 0 && *wanted < len(addresses):
		return wanted
	default:
		return shared.Ptr(0)
	}
}

// audit appends to the log of c, which must be a copy; Clip keeps the original's backing array untouched.
func audit(c *customers.View, action, summary string, actor customers.Actor, at shared.Instant) {
	if actor.V == nil {
		actor = customers.SystemActor
	}
	c.AuditLog = append(slices.Clip(c.AuditLog),
		customers.AuditEntry{Action: action, Summary: summary, Actor: actor, OccurredAt: at})
}

func note(c *customers.View, text shared.NonEmptyString, by *customers.Employee, at shared.Instant) {
	n := customers.AccountNote{Text: text, CreatedAt: at}
	if by != nil {
		n.AuthorId = &by.EmployeeId
	}
	c.Notes = append(slices.Clip(c.Notes), n)
}

func actorOf(by *customers.Employee) customers.Actor {
	if by == nil {
		return customers.SystemActor
	}
	return customers.Actor{V: *by}
}

func approve(c customers.View, actor customers.Actor, at shared.Instant) (*customers.View, error) {
	if c.Status != customers.PendingApproval && c.Status != customers.Suspended {
		return nil, customers.InvalidStatusTransition{Id: c.Id, From: c.Status, To: customers.Active}
	}
	audit(&c, "Approved", fmt.Sprintf("Status changed from %s to Active", c.Status), actor, at)
	c.Status = customers.Active
	return &c, nil
}

func suspend(c customers.View, reason shared.NonEmptyString, by *customers.Employee, at shared.Instant) (*customers.View, error) {
	if c.Status != customers.Active {
		return nil, customers.InvalidStatusTransition{Id: c.Id, From: c.Status, To: customers.Suspended}
	}
	c.Status = customers.Suspended
	c.PaymentTerms = customers.PaymentTerms{V: customers.PrepaidOnly{}}
	note(&c, reason, by, at)
	audit(&c, "Suspended", "Account suspended: "+string(reason), actorOf(by), at)
	return &c, nil
}

func deactivate(c customers.View, reason shared.NonEmptyString, by *customers.Employee, at shared.Instant) (*customers.View, error) {
	if c.Status == customers.Deactivated {
		return nil, customers.InvalidStatusTransition{Id: c.Id, From: c.Status, To: customers.Deactivated}
	}
	c.Status = customers.Deactivated
	c.PaymentTerms = customers.PaymentTerms{V: customers.PrepaidOnly{}}
	note(&c, reason, by, at)
	audit(&c, "Deactivated", "Account deactivated: "+string(reason), actorOf(by), at)
	return &c, nil
}

func addNote(c customers.View, text shared.NonEmptyString, by *customers.Employee, at shared.Instant) *customers.View {
	note(&c, text, by, at)
	audit(&c, "NoteAdded", "Internal note added", actorOf(by), at)
	return &c
}

func updateProfile(c customers.View, cmd customers.UpdateProfileCmd, at shared.Instant) (*customers.View, error) {
	if err := checkSegment(c.Segment, cmd.Company, cmd.AdditionalContacts); err != nil {
		return nil, err
	}
	company, err := normalizeCompany(cmd.Company, cmd.BillingAddress)
	if err != nil {
		return nil, err
	}
	contacts, shipping, wanted := cmd.AdditionalContacts, cmd.ShippingAddresses, cmd.DefaultShippingIndex
	if contacts == nil {
		contacts = c.AdditionalContacts
	}
	if shipping == nil {
		shipping = c.ShippingAddresses
	}
	if wanted == nil {
		wanted = c.DefaultShippingIndex
	}
	index, tags := defaultIndex(shipping, wanted), distinct(cmd.Tags)

	var changes []string
	changed := func(differs bool, what string) {
		if differs {
			changes = append(changes, what)
		}
	}
	changed((company == nil) != (c.Company == nil) || company != nil && !company.Equal(*c.Company), "company details")
	changed(!cmd.Contact.Equal(c.Contact), "primary contact")
	changed(!slices.EqualFunc(contacts, c.AdditionalContacts, customers.ContactPerson.Equal),
		fmt.Sprintf("additional contacts (%d)", len(contacts)))
	changed(cmd.BillingAddress != c.BillingAddress, "billing address")
	changed(!slices.Equal(shipping, c.ShippingAddresses) || !sameIndex(index, c.DefaultShippingIndex),
		fmt.Sprintf("delivery addresses (%d)", len(shipping)))
	changed(!sameSet(tags, c.Tags), "tags")
	summary := "Profile saved (no field changes)"
	if len(changes) > 0 {
		summary = "Updated " + strings.Join(changes, ", ")
	}

	c.Company = company
	c.Contact = cmd.Contact
	c.BillingAddress = cmd.BillingAddress
	c.ShippingAddresses = shipping
	c.DefaultShippingIndex = index
	c.AdditionalContacts = contacts
	c.Tags = tags
	audit(&c, "ProfileUpdated", summary, cmd.Actor, at)
	return &c, nil
}

func sameIndex(a, b *int) bool {
	if a == nil || b == nil {
		return a == b
	}
	return *a == *b
}

func distinct(set []string) []string {
	var out []string
	for _, s := range set {
		if !slices.Contains(out, s) {
			out = append(out, s)
		}
	}
	return out
}

// sameSet compares lists without duplicates regardless of order.
func sameSet(a, b []string) bool {
	return len(a) == len(b) && !slices.ContainsFunc(a, func(s string) bool { return !slices.Contains(b, s) })
}

func updateAddresses(c customers.View, cmd customers.UpdateAddressesCmd, at shared.Instant) *customers.View {
	c.BillingAddress = cmd.BillingAddress
	c.ShippingAddresses = cmd.ShippingAddresses
	c.DefaultShippingIndex = defaultIndex(cmd.ShippingAddresses, cmd.DefaultShippingIndex)
	audit(&c, "AddressesUpdated", fmt.Sprintf("Billing: %s, %s; %d delivery address(es)",
		cmd.BillingAddress.Street, cmd.BillingAddress.City, len(cmd.ShippingAddresses)), cmd.Actor, at)
	return &c
}

func changeTier(c customers.View, tier shared.CustomerTier, actor customers.Actor, at shared.Instant) *customers.View {
	if tier != c.Tier {
		audit(&c, "TierChanged", fmt.Sprintf("Tier changed from %s to %s", c.Tier, tier), actor, at)
		c.Tier = tier
	}
	return &c
}

func grantPaymentTerms(c customers.View, terms customers.PaymentTerms, actor customers.Actor, at shared.Instant) (*customers.View, error) {
	summary := "Payment terms set to PrepaidOnly"
	switch t := terms.V.(type) {
	case customers.PrepaidOnly:
	case customers.NetInvoice:
		limit := t.CreditLimit
		switch {
		case c.Status != customers.Active:
			return nil, customers.NetInvoiceNotEligible{
				Id: c.Id, Reason: fmt.Sprintf("Customer status is %s (must be Active)", c.Status)}
		case !c.Segment.IsB2B():
			return nil, customers.NetInvoiceNotEligible{
				Id: c.Id, Reason: "Individual customers cannot use NetInvoice terms"}
		case t.DueDays <= 0 || t.DueDays > 90:
			return nil, customers.InvalidCreditTerms{
				Detail: fmt.Sprintf("dueDays must be between 1 and 90, got %d", t.DueDays)}
		case !limit.Amount.IsPositive():
			return nil, customers.InvalidCreditTerms{
				Detail: fmt.Sprintf("creditLimit must be positive, got %s", limit.Amount)}
		}
		summary = fmt.Sprintf("Granted Net-%d invoice terms (limit %s %s)", t.DueDays, limit.Amount, limit.Currency)
	default:
		panic(fmt.Sprintf("unknown payment terms %T", t))
	}
	c.PaymentTerms = terms
	audit(&c, "PaymentTermsChanged", summary, actor, at)
	return &c, nil
}
