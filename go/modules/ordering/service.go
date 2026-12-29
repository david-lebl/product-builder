package ordering

import (
	"context"

	"mpbuilder/shared"
)

// Services are the ordering services over one store. Refusals are [Error]s. Returned values are shared and must not be
// modified.
type Services struct {
	Carts           CartService
	CheckoutOptions CheckoutOptionsService
	Orders          OrderService
}

// InitialData is what a store starts with.
type InitialData struct {
	PickupLocations []ShopPickupLocation
	CourierOptions  map[shared.Currency][]CourierServiceOption
	BankAccounts    map[shared.Currency]BankAccountConfig
	Orders          []OrderRecord
}

// CartService changes carts atomically: concurrent changes of one cart are applied one after the other.
type CartService interface {
	// GetCart returns nil when the shopper has no cart.
	GetCart(ctx context.Context, owner shared.Shopper) (*CartView, error)
	// AddLine starts a cart if the shopper has none.
	AddLine(ctx context.Context, owner shared.Shopper, line CartLine) (*CartView, error)
	UpdateLineCopies(ctx context.Context, owner shared.Shopper, lineId OrderLineId, copies shared.Quantity) (*CartView, error)
	// ReplaceLine replaces the line with the same id, in place.
	ReplaceLine(ctx context.Context, owner shared.Shopper, line CartLine) (*CartView, error)
	// RemoveLine returns nil when it removed the last line, and with it the cart.
	RemoveLine(ctx context.Context, owner shared.Shopper, lineId OrderLineId) (*CartView, error)
	ClearCart(ctx context.Context, owner shared.Shopper) error
	ApplyPromo(ctx context.Context, owner shared.Shopper, promo AppliedPromoSnapshot) (*CartView, error)
	// RemovePromo returns nil when the shopper has no cart.
	RemovePromo(ctx context.Context, owner shared.Shopper) (*CartView, error)
	// TransferCart moves the cart to another shopper (a guest signing in), merging it into the cart they may have. It
	// returns the lines dropped because that cart is in another currency.
	TransferCart(ctx context.Context, from, to shared.Shopper) (dropped []CartLine, err error)
}

// DeliveryQuery describes the cart to be delivered.
type DeliveryQuery struct {
	Currency          shared.Currency
	ItemsNetSubtotal  shared.Money
	TotalWeightGrams  *shared.Decimal // nil when unknown: no weight limit applies
	FreeDeliveryPromo bool
}

type CheckoutOptionsService interface {
	// AvailableDeliveryOptions lists the active pickup locations, then the couriers of the currency.
	AvailableDeliveryOptions(ctx context.Context, q DeliveryQuery) ([]DeliveryOptionQuote, error)
	ResolveDelivery(ctx context.Context, choice DeliveryOptionChoice, q DeliveryQuery) (DeliverySelection, error)
	AvailablePaymentOptions(invoiceApproved, cardEnabled bool) []PaymentOption
	// GeneratePaymentInstructions assumes 14 days for an invoice without invoiceDueDays.
	GeneratePaymentInstructions(ctx context.Context, number OrderNumber, method PaymentMethod, grandTotalGross shared.Money,
		currency shared.Currency, invoiceDueDays *int) (PaymentInstructions, error)

	ListAllPickupLocations(ctx context.Context) ([]ShopPickupLocation, error)
	UpsertPickupLocation(ctx context.Context, location ShopPickupLocation) (ShopPickupLocation, error)
	DeletePickupLocation(ctx context.Context, id DeliveryOptionId) error
	ListAllCourierOptions(ctx context.Context) ([]CourierServiceOption, error)
	UpsertCourierOption(ctx context.Context, option CourierServiceOption) (CourierServiceOption, error)
	DeleteCourierOption(ctx context.Context, id DeliveryOptionId, currency shared.Currency) error
	ListBankAccounts(ctx context.Context) (map[shared.Currency]BankAccountConfig, error)
	UpsertBankAccount(ctx context.Context, currency shared.Currency, account BankAccountConfig) (BankAccountConfig, error)
}

// OrderService changes orders atomically and publishes the resulting events afterwards. Changes without an actor
// parameter are recorded as made by the system.
type OrderService interface {
	PlaceOrder(ctx context.Context, cmd PlaceOrderCmd) (*OrderView, error)
	ConfirmPayment(ctx context.Context, id shared.OrderId, reference *string) (*OrderView, error)
	MarkInProduction(ctx context.Context, id shared.OrderId) (*OrderView, error)
	MarkReadyForDispatch(ctx context.Context, id shared.OrderId) (*OrderView, error)
	MarkDispatched(ctx context.Context, id shared.OrderId) (*OrderView, error)
	Complete(ctx context.Context, id shared.OrderId) (*OrderView, error)
	Cancel(ctx context.Context, id shared.OrderId, reason shared.NonEmptyString) (*OrderView, error)

	GetOrder(ctx context.Context, id shared.OrderId) (*OrderView, error)
	// GetOrderByAccessKey opens a guest order by its link.
	GetOrderByAccessKey(ctx context.Context, key OrderAccessKey) (*OrderView, error)
	// LinkGuestOrderToCustomer attaches the guest order opened by key to an account and revokes the link.
	LinkGuestOrderToCustomer(ctx context.Context, key OrderAccessKey, customerId shared.CustomerId, actor OrderActor) (*OrderView, error)
	ListOrdersByCustomer(ctx context.Context, customerId shared.CustomerId) ([]*OrderView, error)
	// ListOrders returns the newest orders first.
	ListOrders(ctx context.Context, filter OrderFilter) ([]*OrderView, error)

	AcceptOrder(ctx context.Context, id shared.OrderId, by EmployeeActor, note *string) (*OrderView, error)
	PutOnHold(ctx context.Context, id shared.OrderId, by EmployeeActor, reason shared.NonEmptyString) (*OrderView, error)
	// ResumeFromHold restores the status the order had before.
	ResumeFromHold(ctx context.Context, id shared.OrderId, by EmployeeActor, note *string) (*OrderView, error)
	// AdvanceStage moves the order to any status the lifecycle allows, by the rules of the specific method if there is one.
	AdvanceStage(ctx context.Context, id shared.OrderId, target OrderStatus, by EmployeeActor, note *string) (*OrderView, error)
	ConfirmPaymentByStaff(ctx context.Context, id shared.OrderId, by EmployeeActor, reference *string) (*OrderView, error)
	// MarkPaymentStatus corrects the payment status, in any order that is not cancelled (there only to Refunded).
	MarkPaymentStatus(ctx context.Context, id shared.OrderId, status PaymentStatus, by EmployeeActor, reference *string) (*OrderView, error)
	// EditOrderLine scales the price with the run quantity and recomputes the totals.
	EditOrderLine(ctx context.Context, cmd EditOrderLineCmd, by EmployeeActor) (*OrderView, error)
	CancelByStaff(ctx context.Context, id shared.OrderId, by EmployeeActor, reason shared.NonEmptyString) (*OrderView, error)
	AddInternalNote(ctx context.Context, id shared.OrderId, by EmployeeActor, text shared.NonEmptyString) (*OrderView, error)
	AttachArtwork(ctx context.Context, id shared.OrderId, lineIndex int, component shared.ComponentKey, artworkId shared.ArtworkId) (*OrderView, error)
	// UpdateLineProductionNote changes the customer's instructions while artwork uploads are open.
	UpdateLineProductionNote(ctx context.Context, id shared.OrderId, lineId OrderLineId, note *string, actor OrderActor) (*OrderView, error)
}
