package db

import (
	"encoding/json/v2"
	"errors"
	"fmt"
	"os"
	"slices"
	"sync"
	"sync/atomic"
	"testing"

	"mpbuilder/modules/ordering"
	"mpbuilder/modules/ordering/internal/core"
	"mpbuilder/modules/ordering/memory"
	"mpbuilder/shared"
	"mpbuilder/testkit"
)

func must(t *testing.T, err error) {
	t.Helper()
	if err != nil {
		t.Fatal(err)
	}
}

func get[T any](t *testing.T) func(T, error) T {
	return func(v T, err error) T {
		t.Helper()
		must(t, err)
		return v
	}
}

// same compares values as JSON, which includes the scales of amounts.
func same(t *testing.T, what string, want, got any) {
	t.Helper()
	testkit.EqualJSON(t, what, testkit.Encode(t, want), testkit.Encode(t, got))
}

func demo[T any](t *testing.T, file string) (v T) {
	t.Helper()
	b, err := os.ReadFile("../../../demodata/data/" + file)
	must(t, err)
	must(t, json.Unmarshal(b, &v))
	return v
}

func demoData(t *testing.T) ordering.InitialData {
	data := ordering.InitialData{
		PickupLocations: demo[[]ordering.ShopPickupLocation](t, "pickup-locations.json"),
		CourierOptions:  demo[map[shared.Currency][]ordering.CourierServiceOption](t, "couriers-by-currency.json"),
		BankAccounts:    demo[map[shared.Currency]ordering.BankAccountConfig](t, "bank-accounts.json"),
		Orders:          demo[[]ordering.OrderRecord](t, "orders.json"),
	}
	data.PickupLocations[0].OpeningHours = nil
	return data
}

func samples[T any](t *testing.T, file string) (all []T) {
	t.Helper()
	for _, sample := range testkit.Samples(t, file) {
		var v T
		must(t, json.Unmarshal(sample, &v))
		all = append(all, v)
	}
	return all
}

// sampleOrders are the recorded orders under distinct identities; together they fill every column.
func sampleOrders(t *testing.T) (orders []*core.Order) {
	for i, view := range samples[ordering.OrderView](t, "ordering/OrderView.json") {
		o := &core.Order{OrderView: view}
		o.Id, o.OrderNumber = shared.OrderId(fmt.Sprintf("order-%02d", i)), ordering.OrderNumber(fmt.Sprintf("ORD-%02d", i))
		o.AccessKey = nil
		if o.Customer.CustomerId == nil {
			o.AccessKey = shared.Ptr(ordering.OrderAccessKey(fmt.Sprintf("access-key-number-%02d", i)))
		}
		for j := range o.Lines {
			o.Lines[j].LineId = ordering.OrderLineId(fmt.Sprintf("line-%d", len(o.Lines)-j)) // not in id order
		}
		if i%2 == 1 {
			o.PreviousStatusBeforeHold = shared.Ptr(ordering.StatusOf(ordering.Accepted{}))
		}
		orders = append(orders, o)
	}
	return orders
}

func sampleLine(t *testing.T, id string) ordering.CartLine {
	l := samples[ordering.CartLine](t, "ordering/CartLine.json")[0]
	l.LineId, l.ArtworkIds = ordering.OrderLineId(id), nil
	return l
}

func TestContract(t *testing.T) {
	adapters := map[string]func(*testing.T) core.Repositories{
		"memory":   func(*testing.T) core.Repositories { return memory.Repositories(ordering.InitialData{}) },
		"postgres": func(t *testing.T) core.Repositories { return repositories(testkit.Database(t, Migrations)) },
	}
	contract := map[string]func(*testing.T, core.Repositories){
		"carts are stored completely":              cartContract,
		"a failed cart change leaves no trace":     cartFailureContract,
		"carts move between shoppers":              cartMoveContract,
		"concurrent cart changes are all kept":     concurrentCartContract,
		"concurrent opposite moves finish":         concurrentMoveContract,
		"orders are stored completely":             orderContract,
		"status history only grows":                historyContract,
		"orders are found by customer and by link": orderLookupContract,
		"search":                        searchContract,
		"concurrent confirmations":      concurrentOrderContract,
		"an order link is claimed once": concurrentLinkContract,
		"delivery settings":             deliveryContract,
	}
	for adapter, open := range adapters {
		for name, check := range contract {
			t.Run(adapter+"/"+name, func(t *testing.T) {
				t.Parallel()
				check(t, open(t))
			})
		}
	}
}

