package mpbuilder.artwork
package dev

import mpbuilder.shared.*

import db.ArtworkDb
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import mpbuilder.artwork.demo.SampleArtworks
import mpbuilder.platform.db.Database
import mpbuilder.shared.{BlobError, BlobStorage}

object ArtworkDevSeeder:
  /** Seeds the demo artwork submissions attached to the seeded demo orders (when none exist yet) and (re)writes
    * their files into `blobs`, so a wiped blob directory heals on the next start.
    */
  def seedIfEmpty(db: Database, blobs: BlobStorage): EitherT[IO, BlobError, Boolean] =
    for
      seeded <- ArtworkDb.seedIfEmpty(db, SampleArtworks.submissions).liftE
      _      <- SampleArtworks.seedFiles(blobs)
    yield seeded
