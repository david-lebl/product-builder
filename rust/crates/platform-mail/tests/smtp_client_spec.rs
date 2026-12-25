//! Port of `platform/mail/src/test/scala/mpbuilder/platform/mail/SmtpClientSpec.scala`, against a tiny in-test SMTP
//! server speaking just enough of RFC 5321.

use std::collections::BTreeMap;
use std::io::{BufRead, BufReader, Write};
use std::net::TcpListener;
use std::sync::{Arc, Mutex};
use std::thread::JoinHandle;
use std::time::Duration;

use mp_platform_mail::{MailClient, MailMessage, Mailbox, SmtpClient, SmtpConfig, SmtpSecurity};
use mp_shared::EmailAddress;

/// A one-connection SMTP server; `rcpt_reply` answers RCPT TO.
struct FakeSmtp {
    port: u16,
    commands: Arc<Mutex<Vec<String>>>,
    data: Arc<Mutex<String>>,
    thread: Option<JoinHandle<()>>,
}

impl FakeSmtp {
    fn new(rcpt_reply: &'static str) -> FakeSmtp {
        let server = TcpListener::bind("127.0.0.1:0").unwrap();
        let port = server.local_addr().unwrap().port();
        let commands = Arc::new(Mutex::new(Vec::new()));
        let data = Arc::new(Mutex::new(String::new()));
        let (cmds, dat) = (commands.clone(), data.clone());
        let thread = std::thread::spawn(move || {
            let (socket, _) = server.accept().unwrap();
            socket
                .set_read_timeout(Some(Duration::from_secs(10)))
                .unwrap();
            let mut out = socket.try_clone().unwrap();
            let mut reply = |s: &str| {
                let _ = out.write_all(format!("{s}\r\n").as_bytes());
                let _ = out.flush();
            };
            let mut lines = BufReader::new(socket).lines();
            reply("220 fake.smtp ESMTP");
            while let Some(Ok(line)) = lines.next() {
                cmds.lock().unwrap().push(line.clone());
                let verb = line.split(' ').next().unwrap_or_default().to_uppercase();
                match verb.as_str() {
                    "EHLO" | "HELO" => reply("250-fake.smtp\r\n250 8BITMIME"),
                    "MAIL" => reply("250 OK"),
                    "RCPT" => reply(rcpt_reply),
                    "DATA" => {
                        reply("354 go ahead");
                        let mut body = Vec::new();
                        for l in lines.by_ref() {
                            match l {
                                Ok(l) if l != "." => body.push(l),
                                _ => break,
                            }
                        }
                        *dat.lock().unwrap() = body.join("\n");
                        reply("250 queued");
                    }
                    "RSET" | "NOOP" => reply("250 OK"),
                    "QUIT" => {
                        reply("221 bye");
                        break;
                    }
                    _ => reply("502 unsupported"),
                }
            }
        });
        FakeSmtp {
            port,
            commands,
            data,
            thread: Some(thread),
        }
    }

    fn await_done(&mut self) {
        if let Some(t) = self.thread.take() {
            let _ = t.join();
        }
    }
}

fn message() -> MailMessage {
    MailMessage {
        from: Mailbox::named(
            EmailAddress::unchecked("orders@shop.test"),
            "PrintCraft Studio",
        ),
        to: Mailbox::named(EmailAddress::unchecked("jana@example.cz"), "Jana Nováková"),
        reply_to: Some(EmailAddress::unchecked("help@shop.test")),
        subject: "Objednávka ORD-7 je přijata ke zpracování".into(),
        text: "Dobrý den,\n\nobjednávka je přijata.".into(),
        html: "<p>Dobrý den,</p><p>objednávka je přijata.</p>".into(),
        headers: BTreeMap::from([
            (
                "X-Notification-Id".to_string(),
                "order/ord-7/status/Accepted/1".to_string(),
            ),
            ("X-Custom-Trace".to_string(), "trace-42".to_string()),
        ]),
    }
}

