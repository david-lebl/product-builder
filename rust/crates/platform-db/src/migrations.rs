//! Minimal Flyway-style migration runner (Scala `Migrations.scala`), compatible with the Scala runner's history
//! tables and checksums (a database migrated by one server is accepted by the other).

use std::collections::HashMap;

use sha2::{Digest, Sha256};
use sqlx::Connection;
use sqlx::postgres::PgConnection;

use crate::config::DbError;
use crate::database::Database;

/// A versioned migration set owned by one bounded context.
///
/// Every context keeps its tables in its own PostgreSQL schema with its own history table
/// (`<schema>.schema_migrations`), so contexts evolve independently. Scripts are embedded at compile time
/// (see [`migration_set!`](crate::migration_set)) and listed explicitly, in order — never edit an applied script, add a
/// new `V<n+1>__*.sql` instead.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct MigrationSet {
    pub schema: String,
    /// `(file name, SQL text)` — the file name must match `V<n>__<description>.sql`.
    pub scripts: Vec<(String, String)>,
}

impl MigrationSet {
    pub fn new<N: Into<String>, S: Into<String>>(
        schema: impl Into<String>,
        scripts: impl IntoIterator<Item = (N, S)>,
    ) -> Self {
        Self {
            schema: schema.into(),
            scripts: scripts
                .into_iter()
                .map(|(n, s)| (n.into(), s.into()))
                .collect(),
        }
    }
}

/// Builds a [`MigrationSet`] from SQL files in the calling crate's `migrations/` directory, embedded with
/// `include_str!`:
/// ```ignore
/// pub fn migrations() -> mp_platform_db::MigrationSet {
///     mp_platform_db::migration_set!("catalog", ["V1__catalog.sql", "V2__more.sql"])
/// }
/// ```
#[macro_export]
macro_rules! migration_set {
    ($schema:expr, [$($file:literal),* $(,)?]) => {
        $crate::MigrationSet::new(
            $schema,
            [$(($file, include_str!(concat!(env!("CARGO_MANIFEST_DIR"), "/migrations/", $file)))),*],
        )
    };
}

/// Platform-owned objects (shared ID sequence, `platform.id_sequence`).
pub fn platform() -> MigrationSet {
    migration_set!("platform", ["V1__id_sequence.sql"])
}

struct Script {
    version: i32,
    name: String,
    sql: String,
    checksum: String,
}

fn identifier(schema: &str) -> Result<&str, DbError> {
    let mut chars = schema.chars();
    let valid = matches!(chars.next(), Some(c) if c.is_ascii_lowercase() || c == '_')
        && chars.all(|c| c.is_ascii_lowercase() || c.is_ascii_digit() || c == '_');
    if valid {
        Ok(schema)
    } else {
        Err(DbError::MigrationFailed(format!(
            "illegal schema name '{schema}'"
        )))
    }
}

/// `^V(\d+)__.+\.sql$`
fn version_of(name: &str) -> Option<i32> {
    let rest = name.strip_prefix('V')?;
    let digits_end = rest.find(|c: char| !c.is_ascii_digit())?;
    let (digits, tail) = rest.split_at(digits_end);
    let description = tail.strip_prefix("__")?.strip_suffix(".sql")?;
    if digits.is_empty() || description.is_empty() {
        return None;
    }
    digits.parse().ok()
}

fn load(set: &MigrationSet) -> Result<Vec<Script>, DbError> {
    set.scripts
        .iter()
        .map(|(name, sql)| match version_of(name) {
            Some(version) => Ok(Script {
                version,
                name: name.clone(),
                sql: sql.clone(),
                checksum: hex::encode(Sha256::digest(sql.as_bytes())),
            }),
            None => Err(DbError::MigrationFailed(format!(
                "[{}] '{name}' is not named V<n>__<description>.sql",
                set.schema
            ))),
        })
        .collect()
}

/// Java `String.hashCode` (UTF-16 code units, wrapping `i32`).
fn java_hash_code(s: &str) -> i32 {
    s.encode_utf16()
        .fold(0i32, |h, c| h.wrapping_mul(31).wrapping_add(i32::from(c)))
}

/// Stable advisory-lock key per schema (same key as the Scala runner).
fn lock_key(schema: &str) -> i64 {
    0x5052_4e54_0000_0000_i64 | (i64::from(java_hash_code(schema)) & 0xffff_ffff)
}