func putCart(t *testing.T, r core.Repositories, c *core.Cart) {
	t.Helper()
	must(t, r.Carts.Update(t.Context(), c.Owner, func(*core.Cart) (*core.Cart, error) { return c, nil }))
}

func cartContract(t *testing.T, r core.Repositories) {
	find := func(owner shared.Shopper) *core.Cart { return get[*core.Cart](t)(r.Carts.Find(t.Context(), owner)) }
	check := func(want *core.Cart) {
		t.Helper()
		got := find(want.Owner)
		if got == nil {
			t.Fatal("the cart was not stored")
		}
		same(t, "lines", want.Lines, got.Lines)
		same(t, "promo", want.AppliedPromo, got.AppliedPromo)
	}
	other := &core.Cart{Owner: shared.CustomerShopper("same-id"), Lines: []ordering.CartLine{sampleLine(t, "other")}}
	putCart(t, r, other)
	owner := shared.GuestShopper("same-id")
	if find(owner) != nil {
		t.Error("a guest sees the cart of a customer")
	}
	for _, v := range samples[ordering.CartView](t, "ordering/CartView.json") {
		if len(v.Lines) == 0 {
			continue
		}
		c := &core.Cart{Owner: owner, AppliedPromo: v.AppliedPromo}
		for i, l := range v.Lines {
			l.LineId = ordering.OrderLineId(fmt.Sprintf("line-%d", len(v.Lines)-i)) // cart order, not id order
			c.Lines = append(c.Lines, l)
		}
		putCart(t, r, c)
		check(c)
	}
	check(other)
	must(t, r.Carts.Update(t.Context(), owner, func(*core.Cart) (*core.Cart, error) { return nil, nil }))
	if find(owner) != nil {
		t.Error("the cart was not deleted")
	}
	check(other)
}

func cartFailureContract(t *testing.T, r core.Repositories) {
	owner := shared.GuestShopper("g")
	cart := &core.Cart{Owner: owner, Lines: []ordering.CartLine{sampleLine(t, "l1")}}
	putCart(t, r, cart)
	failure := errors.New("refused")
	err := r.Carts.Update(t.Context(), owner, func(*core.Cart) (*core.Cart, error) { return nil, failure })
	if !errors.Is(err, failure) {
		t.Errorf("error %v", err)
	}
	same(t, "lines", cart.Lines, get[*core.Cart](t)(r.Carts.Find(t.Context(), owner)).Lines)
}

func cartMoveContract(t *testing.T, r core.Repositories) {
	from, to := shared.GuestShopper("g"), shared.CustomerShopper("c")
	carts := core.NewServices(r, shared.NewEventBus()).Carts
	transfer := func(dropped int, want ...ordering.OrderLineId) {
		t.Helper()
		if got := get[[]ordering.CartLine](t)(carts.TransferCart(t.Context(), from, to)); len(got) != dropped {
			t.Errorf("%d lines dropped, want %d", len(got), dropped)
		}
		if get[*core.Cart](t)(r.Carts.Find(t.Context(), from)) != nil {
			t.Error("the source is left")
		}
		var ids []ordering.OrderLineId
		if c := get[*core.Cart](t)(r.Carts.Find(t.Context(), to)); c != nil {
			for _, l := range c.Lines {
				ids = append(ids, l.LineId)
			}
		}
		testkit.Equal(t, want, ids)
	}
	transfer(0)
	putCart(t, r, &core.Cart{Owner: from, Lines: []ordering.CartLine{sampleLine(t, "b")}})
	transfer(0, "b")
	putCart(t, r, &core.Cart{Owner: from, Lines: []ordering.CartLine{sampleLine(t, "a")}})
	transfer(0, "b", "a")
	foreign := sampleLine(t, "x")
	foreign.Price.Currency = shared.USD
	putCart(t, r, &core.Cart{Owner: from, Lines: []ordering.CartLine{foreign}})
	transfer(1, "b", "a")
}

