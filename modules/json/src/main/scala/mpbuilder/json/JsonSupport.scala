package mpbuilder.json

import com.github.plokhotnyuk.jsoniter_scala.core.*
import com.github.plokhotnyuk.jsoniter_scala.macros.*
import zio.{Chunk, ChunkBuilder, NonEmptyChunk}
import zio.prelude.Validation

import scala.compiletime.{erasedValue, summonFrom}
import scala.deriving.Mirror

/** Building blocks for the cross-compiled jsoniter-scala codecs.
  *
  * Domain cores stay free of serialization libraries: all codecs live here (and in the per-context `02-o-db`
  * adapters for `private[context]` aggregates). Opaque types are decoded through their validating smart
  * constructors, so neither HTTP requests nor database rows can bypass domain invariants — a rejected value is a
  * decoding failure naming the type and the reason.
  *
  * The wire format (mirrored by the JVM-only zio-schema `Schema`s in `mpbuilder.json.schema`, which describe it in
  * the OpenAPI document):
  *   - case classes are JSON objects with every field (empty collections included); `None` fields are left out;
  *   - an enum / sealed trait whose cases are all objects is a string (`"CZK"`);
  *   - any other enum / sealed trait wraps its case: `{"CMYK": {}}`, `{"ExtendedGamut": {"channels": 6}}`;
  *   - decimals (`BigDecimal`, `Money`, measurements) are strings (`"12.50"`);
  *   - maps keyed by identifiers or enums are JSON objects.
  *
  * Every enum used in a codec needs its own `given` (derived with [[derived]]): a nested enum without one would be
  * derived inline with the enclosing type's encoding.
  */
