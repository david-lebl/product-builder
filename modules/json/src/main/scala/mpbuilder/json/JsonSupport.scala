package mpbuilder.json

import com.github.plokhotnyuk.jsoniter_scala.core.*
import com.github.plokhotnyuk.jsoniter_scala.macros.*
import mpbuilder.shared.{NonEmptyChunk, Validation}

/** Building blocks for the cross-compiled jsoniter-scala codecs.
  *
  * Domain cores stay free of serialization libraries: all `JsonValueCodec` instances live here (and in the per-context
  * `02-o-db` adapters for `private[context]` aggregates). Opaque types are decoded through their validating smart
  * constructors, so neither HTTP requests nor database rows can bypass domain invariants — a rejected value is a
  * decoding failure naming the type.
  *
  * Wire conventions: case classes are objects; sealed-trait / parameterized enum cases are wrapped in an object keyed
  * by the case name (`{"Email":{"address":"…"}}`); `BigDecimal` (and so `Money`) is a JSON string; missing fields take
  * their default values and `None` / default fields are omitted on write.
  */
object JsonSupport:

  /** Derives a `JsonValueCodec` with the platform's shared settings (circe-like sum wrapping, JSONB-safe
    * discriminator ordering, recursive types allowed).
    */
  inline def derived[A]: JsonValueCodec[A] =
    JsonCodecMaker.make[A](
      CodecMakerConfig
        .withDiscriminatorFieldName(None)
        .withRequireDiscriminatorFirst(false)
        .withAllowRecursiveTypes(true)
        .withCirceLikeObjectEncoding(true)
    )

  /** A codec for `A` stored as `R` on the wire, decoded through a validating smart constructor. */
  def validated[R, A](typeName: String, base: JsonValueCodec[R])(decode: R => Validation[String, A])(
      encode: A => R
  ): JsonValueCodec[A] =
    new JsonValueCodec[A]:
      override def decodeValue(in: JsonReader, default: A): A =
        val raw = base.decodeValue(in, base.nullValue)
        if raw == null then in.decodeError(s"$typeName: unexpected null")
        else decode(raw).fold(errs => in.decodeError(s"$typeName: ${errs.mkString("; ")}"), identity)

      override def encodeValue(x: A, out: JsonWriter): Unit =
        base.encodeValue(encode(x), out)

      override def nullValue: A = null.asInstanceOf[A]

  /** `base` mapped both ways (no validation). */
  def transform[R, A](base: JsonValueCodec[R])(to: R => A)(from: A => R): JsonValueCodec[A] =
    new JsonValueCodec[A]:
      override def decodeValue(in: JsonReader, default: A): A =
        val raw = base.decodeValue(in, base.nullValue)
        if raw == null then in.decodeError("unexpected null")
        else to(raw)

      override def encodeValue(x: A, out: JsonWriter): Unit =
        base.encodeValue(from(x), out)

      override def nullValue: A = null.asInstanceOf[A]

  // ── Primitives ─────────────────────────────────────────────────────────────

  val stringCodec: JsonValueCodec[String] = new JsonValueCodec[String]:
    override def decodeValue(in: JsonReader, default: String): String = in.readString(default)
    override def encodeValue(x: String, out: JsonWriter): Unit        = out.writeVal(x)
    override def nullValue: String                                    = null

  val intCodec: JsonValueCodec[Int] = new JsonValueCodec[Int]:
    override def decodeValue(in: JsonReader, default: Int): Int = in.readInt()
    override def encodeValue(x: Int, out: JsonWriter): Unit     = out.writeVal(x)
    override def nullValue: Int                                 = 0

  val longCodec: JsonValueCodec[Long] = new JsonValueCodec[Long]:
    override def decodeValue(in: JsonReader, default: Long): Long = in.readLong()
    override def encodeValue(x: Long, out: JsonWriter): Unit      = out.writeVal(x)
    override def nullValue: Long                                  = 0L

  /** `BigDecimal` as a JSON string, so amounts never lose precision in transit (numbers are accepted on input). */
  given bigDecimalCodec: JsonValueCodec[BigDecimal] = new JsonValueCodec[BigDecimal]:
    override def decodeValue(in: JsonReader, default: BigDecimal): BigDecimal =
      val b = in.nextToken()
      in.rollbackToken()
      if b == '"' then
        val s = in.readString(null)
        try BigDecimal(s)
        catch case _: NumberFormatException => in.decodeError(s"Invalid decimal '$s'")
      else in.readBigDecimal(default)

    override def encodeValue(x: BigDecimal, out: JsonWriter): Unit =
      out.writeVal(x.toString)

    override def nullValue: BigDecimal = null

  // ── Opaque value codecs ────────────────────────────────────────────────────

  def stringOpaque[A](typeName: String)(decode: String => Validation[String, A])(encode: A => String): JsonValueCodec[A] =
    validated(typeName, stringCodec)(decode)(encode)

  def bigDecimalOpaque[A](typeName: String)(decode: BigDecimal => Validation[String, A])(
      encode: A => BigDecimal
  ): JsonValueCodec[A] =
    validated(typeName, bigDecimalCodec)(decode)(encode)

  def intOpaque[A](typeName: String)(decode: Int => Validation[String, A])(encode: A => Int): JsonValueCodec[A] =
    validated(typeName, intCodec)(decode)(encode)

  // ── Collections & map keys ─────────────────────────────────────────────────

  /** `List[A]` as a JSON array (used by top-level endpoint bodies and nested lists). */
  given listCodec[A](using c: => JsonValueCodec[A]): JsonValueCodec[List[A]] =
    new JsonValueCodec[List[A]]:
      override def decodeValue(in: JsonReader, default: List[A]): List[A] =
        if in.isNextToken('[') then
          if in.isNextToken(']') then Nil
          else
            in.rollbackToken()
            val codec = c
            val buf   = List.newBuilder[A]
            while
              buf += codec.decodeValue(in, codec.nullValue)
              in.isNextToken(',')
            do ()
            if !in.isCurrentToken(']') then in.arrayEndOrCommaError()
            buf.result()
        else in.readNullOrTokenError(default, '[')

      override def encodeValue(x: List[A], out: JsonWriter): Unit =
        out.writeArrayStart()
        val codec = c
        var cur   = x
        while cur.nonEmpty do
          codec.encodeValue(cur.head, out)
          cur = cur.tail
        out.writeArrayEnd()

      override def nullValue: List[A] = Nil

  /** `NonEmptyChunk[A]` as a non-empty JSON array. */
  given nonEmptyChunkCodec[A](using c: => JsonValueCodec[A]): JsonValueCodec[NonEmptyChunk[A]] =
    new JsonValueCodec[NonEmptyChunk[A]]:
      override def decodeValue(in: JsonReader, default: NonEmptyChunk[A]): NonEmptyChunk[A] =
        if in.isNextToken('[') then
          if in.isNextToken(']') then in.decodeError("NonEmptyChunk must contain at least one element")
          else
            in.rollbackToken()
            val codec = c
            val buf   = List.newBuilder[A]
            while
              buf += codec.decodeValue(in, codec.nullValue)
              in.isNextToken(',')
            do ()
            if !in.isCurrentToken(']') then in.arrayEndOrCommaError()
            NonEmptyChunk
              .fromIterableOption(buf.result())
              .getOrElse(in.decodeError("NonEmptyChunk must contain at least one element"))
        else in.decodeError("Expected '[' for NonEmptyChunk")

      override def encodeValue(x: NonEmptyChunk[A], out: JsonWriter): Unit =
        out.writeArrayStart()
        val codec = c
        x.toList.foreach(codec.encodeValue(_, out))
        out.writeArrayEnd()

      override def nullValue: NonEmptyChunk[A] = null

  /** Key decoding for singleton-case Scala 3 enums used as `Map` keys. */
  def enumKey[E <: scala.reflect.Enum](typeName: String, values: Array[E]): String => Validation[String, E] =
    val byName = values.map(v => v.toString -> v).toMap
    raw => Validation.fromOptionWith(s"Unknown $typeName key '$raw'")(byName.get(raw))

  /** A `JsonKeyCodec` for a domain key type validated through a smart constructor. */
  def validatedKey[K](typeName: String)(decode: String => Validation[String, K])(encode: K => String): JsonKeyCodec[K] =
    new JsonKeyCodec[K]:
      override def decodeKey(in: JsonReader): K =
        val raw = in.readKeyAsString()
        decode(raw).fold(errs => in.decodeError(s"$typeName key: ${errs.mkString("; ")}"), identity)

      override def encodeKey(x: K, out: JsonWriter): Unit =
        out.writeKey(encode(x))

  /** A `JsonKeyCodec` for a singleton-case Scala 3 enum used as a `Map` key. */
  def enumKeyCodec[E <: scala.reflect.Enum](typeName: String, values: Array[E]): JsonKeyCodec[E] =
    validatedKey(typeName)(enumKey(typeName, values))(_.toString)

  /** A `Map` whose keys have a `JsonKeyCodec`, encoded as a JSON object (`{"<key>": value}`). */
  given keyedMapCodec[K, V](using kc: JsonKeyCodec[K], vc: => JsonValueCodec[V]): JsonValueCodec[Map[K, V]] =
    new JsonValueCodec[Map[K, V]]:
      override def decodeValue(in: JsonReader, default: Map[K, V]): Map[K, V] =
        if in.isNextToken('{') then
          if in.isNextToken('}') then Map.empty
          else
            in.rollbackToken()
            val codec = vc
            val b     = Map.newBuilder[K, V]
            while
              val k = kc.decodeKey(in)
              val v = codec.decodeValue(in, codec.nullValue)
              b += (k -> v)
              in.isNextToken(',')
            do ()
            if !in.isCurrentToken('}') then in.objectEndOrCommaError()
            b.result()
        else in.readNullOrTokenError(default, '{')

      override def encodeValue(x: Map[K, V], out: JsonWriter): Unit =
        out.writeObjectStart()
        val codec = vc
        x.foreach { (k, v) =>
          kc.encodeKey(k, out)
          codec.encodeValue(v, out)
        }
        out.writeObjectEnd()

      override def nullValue: Map[K, V] = Map.empty

  // ── Convenience ────────────────────────────────────────────────────────────

  def toJson[A](value: A)(using JsonValueCodec[A]): String =
    writeToString(value)

  def fromJson[A](json: String)(using JsonValueCodec[A]): Either[String, A] =
    try Right(readFromString[A](json))
    catch case e: JsonReaderException => Left(String.valueOf(e.getMessage))

  /** Decodes trusted persisted JSON, throwing (a defect) on malformed rows. */
  def fromJsonUnsafe[A](json: String)(using JsonValueCodec[A]): A =
    try readFromString[A](json)
    catch
      case e: JsonReaderException =>
        throw new IllegalStateException(s"Malformed stored JSON: ${e.getMessage}", e)
