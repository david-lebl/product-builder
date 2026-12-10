package mpbuilder.platform
package db

import com.augustnagro.magnum.DbCodec
import com.augustnagro.magnum.pg.json.JsonBDbCodec
import mpbuilder.shared.*
import zio.Chunk
import zio.prelude.Validation
import zio.schema.Schema
import zio.schema.codec.JsonCodec

/** Single-column Magnum codecs for domain value types, so row case classes can use them as fields and queries can
  * bind them as parameters.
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

  private def via[R, A](base: DbCodec[R], typeName: String)(decode: R => Validation[String, A])(
      encode: A => R
  ): DbCodec[A] =
    base.biMap(raw => decode(raw).fold(errs => corrupt(typeName, raw, errs.toList), identity), encode)

  /** A `TEXT` column decoded through a validating constructor. */
  def text[A](typeName: String)(decode: String => Validation[String, A])(encode: A => String): DbCodec[A] =
    via(DbCodec[String], typeName)(decode)(encode)

  /** A `NUMERIC` column decoded through a validating constructor. */
  def numeric[A](typeName: String)(decode: BigDecimal => Validation[String, A])(encode: A => BigDecimal): DbCodec[A] =
    via(DbCodec[BigDecimal], typeName)(decode)(encode)

  /** An `INT` column decoded through a validating constructor. */
  def int[A](typeName: String)(decode: Int => Validation[String, A])(encode: A => Int): DbCodec[A] =
    via(DbCodec[Int], typeName)(decode)(encode)

  /** A singleton-case Scala 3 enum stored as its case name (`TEXT`). */
  def enumName[E <: scala.reflect.Enum](typeName: String, values: Array[E]): DbCodec[E] =
    val byName = values.map(v => v.toString -> v).toMap
    text(typeName)(raw => Validation.fromOptionWith(s"unknown $typeName '$raw'")(byName.get(raw)))(_.toString)

  /** A `JSONB` column holding a document, encoded with its zio-schema `Schema` (from `modules/json`). A row that no
    * longer decodes is corrupt: a defect.
    */
  def json[A](using schema: Schema[A]): DbCodec[A] =
    val encoder = JsonCodec.jsonEncoder(schema)
    val decoder = JsonCodec.jsonDecoder(schema)
    new JsonBDbCodec[A]:
      def encode(a: A): String    = encoder.encodeJson(a, None).toString
      def decode(json: String): A =
        decoder.decodeJson(json).fold(err => throw new IllegalStateException(s"Corrupt JSONB column: $err"), identity)

/** Column codecs for the `modules/shared` kernel types: `import mpbuilder.platform.db.SharedColumns.given`. */
object SharedColumns:
  import SqlColumns.*

  given DbCodec[CustomerId]       = text("CustomerId")(CustomerId(_))(_.value)
  given DbCodec[OrderId]          = text("OrderId")(OrderId(_))(_.value)
  given DbCodec[ArtworkId]        = text("ArtworkId")(ArtworkId(_))(_.value)
  given DbCodec[DesignId]         = text("DesignId")(DesignId(_))(_.value)
  given DbCodec[DesignSnapshotId] = text("DesignSnapshotId")(DesignSnapshotId(_))(_.value)
  given DbCodec[EmployeeId]       = text("EmployeeId")(EmployeeId(_))(_.value)
  given DbCodec[ComponentKey]     = text("ComponentKey")(ComponentKey(_))(_.value)
  given DbCodec[QuoteId]          = text("QuoteId")(QuoteId(_))(_.value)
  given DbCodec[PricelistId]      = text("PricelistId")(PricelistId(_))(_.value)
  given DbCodec[DiscountCodeId]   = text("DiscountCodeId")(DiscountCodeId(_))(_.value)

  given DbCodec[NonEmptyString] = text("NonEmptyString")(NonEmptyString(_))(_.value)
  given DbCodec[EmailAddress]   = text("EmailAddress")(EmailAddress(_))(_.value)
  given DbCodec[Version]        = text("Version")(Version(_))(_.value)

  given DbCodec[Money]         = DbCodec[BigDecimal].biMap(Money(_), _.value)
  given DbCodec[TaxRate]       = numeric("TaxRate")(TaxRate(_))(_.value)
  given DbCodec[Percentage]    = numeric("Percentage")(Percentage(_))(_.value)
  given DbCodec[PositiveMm]    = numeric("PositiveMm")(PositiveMm(_))(_.value)
  given DbCodec[NonNegativeMm] = numeric("NonNegativeMm")(NonNegativeMm(_))(_.value)
  given DbCodec[Quantity]      = int("Quantity")(Quantity(_))(_.value)
  given DbCodec[VersionCount]  = int("VersionCount")(VersionCount(_))(_.value)

  given DbCodec[Currency]           = enumName("Currency", Currency.values)
  given DbCodec[ManufacturingSpeed] = enumName("ManufacturingSpeed", ManufacturingSpeed.values)
  given DbCodec[CustomerTier]       = enumName("CustomerTier", CustomerTier.values)
  given DbCodec[CustomerSegment]    = enumName("CustomerSegment", CustomerSegment.values)
  given DbCodec[Language]           = enumName("Language", Language.values)

  /** `TEXT[]` columns read as `Chunk[String]`. */
  given textArray: DbCodec[Chunk[String]] =
    com.augustnagro.magnum.pg.PgCodec.ListCodec[String].biMap(Chunk.fromIterable, _.toList)
