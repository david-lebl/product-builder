package mpbuilder.json.schema

import sttp.tapir.Schema
import zio.{Chunk, NonEmptyChunk}

/** Building blocks for Tapir OpenAPI `Schema`s (JVM only).
  *
  * Jsoniter-scala codecs ([[mpbuilder.json.JsonSupport]]) encode and decode all JSON on the wire;
  * these Tapir `Schema`s describe the wire shape for the generated OpenAPI 3.1 document.
  */
object SchemaSupport:

  /** `zio.Chunk[A]` as a JSON array of `A`. */
  given chunkSchema[A](using elem: Schema[A]): Schema[Chunk[A]] =
    elem.asIterable[Chunk]

  /** `zio.NonEmptyChunk[A]` as a non-empty JSON array of `A`. */
  given nonEmptyChunkSchema[A](using elem: Schema[A]): Schema[NonEmptyChunk[A]] =
    Schema.schemaForIterable[A, List](using elem).as[NonEmptyChunk[A]]

  /** Decimals travel as JSON strings (`"12.50"`): exact, scale-preserving, and safe for JavaScript consumers. */
  val decimalString: Schema[BigDecimal] =
    Schema.string[BigDecimal].description("Decimal number serialized as string")

  def stringOpaque[A](typeName: String): Schema[A] =
    Schema.string[A].name(Schema.SName(typeName))

  def bigDecimalOpaque[A](typeName: String): Schema[A] =
    Schema.string[A].name(Schema.SName(typeName))

  def intOpaque[A](typeName: String): Schema[A] =
    Schema.schemaForInt.as[A].name(Schema.SName(typeName))

  /** `Map[Int, V]` encoded as a JSON object with stringified integer keys. */
  given intMapSchema[V: Schema]: Schema[Map[Int, V]] =
    Schema.schemaForMap[Int, V](_.toString)

  /** A `Map` whose keys have a string form, encoded as a JSON object (`{"<key>": value}`). */
  def keyedMap[K, V](encodeKey: K => String)(using values: Schema[V]): Schema[Map[K, V]] =
    Schema.schemaForMap[K, V](encodeKey)

  /** Recursive `$ref` schema placeholder to break cycles during `Schema.derived`. */
  def ref[A](fullName: String): Schema[A] =
    Schema(sttp.tapir.SchemaType.SRef(Schema.SName(fullName)))

  /** A singleton-case Scala 3 enum by case name (`"Print"`). */
  def enumByName[E <: scala.reflect.Enum](typeName: String, values: Array[E]): Schema[E] =
    Schema
      .string[E]
      .name(Schema.SName(typeName))
      .validate(sttp.tapir.Validator.enumeration(values.toList, v => Some(v.toString)))
