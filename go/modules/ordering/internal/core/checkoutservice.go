package core

import (
	"context"
	"fmt"
	"strings"
	"unicode"

	"mpbuilder/modules/ordering"
	"mpbuilder/shared"
)

type checkoutOptionsService struct{ repo DeliveryCatalogRepository }

func (s *checkoutOptionsService) AvailableDeliveryOptions(ctx context.Context, q ordering.DeliveryQuery) ([]ordering.DeliveryOptionQuote, error) {
	locations, err := s.repo.PickupLocations(ctx)
	if err != nil {
		return nil, err
	}
	couriers, err := s.courierQuotes(ctx, q)
	if err != nil {
		return nil, err
	}
	var quotes []ordering.DeliveryOptionQuote
	for _, l := range locations {
		if l.IsActive {
			quotes = append(quotes, ordering.DeliveryOptionQuote{
				Id:          l.Id,
				IsPickup:    true,
				Name:        l.Name,
				Description: l.Address,
				Currency:    q.Currency,
				Available:   true,
			})
		}
	}
	return append(quotes, couriers...), nil
}

func (s *checkoutOptionsService) courierQuotes(ctx context.Context, q ordering.DeliveryQuery) ([]ordering.DeliveryOptionQuote, error) {
	options, err := s.repo.CourierOptions(ctx, q.Currency)
	if err != nil {
		return nil, err
	}
	var quotes []ordering.DeliveryOptionQuote
	for _, o := range options {
		if o.IsActive {
			quotes = append(quotes, courierQuote(o, q))
		}
	}
	return quotes, nil
}

func courierQuote(o ordering.CourierServiceOption, q ordering.DeliveryQuery) ordering.DeliveryOptionQuote {
	free := q.FreeDeliveryPromo ||
		o.FreeShippingThresholdNet != nil && q.ItemsNetSubtotal.Cmp(*o.FreeShippingThresholdNet) >= 0
	var fee shared.Money
	if !free {
		fee = o.FeeNet.Rounded()
	}
	quote := ordering.DeliveryOptionQuote{
		Id:                  o.Id,
		Name:                o.Name,
		Description:         o.EstimatedDelivery,
		FeeNet:              fee,
		TaxRate:             o.TaxRate,
		FeeGross:            o.TaxRate.NetToGross(fee),
		Currency:            o.Currency,
		FreeShippingApplied: free && o.FeeNet.IsPositive(),
		Available:           true,
	}
	if limit, weight := o.MaxWeightGrams, q.TotalWeightGrams; limit != nil && weight != nil && weight.Greater(*limit) {
		quote.Available = false
		quote.UnavailableReason = shared.Ptr(fmt.Sprintf(
			"Shipment weight (%s g) exceeds courier limit (%s g)", weight.Ceil(), limit.Ceil()))
	}
	return quote
}

func (s *checkoutOptionsService) ResolveDelivery(ctx context.Context, choice ordering.DeliveryOptionChoice, q ordering.DeliveryQuery) (ordering.DeliverySelection, error) {
	none := ordering.DeliverySelection{}
	switch c := choice.V.(type) {
	case ordering.ChosenPickup:
		locations, err := s.repo.PickupLocations(ctx)
		if err != nil {
			return none, err
		}
		for _, l := range locations {
			if l.Id == c.LocationId && l.IsActive {
				return ordering.DeliverySelection{V: ordering.ShopPickup{LocationId: shared.NonEmptyString(l.Id)}}, nil
			}
		}
		return none, ordering.DeliveryOptionNotFound{OptionId: c.LocationId}
	case ordering.ChosenCourier:
		quotes, err := s.courierQuotes(ctx, q)
		if err != nil {
			return none, err
		}
		for _, quote := range quotes {
			if quote.Id != c.ServiceId {
				continue
			}
			if !quote.Available {
				return none, ordering.DeliveryOptionUnavailable{OptionId: c.ServiceId, Reason: *quote.UnavailableReason}
			}
			return ordering.DeliverySelection{V: ordering.Courier{
				ServiceId:       shared.NonEmptyString(quote.Id),
				ShippingAddress: c.ShippingAddress,
				ShippingFeeNet:  quote.FeeNet,
				ShippingTaxRate: quote.TaxRate,
			}}, nil
		}
		return none, ordering.DeliveryOptionNotFound{OptionId: c.ServiceId}
	default:
		panic(fmt.Sprintf("unknown delivery choice %T", c))
	}
}

func (s *checkoutOptionsService) AvailablePaymentOptions(invoiceApproved, cardEnabled bool) []ordering.PaymentOption {
	card := ordering.PaymentOption{Method: ordering.PayByCard, Available: cardEnabled}
	if !cardEnabled {
		card.UnavailableReason = shared.Ptr("Online card payment coming soon")
	}
	invoice := ordering.PaymentOption{Method: ordering.PayByInvoiceOnAccount, Available: invoiceApproved}
	if !invoiceApproved {
		invoice.UnavailableReason = shared.Ptr("Available only for approved corporate accounts with NetInvoice terms")
	}
	return []ordering.PaymentOption{{Method: ordering.PayByBankTransferQR, Available: true}, card, invoice}
}

