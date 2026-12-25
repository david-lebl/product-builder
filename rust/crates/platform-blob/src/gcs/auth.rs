//! OAuth2 access tokens for the GCS JSON API — the parts of `google-auth-library` the Scala adapter relies on:
//! service-account keys (RS256 JWT bearer grant), `gcloud` user credentials (refresh-token grant), the GCE / GKE
//! metadata server, and Application Default Credentials (ADC) resolution over them.

use std::path::{Path, PathBuf};
use std::time::{Duration, Instant as MonoInstant};

use base64::Engine;
use base64::engine::general_purpose::{STANDARD, URL_SAFE_NO_PAD};
use ring::rand::SystemRandom;
use ring::signature::{RSA_PKCS1_SHA256, RsaKeyPair};
use serde::Deserialize;
use tokio::sync::Mutex;

/// Scope requested for every token (what `StorageOptions` asks for).
pub(crate) const STORAGE_SCOPE: &str = "https://www.googleapis.com/auth/devstorage.full_control";
const DEFAULT_TOKEN_URI: &str = "https://oauth2.googleapis.com/token";
const DEFAULT_METADATA_HOST: &str = "metadata.google.internal";
/// Tokens are refreshed this long before they expire.
const EXPIRY_MARGIN: Duration = Duration::from_secs(60);

#[derive(Debug, Deserialize)]
struct CredentialsFile {
    #[serde(rename = "type")]
    kind: Option<String>,
    // service_account
    client_email: Option<String>,
    private_key: Option<String>,
    private_key_id: Option<String>,
    token_uri: Option<String>,
    // authorized_user
    client_id: Option<String>,
    client_secret: Option<String>,
    refresh_token: Option<String>,
}

pub(crate) struct ServiceAccount {
    client_email: String,
    private_key_id: Option<String>,
    token_uri: String,
    key: RsaKeyPair,
}

pub(crate) struct AuthorizedUser {
    client_id: String,
    client_secret: String,
    refresh_token: String,
}

/// Where access tokens come from.
pub(crate) enum TokenSource {
    /// No `Authorization` header (emulators; Scala `NoCredentials`).
    Anonymous,
    ServiceAccount(Box<ServiceAccount>),
    AuthorizedUser(AuthorizedUser),
    MetadataServer {
        host: String,
    },
}

impl std::fmt::Debug for TokenSource {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            TokenSource::Anonymous => f.write_str("Anonymous"),
            TokenSource::ServiceAccount(sa) => write!(f, "ServiceAccount({})", sa.client_email),
            TokenSource::AuthorizedUser(u) => write!(f, "AuthorizedUser({})", u.client_id),
            TokenSource::MetadataServer { host } => write!(f, "MetadataServer({host})"),
        }
    }
}

fn pem_to_der(pem: &str) -> Result<Vec<u8>, String> {
    let body: String = pem
        .lines()
        .map(str::trim)
        .filter(|l| !l.is_empty() && !l.starts_with("-----"))
        .collect();
    STANDARD
        .decode(body)
        .map_err(|e| format!("invalid private key PEM: {e}"))
}

impl TokenSource {
    /// Parses a credentials JSON document (`service_account` or `authorized_user`, like `GoogleCredentials.fromStream`).
    pub fn from_json(json: &str) -> Result<TokenSource, String> {
        let file: CredentialsFile =
            serde_json::from_str(json).map_err(|e| format!("Invalid credentials JSON: {e}"))?;
        match file.kind.as_deref() {
            Some("service_account") => {
                let missing = |f: &str| format!("Service account credentials are missing '{f}'");
                let pem = file.private_key.ok_or_else(|| missing("private_key"))?;
                let der = pem_to_der(&pem)?;
                let key = RsaKeyPair::from_pkcs8(&der)
                    .map_err(|e| format!("Invalid service account private key: {e}"))?;
                Ok(TokenSource::ServiceAccount(Box::new(ServiceAccount {
                    client_email: file.client_email.ok_or_else(|| missing("client_email"))?,
                    private_key_id: file.private_key_id,
                    token_uri: file
                        .token_uri
                        .unwrap_or_else(|| DEFAULT_TOKEN_URI.to_string()),
                    key,
                })))
            }
            Some("authorized_user") => {
                let missing = |f: &str| format!("User credentials are missing '{f}'");
                Ok(TokenSource::AuthorizedUser(AuthorizedUser {
                    client_id: file.client_id.ok_or_else(|| missing("client_id"))?,
                    client_secret: file.client_secret.ok_or_else(|| missing("client_secret"))?,
                    refresh_token: file.refresh_token.ok_or_else(|| missing("refresh_token"))?,
                }))
            }
            other => Err(format!(
                "Unsupported credentials type: {}",
                other.unwrap_or("<missing>")
            )),
        }
    }

