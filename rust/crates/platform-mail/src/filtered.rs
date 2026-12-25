//! `FilteredMailClient` (Scala `FilteredMailClient.scala`).

use std::sync::Arc;

use async_trait::async_trait;
use mp_shared::EmailAddress;

use crate::model::{MailClient, MailError, MailMessage};

/// Decorator around a [`MailClient`] that only forwards messages whose recipient address ends with one of the
/// configured case-insensitive suffixes (e.g. `@yourcompany.cz` or `tester@gmail.com`). Non-matching messages are
/// logged and silently dropped so staging environments can use real SMTP without risking delivery to seeded or
/// external addresses.
pub struct FilteredMailClient {
    delegate: Arc<dyn MailClient>,
    suffixes: Vec<String>,
}

impl FilteredMailClient {
    pub fn new(delegate: Arc<dyn MailClient>, allowed_suffixes: &[String]) -> Self {
        Self {
            delegate,
            suffixes: normalize(allowed_suffixes),
        }
    }

    /// Wraps `client` when at least one suffix is configured; returns `client` unchanged when the allowlist is empty.
    pub fn wrap(client: Arc<dyn MailClient>, allowed_suffixes: &[String]) -> Arc<dyn MailClient> {
        let normalized = normalize(allowed_suffixes);
        if normalized.is_empty() {
            client
        } else {
            Arc::new(FilteredMailClient {
                delegate: client,
                suffixes: normalized,
            })
        }
    }

    pub fn is_allowed(&self, email: &EmailAddress) -> bool {
        self.suffixes.is_empty() || {
            let lower = email.value().to_lowercase();
            self.suffixes.iter().any(|s| lower.ends_with(s.as_str()))
        }
    }
}

/// Trimmed, lower-cased, non-blank, distinct (first occurrence kept).
fn normalize(raw: &[String]) -> Vec<String> {
    let mut out: Vec<String> = Vec::new();
    for s in raw {
        let s = s.trim().to_lowercase();
        if !s.is_empty() && !out.contains(&s) {
            out.push(s);
        }
    }
    out
}

#[async_trait]
impl MailClient for FilteredMailClient {
    async fn send(&self, message: &MailMessage) -> Result<(), MailError> {
        if self.is_allowed(&message.to.email) {
            self.delegate.send(message).await
        } else {
            tracing::info!(
                "Mail suppressed by recipient allowlist (to={}, subject={}, allowedSuffixes={})",
                message.to.email.value(),
                message.subject,
                self.suffixes.join(",")
            );
            Ok(())
        }
    }
}
