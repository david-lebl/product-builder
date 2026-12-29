package db

import (
	"fmt"

	"mpbuilder/modules/ordering"
	"mpbuilder/modules/ordering/internal/core"
	"mpbuilder/shared"
)

// Check constraints of the schema guarantee which optional columns are set, so the conversions to the domain dereference
// them unchecked.

type orderRow struct {
	Id                    shared.OrderId
	OrderNumber           ordering.OrderNumber
	Status                ordering.OrderStatusKind
	StatusReason          *shared.NonEmptyString
	PreviousStatus        *ordering.OrderStatusKind
	PreviousStatusReason  *shared.NonEmptyString
	PlacedAt              shared.Instant
	CustomerNote          *string
	CustomerId            *shared.CustomerId
	CustomerSegment       shared.CustomerSegment
	CustomerName          shared.NonEmptyString
	CustomerEmail         shared.EmailAddress
	CustomerPhone         *shared.NonEmptyString
	CompanyName           *shared.NonEmptyString
	CompanyRegNo          *shared.NonEmptyString
	CompanyVatId          *shared.NonEmptyString
	CustomerLanguage      shared.Language
	BillingStreet         shared.NonEmptyString
	BillingCity           shared.NonEmptyString
	BillingPostalCode     shared.NonEmptyString
	BillingCountryCode    shared.NonEmptyString
	DeliveryKind          string
	PickupLocationId      *shared.NonEmptyString
	CourierServiceId      *shared.NonEmptyString
	ShippingStreet        *shared.NonEmptyString
	ShippingCity          *shared.NonEmptyString
	ShippingPostalCode    *shared.NonEmptyString
	ShippingCountryCode   *shared.NonEmptyString
	ShippingFeeNet        *shared.Money
	ShippingTaxRate       *shared.TaxRate
	PaymentMethod         ordering.PaymentMethod
	PaymentStatus         ordering.PaymentStatus
	PaymentReference      *string
	PaymentConfirmedAt    *shared.Instant
	Currency              shared.Currency
	LinesNetTotal         shared.Money
	ShippingNet           shared.Money
	PromoDiscountNet      shared.Money
	TaxTotal              shared.Money
	GrandTotalGross       shared.Money
	PromoCodeId           *shared.DiscountCodeId
	PromoCode             *shared.NonEmptyString
	PromoDiscountSnapshot *shared.Money
	PromoFreeDelivery     *bool
	AccessKey             *ordering.OrderAccessKey
}

func toOrderRow(o *core.Order) orderRow {
	c, b, t := o.Customer, o.BillingAddress, o.Totals
	status, reason := statusColumns(&o.Status)
	previous, previousReason := statusColumns(o.PreviousStatusBeforeHold)
	r := orderRow{
		Id:                   o.Id,
		OrderNumber:          o.OrderNumber,
		Status:               *status,
		StatusReason:         reason,
		PreviousStatus:       previous,
		PreviousStatusReason: previousReason,
		PlacedAt:             o.PlacedAt,
		CustomerNote:         o.CustomerNote,
		CustomerId:           c.CustomerId,
		CustomerSegment:      c.Segment,
		CustomerName:         c.FullName,
		CustomerEmail:        c.Email,
		CustomerPhone:        c.Phone,
		CompanyName:          c.CompanyName,
		CompanyRegNo:         c.CompanyRegNo,
		CompanyVatId:         c.VatId,
		CustomerLanguage:     c.Language,
		BillingStreet:        b.Street,
		BillingCity:          b.City,
		BillingPostalCode:    b.PostalCode,
		BillingCountryCode:   b.CountryCode,
		DeliveryKind:         o.Delivery.CaseName(),
		PaymentMethod:        o.Payment.Method,
		PaymentStatus:        o.Payment.Status,
		PaymentReference:     o.Payment.ExternalReference,
		PaymentConfirmedAt:   o.Payment.ConfirmedAt,
		Currency:             t.Currency,
		LinesNetTotal:        t.LinesNetTotal,
		ShippingNet:          t.ShippingNet,
		PromoDiscountNet:     t.PromoDiscountNet,
		TaxTotal:             t.TaxTotal,
		GrandTotalGross:      t.GrandTotalGross,
		AccessKey:            o.AccessKey,
	}
	switch d := o.Delivery.V.(type) {
	case ordering.ShopPickup:
		r.PickupLocationId = &d.LocationId
	case ordering.Courier:
		a := d.ShippingAddress
		r.CourierServiceId = &d.ServiceId
		r.ShippingStreet, r.ShippingCity, r.ShippingPostalCode, r.ShippingCountryCode = &a.Street, &a.City, &a.PostalCode, &a.CountryCode
		r.ShippingFeeNet, r.ShippingTaxRate = &d.ShippingFeeNet, &d.ShippingTaxRate
	default:
		panic(fmt.Sprintf("unknown delivery %T", d))
	}
	if p := o.AppliedPromo; p != nil {
		r.PromoCodeId, r.PromoCode, r.PromoDiscountSnapshot, r.PromoFreeDelivery = &p.CodeId, &p.Code, &p.DiscountNet, &p.FreeDelivery
	}
	return r
}

