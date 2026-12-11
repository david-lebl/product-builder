package mpbuilder.platform
package db

import cats.effect.IO
import doobie.implicits.*
import mpbuilder.shared.IdSequence

/** `IdSequence` backed by the `platform.id_sequence` PostgreSQL sequence (restart-safe IDs). */
final class PostgresIdSequence(db: Database) extends IdSequence:
  override def next: IO[Long] =
    db.run(sql"SELECT nextval('platform.id_sequence')".query[Long].unique)
