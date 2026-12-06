package mpbuilder.platform
package config

import kyo.*
import mpbuilder.shared.{EmailAddress, Validation}

import java.nio.file.{Path, Paths}

/** Minimal, composable environment reader with error-accumulating validation.
  *
  * Blank / whitespace-only values are treated as unset, matching docker-compose's
  * `VAR: ${VAR:-}` empty-string convention. Independent fields combined via [[zip]] /
  * [[zipWith]] / [[EnvReader.map2]]..[[EnvReader.map7]] accumulate every error in one pass.
  */
final case class EnvReader[+A](run: Map[String, String] => Validation[String, A]):

  def map[B](f: A => B): EnvReader[B] =
    EnvReader(env => run(env).map(f))

  def flatMap[B](f: A => EnvReader[B]): EnvReader[B] =
    EnvReader(env => run(env).flatMap(a => f(a).run(env)))

  def zip[B](that: EnvReader[B]): EnvReader[(A, B)] =
    EnvReader(env => run(env).zipPar(that.run(env)))

  def zipWith[B, C](that: EnvReader[B])(f: (A, B) => C): EnvReader[C] =
    EnvReader(env => run(env).zipWith(that.run(env))(f))

  def <&>[B](that: EnvReader[B]): EnvReader[(A, B)] = zip(that)

  def ensure(pred: A => Boolean, message: A => String): EnvReader[A] =
    EnvReader(env => run(env).flatMap(a => if pred(a) then Validation.succeed(a) else Validation.fail(message(a))))

  /** Evaluates against an explicit map, lifting accumulated errors into `Abort[String]`. */
  def parse(env: Map[String, String])(using Frame): A < Abort[String] =
    run(env) match
      case Validation.Success(a)    => a
      case Validation.Failure(errs) => Abort.fail(errs.toList.mkString("; "))

  /** Reads `sys.env` and parses it, lifting accumulated errors into `Abort[String]`. */
  def load(using Frame): A < (Sync & Abort[String]) =
    Sync.defer(sys.env).map(parse)

