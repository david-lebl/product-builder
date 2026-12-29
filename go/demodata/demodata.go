// Package demodata is the sample data of demo and development servers: customers with their logins, staff, orders with
// their artwork, the shop floor and the delivery options. Never load it into a production server.
//
// Each call decodes a new copy, which the caller may keep and change.
package demodata

import (
	"bytes"
	"context"
	"embed"
	"encoding/json/v2"
	"errors"
	"fmt"

	"mpbuilder/modules/artwork"
	"mpbuilder/modules/customers"
	"mpbuilder/modules/identity"
	"mpbuilder/modules/manufacturing"
	"mpbuilder/modules/ordering"
	"mpbuilder/shared"
)

//go:embed data
var files embed.FS

const (
	CustomerPassword shared.NonEmptyString = "demo1234"
	EmployeePassword shared.NonEmptyString = "staff1234"
)

func read(name string) []byte {
	b, err := files.ReadFile("data/" + name)
	if err != nil {
		panic(err)
	}
	return b
}

func load[A any](name string) (v A) {
	if err := json.Unmarshal(read(name), &v); err != nil {
		panic(fmt.Sprintf("demo data %s: %v", name, err))
	}
	return v
}

func Customers() []*customers.View { return load[[]*customers.View]("customers.json") }

// Companies are the companies of the demo customers plus a few that are not customers yet. Their company numbers have
// valid check digits but do not exist in the real registry.
func Companies() []customers.RegisteredCompany {
	return load[[]customers.RegisteredCompany]("company-registry.json")
}

// CompanyRegistry knows [Companies] and works offline.
func CompanyRegistry() customers.CompanyRegistry { return customers.FixedRegistry(Companies()) }

func Employees() []manufacturing.Employee { return load[[]manufacturing.Employee]("employees.json") }

func Machines() []manufacturing.Machine { return load[[]manufacturing.Machine]("machines.json") }

// Orders are four orders. Their artwork is in [ArtworkSubmissions].
func Orders() []ordering.OrderRecord { return load[[]ordering.OrderRecord]("orders.json") }

// Delivery holds the pickup locations, couriers and bank accounts, without orders.
func Delivery() ordering.InitialData {
	return ordering.InitialData{
		PickupLocations: load[[]ordering.ShopPickupLocation]("pickup-locations.json"),
		CourierOptions:  load[map[shared.Currency][]ordering.CourierServiceOption]("couriers-by-currency.json"),
		BankAccounts:    load[map[shared.Currency]ordering.BankAccountConfig]("bank-accounts.json"),
	}
}

// Ordering is [Delivery] with [Orders].
func Ordering() ordering.InitialData {
	data := Delivery()
	data.Orders = Orders()
	return data
}

// ArtworkSubmissions refer to files that [StoreArtworkFiles] writes.
func ArtworkSubmissions() []*artwork.Submission {
	return load[[]*artwork.Submission]("artwork-submissions.json")
}

// StoreArtworkFiles may be repeated: it writes the same bytes to the same keys.
func StoreArtworkFiles(ctx context.Context, blobs shared.BlobStorage) error {
	type file struct {
		Key         shared.BlobKey      `json:"key"`
		ContentType shared.MediaType    `json:"contentType"`
		Size        shared.ByteSize     `json:"size"`
		Sha256      shared.Sha256Digest `json:"sha256"`
		Path        string              `json:"path"`
	}
	for _, f := range load[[]file]("artwork-files.json") {
		if _, err := blobs.Put(ctx, f.Key, f.ContentType, bytes.NewReader(read(f.Path))); err != nil {
			return fmt.Errorf("demo artwork %s: %w", f.Key, err)
		}
	}
	return nil
}

// Credentials are the logins of four customers and three employees, with [CustomerPassword] and [EmployeePassword].
func Credentials() []identity.RegisterPasswordCmd {
	return load[[]identity.RegisterPasswordCmd]("demo-credentials.json")
}

// RegisterCredentials registers those of [Credentials] that do not exist yet and counts them.
func RegisterCredentials(ctx context.Context, service identity.Service) (added int, err error) {
	for _, cmd := range Credentials() {
		err := service.RegisterPasswordCredential(ctx, cmd)
		if _, refused := errors.AsType[identity.Error](err); refused {
			continue
		}
		if err != nil {
			return added, err
		}
		added++
	}
	return added, nil
}
