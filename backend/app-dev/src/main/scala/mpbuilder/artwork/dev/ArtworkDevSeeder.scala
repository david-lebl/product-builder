package mpbuilder.artwork
package dev

import db.ArtworkDb
import kyo.*
import mpbuilder.artwork.sample.ArtworkSampleWiring
import mpbuilder.platform.db.Database

object ArtworkDevSeeder:
  def seedIfEmpty(db: Database): Boolean < Async =
    ArtworkDb.seedIfEmpty(db, ArtworkSampleWiring.seedArtworks.values.toList.sortBy(_.id.value))
