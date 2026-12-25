//! The ONE place that maps environment variables onto typed configuration (Scala `ConfigReaders`, `ProdConfig`,
//! `DevConfig`). Platform and adapter config types (`DbConfig`, `SmtpConfig`, `EmailEnvelopeConfig`, …) know nothing
//! about env names; defaults come from those types so they are declared once. Variable names, defaults and error
//! messages are the Scala ones.

use std::path::PathBuf;
use std::sync::Arc;

use mp_notifications::email::{EmailEnvelopeConfig, EmailNotificationSender};
use mp_notifications::templates::BrandingSettings;
use mp_notifications::{
    NotificationChannel, NotificationSender, logging_sender, sender_by_channel,
};
use mp_platform_blob::{GcsBlobConfig, GcsBlobStorage, LocalFileBlobStorage};
use mp_platform_config::{self as env, EnvReader};
use mp_platform_db::DbConfig;
use mp_platform_mail::{FilteredMailClient, MailClient, Mailbox, SmtpConfig, SmtpSecurity};
use mp_platform_pdf::{PdfEngineMode, PdfRendererConfig};
use mp_shared::{BlobError, BlobStorage, EmailAddress};

use crate::http::HttpConfig;

// ── Blob & mail config ──────────────────────────────────────────────────────

/// Backing store for uploaded artwork bytes.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum BlobStorageMode {
    /// Local filesystem directory (`LocalFileBlobStorage`, default `./data/blobs`).
    File { dir: PathBuf },
    /// Google Cloud Storage bucket (`GcsBlobStorage`).
    Gcs(GcsBlobConfig),
}

impl BlobStorageMode {
    pub fn default_dir() -> PathBuf {
        PathBuf::from("./data/blobs")
    }
}

impl Default for BlobStorageMode {
    fn default() -> Self {
        BlobStorageMode::File {
            dir: Self::default_dir(),
        }
    }
}

/// Where uploaded artwork bytes are stored (download URLs are derived from keys by the HTTP layer).
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct BlobConfig {
    pub mode: BlobStorageMode,
}

impl BlobConfig {
    pub fn file(dir: impl Into<PathBuf>) -> BlobConfig {
        BlobConfig {
            mode: BlobStorageMode::File { dir: dir.into() },
        }
    }

    pub fn make_storage(&self) -> Result<Arc<dyn BlobStorage>, BlobError> {
        Ok(match &self.mode {
            BlobStorageMode::File { dir } => Arc::new(LocalFileBlobStorage::new(dir)),
            BlobStorageMode::Gcs(gcs) => Arc::new(GcsBlobStorage::make(gcs)?),
        })
    }
}

/// Outbound customer e-mail: a delivery `mode` (each entrypoint defines which modes it supports), the envelope, and
/// an optional recipient allow-list (staging: only deliver to `@company.cz` / named testers).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct MailConfig<M> {
    pub mode: M,
    pub envelope: EmailEnvelopeConfig,
    pub allow_suffixes: Vec<String>,
}

impl<M> MailConfig<M> {
    pub fn new(mode: M) -> MailConfig<M> {
        MailConfig {
            mode,
            envelope: EmailEnvelopeConfig::default(),
            allow_suffixes: Vec::new(),
        }
    }

    /// The notification sender for this config: `client(mode)` is the transport, or `None` to only log messages.
    pub fn notification_sender(
        &self,
        client: impl Fn(&M) -> Result<Option<Arc<dyn MailClient>>, String>,
    ) -> Result<Arc<dyn NotificationSender>, String> {
        Ok(match client(&self.mode)? {
            None => logging_sender(),
            Some(c) => {
                let sender: Arc<dyn NotificationSender> = Arc::new(EmailNotificationSender::new(
                    FilteredMailClient::wrap(c, &self.allow_suffixes),
                    self.envelope.clone(),
                ));
                sender_by_channel([(NotificationChannel::Email, sender)])
            }
        })
    }
}

// ── ConfigReaders ───────────────────────────────────────────────────────────

/// Scala `ConfigReaders`.
pub struct ConfigReaders;

fn email_parser(raw: &str) -> Result<EmailAddress, String> {
    EmailAddress::new(raw).map_err(|_| "invalid e-mail address".to_string())
}

