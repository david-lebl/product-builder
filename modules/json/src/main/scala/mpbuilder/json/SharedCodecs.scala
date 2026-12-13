package mpbuilder.json

import io.circe.*
import io.circe.derivation.ConfiguredCodec
import mpbuilder.json.JsonSupport.*
import mpbuilder.json.JsonSupport.given
import mpbuilder.shared.*

/** Codecs for `modules/shared` opaque types, value objects and enums. */
object SharedCodecs:

  // ── Identifiers ────────────────────────────────────────────────────────────
  given Codec[CategoryId]       = stringOpaque("CategoryId")(CategoryId(_))(_.value)
  given Codec[MaterialId]       = stringOpaque("MaterialId")(MaterialId(_))(_.value)
  given Codec[FinishId]         = stringOpaque("FinishId")(FinishId(_))(_.value)
  given Codec[PrintingMethodId] = stringOpaque("PrintingMethodId")(PrintingMethodId(_))(_.value)
  given Codec[StockFormatId]    = stringOpaque("StockFormatId")(StockFormatId(_))(_.value)
  given Codec[PricelistId]      = stringOpaque("PricelistId")(PricelistId(_))(_.value)
  given Codec[QuoteId]          = stringOpaque("QuoteId")(QuoteId(_))(_.value)
  given Codec[CustomerId]       = stringOpaque("CustomerId")(CustomerId(_))(_.value)
  given Codec[GuestId]          = stringOpaque("GuestId")(GuestId(_))(_.value)
  given Codec[OrderId]          = stringOpaque("OrderId")(OrderId(_))(_.value)
  given Codec[ArtworkId]        = stringOpaque("ArtworkId")(ArtworkId(_))(_.value)
  given Codec[DesignId]         = stringOpaque("DesignId")(DesignId(_))(_.value)
  given Codec[DesignSnapshotId] = stringOpaque("DesignSnapshotId")(DesignSnapshotId(_))(_.value)
  given Codec[DiscountCodeId]   = stringOpaque("DiscountCodeId")(DiscountCodeId(_))(_.value)
  given Codec[JobId]            = stringOpaque("JobId")(JobId(_))(_.value)
  given Codec[EmployeeId]       = stringOpaque("EmployeeId")(EmployeeId(_))(_.value)
  given Codec[MachineId]        = stringOpaque("MachineId")(MachineId(_))(_.value)
  given Codec[ComponentKey]     = stringOpaque("ComponentKey")(ComponentKey(_))(_.value)

  // ── Strings & text ─────────────────────────────────────────────────────────
  given Codec[NonEmptyString] = stringOpaque("NonEmptyString")(NonEmptyString(_))(_.value)
  given Codec[EmailAddress]   = stringOpaque("EmailAddress")(EmailAddress(_))(_.value)
  given Codec[Version]        = stringOpaque("Version")(Version(_))(_.value)

  given Codec[Language] = ConfiguredCodec.derived

  /** `LocalizedString` as `{"En": "...", "Cs": "..."}`. */
  given Codec[LocalizedString] =
    validated("LocalizedString", languageMap[String])(LocalizedString.fromMap)(_.toMap)

  // ── Money & rates ──────────────────────────────────────────────────────────
  given Codec[Money]      = transform(bigDecimalCodec)(Money(_))(_.value)
  given Codec[Percentage] = bigDecimalOpaque("Percentage")(Percentage(_))(_.value)
  given Codec[TaxRate]    = bigDecimalOpaque("TaxRate")(TaxRate(_))(_.value)
  given Codec[Currency]   = ConfiguredCodec.derived

  // ── Measurements ───────────────────────────────────────────────────────────
  given Codec[PositiveMm]    = bigDecimalOpaque("PositiveMm")(PositiveMm(_))(_.value)
  given Codec[NonNegativeMm] = bigDecimalOpaque("NonNegativeMm")(NonNegativeMm(_))(_.value)
  given Codec[SquareMeters]  = bigDecimalOpaque("SquareMeters")(SquareMeters(_))(_.value)
  given Codec[Grams]         = bigDecimalOpaque("Grams")(Grams(_))(_.value)
  given Codec[PaperWeight]   = intOpaque("PaperWeight")(PaperWeight(_))(_.gsm)
  given Codec[Quantity]      = intOpaque("Quantity")(Quantity(_))(_.value)
  given Codec[VersionCount]  = intOpaque("VersionCount")(VersionCount(_))(_.value)

  // ── Shared enums ───────────────────────────────────────────────────────────
  given Codec[ManufacturingSpeed] = ConfiguredCodec.derived
  given Codec[CustomerTier]       = ConfiguredCodec.derived
  given Codec[CustomerSegment]    = ConfiguredCodec.derived
  given Codec[Shopper]            = ConfiguredCodec.derived

  given Codec[Address]     = ConfiguredCodec.derived
  given Codec[Dimension3D] = ConfiguredCodec.derived
  given Codec[Price]       = ConfiguredCodec.derived

  given Codec[Dimension2D] = ConfiguredCodec.derived

  // ── Blobs & verified files ─────────────────────────────────────────────────
  given Codec[BlobKey] =
    stringOpaque("BlobKey")(raw => Validation.fromEither(BlobKey(raw).left.map(_.message)))(_.value)
  given Codec[MediaType]    = stringOpaque("MediaType")(raw => Validation.fromEither(MediaType(raw)))(_.value)
  given Codec[Sha256Digest] = stringOpaque("Sha256Digest")(Sha256Digest(_))(_.value)

  /** A byte count. */
  given Codec[ByteSize] =
    validated("ByteSize", longCodec)(n =>
      if n >= 0 then Validation.succeed(ByteSize.fromBytes(n)) else Validation.fail(s"Negative byte size: $n")
    )(_.toBytes)

  /** By its stable id (`pdf`, `png`, ...). */
  given Codec[FileFormat] =
    stringOpaque("FileFormat")(raw => Validation.fromOptionWith(s"Unknown file format '$raw'")(FileFormat.fromId(raw)))(
      _.id
    )

  /** By its HTTP verb (`PUT`, `POST`). */
  given Codec[TransferMethod] =
    stringOpaque("TransferMethod")(raw =>
      Validation.fromOptionWith(s"Unknown transfer method '$raw'")(TransferMethod.values.find(_.verb == raw))
    )(_.verb)
  given Codec[PresignedRequest] = ConfiguredCodec.derived
  given Codec[ContentRejection] = ConfiguredCodec.derived
  given Codec[VerifiedContent]  = ConfiguredCodec.derived

  // ── Maps keyed by identifiers / enums (JSON objects rather than key-value arrays) ──
  given categoryIdMap[V: Encoder: Decoder]: Codec[Map[CategoryId, V]] = keyedMap("CategoryId")(CategoryId(_))(_.value)
  given materialIdMap[V: Encoder: Decoder]: Codec[Map[MaterialId, V]] = keyedMap("MaterialId")(MaterialId(_))(_.value)
  given finishIdMap[V: Encoder: Decoder]: Codec[Map[FinishId, V]]     = keyedMap("FinishId")(FinishId(_))(_.value)
  given printingMethodIdMap[V: Encoder: Decoder]: Codec[Map[PrintingMethodId, V]] =
    keyedMap("PrintingMethodId")(PrintingMethodId(_))(_.value)
  given componentKeyMap[V: Encoder: Decoder]: Codec[Map[ComponentKey, V]] =
    keyedMap("ComponentKey")(ComponentKey(_))(_.value)
  given customerIdMap[V: Encoder: Decoder]: Codec[Map[CustomerId, V]] = keyedMap("CustomerId")(CustomerId(_))(_.value)
  given languageMap[V: Encoder: Decoder]: Codec[Map[Language, V]]     =
    keyedMap("Language")(enumKey("Language", Language.values))(_.toString)
  given currencyMap[V: Encoder: Decoder]: Codec[Map[Currency, V]] =
    keyedMap("Currency")(enumKey("Currency", Currency.values))(_.toString)
  given speedMap[V: Encoder: Decoder]: Codec[Map[ManufacturingSpeed, V]] =
    keyedMap("ManufacturingSpeed")(enumKey("ManufacturingSpeed", ManufacturingSpeed.values))(_.toString)
  given tierMap[V: Encoder: Decoder]: Codec[Map[CustomerTier, V]] =
    keyedMap("CustomerTier")(enumKey("CustomerTier", CustomerTier.values))(_.toString)
