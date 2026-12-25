//! Port of `platform/db/src/test/scala/mpbuilder/platform/db/DbPlatformSpec.scala` (+ runner / helper checks).

use std::sync::Arc;

use async_trait::async_trait;
use mp_platform_db::testing::fresh_database;
use mp_platform_db::{
    Database, DbConfig, DbError, Frag, MigrationSet, PostgresIdSequence, SqlWhere, migrations,
};
use mp_shared::IdSequence;
use pretty_assertions::assert_eq;
use sqlx::PgConnection;

#[tokio::test]
async fn platform_migrations_create_a_restart_safe_id_sequence_starting_at_10000() {
    let db = fresh_database([]).await;
    let seq = PostgresIdSequence::new(db);
    assert_eq!(seq.next().await, 10000);
    assert_eq!(seq.next().await, 10001);
}

#[tokio::test]
async fn migrations_are_recorded_once_and_are_idempotent_on_rerun() {
    let db = fresh_database([]).await;
    migrations::run(&db, &[migrations::platform()])
        .await
        .unwrap();
    let applied: i64 = db
        .run(async |c| {
            sqlx::query_scalar("SELECT count(*) FROM platform.schema_migrations")
                .fetch_one(c)
                .await
        })
        .await;
    assert_eq!(applied, 1);
}

#[test]
fn db_config_accepts_postgresql_and_jdbc_urls_taking_credentials_from_the_url() {
    let cfg = DbConfig::new(
        "jdbc:postgresql://localhost:5432/printcraft",
        "user",
        "p@ss",
    )
    .with_max_pool_size(4);
    assert_eq!(
        cfg.jdbc(),
        (
            "jdbc:postgresql://localhost:5432/printcraft".to_string(),
            "user".to_string(),
            "p@ss".to_string()
        )
    );
    assert_eq!(
        DbConfig::new("postgresql://a:b%40c@h:1/d", "x", "y").jdbc(),
        (
            "jdbc:postgresql://h:1/d".to_string(),
            "a".to_string(),
            "b@c".to_string()
        )
    );
    assert!(!cfg.to_string().contains("p@ss"));
    assert!(!format!("{cfg:?}").contains("p@ss"));
    let with_secret = DbConfig::new("postgresql://a:secret@h:1/d", "x", "y");
    assert_eq!(
        with_secret.to_string(),
        "DbConfig(postgresql://a:***@h:1/d, user=x, password=***, maxPoolSize=10)"
    );
}

fn sample_set(sql_v1: &str) -> MigrationSet {
    MigrationSet::new(
        "sample",
        [
            ("V1__items.sql", sql_v1.to_string()),
            (
                "V2__more.sql",
                "ALTER TABLE sample.items ADD COLUMN note TEXT;".to_string(),
            ),
        ],
    )
}

#[tokio::test]
async fn migration_sets_get_their_schema_and_history_and_refuse_edited_applied_scripts() {
    let v1 = "CREATE TABLE sample.items (id TEXT PRIMARY KEY, n INT NOT NULL);\nCREATE INDEX items_n ON sample.items (n);";
    let db = fresh_database([sample_set(v1)]).await;
    let recorded: Vec<(i32, String)> = db
        .run(async |c| {
            sqlx::query_as("SELECT version, script FROM sample.schema_migrations ORDER BY version")
                .fetch_all(c)
                .await
        })
        .await;
    assert_eq!(
        recorded,
        vec![
            (1, "V1__items.sql".to_string()),
            (2, "V2__more.sql".to_string())
        ]
    );

    // Re-running the same set is a no-op; an edited, already applied script is refused.
    migrations::run(&db, &[sample_set(v1)]).await.unwrap();
    let err = migrations::run(&db, &[sample_set("CREATE TABLE sample.items (id TEXT);")])
        .await
        .unwrap_err();
    assert_eq!(
        err,
        DbError::MigrationFailed(
            "[sample] applied migration V1__items.sql was modified after it ran".into()
        )
    );
    assert_eq!(
        err.message(),
        "Database migration failed: [sample] applied migration V1__items.sql was modified after it ran"
    );
}

#[tokio::test]
async fn migration_names_and_schemas_are_validated_and_failing_scripts_roll_back() {
    let db = fresh_database([]).await;
    let bad_name = MigrationSet::new("sample", [("init.sql", "SELECT 1")]);
    assert_eq!(
        migrations::run(&db, &[bad_name]).await.unwrap_err(),
        DbError::MigrationFailed("[sample] 'init.sql' is not named V<n>__<description>.sql".into())
    );
    let bad_schema = MigrationSet::new("Bad-Schema", [("V1__x.sql", "SELECT 1")]);
    assert_eq!(
        migrations::run(&db, &[bad_schema]).await.unwrap_err(),
        DbError::MigrationFailed("illegal schema name 'Bad-Schema'".into())
    );
    let broken = MigrationSet::new(
        "broken",
        [(
            "V1__x.sql",
            "CREATE TABLE broken.t (id INT); SELECT nonsense FROM nowhere;",
        )],
    );
    let err = migrations::run(&db, &[broken]).await.unwrap_err();
    assert!(
        matches!(&err, DbError::MigrationFailed(m) if m.starts_with("[broken] ")),
        "{err:?}"
    );
    let leftovers: i64 = db
        .run(async |c| {
            sqlx::query_scalar("SELECT count(*) FROM information_schema.tables WHERE table_schema = 'broken' AND table_name = 't'")
                .fetch_one(c)
                .await
        })
        .await;
    assert_eq!(
        leftovers, 0,
        "the failed script's transaction is rolled back"
    );
}

