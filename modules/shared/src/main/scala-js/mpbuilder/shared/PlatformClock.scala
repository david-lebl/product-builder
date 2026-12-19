package mpbuilder.shared

import java.time.Instant

/** Single-threaded Scala.js clock overrideable in tests via `ManualClock`. */
private[mpbuilder] object PlatformClock:
  private var current: () => Instant = () => Instant.now()

  def now(): Instant = current()

  def withClock[A](read: () => Instant)(body: => A): A =
    val prev = current
    current = read
    try body
    finally current = prev

private[mpbuilder] object PlatformLog:
  def info(msg: String): Unit                    = ()
  def warn(msg: String): Unit                    = Console.err.println(s"[WARN] $msg")
  def error(msg: String, cause: Throwable): Unit = Console.err.println(s"[ERROR] $msg: $cause")
  def error(msg: String): Unit                   = Console.err.println(s"[ERROR] $msg")
