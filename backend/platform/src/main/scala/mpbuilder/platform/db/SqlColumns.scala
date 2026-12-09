package mpbuilder.platform
package db

import kyo.*
import mpbuilder.shared.*

/** Single-column kyo-sql codecs for domain value types, so row case classes can use them as fields.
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

  private def via[R, A](base: SqlSchema.Column[R], read: SqlCodec.Reader => R, typeName: String)(
      decode: R => Validation[String, A]
  )(encode: A => R): SqlSchema.Column[A] =
    SqlSchema.of[A](
      (a, w) => base.write(encode(a), w),
      r =>
        val raw = read(r)
        decode(raw).fold(errs => corrupt(typeName, raw, errs.toList), identity)
    )

  /** A `TEXT` column decoded through a validating constructor. */
  def text[A](typeName: String)(decode: String => Validation[String, A])(encode: A => String): SqlSchema.Column[A] =
    via(SqlSchema.string, _.string(), typeName)(decode)(encode)

  /** A `NUMERIC` column decoded through a validating constructor. */
  def numeric[A](typeName: String)(decode: BigDecimal => Validation[String, A])(
      encode: A => BigDecimal
  ): SqlSchema.Column[A] =
    via(SqlSchema.bigDecimal, _.bigDecimal(), typeName)(decode)(encode)

  /** An `INT` column decoded through a validating constructor. */
  def int[A](typeName: String)(decode: Int => Validation[String, A])(encode: A => Int): SqlSchema.Column[A] =
    via(SqlSchema.int, _.int(), typeName)(decode)(encode)

  /** A singleton-case Scala 3 enum stored as its case name (`TEXT`). */
  def enumName[E <: scala.reflect.Enum](typeName: String, values: Array[E]): SqlSchema.Column[E] =
    val byName = values.map(v => v.toString -> v).toMap
    text(typeName)(raw => Validation.fromOptionWith(s"unknown $typeName '$raw'")(byName.get(raw)))(_.toString)

/** Column codecs for the `backend/shared` kernel types: `import mpbuilder.platform.db.SharedColumns.given`. */
object SharedColumns:
  import SqlColumns.*

  given SqlSchema.Column[CustomerId]       = text("CustomerId")(CustomerId(_))(_.value)
  given SqlSchema.Column[OrderId]          = text("OrderId")(OrderId(_))(_.value)
  given SqlSchema.Column[ArtworkId]        = text("ArtworkId")(ArtworkId(_))(_.value)
  given SqlSchema.Column[DesignId]         = text("DesignId")(DesignId(_))(_.value)
  given SqlSchema.Column[DesignSnapshotId] = text("DesignSnapshotId")(DesignSnapshotId(_))(_.value)
  given SqlSchema.Column[EmployeeId]       = text("EmployeeId")(EmployeeId(_))(_.value)
  given SqlSchema.Column[ComponentKey]     = text("ComponentKey")(ComponentKey(_))(_.value)
  given SqlSchema.Column[QuoteId]          = text("QuoteId")(QuoteId(_))(_.value)
  given SqlSchema.Column[PricelistId]      = text("PricelistId")(PricelistId(_))(_.value)
  given SqlSchema.Column[DiscountCodeId]   = text("DiscountCodeId")(DiscountCodeId(_))(_.value)

  given SqlSchema.Column[NonEmptyString] = text("NonEmptyString")(NonEmptyString(_))(_.value)
  given SqlSchema.Column[EmailAddress]   = text("EmailAddress")(EmailAddress(_))(_.value)
  given SqlSchema.Column[Version]        = text("Version")(Version(_))(_.value)

  given SqlSchema.Column[Money] =
    SqlSchema.of[Money]((m, w) => SqlSchema.bigDecimal.write(m.value, w), r => Money(r.bigDecimal()))
  given SqlSchema.Column[TaxRate]       = numeric("TaxRate")(TaxRate(_))(_.value)
  given SqlSchema.Column[Percentage]    = numeric("Percentage")(Percentage(_))(_.value)
  given SqlSchema.Column[PositiveMm]    = numeric("PositiveMm")(PositiveMm(_))(_.value)
  given SqlSchema.Column[NonNegativeMm] = numeric("NonNegativeMm")(NonNegativeMm(_))(_.value)
  given SqlSchema.Column[Quantity]      = int("Quantity")(Quantity(_))(_.value)
  given SqlSchema.Column[VersionCount]  = int("VersionCount")(VersionCount(_))(_.value)

  given SqlSchema.Column[Currency]           = enumName("Currency", Currency.values)
  given SqlSchema.Column[ManufacturingSpeed] = enumName("ManufacturingSpeed", ManufacturingSpeed.values)
  given SqlSchema.Column[CustomerTier]       = enumName("CustomerTier", CustomerTier.values)
  given SqlSchema.Column[CustomerSegment]    = enumName("CustomerSegment", CustomerSegment.values)
  given SqlSchema.Column[Language]           = enumName("Language", Language.values)