func concurrentCartContract(t *testing.T, r core.Repositories) {
	carts := core.NewServices(r, shared.NewEventBus()).Carts
	owner := shared.GuestShopper("g")
	lines := make([]ordering.CartLine, 12)
	for i := range lines {
		lines[i] = sampleLine(t, fmt.Sprintf("line-%02d", i))
	}
	var wg sync.WaitGroup
	for _, l := range lines {
		wg.Go(func() {
			if _, err := carts.AddLine(t.Context(), owner, l); err != nil {
				t.Error(err)
			}
		})
	}
	wg.Wait()
	if n := len(get[*ordering.CartView](t)(carts.GetCart(t.Context(), owner)).Lines); n != len(lines) {
		t.Errorf("%d of %d lines are left", n, len(lines))
	}
}

func concurrentMoveContract(t *testing.T, r core.Repositories) {
	a, b := shared.GuestShopper("a"), shared.CustomerShopper("b")
	putCart(t, r, &core.Cart{Owner: a, Lines: []ordering.CartLine{sampleLine(t, "a")}})
	putCart(t, r, &core.Cart{Owner: b, Lines: []ordering.CartLine{sampleLine(t, "b")}})
	carts := core.NewServices(r, shared.NewEventBus()).Carts
	var wg sync.WaitGroup
	for i := range 10 {
		from, to := a, b
		if i%2 == 0 {
			from, to = b, a
		}
		wg.Go(func() {
			if _, err := carts.TransferCart(t.Context(), from, to); err != nil {
				t.Error(err)
			}
		})
	}
	wg.Wait()
	total := 0
	for _, owner := range []shared.Shopper{a, b} {
		if c := get[*core.Cart](t)(r.Carts.Find(t.Context(), owner)); c != nil {
			total += len(c.Lines)
		}
	}
	if total != 2 {
		t.Errorf("%d lines are left of 2", total)
	}
}

func orderContract(t *testing.T, r core.Repositories) {
	all := sampleOrders(t)
	for _, o := range all {
		must(t, r.Orders.Save(t.Context(), o))
	}
	for _, o := range all {
		found := get[*core.Order](t)(r.Orders.FindById(t.Context(), o.Id))
		if found == nil {
			t.Fatalf("%s was not stored", o.Id)
		}
		same(t, string(o.Id), ordering.OrderRecord(*o), ordering.OrderRecord(*found))
	}
	if get[*core.Order](t)(r.Orders.FindById(t.Context(), "nope")) != nil {
		t.Error("found an unknown order")
	}
	updated := get[*core.Order](t)(r.Orders.Update(t.Context(), "nope", func(o *core.Order) (*core.Order, error) { return o, nil }))
	if updated != nil {
		t.Error("updated an unknown order")
	}
}

func historyContract(t *testing.T, r core.Repositories) {
	order := core.Order(demoData(t).Orders[0])
	must(t, r.Orders.Save(t.Context(), &order))
	orders := core.NewServices(r, shared.NewEventBus()).Orders
	staff := ordering.EmployeeActor{EmployeeId: "emp-1"}
	get[*ordering.OrderView](t)(orders.PutOnHold(t.Context(), order.Id, staff, "Waiting"))
	get[*ordering.OrderView](t)(orders.AddInternalNote(t.Context(), order.Id, staff, "Called"))
	get[*ordering.OrderView](t)(orders.ResumeFromHold(t.Context(), order.Id, staff, nil))
	resumed := get[*ordering.OrderView](t)(orders.CancelByStaff(t.Context(), order.Id, staff, "Duplicate"))
	stored := get[*core.Order](t)(r.Orders.FindById(t.Context(), order.Id))
	same(t, "order", resumed, stored.View())
	if want := len(order.StatusHistory) + 3; len(stored.StatusHistory) != want {
		t.Errorf("%d entries, want %d", len(stored.StatusHistory), want)
	}
	same(t, "earlier entries", order.StatusHistory, stored.StatusHistory[:len(order.StatusHistory)])
	if stored.PreviousStatusBeforeHold != nil {
		t.Error("still remembers the hold")
	}
}