object JsonSupport:

  // ── Derivation ─────────────────────────────────────────────────────────────

  /** Derives the codec of a case class, an enum or a sealed trait in the wire format above. The `make` configs are
    * literals: jsoniter evaluates them at compile time.
    */
  inline def derived[A]: JsonValueCodec[A] =
    summonFrom {
      case m: Mirror.SumOf[A] =>
        inline if allSingletons[m.MirroredElemTypes] then derivedAsStrings[A] else derivedWrapped[A]
      case _ => derivedWrapped[A]
    }

  /** A sum type whose cases are all singletons: plain strings. */
  private inline def derivedAsStrings[A]: JsonValueCodec[A] =
    JsonCodecMaker.make[A](
      CodecMakerConfig
        .withDiscriminatorFieldName(None)
        .withTransientDefault(false)
        .withTransientEmpty(false)
        .withAllowRecursiveTypes(true)
        .withMapMaxInsertNumber(100000)
        .withSetMaxInsertNumber(100000)
    )

  /** Case classes, and sum types wrapping their cases (`{"Case": {…}}`, objects as `{"Case": {}}`). */
  private inline def derivedWrapped[A]: JsonValueCodec[A] =
    JsonCodecMaker.make[A](
      CodecMakerConfig
        .withDiscriminatorFieldName(None)
        .withCirceLikeObjectEncoding(true)
        .withTransientDefault(false)
        .withTransientEmpty(false)
        .withAllowRecursiveTypes(true)
        .withMapMaxInsertNumber(100000)
        .withSetMaxInsertNumber(100000)
    )

  private inline def allSingletons[T <: Tuple]: Boolean =
    inline erasedValue[T] match
      case _: EmptyTuple => true
      case _: (h *: t)   =>
        inline if isSingleton[h] then allSingletons[t] else false

  private inline def isSingleton[T]: Boolean =
    summonFrom {
      case _: ValueOf[T] => true
      case _             => false
    }

  // ── Opaque values ──────────────────────────────────────────────────────────

  /** A value stored as a JSON string, decoded through a validating smart constructor. */
  def stringOpaque[A](typeName: String)(decode: String => Validation[String, A])(
      encode: A => String
  ): JsonValueCodec[A] =
    new JsonValueCodec[A]:
      def nullValue: A                               = null.asInstanceOf[A]
      def encodeValue(x: A, out: JsonWriter): Unit   = out.writeVal(encode(x))
      def decodeValue(in: JsonReader, default: A): A =
        val raw = in.readString(null)
        if raw eq null then in.decodeError(s"Invalid $typeName: expected a string")
        else valid(in, typeName, decode(raw))

  /** A value stored as a JSON number (`Int`), decoded through a validating smart constructor. */
  def intOpaque[A](typeName: String)(decode: Int => Validation[String, A])(encode: A => Int): JsonValueCodec[A] =
    new JsonValueCodec[A]:
      def nullValue: A                               = null.asInstanceOf[A]
      def encodeValue(x: A, out: JsonWriter): Unit   = out.writeVal(encode(x))
      def decodeValue(in: JsonReader, default: A): A = valid(in, typeName, decode(in.readInt()))

  /** A value stored as a JSON number (`Long`), decoded through a validating smart constructor. */
  def longOpaque[A](typeName: String)(decode: Long => Validation[String, A])(encode: A => Long): JsonValueCodec[A] =
    new JsonValueCodec[A]:
      def nullValue: A                               = null.asInstanceOf[A]
      def encodeValue(x: A, out: JsonWriter): Unit   = out.writeVal(encode(x))
      def decodeValue(in: JsonReader, default: A): A = valid(in, typeName, decode(in.readLong()))

  /** A decimal value stored as a JSON string (`"12.50"`), decoded through a validating smart constructor. */
  def bigDecimalOpaque[A](typeName: String)(decode: BigDecimal => Validation[String, A])(
      encode: A => BigDecimal
  ): JsonValueCodec[A] =
    stringOpaque(typeName)(raw => parseDecimal(raw).flatMap(decode))(a => plain(encode(a)))

  /** Decimals travel as JSON strings (`"12.50"`): exact, scale-preserving, and safe for JavaScript consumers. */
  val decimalString: JsonValueCodec[BigDecimal] = stringOpaque("decimal")(parseDecimal)(plain)

  /** A singleton-case Scala 3 enum by case name (`"Print"`), for enums with constructor parameters. */
  def enumByName[E <: scala.reflect.Enum](typeName: String, values: Array[E]): JsonValueCodec[E] =
    val byName = values.map(v => v.toString -> v).toMap
    stringOpaque(typeName)(raw => Validation.fromOptionWith(s"unknown value '$raw'")(byName.get(raw)))(_.toString)

  private def parseDecimal(raw: String): Validation[String, BigDecimal] =
    Validation.fromOptionWith(s"'$raw' is not a decimal")(scala.util.Try(BigDecimal(raw)).toOption)

  private def plain(d: BigDecimal): String = d.bigDecimal.toPlainString

  private def valid[A](in: JsonReader, typeName: String, v: Validation[String, A]): A =
    v.fold(errs => in.decodeError(s"Invalid $typeName: ${errs.mkString("; ")}"), identity)

  // ── Map keys ───────────────────────────────────────────────────────────────

  /** A map key with a validated string form (maps encode as JSON objects). */
  def stringKey[K](typeName: String)(decode: String => Validation[String, K])(encode: K => String): JsonKeyCodec[K] =
    new JsonKeyCodec[K]:
      def encodeKey(x: K, out: JsonWriter): Unit = out.writeKey(encode(x))
      def decodeKey(in: JsonReader): K           =
        decode(in.readKeyAsString()).fold(
          errs => in.decodeError(s"Invalid $typeName key: ${errs.mkString("; ")}"),
          identity
        )

  /** A singleton-case Scala 3 enum as a map key, by case name. */
  def enumKey[E <: scala.reflect.Enum](typeName: String, values: Array[E]): JsonKeyCodec[E] =
    val byName = values.map(v => v.toString -> v).toMap
    stringKey(typeName)(raw => Validation.fromOptionWith(s"unknown value '$raw'")(byName.get(raw)))(_.toString)

  // ── Collections ────────────────────────────────────────────────────────────

  /** `NonEmptyChunk` as a non-empty JSON array. The element codec is by-name, so recursive types (an error case
    * holding its own non-empty list) resolve to the enclosing lazy `given`.
    */
  given nonEmptyChunkCodec[A](using element: => JsonValueCodec[A]): JsonValueCodec[NonEmptyChunk[A]] =
    new JsonValueCodec[NonEmptyChunk[A]]:
      def nullValue: NonEmptyChunk[A]                             = null
      def encodeValue(x: NonEmptyChunk[A], out: JsonWriter): Unit =
        val codec = element
        out.writeArrayStart()
        x.foreach(codec.encodeValue(_, out))
        out.writeArrayEnd()
      def decodeValue(in: JsonReader, default: NonEmptyChunk[A]): NonEmptyChunk[A] =
        if in.isNextToken('[') then
          val codec   = element
          val builder = ChunkBuilder.make[A]()
          if !in.isNextToken(']') then
            in.rollbackToken()
            while
              builder += codec.decodeValue(in, codec.nullValue)
              in.isNextToken(',')
            do ()
            if !in.isCurrentToken(']') then in.arrayEndOrCommaError()
          NonEmptyChunk.fromChunk(builder.result()).getOrElse(in.decodeError("expected a non-empty array"))
        else in.readNullOrTokenError(default, '[')

  /** `zio.Chunk` as a JSON array. */
  given chunkCodec[A](using element: => JsonValueCodec[A]): JsonValueCodec[Chunk[A]] =
    new JsonValueCodec[Chunk[A]]:
      def nullValue: Chunk[A]                             = Chunk.empty
      def encodeValue(x: Chunk[A], out: JsonWriter): Unit =
        val codec = element
        out.writeArrayStart()
        x.foreach(codec.encodeValue(_, out))
        out.writeArrayEnd()
      def decodeValue(in: JsonReader, default: Chunk[A]): Chunk[A] =
        if in.isNextToken('[') then
          val codec   = element
          val builder = ChunkBuilder.make[A]()
          if !in.isNextToken(']') then
            in.rollbackToken()
            while
              builder += codec.decodeValue(in, codec.nullValue)
              in.isNextToken(',')
            do ()
            if !in.isCurrentToken(']') then in.arrayEndOrCommaError()
          builder.result()
        else in.readNullOrTokenError(default, '[')

  // ── Convenience ────────────────────────────────────────────────────────────

  def toJson[A](value: A)(using codec: JsonValueCodec[A]): String = writeToString(value)

  def toJsonBytes[A](value: A)(using codec: JsonValueCodec[A]): Array[Byte] = writeToArray(value)

  def fromJson[A](json: String)(using codec: JsonValueCodec[A]): Either[String, A] =
    try Right(readFromString[A](json))
    catch case e: JsonReaderException => Left(e.getMessage)

  def fromJsonBytes[A](json: Array[Byte])(using codec: JsonValueCodec[A]): Either[String, A] =
    try Right(readFromArray[A](json))
    catch case e: JsonReaderException => Left(e.getMessage)

  /** Decodes trusted persisted JSON, throwing (a defect) on malformed rows. */
  def fromJsonUnsafe[A](json: String)(using JsonValueCodec[A]): A =
    fromJson[A](json).fold(err => throw new IllegalStateException(s"Corrupt persisted JSON: $err"), identity)
