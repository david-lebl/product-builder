package server

import (
	"mpbuilder/backoffice"
	"mpbuilder/storefront"
	"mpbuilder/wiring"
)

func storefrontDeps(c *wiring.Contexts) storefront.Deps {
	return storefront.Deps{
		Catalog:         c.Catalog,
		Pricing:         c.Pricing,
		Customers:       c.Customers,
		Registry:        c.Registry,
		Identity:        c.Identity,
		Carts:           c.Ordering.Carts,
		CheckoutOptions: c.Ordering.CheckoutOptions,
		Orders:          c.Ordering.Orders,
		Artwork:         c.Artwork,
		Manufacturing:   c.Manufacturing,
		Designs:         c.Design.Designs,
		Production:      c.Design.Production,
		Ids:             c.Ids,
	}
}

func backofficeDeps(c *wiring.Contexts) backoffice.Deps {
	return backoffice.Deps{
		Catalog:         c.Catalog,
		Pricing:         c.Pricing,
		Customers:       c.Customers,
		Registry:        c.Registry,
		Identity:        c.Identity,
		Orders:          c.Ordering.Orders,
		CheckoutOptions: c.Ordering.CheckoutOptions,
		Artwork:         c.Artwork,
		Designs:         c.Design.Designs,
		Production:      c.Design.Production,
		Ids:             c.Ids,
	}
}
