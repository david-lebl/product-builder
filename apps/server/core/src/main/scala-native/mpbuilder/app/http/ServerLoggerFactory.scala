package mpbuilder.app.http

import cats.effect.IO
import cats.effect.std.Console
import org.typelevel.log4cats.{LoggerFactory, SelfAwareStructuredLogger}

/** Scala Native `LoggerFactory[IO]` writing warnings and errors to stderr via cats-effect `Console`. */
private[http] object ServerLoggerFactory:
  given loggerFactory: LoggerFactory[IO] = new LoggerFactory[IO]:
    override def getLoggerFromName(name: String): SelfAwareStructuredLogger[IO] =
      new ConsoleLogger(name)
    override def fromName(name: String): IO[SelfAwareStructuredLogger[IO]] =
      IO.pure(getLoggerFromName(name))

  private final class ConsoleLogger(name: String) extends SelfAwareStructuredLogger[IO]:
    private def emit(level: String, msg: => String, t: Option[Throwable] = None): IO[Unit] =
      val suffix = t.fold("")(e => s": ${e.getClass.getSimpleName}: ${Option(e.getMessage).getOrElse("")}")
      Console[IO].errorln(s"[$level] $name - $msg$suffix")

    override def isTraceEnabled: IO[Boolean] = IO.pure(false)
    override def isDebugEnabled: IO[Boolean] = IO.pure(false)
    override def isInfoEnabled: IO[Boolean]  = IO.pure(true)
    override def isWarnEnabled: IO[Boolean]  = IO.pure(true)
    override def isErrorEnabled: IO[Boolean] = IO.pure(true)

    override def trace(message: => String): IO[Unit]                                    = IO.unit
    override def trace(t: Throwable)(message: => String): IO[Unit]                      = IO.unit
    override def trace(ctx: Map[String, String])(msg: => String): IO[Unit]              = IO.unit
    override def trace(ctx: Map[String, String], t: Throwable)(msg: => String): IO[Unit] = IO.unit

    override def debug(message: => String): IO[Unit]                                    = IO.unit
    override def debug(t: Throwable)(message: => String): IO[Unit]                      = IO.unit
    override def debug(ctx: Map[String, String])(msg: => String): IO[Unit]              = IO.unit
    override def debug(ctx: Map[String, String], t: Throwable)(msg: => String): IO[Unit] = IO.unit

    override def info(message: => String): IO[Unit]                                    = emit("info", message)
    override def info(t: Throwable)(message: => String): IO[Unit]                      = emit("info", message, Some(t))
    override def info(ctx: Map[String, String])(msg: => String): IO[Unit]              = emit("info", msg)
    override def info(ctx: Map[String, String], t: Throwable)(msg: => String): IO[Unit] = emit("info", msg, Some(t))

    override def warn(message: => String): IO[Unit]                                    = emit("warn", message)
    override def warn(t: Throwable)(message: => String): IO[Unit]                      = emit("warn", message, Some(t))
    override def warn(ctx: Map[String, String])(msg: => String): IO[Unit]              = emit("warn", msg)
    override def warn(ctx: Map[String, String], t: Throwable)(msg: => String): IO[Unit] = emit("warn", msg, Some(t))

    override def error(message: => String): IO[Unit]                                    = emit("error", message)
    override def error(t: Throwable)(message: => String): IO[Unit]                      = emit("error", message, Some(t))
    override def error(ctx: Map[String, String])(msg: => String): IO[Unit]              = emit("error", msg)
    override def error(ctx: Map[String, String], t: Throwable)(msg: => String): IO[Unit] = emit("error", msg, Some(t))