func ids(orders []*core.Order) (ids []shared.OrderId) {
	for _, o := range orders {
		ids = append(ids, o.Id)
	}
	return ids
}

func orderLookupContract(t *testing.T, r core.Repositories) {
	for _, o := range demoData(t).Orders {
		must(t, r.Orders.Save(t.Context(), shared.Ptr(core.Order(o))))
	}
	byLink := func(key ordering.OrderAccessKey) *core.Order {
		return get[*core.Order](t)(r.Orders.FindByAccessKey(t.Context(), key))
	}
	const key = "demo-guest-order-0901"
	if o := byLink(key); o == nil || o.Id != "ord-seed-0901" {
		t.Errorf("found %v", o)
	}
	if byLink(key+"x") != nil {
		t.Error("found an order by a wrong key")
	}
	orders := core.NewServices(r, shared.NewEventBus()).Orders
	customer := shared.CustomerId("cust-mega-corp")
	actor := ordering.OrderActor{V: ordering.CustomerActor{CustomerId: &customer, Name: "Mega"}}
	get[*ordering.OrderView](t)(orders.LinkGuestOrderToCustomer(t.Context(), key, customer, actor))
	if byLink(key) != nil {
		t.Error("the link still works")
	}
	var found []shared.OrderId
	for _, o := range get[[]*ordering.OrderView](t)(orders.ListOrdersByCustomer(t.Context(), customer)) {
		found = append(found, o.Id)
	}
	testkit.Equal(t, []shared.OrderId{"ord-seed-0903", "ord-seed-0901"}, found)
}

func searchContract(t *testing.T, r core.Repositories) {
	all := sampleOrders(t)
	for i, o := range demoData(t).Orders {
		order := core.Order(o)
		switch i {
		case 0:
			order.Customer.FullName = "Žofie 100%_Nová"
		case 1:
			order.Customer.CompanyName = shared.Ptr(shared.NonEmptyString(`Back\slash s.r.o.`))
			order.Customer.CompanyRegNo = shared.Ptr(shared.NonEmptyString("CZ-99887766"))
		case 2:
			order.PlacedAt = all[len(all)-1].PlacedAt // equal times are ordered by id
		}
		all = append(all, &order)
	}
	for _, o := range all {
		must(t, r.Orders.Save(t.Context(), o))
	}
	demo := all[len(all)-4:]
	text := func(s string) ordering.OrderFilter { return ordering.OrderFilter{Query: &s} }
	for _, c := range []struct {
		name string
		f    ordering.OrderFilter
		want []shared.OrderId // nil: only that memory and SQL agree on something
	}{
		{"everything", ordering.OrderFilter{}, nil},
		{"blank text", text("  "), nil},
		{"one status", ordering.OrderFilter{Statuses: []ordering.OrderStatusKind{ordering.KindConfirmed}}, nil},
		{"several statuses", ordering.OrderFilter{Statuses: []ordering.OrderStatusKind{ordering.KindAwaitingPayment, ordering.KindCancelled}}, nil},
		{"payment", ordering.OrderFilter{PaymentStatus: shared.Ptr(ordering.PaymentConfirmed)}, nil},
		{"customer", ordering.OrderFilter{CustomerId: demo[1].Customer.CustomerId}, nil},
		{"unknown customer", ordering.OrderFilter{CustomerId: shared.Ptr(shared.CustomerId("nobody"))}, []shared.OrderId{}},
		{"number", text(" " + string(demo[3].OrderNumber) + " "), []shared.OrderId{demo[3].Id}},
		{"name in another case", text("ŽOFIE"), []shared.OrderId{demo[0].Id}},
		{"percent is no wildcard", text("%"), []shared.OrderId{demo[0].Id}},
		{"underscore is no wildcard", text("%_n"), []shared.OrderId{demo[0].Id}},
		{"backslash is no escape", text(`k\s`), []shared.OrderId{demo[1].Id}},
		{"registration number", text("cz-9988"), []shared.OrderId{demo[1].Id}},
		{"e-mail", text(string(demo[2].Customer.Email)), nil},
		{"no match", text("no such order"), []shared.OrderId{}},
		{"all criteria", ordering.OrderFilter{
			Statuses: []ordering.OrderStatusKind{ordering.KindOf(demo[0].Status)}, Query: shared.Ptr("žofie"),
			PaymentStatus: &demo[0].Payment.Status,
		}, []shared.OrderId{demo[0].Id}},
	} {
		want := c.want
		if want == nil {
			if want = ids(core.Search(c.f, all)); len(want) == 0 {
				t.Errorf("%s: matches nothing", c.name)
			}
		}
		got := ids(get[[]*core.Order](t)(r.Orders.Search(t.Context(), c.f)))
		if !slices.Equal(want, got) {
			t.Errorf("%s: want %v, got %v", c.name, want, got)
		}
	}
}

