package mpbuilder.platform
package config

import mpbuilder.shared.Validation

import java.net.{URI, URISyntaxException}
import java.nio.file.{InvalidPathException, Path, Paths}
import java.time.Duration as JDuration
import java.time.format.DateTimeParseException
import java.util.concurrent.TimeUnit
import scala.concurrent.duration.{Duration as SDuration, FiniteDuration}
import scala.deriving.Mirror

/** Parses one environment value. Add a `given EnvParser[A]` for domain types. */
trait EnvParser[A]:
  def parse(raw: String): Either[String, A]

object EnvParser:
  def instance[A](f: String => Either[String, A]): EnvParser[A] = raw => f(raw)

  given EnvParser[String] = Right(_)
  given EnvParser[Int]    = raw => raw.toIntOption.toRight(s"Invalid integer: '$raw'")
  given EnvParser[Long]   = raw => raw.toLongOption.toRight(s"Invalid long: '$raw'")

  given EnvParser[Boolean] = raw =>
    raw.toLowerCase match
      case "true" | "yes" | "on" | "1" | "y"  => Right(true)
      case "false" | "no" | "off" | "0" | "n" => Right(false)
      case _                                  => Left(s"Invalid boolean: '$raw'")

  given EnvParser[Double] = raw => raw.toDoubleOption.toRight(s"Invalid double: '$raw'")

  given EnvParser[BigDecimal] = raw =>
    try Right(BigDecimal(raw))
    catch case _: NumberFormatException => Left(s"Invalid decimal: '$raw'")

  given EnvParser[URI] = raw =>
    try Right(new URI(raw))
    catch case e: URISyntaxException => Left(Option(e.getMessage).getOrElse(s"Invalid URI: '$raw'"))

  given EnvParser[Path] = raw =>
    try Right(Paths.get(raw))
    catch case e: InvalidPathException => Left(Option(e.getMessage).getOrElse(s"Invalid path: '$raw'"))

  private def parseJavaDuration(raw: String): Either[String, JDuration] =
    try Right(JDuration.parse(raw))
    catch case _: DateTimeParseException => Left(s"Invalid duration: '$raw'")

  private def parseFiniteDuration(raw: String): Either[String, FiniteDuration] =
    try
      SDuration(raw) match
        case fd: FiniteDuration => Right(fd)
        case _                  => Left(s"Invalid duration: '$raw'")
    catch
      case _: NumberFormatException | _: IllegalArgumentException =>
        parseJavaDuration(raw).flatMap { d =>
          try Right(FiniteDuration(d.toNanos, TimeUnit.NANOSECONDS))
          catch case _: ArithmeticException => Left(s"Duration out of range: '$raw'")
        }

  given EnvParser[FiniteDuration] = parseFiniteDuration
  given EnvParser[JDuration]      = raw =>
    parseJavaDuration(raw).orElse(parseFiniteDuration(raw).map(fd => JDuration.ofNanos(fd.toNanos)))

/** Composable, error-accumulating reader of environment variables (12-factor configuration).
  *
  * Typed values are parsed with an [[EnvParser]]. Readers combined with [[EnvReader.product]] report every invalid
  * variable in one pass.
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
  def load(): Either[String, A] =
    parse(sys.env)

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
