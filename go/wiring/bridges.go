package wiring

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"time"

	"mpbuilder/modules/customers"
	"mpbuilder/modules/identity"
	"mpbuilder/modules/manufacturing"
	"mpbuilder/modules/notifications"
	"mpbuilder/modules/pricing"
	"mpbuilder/shared"
)

// shopFloorCapacity lets the prices of fast turnarounds follow the current load of the shop floor.
func shopFloorCapacity(service manufacturing.Service, busy []pricing.BusyPeriodMultiplier) pricing.Capacity {
	return func(ctx context.Context) (pricing.DynamicPricingContext, error) {
		load := pricing.DefaultPricingContext()
		snapshot, err := service.CurrentCapacity(ctx)
		if err != nil {
			return load, err
		}
		load.GlobalUtilisation, load.BusyPeriods = snapshot.GlobalUtilisation, busy
		return load, nil
	}
}

// customerAccounts lets customers sign in with the data of their customer account.
func customerAccounts(service customers.Service) identity.AccountLookup {
	return func(ctx context.Context, identifier identity.LoginIdentifier) (*identity.ResolvedAccount, error) {
		view, err := service.FindByIdentifier(ctx, customerIdentifier(identifier))
		if _, unknown := errors.AsType[customers.Error](err); unknown {
			return nil, nil
		}
		if err != nil {
			return nil, err
		}
		name := shared.NonEmptyString(view.Contact.FullName())
		if view.Company != nil {
			name = view.Company.LegalName
		}
		account := &identity.ResolvedAccount{
			Principal: identity.Principal{V: identity.Customer{
				CustomerId: view.Id, DisplayName: name, Email: view.Contact.Email,
			}},
			IsActive: view.Status == customers.Active,
		}
		if !account.IsActive {
			account.InactiveReason = fmt.Sprintf("Customer account is %s", view.Status)
		}
		return account, nil
	}
}

func customerIdentifier(identifier identity.LoginIdentifier) customers.Identifier {
	switch i := identifier.V.(type) {
	case identity.Email:
		return customers.Identifier{V: customers.Email{Email: i.Email}}
	case identity.CompanyRegNo:
		return customers.Identifier{V: customers.CompanyRegNo{RegistrationNumber: i.RegistrationNumber}}
	case identity.VatId:
		return customers.Identifier{V: customers.VatId{VatId: i.VatId}}
	default:
		panic(fmt.Sprintf("unknown login identifier %T", i))
	}
}

// otpByMail sends sign-in codes past the outbox, so that no code is stored and no expired one is sent again.
func otpByMail(renderer notifications.Renderer, sender notifications.Sender) identity.OtpDelivery {
	return func(ctx context.Context, m identity.OtpMessage) {
		recipient := notifications.Recipient{
			Name:     string(identity.PrincipalName(m.Principal)),
			Language: m.Language,
			Address:  notifications.EmailTo(identity.PrincipalEmail(m.Principal)),
		}
		message, err := renderer.Render(notifications.Content{V: notifications.LoginOtp{
			Code: string(m.Code), ExpiresInMinutes: max(1, int(m.Ttl/time.Minute)),
		}}, recipient)
		if err == nil {
			err = sender.Send(ctx, notifications.OutboundNotification{
				Id:        notifications.Id(fmt.Sprintf("otp/%s/email", m.ChallengeId)),
				Kind:      notifications.KindLoginOtp,
				Recipient: recipient,
				Message:   message,
			})
		}
		if err != nil {
			slog.ErrorContext(ctx, "sign-in code not delivered", "to", recipient.Address.V.Raw(), "error", err)
		}
	}
}
