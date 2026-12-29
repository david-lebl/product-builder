// Package wiring assembles the bounded contexts into one application, over process memory or PostgreSQL.
package wiring

import (
	"context"
	"fmt"

	"mpbuilder/demodata"
	"mpbuilder/modules/artwork"
	artworkdb "mpbuilder/modules/artwork/db"
	artworkmemory "mpbuilder/modules/artwork/memory"
	"mpbuilder/modules/catalog"
	catalogdb "mpbuilder/modules/catalog/db"
	catalogmemory "mpbuilder/modules/catalog/memory"
	"mpbuilder/modules/customers"
	customersdb "mpbuilder/modules/customers/db"
	customersmemory "mpbuilder/modules/customers/memory"
	"mpbuilder/modules/design"
	designdb "mpbuilder/modules/design/db"
	designmemory "mpbuilder/modules/design/memory"
	"mpbuilder/modules/design/stubpdf"
	"mpbuilder/modules/identity"
	identitydb "mpbuilder/modules/identity/db"
	identitymemory "mpbuilder/modules/identity/memory"
	"mpbuilder/modules/manufacturing"
	manufacturingmemory "mpbuilder/modules/manufacturing/memory"
	"mpbuilder/modules/notifications"
	notificationsdb "mpbuilder/modules/notifications/db"
	"mpbuilder/modules/notifications/events"
	notificationsmemory "mpbuilder/modules/notifications/memory"
	"mpbuilder/modules/notifications/templates"
	"mpbuilder/modules/ordering"
	orderingdb "mpbuilder/modules/ordering/db"
	orderingmemory "mpbuilder/modules/ordering/memory"
	"mpbuilder/modules/pricing"
	pricingdb "mpbuilder/modules/pricing/db"
	pricingmemory "mpbuilder/modules/pricing/memory"
	"mpbuilder/platform/db"
	"mpbuilder/seed"
	"mpbuilder/shared"
)

// Contexts are the services of one application. They share one event bus.
type Contexts struct {
	Bus           *shared.EventBus
	Ids           shared.IdSequence
	Blobs         shared.BlobStorage
	Catalog       catalog.Service
	Pricing       pricing.Service
	Customers     customers.Service
	Registry      customers.CompanyRegistry
	Identity      identity.Service
	Artwork       artwork.Service
	Ordering      ordering.Services
	Manufacturing manufacturing.Service
	Design        design.Services
	Notifications notifications.Service
	Otp           *identitymemory.OtpInbox // nil outside demo runtimes

	database *db.Database // nil in memory
}

// Options are the choices of a runtime. The zero value is the offline showcase: a persistent runtime needs at least
// Blobs, and Registry unless the demo companies will do.
type Options struct {
	ArtworkPolicy *artwork.StoragePolicy    // nil means artwork.DefaultStoragePolicy
	Blobs         shared.BlobStorage        // nil keeps files in memory
	Registry      customers.CompanyRegistry // nil knows only the demo companies
	Mail          notifications.Sender      // of customer e-mails; nil logs them
	Branding      templates.Branding        // an empty ShopName means templates.DefaultShopName
	PdfRenderer   design.PdfRenderer        // of manufacturing PDFs; nil means stubpdf
	BusyPeriods   []pricing.BusyPeriodMultiplier

	// The rest applies to Memory only.

	UnitPricelist  bool // prices CZK per finished unit instead of per press sheet
	NoSampleOrders bool // leaves out the demo orders and their artwork
}

func (o Options) withDefaults() Options {
	if o.ArtworkPolicy == nil {
		o.ArtworkPolicy = shared.Ptr(artwork.DefaultStoragePolicy())
	}
	if o.Blobs == nil {
		o.Blobs = shared.NewMemoryBlobs()
	}
	if o.Registry == nil {
		o.Registry = demodata.CompanyRegistry()
	}
	if o.Mail == nil {
		o.Mail = notifications.LoggingSender{}
	}
	if o.Branding.ShopName == "" {
		o.Branding.ShopName = templates.DefaultShopName
	}
	if o.PdfRenderer == nil {
		o.PdfRenderer = stubpdf.Renderer{}
	}
	return o
}

// adapters builds each context over one kind of storage, seeded as that kind needs it.
type adapters struct {
	ids           shared.IdSequence
	catalog       func() catalog.Service
	pricing       func(*shared.EventBus, pricing.Capacity) pricing.Service
	customers     func(*shared.EventBus) customers.Service
	identity      func(*shared.EventBus, identity.AccountLookup, identity.OtpDelivery) identity.Service
	artwork       func(*shared.EventBus) artwork.Service
	ordering      func(*shared.EventBus) ordering.Services
	manufacturing manufacturingmemory.Resources // has no other storage yet
	design        func(*shared.EventBus) design.Services
	notifications func(notifications.Renderer) notifications.Service
	dispatch      events.DispatchMode
}

