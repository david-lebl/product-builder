package mpbuilder.json.schema

import sttp.tapir.Schema
import mpbuilder.json.schema.SchemaSupport.*
import mpbuilder.json.schema.SchemaSupport.given
import mpbuilder.shared.*

/** OpenAPI schemas for `modules/shared` opaque types, value objects and enums. */
object SharedSchemas:
  export SchemaSupport.given

  // ── Identifiers ────────────────────────────────────────────────────────────
  given Schema[CategoryId]       = stringOpaque("CategoryId")
  given Schema[MaterialId]       = stringOpaque("MaterialId")
  given Schema[FinishId]         = stringOpaque("FinishId")
  given Schema[PrintingMethodId] = stringOpaque("PrintingMethodId")
  given Schema[StockFormatId]    = stringOpaque("StockFormatId")
  given Schema[PricelistId]      = stringOpaque("PricelistId")
  given Schema[QuoteId]          = stringOpaque("QuoteId")
  given Schema[CustomerId]       = stringOpaque("CustomerId")
  given Schema[GuestId]          = stringOpaque("GuestId")
  given Schema[OrderId]          = stringOpaque("OrderId")
  given Schema[ArtworkId]        = stringOpaque("ArtworkId")
  given Schema[DesignId]         = stringOpaque("DesignId")
  given Schema[DesignSnapshotId] = stringOpaque("DesignSnapshotId")
  given Schema[DiscountCodeId]   = stringOpaque("DiscountCodeId")
  given Schema[JobId]            = stringOpaque("JobId")
  given Schema[EmployeeId]       = stringOpaque("EmployeeId")
  given Schema[MachineId]        = stringOpaque("MachineId")
  given Schema[ComponentKey]     = stringOpaque("ComponentKey")

  // ── Strings & text ─────────────────────────────────────────────────────────
  given Schema[NonEmptyString] = stringOpaque("NonEmptyString")
  given Schema[EmailAddress]   = stringOpaque("EmailAddress")
  given Schema[Version]        = stringOpaque("Version")

  given Schema[Language] = enumByName("Language", Language.values)

  /** `LocalizedString` as `{"En": "...", "Cs": "..."}`. */
  given Schema[LocalizedString] =
    languageMap[String].as[LocalizedString].name(Schema.SName("LocalizedString"))

  // ── Money & rates ──────────────────────────────────────────────────────────
  given Schema[BigDecimal] = decimalString
  given Schema[Money]      = bigDecimalOpaque("Money")
  given Schema[Percentage] = bigDecimalOpaque("Percentage")
  given Schema[TaxRate]    = bigDecimalOpaque("TaxRate")
  given Schema[Currency]   = enumByName("Currency", Currency.values)

  // ── Measurements ───────────────────────────────────────────────────────────
  given Schema[PositiveMm]    = bigDecimalOpaque("PositiveMm")
  given Schema[NonNegativeMm] = bigDecimalOpaque("NonNegativeMm")
  given Schema[SquareMeters]  = bigDecimalOpaque("SquareMeters")
  given Schema[Grams]         = bigDecimalOpaque("Grams")
  given Schema[PaperWeight]   = intOpaque("PaperWeight")
  given Schema[Quantity]      = intOpaque("Quantity")
  given Schema[VersionCount]  = intOpaque("VersionCount")

  // ── Shared enums ───────────────────────────────────────────────────────────
  given Schema[ManufacturingSpeed] = enumByName("ManufacturingSpeed", ManufacturingSpeed.values)
  given Schema[CustomerTier]       = enumByName("CustomerTier", CustomerTier.values)
  given Schema[CustomerSegment]    = enumByName("CustomerSegment", CustomerSegment.values)
  given Schema[Shopper]            = Schema.derived

  given Schema[Address]     = Schema.derived
  given Schema[Dimension2D] = Schema.derived

  // ── Blobs & verified files ─────────────────────────────────────────────────
  given Schema[BlobKey]      = stringOpaque("BlobKey")
  given Schema[MediaType]    = stringOpaque("MediaType")
  given Schema[Sha256Digest] = stringOpaque("Sha256Digest")
  given Schema[ByteSize]     = Schema.schemaForLong.as[ByteSize].name(Schema.SName("ByteSize"))

  /** By its stable id (`pdf`, `png`, ...). */
  given Schema[FileFormat] =
    Schema
      .string[FileFormat]
      .name(Schema.SName("FileFormat"))
      .validate(sttp.tapir.Validator.enumeration(FileFormat.values.toList, v => Some(v.id)))

  /** By its HTTP verb (`PUT`, `POST`). */
  given Schema[TransferMethod] =
    Schema
      .string[TransferMethod]
      .name(Schema.SName("TransferMethod"))
      .validate(sttp.tapir.Validator.enumeration(TransferMethod.values.toList, v => Some(v.verb)))

  given Schema[PresignedRequest] = Schema.derived
  given Schema[ContentRejection] = Schema.derived
  given Schema[VerifiedContent]  = Schema.derived

  // ── Maps keyed by identifiers / enums ──────────────────────────────────────
  given categoryIdMap[V: Schema]: Schema[Map[CategoryId, V]]             = keyedMap(_.value)
  given materialIdMap[V: Schema]: Schema[Map[MaterialId, V]]             = keyedMap(_.value)
  given finishIdMap[V: Schema]: Schema[Map[FinishId, V]]                 = keyedMap(_.value)
  given printingMethodIdMap[V: Schema]: Schema[Map[PrintingMethodId, V]] = keyedMap(_.value)
  given componentKeyMap[V: Schema]: Schema[Map[ComponentKey, V]]         = keyedMap(_.value)
  given customerIdMap[V: Schema]: Schema[Map[CustomerId, V]]             = keyedMap(_.value)
  given languageMap[V: Schema]: Schema[Map[Language, V]]                 = keyedMap(_.toString)
  given currencyMap[V: Schema]: Schema[Map[Currency, V]]                 = keyedMap(_.toString)
  given speedMap[V: Schema]: Schema[Map[ManufacturingSpeed, V]]          = keyedMap(_.toString)
  given tierMap[V: Schema]: Schema[Map[CustomerTier, V]]                 = keyedMap(_.toString)
