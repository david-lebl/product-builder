package mpbuilder.rustfixtures

import com.github.plokhotnyuk.jsoniter_scala.core.*
import zio.NonEmptyChunk
import zio.json.ast.Json

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import scala.collection.mutable
import scala.reflect.ClassTag

/** One Scala type with a `JsonValueCodec` given: the golden fixture `rust/fixtures/<context>/<name>.json`. */
final class FixtureType[A](
    val context: String,
    val name: String,
    val codec: JsonValueCodec[A],
    val sample: Sample[A],
    /** Runtime class of the type, to harvest its values out of nested scenario results; `None` for opaque types
      * (indistinguishable from their underlying `String` / `BigDecimal` at runtime) and collections.
      */
    val runtimeClass: Option[Class[?]]
):
  def encode(value: Any): String = writeToString(value.asInstanceOf[A])(using codec)

  /** Decodes `json` and encodes it again: `Right(reEncoded)`, or why the codec refused it. */
  def roundTrip(json: String): Either[String, String] =
    try Right(writeToString(readFromString[A](json)(using codec))(using codec))
    catch case e: Throwable => Left(String.valueOf(e.getMessage))

  override def toString: String = s"$context/$name"

object FixtureType:
  def cls[A](context: String, name: String)(using c: JsonValueCodec[A], s: Sample[A], ct: ClassTag[A]): FixtureType[A] =
    FixtureType(context, name, c, s, Some(ct.runtimeClass))

  def opaque[A](context: String, name: String)(using c: JsonValueCodec[A], s: Sample[A]): FixtureType[A] =
    FixtureType(context, name, c, s, None)

  def collection[A](context: String, name: String)(using c: JsonValueCodec[A], s: Sample[A]): FixtureType[A] =
    FixtureType(context, name, c, s, None)

/** Collects distinct JSON values per fixture type: values harvested from scenario results (walking nested values by
  * runtime class), top-level facade results (matched by codec instance), then generated [[Sample]]s.
  */
final class Golden(val types: List[FixtureType[?]]):

  private final class Bucket:
    val values     = mutable.LinkedHashMap.empty[String, String] // json -> origin
    val signatures = mutable.Set.empty[String]

  private val buckets: Map[FixtureType[?], Bucket] = types.map(t => (t: FixtureType[?]) -> new Bucket).toMap
  private val byClassCache                         = mutable.HashMap.empty[Class[?], List[FixtureType[?]]]
  private val byCodec                              = types.groupBy(t => System.identityHashCode(t.codec))

  /** Harvested values beyond this many per type are only kept when they show a new JSON shape. */
  val KeepAny   = 6
  val MaxValues = 40

  private def matching(cls: Class[?]): List[FixtureType[?]] =
    byClassCache.getOrElseUpdate(cls, types.filter(_.runtimeClass.exists(_.isAssignableFrom(cls))))

  /** Walks `root` and records every nested value whose runtime class is a fixture type. */
  def harvest(root: Any): Unit = walk(root, 0)

  private def walk(v: Any, depth: Int): Unit =
    if depth < 80 then
      v match
        case null                                                   => ()
        case _: String | _: java.lang.Number | _: java.lang.Boolean => ()
        case _: java.time.temporal.Temporal                         => ()
        case o: Option[?]                                           => o.foreach(walk(_, depth + 1))
        case n: NonEmptyChunk[?]                                    => n.toChunk.foreach(walk(_, depth + 1))
        case m: Map[?, ?]   => m.foreach((k, x) => { walk(k, depth + 1); walk(x, depth + 1) })
        case i: Iterable[?] => i.foreach(walk(_, depth + 1))
        case p: Product     =>
          matching(p.getClass).foreach(t => add(t, p, "scenario"))
          p.productIterator.foreach(walk(_, depth + 1))
        case _ => ()

  /** Records a top-level value whose static type has the given codec (facade results, request bodies). */
  def addByCodec[A](value: A, origin: String)(using codec: JsonValueCodec[A]): Unit =
    byCodec.getOrElse(System.identityHashCode(codec), Nil).filter(_.codec eq codec).foreach(t => add(t, value, origin))
    harvest(value)

  def add(t: FixtureType[?], value: Any, origin: String, force: Boolean = false): Unit =
    val b    = buckets(t)
    val json =
      try t.encode(value)
      catch case e: Throwable => throw new IllegalStateException(s"$t: cannot encode $value", e)
    if !b.values.contains(json) && (force || b.values.size < MaxValues) then
      val sig = Golden.signature(json)
      if force || b.values.size < KeepAny || !b.signatures.contains(sig) then
        b.values += json -> origin
        b.signatures += sig

  /** Adds one sample per case (see [[Sample]]); returns the problems met. */
  def addSamples(): Unit =
    types.foreach { t =>
      try t.sample.gen().foreach(v => add(t, v, "generated", force = true))
      catch case e: Sample.NoSample => Sample.skipped += s"$t: ${e.getMessage}"
    }

  def valuesOf(t: FixtureType[?]): List[(String, String)] = buckets(t).values.toList

object Golden:

  def parse(json: String): Json =
    zio.json.JsonDecoder[Json].decodeJson(json).fold(e => throw new IllegalStateException(s"$e: $json"), identity)

  /** The JSON shape: object key paths (array indices collapsed) — or the value itself for scalars. */
  def signature(json: String): String =
    val paths                                       = mutable.TreeSet.empty[String]
    def go(j: Json, path: String, depth: Int): Unit =
      if depth < 12 then
        j match
          case Json.Obj(fields) => fields.foreach((k, v) => { paths += s"$path.$k"; go(v, s"$path.$k", depth + 1) })
          case Json.Arr(items)  => items.foreach(go(_, s"$path[]", depth + 1))
          case _                => ()
    val parsed = parse(json)
    parsed match
      case Json.Obj(_) | Json.Arr(_) => go(parsed, "", 0); paths.mkString(",")
      case scalar                    => scalar.toString

  /** A JSON array with one element per line. */
  def arrayOf(elements: Iterable[String]): String =
    if elements.isEmpty then "[]\n" else elements.mkString("[\n", ",\n", "\n]\n")

  /** The JSON (a document from jsoniter or zio-json) pretty-printed with 2 spaces. */
  def pretty(json: String): String =
    import zio.json.EncoderOps
    parse(json).toJsonPretty

  def write(path: Path, content: String): Unit =
    Files.createDirectories(path.getParent)
    Files.writeString(path, content, StandardCharsets.UTF_8): Unit

  def writeBytes(path: Path, bytes: Array[Byte]): Unit =
    Files.createDirectories(path.getParent)
    Files.write(path, bytes): Unit

  /** A JSON string literal. */
  def str(s: String): String = writeToString(s)(using JsonCodecs.stringCodec)

object JsonCodecs:
  import com.github.plokhotnyuk.jsoniter_scala.macros.JsonCodecMaker
  given stringCodec: JsonValueCodec[String] = JsonCodecMaker.make
