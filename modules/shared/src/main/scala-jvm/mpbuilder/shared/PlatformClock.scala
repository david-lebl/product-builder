package mpbuilder.shared

import ox.{ForkLocal, supervised}

import java.time.Instant

/** JVM clock backed by Ox's `ForkLocal` so `ManualClock` propagates across child virtual threads. */
private[mpbuilder] object PlatformClock:
  private val current = ForkLocal[() => Instant](() => Instant.now())

  def now(): Instant = current.get()()

  def withClock[A](read: () => Instant)(body: => A): A =
    supervised {
      current.supervisedWhere(read)(body)
    }

private[mpbuilder] object PlatformLog:
  private val logger = org.slf4j.LoggerFactory.getLogger("mpbuilder")

  def info(msg: String): Unit                     = logger.info(msg)
  def warn(msg: String): Unit                     = logger.warn(msg)
  def error(msg: String, cause: Throwable): Unit  = logger.error(msg, cause)
  def error(msg: String): Unit                    = logger.error(msg)
