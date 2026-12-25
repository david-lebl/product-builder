//! Runtimes built from configuration (Scala `DevRuntime`, `PostgresRuntime.prod`) and the server lifecycle (Scala
//! `AppServer.run`: background loops + HTTP server, here with graceful shutdown on SIGINT / SIGTERM).

use std::net::SocketAddr;
use std::sync::Arc;

use mp_artwork::ArtworkStoragePolicy;
use mp_customers::CompanyRegistry;
use mp_customers::ares::AresCompanyRegistry;
use mp_customers::company_registry::{DEFAULT_CACHE_MAX_ENTRIES, cached, default_cache_ttl};
use mp_design::StubPdfRenderer;
use mp_notifications::NotificationSender;
use mp_notifications::templates::EmailNotificationRenderer;
use mp_platform_mail::{FileDropMailClient, MailClient, SmtpClient};
use mp_shared::InMemoryBlobStorage;
use mp_wiring::{
    AppRuntime, BackgroundTasks, DevRuntime, PostgresParams, PostgresRuntime, ShowcaseOptions,
};
use tokio::net::TcpListener;
use tokio_util::sync::CancellationToken;

use crate::config::{
    CompanyRegistryMode, DevMailMode, DevPostgresConfig, MailConfig, MemoryConfig, ProdConfig,
    ProdMailMode,
};
use crate::http::{self, API_TITLE, HttpConfig, Throttles};

// ── Runtimes ────────────────────────────────────────────────────────────────

/// The company registry behind IČO / DIČ autofill: cached ARES, or the offline demo fixtures.
pub fn company_registry(mode: CompanyRegistryMode) -> Arc<dyn CompanyRegistry> {
    match mode {
        CompanyRegistryMode::Ares => ares_registry(),
        CompanyRegistryMode::Sample => mp_demo_data::sample_company_registry::registry(),
    }
}

/// Scala `CompanyRegistry.cached(AresCompanyRegistry())`.
pub fn ares_registry() -> Arc<dyn CompanyRegistry> {
    cached(
        Arc::new(AresCompanyRegistry::default()),
        default_cache_ttl(),
        DEFAULT_CACHE_MAX_ENTRIES,
    )
}

fn smtp_client(smtp: &mp_platform_mail::SmtpConfig) -> Result<Arc<dyn MailClient>, String> {
    SmtpClient::new(smtp.clone())
        .map(|c| Arc::new(c) as Arc<dyn MailClient>)
        .map_err(|e| e.message)
}

/// Customer notification delivery in local development (log, file drop or SMTP).
pub fn dev_notification_sender(
    mail: &MailConfig<DevMailMode>,
) -> Result<Arc<dyn NotificationSender>, String> {
    mail.notification_sender(|mode| match mode {
        DevMailMode::Log => Ok(None),
        DevMailMode::File(dir) => Ok(Some(Arc::new(FileDropMailClient::new(dir.clone())))),
        DevMailMode::Smtp(smtp) => smtp_client(smtp).map(Some),
    })
}

/// Zero-DB in-memory sample showcase runtime behind HTTP (Scala `DevRuntime.memory`).
pub async fn memory_runtime(cfg: &MemoryConfig) -> Result<AppRuntime, String> {
    let options = ShowcaseOptions {
        blob_storage: Some(Arc::new(InMemoryBlobStorage::new())),
        storage_policy: ArtworkStoragePolicy::default(),
        company_registry: Some(company_registry(cfg.company_registry)),
        notification_renderer: Arc::new(EmailNotificationRenderer::new(cfg.branding.clone())),
        notification_sender: dev_notification_sender(&cfg.mail)?,
        pdf_renderer: Arc::new(|_| StubPdfRenderer::shared()),
        ..ShowcaseOptions::default()
    };
    Ok(DevRuntime::memory(options).await)
}

/// Local PostgreSQL runtime, seeded with the full demo data set or only catalog & pricing (Scala
/// `DevRuntime.postgres`).
pub async fn dev_postgres_runtime(cfg: &DevPostgresConfig) -> Result<AppRuntime, String> {
    let blobs = cfg.blobs.make_storage().map_err(|e| e.message())?;
    let params = PostgresParams {
        notification_renderer: Arc::new(EmailNotificationRenderer::new(cfg.branding.clone())),
        notification_sender: dev_notification_sender(&cfg.mail)?,
        ..PostgresParams::new(blobs, company_registry(cfg.company_registry))
    };
    DevRuntime::postgres(&cfg.db, params, cfg.seed_demo_data).await
}

