//! Ports of `ConfigReadersSpec`, `ProdConfigSpec` (apps/server/prod) and `DevConfigSpec` (apps/server/dev).

use std::path::PathBuf;

use mp_notifications::OrderPage;
use mp_platform_blob::GcsBlobConfig;
use mp_platform_config::env_of;
use mp_platform_db::DbConfig;
use mp_platform_mail::{SmtpConfig, SmtpSecurity};
use mp_platform_pdf::{PdfEngineMode, PdfRendererConfig};
use mp_server::*;
use pretty_assertions::assert_eq;

fn env(pairs: &[(&str, &str)]) -> mp_platform_config::Env {
    env_of(pairs.iter().copied())
}

// ── ConfigReadersSpec ───────────────────────────────────────────────────────

#[test]
fn smtp_applies_default_ports_per_security_mode() {
    let start_tls = ConfigReaders::smtp().parse(&env(&[("SMTP_HOST", "smtp.example.test")]));
    let tls = ConfigReaders::smtp().parse(&env(&[
        ("SMTP_HOST", "smtp.example.test"),
        ("SMTP_SECURITY", "smtps"),
    ]));
    let plain = ConfigReaders::smtp().parse(&env(&[
        ("SMTP_HOST", "localhost"),
        ("SMTP_SECURITY", "plain"),
        ("SMTP_PORT", "1025"),
    ]));
    assert_eq!(
        start_tls,
        Ok(SmtpConfig::with(
            "smtp.example.test",
            587,
            SmtpSecurity::StartTls
        ))
    );
    assert_eq!(
        tls,
        Ok(SmtpConfig::with(
            "smtp.example.test",
            465,
            SmtpSecurity::Tls
        ))
    );
    assert_eq!(
        plain,
        Ok(SmtpConfig::with("localhost", 1025, SmtpSecurity::Plain))
    );
}

#[test]
fn smtp_reads_credentials_and_redacts_the_password() {
    let cfg = ConfigReaders::smtp()
        .parse(&env(&[
            ("SMTP_HOST", "h"),
            ("SMTP_PORT", "2525"),
            ("SMTP_USER", "mailer"),
            ("SMTP_PASSWORD", "super-secret"),
        ]))
        .unwrap();
    assert_eq!(cfg.port, 2525);
    assert_eq!(cfg.username.as_deref(), Some("mailer"));
    assert_eq!(cfg.password.as_deref(), Some("super-secret"));
    assert!(!format!("{cfg}").contains("super-secret"));
    assert!(!format!("{cfg:?}").contains("super-secret"));
}

#[test]
fn smtp_reports_missing_host_invalid_port_and_unknown_security_together() {
    let msg = ConfigReaders::smtp()
        .parse(&env(&[("SMTP_PORT", "70000"), ("SMTP_SECURITY", "ssl2")]))
        .unwrap_err();
    assert!(msg.contains("SMTP_HOST"), "{msg}");
    assert!(msg.contains("SMTP_PORT"), "{msg}");
    assert!(msg.contains("SMTP_SECURITY"), "{msg}");
    assert_eq!(
        msg,
        "SMTP_HOST is not set (required when MAIL=smtp); \
         Unknown SMTP_SECURITY 'ssl2' (expected one of: starttls, tls, smtps, plain); \
         Invalid SMTP_PORT '70000' (expected port 1..65535)"
    );
}

#[test]
fn db_requires_url_unless_a_local_default_validates_pool_redacts_passwords() {
    let missing = ConfigReaders::db(None).parse(&env(&[]));
    let bad_pool = ConfigReaders::db(None).parse(&env(&[
        ("DATABASE_URL", "postgresql://h:5432/db"),
        ("DATABASE_POOL_SIZE", "0"),
    ]));
    let full = ConfigReaders::db(None).parse(&env(&[
        ("DATABASE_URL", "postgresql://db:5432/printcraft"),
        ("DATABASE_USER", "app"),
        ("DATABASE_PASSWORD", "s3cr3t!"),
        ("DATABASE_POOL_SIZE", "16"),
    ]));
    let local = ConfigReaders::db(Some("postgresql://localhost:5432/printcraft")).parse(&env(&[]));
    assert_eq!(
        missing,
        Err("DATABASE_URL is not set (e.g. postgresql://localhost:5432/printcraft)".to_string())
    );
    assert_eq!(
        bad_pool,
        Err("Invalid DATABASE_POOL_SIZE '0' (expected positive integer)".to_string())
    );
    let full = full.unwrap();
    assert_eq!(
        full,
        DbConfig::new("postgresql://db:5432/printcraft", "app", "s3cr3t!").with_max_pool_size(16)
    );
    assert!(!format!("{full:?}").contains("s3cr3t!"));
    assert_eq!(local.unwrap().url, "postgresql://localhost:5432/printcraft");
}

