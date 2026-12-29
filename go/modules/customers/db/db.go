// Package db stores the customers in PostgreSQL.
package db

import (
	"context"
	"embed"
	"fmt"
	"slices"
	"strings"

	"github.com/jackc/pgx/v5"

	"mpbuilder/modules/customers"
	"mpbuilder/modules/customers/internal/core"
	"mpbuilder/platform/db"
	"mpbuilder/shared"
)

//go:embed migrations/*.sql
var files embed.FS

var Migrations = db.Migrations("customers", files, "migrations")

// New is a customers service over d.
func New(d *db.Database, bus *shared.EventBus) customers.Service {
	return core.NewService(repository{d}, bus)
}

// SeedIfEmpty stores initial unless there is a customer already. It reports whether it did.
func SeedIfEmpty(ctx context.Context, d *db.Database, initial []*customers.View) (bool, error) {
	exists, err := db.Scalar[bool](ctx, d, "SELECT EXISTS (SELECT 1 FROM customers.customers)")
	if err != nil || *exists {
		return false, err
	}
	for _, c := range initial {
		if err := (repository{d}).Save(ctx, c); err != nil {
			return false, err
		}
	}
	return true, nil
}

type repository struct{ db *db.Database }

type customerRow struct {
	Id                   shared.CustomerId
	Segment              shared.CustomerSegment
	Status               customers.Status
	Tier                 shared.CustomerTier
	Email                shared.EmailAddress
	FirstName            shared.NonEmptyString
	LastName             shared.NonEmptyString
	Phone                *shared.NonEmptyString
	RoleTitle            *shared.NonEmptyString
	CompanyLegalName     *shared.NonEmptyString
	CompanyRegNo         *shared.NonEmptyString
	CompanyVatId         *shared.NonEmptyString
	CompanyContactPerson *shared.NonEmptyString
	BillingStreet        shared.NonEmptyString
	BillingCity          shared.NonEmptyString
	BillingPostalCode    shared.NonEmptyString
	BillingCountryCode   shared.NonEmptyString
	CreditDueDays        *int
	CreditLimit          *shared.Money
	CreditCurrency       *shared.Currency
	Tags                 []string
	DefaultShippingIndex *int
	CreatedAt            shared.Instant
	ShippingAddresses    []shared.Address
	AdditionalContacts   []customers.ContactPerson
	Notes                []customers.AccountNote
	AuditLog             []customers.AuditEntry
}

// The child tables are read as JSON in the wire format of their Go types: one statement, one snapshot.
const selectCustomers = `
	SELECT id, segment, status, tier, email, first_name, last_name, phone, role_title, company_legal_name,
	       company_reg_no, company_vat_id, company_contact_person, billing_street, billing_city, billing_postal_code,
	       billing_country_code, credit_due_days, credit_limit, credit_currency, tags, default_shipping_index, created_at,
	       (SELECT jsonb_agg(jsonb_build_object(
	                 'street', a.street, 'city', a.city, 'postalCode', a.postal_code, 'countryCode', a.country_code)
	               ORDER BY a.position)
	          FROM customers.shipping_addresses a WHERE a.customer_id = c.id) AS shipping_addresses,
	       (SELECT jsonb_agg(jsonb_build_object(
	                 'firstName', p.first_name, 'lastName', p.last_name, 'email', p.email, 'phone', p.phone,
	                 'roleTitle', p.role_title)
	               ORDER BY p.position)
	          FROM customers.additional_contacts p WHERE p.customer_id = c.id) AS additional_contacts,
	       (SELECT jsonb_agg(jsonb_build_object(
	                 'text', n.text, 'createdAt', n.created_at, 'authorId', n.author_id)
	               ORDER BY n.position)
	          FROM customers.account_notes n WHERE n.customer_id = c.id) AS notes,
	       (SELECT jsonb_agg(jsonb_build_object(
	                 'action', l.action, 'summary', l.summary, 'occurredAt', l.occurred_at,
	                 'actor', jsonb_build_object(l.actor_kind, CASE l.actor_kind
	                    WHEN 'CustomerSelf' THEN jsonb_build_object('customerId', l.actor_ref, 'name', l.actor_name)
	                    WHEN 'Employee' THEN jsonb_build_object('employeeId', l.actor_ref, 'name', l.actor_name)
	                    ELSE '{}' END))
	               ORDER BY l.seq)
	          FROM customers.audit_log l WHERE l.customer_id = c.id) AS audit_log
	FROM customers.customers c`

