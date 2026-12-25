//! Shared PostgreSQL fixture for `db` contract tests and server E2E tests (Scala `PostgresTestSupport`).
//!
//! By default ONE throwaway PostgreSQL 17 container per test process is started with Testcontainers (lazily, on the
//! first call, and removed again when the process exits). Set `TEST_DATABASE_URL` (e.g.
//! `postgresql://user:pw@127.0.0.1:5432/postgres`, a role allowed to `CREATE DATABASE`) to use an existing server
//! instead.
//!
//! Every [`fresh_database`] call creates a brand-new, freshly migrated database with its own connection pool bound to
//! the calling test's tokio runtime, so tests are isolated (and may run concurrently, each `#[tokio::test]` on its own
//! runtime) without paying a container start each.
//!
//! The container is started and owned by a dedicated thread running its own tokio runtime, so no Docker client or
//! container handle is ever tied to a test runtime that has already finished.
//!
//! Docker endpoint: `DOCKER_HOST` when set; otherwise Testcontainers' defaults (`/var/run/docker.sock`,
//! `~/.docker/run/docker.sock`, …) and, when none of them exists, the active Docker CLI context's endpoint
//! (`docker context inspect`) — this makes colima / OrbStack / Podman work without configuration. Testcontainers-rs
//! has no Ryuk reaper (so `TESTCONTAINERS_RYUK_DISABLED` is irrelevant): the container is removed by an `atexit` hook
//! when the test process exits normally; a killed process can leave a container labelled `mp-platform-db=test`
//! behind (`docker rm -f $(docker ps -aq --filter label=mp-platform-db=test)`).

use std::path::Path;
use std::sync::atomic::{AtomicU32, Ordering};
use std::sync::mpsc;
use std::sync::{Mutex, OnceLock};
use std::time::Duration;

use sqlx::postgres::PgConnectOptions;
use sqlx::{ConnectOptions, Connection, Executor, PgConnection};

use crate::config::DbConfig;
use crate::database::Database;
use crate::migrations::MigrationSet;

pub const IMAGE_NAME: &str = "postgres";
pub const IMAGE_TAG: &str = "17-alpine";
pub const USER: &str = "printcraft";
pub const PASSWORD: &str = "printcraft";

/// A PostgreSQL server the tests create their databases on.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Server {
    pub host: String,
    pub port: u16,
    pub user: String,
    pub password: String,
}

impl Server {
    /// Connection settings of `database` on this server (pool of 4, like Scala).
    pub fn config(&self, database: &str) -> DbConfig {
        DbConfig::new(
            format!("postgresql://{}:{}/{database}", self.host, self.port),
            &self.user,
            &self.password,
        )
        .with_max_pool_size(4)
    }

    fn options(&self, database: &str) -> PgConnectOptions {
        PgConnectOptions::new()
            .host(&self.host)
            .port(self.port)
            .username(&self.user)
            .password(&self.password)
            .database(database)
            .disable_statement_logging()
    }
}

static SERVER: OnceLock<Result<Server, String>> = OnceLock::new();
static SHUTDOWN: Mutex<Option<mpsc::Sender<mpsc::SyncSender<()>>>> = Mutex::new(None);
static CREATED: Mutex<Vec<String>> = Mutex::new(Vec::new());
static DB_COUNTER: AtomicU32 = AtomicU32::new(0);
static RUN_ID: OnceLock<String> = OnceLock::new();

/// The process-wide server (`TEST_DATABASE_URL`, or a container started on first use). Panics with a hint when no
/// server can be started.
pub async fn server() -> Server {
    if let Some(found) = SERVER.get() {
        return found.clone().unwrap_or_else(|e| panic!("{e}"));
    }
    let resolved = tokio::task::spawn_blocking(|| SERVER.get_or_init(resolve_server).clone())
        .await
        .expect("PostgreSQL test server initialisation panicked");
    resolved.unwrap_or_else(|e| panic!("{e}"))
}

/// Creates a brand-new empty database and returns its connection settings.
pub async fn fresh_database_config() -> DbConfig {
    let srv = server().await;
    let name = format!(
        "printcraft_test_{}_{}",
        run_id(),
        DB_COUNTER.fetch_add(1, Ordering::SeqCst) + 1
    );
    let mut admin = admin_connection(&srv).await;
    admin
        .execute(format!("CREATE DATABASE {name}").as_str())
        .await
        .unwrap_or_else(|e| panic!("CREATE DATABASE {name} failed: {e}"));
    let _ = admin.close().await;
    CREATED
        .lock()
        .expect("created databases")
        .push(name.clone());
    srv.config(&name)
}

