//! `Numeric` against a real PostgreSQL: the scale of every value — zero included — survives a round trip through
//! `NUMERIC` columns, and the sqlx `Decimal` codec behaviour it works around is pinned down.

use std::str::FromStr;

use mp_platform_db::Numeric;
use mp_platform_db::testing::fresh_database;
use pretty_assertions::assert_eq;
use rust_decimal::Decimal;
use sqlx::types::Json;
use sqlx::{PgPool, Row};

fn dec(s: &str) -> Decimal {
    Decimal::from_str(s).unwrap()
}

/// Inserts `value` with `bind` into a fresh `NUMERIC` (or `column_type`) column and returns
/// `(what PostgreSQL stored as text, read back as Decimal, read back as Numeric)`.
async fn round_trip<T>(pool: &PgPool, column_type: &str, value: T) -> (String, String, String)
where
    T: for<'q> sqlx::Encode<'q, sqlx::Postgres> + sqlx::Type<sqlx::Postgres> + Send,
{
    let mut tx = pool.begin().await.unwrap();
    sqlx::query(&format!(
        "CREATE TEMP TABLE t (v {column_type}) ON COMMIT DROP"
    ))
    .execute(&mut *tx)
    .await
    .unwrap();
    sqlx::query("INSERT INTO t (v) VALUES ($1)")
        .bind(value)
        .execute(&mut *tx)
        .await
        .unwrap();
    let row = sqlx::query("SELECT v::text, v, v FROM t")
        .fetch_one(&mut *tx)
        .await
        .unwrap();
    let stored: String = row.get(0);
    let as_decimal: Decimal = row.get(1);
    let as_numeric: Numeric = row.get(2);
    tx.commit().await.unwrap();
    (stored, as_decimal.to_string(), as_numeric.0.to_string())
}

#[tokio::test]
async fn sqlx_decimal_codec_drops_the_scale_of_zero_in_both_directions() {
    // The root cause `Numeric` works around: if this starts failing, sqlx fixed it and `Numeric` may go.
    let db = fresh_database([]).await;
    let pool = db.pool();
    // encode: a zero `Decimal` is sent with dscale 0, PostgreSQL stores `0`
    assert_eq!(
        round_trip(pool, "NUMERIC", dec("0.00")).await,
        ("0".into(), "0".into(), "0".into())
    );
    // decode: PostgreSQL sends `0.00` (dscale 2), the `Decimal` decoder returns a scale-0 zero
    let (stored, as_decimal, as_numeric) = round_trip(pool, "NUMERIC", Numeric(dec("0.00"))).await;
    assert_eq!(stored, "0.00");
    assert_eq!(as_decimal, "0");
    assert_eq!(as_numeric, "0.00");
    // non-zero values keep their scale with the plain codec
    assert_eq!(
        round_trip(pool, "NUMERIC", dec("12.50")).await,
        ("12.50".into(), "12.50".into(), "12.50".into())
    );
}

#[tokio::test]
async fn numeric_keeps_the_scale_of_every_value_through_a_numeric_column() {
    let db = fresh_database([]).await;
    let pool = db.pool();
    for (input, expected) in [
        ("0.00", "0.00"),
        ("0", "0"),
        ("0.0000000000", "0.0000000000"),
        ("-0.00", "0.00"), // PostgreSQL has no negative zero
        ("0.0010", "0.0010"),
        ("12.50", "12.50"),
        ("-12.340", "-12.340"),
        ("100", "100"),
        ("123456789.123456789", "123456789.123456789"),
        (
            "0.0000000000000000000000000001",
            "0.0000000000000000000000000001",
        ),
        (
            "-79228162514264337593543950335",
            "-79228162514264337593543950335",
        ),
    ] {
        let (stored, _, as_numeric) = round_trip(pool, "NUMERIC", Numeric(dec(input))).await;
        assert_eq!((input, stored.as_str()), (input, expected));
        assert_eq!((input, as_numeric.as_str()), (input, expected));
    }
}