impl ConfigReaders {
    /// A port variable: an integer in 1..65535.
    fn port(key: &str) -> EnvReader<Option<u16>> {
        let key_owned = key.to_string();
        env::optional::<i32>(key)
            .ensure(
                |p| p.is_none_or(|p| (1..=65535).contains(&p)),
                move |p| {
                    format!(
                        "Invalid {key_owned} '{}' (expected port 1..65535)",
                        p.expect("checked")
                    )
                },
            )
            .map(|p| p.map(|p| p as u16))
    }

    /// `HOST`, `PORT`, `CORS_ORIGINS` (`*` or exactly one origin).
    pub fn http() -> EnvReader<HttpConfig> {
        let defaults = HttpConfig::default();
        let default_cors = defaults.cors_origin.clone();
        let cors = env::csv("CORS_ORIGINS").flat_map(move |origins| match origins.as_slice() {
            [] => env::succeed(default_cors.clone()),
            [single] => env::succeed(single.clone()),
            many => env::fail(format!(
                "CORS_ORIGINS accepts `*` or a single origin, got: {}",
                many.join(", ")
            )),
        });
        let default_port = defaults.port;
        EnvReader::product((
            env::with_default("HOST", defaults.host),
            Self::port("PORT").map(move |p| p.unwrap_or(default_port)),
            cors,
        ))
        .map(|(host, port, cors_origin)| HttpConfig {
            host,
            port,
            cors_origin,
        })
    }

    /// `DATABASE_URL` (required unless `default_url` is given), `DATABASE_USER`, `DATABASE_PASSWORD`,
    /// `DATABASE_POOL_SIZE`.
    pub fn db(default_url: Option<&str>) -> EnvReader<DbConfig> {
        let url = match default_url {
            None => env::required::<String>(
                "DATABASE_URL",
                "e.g. postgresql://localhost:5432/printcraft",
            ),
            Some(default) => env::with_default("DATABASE_URL", default.to_string()),
        };
        EnvReader::product((
            url,
            env::with_default("DATABASE_USER", "printcraft".to_string()),
            env::with_default("DATABASE_PASSWORD", "printcraft".to_string()),
            env::with_default("DATABASE_POOL_SIZE", DbConfig::DEFAULT_MAX_POOL_SIZE as i32).ensure(
                |n| *n > 0,
                |n| format!("Invalid DATABASE_POOL_SIZE '{n}' (expected positive integer)"),
            ),
        ))
        .map(|(url, user, password, pool)| {
            DbConfig::new(url, user, password).with_max_pool_size(pool as u32)
        })
    }

    /// `GCS_BUCKET` (required), `GCS_PROJECT_ID`, `GCS_KEY_PREFIX`, `GCS_CREDENTIALS_FILE`, `GCS_CREDENTIALS_JSON`,
    /// `GCS_ENDPOINT`.
    pub fn gcs() -> EnvReader<GcsBlobConfig> {
        EnvReader::product((
            env::required::<String>("GCS_BUCKET", "required when BLOB_STORAGE=gcs"),
            env::optional::<String>("GCS_PROJECT_ID"),
            env::optional::<String>("GCS_KEY_PREFIX"),
            env::optional::<PathBuf>("GCS_CREDENTIALS_FILE"),
            env::optional::<String>("GCS_CREDENTIALS_JSON"),
            env::optional::<String>("GCS_ENDPOINT"),
        ))
        .map(
            |(bucket, project_id, key_prefix, credentials_file, credentials_json, endpoint)| {
                GcsBlobConfig {
                    bucket,
                    project_id,
                    key_prefix,
                    credentials_file,
                    credentials_json,
                    endpoint,
                }
            },
        )
        .ensure(
            |c| !(c.credentials_file.is_some() && c.credentials_json.is_some()),
            |_| "Set at most one of GCS_CREDENTIALS_FILE or GCS_CREDENTIALS_JSON".to_string(),
        )
    }

    /// `BLOB_STORAGE` (`file` default | `gcs`), `BLOB_DIR` (when `file`), `GCS_*` (when `gcs`).
    pub fn blobs() -> EnvReader<BlobConfig> {
        env::one_of(
            "BLOB_STORAGE",
            "file",
            [
                (
                    "file",
                    env::with_default("BLOB_DIR", BlobStorageMode::default_dir())
                        .map(|dir| BlobStorageMode::File { dir }),
                ),
                ("gcs", Self::gcs().map(BlobStorageMode::Gcs)),
            ],
        )
        .flatten()
        .map(|mode| BlobConfig { mode })
    }

