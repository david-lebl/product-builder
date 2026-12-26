package kyo.net.internal.posix

import kyo.*
import kyo.ffi.*
import kyo.ffi.internal.{BlockingBridge, FfiUnsafe, NativePtr}
import kyo.scheduler.IOPromiseBase

import scala.scalanative.libc.errno as c_errno
import scala.scalanative.posix.unistd
import scala.scalanative.reflect.annotation.EnableReflectiveInstantiation
import scala.scalanative.unsafe.*

@extern
private[posix] object KqueueMacOsExterns:
  def kqueue(): CInt = extern
  @blocking
  def kevent(
      kq: CInt,
      changelist: Ptr[Byte],
      nchanges: CInt,
      eventlist: Ptr[Byte],
      nevents: CInt,
      timeout: Ptr[Byte]
  ): CInt = extern

/** Workaround for Kyo 1.0.0-RC7's `kyo-net_native0.5_3` jar being published on Linux, where `kyo-ffi-codegen`
  * did not find `<sys/event.h>` and emitted `UnsupportedOperationException` stubs for `KqueueBindingsImpl`.
  *
  * This shadows `kyo.net.internal.posix.KqueueBindingsImpl` on the Scala Native classpath so `kqueue` works
  * natively on macOS.
  */
@EnableReflectiveInstantiation
final class KqueueBindingsImpl extends KqueueBindings:

  private inline def errnoResult(rc: Int): Ffi.Outcome[Int] =
    val err = c_errno.errno
    val l   = rc.toLong
    val raw = if err == 0 || l >= 0L then l else -err.toLong
    raw.asInstanceOf[Ffi.Outcome[Int]]

  private def ptrOf(buf: Buffer[Byte], method: String): Ptr[Byte] =
    if buf == null then null
    else
      val raw = buf.raw.asInstanceOf[AnyRef]
      if raw == null then null
      else
        FfiUnsafe
          .expect[NativePtr](raw, classOf[NativePtr], "NativePtr on Native", "kyo.net.internal.posix.KqueueBindings", method)
          .ptr

  override def kqueue()(using AllowUnsafe): Ffi.Outcome[Int] =
    errnoResult(KqueueMacOsExterns.kqueue())

  override def keventNow(
      kq: Int,
      changelist: Buffer[Byte],
      nchanges: Int,
      eventlist: Buffer[Byte],
      nevents: Int,
      timeout: Timespec
  )(using AllowUnsafe): Ffi.Outcome[Int] =
    val chPtr = ptrOf(changelist, "keventNow")
    val evPtr = ptrOf(eventlist, "keventNow")
    if timeout == null then
      errnoResult(KqueueMacOsExterns.kevent(kq, chPtr, nchanges, evPtr, nevents, null))
    else
      val ts = stackalloc[CStruct2[Long, Long]]()
      (!ts)._1 = timeout.tvSec
      (!ts)._2 = timeout.tvNsec
      errnoResult(KqueueMacOsExterns.kevent(kq, chPtr, nchanges, evPtr, nevents, ts.asInstanceOf[Ptr[Byte]]))

  override def kevent(
      kq: Int,
      changelist: Buffer[Byte],
      nchanges: Int,
      eventlist: Buffer[Byte],
      nevents: Int,
      timeout: Timespec
  )(using AllowUnsafe): Fiber.Unsafe[Ffi.Outcome[Int], Any] =
    BlockingBridge
      .run(keventNow(kq, changelist, nchanges, eventlist, nevents, timeout))
      .asInstanceOf[Fiber.Unsafe[Ffi.Outcome[Int], Any]]

  override def close(fd: Int)(using AllowUnsafe): Fiber.Unsafe[Int, Any] =
    BlockingBridge
      .run(unistd.close(fd))
      .asInstanceOf[Fiber.Unsafe[Int, Any]]
