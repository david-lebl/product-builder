package events

import (
	"context"
	"fmt"

	"mpbuilder/modules/notifications"
	"mpbuilder/modules/ordering"
	"mpbuilder/shared"
)

// statusContent decides which status changes the customer hears about; nil for the others.
//
// In production was announced by the acceptance, Confirmed by the payment, and Completed comes after the customer has
// the goods.
func (h handler) statusContent(ctx context.Context, order *ordering.OrderView, from, to ordering.OrderStatus) (notifications.ContentCase, error) {
	ref := orderRef(order)
	switch to := to.V.(type) {
	case ordering.Cancelled:
		return notifications.OrderCancelled{Order: ref, Reason: string(to.Reason)}, nil
	case ordering.OnHold:
		return notifications.OrderOnHold{Order: ref, Reason: string(to.Reason)}, nil
	}
	if ordering.KindOf(from) == ordering.KindOnHold {
		return notifications.OrderResumed{Order: ref}, nil
	}
	switch to.V.(type) {
	case ordering.Accepted:
		return notifications.OrderAccepted{Order: ref}, nil
	case ordering.ReadyForDispatch:
		pickup, ok := order.Delivery.V.(ordering.ShopPickup)
		if !ok {
			return nil, nil // the dispatch of a courier order follows
		}
		place, err := h.pickupPlace(ctx, pickup, order.Customer.Language)
		return notifications.ReadyForPickup{Order: ref, Place: place}, err
	case ordering.Dispatched:
		var service *string
		if courier, ok := order.Delivery.V.(ordering.Courier); ok {
			var err error
			if service, err = h.courierName(ctx, courier, order); err != nil {
				return nil, err
			}
		}
		return notifications.OrderDispatched{Order: ref, Service: service}, nil
	}
	return nil, nil
}

func (h handler) orderReceived(ctx context.Context, order *ordering.OrderView) (notifications.ContentCase, error) {
	delivery, err := h.deliveryInfo(ctx, order)
	if err != nil {
		return nil, err
	}
	payment, err := h.paymentInfo(ctx, order)
	if err != nil {
		return nil, err
	}
	lines := make([]notifications.OrderLineSummary, len(order.Lines))
	for i, l := range order.Lines {
		lines[i] = notifications.OrderLineSummary{
			Description: l.Product.CategoryName.In(order.Customer.Language),
			Quantity:    int(l.RunQuantity),
			Copies:      int(l.Copies),
		}
	}
	return notifications.OrderReceived{
		Order:      orderRef(order),
		Lines:      lines,
		TotalGross: order.Totals.GrandTotalGross,
		Currency:   order.Totals.Currency,
		Delivery:   notifications.DeliveryInfo{V: delivery},
		Payment:    notifications.PaymentInfo{V: payment},
	}, nil
}

func (h handler) paymentInfo(ctx context.Context, order *ordering.OrderView) (notifications.PaymentInfoCase, error) {
	switch order.Payment.Method {
	case ordering.PayByCard:
		return notifications.Card{}, nil
	case ordering.PayByInvoiceOnAccount:
		return notifications.OnAccount{}, nil
	}
	instructions, err := h.checkout.GeneratePaymentInstructions(ctx, order.OrderNumber, order.Payment.Method,
		order.Totals.GrandTotalGross, order.Totals.Currency, nil)
	if err != nil {
		return nil, err
	}
	transfer, ok := instructions.V.(ordering.BankTransferQR)
	if !ok {
		return notifications.Card{}, nil
	}
	return notifications.BankTransfer{
		Iban:           string(transfer.Iban),
		Bic:            (*string)(transfer.Bic),
		AccountHolder:  string(transfer.AccountHolder),
		VariableSymbol: string(transfer.VariableSymbol),
	}, nil
}

func (h handler) deliveryInfo(ctx context.Context, order *ordering.OrderView) (notifications.DeliveryInfoCase, error) {
	switch d := order.Delivery.V.(type) {
	case ordering.ShopPickup:
		place, err := h.pickupPlace(ctx, d, order.Customer.Language)
		if err != nil {
			return nil, err
		}
		if place == nil {
			place = &notifications.PickupPlace{Name: string(d.LocationId)}
		}
		return notifications.Pickup{Place: *place}, nil
	case ordering.Courier:
		name, err := h.courierName(ctx, d, order)
		if err != nil {
			return nil, err
		}
		if name == nil {
			name = shared.Ptr(string(d.ServiceId))
		}
		a := d.ShippingAddress
		return notifications.Courier{
			Service: *name, Address: fmt.Sprintf("%s, %s %s", a.Street, a.PostalCode, a.City),
		}, nil
	default:
		panic(fmt.Sprintf("unknown delivery %T", d))
	}
}

// pickupPlace is nil when the location has been deleted since the order was placed.
func (h handler) pickupPlace(ctx context.Context, pickup ordering.ShopPickup, lang shared.Language) (*notifications.PickupPlace, error) {
	locations, err := h.checkout.ListAllPickupLocations(ctx)
	if err != nil {
		return nil, err
	}
	for _, l := range locations {
		if string(l.Id) != string(pickup.LocationId) {
			continue
		}
		place := &notifications.PickupPlace{Name: l.Name.In(lang), Address: l.Address.In(lang)}
		if l.OpeningHours != nil {
			place.OpeningHours = shared.Ptr(l.OpeningHours.In(lang))
		}
		return place, nil
	}
	return nil, nil
}

// courierName is nil when the service has been deleted since the order was placed.
func (h handler) courierName(ctx context.Context, courier ordering.Courier, order *ordering.OrderView) (*string, error) {
	options, err := h.checkout.ListAllCourierOptions(ctx)
	if err != nil {
		return nil, err
	}
	for _, o := range options {
		if string(o.Id) == string(courier.ServiceId) && o.Currency == order.Totals.Currency {
			return shared.Ptr(o.Name.In(order.Customer.Language)), nil
		}
	}
	return nil, nil
}

func orderRef(order *ordering.OrderView) notifications.OrderRef {
	page := notifications.OrderPage{V: notifications.AccountPage{}}
	if order.AccessKey != nil {
		page.V = notifications.GuestPage{AccessKey: string(*order.AccessKey)}
	}
	return notifications.OrderRef{Number: string(order.OrderNumber), Page: page}
}

func itemName(line *ordering.OrderLine, component shared.ComponentKey, lang shared.Language) string {
	product := line.Product.CategoryName.In(lang)
	if len(line.Product.Components) <= 1 {
		return product
	}
	return product + " – " + componentName(component, lang)
}

var componentNames = map[shared.ComponentKey]shared.LocalizedString{
	shared.ComponentCover:      shared.Localized("cover", "obálka"),
	shared.ComponentBody:       shared.Localized("inner pages", "vnitřní blok"),
	shared.ComponentStand:      shared.Localized("stand", "stojan"),
	shared.ComponentInsert:     shared.Localized("insert", "vložka"),
	shared.ComponentBoxBase:    shared.Localized("box base", "spodní díl krabičky"),
	shared.ComponentBoxLid:     shared.Localized("box lid", "víko krabičky"),
	shared.ComponentFrontPrint: shared.Localized("front", "přední strana"),
	shared.ComponentBackPrint:  shared.Localized("back", "zadní strana"),
}

func componentName(key shared.ComponentKey, lang shared.Language) string {
	if name, ok := componentNames[key]; ok {
		return name.In(lang)
	}
	return string(key)
}