    /// `SMTP_HOST` (required), `SMTP_SECURITY` (`starttls` | `tls` / `smtps` | `plain`), `SMTP_PORT` (defaults per
    /// security), `SMTP_USER`, `SMTP_PASSWORD`.
    pub fn smtp() -> EnvReader<SmtpConfig> {
        let security = env::one_of(
            "SMTP_SECURITY",
            "starttls",
            [
                ("starttls", SmtpSecurity::StartTls),
                ("tls", SmtpSecurity::Tls),
                ("smtps", SmtpSecurity::Tls),
                ("plain", SmtpSecurity::Plain),
            ],
        );
        EnvReader::product((
            env::required::<String>("SMTP_HOST", "required when MAIL=smtp"),
            security,
            Self::port("SMTP_PORT"),
            env::optional::<String>("SMTP_USER"),
            env::optional::<String>("SMTP_PASSWORD"),
        ))
        .map(|(host, security, port, username, password)| SmtpConfig {
            username,
            password,
            ..SmtpConfig::with(host, port.unwrap_or(security.default_port()), security)
        })
    }

    /// `MAIL_FROM`, `MAIL_FROM_NAME`, `MAIL_REPLY_TO`.
    pub fn envelope() -> EnvReader<EmailEnvelopeConfig> {
        let defaults = EmailEnvelopeConfig::default();
        EnvReader::product((
            env::with_default_with("MAIL_FROM", defaults.from.email.clone(), email_parser),
            env::with_default(
                "MAIL_FROM_NAME",
                defaults.from.name.clone().unwrap_or_default(),
            ),
            env::optional_with("MAIL_REPLY_TO", email_parser),
        ))
        .map(|(from, name, reply_to)| EmailEnvelopeConfig {
            from: Mailbox::named(from, name),
            reply_to,
        })
    }

    /// `MAIL` picks the delivery mode among `modes` (default `log`), plus the envelope and `MAIL_ALLOW_SUFFIXES`.
    pub fn mail<M: Clone + Send + Sync + 'static>(
        modes: Vec<(&'static str, EnvReader<M>)>,
    ) -> EnvReader<MailConfig<M>> {
        EnvReader::product((
            env::one_of("MAIL", "log", modes).flatten(),
            Self::envelope(),
            env::csv("MAIL_ALLOW_SUFFIXES").map(|suffixes| {
                let mut out: Vec<String> = Vec::new();
                for s in suffixes.into_iter().map(|s| s.to_lowercase()) {
                    if !out.contains(&s) {
                        out.push(s);
                    }
                }
                out
            }),
        ))
        .map(|(mode, envelope, allow_suffixes)| MailConfig {
            mode,
            envelope,
            allow_suffixes,
        })
    }

    /// `STOREFRONT_URL` → the order links in customer e-mails (*My account*, or a guest order's own page); without it
    /// (and without a `default_url`) e-mails carry no links.
    pub fn branding(default_url: Option<&str>) -> EnvReader<BrandingSettings> {
        let default_url = default_url.map(str::to_string);
        env::optional::<String>("STOREFRONT_URL").map(move |url| BrandingSettings {
            storefront_url: url.or_else(|| default_url.clone()),
            ..BrandingSettings::default()
        })
    }

