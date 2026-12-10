package mpbuilder.artwork
package dev

import db.ArtworkDb
import kyo.*
import mpbuilder.artwork.sample.ArtworkSampleWiring
import mpbuilder.platform.db.Database
import mpbuilder.shared.{BlobError, BlobStorage}

object ArtworkDevSeeder:
  /** Seeds the demo artwork submissions attached to the seeded demo orders (when none exist yet) and (re)writes
    * their files into `blobs`, so a wiped blob directory heals on the next start.
    */
  def seedIfEmpty(db: Database, blobs: BlobStorage)(using Frame): Boolean < (Async & Abort[BlobError]) =
    for
      seeded <- ArtworkDb.seedIfEmpty(db, ArtworkSampleWiring.seedArtworks.values.toList.sortBy(_.id.value))
      _      <- ArtworkSampleWiring.seedFiles(blobs)
    yield seeded