func concurrentOrderContract(t *testing.T, r core.Repositories) {
	order := core.Order(demoData(t).Orders[0])
	must(t, r.Orders.Save(t.Context(), &order))
	bus := shared.NewEventBus()
	events := bus.Record()
	orders := core.NewServices(r, bus).Orders
	var confirmed atomic.Int32
	var wg sync.WaitGroup
	for range 6 {
		wg.Go(func() {
			_, err := orders.ConfirmPayment(t.Context(), order.Id, nil)
			switch err.(type) {
			case nil:
				confirmed.Add(1)
			case ordering.InvalidStatusTransition:
			default:
				t.Error(err)
			}
		})
		wg.Go(func() {
			if _, err := orders.AddInternalNote(t.Context(), order.Id, ordering.EmployeeActor{EmployeeId: "emp-1"}, "Called"); err != nil {
				t.Error(err)
			}
		})
	}
	wg.Wait()
	if n, published := confirmed.Load(), len(shared.DrainOf[ordering.OrderConfirmed](events)); n != 1 || published != 1 {
		t.Errorf("confirmed %d times with %d events", n, published)
	}
	stored := get[*core.Order](t)(r.Orders.FindById(t.Context(), order.Id))
	if n := len(stored.InternalNotes) - len(order.InternalNotes); n != 6 {
		t.Errorf("%d notes of 6 are left", n)
	}
}

func concurrentLinkContract(t *testing.T, r core.Repositories) {
	order := core.Order(demoData(t).Orders[0])
	must(t, r.Orders.Save(t.Context(), &order))
	orders := core.NewServices(r, shared.NewEventBus()).Orders
	var claimed atomic.Int32
	start := make(chan struct{})
	var wg sync.WaitGroup
	for i := range 8 {
		id := shared.CustomerId(fmt.Sprintf("cust-%d", i))
		wg.Go(func() {
			<-start
			_, err := orders.LinkGuestOrderToCustomer(t.Context(), *order.AccessKey, id, ordering.OrderActor{V: ordering.CustomerActor{CustomerId: &id, Name: "C"}})
			switch err.(type) {
			case nil:
				claimed.Add(1)
			case ordering.OrderLinkNotFound:
			default:
				t.Error(err)
			}
		})
	}
	close(start)
	wg.Wait()
	if n := claimed.Load(); n != 1 {
		t.Errorf("%d customers claimed the order", n)
	}
}

