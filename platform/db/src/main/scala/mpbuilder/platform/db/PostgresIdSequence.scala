package mpbuilder.platform
package db

import cats.effect.IO
import mpbuilder.shared.IdSequence
import skunk.codec.all.int8
import skunk.implicits.*

/** `IdSequence` backed by the `platform.id_sequence` PostgreSQL sequence (restart-safe IDs). */
final class PostgresIdSequence(db: Database) extends IdSequence:
  private val nextQuery = sql"SELECT nextval('platform.id_sequence')".query(int8)

  override def next: IO[Long] =
    db.run(_.unique(nextQuery))