    pub fn from_file(path: &Path) -> Result<TokenSource, String> {
        let json = std::fs::read_to_string(path).map_err(|e| format!("{}: {e}", path.display()))?;
        TokenSource::from_json(&json)
    }

    /// Application Default Credentials: `GOOGLE_APPLICATION_CREDENTIALS`, then the `gcloud auth
    /// application-default login` file, then the metadata server (GCE, Cloud Run, GKE Workload Identity).
    pub fn application_default() -> Result<TokenSource, String> {
        if let Some(path) =
            std::env::var_os("GOOGLE_APPLICATION_CREDENTIALS").filter(|p| !p.is_empty())
        {
            return TokenSource::from_file(Path::new(&path));
        }
        if let Some(path) = well_known_file().filter(|p| p.is_file()) {
            return TokenSource::from_file(&path);
        }
        let host = std::env::var("GCE_METADATA_HOST")
            .ok()
            .filter(|h| !h.is_empty())
            .unwrap_or_else(|| DEFAULT_METADATA_HOST.to_string());
        Ok(TokenSource::MetadataServer { host })
    }
}

fn well_known_file() -> Option<PathBuf> {
    if let Some(dir) = std::env::var_os("CLOUDSDK_CONFIG") {
        return Some(PathBuf::from(dir).join("application_default_credentials.json"));
    }
    if cfg!(windows) {
        std::env::var_os("APPDATA").map(|d| {
            PathBuf::from(d)
                .join("gcloud")
                .join("application_default_credentials.json")
        })
    } else {
        std::env::var_os("HOME").map(|h| {
            PathBuf::from(h)
                .join(".config")
                .join("gcloud")
                .join("application_default_credentials.json")
        })
    }
}

#[derive(Deserialize)]
struct TokenResponse {
    access_token: String,
    expires_in: Option<u64>,
}

/// A [`TokenSource`] with its current token cached until shortly before it expires.
#[derive(Debug)]
pub(crate) struct Authenticator {
    source: TokenSource,
    cached: Mutex<Option<(String, MonoInstant)>>,
}

impl Authenticator {
    pub fn new(source: TokenSource) -> Authenticator {
        Authenticator {
            source,
            cached: Mutex::new(None),
        }
    }

    /// The bearer token to send, `None` for anonymous access.
    pub async fn token(&self, http: &reqwest::Client) -> Result<Option<String>, String> {
        if matches!(self.source, TokenSource::Anonymous) {
            return Ok(None);
        }
        let mut cached = self.cached.lock().await;
        if let Some((token, expires)) = cached.as_ref()
            && MonoInstant::now() + EXPIRY_MARGIN < *expires
        {
            return Ok(Some(token.clone()));
        }
        let fetched_at = MonoInstant::now();
        let response = self.fetch(http).await?;
        let lifetime = Duration::from_secs(response.expires_in.unwrap_or(3600));
        *cached = Some((response.access_token.clone(), fetched_at + lifetime));
        Ok(Some(response.access_token))
    }

    async fn fetch(&self, http: &reqwest::Client) -> Result<TokenResponse, String> {
        let request = match &self.source {
            TokenSource::Anonymous => unreachable!("anonymous sources have no token"),
            TokenSource::ServiceAccount(sa) => http.post(&sa.token_uri).form(&[
                ("grant_type", "urn:ietf:params:oauth:grant-type:jwt-bearer"),
                ("assertion", &sa.assertion()?),
            ]),
            TokenSource::AuthorizedUser(u) => http.post(DEFAULT_TOKEN_URI).form(&[
                ("grant_type", "refresh_token"),
                ("client_id", &u.client_id),
                ("client_secret", &u.client_secret),
                ("refresh_token", &u.refresh_token),
            ]),
            TokenSource::MetadataServer { host } => http
                .get(format!(
                    "http://{host}/computeMetadata/v1/instance/service-accounts/default/token"
                ))
                .query(&[("scopes", STORAGE_SCOPE)])
                .header("Metadata-Flavor", "Google"),
        };
        let response = request
            .send()
            .await
            .map_err(|e| format!("Failed to obtain an access token ({:?}): {e}", self.source))?;
        let status = response.status();
        if !status.is_success() {
            let body = response.text().await.unwrap_or_default();
            return Err(format!(
                "Failed to obtain an access token ({:?}): HTTP {status}: {}",
                self.source,
                body.trim()
            ));
        }
        response
            .json::<TokenResponse>()
            .await
            .map_err(|e| format!("Invalid token response: {e}"))
    }
}

