//! `mp-server prod | dev-memory | dev-postgres` — the Scala `ProdMain`, `MemoryMain` and `DevPostgresMain`.

use std::process::ExitCode;

use mp_artwork::ArtworkStoragePolicy;
use mp_server::app::{self, AppServer};
use mp_server::cli::{self, Command};
use mp_server::{DevPostgresConfig, HttpConfig, MemoryConfig, ProdConfig};
use tracing_subscriber::EnvFilter;

#[tokio::main]
async fn main() -> ExitCode {
    tracing_subscriber::fmt()
        .with_env_filter(
            EnvFilter::try_from_default_env().unwrap_or_else(|_| EnvFilter::new("info")),
        )
        .with_writer(std::io::stderr)
        .init();
    let cli = match cli::parse(std::env::args().skip(1)) {
        Ok(Some(cli)) => cli,
        Ok(None) => {
            println!("{}", cli::USAGE);
            return ExitCode::SUCCESS;
        }
        Err(e) => {
            eprintln!("{e}");
            return ExitCode::from(2);
        }
    };
    match run(&cli).await {
        Ok(()) => ExitCode::SUCCESS,
        Err(e) => {
            tracing::error!("{e}");
            ExitCode::FAILURE
        }
    }
}

fn with_overrides(mut http: HttpConfig, cli: &cli::Cli) -> HttpConfig {
    if let Some(host) = &cli.host {
        http.host = host.clone();
    }
    if let Some(port) = cli.port {
        http.port = port;
    }
    http
}

async fn run(cli: &cli::Cli) -> Result<(), String> {
    let policy = ArtworkStoragePolicy::default();
    let (rt, http) = match cli.command {
        Command::Prod => {
            let cfg = ProdConfig::load()?;
            tracing::info!("Starting production server: {cfg:?}");
            (app::prod_runtime(&cfg).await?, cfg.http)
        }
        Command::DevMemory => {
            let cfg = MemoryConfig::load()?;
            tracing::info!("Starting in-memory dev server: {cfg:?}");
            (app::memory_runtime(&cfg).await?, cfg.http)
        }
        Command::DevPostgres => {
            let cfg = DevPostgresConfig::load()?;
            tracing::info!("Starting dev PostgreSQL server: {cfg:?}");
            (app::dev_postgres_runtime(&cfg).await?, cfg.http)
        }
    };
    let http = with_overrides(http, cli);
    AppServer::run(rt, &http, policy, cli.throttles())
        .await
        .map_err(|e| format!("HTTP server failed: {e}"))
}