#[tokio::test]
async fn tx_commits_attempt_maps_unique_violations_and_rolls_back() {
    let db = fresh_database([sample_set(
        "CREATE TABLE sample.items (id TEXT PRIMARY KEY, n INT NOT NULL);",
    )])
    .await;
    let before = db.block_count();
    db.tx(async |c| {
        sqlx::query("INSERT INTO sample.items (id, n) VALUES ('a', 1)")
            .execute(&mut *c)
            .await?;
        sqlx::query("INSERT INTO sample.items (id, n) VALUES ('b', 2)")
            .execute(&mut *c)
            .await?;
        Ok(())
    })
    .await;
    let dup = db
        .attempt(async |c| {
            sqlx::query("INSERT INTO sample.items (id, n) VALUES ('c', 3)")
                .execute(&mut *c)
                .await?;
            sqlx::query("INSERT INTO sample.items (id, n) VALUES ('a', 9)")
                .execute(&mut *c)
                .await?;
            Ok(())
        })
        .await;
    assert!(matches!(&dup, Err(DbError::UniqueViolation(_))), "{dup:?}");
    let ids: Vec<String> = db
        .run(async |c| {
            sqlx::query_scalar("SELECT id FROM sample.items ORDER BY id")
                .fetch_all(c)
                .await
        })
        .await;
    assert_eq!(ids, vec!["a".to_string(), "b".to_string()]);
    assert_eq!(db.block_count() - before, 3);
}

/// A repository behind `#[async_trait]` (Send futures) whose blocks borrow `&self` and arguments.
#[async_trait]
trait ItemRepository: Send + Sync {
    async fn save(&self, id: &str, n: i32);
    async fn search(&self, needle: Option<&str>, min: Option<i32>) -> Vec<String>;
}

struct PostgresItems {
    db: Database,
    table: String,
}

#[async_trait]
impl ItemRepository for PostgresItems {
    async fn save(&self, id: &str, n: i32) {
        let sql = format!("INSERT INTO {} (id, n) VALUES ($1, $2)", self.table);
        self.db
            .tx(async |c: &mut PgConnection| {
                sqlx::query(&sql)
                    .bind(id)
                    .bind(n)
                    .execute(c)
                    .await
                    .map(|_| ())
            })
            .await
    }

    async fn search(&self, needle: Option<&str>, min: Option<i32>) -> Vec<String> {
        let mut conditions = Vec::new();
        if let Some(min) = min {
            conditions.push(Frag::lit("n >= ") + Frag::bind(min));
        }
        if let Some(needle) = needle {
            conditions.push(SqlWhere::contains_any(
                &needle.to_lowercase(),
                &["id", "note"],
            ));
        }
        let query = Frag::lit(format!("SELECT id FROM {}", self.table))
            + SqlWhere::all(conditions)
            + Frag::lit(" ORDER BY id");
        self.db
            .run(async |c| {
                let mut qb = query.into_builder();
                qb.build_query_scalar::<String>().fetch_all(c).await
            })
            .await
    }
}

#[tokio::test]
async fn repositories_borrow_inside_send_blocks_and_search_with_sql_where() {
    let db = fresh_database([sample_set(
        "CREATE TABLE sample.items (id TEXT PRIMARY KEY, n INT NOT NULL);",
    )])
    .await;
    let repo: Arc<dyn ItemRepository> = Arc::new(PostgresItems {
        db: db.clone(),
        table: "sample.items".into(),
    });
    for (id, n) in [("Alpha", 1), ("beta", 2), ("gamma_%", 3)] {
        repo.save(id, n).await;
    }
    // Works from a spawned task too (the futures are Send).
    let spawned = tokio::spawn({
        let repo = repo.clone();
        async move { repo.search(Some("ALP"), None).await }
    });
    assert_eq!(spawned.await.unwrap(), vec!["Alpha".to_string()]);
    assert_eq!(
        repo.search(Some("_%"), None).await,
        vec!["gamma_%".to_string()]
    );
    assert_eq!(
        repo.search(None, Some(2)).await,
        vec!["beta".to_string(), "gamma_%".to_string()]
    );
    assert_eq!(
        repo.search(Some("a"), Some(3)).await,
        vec!["gamma_%".to_string()]
    );
    assert_eq!(repo.search(None, None).await.len(), 3);
}

/// Many concurrent tests each get their own database (each `#[tokio::test]` runs its own runtime).
#[tokio::test]
async fn fresh_databases_are_isolated() {
    let a = fresh_database([]).await;
    let b = fresh_database([]).await;
    let seq_a = PostgresIdSequence::new(a.clone());
    let seq_b = PostgresIdSequence::new(b);
    assert_eq!(seq_a.next().await, 10000);
    assert_eq!(seq_a.next().await, 10001);
    assert_eq!(seq_b.next().await, 10000);
    let name_a: String = a
        .run(async |c| {
            sqlx::query_scalar("SELECT current_database()::text")
                .fetch_one(c)
                .await
        })
        .await;
    assert!(name_a.starts_with("printcraft_test_"), "{name_a}");
}

#[tokio::test(flavor = "multi_thread", worker_threads = 2)]
async fn works_on_a_multi_thread_runtime() {
    let db = fresh_database([]).await;
    let seq = PostgresIdSequence::new(db);
    let handles: Vec<_> = (0..8)
        .map(|_| {
            let seq = seq.clone();
            tokio::spawn(async move { seq.next().await })
        })
        .collect();
    let mut ids = Vec::new();
    for h in handles {
        ids.push(h.await.unwrap());
    }
    ids.sort();
    assert_eq!(ids, (10000..10008).collect::<Vec<_>>());
}
