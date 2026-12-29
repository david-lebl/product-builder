package shared_test

import (
	"testing"

	. "mpbuilder/shared"
	"mpbuilder/testkit"
)

func TestFixtures(t *testing.T) {
	testkit.RoundTrips(t, "shared", map[string]testkit.Codec{
		"Address": testkit.Of[Address](), "ArtworkId": testkit.Of[ArtworkId](), "BigDecimal": testkit.Of[Decimal](),
		"BlobKey": testkit.Of[BlobKey](), "ByteSize": testkit.Of[ByteSize](), "CategoryId": testkit.Of[CategoryId](),
		"ComponentKey": testkit.Of[ComponentKey](), "ContentRejection": testkit.Of[ContentRejection](),
		"Currency": testkit.Of[Currency](), "CustomerId": testkit.Of[CustomerId](),
		"CustomerSegment": testkit.Of[CustomerSegment](), "CustomerTier": testkit.Of[CustomerTier](),
		"DesignId": testkit.Of[DesignId](), "DesignSnapshotId": testkit.Of[DesignSnapshotId](),
		"Dimension2D": testkit.Of[Dimension2D](), "DiscountCodeId": testkit.Of[DiscountCodeId](),
		"EmailAddress": testkit.Of[EmailAddress](), "EmployeeId": testkit.Of[EmployeeId](),
		"FileFormat": testkit.Of[FileFormat](), "FinishId": testkit.Of[FinishId](), "Grams": testkit.Of[Grams](),
		"GuestId": testkit.Of[GuestId](), "JobId": testkit.Of[JobId](), "Language": testkit.Of[Language](),
		"LocalizedString": testkit.Of[LocalizedString](), "MachineId": testkit.Of[MachineId](),
		"ManufacturingSpeed": testkit.Of[ManufacturingSpeed](), "MaterialId": testkit.Of[MaterialId](),
		"MediaType": testkit.Of[MediaType](), "Money": testkit.Of[Money](),
		"NonEmptyString": testkit.Of[NonEmptyString](), "NonNegativeMm": testkit.Of[NonNegativeMm](),
		"OrderId": testkit.Of[OrderId](), "PaperWeight": testkit.Of[PaperWeight](),
		"Percentage": testkit.Of[Percentage](), "PositiveMm": testkit.Of[PositiveMm](),
		"PresignedRequest": testkit.Of[PresignedRequest](), "PricelistId": testkit.Of[PricelistId](),
		"PrintingMethodId": testkit.Of[PrintingMethodId](), "Quantity": testkit.Of[Quantity](),
		"QuoteId": testkit.Of[QuoteId](), "Sha256Digest": testkit.Of[Sha256Digest](),
		"Shopper": testkit.Of[Shopper](), "SquareMeters": testkit.Of[SquareMeters](),
		"StockFormatId": testkit.Of[StockFormatId](), "TaxRate": testkit.Of[TaxRate](),
		"TransferMethod": testkit.Of[TransferMethod](), "VerifiedContent": testkit.Of[VerifiedContent](),
		"Version": testkit.Of[Version](), "VersionCount": testkit.Of[VersionCount](),
	})
}

func TestContentRejectionMessages(t *testing.T) {
	testkit.Messages[ContentRejectionCase](t, "shared/ContentRejection.messages.json")
}
