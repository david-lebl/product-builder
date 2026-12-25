//! `DbConfig` & `DbError` (Scala `Database.scala`).

use std::fmt;
use std::str::FromStr;

use sqlx::postgres::PgConnectOptions;

/// Connection settings for the connection pool.
///
/// `url` is `postgresql://host:port/db` or `jdbc:postgresql://host:port/db`; credentials in the URL's user-info
/// take precedence over `user` / `password`.
#[derive(Clone, PartialEq, Eq)]
pub struct DbConfig {
    pub url: String,
    pub user: String,
    pub password: String,
    pub max_pool_size: u32,
}

impl DbConfig {
    /// Scala default `maxPoolSize = 10`.
    pub const DEFAULT_MAX_POOL_SIZE: u32 = 10;

    pub fn new(
        url: impl Into<String>,
        user: impl Into<String>,
        password: impl Into<String>,
    ) -> Self {
        Self {
            url: url.into(),
            user: user.into(),
            password: password.into(),
            max_pool_size: Self::DEFAULT_MAX_POOL_SIZE,
        }
    }

    pub fn with_max_pool_size(self, max_pool_size: u32) -> Self {
        Self {
            max_pool_size,
            ..self
        }
    }

    /// The JDBC URL (`jdbc:postgresql://host:port/db`, user-info removed) and the credentials, taken from the URL
    /// when it carries them (percent-decoded).
    pub fn jdbc(&self) -> (String, String, String) {
        let trimmed = self.url.trim();
        let bare = trimmed.strip_prefix("jdbc:").unwrap_or(trimmed);
        let Some(scheme_end) = bare.find("://") else {
            return (
                format!("jdbc:{bare}"),
                self.user.clone(),
                self.password.clone(),
            );
        };
        let after = &bare[scheme_end + 3..];
        let authority = &after[..after.find('/').unwrap_or(after.len())];
        match authority.rfind('@') {
            None => (
                format!("jdbc:{bare}"),
                self.user.clone(),
                self.password.clone(),
            ),
            Some(at) => {
                let (user, password) = match authority[..at].split_once(':') {
                    Some((u, p)) => (percent_decode(u), percent_decode(p)),
                    None => (percent_decode(&authority[..at]), self.password.clone()),
                };
                let host = &authority[at + 1..];
                let url = format!(
                    "jdbc:{}{}{}",
                    &bare[..scheme_end + 3],
                    host,
                    &bare[scheme_end + 3 + authority.len()..]
                );
                (url, user, password)
            }
        }
    }

    /// sqlx connection options for this config (URL without credentials + the effective user / password).
    pub fn connect_options(&self) -> Result<PgConnectOptions, DbError> {
        let (jdbc, user, password) = self.jdbc();
        let url = jdbc.strip_prefix("jdbc:").unwrap_or(&jdbc);
        PgConnectOptions::from_str(url)
            .map(|o| o.username(&user).password(&password))
            .map_err(|e| {
                DbError::Unexpected(format!("invalid database URL {}: {e}", self.safe_url()))
            })
    }

    /// The URL with an embedded password masked.
    pub fn safe_url(&self) -> String {
        // Scala: url.replaceFirst("://([^:/@]+):([^@]+)@", "://$1:***@")
        let Some(scheme_end) = self.url.find("://") else {
            return self.url.clone();
        };
        let after = &self.url[scheme_end + 3..];
        let Some(at) = after.find('@') else {
            return self.url.clone();
        };
        match after[..at].split_once(':') {
            Some((u, p)) if !u.is_empty() && !u.contains('/') && !p.is_empty() => {
                format!("{}://{u}:***@{}", &self.url[..scheme_end], &after[at + 1..])
            }
            _ => self.url.clone(),
        }
    }
}

impl fmt::Display for DbConfig {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(
            f,
            "DbConfig({}, user={}, password=***, maxPoolSize={})",
            self.safe_url(),
            self.user,
            self.max_pool_size
        )
    }
}

impl fmt::Debug for DbConfig {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        fmt::Display::fmt(self, f)
    }
}

/// `java.net.URLDecoder.decode(s, UTF_8)`: `%XX` escapes and `+` → space.
fn percent_decode(s: &str) -> String {
    let bytes = s.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        match bytes[i] {
            b'+' => out.push(b' '),
            b'%' if i + 2 < bytes.len() => {
                let hex = |b: u8| (b as char).to_digit(16);
                match (hex(bytes[i + 1]), hex(bytes[i + 2])) {
                    (Some(h), Some(l)) => {
                        out.push((h * 16 + l) as u8);
                        i += 2;
                    }
                    _ => out.push(b'%'),
                }
            }
            b => out.push(b),
        }
        i += 1;
    }
    String::from_utf8_lossy(&out).into_owned()
}

/// Infrastructure-level database errors (confined to platform & `db` adapters).
#[derive(Debug, Clone, PartialEq, Eq, thiserror::Error)]
pub enum DbError {
    #[error("Unique constraint violation: {0}")]
    UniqueViolation(String),
    #[error("Database migration failed: {0}")]
    MigrationFailed(String),
    #[error("Unexpected database error: {0}")]
    Unexpected(String),
}

impl DbError {
    /// The Scala `message` text.
    pub fn message(&self) -> String {
        self.to_string()
    }

    /// SQLSTATE `23505` → [`DbError::UniqueViolation`], anything else → [`DbError::Unexpected`].
    pub fn from_sqlx(e: &sqlx::Error) -> DbError {
        match e {
            sqlx::Error::Database(db) if db.code().as_deref() == Some("23505") => {
                DbError::UniqueViolation(db.message().to_string())
            }
            other => DbError::Unexpected(other.to_string()),
        }
    }
}

impl From<sqlx::Error> for DbError {
    fn from(e: sqlx::Error) -> Self {
        DbError::from_sqlx(&e)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn percent_decoding() {
        assert_eq!(percent_decode("b%40c"), "b@c");
        assert_eq!(percent_decode("a+b%2"), "a b%2");
        assert_eq!(percent_decode("%C3%A9"), "é");
    }
}