func deliveryContract(t *testing.T, r core.Repositories) {
	ctx, data := t.Context(), demoData(t)
	options := core.NewServices(r, shared.NewEventBus()).CheckoutOptions
	locations := func() []ordering.ShopPickupLocation {
		return get[[]ordering.ShopPickupLocation](t)(options.ListAllPickupLocations(ctx))
	}
	couriers := func() []ordering.CourierServiceOption {
		return get[[]ordering.CourierServiceOption](t)(options.ListAllCourierOptions(ctx))
	}
	if len(locations())+len(couriers())+len(get[map[shared.Currency]ordering.BankAccountConfig](t)(options.ListBankAccounts(ctx))) != 0 {
		t.Error("not empty at first")
	}
	for _, l := range data.PickupLocations {
		get[ordering.ShopPickupLocation](t)(options.UpsertPickupLocation(ctx, l))
	}
	same(t, "locations", data.PickupLocations, locations())
	var all []ordering.CourierServiceOption
	for _, currency := range []shared.Currency{shared.CZK, shared.USD} {
		for _, o := range data.CourierOptions[currency] {
			all = append(all, get[ordering.CourierServiceOption](t)(options.UpsertCourierOption(ctx, o)))
		}
		same(t, "couriers", data.CourierOptions[currency], get[[]ordering.CourierServiceOption](t)(r.Delivery.CourierOptions(ctx, currency)))
	}
	same(t, "all couriers", all, couriers())

	last := data.PickupLocations[len(data.PickupLocations)-1]
	last.IsActive = false
	get[ordering.ShopPickupLocation](t)(options.UpsertPickupLocation(ctx, last))
	must(t, options.DeletePickupLocation(ctx, data.PickupLocations[0].Id))
	same(t, "locations", append(slices.Clone(data.PickupLocations[1:len(data.PickupLocations)-1]), last), locations())
	must(t, options.DeleteCourierOption(ctx, all[0].Id, shared.USD)) // the same id in another currency, if any
	must(t, options.DeleteCourierOption(ctx, all[0].Id, shared.CZK))
	same(t, "CZK couriers", data.CourierOptions[shared.CZK][1:], get[[]ordering.CourierServiceOption](t)(r.Delivery.CourierOptions(ctx, shared.CZK)))

	account := data.BankAccounts[shared.CZK]
	for _, holder := range []shared.NonEmptyString{"First", "Second"} {
		account.AccountHolder = holder
		get[ordering.BankAccountConfig](t)(options.UpsertBankAccount(ctx, shared.CZK, account))
		same(t, "account", account, get[*ordering.BankAccountConfig](t)(r.Delivery.BankAccount(ctx, shared.CZK)))
	}
	same(t, "accounts", map[shared.Currency]ordering.BankAccountConfig{shared.CZK: account},
		get[map[shared.Currency]ordering.BankAccountConfig](t)(options.ListBankAccounts(ctx)))
	if get[*ordering.BankAccountConfig](t)(r.Delivery.BankAccount(ctx, shared.EUR)) != nil {
		t.Error("an account for another currency")
	}
}

func TestSeedingFillsAnEmptyDatabaseOnce(t *testing.T) {
	d, data := testkit.Database(t, Migrations), demoData(t)
	for _, want := range []bool{true, false} {
		if seeded := get[bool](t)(SeedIfEmpty(t.Context(), d, data)); seeded != want {
			t.Errorf("seeded: %v, want %v", seeded, want)
		}
	}
	stored, reference := New(d, shared.NewEventBus()), memory.New(shared.NewEventBus(), data)
	list := func(s ordering.Services) []any {
		return []any{
			get[[]*ordering.OrderView](t)(s.Orders.ListOrders(t.Context(), ordering.OrderFilter{})),
			get[[]ordering.ShopPickupLocation](t)(s.CheckoutOptions.ListAllPickupLocations(t.Context())),
			get[[]ordering.CourierServiceOption](t)(s.CheckoutOptions.ListAllCourierOptions(t.Context())),
			get[map[shared.Currency]ordering.BankAccountConfig](t)(s.CheckoutOptions.ListBankAccounts(t.Context())),
		}
	}
	want, got := list(reference), list(stored)
	for i := range want {
		same(t, fmt.Sprintf("%T", want[i]), want[i], got[i])
	}
}
