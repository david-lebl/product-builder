package mpbuilder.json

import com.github.plokhotnyuk.jsoniter_scala.core.{JsonKeyCodec, JsonValueCodec}
import mpbuilder.json.JsonSupport.*
import mpbuilder.json.JsonSupport.given
import mpbuilder.shared.*

/** Codecs for `modules/shared` opaque types, value objects and enums. */
object SharedCodecs:

  // ── Identifiers ────────────────────────────────────────────────────────────
  given JsonValueCodec[CategoryId]       = stringOpaque("CategoryId")(CategoryId(_))(_.value)
  given JsonValueCodec[MaterialId]       = stringOpaque("MaterialId")(MaterialId(_))(_.value)
  given JsonValueCodec[FinishId]         = stringOpaque("FinishId")(FinishId(_))(_.value)
  given JsonValueCodec[PrintingMethodId] = stringOpaque("PrintingMethodId")(PrintingMethodId(_))(_.value)
  given JsonValueCodec[StockFormatId]    = stringOpaque("StockFormatId")(StockFormatId(_))(_.value)
  given JsonValueCodec[PricelistId]      = stringOpaque("PricelistId")(PricelistId(_))(_.value)
  given JsonValueCodec[QuoteId]          = stringOpaque("QuoteId")(QuoteId(_))(_.value)
  given JsonValueCodec[CustomerId]       = stringOpaque("CustomerId")(CustomerId(_))(_.value)
  given JsonValueCodec[GuestId]          = stringOpaque("GuestId")(GuestId(_))(_.value)
  given JsonValueCodec[OrderId]          = stringOpaque("OrderId")(OrderId(_))(_.value)
  given JsonValueCodec[ArtworkId]        = stringOpaque("ArtworkId")(ArtworkId(_))(_.value)
  given JsonValueCodec[DesignId]         = stringOpaque("DesignId")(DesignId(_))(_.value)
  given JsonValueCodec[DesignSnapshotId] = stringOpaque("DesignSnapshotId")(DesignSnapshotId(_))(_.value)
  given JsonValueCodec[DiscountCodeId]   = stringOpaque("DiscountCodeId")(DiscountCodeId(_))(_.value)
  given JsonValueCodec[JobId]            = stringOpaque("JobId")(JobId(_))(_.value)
  given JsonValueCodec[EmployeeId]       = stringOpaque("EmployeeId")(EmployeeId(_))(_.value)
  given JsonValueCodec[MachineId]        = stringOpaque("MachineId")(MachineId(_))(_.value)
  given JsonValueCodec[ComponentKey]     = stringOpaque("ComponentKey")(ComponentKey(_))(_.value)

  // ── Strings & text ─────────────────────────────────────────────────────────
  given JsonValueCodec[NonEmptyString] = stringOpaque("NonEmptyString")(NonEmptyString(_))(_.value)
  given JsonValueCodec[EmailAddress]   = stringOpaque("EmailAddress")(EmailAddress(_))(_.value)
  given JsonValueCodec[Version]        = stringOpaque("Version")(Version(_))(_.value)

  given JsonValueCodec[Language] = derived

  // ── Map keys (JSON objects rather than key-value arrays) ───────────────────
  given JsonKeyCodec[CategoryId]         = validatedKey("CategoryId")(CategoryId(_))(_.value)
  given JsonKeyCodec[MaterialId]         = validatedKey("MaterialId")(MaterialId(_))(_.value)
  given JsonKeyCodec[FinishId]           = validatedKey("FinishId")(FinishId(_))(_.value)
  given JsonKeyCodec[PrintingMethodId]   = validatedKey("PrintingMethodId")(PrintingMethodId(_))(_.value)
  given JsonKeyCodec[ComponentKey]       = validatedKey("ComponentKey")(ComponentKey(_))(_.value)
  given JsonKeyCodec[CustomerId]         = validatedKey("CustomerId")(CustomerId(_))(_.value)
  given JsonKeyCodec[Language]           = enumKeyCodec("Language", Language.values)
  given JsonKeyCodec[Currency]           = enumKeyCodec("Currency", Currency.values)
  given JsonKeyCodec[ManufacturingSpeed] = enumKeyCodec("ManufacturingSpeed", ManufacturingSpeed.values)
  given JsonKeyCodec[CustomerTier]       = enumKeyCodec("CustomerTier", CustomerTier.values)

  /** `LocalizedString` as `{"En": "...", "Cs": "..."}`. */
  given JsonValueCodec[LocalizedString] =
    validated("LocalizedString", keyedMapCodec[Language, String](using summon[JsonKeyCodec[Language]], stringCodec))(
      LocalizedString.fromMap
    )(_.toMap)

  // ── Money & rates ──────────────────────────────────────────────────────────
  given JsonValueCodec[Money]      = transform(bigDecimalCodec)(Money(_))(_.value)
  given JsonValueCodec[Percentage] = bigDecimalOpaque("Percentage")(Percentage(_))(_.value)
  given JsonValueCodec[TaxRate]    = bigDecimalOpaque("TaxRate")(TaxRate(_))(_.value)
  given JsonValueCodec[Currency]   = derived

  // ── Measurements ───────────────────────────────────────────────────────────
  given JsonValueCodec[PositiveMm]    = bigDecimalOpaque("PositiveMm")(PositiveMm(_))(_.value)
  given JsonValueCodec[NonNegativeMm] = bigDecimalOpaque("NonNegativeMm")(NonNegativeMm(_))(_.value)
  given JsonValueCodec[SquareMeters]  = bigDecimalOpaque("SquareMeters")(SquareMeters(_))(_.value)
  given JsonValueCodec[Grams]         = bigDecimalOpaque("Grams")(Grams(_))(_.value)
  given JsonValueCodec[PaperWeight]   = intOpaque("PaperWeight")(PaperWeight(_))(_.gsm)
  given JsonValueCodec[Quantity]      = intOpaque("Quantity")(Quantity(_))(_.value)
  given JsonValueCodec[VersionCount]  = intOpaque("VersionCount")(VersionCount(_))(_.value)

  // ── Shared enums ───────────────────────────────────────────────────────────
  given JsonValueCodec[ManufacturingSpeed] = derived
  given JsonValueCodec[CustomerTier]       = derived
  given JsonValueCodec[CustomerSegment]    = derived
  given JsonValueCodec[Shopper]            = derived

  given JsonValueCodec[Address]     = derived
  given JsonValueCodec[Dimension3D] = derived
  given JsonValueCodec[Price]       = derived

  given JsonValueCodec[Dimension2D] = derived

  // ── Blobs & verified files ─────────────────────────────────────────────────
  given JsonValueCodec[BlobKey] =
    stringOpaque("BlobKey")(raw => Validation.fromEither(BlobKey(raw).left.map(_.message)))(_.value)
  given JsonValueCodec[MediaType]    = stringOpaque("MediaType")(raw => Validation.fromEither(MediaType(raw)))(_.value)
  given JsonValueCodec[Sha256Digest] = stringOpaque("Sha256Digest")(Sha256Digest(_))(_.value)

  /** A byte count. */
  given JsonValueCodec[ByteSize] =
    validated("ByteSize", longCodec)(n =>
      if n >= 0 then Validation.succeed(ByteSize.fromBytes(n)) else Validation.fail(s"Negative byte size: $n")
    )(_.toBytes)

  /** By its stable id (`pdf`, `png`, ...). */
  given JsonValueCodec[FileFormat] =
    stringOpaque("FileFormat")(raw => Validation.fromOptionWith(s"Unknown file format '$raw'")(FileFormat.fromId(raw)))(
      _.id
    )

  /** By its HTTP verb (`PUT`, `POST`). */
  given JsonValueCodec[TransferMethod] =
    stringOpaque("TransferMethod")(raw =>
      Validation.fromOptionWith(s"Unknown transfer method '$raw'")(TransferMethod.values.find(_.verb == raw))
    )(_.verb)
  given JsonValueCodec[PresignedRequest] = derived
  given JsonValueCodec[ContentRejection] = derived
  given JsonValueCodec[VerifiedContent]  = derived
