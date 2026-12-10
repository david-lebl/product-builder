package mpbuilder.json

import zio.prelude.Validation
import zio.schema.*
import zio.schema.codec.JsonCodec

/** Building blocks for the cross-compiled zio-schema codecs.
  *
  * Domain cores stay free of serialization libraries: all `Schema` instances live here (and in the
  * per-context `02-o-db` adapters for `private[context]` aggregates). Opaque types are decoded
  * through their validating smart constructors, so neither HTTP requests nor database rows can
  * bypass domain invariants — a rejected value is a decoding failure naming the type and the reason.
  */
object JsonSupport:

  /** A schema for `A` stored as `R` on the wire, decoded through a validating smart constructor. */
  def validated[R, A](typeName: String, base: Schema[R])(
      decode: R => Validation[String, A]
  )(encode: A => R): Schema[A] =
    base.transformOrFail[A](
      raw => decode(raw).toEither.left.map(errs => s"Invalid $typeName: ${errs.mkString("; ")}"),
      a => Right(encode(a))
    )

  /** Decimals travel as JSON strings (`"12.50"`): exact, scale-preserving, and safe for JavaScript consumers. */
  val decimalString: Schema[BigDecimal] =
    Schema[String].transformOrFail(
      raw => scala.util.Try(BigDecimal(raw)).toEither.left.map(_ => s"Invalid decimal: '$raw'"),
      d => Right(d.bigDecimal.toPlainString)
    )

  // ── Opaque value schemas ───────────────────────────────────────────────────

  def stringOpaque[A](typeName: String)(decode: String => Validation[String, A])(encode: A => String): Schema[A] =
    validated(typeName, Schema[String])(decode)(encode)

  def bigDecimalOpaque[A](typeName: String)(decode: BigDecimal => Validation[String, A])(
      encode: A => BigDecimal
  ): Schema[A] =
    validated(typeName, decimalString)(decode)(encode)

  def intOpaque[A](typeName: String)(decode: Int => Validation[String, A])(encode: A => Int): Schema[A] =
    validated(typeName, Schema[Int])(decode)(encode)

  // ── Collections ────────────────────────────────────────────────────────────

  /** A `Map` whose keys have a string form, encoded as a JSON object (`{"<key>": value}`). */
  def keyedMap[K, V](typeName: String)(decodeKey: String => Validation[String, K])(encodeKey: K => String)(using
      values: Schema[V]
  ): Schema[Map[K, V]] =
    Schema
      .map(using Schema[String], values)
      .transformOrFail[Map[K, V]](
        raw =>
          raw.foldLeft[Either[String, Map[K, V]]](Right(Map.empty)) { case (acc, (k, v)) =>
            acc.flatMap(m =>
              decodeKey(k).toEither.left
                .map(errs => s"Invalid $typeName key: ${errs.mkString("; ")}")
                .map(m.updated(_, v))
            )
          },
        m => Right(m.map((k, v) => encodeKey(k) -> v))
      )

  /** A singleton-case Scala 3 enum by case name (`"Print"`). Needed when the enum takes constructor parameters
    * (`enum OrderPriority(val rank: Int)`): zio-schema-json would encode those as objects but decode them as strings.
    */
  def enumByName[E <: scala.reflect.Enum](typeName: String, values: Array[E]): Schema[E] =
    stringOpaque(typeName)(enumKey(typeName, values))(_.toString)

  /** Key decoding for singleton-case Scala 3 enums used as `Map` keys. */
  def enumKey[E <: scala.reflect.Enum](typeName: String, values: Array[E]): String => Validation[String, E] =
    val byName = values.map(v => v.toString -> v).toMap
    raw => Validation.fromOptionWith(s"Unknown $typeName key '$raw'")(byName.get(raw))

  // ── Convenience ────────────────────────────────────────────────────────────

  def toJson[A](value: A)(using schema: Schema[A]): String =
    JsonCodec.jsonEncoder(schema).encodeJson(value, None).toString

  def fromJson[A](json: String)(using schema: Schema[A]): Either[String, A] =
    JsonCodec.jsonDecoder(schema).decodeJson(json)

  /** Decodes trusted persisted JSON, throwing (a defect) on malformed rows. */
  def fromJsonUnsafe[A](json: String)(using Schema[A]): A =
    fromJson[A](json).fold(err => throw new IllegalStateException(s"Corrupt persisted JSON: $err"), identity)
