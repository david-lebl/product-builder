//! Port of `platform/config/src/test/scala/mpbuilder/platform/config/EnvReaderSpec.scala`.

use std::time::Duration;

use mp_platform_config::{self as env, EnvReader, env_of};
use pretty_assertions::assert_eq;

#[derive(Debug, Clone, PartialEq)]
struct Sample {
    name: String,
    port: i32,
    flag: bool,
    timeout: Duration,
    list: Vec<String>,
    level: String,
}

#[test]
fn env_reader_treats_missing_and_blank_values_as_unset() {
    let e = env_of([("A", "  "), ("B", ""), ("C", "  hello  ")]);
    assert_eq!(env::optional::<String>("A").parse(&e), Ok(None));
    assert_eq!(env::optional::<String>("B").parse(&e), Ok(None));
    assert_eq!(
        env::optional::<String>("C").parse(&e),
        Ok(Some("hello".to_string()))
    );
    assert_eq!(env::optional::<String>("D").parse(&e), Ok(None));
    assert_eq!(
        env::with_default("A", "fallback".to_string()).parse(&e),
        Ok("fallback".to_string())
    );
}

#[test]
fn env_reader_builds_a_struct_from_typed_readers_csv_and_one_of() {
    let e = env_of([
        ("PORT", "8080"),
        ("FLAG", "TRUE"),
        ("TIMEOUT", "30s"),
        ("LIST", " a , b , , c "),
        ("LEVEL", "WARN"),
    ]);
    let reader = EnvReader::product((
        env::with_default("NAME", "default".to_string()),
        env::required::<i32>("PORT", ""),
        env::with_default("FLAG", false),
        env::with_default("TIMEOUT", Duration::from_secs(1)),
        env::csv("LIST"),
        env::one_of(
            "LEVEL",
            "info",
            [("debug", "debug"), ("info", "info"), ("warn", "warn")],
        ),
    ))
    .map(|(name, port, flag, timeout, list, level)| Sample {
        name,
        port,
        flag,
        timeout,
        list,
        level: level.to_string(),
    });
    assert_eq!(
        reader.parse(&e),
        Ok(Sample {
            name: "default".into(),
            port: 8080,
            flag: true,
            timeout: Duration::from_secs(30),
            list: vec!["a".into(), "b".into(), "c".into()],
            level: "warn".into(),
        })
    );
}

#[test]
fn env_reader_accumulates_the_errors_of_every_field_in_one_pass() {
    let reader = EnvReader::product((
        env::required::<String>("DB_URL", "e.g. postgresql://…"),
        env::with_default("PORT", 8080).ensure(|p| *p < 65536, |p| format!("Invalid PORT '{p}'")),
        env::with_default("SEED", true),
        env::one_of("MODE", "a", [("a", "a")]),
    ));
    let msg = reader
        .parse(&env_of([
            ("PORT", "99999"),
            ("SEED", "maybe"),
            ("MODE", "z"),
        ]))
        .unwrap_err();
    assert!(
        msg.contains("DB_URL is not set (e.g. postgresql://…)"),
        "{msg}"
    );
    assert!(msg.contains("Invalid PORT '99999'"), "{msg}");
    assert!(msg.contains("Invalid SEED 'maybe'"), "{msg}");
    assert!(
        msg.contains("Unknown MODE 'z' (expected one of: a)"),
        "{msg}"
    );
}

#[test]
fn env_reader_flat_map_reads_dependent_variables_only_for_the_chosen_branch() {
    let reader = env::one_of(
        "MAIL",
        "log",
        [
            ("log", env::succeed("log".to_string())),
            (
                "smtp",
                env::required::<String>("SMTP_HOST", "").map(|h| format!("smtp:{h}")),
            ),
        ],
    )
    .flatten();
    assert_eq!(
        reader.parse(&env_of::<&str, &str>([])),
        Ok("log".to_string())
    );
    assert_eq!(
        reader.parse(&env_of([("MAIL", "SMTP"), ("SMTP_HOST", "relay")])),
        Ok("smtp:relay".to_string())
    );
    assert!(
        reader
            .parse(&env_of([("MAIL", "smtp")]))
            .unwrap_err()
            .contains("SMTP_HOST")
    );
}

#[test]
fn env_reader_with_parsers_for_foreign_types() {
    let reader = env::optional_with("MAIL_FROM", |raw| {
        if raw.contains('@') {
            Ok(raw.to_string())
        } else {
            Err("invalid e-mail address".to_string())
        }
    });
    assert_eq!(
        reader.parse(&env_of([("MAIL_FROM", "x")])),
        Err("Invalid MAIL_FROM 'x'".to_string())
    );
    assert_eq!(
        reader.parse(&env_of([("MAIL_FROM", " a@b ")])),
        Ok(Some("a@b".to_string()))
    );
}