// toDomain leaves out the parts stored in other tables.
func (r orderRow) toDomain() *core.Order {
	o := &core.Order{OrderView: ordering.OrderView{
		Id:          r.Id,
		OrderNumber: r.OrderNumber,
		Customer: ordering.OrderCustomerSnapshot{
			CustomerId:   r.CustomerId,
			Segment:      r.CustomerSegment,
			FullName:     r.CustomerName,
			Email:        r.CustomerEmail,
			Phone:        r.CustomerPhone,
			CompanyName:  r.CompanyName,
			CompanyRegNo: r.CompanyRegNo,
			VatId:        r.CompanyVatId,
			Language:     r.CustomerLanguage,
		},
		BillingAddress: shared.Address{
			Street: r.BillingStreet, City: r.BillingCity, PostalCode: r.BillingPostalCode, CountryCode: r.BillingCountryCode,
		},
		Delivery: r.delivery(),
		Payment: ordering.PaymentRecord{
			Method: r.PaymentMethod, Status: r.PaymentStatus, ExternalReference: r.PaymentReference, ConfirmedAt: r.PaymentConfirmedAt,
		},
		Status: statusOf(r.Status, r.StatusReason),
		Totals: ordering.OrderTotals{
			LinesNetTotal:    r.LinesNetTotal,
			ShippingNet:      r.ShippingNet,
			TaxTotal:         r.TaxTotal,
			GrandTotalGross:  r.GrandTotalGross,
			Currency:         r.Currency,
			PromoDiscountNet: r.PromoDiscountNet,
		},
		CustomerNote: r.CustomerNote,
		PlacedAt:     r.PlacedAt,
		AppliedPromo: promo(r.PromoCodeId, r.PromoCode, r.PromoDiscountSnapshot, r.PromoFreeDelivery),
		AccessKey:    r.AccessKey,
	}}
	if r.PreviousStatus != nil {
		o.PreviousStatusBeforeHold = shared.Ptr(statusOf(*r.PreviousStatus, r.PreviousStatusReason))
	}
	return o
}

func (r orderRow) delivery() ordering.DeliverySelection {
	if r.DeliveryKind == "ShopPickup" {
		return ordering.DeliverySelection{V: ordering.ShopPickup{LocationId: *r.PickupLocationId}}
	}
	return ordering.DeliverySelection{V: ordering.Courier{
		ServiceId: *r.CourierServiceId,
		ShippingAddress: shared.Address{
			Street: *r.ShippingStreet, City: *r.ShippingCity, PostalCode: *r.ShippingPostalCode, CountryCode: *r.ShippingCountryCode,
		},
		ShippingFeeNet:  *r.ShippingFeeNet,
		ShippingTaxRate: *r.ShippingTaxRate,
	}}
}

// statusColumns are both nil for a nil status.
func statusColumns(s *ordering.OrderStatus) (*ordering.OrderStatusKind, *shared.NonEmptyString) {
	if s == nil {
		return nil, nil
	}
	kind := ordering.KindOf(*s)
	switch v := s.V.(type) {
	case ordering.OnHold:
		return &kind, &v.Reason
	case ordering.Cancelled:
		return &kind, &v.Reason
	}
	return &kind, nil
}

var plainStatuses = map[ordering.OrderStatusKind]ordering.OrderStatusCase{
	ordering.KindPlaced:           ordering.Placed{},
	ordering.KindAwaitingPayment:  ordering.AwaitingPayment{},
	ordering.KindConfirmed:        ordering.Confirmed{},
	ordering.KindAccepted:         ordering.Accepted{},
	ordering.KindInProduction:     ordering.InProduction{},
	ordering.KindReadyForDispatch: ordering.ReadyForDispatch{},
	ordering.KindDispatched:       ordering.Dispatched{},
	ordering.KindCompleted:        ordering.Completed{},
}

