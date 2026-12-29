package mpbuilder.platform
package db

import com.github.plokhotnyuk.jsoniter_scala.core.{JsonReaderException, JsonValueCodec, readFromString, writeToString}
import mpbuilder.shared.*
import skunk.Codec
import skunk.codec.all.*
import skunk.data.{Arr, Type}

import java.time.{Instant, ZoneOffset}

/** Single-column Skunk `Codec`s for domain value types, so row case classes can compose them directly.
  *
  * Reads go through the same validating smart constructors as the JSON codecs: a value that violates
  * a domain invariant can only come from a corrupt row, so it fails loudly (a defect) rather than
  * leaking an invalid value into the domain.
  */
object SqlColumns:

  private def corrupt(typeName: String, raw: Any, errors: Iterable[String]): Nothing =
    throw new IllegalStateException(s"Corrupt $typeName column value '$raw': ${errors.mkString("; ")}")

  /** Unwraps a smart-constructor result for a value read from a (trusted) row; a failure is a defect. */
  def decoded[A](typeName: String, v: Validation[String, A]): A =
    v.fold(errs => corrupt(typeName, "", errs.toList), identity)

  private def via[R, A](base: Codec[R], typeName: String)(decode: R => Validation[String, A])(
      encode: A => R
  ): Codec[A] =
    base.imap(raw => decode(raw).fold(errs => corrupt(typeName, raw, errs.toList), identity))(encode)

  /** A `TEXT` column decoded through a validating constructor. */
  def text[A](typeName: String)(decode: String => Validation[String, A])(encode: A => String): Codec[A] =
    via(skunk.codec.all.text, typeName)(decode)(encode)

  /** A `NUMERIC` column decoded through a validating constructor. */
  def numeric[A](typeName: String)(decode: BigDecimal => Validation[String, A])(encode: A => BigDecimal): Codec[A] =
    via(skunk.codec.all.numeric, typeName)(decode)(encode)

  /** An `INT` column decoded through a validating constructor. */
  def int[A](typeName: String)(decode: Int => Validation[String, A])(encode: A => Int): Codec[A] =
    via(skunk.codec.all.int4, typeName)(decode)(encode)

  /** A singleton-case Scala 3 enum stored as its case name (`TEXT`). */
  def enumName[E <: scala.reflect.Enum](typeName: String, values: Array[E]): Codec[E] =
    val byName = values.map(v => v.toString -> v).toMap
    text(typeName)(raw => Validation.fromOptionWith(s"unknown $typeName '$raw'")(byName.get(raw)))(_.toString)

  /** A `JSONB` column holding `A` as JSON (jsoniter-scala codecs from `modules/json`), sent and read as text; a document
    * that no longer decodes fails the query.
    */
  def json[A](typeName: String)(using codec: JsonValueCodec[A]): Codec[A] =
    Codec.simple[A](
      writeToString(_),
      raw =>
        try Right(readFromString[A](raw))
        catch case e: JsonReaderException => Left(s"Invalid $typeName JSON: ${e.getMessage}"),
      Type.jsonb
    )

  /** A `TIMESTAMPTZ` column mapped to `java.time.Instant` (UTC). */
  val instant: Codec[Instant] =
    timestamptz.imap(_.toInstant)(_.atOffset(ZoneOffset.UTC))

  /** A `TEXT[]` column. */
  val textList: Codec[List[String]] =
    _text.imap(_.flattenTo(List))(xs => Arr.fromFoldable(xs))

/** Column `Codec`s for the `modules/shared` kernel types. */
object SharedColumns:
  import SqlColumns.*

  val customerId: Codec[CustomerId]             = text("CustomerId")(CustomerId(_))(_.value)
  val orderId: Codec[OrderId]                   = text("OrderId")(OrderId(_))(_.value)
  val artworkId: Codec[ArtworkId]               = text("ArtworkId")(ArtworkId(_))(_.value)
  val designId: Codec[DesignId]                 = text("DesignId")(DesignId(_))(_.value)
  val designSnapshotId: Codec[DesignSnapshotId] = text("DesignSnapshotId")(DesignSnapshotId(_))(_.value)
  val employeeId: Codec[EmployeeId]             = text("EmployeeId")(EmployeeId(_))(_.value)
  val componentKey: Codec[ComponentKey]         = text("ComponentKey")(ComponentKey(_))(_.value)
  val quoteId: Codec[QuoteId]                   = text("QuoteId")(QuoteId(_))(_.value)
  val pricelistId: Codec[PricelistId]           = text("PricelistId")(PricelistId(_))(_.value)
  val discountCodeId: Codec[DiscountCodeId]     = text("DiscountCodeId")(DiscountCodeId(_))(_.value)

  val nonEmptyString: Codec[NonEmptyString] = text("NonEmptyString")(NonEmptyString(_))(_.value)
  val emailAddress: Codec[EmailAddress]     = text("EmailAddress")(EmailAddress(_))(_.value)
  val version: Codec[Version]               = text("Version")(Version(_))(_.value)

  val money: Codec[Money]                 = skunk.codec.all.numeric.imap(Money(_))(_.value)
  val taxRate: Codec[TaxRate]             = numeric("TaxRate")(TaxRate(_))(_.value)
  val percentage: Codec[Percentage]       = numeric("Percentage")(Percentage(_))(_.value)
  val positiveMm: Codec[PositiveMm]       = numeric("PositiveMm")(PositiveMm(_))(_.value)
  val nonNegativeMm: Codec[NonNegativeMm] = numeric("NonNegativeMm")(NonNegativeMm(_))(_.value)
  val quantity: Codec[Quantity]           = int("Quantity")(Quantity(_))(_.value)
  val versionCount: Codec[VersionCount]   = int("VersionCount")(VersionCount(_))(_.value)

  val currency: Codec[Currency]                     = enumName("Currency", Currency.values)
  val manufacturingSpeed: Codec[ManufacturingSpeed] = enumName("ManufacturingSpeed", ManufacturingSpeed.values)
  val customerTier: Codec[CustomerTier]             = enumName("CustomerTier", CustomerTier.values)
  val customerSegment: Codec[CustomerSegment]       = enumName("CustomerSegment", CustomerSegment.values)
  val language: Codec[Language]                     = enumName("Language", Language.values)
  val instant: Codec[Instant]                       = SqlColumns.instant