// toDomain relies on the check constraints: company and credit columns are set together.
func (r *customerRow) toDomain() *customers.View {
	c := &customers.View{
		Id:      r.Id,
		Segment: r.Segment,
		Status:  r.Status,
		Tier:    r.Tier,
		Contact: customers.ContactPerson{
			FirstName: r.FirstName, LastName: r.LastName, Email: r.Email, Phone: r.Phone, RoleTitle: r.RoleTitle,
		},
		BillingAddress: shared.Address{
			Street: r.BillingStreet, City: r.BillingCity, PostalCode: r.BillingPostalCode, CountryCode: r.BillingCountryCode,
		},
		ShippingAddresses:    r.ShippingAddresses,
		PaymentTerms:         customers.PaymentTerms{V: customers.PrepaidOnly{}},
		Tags:                 r.Tags,
		CreatedAt:            r.CreatedAt,
		Notes:                r.Notes,
		AdditionalContacts:   r.AdditionalContacts,
		DefaultShippingIndex: r.DefaultShippingIndex,
		AuditLog:             r.AuditLog,
	}
	if r.CompanyLegalName != nil {
		c.Company = &customers.CompanyProfile{
			LegalName:          *r.CompanyLegalName,
			RegistrationNumber: *r.CompanyRegNo,
			VatId:              r.CompanyVatId,
			ContactPerson:      *r.CompanyContactPerson,
		}
	}
	if r.CreditDueDays != nil {
		c.PaymentTerms.V = customers.NetInvoice{
			DueDays: *r.CreditDueDays, CreditLimit: shared.NewPrice(*r.CreditLimit, *r.CreditCurrency),
		}
	}
	return c
}

func (r repository) find(ctx context.Context, condition string, arg any) (*customers.View, error) {
	row, err := db.Row[customerRow](ctx, r.db, selectCustomers+" WHERE "+condition, arg)
	if row == nil || err != nil {
		return nil, err
	}
	return row.toDomain(), nil
}

func (r repository) FindById(ctx context.Context, id shared.CustomerId) (*customers.View, error) {
	return r.find(ctx, "id = $1", id)
}

func (r repository) FindByEmail(ctx context.Context, email shared.EmailAddress) (*customers.View, error) {
	return r.find(ctx, "email = $1", email)
}

func (r repository) FindByRegistrationNumber(ctx context.Context, regNo shared.NonEmptyString) (*customers.View, error) {
	return r.find(ctx, `regexp_replace(company_reg_no, '\s+', '', 'g') = $1 ORDER BY id COLLATE "C" LIMIT 1`,
		customers.StripSpace(string(regNo)))
}

func (r repository) FindByVatId(ctx context.Context, vatId shared.NonEmptyString) (*customers.View, error) {
	return r.find(ctx, `upper(regexp_replace(company_vat_id, '\s+', '', 'g')) = $1 ORDER BY id COLLATE "C" LIMIT 1`,
		customers.CompactCompanyId(string(vatId)))
}

const containsText = `(
	   strpos(lower(id), ?) > 0
	OR strpos(lower(email), ?) > 0
	OR strpos(lower(first_name || ' ' || last_name), ?) > 0
	OR strpos(lower(company_legal_name), ?) > 0
	OR strpos(lower(company_reg_no), ?) > 0
	OR strpos(lower(company_vat_id), ?) > 0
	OR EXISTS (SELECT 1 FROM unnest(tags) AS t(tag) WHERE strpos(lower(tag), ?) > 0)
	OR EXISTS (SELECT 1 FROM customers.additional_contacts p WHERE p.customer_id = c.id
	           AND (strpos(lower(p.email), ?) > 0 OR strpos(lower(p.first_name || ' ' || p.last_name), ?) > 0)))`

func (r repository) Search(ctx context.Context, f customers.Filter) ([]*customers.View, error) {
	var w db.Where
	if f.Status != nil {
		w.And("status = ?", *f.Status)
	}
	if f.Segment != nil {
		w.And("segment = ?", *f.Segment)
	}
	if f.Tier != nil {
		w.And("tier = ?", *f.Tier)
	}
	if needle := core.Needle(f); needle != "" {
		w.And(containsText, slices.Repeat([]any{needle}, strings.Count(containsText, "?"))...)
	}
	rows, err := db.Rows[customerRow](ctx, r.db, selectCustomers+w.Sql()+` ORDER BY created_at DESC, id COLLATE "C" DESC`, w.Args...)
	if err != nil {
		return nil, err
	}
	found := make([]*customers.View, len(rows))
	for i := range rows {
		found[i] = rows[i].toDomain()
	}
	return found, nil
}