/// A fresh database with the platform set and `sets` migrated (Scala `PostgresTestSupport.database(sets)`); its
/// pool belongs to the calling runtime. Panics when the database cannot be created or migrated.
pub async fn fresh_database(sets: impl IntoIterator<Item = MigrationSet>) -> Database {
    let sets: Vec<MigrationSet> = sets.into_iter().collect();
    let config = fresh_database_config().await;
    Database::connect(&config, &sets)
        .await
        .unwrap_or_else(|e| panic!("test database {config}: {e}"))
}

fn run_id() -> &'static str {
    RUN_ID.get_or_init(|| {
        let nanos = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map(|d| d.as_nanos())
            .unwrap_or_default();
        let mut n = (nanos as u64 ^ u64::from(std::process::id())) & 0xffff_ffff;
        let mut out = Vec::new();
        loop {
            out.push(char::from_digit((n % 36) as u32, 36).expect("base 36"));
            n /= 36;
            if n == 0 {
                break;
            }
        }
        out.iter().rev().collect()
    })
}

/// Connects to the server's `postgres` database, retrying for a while (port forwarding of a just-started
/// container may lag behind its readiness log line).
async fn admin_connection(srv: &Server) -> PgConnection {
    let mut attempt = 0;
    loop {
        match PgConnection::connect_with(&srv.options("postgres")).await {
            Ok(c) => return c,
            Err(e) if attempt < 60 => {
                attempt += 1;
                tracing::debug!("waiting for PostgreSQL at {}:{}: {e}", srv.host, srv.port);
                tokio::time::sleep(Duration::from_millis(500)).await;
            }
            Err(e) => panic!(
                "cannot connect to the PostgreSQL test server {}:{}: {e}",
                srv.host, srv.port
            ),
        }
    }
}

fn resolve_server() -> Result<Server, String> {
    let server = match external_server()? {
        Some(srv) => srv,
        None => start_container()?,
    };
    register_exit_hook();
    Ok(server)
}

/// `TEST_DATABASE_URL` → an existing server (credentials in the URL's user-info).
fn external_server() -> Result<Option<Server>, String> {
    let Some(raw) = std::env::var("TEST_DATABASE_URL")
        .ok()
        .map(|v| v.trim().to_string())
        .filter(|v| !v.is_empty())
    else {
        return Ok(None);
    };
    let (jdbc, user, password) = DbConfig::new(raw.clone(), USER, PASSWORD).jdbc();
    let has_user_info = jdbc != format!("jdbc:{}", raw.strip_prefix("jdbc:").unwrap_or(&raw));
    let (user, password) = if has_user_info {
        (user, password)
    } else {
        (USER.to_string(), PASSWORD.to_string())
    };
    let after = jdbc
        .split_once("://")
        .map(|(_, rest)| rest)
        .ok_or_else(|| format!("invalid TEST_DATABASE_URL '{raw}'"))?;
    let authority = after.split(['/', '?']).next().unwrap_or_default();
    let (host, port) = match authority.rsplit_once(':') {
        Some((h, p)) => (
            h.to_string(),
            p.parse::<u16>()
                .map_err(|_| format!("invalid port in TEST_DATABASE_URL '{raw}'"))?,
        ),
        None => (authority.to_string(), 5432),
    };
    Ok(Some(Server {
        host,
        port,
        user,
        password,
    }))
}

/// Starts the shared container on a dedicated thread + runtime that owns it until the process exits.
fn start_container() -> Result<Server, String> {
    configure_docker_host();
    let (ready_tx, ready_rx) = mpsc::channel::<Result<Server, String>>();
    let (shutdown_tx, shutdown_rx) = mpsc::channel::<mpsc::SyncSender<()>>();
    std::thread::Builder::new()
        .name("mp-postgres-testcontainer".into())
        .spawn(move || container_thread(ready_tx, shutdown_rx))
        .map_err(|e| format!("cannot spawn the PostgreSQL container thread: {e}"))?;
    let server = ready_rx
        .recv()
        .map_err(|_| "the PostgreSQL container thread died".to_string())??;
    *SHUTDOWN.lock().expect("shutdown channel") = Some(shutdown_tx);
    Ok(server)
}