#[tokio::test]
async fn a_typed_numeric_column_rounds_to_its_declared_scale_and_numeric_keeps_it() {
    let db = fresh_database([]).await;
    let pool = db.pool();
    for (input, expected) in [
        ("0", "0.00"),
        ("0.00", "0.00"),
        ("0.0010", "0.00"),
        ("12.5", "12.50"),
        ("12.505", "12.51"),
        ("-0.004", "0.00"),
    ] {
        let (stored, as_decimal, as_numeric) =
            round_trip(pool, "NUMERIC(12, 2)", Numeric(dec(input))).await;
        assert_eq!((input, stored.as_str()), (input, expected));
        assert_eq!((input, as_numeric.as_str()), (input, expected));
        // the plain sqlx decoder still loses the scale of a zero read from a typed column
        if expected == "0.00" {
            assert_eq!(as_decimal, "0");
        }
    }
}

#[tokio::test]
async fn null_columns_read_as_none_and_option_binds_write_null() {
    let db = fresh_database([]).await;
    let row = sqlx::query("SELECT $1::numeric, $2::numeric")
        .bind(Numeric::opt(None))
        .bind(Numeric::opt(Some(dec("0.00"))))
        .fetch_one(db.pool())
        .await
        .unwrap();
    let none: Option<Numeric> = row.get(0);
    let some: Option<Numeric> = row.get(1);
    assert_eq!(none, None);
    assert_eq!(
        Numeric::unwrap_opt(some).map(|d| d.to_string()),
        Some("0.00".to_string())
    );
}

#[tokio::test]
async fn the_text_format_keeps_the_scale_too() {
    // `raw_sql` uses the simple query protocol: results come back in the text format
    let db = fresh_database([]).await;
    let row = sqlx::raw_sql("SELECT 0.00::numeric, 12.50::numeric")
        .fetch_one(db.pool())
        .await
        .unwrap();
    let zero: Numeric = row.get(0);
    let other: Numeric = row.get(1);
    assert_eq!(
        (zero.0.to_string(), other.0.to_string()),
        ("0.00".into(), "12.50".into())
    );
}

#[tokio::test]
async fn nan_is_rejected_not_read_as_zero() {
    let db = fresh_database([]).await;
    let row = sqlx::query("SELECT 'NaN'::numeric")
        .fetch_one(db.pool())
        .await
        .unwrap();
    assert!(row.try_get::<Numeric, _>(0).is_err());
}

#[tokio::test]
async fn jsonb_keeps_decimal_strings_verbatim_with_the_plain_codec() {
    // JSONB columns hold the serde wire JSON, where a decimal is a string: no NUMERIC codec involved
    let db = fresh_database([]).await;
    let values = vec![dec("0.00"), dec("0.0010"), dec("12.50"), dec("-1.10")];
    let row = sqlx::query("SELECT $1::jsonb, $1::jsonb::text")
        .bind(Json(&values))
        .fetch_one(db.pool())
        .await
        .unwrap();
    let Json(read): Json<Vec<Decimal>> = row.get(0);
    let text: String = row.get(1);
    assert_eq!(
        read.iter().map(|d| d.to_string()).collect::<Vec<_>>(),
        vec!["0.00", "0.0010", "12.50", "-1.10"]
    );
    assert_eq!(text, r#"["0.00", "0.0010", "12.50", "-1.10"]"#);
}

#[tokio::test]
async fn numeric_binds_compare_numerically_in_sql() {
    let db = fresh_database([]).await;
    let row = sqlx::query("SELECT $1::numeric = 0, $2::numeric > $1::numeric")
        .bind(Numeric(dec("0.00")))
        .bind(Numeric(dec("0.0010")))
        .fetch_one(db.pool())
        .await
        .unwrap();
    assert_eq!((row.get::<bool, _>(0), row.get::<bool, _>(1)), (true, true));
}