// assemble connects the contexts with each other. o has its defaults filled in.
func assemble(a adapters, o Options) (*Contexts, error) {
	bus, renderer := shared.NewEventBus(), templates.New(o.Branding)
	c := &Contexts{
		Bus:           bus,
		Ids:           a.ids,
		Blobs:         o.Blobs,
		Registry:      o.Registry,
		Catalog:       a.catalog(),
		Customers:     a.customers(bus),
		Artwork:       a.artwork(bus),
		Ordering:      a.ordering(bus),
		Manufacturing: manufacturingmemory.New(bus, a.manufacturing),
		Design:        a.design(bus),
		Notifications: a.notifications(renderer),
	}
	c.Pricing = a.pricing(bus, shopFloorCapacity(c.Manufacturing, o.BusyPeriods))
	c.Identity = a.identity(bus, customerAccounts(c.Customers), otpByMail(renderer, o.Mail))
	return c, events.Register(bus, c.Notifications, c.Ordering, a.dispatch)
}

// Memory is the showcase: everything in process memory, filled with the catalog, the pricing and all demo data.
// Notifications are sent at once, and tokens, codes and ids are predictable.
func Memory(ctx context.Context, o Options) (*Contexts, error) {
	o = o.withDefaults()
	orders, submissions := demodata.Delivery(), []*artwork.Submission(nil)
	if !o.NoSampleOrders {
		orders, submissions = demodata.Ordering(), demodata.ArtworkSubmissions()
		if err := demodata.StoreArtworkFiles(ctx, o.Blobs); err != nil {
			return nil, err
		}
	}
	inbox := &identitymemory.OtpInbox{}
	c, err := assemble(adapters{
		ids:     shared.NewMemoryIds(0),
		catalog: func() catalog.Service { return catalogmemory.New(seed.Catalog(), seed.Ruleset()) },
		pricing: func(bus *shared.EventBus, capacity pricing.Capacity) pricing.Service {
			return pricingmemory.New(bus, capacity, seed.Pricing(o.UnitPricelist))
		},
		customers: func(bus *shared.EventBus) customers.Service { return customersmemory.New(bus, demodata.Customers()) },
		identity: func(bus *shared.EventBus, lookup identity.AccountLookup, deliver identity.OtpDelivery) identity.Service {
			return identitymemory.New(bus, lookup, inbox.Recording(deliver), identity.DefaultConfig())
		},
		artwork: func(bus *shared.EventBus) artwork.Service {
			return artworkmemory.New(bus, o.Blobs, *o.ArtworkPolicy, submissions)
		},
		ordering: func(bus *shared.EventBus) ordering.Services { return orderingmemory.New(bus, orders) },
		manufacturing: manufacturingmemory.Resources{
			Employees: demodata.Employees(), Machines: demodata.Machines(), Policies: seed.SpeedPolicies(),
		},
		design: func(bus *shared.EventBus) design.Services { return designmemory.New(o.Blobs, o.PdfRenderer, bus) },
		notifications: func(renderer notifications.Renderer) notifications.Service {
			return notificationsmemory.New(renderer, o.Mail)
		},
		dispatch: events.Inline,
	}, o)
	if err != nil {
		return nil, err
	}
	c.Otp = inbox
	if _, err := demodata.RegisterCredentials(ctx, c.Identity); err != nil {
		return nil, fmt.Errorf("demo logins: %w", err)
	}
	return c, nil
}

// Migrations are the schemas [Postgres] needs. Manufacturing has none yet: its jobs are lost on a restart.
var Migrations = []db.MigrationSet{
	identitydb.Migrations,
	customersdb.Migrations,
	catalogdb.Migrations,
	pricingdb.Migrations,
	orderingdb.Migrations,
	artworkdb.Migrations,
	designdb.Migrations,
	notificationsdb.Migrations,
}

// Postgres runs on d, which must have [Migrations] applied. It stores nothing itself; see [SeedPostgres]. Notifications
// and production PDFs wait for [Contexts.RunBackground].
func Postgres(_ context.Context, d *db.Database, o Options) (*Contexts, error) {
	o = o.withDefaults()
	c, err := assemble(adapters{
		ids:     db.NewIds(d),
		catalog: func() catalog.Service { return catalogdb.New(d) },
		pricing: func(bus *shared.EventBus, capacity pricing.Capacity) pricing.Service {
			return pricingdb.New(d, bus, capacity)
		},
		customers: func(bus *shared.EventBus) customers.Service { return customersdb.New(d, bus) },
		identity: func(bus *shared.EventBus, lookup identity.AccountLookup, deliver identity.OtpDelivery) identity.Service {
			return identitydb.New(d, bus, lookup, deliver, identity.DefaultConfig())
		},
		artwork: func(bus *shared.EventBus) artwork.Service {
			return artworkdb.New(d, bus, o.Blobs, *o.ArtworkPolicy, nil)
		},
		ordering:      func(bus *shared.EventBus) ordering.Services { return orderingdb.New(d, bus) },
		manufacturing: manufacturingmemory.Resources{Policies: seed.SpeedPolicies()},
		design:        func(bus *shared.EventBus) design.Services { return designdb.New(d, o.Blobs, o.PdfRenderer, bus) },
		notifications: func(renderer notifications.Renderer) notifications.Service {
			return notificationsdb.New(d, renderer, o.Mail)
		},
		dispatch: events.Background,
	}, o)
	if err != nil {
		return nil, err
	}
	c.database = d
	return c, nil
}
