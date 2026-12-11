package mpbuilder.app
package dev

import cats.effect.IO
import kyo.{<, Abort, Async, Result}
import mpbuilder.artwork.UploadId
import mpbuilder.ui.shared.Cats
import mpbuilder.ui.shared.files.UploadIssue

/** Runs an upload through the SPAs' Kyo upload port (`UploadTransport`) as an `IO`. */
object KyoUploads:
  def either(upload: => UploadId < (Async & Abort[UploadIssue])): IO[Either[UploadIssue, UploadId]] =
    Cats.run(Abort.run[UploadIssue](upload).map {
      case Result.Success(id)  => Right(id)
      case Result.Failure(err) => Left(err)
      case Result.Panic(e)     => throw e
    })

  /** The upload's id; a refused upload fails the test. */
  def run(upload: => UploadId < (Async & Abort[UploadIssue])): IO[UploadId] =
    either(upload).flatMap(_.fold(issue => IO.raiseError(new AssertionError(s"upload refused: $issue")), IO.pure))
