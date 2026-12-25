# mp-platform-mail

Rust port of `platform/mail`:

- `MailClient` (`#[async_trait] async fn send(&self, &MailMessage) -> Result<(), MailError>`), `MailMessage`
  (`headers: BTreeMap<String, String>`), `Mailbox` (`new` / `named`), `MailError { message, permanent }`.
- `SmtpClient::new(SmtpConfig) -> Result<SmtpClient, MailError>` over `lettre` (Tokio, rustls): `SmtpSecurity`
  `StartTls` (required STARTTLS) | `Tls` (implicit TLS) | `Plain`, `default_port()` 587 / 465 / 25,
  `SmtpConfig::new(host)` (587, StartTls, 20 s timeout) / `SmtpConfig::with(host, port, security)`, password-redacting
  `Display` / `Debug`. One connection per message, `multipart/alternative` (text + HTML), custom headers.
- `FileDropMailClient::new(dir)`: writes `<yyyyMMdd-HHmmss-SSS>-<id>.html` + `.eml` (same MIME rendering as Scala) and
  logs the `file://` path at WARN.
- `FilteredMailClient::wrap(client, &suffixes)`: recipient allowlist by case-insensitive suffix; returns `client`
  itself (`Arc::ptr_eq`) when the allowlist is empty.

## Deviations

- Error classification is code-based (lettre does not tell which SMTP phase failed): any 5xx reply is permanent, except
  authentication rejections (454/530/534/535/538 while credentials are configured), which are transient
  `SMTP authentication failed: …` like Scala. Messages keep the server reply: `SMTP: 550 5.1.1 no such user`.
- lettre encodes non-ASCII headers as `=?utf-8?b?…?=` and adds `BODY=8BITMIME` to `MAIL FROM` when the server
  advertises it; the SMTP spec checks these case-/parameter-insensitively.