/// Runs every set in order: each set under a PostgreSQL advisory lock (safe with several app instances starting at
/// once), every not-yet-recorded script in its own transaction; refuses to start when an applied script's checksum
/// no longer matches.
pub async fn run(db: &Database, sets: &[MigrationSet]) -> Result<(), DbError> {
    for set in sets {
        migrate(db, set).await?;
    }
    Ok(())
}

async fn migrate(db: &Database, set: &MigrationSet) -> Result<(), DbError> {
    let schema = identifier(&set.schema)?;
    let scripts = load(set)?;
    let mut conn = db
        .raw_pool()
        .acquire()
        .await
        .map_err(|e| DbError::MigrationFailed(format!("[{schema}] {e}")))?;
    let key = lock_key(schema);
    sqlx::query("SELECT pg_advisory_lock($1)")
        .bind(key)
        .execute(&mut *conn)
        .await
        .map_err(|e| DbError::MigrationFailed(format!("[{schema}] {e}")))?;
    let result = apply_all(&mut conn, schema, &scripts).await;
    let unlocked = sqlx::query("SELECT pg_advisory_unlock($1)")
        .bind(key)
        .execute(&mut *conn)
        .await;
    let count = result?;
    unlocked.map_err(|e| DbError::MigrationFailed(format!("[{schema}] {e}")))?;
    tracing::info!("Migrations [{schema}]: {count} script(s) applied");
    Ok(())
}

async fn apply_all(
    conn: &mut PgConnection,
    schema: &str,
    scripts: &[Script],
) -> Result<usize, DbError> {
    let failed = |e: sqlx::Error| DbError::MigrationFailed(format!("[{schema}] {e}"));
    sqlx::raw_sql(&format!("CREATE SCHEMA IF NOT EXISTS {schema}"))
        .execute(&mut *conn)
        .await
        .map_err(failed)?;
    sqlx::raw_sql(&format!(
        "CREATE TABLE IF NOT EXISTS {schema}.schema_migrations (\n  version    INTEGER     PRIMARY KEY,\n  script     TEXT        NOT NULL,\n  checksum   TEXT        NOT NULL,\n  applied_at TIMESTAMPTZ NOT NULL DEFAULT now()\n)"
    ))
    .execute(&mut *conn)
    .await
    .map_err(failed)?;
    let applied: HashMap<i32, String> = sqlx::query_as::<_, (i32, String)>(&format!(
        "SELECT version, checksum FROM {schema}.schema_migrations"
    ))
    .fetch_all(&mut *conn)
    .await
    .map_err(failed)?
    .into_iter()
    .collect();
    if let Some(changed) = scripts
        .iter()
        .find(|s| applied.get(&s.version).is_some_and(|c| *c != s.checksum))
    {
        return Err(DbError::MigrationFailed(format!(
            "[{schema}] applied migration {} was modified after it ran",
            changed.name
        )));
    }
    let mut pending: Vec<&Script> = scripts
        .iter()
        .filter(|s| !applied.contains_key(&s.version))
        .collect();
    pending.sort_by_key(|s| s.version);
    for script in &pending {
        let mut tx = conn.begin().await.map_err(failed)?;
        sqlx::raw_sql(&script.sql)
            .execute(&mut *tx)
            .await
            .map_err(failed)?;
        sqlx::query(&format!(
            "INSERT INTO {schema}.schema_migrations (version, script, checksum) VALUES ($1, $2, $3)"
        ))
        .bind(script.version)
        .bind(&script.name)
        .bind(&script.checksum)
        .execute(&mut *tx)
        .await
        .map_err(failed)?;
        tx.commit().await.map_err(failed)?;
    }
    Ok(pending.len())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn script_names_and_lock_keys_match_the_scala_runner() {
        assert_eq!(version_of("V1__id_sequence.sql"), Some(1));
        assert_eq!(version_of("V12__a.sql"), Some(12));
        assert_eq!(version_of("V__a.sql"), None);
        assert_eq!(version_of("V1_a.sql"), None);
        assert_eq!(version_of("V1__.sql"), None);
        assert_eq!(version_of("1__a.sql"), None);
        assert!(identifier("ordering").is_ok());
        assert!(identifier("Bad-Schema").is_err());
        // "platform".hashCode == 1874684019 on the JVM
        assert_eq!(java_hash_code("platform"), 1_874_684_019);
        assert_eq!(
            lock_key("platform"),
            0x5052_4e54_0000_0000_i64 | 1_874_684_019
        );
    }
}