object EnvReader:

  def succeed[A](a: A): EnvReader[A] =
    EnvReader(_ => Validation.succeed(a))

  def fail(message: String): EnvReader[Nothing] =
    EnvReader(_ => Validation.fail(message))

  def fromValidation[A](v: Validation[String, A]): EnvReader[A] =
    EnvReader(_ => v)

  /** Raw trimmed value, treating missing or blank strings as `None`. */
  def optional(key: String): EnvReader[Option[String]] =
    EnvReader(env => Validation.succeed(env.get(key).map(_.trim).filter(_.nonEmpty)))

  /** Required non-blank string. */
  def required(key: String, hint: String = ""): EnvReader[String] =
    val suffix = if hint.isEmpty then "" else s" ($hint)"
    optional(key).flatMap {
      case Some(v) => succeed(v)
      case None    => fail(s"$key is not set$suffix")
    }

  /** Non-blank string or `default` when unset/blank. */
  def withDefault(key: String, default: => String): EnvReader[String] =
    optional(key).map(_.getOrElse(default))

  def optionalAs[A](key: String)(parse: String => Either[String, A]): EnvReader[Option[A]] =
    optional(key).flatMap {
      case None      => succeed(None)
      case Some(raw) => parse(raw).fold(fail, a => succeed(Some(a)))
    }

  def requiredAs[A](key: String, hint: String = "")(parse: String => Either[String, A]): EnvReader[A] =
    required(key, hint).flatMap(raw => parse(raw).fold(fail, succeed))

  def withDefaultAs[A](key: String, default: => A)(parse: String => Either[String, A]): EnvReader[A] =
    optionalAs(key)(parse).map(_.getOrElse(default))

  private def parseInt(key: String, raw: String): Either[String, Int] =
    raw.toIntOption.toRight(s"Invalid $key '$raw' (expected integer)")

  def intOpt(key: String): EnvReader[Option[Int]] =
    optionalAs(key)(parseInt(key, _))

  def int(key: String, default: Int): EnvReader[Int] =
    withDefaultAs(key, default)(parseInt(key, _))

  def positiveInt(key: String, default: Int): EnvReader[Int] =
    int(key, default).ensure(_ > 0, v => s"Invalid $key '$v' (expected positive integer)")

  private def parsePort(key: String, raw: String): Either[String, Int] =
    raw.toIntOption
      .filter(p => p >= 1 && p <= 65535)
      .toRight(s"Invalid $key '$raw' (expected port 1..65535)")

  def portOpt(key: String): EnvReader[Option[Int]] =
    optionalAs(key)(parsePort(key, _))

  def port(key: String, default: Int): EnvReader[Int] =
    withDefaultAs(key, default)(parsePort(key, _))

  def boolean(key: String, default: Boolean): EnvReader[Boolean] =
    withDefaultAs(key, default) { raw =>
      raw.toLowerCase match
        case "true" | "1" | "yes" => Right(true)
        case "false" | "0" | "no" => Right(false)
        case _                    => Left(s"Invalid $key '$raw' (expected true/false)")
    }

  def path(key: String, default: Path): EnvReader[Path] =
    optional(key).map(_.fold(default)(Paths.get(_)))

  def path(key: String, default: String): EnvReader[Path] =
    path(key, Paths.get(default))

  private def parseEmail(key: String, raw: String): Either[String, EmailAddress] =
    EmailAddress(raw).toEither.left.map(_ => s"Invalid $key '$raw' (expected e-mail address)")

  def emailOpt(key: String): EnvReader[Option[EmailAddress]] =
    optionalAs(key)(parseEmail(key, _))

  def email(key: String, default: EmailAddress): EnvReader[EmailAddress] =
    withDefaultAs(key, default)(parseEmail(key, _))

  /** Comma-separated list: trims items, drops blanks, preserves order without duplicates. */
  def csv(key: String, lowercase: Boolean = false): EnvReader[List[String]] =
    optional(key).map { opt =>
      opt.toList
        .flatMap(_.split(','))
        .map(s => if lowercase then s.trim.toLowerCase else s.trim)
        .filter(_.nonEmpty)
        .distinct
    }

  /** Case-insensitive lookup against named enum/mode values. */
  def oneOf[A](key: String, default: A)(cases: (String, A)*): EnvReader[A] =
    val table = cases.map((k, v) => k.toLowerCase -> v).toMap
    val valid = cases.map(_._1).distinct.mkString(", ")
    withDefaultAs(key, default) { raw =>
      table.get(raw.toLowerCase).toRight(s"Unknown $key '$raw' (expected one of: $valid)")
    }

  def map2[A, B, R](a: EnvReader[A], b: EnvReader[B])(f: (A, B) => R): EnvReader[R] =
    a.zipWith(b)(f)

  def map3[A, B, C, R](a: EnvReader[A], b: EnvReader[B], c: EnvReader[C])(f: (A, B, C) => R): EnvReader[R] =
    a.zip(b).zipWith(c) { case ((x, y), z) => f(x, y, z) }

  def map4[A, B, C, D, R](a: EnvReader[A], b: EnvReader[B], c: EnvReader[C], d: EnvReader[D])(
      f: (A, B, C, D) => R
  ): EnvReader[R] =
    a.zip(b).zip(c).zipWith(d) { case (((w, x), y), z) => f(w, x, y, z) }

  def map5[A, B, C, D, E, R](
      a: EnvReader[A],
      b: EnvReader[B],
      c: EnvReader[C],
      d: EnvReader[D],
      e: EnvReader[E],
  )(f: (A, B, C, D, E) => R): EnvReader[R] =
    a.zip(b).zip(c).zip(d).zipWith(e) { case ((((v, w), x), y), z) => f(v, w, x, y, z) }

  def map6[A, B, C, D, E, F, R](
      a: EnvReader[A],
      b: EnvReader[B],
      c: EnvReader[C],
      d: EnvReader[D],
      e: EnvReader[E],
      fa: EnvReader[F],
  )(f: (A, B, C, D, E, F) => R): EnvReader[R] =
    a.zip(b).zip(c).zip(d).zip(e).zipWith(fa) { case (((((u, v), w), x), y), z) => f(u, v, w, x, y, z) }

  def map7[A, B, C, D, E, F, G, R](
      a: EnvReader[A],
      b: EnvReader[B],
      c: EnvReader[C],
      d: EnvReader[D],
      e: EnvReader[E],
      fa: EnvReader[F],
      g: EnvReader[G],
  )(f: (A, B, C, D, E, F, G) => R): EnvReader[R] =
    a.zip(b).zip(c).zip(d).zip(e).zip(fa).zipWith(g) { case ((((((t, u), v), w), x), y), z) =>
      f(t, u, v, w, x, y, z)
    }

  def map8[A, B, C, D, E, F, G, H, R](
      a: EnvReader[A],
      b: EnvReader[B],
      c: EnvReader[C],
      d: EnvReader[D],
      e: EnvReader[E],
      fa: EnvReader[F],
      g: EnvReader[G],
      h: EnvReader[H],
  )(f: (A, B, C, D, E, F, G, H) => R): EnvReader[R] =
    a.zip(b).zip(c).zip(d).zip(e).zip(fa).zip(g).zipWith(h) { case (((((((s, t), u), v), w), x), y), z) =>
      f(s, t, u, v, w, x, y, z)
    }