    /// Manufacturing PDF pipeline config: `PDF_RENDERER` (`auto` default | `chromium` | `jvm` | `stub`),
    /// `CHROME_BIN`, `GS_BIN`, `PDF_ICC_DIR`, `PDF_FONTS_DIR`, `PDF_REQUIRE_GHOSTSCRIPT`, `PDF_ALLOW_REMOTE_FONTS`,
    /// `PDF_TIMEOUT_SECONDS`. (Parsed for parity; the Rust server always uses the stub renderer.)
    pub fn pdf() -> EnvReader<PdfRendererConfig> {
        let defaults = PdfRendererConfig::default();
        let mode = env::one_of(
            "PDF_RENDERER",
            "auto",
            [
                ("auto", PdfEngineMode::Auto),
                ("chromium", PdfEngineMode::Chromium),
                ("jvm", PdfEngineMode::JvmOnly),
                ("stub", PdfEngineMode::Stub),
            ],
        );
        EnvReader::product((
            mode,
            env::optional::<PathBuf>("CHROME_BIN"),
            env::optional::<PathBuf>("GS_BIN"),
            env::optional::<PathBuf>("PDF_ICC_DIR"),
            env::optional::<PathBuf>("PDF_FONTS_DIR"),
            env::with_default("PDF_REQUIRE_GHOSTSCRIPT", defaults.require_ghostscript),
            env::with_default("PDF_ALLOW_REMOTE_FONTS", defaults.allow_remote_fonts),
            env::with_default("PDF_TIMEOUT_SECONDS", defaults.timeout_seconds).ensure(
                |n| *n > 0,
                |n| format!("Invalid PDF_TIMEOUT_SECONDS '{n}' (expected positive integer)"),
            ),
        ))
        .map(
            |(
                mode,
                chrome_bin,
                gs_bin,
                icc_dir,
                fonts_dir,
                require_ghostscript,
                allow_remote_fonts,
                timeout_seconds,
            )| PdfRendererConfig {
                mode,
                chrome_bin,
                gs_bin,
                icc_dir,
                fonts_dir,
                require_ghostscript,
                allow_remote_fonts,
                timeout_seconds,
            },
        )
    }
}

// ── Production config ───────────────────────────────────────────────────────

/// Outbound mail delivery supported by the production binary (no file drop).
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ProdMailMode {
    /// Written to the server log (staging smoke tests before SMTP is configured).
    Log,
    /// Sent over SMTP (optionally restricted by `MAIL_ALLOW_SUFFIXES` on staging).
    Smtp(SmtpConfig),
}

/// Production server configuration: PostgreSQL + blob storage (local filesystem or GCS) + ARES company registry.
/// `db` is mandatory; there is no in-memory storage, offline company registry, file-drop mail or demo seeding.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ProdConfig {
    pub http: HttpConfig,
    pub db: DbConfig,
    pub blobs: BlobConfig,
    pub mail: MailConfig<ProdMailMode>,
    pub branding: BrandingSettings,
    pub pdf: PdfRendererConfig,
}

impl ProdConfig {
    pub fn reader() -> EnvReader<ProdConfig> {
        EnvReader::product((
            ConfigReaders::http(),
            ConfigReaders::db(None),
            ConfigReaders::blobs(),
            ConfigReaders::mail(vec![
                ("log", env::succeed(ProdMailMode::Log)),
                ("smtp", ConfigReaders::smtp().map(ProdMailMode::Smtp)),
            ]),
            ConfigReaders::branding(None),
            ConfigReaders::pdf(),
        ))
        .map(|(http, db, blobs, mail, branding, pdf)| ProdConfig {
            http,
            db,
            blobs,
            mail,
            branding,
            pdf,
        })
    }

    pub fn from_env(env: &env::Env) -> Result<ProdConfig, String> {
        Self::reader().parse(env)
    }

    pub fn load() -> Result<ProdConfig, String> {
        Self::reader().load()
    }
}

// ── Dev configs ─────────────────────────────────────────────────────────────

/// Where IČO / DIČ company autofill looks companies up in local dev / tests.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum CompanyRegistryMode {
    /// The real ARES registry (cached).
    #[default]
    Ares,
    /// Offline demo fixtures (`SampleCompanyRegistry`) — tests and air-gapped development.
    Sample,
}

/// Where customer e-mails go in local dev.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum DevMailMode {
    /// Written to the server log (default).
    Log,
    /// Written as `.eml` + `.html` files into a folder.
    File(PathBuf),
    /// Sent over SMTP (e.g. a local Mailpit catcher).
    Smtp(SmtpConfig),
}

/// Scala `DevConfigReaders`.
pub struct DevConfigReaders;

impl DevConfigReaders {
    /// The local storefront (`./scripts/dev.scala frontend-api`, port 3000); `STOREFRONT_URL` overrides it.
    pub const DEFAULT_STOREFRONT_URL: &'static str = "http://localhost:3000/";

    pub fn default_branding() -> BrandingSettings {
        BrandingSettings {
            storefront_url: Some(Self::DEFAULT_STOREFRONT_URL.to_string()),
            ..BrandingSettings::default()
        }
    }

    pub fn branding() -> EnvReader<BrandingSettings> {
        ConfigReaders::branding(Some(Self::DEFAULT_STOREFRONT_URL))
    }