fn container_thread(
    ready: mpsc::Sender<Result<Server, String>>,
    shutdown: mpsc::Receiver<mpsc::SyncSender<()>>,
) {
    use testcontainers::ImageExt;
    use testcontainers::runners::AsyncRunner;
    use testcontainers_modules::postgres::Postgres;

    let runtime = match tokio::runtime::Builder::new_multi_thread()
        .worker_threads(1)
        .enable_all()
        .build()
    {
        Ok(rt) => rt,
        Err(e) => {
            let _ = ready.send(Err(format!("cannot build the container runtime: {e}")));
            return;
        }
    };
    let started = runtime.block_on(async {
        let container = Postgres::default()
            .with_user(USER)
            .with_password(PASSWORD)
            .with_db_name("postgres")
            .with_tag(IMAGE_TAG)
            .with_label("mp-platform-db", "test")
            .with_cmd([
                "postgres",
                "-c",
                "max_connections=500",
                "-c",
                "fsync=off",
                "-c",
                "synchronous_commit=off",
                "-c",
                "full_page_writes=off",
            ])
            .with_startup_timeout(Duration::from_secs(120))
            .start()
            .await
            .map_err(|e| docker_hint(&e.to_string()))?;
        let host = container
            .get_host()
            .await
            .map_err(|e| e.to_string())?
            .to_string();
        let port = container
            .get_host_port_ipv4(5432)
            .await
            .map_err(|e| e.to_string())?;
        Ok::<_, String>((
            container,
            Server {
                host,
                port,
                user: USER.into(),
                password: PASSWORD.into(),
            },
        ))
    });
    let container = match started {
        Ok((container, server)) => {
            let _ = ready.send(Ok(server));
            container
        }
        Err(e) => {
            let _ = ready.send(Err(e));
            return;
        }
    };
    // Park until the exit hook asks for removal (the sender lives in a static, so this only returns on request).
    if let Ok(ack) = shutdown.recv() {
        runtime.block_on(async {
            let _ = tokio::time::timeout(Duration::from_secs(20), container.rm()).await;
        });
        let _ = ack.send(());
    }
}

fn docker_hint(error: &str) -> String {
    format!(
        "cannot start the PostgreSQL test container ({IMAGE_NAME}:{IMAGE_TAG}): {error}\n\
         Start Docker (e.g. `colima start`), set DOCKER_HOST, or set TEST_DATABASE_URL to an existing server \
         (a role with CREATEDB)."
    )
}

/// Testcontainers reads `DOCKER_HOST` but not Docker CLI contexts (colima, OrbStack, …): when `DOCKER_HOST` is unset
/// and no default socket exists, use the active context's endpoint (like the Scala build's `dockerTestEnv`).
fn configure_docker_host() {
    if std::env::var_os("DOCKER_HOST").is_some() {
        return;
    }
    let home = std::env::var_os("HOME").map(std::path::PathBuf::from);
    let defaults = [
        Some(std::path::PathBuf::from("/var/run/docker.sock")),
        std::env::var_os("XDG_RUNTIME_DIR").map(|d| Path::new(&d).join(".docker/run/docker.sock")),
        home.as_ref().map(|h| h.join(".docker/run/docker.sock")),
        home.as_ref().map(|h| h.join(".docker/desktop/docker.sock")),
    ];
    if defaults.iter().flatten().any(|p| p.exists()) {
        return;
    }
    let endpoint = std::process::Command::new("docker")
        .args([
            "context",
            "inspect",
            "--format",
            "{{.Endpoints.docker.Host}}",
        ])
        .output()
        .ok()
        .filter(|o| o.status.success())
        .map(|o| String::from_utf8_lossy(&o.stdout).trim().to_string())
        .filter(|h| !h.is_empty());
    if let Some(host) = endpoint {
        tracing::info!("Testcontainers: using the active Docker context endpoint {host}");
        // SAFETY: set once, before the first Docker call, while holding the server `OnceLock` initialisation; all
        // readers (`std::env::var` in Testcontainers) go through std's environment lock.
        unsafe { std::env::set_var("DOCKER_HOST", host) };
    }
}

fn register_exit_hook() {
    extern "C" fn on_exit() {
        cleanup();
    }
    // SAFETY: registers a plain `extern "C"` function; called once (inside the server `OnceLock` initialisation).
    unsafe {
        libc::atexit(on_exit);
    }
}

/// Removes the container (or, for an external server, drops the databases created by this process).
fn cleanup() {
    let sender = SHUTDOWN.lock().ok().and_then(|mut s| s.take());
    if let Some(sender) = sender {
        let (ack_tx, ack_rx) = mpsc::sync_channel(1);
        if sender.send(ack_tx).is_ok() {
            let _ = ack_rx.recv_timeout(Duration::from_secs(25));
        }
        return;
    }
    let Some(Ok(srv)) = SERVER.get() else { return };
    let names: Vec<String> = CREATED
        .lock()
        .map(|mut c| std::mem::take(&mut *c))
        .unwrap_or_default();
    if names.is_empty() {
        return;
    }
    let srv = srv.clone();
    // A fresh thread + runtime: the process is exiting, no test runtime is usable any more.
    let _ = std::thread::spawn(move || {
        let Ok(rt) = tokio::runtime::Builder::new_current_thread()
            .enable_all()
            .build()
        else {
            return;
        };
        rt.block_on(async {
            let _ = tokio::time::timeout(Duration::from_secs(20), async {
                if let Ok(mut admin) = PgConnection::connect_with(&srv.options("postgres")).await {
                    for name in names {
                        let _ = admin
                            .execute(
                                format!("DROP DATABASE IF EXISTS {name} WITH (FORCE)").as_str(),
                            )
                            .await;
                    }
                    let _ = admin.close().await;
                }
            })
            .await;
        });
    })
    .join();
}