/// Full production runtime (Scala `PostgresRuntime.prod`): Postgres + configured blobs + cached ARES +
/// catalog/pricing bootstrap only (never demo data).
pub async fn prod_runtime(cfg: &ProdConfig) -> Result<AppRuntime, String> {
    let blobs = cfg.blobs.make_storage().map_err(|e| e.message())?;
    let sender = cfg.mail.notification_sender(|mode| match mode {
        ProdMailMode::Log => Ok(None),
        ProdMailMode::Smtp(smtp) => smtp_client(smtp).map(Some),
    })?;
    let params = PostgresParams {
        notification_renderer: Arc::new(EmailNotificationRenderer::new(cfg.branding.clone())),
        notification_sender: sender,
        ..PostgresParams::new(blobs, ares_registry())
    };
    let svc = PostgresRuntime::init(&cfg.db, params)
        .await
        .map_err(|e| e.message())?;
    PostgresRuntime::seed_catalog_and_pricing_if_empty(&svc.db).await;
    Ok(svc.to_app_runtime())
}

// ── Server lifecycle ────────────────────────────────────────────────────────

/// A started server: its bound address, a token that stops it, and its task.
pub struct RunningServer {
    pub addr: SocketAddr,
    pub shutdown: CancellationToken,
    pub handle: tokio::task::JoinHandle<std::io::Result<()>>,
}

impl RunningServer {
    pub fn base_url(&self) -> String {
        format!("http://{}", self.addr)
    }

    /// Stops the server (graceful) and its background loops, and waits for both.
    pub async fn stop(self) -> std::io::Result<()> {
        self.shutdown.cancel();
        self.handle.await.expect("server task")
    }
}

/// Scala `AppServer`.
pub struct AppServer;

impl AppServer {
    /// Starts the background loops (housekeeping, notification dispatcher, PDF worker) and the HTTP server on
    /// `http` (port 0 = a free port). Cancelling `shutdown` stops both gracefully (in-flight requests and the loop
    /// rounds in progress finish first).
    pub async fn start(
        rt: AppRuntime,
        http: &HttpConfig,
        policy: ArtworkStoragePolicy,
        throttles: Throttles,
    ) -> std::io::Result<RunningServer> {
        let (listener, addr) = http::bind(http).await?;
        let routes = http::routes(
            rt.storefront.clone(),
            rt.backoffice.clone(),
            rt.blobs.clone(),
            &rt.storage_label,
            rt.readiness.clone(),
            &throttles,
            &policy,
        );
        let app = http::app(routes, http, &policy);
        let tasks = BackgroundTasks::spawn(&rt);
        let shutdown = tasks.token();
        let handle = tokio::spawn(serve(listener, app, tasks));
        tracing::info!(
            "{API_TITLE} listening on http://{addr} (OpenAPI: /openapi.json, Swagger UI: /docs)"
        );
        Ok(RunningServer {
            addr,
            shutdown,
            handle,
        })
    }

    /// The binaries' main loop: starts the server, prints `Listening on http://<addr>` on stdout, and runs until
    /// SIGINT / SIGTERM.
    pub async fn run(
        rt: AppRuntime,
        http: &HttpConfig,
        policy: ArtworkStoragePolicy,
        throttles: Throttles,
    ) -> std::io::Result<()> {
        let server = Self::start(rt, http, policy, throttles).await?;
        {
            use std::io::Write;
            let mut out = std::io::stdout().lock();
            writeln!(out, "Listening on {}", server.base_url())?;
            out.flush()?;
        }
        let token = server.shutdown.clone();
        tokio::spawn(async move {
            shutdown_signal().await;
            tracing::info!("Shutting down");
            token.cancel();
        });
        server.handle.await.expect("server task")
    }
}

async fn serve(
    listener: TcpListener,
    app: axum::Router,
    tasks: BackgroundTasks,
) -> std::io::Result<()> {
    let token = tasks.token();
    let result = axum::serve(listener, app)
        .with_graceful_shutdown(token.cancelled_owned())
        .await;
    tasks.shutdown().await;
    result
}

/// SIGINT (Ctrl-C) or SIGTERM (`docker stop`).
async fn shutdown_signal() {
    let ctrl_c = async {
        let _ = tokio::signal::ctrl_c().await;
    };
    #[cfg(unix)]
    let terminate = async {
        match tokio::signal::unix::signal(tokio::signal::unix::SignalKind::terminate()) {
            Ok(mut s) => {
                s.recv().await;
            }
            Err(_) => std::future::pending::<()>().await,
        }
    };
    #[cfg(not(unix))]
    let terminate = std::future::pending::<()>();
    tokio::select! {
        _ = ctrl_c => {},
        _ = terminate => {},
    }
}
