package mpbuilder.json

import io.circe.*
import io.circe.derivation.Configuration
import io.circe.parser.decode
import io.circe.syntax.*
import mpbuilder.shared.{NonEmptyChunk, Validation}

/** Building blocks for the cross-compiled circe codecs.
  *
  * Domain cores stay free of serialization libraries: all `Codec` instances live here (and in the per-context
  * `02-o-db` adapters for `private[context]` aggregates). Opaque types are decoded through their validating smart
  * constructors, so neither HTTP requests nor database rows can bypass domain invariants — a rejected value is a
  * decoding failure naming the type.
  *
  * Wire conventions (the same as the Kyo build's kyo-schema): case classes are objects; enum and sealed-trait cases
  * are wrapped in an object keyed by the case name (`{"CZK":{}}`, `{"Email":{"address":"…"}}`); `BigDecimal` (and
  * so `Money`) is a JSON string; a missing field takes its default value.
  */
object JsonSupport:

  /** Derivation settings of every codec: missing fields fall back to their declared defaults. */
  given Configuration = Configuration.default.withDefaults

  /** A codec for `A` stored as `R` on the wire, decoded through a validating smart constructor. */
  def validated[R, A](typeName: String, base: Codec[R])(decode: R => Validation[String, A])(encode: A => R): Codec[A] =
    Codec.from(
      base.emap(raw => decode(raw).fold(errs => Left(s"$typeName: ${errs.mkString("; ")}"), Right(_))),
      base.contramap(encode)
    )

  /** `base` mapped both ways (no validation). */
  def transform[R, A](base: Codec[R])(to: R => A)(from: A => R): Codec[A] =
    Codec.from(base.map(to), base.contramap(from))

  // ── Primitives ─────────────────────────────────────────────────────────────

  val stringCodec: Codec[String] = Codec.from(Decoder.decodeString, Encoder.encodeString)
  val intCodec: Codec[Int]       = Codec.from(Decoder.decodeInt, Encoder.encodeInt)
  val longCodec: Codec[Long]     = Codec.from(Decoder.decodeLong, Encoder.encodeLong)

  /** `BigDecimal` as a JSON string, so amounts never lose precision in transit (numbers are accepted on input). */
  given bigDecimalCodec: Codec[BigDecimal] =
    Codec.from(
      Decoder.decodeString
        .emap(s => scala.util.Try(BigDecimal(s)).toEither.left.map(_ => s"Invalid decimal '$s'"))
        .or(Decoder.decodeBigDecimal),
      Encoder.encodeString.contramap(_.toString)
    )

  // ── Opaque value codecs ────────────────────────────────────────────────────

  def stringOpaque[A](typeName: String)(decode: String => Validation[String, A])(encode: A => String): Codec[A] =
    validated(typeName, stringCodec)(decode)(encode)

  def bigDecimalOpaque[A](typeName: String)(decode: BigDecimal => Validation[String, A])(
      encode: A => BigDecimal
  ): Codec[A] =
    validated(typeName, bigDecimalCodec)(decode)(encode)

  def intOpaque[A](typeName: String)(decode: Int => Validation[String, A])(encode: A => Int): Codec[A] =
    validated(typeName, intCodec)(decode)(encode)

  // ── Collections ────────────────────────────────────────────────────────────

  /** `NonEmptyChunk[A]` as a non-empty JSON array. */
  given nonEmptyChunkCodec[A](using enc: Encoder[A], dec: Decoder[A]): Codec[NonEmptyChunk[A]] =
    Codec.from(
      Decoder
        .decodeList[A](using dec)
        .emap(list =>
          NonEmptyChunk.fromIterableOption(list).toRight("NonEmptyChunk must contain at least one element")
        ),
      Encoder.encodeList[A](using enc).contramap(_.toList)
    )

  /** A `Map` whose keys have a string form, encoded as a JSON object (`{"<key>": value}`). */
  def keyedMap[K, V](typeName: String)(decodeKey: String => Validation[String, K])(encodeKey: K => String)(using
      enc: Encoder[V],
      dec: Decoder[V]
  ): Codec[Map[K, V]] =
    val raw = Codec.from(
      Decoder.decodeMap[String, V](using KeyDecoder.decodeKeyString, dec),
      Encoder.encodeMap[String, V](using KeyEncoder.encodeKeyString, enc)
    )
    Codec.from(
      raw.emap { m =>
        m.foldLeft[Either[String, Map[K, V]]](Right(Map.empty)) { case (acc, (k, v)) =>
          acc.flatMap(out =>
            decodeKey(k).fold(errs => Left(s"$typeName key: ${errs.mkString("; ")}"), key => Right(out.updated(key, v)))
          )
        }
      },
      raw.contramap(_.map((k, v) => encodeKey(k) -> v))
    )

  /** Key decoding for singleton-case Scala 3 enums used as `Map` keys. */
  def enumKey[E <: scala.reflect.Enum](typeName: String, values: Array[E]): String => Validation[String, E] =
    val byName = values.map(v => v.toString -> v).toMap
    raw => Validation.fromOptionWith(s"Unknown $typeName key '$raw'")(byName.get(raw))

  // ── Convenience ────────────────────────────────────────────────────────────

  def toJson[A](value: A)(using Encoder[A]): String = value.asJson.noSpaces

  def fromJson[A](json: String)(using Decoder[A]): Either[String, A] =
    decode[A](json).left.map(e => String.valueOf(e.getMessage))

  /** Decodes trusted persisted JSON, throwing (a defect) on malformed rows. */
  def fromJsonUnsafe[A](json: String)(using Decoder[A]): A =
    decode[A](json).fold(e => throw new IllegalStateException(s"Malformed stored JSON: ${e.getMessage}", e), identity)