func statusOf(kind ordering.OrderStatusKind, reason *shared.NonEmptyString) ordering.OrderStatus {
	switch kind {
	case ordering.KindOnHold:
		return ordering.StatusOf(ordering.OnHold{Reason: *reason})
	case ordering.KindCancelled:
		return ordering.StatusOf(ordering.Cancelled{Reason: *reason})
	}
	return ordering.StatusOf(plainStatuses[kind])
}

type orderLineRow struct {
	OrderId shared.OrderId
	lineRow
	SpecNote *string
}

type loadedOrderLine struct {
	orderLineRow
	ArtworkIds artworkIds
}

func toOrderLineRow(id shared.OrderId, position int, l ordering.OrderLine) orderLineRow {
	r := orderLineRow{
		OrderId: id,
		lineRow: lineRow{
			LineId:         l.LineId,
			Position:       position,
			Product:        l.Product,
			RunQuantity:    l.RunQuantity,
			VersionCount:   l.VersionCount,
			Speed:          l.Speed,
			Copies:         l.Copies,
			WeightGrams:    l.WeightGrams,
			ProductionNote: l.ProductionNote,
		},
		SpecNote: l.SpecNote,
	}
	r.setPrice(l.Price)
	return r
}

func (r loadedOrderLine) toDomain() ordering.OrderLine {
	return ordering.OrderLine{
		LineId:         r.LineId,
		Product:        r.Product,
		RunQuantity:    r.RunQuantity,
		VersionCount:   r.VersionCount,
		Speed:          r.Speed,
		Price:          r.price(),
		ArtworkIds:     r.ArtworkIds,
		Copies:         r.Copies,
		WeightGrams:    r.WeightGrams,
		SpecNote:       r.SpecNote,
		ProductionNote: r.ProductionNote,
	}
}

type statusEventRow struct {
	OrderId    shared.OrderId
	Seq        int
	FromStatus *ordering.OrderStatusKind
	FromReason *shared.NonEmptyString
	ToStatus   ordering.OrderStatusKind
	ToReason   *shared.NonEmptyString
	ActorKind  string
	ActorRef   *string
	ActorName  *shared.NonEmptyString
	Note       *string
	OccurredAt shared.Instant
}

func toStatusEventRow(id shared.OrderId, seq int, e ordering.OrderStatusEvent) statusEventRow {
	from, fromReason := statusColumns(e.From)
	to, toReason := statusColumns(&e.To)
	r := statusEventRow{
		OrderId:    id,
		Seq:        seq,
		FromStatus: from,
		FromReason: fromReason,
		ToStatus:   *to,
		ToReason:   toReason,
		ActorKind:  e.Actor.CaseName(),
		Note:       e.Note,
		OccurredAt: e.OccurredAt,
	}
	switch a := e.Actor.V.(type) {
	case ordering.SystemActor:
	case ordering.CustomerActor:
		r.ActorRef, r.ActorName = (*string)(a.CustomerId), &a.Name
	case ordering.EmployeeActor:
		r.ActorRef, r.ActorName = (*string)(&a.EmployeeId), a.Name
	default:
		panic(fmt.Sprintf("unknown actor %T", a))
	}
	return r
}

func (r statusEventRow) toDomain() ordering.OrderStatusEvent {
	e := ordering.OrderStatusEvent{To: statusOf(r.ToStatus, r.ToReason), Note: r.Note, OccurredAt: r.OccurredAt}
	if r.FromStatus != nil {
		e.From = shared.Ptr(statusOf(*r.FromStatus, r.FromReason))
	}
	switch r.ActorKind {
	case "Customer":
		e.Actor.V = ordering.CustomerActor{CustomerId: (*shared.CustomerId)(r.ActorRef), Name: *r.ActorName}
	case "Employee":
		e.Actor.V = ordering.EmployeeActor{EmployeeId: shared.EmployeeId(*r.ActorRef), Name: r.ActorName}
	default:
		e.Actor.V = ordering.SystemActor{}
	}
	return e
}

type internalNoteRow struct {
	OrderId    shared.OrderId
	Position   int
	AuthorId   shared.EmployeeId
	AuthorName *shared.NonEmptyString
	Text       shared.NonEmptyString
	CreatedAt  shared.Instant
}
