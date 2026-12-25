//! `SmtpClient` over `lettre` (Scala `SmtpClient.scala`, Jakarta Mail / Angus).

use std::fmt;
use std::time::Duration;

use async_trait::async_trait;
use lettre::message::header::{HeaderName, HeaderValue};
use lettre::message::{Mailbox as LettreMailbox, MultiPart};
use lettre::transport::smtp::authentication::Credentials;
use lettre::{Address, AsyncSmtpTransport, AsyncTransport, Message, Tokio1Executor};

use crate::model::{MailClient, MailError, MailMessage, Mailbox};

/// How the connection to the SMTP server is secured.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum SmtpSecurity {
    /// Plain connection upgraded with STARTTLS (required) — port 587, the usual submission setup.
    StartTls,
    /// TLS from the first byte ("SMTPS") — port 465.
    Tls,
    /// No encryption — only for a local catcher such as Mailpit (port 1025).
    Plain,
}

impl SmtpSecurity {
    /// The conventional port for this security mode (587 / 465 / 25).
    pub fn default_port(self) -> u16 {
        match self {
            SmtpSecurity::StartTls => 587,
            SmtpSecurity::Tls => 465,
            SmtpSecurity::Plain => 25,
        }
    }
}

/// SMTP connection settings. `Debug` / `Display` redact the password.
#[derive(Clone, PartialEq, Eq)]
pub struct SmtpConfig {
    pub host: String,
    pub port: u16,
    pub security: SmtpSecurity,
    pub username: Option<String>,
    pub password: Option<String>,
    /// Connect / read / write timeout.
    pub timeout: Duration,
}

impl SmtpConfig {
    /// Scala defaults: port 587, `StartTls`, no credentials, 20 s timeout.
    pub fn new(host: impl Into<String>) -> Self {
        Self {
            host: host.into(),
            port: 587,
            security: SmtpSecurity::StartTls,
            username: None,
            password: None,
            timeout: Duration::from_secs(20),
        }
    }

    /// Scala `SmtpConfig(host, port, security)`.
    pub fn with(host: impl Into<String>, port: u16, security: SmtpSecurity) -> Self {
        Self {
            port,
            security,
            ..Self::new(host)
        }
    }
}

impl fmt::Display for SmtpConfig {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(
            f,
            "SmtpConfig({}:{}, {:?}, user={}, password={})",
            self.host,
            self.port,
            self.security,
            self.username.as_deref().unwrap_or("-"),
            if self.password.is_some() { "***" } else { "-" }
        )
    }
}

impl fmt::Debug for SmtpConfig {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        fmt::Display::fmt(self, f)
    }
}

/// Production mail delivery over SMTP: one `multipart/alternative` message (text + HTML) per call, on a fresh
/// connection. Rejections the server reports as permanent (5xx) carry `permanent = true`; everything else —
/// connection problems, 4xx, authentication — is marked transient (`permanent = false`).
pub struct SmtpClient {
    config: SmtpConfig,
    transport: AsyncSmtpTransport<Tokio1Executor>,
}

impl SmtpClient {
    pub fn new(config: SmtpConfig) -> Result<Self, MailError> {
        let builder = match config.security {
            SmtpSecurity::Tls => AsyncSmtpTransport::<Tokio1Executor>::relay(&config.host),
            SmtpSecurity::StartTls => {
                AsyncSmtpTransport::<Tokio1Executor>::starttls_relay(&config.host)
            }
            SmtpSecurity::Plain => Ok(AsyncSmtpTransport::<Tokio1Executor>::builder_dangerous(
                &config.host,
            )),
        }
        .map_err(|e| MailError::new(format!("SMTP: {e}")))?;
        let mut builder = builder.port(config.port).timeout(Some(config.timeout));
        if let Some(user) = &config.username {
            builder = builder.credentials(Credentials::new(
                user.clone(),
                config.password.clone().unwrap_or_default(),
            ));
        }
        Ok(Self {
            transport: builder.build(),
            config,
        })
    }

    pub fn config(&self) -> &SmtpConfig {
        &self.config
    }

    fn build(m: &MailMessage) -> Result<Message, MailError> {
        let invalid = |e: String| MailError::new(format!("SMTP: {e}"));
        let mut builder = Message::builder()
            .from(mailbox(&m.from).map_err(invalid)?)
            .to(mailbox(&m.to).map_err(invalid)?)
            .subject(m.subject.clone());
        if let Some(r) = &m.reply_to {
            builder = builder.reply_to(LettreMailbox::new(
                None,
                address(r.value()).map_err(invalid)?,
            ));
        }
        for (name, value) in &m.headers {
            let name = HeaderName::new_from_ascii(name.clone())
                .map_err(|e| invalid(format!("header {name}: {e}")))?;
            builder = builder.raw_header(HeaderValue::new(name, value.clone()));
        }
        builder
            .multipart(MultiPart::alternative_plain_html(
                m.text.clone(),
                m.html.clone(),
            ))
            .map_err(|e| invalid(e.to_string()))
    }
}

fn address(raw: &str) -> Result<Address, String> {
    raw.parse::<Address>()
        .map_err(|e| format!("invalid address '{raw}': {e}"))
}

fn mailbox(mb: &Mailbox) -> Result<LettreMailbox, String> {
    Ok(LettreMailbox::new(
        mb.name.clone(),
        address(mb.email.value())?,
    ))
}

#[async_trait]
impl MailClient for SmtpClient {
    async fn send(&self, message: &MailMessage) -> Result<(), MailError> {
        let email = Self::build(message)?;
        self.transport
            .send(email)
            .await
            .map(|_| ())
            .map_err(|e| classify(&e, self.config.username.is_some()))
    }
}

/// SMTP reply codes answering a failed `AUTH` exchange.
const AUTH_FAILURE_CODES: [&str; 5] = ["454", "530", "534", "535", "538"];

/// Server replies keep their code and text (`SMTP: 550 5.1.1 no such user`); a 5xx is permanent unless it rejects
/// the authentication (Scala: `AuthenticationFailedException` is transient).
fn classify(e: &lettre::transport::smtp::Error, authenticating: bool) -> MailError {
    match e.status() {
        Some(code) => {
            let code = code.to_string();
            let text = std::error::Error::source(e)
                .map(|s| s.to_string())
                .unwrap_or_default();
            let what = format!("{code} {}", text.trim()).trim().to_string();
            if authenticating && AUTH_FAILURE_CODES.contains(&code.as_str()) {
                MailError::new(format!("SMTP authentication failed: {what}"))
            } else {
                MailError {
                    message: format!("SMTP: {what}"),
                    permanent: code.starts_with('5'),
                }
            }
        }
        None => MailError::new(format!("SMTP: {e}")),
    }
}
