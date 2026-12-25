//! mp-platform-mail — Rust port of `platform/mail`: the [`MailClient`] transport port with its SMTP
//! ([`SmtpClient`] over `lettre`), local file-drop ([`FileDropMailClient`]) and recipient-allowlist
//! ([`FilteredMailClient`]) implementations. See `README.md`.

mod file_drop;
mod filtered;
mod model;
mod smtp;

pub use file_drop::FileDropMailClient;
pub use filtered::FilteredMailClient;
pub use model::{MailClient, MailError, MailMessage, Mailbox};
pub use smtp::{SmtpClient, SmtpConfig, SmtpSecurity};