impl ServiceAccount {
    /// A signed RS256 JWT asserting the service account for [`STORAGE_SCOPE`], valid one hour.
    pub(crate) fn assertion(&self) -> Result<String, String> {
        let iat = mp_shared::time::system_now().timestamp();
        let mut header = serde_json::json!({"alg": "RS256", "typ": "JWT"});
        if let Some(kid) = &self.private_key_id {
            header["kid"] = serde_json::Value::String(kid.clone());
        }
        let claims = serde_json::json!({
            "iss": self.client_email,
            "scope": STORAGE_SCOPE,
            "aud": self.token_uri,
            "iat": iat,
            "exp": iat + 3600,
        });
        let signing_input = format!(
            "{}.{}",
            URL_SAFE_NO_PAD.encode(header.to_string()),
            URL_SAFE_NO_PAD.encode(claims.to_string())
        );
        let mut signature = vec![0u8; self.key.public().modulus_len()];
        self.key
            .sign(
                &RSA_PKCS1_SHA256,
                &SystemRandom::new(),
                signing_input.as_bytes(),
                &mut signature,
            )
            .map_err(|_| "Failed to sign the service account assertion".to_string())?;
        Ok(format!(
            "{signing_input}.{}",
            URL_SAFE_NO_PAD.encode(signature)
        ))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Signs an assertion with a throwaway key from `openssl` (skipped when it is not installed) and verifies it.
    #[test]
    fn service_account_assertions_are_rs256_jwts() {
        use ring::signature::{RSA_PKCS1_2048_8192_SHA256, UnparsedPublicKey};
        let Ok(out) = std::process::Command::new("openssl")
            .args([
                "genpkey",
                "-algorithm",
                "RSA",
                "-pkeyopt",
                "rsa_keygen_bits:2048",
            ])
            .output()
        else {
            eprintln!("skipped: openssl not available");
            return;
        };
        let pem = String::from_utf8(out.stdout).unwrap();
        let json = serde_json::json!({
            "type": "service_account", "client_email": "sa@p.iam.gserviceaccount.com",
            "private_key": pem, "private_key_id": "kid-1"
        });
        let TokenSource::ServiceAccount(sa) = TokenSource::from_json(&json.to_string()).unwrap()
        else {
            panic!("not a service account")
        };
        let jwt = sa.assertion().unwrap();
        let parts: Vec<&str> = jwt.split('.').collect();
        assert_eq!(parts.len(), 3);
        let header: serde_json::Value =
            serde_json::from_slice(&URL_SAFE_NO_PAD.decode(parts[0]).unwrap()).unwrap();
        let claims: serde_json::Value =
            serde_json::from_slice(&URL_SAFE_NO_PAD.decode(parts[1]).unwrap()).unwrap();
        assert_eq!(
            header,
            serde_json::json!({"alg": "RS256", "typ": "JWT", "kid": "kid-1"})
        );
        assert_eq!(claims["iss"], "sa@p.iam.gserviceaccount.com");
        assert_eq!(claims["aud"], DEFAULT_TOKEN_URI);
        assert_eq!(claims["scope"], STORAGE_SCOPE);
        assert_eq!(
            claims["exp"].as_i64().unwrap() - claims["iat"].as_i64().unwrap(),
            3600
        );
        let public = UnparsedPublicKey::new(
            &RSA_PKCS1_2048_8192_SHA256,
            sa.key.public().as_ref().to_vec(),
        );
        public
            .verify(
                format!("{}.{}", parts[0], parts[1]).as_bytes(),
                &URL_SAFE_NO_PAD.decode(parts[2]).unwrap(),
            )
            .expect("valid signature");
    }

    #[test]
    fn credentials_json_is_validated() {
        assert_eq!(
            TokenSource::from_json("{").unwrap_err().split(':').next(),
            Some("Invalid credentials JSON")
        );
        assert_eq!(
            TokenSource::from_json(r#"{"type":"external_account"}"#).unwrap_err(),
            "Unsupported credentials type: external_account"
        );
        assert_eq!(
            TokenSource::from_json(r#"{"type":"authorized_user","client_id":"c"}"#).unwrap_err(),
            "User credentials are missing 'client_secret'"
        );
        assert!(matches!(
            TokenSource::from_json(
                r#"{"type":"authorized_user","client_id":"c","client_secret":"s","refresh_token":"r"}"#
            ),
            Ok(TokenSource::AuthorizedUser(_))
        ));
        assert!(
            TokenSource::from_json(
                r#"{"type":"service_account","client_email":"a@b","private_key":"-----BEGIN PRIVATE KEY-----\nAAAA\n-----END PRIVATE KEY-----\n"}"#
            )
            .unwrap_err()
            .starts_with("Invalid service account private key")
        );
    }
}