#[test]
fn db_config_display_redacts_inline_credentials_in_the_url() {
    let cfg = DbConfig::new(
        "postgresql://admin:topsecret@db:5432/app",
        "admin",
        "topsecret",
    );
    let shown = format!("{cfg}");
    assert!(!shown.contains("topsecret"));
    assert!(
        shown.contains("postgresql://admin:***@db:5432/app"),
        "{shown}"
    );
}

#[test]
fn blobs_default_to_local_filesystem_storage() {
    assert_eq!(
        ConfigReaders::blobs().parse(&env(&[])),
        Ok(BlobConfig::file("./data/blobs"))
    );
}

#[test]
fn blobs_parse_gcs_and_redact_inline_credentials_json() {
    let cfg = ConfigReaders::blobs()
        .parse(&env(&[
            ("BLOB_STORAGE", "gcs"),
            ("GCS_BUCKET", "printcraft-prod-blobs"),
            ("GCS_PROJECT_ID", "printcraft-gcp"),
            ("GCS_KEY_PREFIX", "artwork"),
            (
                "GCS_CREDENTIALS_JSON",
                r#"{"private_key":"gcs-super-secret"}"#,
            ),
            ("GCS_ENDPOINT", "http://localhost:4443"),
        ]))
        .unwrap();
    assert_eq!(
        cfg.mode,
        BlobStorageMode::Gcs(GcsBlobConfig {
            bucket: "printcraft-prod-blobs".to_string(),
            project_id: Some("printcraft-gcp".to_string()),
            key_prefix: Some("artwork".to_string()),
            credentials_file: None,
            credentials_json: Some(r#"{"private_key":"gcs-super-secret"}"#.to_string()),
            endpoint: Some("http://localhost:4443".to_string()),
        })
    );
    let shown = format!("{cfg:?}");
    assert!(!shown.contains("gcs-super-secret"));
    assert!(shown.contains("credentialsJson=***"), "{shown}");
}

#[test]
fn blobs_require_bucket_for_gcs_and_reject_unknown_modes_or_conflicting_credentials() {
    let missing_bucket = ConfigReaders::blobs().parse(&env(&[("BLOB_STORAGE", "gcs")]));
    let unknown_mode = ConfigReaders::blobs().parse(&env(&[("BLOB_STORAGE", "s3")]));
    let both = ConfigReaders::blobs().parse(&env(&[
        ("BLOB_STORAGE", "gcs"),
        ("GCS_BUCKET", "b"),
        ("GCS_CREDENTIALS_FILE", "/tmp/sa.json"),
        ("GCS_CREDENTIALS_JSON", "{}"),
    ]));
    assert_eq!(
        missing_bucket,
        Err("GCS_BUCKET is not set (required when BLOB_STORAGE=gcs)".to_string())
    );
    assert_eq!(
        unknown_mode,
        Err("Unknown BLOB_STORAGE 's3' (expected one of: file, gcs)".to_string())
    );
    assert_eq!(
        both,
        Err("Set at most one of GCS_CREDENTIALS_FILE or GCS_CREDENTIALS_JSON".to_string())
    );
}

#[test]
fn pdf_defaults_to_auto_and_parses_explicit_settings() {
    let default_cfg = ConfigReaders::pdf().parse(&env(&[]));
    let custom = ConfigReaders::pdf().parse(&env(&[
        ("PDF_RENDERER", "chromium"),
        ("CHROME_BIN", "/usr/bin/chromium"),
        ("GS_BIN", "/usr/bin/gs"),
        ("PDF_ICC_DIR", "/etc/icc"),
        ("PDF_FONTS_DIR", "/etc/fonts/printcraft"),
        ("PDF_REQUIRE_GHOSTSCRIPT", "true"),
        ("PDF_ALLOW_REMOTE_FONTS", "true"),
        ("PDF_TIMEOUT_SECONDS", "120"),
    ]));
    let invalid = ConfigReaders::pdf()
        .parse(&env(&[
            ("PDF_RENDERER", "unknown"),
            ("PDF_TIMEOUT_SECONDS", "0"),
        ]))
        .unwrap_err();
    assert_eq!(default_cfg, Ok(PdfRendererConfig::default()));
    assert_eq!(
        custom,
        Ok(PdfRendererConfig {
            mode: PdfEngineMode::Chromium,
            chrome_bin: Some(PathBuf::from("/usr/bin/chromium")),
            gs_bin: Some(PathBuf::from("/usr/bin/gs")),
            icc_dir: Some(PathBuf::from("/etc/icc")),
            fonts_dir: Some(PathBuf::from("/etc/fonts/printcraft")),
            require_ghostscript: true,
            allow_remote_fonts: true,
            timeout_seconds: 120,
        })
    );
    assert!(
        invalid.contains("PDF_RENDERER") && invalid.contains("PDF_TIMEOUT_SECONDS"),
        "{invalid}"
    );
}

#[test]
fn http_reads_host_port_and_a_single_cors_origin() {
    assert_eq!(
        ConfigReaders::http().parse(&env(&[])),
        Ok(HttpConfig::default())
    );
    assert_eq!(
        ConfigReaders::http().parse(&env(&[
            ("HOST", "127.0.0.1"),
            ("PORT", "9090"),
            ("CORS_ORIGINS", " https://shop.example.com "),
        ])),
        Ok(HttpConfig {
            host: "127.0.0.1".to_string(),
            port: 9090,
            cors_origin: "https://shop.example.com".to_string(),
        })
    );
    assert_eq!(
        ConfigReaders::http().parse(&env(&[("PORT", "0")])),
        Err("Invalid PORT '0' (expected port 1..65535)".to_string())
    );
}

// ── ProdConfigSpec ──────────────────────────────────────────────────────────

const BASE: (&str, &str) = ("DATABASE_URL", "postgresql://postgres:5432/printcraft");

fn with_base(extra: &[(&str, &str)]) -> mp_platform_config::Env {
    let mut pairs = vec![BASE];
    pairs.extend_from_slice(extra);
    env(&pairs)
}

#[test]
fn prod_loads_minimal_environment_with_clean_production_defaults() {
    let cfg = ProdConfig::from_env(&with_base(&[])).unwrap();
    assert_eq!(cfg.http.host, "0.0.0.0");
    assert_eq!(cfg.http.port, 8080);
    assert_eq!(cfg.http.cors_origin, "*");
    assert_eq!(cfg.db.url, "postgresql://postgres:5432/printcraft");
    assert_eq!(cfg.db.max_pool_size, 10);
    assert_eq!(cfg.blobs, BlobConfig::file("./data/blobs"));
    assert_eq!(cfg.mail.mode, ProdMailMode::Log);
    assert!(cfg.mail.allow_suffixes.is_empty());
    assert_eq!(cfg.branding.storefront_url, None);
}

#[test]
fn prod_parses_the_full_staging_environment_and_ignores_blank_optional_vars() {
    let cfg = ProdConfig::from_env(&env(&[
        ("HOST", "0.0.0.0"),
        ("PORT", "8080"),
        ("DATABASE_URL", "postgresql://postgres:5432/printcraft"),
        ("DATABASE_USER", "printcraft"),
        ("DATABASE_PASSWORD", "db-super-secret"),
        ("DATABASE_POOL_SIZE", "16"),
        ("BLOB_DIR", "/data/blobs"),
        ("CORS_ORIGINS", "https://shop.example.com"),
        ("MAIL", "smtp"),
        ("SMTP_HOST", "smtp.resend.com"),
        ("SMTP_PORT", "587"),
        ("SMTP_SECURITY", "starttls"),
        ("SMTP_USER", "resend"),
        ("SMTP_PASSWORD", "smtp-super-secret"),
        ("MAIL_FROM", "orders@staging.example.com"),
        ("MAIL_FROM_NAME", "PrintCraft Staging"),
        ("MAIL_REPLY_TO", ""),
        ("STOREFRONT_URL", "   "),
        (
            "MAIL_ALLOW_SUFFIXES",
            " @Company.CZ, tester@gmail.com , , @company.cz ",
        ),
    ]))
    .unwrap();
    assert_eq!(cfg.http.cors_origin, "https://shop.example.com");
    assert_eq!(cfg.db.max_pool_size, 16);
    assert_eq!(cfg.blobs, BlobConfig::file("/data/blobs"));
    assert_eq!(
        cfg.mail.allow_suffixes,
        vec!["@company.cz", "tester@gmail.com"]
    );
    assert_eq!(
        cfg.mail.envelope.from.email.value(),
        "orders@staging.example.com"
    );
    assert_eq!(
        cfg.mail.envelope.from.name.as_deref(),
        Some("PrintCraft Staging")
    );
    assert_eq!(cfg.mail.envelope.reply_to, None);
    assert_eq!(cfg.branding.storefront_url, None);
    match &cfg.mail.mode {
        ProdMailMode::Smtp(smtp) => {
            assert_eq!(smtp.host, "smtp.resend.com");
            assert_eq!(smtp.port, 587);
            assert_eq!(smtp.security, SmtpSecurity::StartTls);
            assert_eq!(smtp.username.as_deref(), Some("resend"));
            assert_eq!(smtp.password.as_deref(), Some("smtp-super-secret"));
        }
        other => panic!("Expected ProdMailMode::Smtp, got {other:?}"),
    }
    // Both DB and SMTP secrets are redacted in the logged form
    let rendered = format!("{cfg:?}");
    assert!(!rendered.contains("db-super-secret"));
    assert!(!rendered.contains("smtp-super-secret"));
    assert!(rendered.contains("password=***"));
}

#[test]
fn prod_populates_branding_storefront_url() {
    let cfg = ProdConfig::from_env(&with_base(&[(
        "STOREFRONT_URL",
        "https://staging.example.com/",
    )]))
    .unwrap();
    assert_eq!(
        cfg.branding.order_url(&OrderPage::Account {}).as_deref(),
        Some("https://staging.example.com/#/account")
    );
}

#[test]
fn prod_supports_gcs_blob_storage() {
    let cfg = ProdConfig::from_env(&with_base(&[
        ("BLOB_STORAGE", "gcs"),
        ("GCS_BUCKET", "printcraft-blobs"),
        ("GCS_KEY_PREFIX", "prod"),
        ("GCS_CREDENTIALS_JSON", r#"{"private_key":"secret-sa-key"}"#),
    ]))
    .unwrap();
    match &cfg.blobs.mode {
        BlobStorageMode::Gcs(gcs) => {
            assert_eq!(gcs.bucket, "printcraft-blobs");
            assert_eq!(gcs.key_prefix.as_deref(), Some("prod"));
        }
        other => panic!("Expected BlobStorageMode::Gcs, got {other:?}"),
    }
    assert!(!format!("{cfg:?}").contains("secret-sa-key"));
}

#[test]
fn prod_rejects_missing_db_unknown_mail_modes_and_invalid_settings() {
    let no_db = ProdConfig::from_env(&env(&[])).unwrap_err();
    let file_mail = ProdConfig::from_env(&with_base(&[("MAIL", "file")])).unwrap_err();
    let multi_cors = ProdConfig::from_env(&with_base(&[(
        "CORS_ORIGINS",
        "https://a.test,https://b.test",
    )]))
    .unwrap_err();
    let bad_port = ProdConfig::from_env(&with_base(&[("PORT", "not-a-port")])).unwrap_err();
    let port_range = ProdConfig::from_env(&with_base(&[("PORT", "70000")])).unwrap_err();
    let many = ProdConfig::from_env(&env(&[
        ("PORT", "x"),
        ("MAIL", "smtp"),
        ("MAIL_FROM", "nope"),
    ]))
    .unwrap_err();
    let smtp_no_host = ProdConfig::from_env(&with_base(&[("MAIL", "smtp")])).unwrap_err();
    assert!(no_db.contains("DATABASE_URL"));
    assert_eq!(
        file_mail,
        "Unknown MAIL 'file' (expected one of: log, smtp)"
    );
    assert_eq!(
        multi_cors,
        "CORS_ORIGINS accepts `*` or a single origin, got: https://a.test, https://b.test"
    );
    assert_eq!(bad_port, "Invalid PORT 'not-a-port'");
    assert!(port_range.contains("1..65535"));
    // every invalid variable is reported at once, not just the first
    for key in ["DATABASE_URL", "PORT", "SMTP_HOST", "MAIL_FROM"] {
        assert!(many.contains(key), "{key} missing in {many}");
    }
    assert!(smtp_no_host.contains("SMTP_HOST"));
}

// ── DevConfigSpec ───────────────────────────────────────────────────────────

#[test]
fn memory_loads_with_zero_environment_variables() {
    let cfg = MemoryConfig::from_env(&env(&[])).unwrap();
    assert_eq!(cfg.http.host, "0.0.0.0");
    assert_eq!(cfg.http.port, 8080);
    assert_eq!(cfg.http.cors_origin, "*");
    assert_eq!(cfg.company_registry, CompanyRegistryMode::Ares);
    assert_eq!(cfg.mail.mode, DevMailMode::Log);
    assert!(cfg.mail.allow_suffixes.is_empty());
    assert_eq!(
        cfg.branding
            .order_url(&OrderPage::Guest {
                access_key: "k".to_string()
            })
            .as_deref(),
        Some("http://localhost:3000/#/order/k")
    );
    assert_eq!(cfg, MemoryConfig::default());
}

#[test]
fn memory_supports_file_drop_mail_sample_registry_and_smtp() {
    let f = MemoryConfig::from_env(&env(&[
        ("PORT", "9090"),
        ("COMPANY_REGISTRY", "sample"),
        ("MAIL", "file"),
        ("MAIL_DIR", "/tmp/dev-mail"),
    ]))
    .unwrap();
    let s = MemoryConfig::from_env(&env(&[
        ("MAIL", "smtp"),
        ("SMTP_HOST", "localhost"),
        ("SMTP_PORT", "1025"),
        ("SMTP_SECURITY", "plain"),
        ("SMTP_PASSWORD", "dev-secret"),
        ("MAIL_ALLOW_SUFFIXES", "@Local.Test, dev@example.com"),
        ("STOREFRONT_URL", "http://localhost:3000/"),
    ]))
    .unwrap();
    assert_eq!(f.http.port, 9090);
    assert_eq!(f.company_registry, CompanyRegistryMode::Sample);
    assert_eq!(
        f.mail.mode,
        DevMailMode::File(PathBuf::from("/tmp/dev-mail"))
    );
    assert_eq!(
        s.mail.allow_suffixes,
        vec!["@local.test", "dev@example.com"]
    );
    assert_eq!(
        s.branding.order_url(&OrderPage::Account {}).as_deref(),
        Some("http://localhost:3000/#/account")
    );
    assert_eq!(
        s.mail.mode,
        DevMailMode::Smtp(SmtpConfig {
            password: Some("dev-secret".to_string()),
            ..SmtpConfig::with("localhost", 1025, SmtpSecurity::Plain)
        })
    );
    assert!(!format!("{s:?}").contains("dev-secret"));
}

#[test]
fn dev_postgres_loads_with_zero_environment_variables() {
    let cfg = DevPostgresConfig::from_env(&env(&[])).unwrap();
    assert_eq!(cfg.db.url, DevPostgresConfig::DEFAULT_LOCAL_DB_URL);
    assert_eq!(cfg.db.user, "printcraft");
    assert_eq!(cfg.db.password, "printcraft");
    assert_eq!(cfg.db.max_pool_size, 10);
    assert!(cfg.seed_demo_data);
    assert_eq!(cfg.mail.mode, DevMailMode::Log);
    assert_eq!(cfg, DevPostgresConfig::default());
    let shown = format!("{cfg:?}");
    assert!(!shown.contains("password=printcraft"));
    assert!(shown.contains("password=***"));
}

#[test]
fn dev_postgres_respects_seed_flag_custom_db_and_smtp() {
    let cfg = DevPostgresConfig::from_env(&env(&[
        ("DATABASE_URL", "postgresql://127.0.0.1:5433/custom"),
        ("DATABASE_PASSWORD", "local-secret"),
        ("SEED_DEMO_DATA", "false"),
        ("MAIL", "smtp"),
        ("SMTP_HOST", "localhost"),
        ("SMTP_PORT", "1025"),
        ("SMTP_SECURITY", "plain"),
    ]))
    .unwrap();
    assert_eq!(cfg.db.url, "postgresql://127.0.0.1:5433/custom");
    assert!(!cfg.seed_demo_data);
    assert!(matches!(cfg.mail.mode, DevMailMode::Smtp(_)));
    assert!(!format!("{cfg:?}").contains("local-secret"));
}

#[test]
fn dev_postgres_rejects_invalid_seed_flag_and_unknown_registry() {
    let bad_seed = DevPostgresConfig::from_env(&env(&[("SEED_DEMO_DATA", "nope")]));
    let bad_reg = DevPostgresConfig::from_env(&env(&[("COMPANY_REGISTRY", "magic")]));
    assert_eq!(bad_seed, Err("Invalid SEED_DEMO_DATA 'nope'".to_string()));
    assert_eq!(
        bad_reg,
        Err("Unknown COMPANY_REGISTRY 'magic' (expected one of: ares, sample)".to_string())
    );
}
