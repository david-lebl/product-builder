package mpbuilder.shared

import cats.effect.IO
import cats.effect.std.Console

/** Minimal cross-platform logging for the domain cores and adapters (stderr through cats-effect's `Console`):
  * the cores stay free of a logging framework; the JVM servers' own components log through log4cats / SLF4J.
  */
object Log:
  def info(message: => String): IO[Unit]  = Console[IO].errorln(s"[info] $message")
  def warn(message: => String): IO[Unit]  = Console[IO].errorln(s"[warn] $message")
  def error(message: => String): IO[Unit] = Console[IO].errorln(s"[error] $message")
