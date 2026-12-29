package customers

import (
	"context"

	"mpbuilder/shared"
)

type Registered struct {
	CustomerId shared.CustomerId
	Segment    shared.CustomerSegment
	Tier       shared.CustomerTier
	At         shared.Instant
}

type Approved struct {
	CustomerId shared.CustomerId
	At         shared.Instant
}

type TierChanged struct {
	CustomerId   shared.CustomerId
	PreviousTier shared.CustomerTier
	NewTier      shared.CustomerTier
	At           shared.Instant
}

func (e Registered) OccurredAt() shared.Instant  { return e.At }
func (e Approved) OccurredAt() shared.Instant    { return e.At }
func (e TierChanged) OccurredAt() shared.Instant { return e.At }

// Service is the public API of the customers context. Refusals are [Error]s. Returned views are shared and must not be
// modified. The zero Actor, like a nil by, means the system.
type Service interface {
	// Register activates an individual at once; a company waits for approval.
	Register(ctx context.Context, cmd RegisterCmd) (*View, error)
	GetById(ctx context.Context, id shared.CustomerId) (*View, error)
	FindByIdentifier(ctx context.Context, identifier Identifier) (*View, error)
	// ListCustomers sorts the newest first.
	ListCustomers(ctx context.Context, filter Filter) ([]*View, error)
	// Approve activates a pending or suspended customer.
	Approve(ctx context.Context, id shared.CustomerId, actor Actor) (*View, error)
	// Suspend blocks an active customer and revokes its invoice terms.
	Suspend(ctx context.Context, id shared.CustomerId, reason shared.NonEmptyString, by *Employee) (*View, error)
	// Deactivate closes an account for good and revokes its invoice terms.
	Deactivate(ctx context.Context, id shared.CustomerId, reason shared.NonEmptyString, by *Employee) (*View, error)
	ChangeTier(ctx context.Context, id shared.CustomerId, tier shared.CustomerTier, actor Actor) (*View, error)
	GrantPaymentTerms(ctx context.Context, id shared.CustomerId, terms PaymentTerms, actor Actor) (*View, error)
	UpdateProfile(ctx context.Context, cmd UpdateProfileCmd) (*View, error)
	UpdateAddresses(ctx context.Context, cmd UpdateAddressesCmd) (*View, error)
	AddNote(ctx context.Context, id shared.CustomerId, text shared.NonEmptyString, by *Employee) (*View, error)
}
