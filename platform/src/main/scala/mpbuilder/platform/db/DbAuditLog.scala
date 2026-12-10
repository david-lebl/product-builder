package mpbuilder.platform
package db

import kyo.*
import java.time.Instant

/** A row in `platform.audit_log` recorded by the `platform.record_audit()` trigger. */
final case class DbAuditEntry(
    id: Long,
    occurredAt: Instant,
    actor: String,
    schemaName: String,
    tableName: String,
    operation: String,
    rowId: Option[String]
)

/** Read-only query helpers for `platform.audit_log`. */
object DbAuditLog:
  private given SqlNaming = SqlNaming.SnakeCase

  private val selectCols =
    sql"SELECT id, occurred_at, actor, schema_name, table_name, operation, row_id FROM platform.audit_log"

  /** Most recent audit entries across all schemas, newest first. */
  def recent(db: Database, limit: Int = 50)(using Frame): List[DbAuditEntry] < Async =
    db.run((selectCols ++ sql" ORDER BY id DESC LIMIT $limit").as[DbAuditEntry].run.map(_.toList))

  /** All audit entries for a specific table row, oldest first. */
  def forRow(db: Database, schemaName: String, tableName: String, rowId: String)(using
      Frame
  ): List[DbAuditEntry] < Async =
    db.run(
      (selectCols ++ sql" WHERE schema_name = $schemaName AND table_name = $tableName AND row_id = $rowId ORDER BY id ASC")
        .as[DbAuditEntry]
        .run
        .map(_.toList)
    )
