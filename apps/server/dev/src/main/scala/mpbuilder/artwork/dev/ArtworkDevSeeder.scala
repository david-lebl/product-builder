package mpbuilder.artwork
package dev

import db.ArtworkDb
import kyo.*
import mpbuilder.artwork.demo.SampleArtworks
import mpbuilder.platform.db.Database
import mpbuilder.shared.{BlobError, BlobStorage, CallContext}

object ArtworkDevSeeder:
  /** Seeds the demo artwork submissions attached to the seeded demo orders (when none exist yet) and (re)writes
    * their files into `blobs`, so a wiped blob directory heals on the next start.
    */
  def seedIfEmpty(db: Database, blobs: BlobStorage)(using Frame): Boolean < (Async & Abort[BlobError]) =
    for
      seeded <- CallContext.asSystem("dev-seeder")(ArtworkDb.seedIfEmpty(db, SampleArtworks.submissions))
      _      <- SampleArtworks.seedFiles(blobs)
    yield seeded