// fallbackAccount receives payments in a currency without a configured account.
var fallbackAccount = ordering.BankAccountConfig{
	Iban:          "CZ6508000000192000145399",
	Bic:           shared.Ptr(shared.NonEmptyString("GIBACZPX")),
	AccountHolder: "PrintShop s.r.o.",
}

const defaultInvoiceDueDays = 14

func (s *checkoutOptionsService) GeneratePaymentInstructions(ctx context.Context, number ordering.OrderNumber, method ordering.PaymentMethod,
	grandTotalGross shared.Money, currency shared.Currency, invoiceDueDays *int) (ordering.PaymentInstructions, error) {
	switch method {
	case ordering.PayByBankTransferQR:
		account, err := s.repo.BankAccount(ctx, currency)
		if err != nil {
			return ordering.PaymentInstructions{}, err
		}
		if account == nil {
			account = &fallbackAccount
		}
		return bankTransfer(number, grandTotalGross.Rounded(), currency, account), nil
	case ordering.PayByCard:
		return ordering.PaymentInstructions{V: ordering.CardPending{Message: "Redirect to card payment gateway"}}, nil
	case ordering.PayByInvoiceOnAccount:
		dueDays := defaultInvoiceDueDays
		if invoiceDueDays != nil {
			dueDays = *invoiceDueDays
		}
		return ordering.PaymentInstructions{V: ordering.InvoiceScheduled{
			DueDays: dueDays, InvoiceReference: shared.NonEmptyString(number),
		}}, nil
	default:
		panic("unknown payment method " + string(method))
	}
}

// bankTransfer builds the Czech "QR Platba" payload (Short Payment Descriptor).
func bankTransfer(number ordering.OrderNumber, amount shared.Money, currency shared.Currency, account *ordering.BankAccountConfig) ordering.PaymentInstructions {
	symbol := variableSymbol(number)
	return ordering.PaymentInstructions{V: ordering.BankTransferQR{
		Iban:           account.Iban,
		Bic:            account.Bic,
		AccountHolder:  account.AccountHolder,
		VariableSymbol: symbol,
		Amount:         amount,
		Currency:       currency,
		QrPayload: fmt.Sprintf("SPD*1.0*ACC:%s*AM:%s*CC:%s*X-VS:%s*MSG:Order %s",
			account.Iban, amount, currency, symbol, number),
	}}
}

// variableSymbol is the last ten digits of the order number, the most a bank accepts.
func variableSymbol(number ordering.OrderNumber) shared.NonEmptyString {
	digits := []rune(strings.Map(func(r rune) rune {
		if unicode.IsDigit(r) {
			return r
		}
		return -1
	}, string(number)))
	if len(digits) == 0 {
		return "0"
	}
	return shared.NonEmptyString(digits[max(0, len(digits)-10):])
}

func (s *checkoutOptionsService) ListAllPickupLocations(ctx context.Context) ([]ordering.ShopPickupLocation, error) {
	return s.repo.PickupLocations(ctx)
}

func (s *checkoutOptionsService) UpsertPickupLocation(ctx context.Context, location ordering.ShopPickupLocation) (ordering.ShopPickupLocation, error) {
	return location, s.repo.SavePickupLocation(ctx, location)
}

func (s *checkoutOptionsService) DeletePickupLocation(ctx context.Context, id ordering.DeliveryOptionId) error {
	return s.repo.DeletePickupLocation(ctx, id)
}

func (s *checkoutOptionsService) ListAllCourierOptions(ctx context.Context) ([]ordering.CourierServiceOption, error) {
	return s.repo.AllCourierOptions(ctx)
}

func (s *checkoutOptionsService) UpsertCourierOption(ctx context.Context, option ordering.CourierServiceOption) (ordering.CourierServiceOption, error) {
	return option, s.repo.SaveCourierOption(ctx, option)
}

func (s *checkoutOptionsService) DeleteCourierOption(ctx context.Context, id ordering.DeliveryOptionId, currency shared.Currency) error {
	return s.repo.DeleteCourierOption(ctx, id, currency)
}

func (s *checkoutOptionsService) ListBankAccounts(ctx context.Context) (map[shared.Currency]ordering.BankAccountConfig, error) {
	return s.repo.AllBankAccounts(ctx)
}

func (s *checkoutOptionsService) UpsertBankAccount(ctx context.Context, currency shared.Currency, account ordering.BankAccountConfig) (ordering.BankAccountConfig, error) {
	return account, s.repo.SaveBankAccount(ctx, currency, account)
}
