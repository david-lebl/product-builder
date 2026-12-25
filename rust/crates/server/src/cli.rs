//! Command line of the `mp-server` binary. The configuration itself comes from the environment (same variables as
//! the Scala entrypoints); flags only override the listening address and the rate limits (tests, benchmarks).

use mp_api_kernel::server::RateLimit;

use crate::http::Throttles;

pub const USAGE: &str = "\
Usage: mp-server <command> [options]

Commands:
  prod           Production server (Scala ProdMain): PostgreSQL (DATABASE_URL required) + configured blob storage
                 + ARES; bootstraps catalog & pricing only.
  dev-memory     Zero-DB in-memory demo runtime (Scala MemoryMain).
  dev-postgres   Local PostgreSQL with demo seeding (Scala DevPostgresMain; defaults match docker-compose.yml).

Options (override the environment):
  --host <host>                    Listen address (env HOST, default 0.0.0.0)
  --port <port>                    Listen port, 0 = any free port (env PORT, default 8080)
  --no-throttle                    Disable the upload and guest-session rate limits
  --upload-limit <p,g,w,trust>     Upload budget: per-client max, global max, window seconds, trust proxy headers
                                   (default 200,6000,600,false)
  --session-limit <p,g,w,trust>    Guest-session budget (default 30,3000,600,false)
  -h, --help                       Show this help

On startup the server prints `Listening on http://<addr>` on stdout (logs go to stderr; RUST_LOG filters them).";

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Command {
    Prod,
    DevMemory,
    DevPostgres,
}

#[derive(Debug, Clone, PartialEq)]
pub struct Cli {
    pub command: Command,
    pub host: Option<String>,
    pub port: Option<u16>,
    /// `None` = no throttling.
    pub upload_limit: Option<RateLimit>,
    pub session_limit: Option<RateLimit>,
}

impl Cli {
    pub fn throttles(&self) -> Throttles {
        let limiter = |l: Option<RateLimit>| {
            l.map(|l| std::sync::Arc::new(mp_api_kernel::server::RateLimiter::new(l)))
        };
        Throttles {
            uploads: limiter(self.upload_limit),
            guest_sessions: limiter(self.session_limit),
        }
    }
}

/// `Ok(None)` = help requested.
pub fn parse(args: impl IntoIterator<Item = String>) -> Result<Option<Cli>, String> {
    let mut args = args.into_iter();
    let mut command = None;
    let mut cli_host = None;
    let mut cli_port = None;
    let mut no_throttle = false;
    let mut upload_limit = RateLimit::UPLOADS;
    let mut session_limit = RateLimit::GUEST_SESSIONS;
    while let Some(arg) = args.next() {
        let mut value = |name: &str| args.next().ok_or_else(|| format!("{name} needs a value"));
        match arg.as_str() {
            "-h" | "--help" | "help" => return Ok(None),
            "prod" => command = Some(Command::Prod),
            "dev-memory" => command = Some(Command::DevMemory),
            "dev-postgres" => command = Some(Command::DevPostgres),
            "--host" => cli_host = Some(value("--host")?),
            "--port" => {
                let raw = value("--port")?;
                cli_port = Some(
                    raw.parse::<u16>()
                        .map_err(|_| format!("Invalid --port '{raw}'"))?,
                );
            }
            "--no-throttle" => no_throttle = true,
            "--upload-limit" => {
                upload_limit = rate_limit("--upload-limit", &value("--upload-limit")?)?
            }
            "--session-limit" => {
                session_limit = rate_limit("--session-limit", &value("--session-limit")?)?
            }
            other => return Err(format!("Unknown argument '{other}'\n\n{USAGE}")),
        }
    }
    let command = command.ok_or_else(|| format!("Missing command\n\n{USAGE}"))?;
    Ok(Some(Cli {
        command,
        host: cli_host,
        port: cli_port,
        upload_limit: (!no_throttle).then_some(upload_limit),
        session_limit: (!no_throttle).then_some(session_limit),
    }))
}

/// `per,global,window[,trust]`.
fn rate_limit(flag: &str, raw: &str) -> Result<RateLimit, String> {
    let parts: Vec<&str> = raw.split(',').map(str::trim).collect();
    let invalid = || {
        format!(
            "Invalid {flag} '{raw}' (expected <perClient>,<global>,<windowSeconds>[,<trustProxyHeaders>])"
        )
    };
    if !(3..=4).contains(&parts.len()) {
        return Err(invalid());
    }
    let int = |s: &str| s.parse::<i32>().ok().filter(|n| *n > 0);
    Ok(RateLimit {
        per_client_max_requests: int(parts[0]).ok_or_else(invalid)?,
        global_max_requests: int(parts[1]).ok_or_else(invalid)?,
        window_seconds: int(parts[2]).ok_or_else(invalid)?,
        trust_proxy_headers: match parts.get(3) {
            None => false,
            Some(&"true") => true,
            Some(&"false") => false,
            Some(_) => return Err(invalid()),
        },
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use pretty_assertions::assert_eq;

    fn args(raw: &str) -> Vec<String> {
        raw.split_whitespace().map(String::from).collect()
    }

    #[test]
    fn defaults_and_overrides() {
        let cli = parse(args("dev-memory")).unwrap().unwrap();
        assert_eq!(cli.command, Command::DevMemory);
        assert_eq!(cli.upload_limit, Some(RateLimit::UPLOADS));
        assert_eq!(cli.session_limit, Some(RateLimit::GUEST_SESSIONS));
        let cli = parse(args(
            "dev-postgres --host 127.0.0.1 --port 0 --upload-limit 1,2,600,true --session-limit 2,100,600",
        ))
        .unwrap()
        .unwrap();
        assert_eq!(cli.host.as_deref(), Some("127.0.0.1"));
        assert_eq!(cli.port, Some(0));
        assert_eq!(
            cli.upload_limit,
            Some(RateLimit {
                per_client_max_requests: 1,
                global_max_requests: 2,
                window_seconds: 600,
                trust_proxy_headers: true
            })
        );
        assert_eq!(cli.session_limit.unwrap().trust_proxy_headers, false);
        let off = parse(args("prod --no-throttle")).unwrap().unwrap();
        assert_eq!((off.upload_limit, off.session_limit), (None, None));
        assert!(off.throttles().uploads.is_none());
        assert_eq!(parse(args("--help")).unwrap(), None);
        assert!(parse(args("")).unwrap_err().starts_with("Missing command"));
        assert!(parse(args("dev-memory --port x")).is_err());
        assert!(parse(args("dev-memory --upload-limit 1,2")).is_err());
        assert!(
            parse(args("serve"))
                .unwrap_err()
                .starts_with("Unknown argument 'serve'")
        );
    }
}
