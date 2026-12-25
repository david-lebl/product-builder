//! Mail model & port (Scala `MailClient.scala`).

use std::collections::BTreeMap;

use async_trait::async_trait;
use mp_shared::EmailAddress;

/// An e-mail address with an optional human-readable display name.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Mailbox {
    pub email: EmailAddress,
    pub name: Option<String>,
}

impl Mailbox {
    pub fn new(email: EmailAddress) -> Self {
        Self { email, name: None }
    }

    pub fn named(email: EmailAddress, name: impl Into<String>) -> Self {
        Self {
            email,
            name: Some(name.into()),
        }
    }
}

/// One outbound e-mail message (plain-text + HTML alternatives, plus optional custom headers).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct MailMessage {
    pub from: Mailbox,
    pub to: Mailbox,
    pub reply_to: Option<EmailAddress>,
    pub subject: String,
    pub text: String,
    pub html: String,
    pub headers: BTreeMap<String, String>,
}

/// Why a mail could not be handed off to the transport. `permanent` errors (e.g. SMTP 5xx) should not be retried.
#[derive(Debug, Clone, PartialEq, Eq, thiserror::Error)]
#[error("{message}")]
pub struct MailError {
    pub message: String,
    pub permanent: bool,
}

impl MailError {
    /// A transient error (Scala `MailError(message)`).
    pub fn new(message: impl Into<String>) -> Self {
        Self {
            message: message.into(),
            permanent: false,
        }
    }

    pub fn permanent(message: impl Into<String>) -> Self {
        Self {
            message: message.into(),
            permanent: true,
        }
    }
}

/// Platform-level e-mail transport abstraction (SMTP, local file-drop, or fake in tests).
#[async_trait]
pub trait MailClient: Send + Sync {
    async fn send(&self, message: &MailMessage) -> Result<(), MailError>;
}
