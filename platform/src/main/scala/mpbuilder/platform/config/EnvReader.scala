package mpbuilder.platform
package config

import zio.prelude.Validation

import zio.*
import zio.prelude.Validation

import java.net.URI
import java.nio.file.{InvalidPathException, Path, Paths}
import scala.deriving.Mirror

/** Parses one environment value. Instances for the primitives reuse ZIO's own `Config` parsers (`Int`, `Long`,
  * `Boolean`, `BigDecimal`, `Duration`, `URI`, …); add a `given EnvParser[A]` for domain types.
  */
trait EnvParser[A]:
  def parse(raw: String): Either[String, A]

object EnvParser:
  def instance[A](f: String => Either[String, A]): EnvParser[A] = raw => f(raw)

  private def fromConfig[A](primitive: Config.Primitive[A]): EnvParser[A] =
    raw => primitive.parse(raw).left.map(_.getMessage)

  private def integer[A](range: (BigInt, BigInt), to: BigInt => A): EnvParser[A] =
    fromConfig(Config.Integer)
      .parse(_)
      .flatMap(n => Either.cond(n >= range._1 && n <= range._2, to(n), s"$n is out of range"))

  given EnvParser[String]     = Right(_)
  given EnvParser[Int]        = integer((BigInt(Int.MinValue), BigInt(Int.MaxValue)), _.toInt)
  given EnvParser[Long]       = integer((BigInt(Long.MinValue), BigInt(Long.MaxValue)), _.toLong)
  given EnvParser[Boolean]    = fromConfig(Config.Bool)
  given EnvParser[BigDecimal] = fromConfig(Config.Decimal)
  given EnvParser[Duration]   = fromConfig(Config.Duration)
  given EnvParser[URI]        = raw =>
    try Right(new URI(raw))
    catch case e: java.net.URISyntaxException => Left(e.getMessage)
  given EnvParser[Path] = raw =>
    try Right(Paths.get(raw))
    catch case e: InvalidPathException => Left(e.getMessage)

/** Composable, error-accumulating reader of environment variables (12-factor configuration).
  *
  * Typed values are parsed with an [[EnvParser]] (ZIO `Config` primitives for `Int`, `Long`, `Boolean`, `Duration`,
  * `URI`, …). Readers combined with [[EnvReader.product]] report every invalid variable in one pass.
  *
  * Blank / whitespace-only values are treated as unset, matching docker-compose's `VAR: ${VAR:-}` convention.
  */
final case class EnvReader[+A](run: Map[String, String] => Validation[String, A]):

  def map[B](f: A => B): EnvReader[B] =
    EnvReader(env => run(env).map(f))

  /** Sequential: the second reader depends on the first value (e.g. `MAIL=smtp` → read `SMTP_*`). */
  def flatMap[B](f: A => EnvReader[B]): EnvReader[B] =
    EnvReader(env => run(env).flatMap(a => f(a).run(env)))

  def ensure(pred: A => Boolean, message: A => String): EnvReader[A] =
    EnvReader(env => run(env).flatMap(a => if pred(a) then Validation.succeed(a) else Validation.fail(message(a))))

  /** Evaluates against an explicit map, failing with every accumulated error. */
  def parse(env: Map[String, String]): Either[String, A] =
    run(env).toEither.left.map(_.toList.mkString("; "))

  /** Reads the process environment and parses it. */
  def load: IO[String, A] =
    System.envs.orDie.flatMap(env => ZIO.fromEither(parse(env)))

object EnvReader:

  def succeed[A](a: A): EnvReader[A] = EnvReader(_ => Validation.succeed(a))

  def fail(message: String): EnvReader[Nothing] = EnvReader(_ => Validation.fail(message))

  /** Typed optional variable; missing or blank is `None`. */
  def optional[A](key: String)(using parser: EnvParser[A]): EnvReader[Option[A]] =
    EnvReader { env =>
      env.get(key).map(_.trim).filter(_.nonEmpty) match
        case None      => Validation.succeed(None)
        case Some(raw) =>
          parser.parse(raw).fold(_ => Validation.fail(s"Invalid $key '$raw'"), a => Validation.succeed(Some(a)))
    }

  /** Typed required variable; `hint` is appended to the "not set" message. */
  def required[A](key: String, hint: String = "")(using EnvParser[A]): EnvReader[A] =
    optional[A](key).flatMap {
      case Some(a) => succeed(a)
      case None    => fail(s"$key is not set${if hint.isEmpty then "" else s" ($hint)"}")
    }

  /** Typed variable with a fallback when missing or blank. */
  def withDefault[A](key: String, default: => A)(using EnvParser[A]): EnvReader[A] =
    optional[A](key).map(_.getOrElse(default))

  /** Comma-separated list: trims items and drops blanks. */
  def csv(key: String): EnvReader[List[String]] =
    optional[String](key).map(_.toList.flatMap(_.split(',')).map(_.trim).filter(_.nonEmpty))

  /** Case-insensitive choice between named values; `default` names the case used when the variable is unset. */
  def oneOf[A](key: String, default: String)(cases: (String, A)*): EnvReader[A] =
    val table = cases.map((k, v) => k.toLowerCase -> v).toMap
    withDefault[String](key, default).flatMap { raw =>
      table.get(raw.toLowerCase) match
        case Some(a) => succeed(a)
        case None    => fail(s"Unknown $key '$raw' (expected one of: ${cases.map(_._1).mkString(", ")})")
    }

  /** Builds a case class (or tuple) from one reader per field, accumulating the errors of all of them:
    * {{{
    * EnvReader.product[HttpConfig]((host, port, cors))
    * }}}
    */
  def product[P](using m: Mirror.ProductOf[P])(readers: Tuple.Map[m.MirroredElemTypes, EnvReader]): EnvReader[P] =
    val fields = readers.productIterator.map(_.asInstanceOf[EnvReader[Any]]).toList
    EnvReader { env =>
      Validation.validateAll(fields.map(_.run(env))).map(values => m.fromProduct(Tuple.fromArray(values.toArray)))
    }