    pub fn company_registry() -> EnvReader<CompanyRegistryMode> {
        env::one_of(
            "COMPANY_REGISTRY",
            "ares",
            [
                ("ares", CompanyRegistryMode::Ares),
                ("sample", CompanyRegistryMode::Sample),
            ],
        )
    }

    pub fn mail() -> EnvReader<MailConfig<DevMailMode>> {
        ConfigReaders::mail(vec![
            ("log", env::succeed(DevMailMode::Log)),
            (
                "file",
                env::with_default("MAIL_DIR", PathBuf::from("./data/mail")).map(DevMailMode::File),
            ),
            ("smtp", ConfigReaders::smtp().map(DevMailMode::Smtp)),
        ])
    }
}

/// Zero-DB in-memory local API development (`dev-memory`); runs with no environment variables at all.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct MemoryConfig {
    pub http: HttpConfig,
    pub company_registry: CompanyRegistryMode,
    pub mail: MailConfig<DevMailMode>,
    pub branding: BrandingSettings,
    pub pdf: PdfRendererConfig,
}

impl Default for MemoryConfig {
    fn default() -> Self {
        MemoryConfig {
            http: HttpConfig::default(),
            company_registry: CompanyRegistryMode::Ares,
            mail: MailConfig::new(DevMailMode::Log),
            branding: DevConfigReaders::default_branding(),
            pdf: PdfRendererConfig::default(),
        }
    }
}

impl MemoryConfig {
    pub fn reader() -> EnvReader<MemoryConfig> {
        EnvReader::product((
            ConfigReaders::http(),
            DevConfigReaders::company_registry(),
            DevConfigReaders::mail(),
            DevConfigReaders::branding(),
            ConfigReaders::pdf(),
        ))
        .map(
            |(http, company_registry, mail, branding, pdf)| MemoryConfig {
                http,
                company_registry,
                mail,
                branding,
                pdf,
            },
        )
    }

    pub fn from_env(env: &env::Env) -> Result<MemoryConfig, String> {
        Self::reader().parse(env)
    }

    pub fn load() -> Result<MemoryConfig, String> {
        Self::reader().load()
    }
}

/// Local PostgreSQL development (`dev-postgres`) with demo seeding; defaults match the root `docker-compose.yml`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DevPostgresConfig {
    pub http: HttpConfig,
    pub db: DbConfig,
    pub blobs: BlobConfig,
    pub seed_demo_data: bool,
    pub company_registry: CompanyRegistryMode,
    pub mail: MailConfig<DevMailMode>,
    pub branding: BrandingSettings,
    pub pdf: PdfRendererConfig,
}

impl DevPostgresConfig {
    pub const DEFAULT_LOCAL_DB_URL: &'static str = "postgresql://localhost:5432/printcraft";

    pub fn reader() -> EnvReader<DevPostgresConfig> {
        EnvReader::product((
            ConfigReaders::http(),
            ConfigReaders::db(Some(Self::DEFAULT_LOCAL_DB_URL)),
            ConfigReaders::blobs(),
            env::with_default("SEED_DEMO_DATA", true),
            DevConfigReaders::company_registry(),
            DevConfigReaders::mail(),
            DevConfigReaders::branding(),
            ConfigReaders::pdf(),
        ))
        .map(
            |(http, db, blobs, seed_demo_data, company_registry, mail, branding, pdf)| {
                DevPostgresConfig {
                    http,
                    db,
                    blobs,
                    seed_demo_data,
                    company_registry,
                    mail,
                    branding,
                    pdf,
                }
            },
        )
    }

    pub fn from_env(env: &env::Env) -> Result<DevPostgresConfig, String> {
        Self::reader().parse(env)
    }

    pub fn load() -> Result<DevPostgresConfig, String> {
        Self::reader().load()
    }
}

impl Default for DevPostgresConfig {
    fn default() -> Self {
        DevPostgresConfig {
            http: HttpConfig::default(),
            db: DbConfig::new(Self::DEFAULT_LOCAL_DB_URL, "printcraft", "printcraft"),
            blobs: BlobConfig::default(),
            seed_demo_data: true,
            company_registry: CompanyRegistryMode::Ares,
            mail: MailConfig::new(DevMailMode::Log),
            branding: DevConfigReaders::default_branding(),
            pdf: PdfRendererConfig::default(),
        }
    }
}
