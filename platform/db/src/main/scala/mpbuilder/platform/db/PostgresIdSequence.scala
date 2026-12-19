package mpbuilder.platform
package db

import com.augustnagro.magnum.*
import mpbuilder.shared.IdSequence

/** `IdSequence` backed by the `platform.id_sequence` PostgreSQL sequence (restart-safe IDs). */
final class PostgresIdSequence(db: Database) extends IdSequence:
  override def next(): Long =
    db.run(sql"SELECT nextval('platform.id_sequence')".query[Long].run().head)