fn client(port: u16) -> SmtpClient {
    SmtpClient::new(SmtpConfig {
        timeout: Duration::from_secs(5),
        ..SmtpConfig::with("127.0.0.1", port, SmtpSecurity::Plain)
    })
    .unwrap()
}

#[tokio::test]
async fn smtp_client_delivers_one_multipart_alternative_message_with_custom_headers_to_the_recipient()
 {
    let mut smtp = FakeSmtp::new("250 OK");
    let result = client(smtp.port).send(&message()).await;
    smtp.await_done(); // the client has already sent QUIT
    let cmds = smtp.commands.lock().unwrap().clone();
    let data = smtp.data.lock().unwrap().clone();
    assert!(result.is_ok(), "{result:?}");
    // lettre adds `BODY=8BITMIME` when the server advertises 8BITMIME (Jakarta Mail does not by default).
    assert!(
        cmds.iter()
            .any(|c| c.to_uppercase().starts_with("MAIL FROM:<ORDERS@SHOP.TEST>")),
        "{cmds:?}"
    );
    assert!(
        cmds.iter()
            .any(|c| c.eq_ignore_ascii_case("RCPT TO:<jana@example.cz>")),
        "{cmds:?}"
    );
    assert!(data.contains("multipart/alternative"), "{data}");
    assert!(data.contains("Reply-To: help@shop.test"), "{data}");
    assert!(
        data.contains("X-Notification-Id: order/ord-7/status/Accepted/1"),
        "{data}"
    );
    assert!(data.contains("X-Custom-Trace: trace-42"), "{data}");
    // RFC 2047 charset names are case-insensitive (lettre writes `=?utf-8?b?…`, Jakarta `=?UTF-8?Q?…`).
    assert!(data.to_uppercase().contains("SUBJECT: =?UTF-8?"), "{data}");
}

#[tokio::test(flavor = "multi_thread", worker_threads = 2)]
async fn smtp_client_a_5xx_recipient_rejection_is_permanent_a_4xx_one_is_transient() {
    let hard = FakeSmtp::new("550 5.1.1 no such user");
    let soft = FakeSmtp::new("451 4.3.0 try again later");
    let permanent = client(hard.port).send(&message()).await;
    let transient = client(soft.port).send(&message()).await;
    assert!(
        permanent
            .as_ref()
            .is_err_and(|e| e.permanent && e.message.contains("550")),
        "{permanent:?}"
    );
    assert!(
        transient
            .as_ref()
            .is_err_and(|e| !e.permanent && e.message.contains("451")),
        "{transient:?}"
    );
    // The server's own reply is kept, like Jakarta Mail's `SMTPAddressFailedException` message.
    assert_eq!(
        permanent.unwrap_err().message,
        "SMTP: 550 5.1.1 no such user"
    );
    assert_eq!(
        transient.unwrap_err().message,
        "SMTP: 451 4.3.0 try again later"
    );
}

#[tokio::test]
async fn smtp_client_an_unreachable_server_is_a_transient_failure() {
    let closed = {
        let s = TcpListener::bind("127.0.0.1:0").unwrap();
        s.local_addr().unwrap().port()
    };
    let r = client(closed).send(&message()).await;
    assert!(r.as_ref().is_err_and(|e| !e.permanent), "{r:?}");
}

#[test]
fn smtp_config_redacts_the_password_and_has_per_security_default_ports() {
    let cfg = SmtpConfig {
        username: Some("mailer".into()),
        password: Some("super-secret".into()),
        ..SmtpConfig::with("h", 2525, SmtpSecurity::StartTls)
    };
    assert!(!cfg.to_string().contains("super-secret"));
    assert!(!format!("{cfg:?}").contains("super-secret"));
    assert_eq!(
        cfg.to_string(),
        "SmtpConfig(h:2525, StartTls, user=mailer, password=***)"
    );
    assert_eq!(
        [
            SmtpSecurity::StartTls,
            SmtpSecurity::Tls,
            SmtpSecurity::Plain
        ]
        .map(SmtpSecurity::default_port),
        [587, 465, 25]
    );
}
