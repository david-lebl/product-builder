package mpbuilder.platform
package db

import com.github.plokhotnyuk.jsoniter_scala.core.{JsonReaderException, JsonValueCodec, readFromString, writeToString}
import doobie.*
import doobie.postgres.implicits.*
import mpbuilder.shared.*
import org.postgresql.util.PGobject

/** Single-column Doobie `Meta`s for domain value types, so row case classes can use them as fields.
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

  private def via[R, A](base: Meta[R], typeName: String)(decode: R => Validation[String, A])(encode: A => R): Meta[A] =
    base.imap(raw => decode(raw).fold(errs => corrupt(typeName, raw, errs.toList), identity))(encode)

  /** A `TEXT` column decoded through a validating constructor. */
  def text[A](typeName: String)(decode: String => Validation[String, A])(encode: A => String): Meta[A] =
    via(Meta[String], typeName)(decode)(encode)

  /** A `NUMERIC` column decoded through a validating constructor. */
  def numeric[A](typeName: String)(decode: BigDecimal => Validation[String, A])(encode: A => BigDecimal): Meta[A] =
    via(Meta[BigDecimal], typeName)(decode)(encode)

  /** An `INT` column decoded through a validating constructor. */
  def int[A](typeName: String)(decode: Int => Validation[String, A])(encode: A => Int): Meta[A] =
    via(Meta[Int], typeName)(decode)(encode)

  /** A singleton-case Scala 3 enum stored as its case name (`TEXT`). */
  def enumName[E <: scala.reflect.Enum](typeName: String, values: Array[E]): Meta[E] =
    val byName = values.map(v => v.toString -> v).toMap
    text(typeName)(raw => Validation.fromOptionWith(s"unknown $typeName '$raw'")(byName.get(raw)))(_.toString)

  /** A `JSONB` column holding `A` as JSON (jsoniter-scala codecs from `modules/json`); a document that no longer
    * decodes is a defect.
    */
  def json[A](typeName: String)(using codec: JsonValueCodec[A]): Meta[A] =
    Meta.Advanced
      .other[PGobject]("jsonb")
      .imap[A] { pg =>
        try readFromString[A](pg.getValue)(using codec)
        catch case e: JsonReaderException => corrupt(typeName, pg.getValue.take(200), List(e.getMessage))
      } { a =>
        val pg = new PGobject()
        pg.setType("jsonb")
        pg.setValue(writeToString(a)(using codec))
        pg
      }

  /** A `TEXT[]` column. */
  val textList: Meta[List[String]] = doobie.postgres.implicits.unliftedStringArrayType.imap(_.toList)(_.toArray)

/** Column `Meta`s for the `modules/shared` kernel types: `import mpbuilder.platform.db.SharedColumns.given`. */
object SharedColumns:
  import SqlColumns.*

  given Meta[CustomerId]       = text("CustomerId")(CustomerId(_))(_.value)
  given Meta[OrderId]          = text("OrderId")(OrderId(_))(_.value)
  given Meta[ArtworkId]        = text("ArtworkId")(ArtworkId(_))(_.value)
  given Meta[DesignId]         = text("DesignId")(DesignId(_))(_.value)
  given Meta[DesignSnapshotId] = text("DesignSnapshotId")(DesignSnapshotId(_))(_.value)
  given Meta[EmployeeId]       = text("EmployeeId")(EmployeeId(_))(_.value)
  given Meta[ComponentKey]     = text("ComponentKey")(ComponentKey(_))(_.value)
  given Meta[QuoteId]          = text("QuoteId")(QuoteId(_))(_.value)
  given Meta[PricelistId]      = text("PricelistId")(PricelistId(_))(_.value)
  given Meta[DiscountCodeId]   = text("DiscountCodeId")(DiscountCodeId(_))(_.value)

  given Meta[NonEmptyString] = text("NonEmptyString")(NonEmptyString(_))(_.value)
  given Meta[EmailAddress]   = text("EmailAddress")(EmailAddress(_))(_.value)
  given Meta[Version]        = text("Version")(Version(_))(_.value)

  given Meta[Money]         = Meta[BigDecimal].imap(Money(_))(_.value)
  given Meta[TaxRate]       = numeric("TaxRate")(TaxRate(_))(_.value)
  given Meta[Percentage]    = numeric("Percentage")(Percentage(_))(_.value)
  given Meta[PositiveMm]    = numeric("PositiveMm")(PositiveMm(_))(_.value)
  given Meta[NonNegativeMm] = numeric("NonNegativeMm")(NonNegativeMm(_))(_.value)
  given Meta[Quantity]      = int("Quantity")(Quantity(_))(_.value)
  given Meta[VersionCount]  = int("VersionCount")(VersionCount(_))(_.value)

  given Meta[Currency]           = enumName("Currency", Currency.values)
  given Meta[ManufacturingSpeed] = enumName("ManufacturingSpeed", ManufacturingSpeed.values)
  given Meta[CustomerTier]       = enumName("CustomerTier", CustomerTier.values)
  given Meta[CustomerSegment]    = enumName("CustomerSegment", CustomerSegment.values)
  given Meta[Language]           = enumName("Language", Language.values)
