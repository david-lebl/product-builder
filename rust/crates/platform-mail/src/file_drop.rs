//! `FileDropMailClient` + minimal MIME rendering (Scala `FileDropMailClient.scala`).

use std::path::{Path, PathBuf};

use async_trait::async_trait;
use base64::Engine;
use base64::engine::general_purpose::STANDARD;

use crate::model::{MailClient, MailError, MailMessage, Mailbox};

/// Local-development [`MailClient`]: writes every mail into `dir` instead of sending it —
///
/// - `<time>-<id>.html` to open in a browser (what the recipient would see),
/// - `<time>-<id>.eml`, a complete MIME message (text + HTML) any mail client opens,
///
/// and logs the HTML file's `file://` URI at `WARN`.
#[derive(Debug, Clone)]
pub struct FileDropMailClient {
    dir: PathBuf,
}

impl FileDropMailClient {
    pub fn new(dir: impl Into<PathBuf>) -> Self {
        Self { dir: dir.into() }
    }

    fn write(dir: &Path, message: &MailMessage) -> std::io::Result<PathBuf> {
        std::fs::create_dir_all(dir)?;
        let id = file_id(message);
        let base = format!(
            "{}-{id}",
            mp_shared::time::now().format("%Y%m%d-%H%M%S-%3f")
        );
        let html = dir.join(format!("{base}.html"));
        std::fs::write(&html, message.html.as_bytes())?;
        std::fs::write(
            dir.join(format!("{base}.eml")),
            render(message, &id).as_bytes(),
        )?;
        Ok(html)
    }
}

#[async_trait]
impl MailClient for FileDropMailClient {
    async fn send(&self, message: &MailMessage) -> Result<(), MailError> {
        let dir = self.dir.clone();
        let msg = message.clone();
        let written = tokio::task::spawn_blocking(move || FileDropMailClient::write(&dir, &msg))
            .await
            .map_err(|e| std::io::Error::other(e.to_string()))
            .and_then(|r| r);
        match written {
            Ok(html) => {
                let abs = std::path::absolute(&html).unwrap_or(html);
                tracing::warn!(
                    "[DEV E-MAIL] to={} \"{}\" → file://{}",
                    message.to.email.value(),
                    message.subject,
                    abs.display()
                );
                Ok(())
            }
            Err(e) => Err(MailError::new(format!(
                "Cannot write mail to {}: {e}",
                self.dir.display()
            ))),
        }
    }
}

/// `X-Notification-Id` (or the subject) reduced to a safe file-name fragment; `mail` when nothing is left.
pub(crate) fn file_id(message: &MailMessage) -> String {
    let raw = message
        .headers
        .get("X-Notification-Id")
        .map(|v| v.trim())
        .filter(|v| !v.is_empty())
        .unwrap_or(&message.subject);
    let sanitized = replace_unsafe(raw, "_");
    let stripped = sanitized.strip_prefix('_').unwrap_or(&sanitized);
    let stripped = stripped.strip_suffix('_').unwrap_or(stripped);
    if stripped.is_empty() {
        "mail".to_string()
    } else {
        stripped.to_string()
    }
}

/// `replaceAll("[^A-Za-z0-9._-]+", replacement)`.
fn replace_unsafe(s: &str, replacement: &str) -> String {
    let mut out = String::with_capacity(s.len());
    let mut in_run = false;
    for c in s.chars() {
        if c.is_ascii_alphanumeric() || matches!(c, '.' | '_' | '-') {
            out.push(c);
            in_run = false;
        } else if !in_run {
            out.push_str(replacement);
            in_run = true;
        }
    }
    out
}

/// Java `String.hashCode` (UTF-16 code units, wrapping `i32`).
fn java_hash_code(s: &str) -> i32 {
    s.encode_utf16()
        .fold(0i32, |h, c| h.wrapping_mul(31).wrapping_add(i32::from(c)))
}

/// Minimal RFC 5322 / MIME rendering of a [`MailMessage`] (multipart/alternative, base64 bodies).
pub(crate) fn render(m: &MailMessage, id: &str) -> String {
    let boundary = format!("=_mpb_{:x}", java_hash_code(id) as u32);
    let mut headers = vec![
        format!("From: {}", address(&m.from)),
        format!("To: {}", address(&m.to)),
    ];
    if let Some(r) = &m.reply_to {
        headers.push(format!("Reply-To: {}", r.value()));
    }
    headers.push(format!("Subject: {}", encode_word(&m.subject)));
    headers.push(format!(
        "Message-ID: <{}@mpbuilder>",
        replace_unsafe(id, ".")
    ));
    headers.extend(m.headers.iter().map(|(k, v)| format!("{k}: {v}")));
    headers.push("MIME-Version: 1.0".to_string());
    headers.push(format!(
        "Content-Type: multipart/alternative; boundary=\"{boundary}\""
    ));
    let part = |content_type: &str, body: &str| {
        format!(
            "--{boundary}\r\nContent-Type: {content_type}; charset=UTF-8\r\nContent-Transfer-Encoding: base64\r\n\r\n{}\r\n",
            base64_lines(body)
        )
    };
    format!(
        "{}\r\n\r\n{}{}--{boundary}--\r\n",
        headers.join("\r\n"),
        part("text/plain", &m.text),
        part("text/html", &m.html)
    )
}

fn address(mb: &Mailbox) -> String {
    match &mb.name {
        None => mb.email.value().to_string(),
        Some(n) => format!("{} <{}>", encode_word(n), mb.email.value()),
    }
}

/// RFC 2047 encoded-word for non-ASCII header text.
fn encode_word(s: &str) -> String {
    if s.chars().all(|c| (' '..'\u{7f}').contains(&c)) {
        s.to_string()
    } else {
        format!("=?UTF-8?B?{}?=", STANDARD.encode(s.as_bytes()))
    }
}

/// Java `Base64.getMimeEncoder(76, "\r\n")`: lines of 76 characters joined by CRLF (no trailing separator).
fn base64_lines(s: &str) -> String {
    let encoded = STANDARD.encode(s.as_bytes());
    encoded
        .as_bytes()
        .chunks(76)
        .map(|c| std::str::from_utf8(c).expect("base64 is ASCII"))
        .collect::<Vec<_>>()
        .join("\r\n")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sanitizes_like_the_scala_regex() {
        assert_eq!(
            replace_unsafe("order/ord-7/status/OnHold/1", "_"),
            "order_ord-7_status_OnHold_1"
        );
        assert_eq!(replace_unsafe("Order #42 Ready!", "_"), "Order_42_Ready_");
        assert_eq!(java_hash_code("order_ord-7"), {
            let mut h: i32 = 0;
            for c in "order_ord-7".chars() {
                h = h.wrapping_mul(31).wrapping_add(c as i32);
            }
            h
        });
        assert_eq!(
            base64_lines(&"x".repeat(100))
                .split("\r\n")
                .map(str::len)
                .collect::<Vec<_>>(),
            vec![76, 60]
        );
    }
}
