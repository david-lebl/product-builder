// Package ordering is the public API of the ordering context: carts, checkout options, orders and their lifecycle.
package ordering

import (
	"errors"
	"regexp"
	"strings"

	"mpbuilder/wire"
)

type OrderLineId string

func NewOrderLineId(raw string) (OrderLineId, error) {
	return wire.NonBlank[OrderLineId]("OrderLineId", raw)
}

func (x *OrderLineId) UnmarshalText(b []byte) error {
	return wire.DecodeText(x, "OrderLineId", b, NewOrderLineId)
}

type OrderNumber string

func NewOrderNumber(raw string) (OrderNumber, error) {
	return wire.NonBlank[OrderNumber]("OrderNumber", raw)
}

func (x *OrderNumber) UnmarshalText(b []byte) error {
	return wire.DecodeText(x, "OrderNumber", b, NewOrderNumber)
}

type DeliveryOptionId string

func NewDeliveryOptionId(raw string) (DeliveryOptionId, error) {
	return wire.NonBlank[DeliveryOptionId]("DeliveryOptionId", raw)
}

func (x *DeliveryOptionId) UnmarshalText(b []byte) error {
	return wire.DecodeText(x, "DeliveryOptionId", b, NewDeliveryOptionId)
}

// OrderAccessKey is the secret behind a guest order's e-mailed link: whoever holds it can follow that one order and
// supply its artwork. It is a bearer credential, so do not log it. Customers' orders have none.
type OrderAccessKey string

var accessKeyPattern = regexp.MustCompile(`^[A-Za-z0-9_-]{16,128}$`)

func NewOrderAccessKey(raw string) (OrderAccessKey, error) {
	key := strings.TrimSpace(raw)
	if !accessKeyPattern.MatchString(key) {
		return "", errors.New("OrderAccessKey must be 16-128 URL-safe characters")
	}
	return OrderAccessKey(key), nil
}

func (x *OrderAccessKey) UnmarshalText(b []byte) error {
	return wire.DecodeText(x, "OrderAccessKey", b, NewOrderAccessKey)
}