const upsertCustomer = `
	INSERT INTO customers.customers
	  (id, segment, status, tier, email, first_name, last_name, phone, role_title, company_legal_name, company_reg_no,
	   company_vat_id, company_contact_person, billing_street, billing_city, billing_postal_code, billing_country_code,
	   payment_terms, credit_due_days, credit_limit, credit_currency, tags, default_shipping_index, created_at)
	VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13, $14, $15, $16, $17, $18, $19, $20, $21, $22, $23, $24)
	ON CONFLICT (id) DO UPDATE SET
	  segment = EXCLUDED.segment, status = EXCLUDED.status, tier = EXCLUDED.tier, email = EXCLUDED.email,
	  first_name = EXCLUDED.first_name, last_name = EXCLUDED.last_name, phone = EXCLUDED.phone,
	  role_title = EXCLUDED.role_title, company_legal_name = EXCLUDED.company_legal_name,
	  company_reg_no = EXCLUDED.company_reg_no, company_vat_id = EXCLUDED.company_vat_id,
	  company_contact_person = EXCLUDED.company_contact_person, billing_street = EXCLUDED.billing_street,
	  billing_city = EXCLUDED.billing_city, billing_postal_code = EXCLUDED.billing_postal_code,
	  billing_country_code = EXCLUDED.billing_country_code, payment_terms = EXCLUDED.payment_terms,
	  credit_due_days = EXCLUDED.credit_due_days, credit_limit = EXCLUDED.credit_limit,
	  credit_currency = EXCLUDED.credit_currency, tags = EXCLUDED.tags,
	  default_shipping_index = EXCLUDED.default_shipping_index, updated_at = now()`

func (r repository) Save(ctx context.Context, c *customers.View) error {
	var legalName, regNo, vatId, contactPerson *shared.NonEmptyString
	if co := c.Company; co != nil {
		legalName, regNo, vatId, contactPerson = &co.LegalName, &co.RegistrationNumber, co.VatId, &co.ContactPerson
	}
	var dueDays *int
	var limit *shared.Money
	var currency *shared.Currency
	if t, ok := c.PaymentTerms.V.(customers.NetInvoice); ok {
		dueDays, limit, currency = &t.DueDays, &t.CreditLimit.Amount, &t.CreditLimit.Currency
	}
	tags := append([]string{}, c.Tags...) // nil would be NULL
	slices.Sort(tags)
	return r.db.Tx(ctx, func(tx pgx.Tx) error {
		if _, err := tx.Exec(ctx, upsertCustomer,
			c.Id, c.Segment, c.Status, c.Tier, c.Contact.Email, c.Contact.FirstName, c.Contact.LastName, c.Contact.Phone,
			c.Contact.RoleTitle, legalName, regNo, vatId, contactPerson, c.BillingAddress.Street, c.BillingAddress.City,
			c.BillingAddress.PostalCode, c.BillingAddress.CountryCode, c.PaymentTerms.CaseName(), dueDays, limit, currency,
			tags, c.DefaultShippingIndex, c.CreatedAt); err != nil {
			return err
		}
		logged, err := db.Scalar[int](ctx, tx, "SELECT count(*) FROM customers.audit_log WHERE customer_id = $1", c.Id)
		if err != nil {
			return err
		}
		return tx.SendBatch(ctx, childRows(c, *logged)).Close()
	})
}

// childRows replaces the lists of c and appends to its audit log the entries after the first logged ones.
func childRows(c *customers.View, logged int) *pgx.Batch {
	b := &pgx.Batch{}
	for _, table := range []string{"shipping_addresses", "additional_contacts", "account_notes"} {
		b.Queue("DELETE FROM customers."+table+" WHERE customer_id = $1", c.Id)
	}
	for i, a := range c.ShippingAddresses {
		b.Queue(`INSERT INTO customers.shipping_addresses (customer_id, position, street, city, postal_code, country_code)
		         VALUES ($1, $2, $3, $4, $5, $6)`, c.Id, i, a.Street, a.City, a.PostalCode, a.CountryCode)
	}
	for i, p := range c.AdditionalContacts {
		b.Queue(`INSERT INTO customers.additional_contacts
		           (customer_id, position, first_name, last_name, email, phone, role_title)
		         VALUES ($1, $2, $3, $4, $5, $6, $7)`, c.Id, i, p.FirstName, p.LastName, p.Email, p.Phone, p.RoleTitle)
	}
	for i, n := range c.Notes {
		b.Queue(`INSERT INTO customers.account_notes (customer_id, position, text, author_id, created_at)
		         VALUES ($1, $2, $3, $4, $5)`, c.Id, i, n.Text, n.AuthorId, n.CreatedAt)
	}
	for seq := logged; seq < len(c.AuditLog); seq++ {
		e := c.AuditLog[seq]
		ref, name := actorColumns(e.Actor)
		b.Queue(`INSERT INTO customers.audit_log
		           (customer_id, seq, action, summary, actor_kind, actor_ref, actor_name, occurred_at)
		         VALUES ($1, $2, $3, $4, $5, $6, $7, $8)`,
			c.Id, seq, e.Action, e.Summary, e.Actor.CaseName(), ref, name, e.OccurredAt)
	}
	return b
}

func actorColumns(actor customers.Actor) (ref *string, name *shared.NonEmptyString) {
	switch a := actor.V.(type) {
	case customers.System:
		return nil, nil
	case customers.CustomerSelf:
		return shared.Ptr(string(a.CustomerId)), &a.Name
	case customers.Employee:
		return shared.Ptr(string(a.EmployeeId)), a.Name
	default:
		panic(fmt.Sprintf("unknown actor %T", a))
	}
}
