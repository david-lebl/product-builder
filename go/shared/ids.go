package shared

import "mpbuilder/wire"

// Identifiers are trimmed, non-blank strings. New<T> validates; a plain conversion is the unchecked constructor for
// trusted values.

type CategoryId string

func NewCategoryId(raw string) (CategoryId, error) {
	return wire.NonBlank[CategoryId]("CategoryId", raw)
}

func (x *CategoryId) UnmarshalText(b []byte) error {
	return wire.DecodeText(x, "CategoryId", b, NewCategoryId)
}

type MaterialId string

func NewMaterialId(raw string) (MaterialId, error) {
	return wire.NonBlank[MaterialId]("MaterialId", raw)
}

func (x *MaterialId) UnmarshalText(b []byte) error {
	return wire.DecodeText(x, "MaterialId", b, NewMaterialId)
}

type FinishId string

func NewFinishId(raw string) (FinishId, error) { return wire.NonBlank[FinishId]("FinishId", raw) }

func (x *FinishId) UnmarshalText(b []byte) error {
	return wire.DecodeText(x, "FinishId", b, NewFinishId)
}

type PrintingMethodId string

func NewPrintingMethodId(raw string) (PrintingMethodId, error) {
	return wire.NonBlank[PrintingMethodId]("PrintingMethodId", raw)
}

func (x *PrintingMethodId) UnmarshalText(b []byte) error {
	return wire.DecodeText(x, "PrintingMethodId", b, NewPrintingMethodId)
}

type StockFormatId string

func NewStockFormatId(raw string) (StockFormatId, error) {
	return wire.NonBlank[StockFormatId]("StockFormatId", raw)
}

func (x *StockFormatId) UnmarshalText(b []byte) error {
	return wire.DecodeText(x, "StockFormatId", b, NewStockFormatId)
}

type PricelistId string

func NewPricelistId(raw string) (PricelistId, error) {
	return wire.NonBlank[PricelistId]("PricelistId", raw)
}

func (x *PricelistId) UnmarshalText(b []byte) error {
	return wire.DecodeText(x, "PricelistId", b, NewPricelistId)
}

type QuoteId string

func NewQuoteId(raw string) (QuoteId, error) { return wire.NonBlank[QuoteId]("QuoteId", raw) }

func (x *QuoteId) UnmarshalText(b []byte) error { return wire.DecodeText(x, "QuoteId", b, NewQuoteId) }

type CustomerId string

func NewCustomerId(raw string) (CustomerId, error) {
	return wire.NonBlank[CustomerId]("CustomerId", raw)
}

func (x *CustomerId) UnmarshalText(b []byte) error {
	return wire.DecodeText(x, "CustomerId", b, NewCustomerId)
}

// GuestId identifies an anonymous storefront visitor, issued by identity with a guest session (not a secret).
type GuestId string

func NewGuestId(raw string) (GuestId, error) { return wire.NonBlank[GuestId]("GuestId", raw) }

func (x *GuestId) UnmarshalText(b []byte) error { return wire.DecodeText(x, "GuestId", b, NewGuestId) }

type OrderId string

func NewOrderId(raw string) (OrderId, error) { return wire.NonBlank[OrderId]("OrderId", raw) }

func (x *OrderId) UnmarshalText(b []byte) error { return wire.DecodeText(x, "OrderId", b, NewOrderId) }

type ArtworkId string

func NewArtworkId(raw string) (ArtworkId, error) { return wire.NonBlank[ArtworkId]("ArtworkId", raw) }

func (x *ArtworkId) UnmarshalText(b []byte) error {
	return wire.DecodeText(x, "ArtworkId", b, NewArtworkId)
}

// DesignId identifies a customer design project (owned by design, referenced by cart and order lines).
type DesignId string

func NewDesignId(raw string) (DesignId, error) { return wire.NonBlank[DesignId]("DesignId", raw) }

func (x *DesignId) UnmarshalText(b []byte) error {
	return wire.DecodeText(x, "DesignId", b, NewDesignId)
}

// DesignSnapshotId identifies an immutable design snapshot frozen at checkout.
type DesignSnapshotId string

func NewDesignSnapshotId(raw string) (DesignSnapshotId, error) {
	return wire.NonBlank[DesignSnapshotId]("DesignSnapshotId", raw)
}

func (x *DesignSnapshotId) UnmarshalText(b []byte) error {
	return wire.DecodeText(x, "DesignSnapshotId", b, NewDesignSnapshotId)
}

type DiscountCodeId string

func NewDiscountCodeId(raw string) (DiscountCodeId, error) {
	return wire.NonBlank[DiscountCodeId]("DiscountCodeId", raw)
}

func (x *DiscountCodeId) UnmarshalText(b []byte) error {
	return wire.DecodeText(x, "DiscountCodeId", b, NewDiscountCodeId)
}

type JobId string

func NewJobId(raw string) (JobId, error) { return wire.NonBlank[JobId]("JobId", raw) }

func (x *JobId) UnmarshalText(b []byte) error { return wire.DecodeText(x, "JobId", b, NewJobId) }

type EmployeeId string

func NewEmployeeId(raw string) (EmployeeId, error) {
	return wire.NonBlank[EmployeeId]("EmployeeId", raw)
}

func (x *EmployeeId) UnmarshalText(b []byte) error {
	return wire.DecodeText(x, "EmployeeId", b, NewEmployeeId)
}

type MachineId string

func NewMachineId(raw string) (MachineId, error) { return wire.NonBlank[MachineId]("MachineId", raw) }

func (x *MachineId) UnmarshalText(b []byte) error {
	return wire.DecodeText(x, "MachineId", b, NewMachineId)
}

// ComponentKey identifies a physical part of a product (cover, body, stand, …).
type ComponentKey string

func NewComponentKey(raw string) (ComponentKey, error) {
	return wire.NonBlank[ComponentKey]("ComponentKey", raw)
}

func (x *ComponentKey) UnmarshalText(b []byte) error {
	return wire.DecodeText(x, "ComponentKey", b, NewComponentKey)
}

const (
	ComponentMain       ComponentKey = "main"
	ComponentCover      ComponentKey = "cover"
	ComponentBody       ComponentKey = "body"
	ComponentStand      ComponentKey = "stand"
	ComponentInsert     ComponentKey = "insert"
	ComponentBoxBase    ComponentKey = "box-base"
	ComponentBoxLid     ComponentKey = "box-lid"
	ComponentFrontPrint ComponentKey = "front-print"
	ComponentBackPrint  ComponentKey = "back-print"
)
