//! Port of `platform/mail/src/test/scala/mpbuilder/platform/mail/FileDropMailClientSpec.scala`.

use std::collections::BTreeMap;
use std::path::{Path, PathBuf};

use base64::Engine;
use base64::engine::general_purpose::STANDARD;
use mp_platform_mail::{FileDropMailClient, MailClient, MailMessage, Mailbox};
use mp_shared::EmailAddress;
use pretty_assertions::assert_eq;

fn message() -> MailMessage {
    MailMessage {
        from: Mailbox::named(
            EmailAddress::unchecked("orders@shop.test"),
            "PrintCraft Studio",
        ),
        to: Mailbox::named(EmailAddress::unchecked("jana@example.cz"), "Jana Nováková"),
        reply_to: Some(EmailAddress::unchecked("help@shop.test")),
        subject: "Objednávka ORD-2026-0007 byla pozastavena".into(),
        text: "Dobrý den,\n\nPotvrďte prosím barvu.".into(),
        html: "<p>Dobrý den,</p><p>Potvrďte prosím barvu.</p>".into(),
        headers: BTreeMap::from([(
            "X-Notification-Id".to_string(),
            "order/ord-7/status/OnHold/1".to_string(),
        )]),
    }
}

fn sorted_files(dir: &Path) -> Vec<PathBuf> {
    let mut files: Vec<PathBuf> = std::fs::read_dir(dir)
        .unwrap()
        .map(|e| e.unwrap().path())
        .collect();
    files.sort();
    files
}

/// File names without the `yyyyMMdd-HHmmss-SSS-` stamp (checked to be there).
fn names_without_stamp(files: &[PathBuf]) -> Vec<String> {
    files
        .iter()
        .map(|f| {
            let name = f.file_name().unwrap().to_str().unwrap();
            let (stamp, rest) = name.split_at(20);
            let shape: String = stamp
                .chars()
                .map(|c| if c.is_ascii_digit() { '0' } else { c })
                .collect();
            assert_eq!(shape, "00000000-000000-000-", "{name}");
            rest.to_string()
        })
        .collect()
}

#[tokio::test]
async fn file_drop_writes_the_html_and_a_mime_eml_with_both_alternatives_using_x_notification_id() {
    let dir = tempfile::tempdir().unwrap();
    let nested = dir.path().join("nested");
    let message = message();
    FileDropMailClient::new(&nested)
        .send(&message)
        .await
        .unwrap();
    let files = sorted_files(&nested);
    assert_eq!(
        names_without_stamp(&files),
        vec![
            "order_ord-7_status_OnHold_1.eml".to_string(),
            "order_ord-7_status_OnHold_1.html".to_string()
        ]
    );
    let eml = std::fs::read_to_string(&files[0]).unwrap();
    let html = std::fs::read_to_string(&files[1]).unwrap();
    assert_eq!(html, message.html);
    assert!(
        eml.contains("To: =?UTF-8?B?"),
        "non-ASCII display names are RFC 2047 encoded"
    );
    assert!(eml.contains("Reply-To: help@shop.test"));
    assert!(eml.contains("X-Notification-Id: order/ord-7/status/OnHold/1"));
    assert!(eml.contains(&format!(
        "Subject: =?UTF-8?B?{}?=",
        STANDARD.encode(message.subject.as_bytes())
    )));
    assert!(
        eml.contains("Content-Type: text/plain; charset=UTF-8")
            && eml.contains("Content-Type: text/html; charset=UTF-8")
    );
    let parts: Vec<String> = eml
        .split("Content-Transfer-Encoding: base64\r\n\r\n")
        .skip(1)
        .map(|p| {
            p.chars()
                .take_while(|c| *c != '-')
                .collect::<String>()
                .replace("\r\n", "")
        })
        .map(|p| String::from_utf8(STANDARD.decode(p).unwrap()).unwrap())
        .collect();
    assert_eq!(parts, vec![message.text.clone(), message.html.clone()]);
}

#[tokio::test]
async fn file_drop_falls_back_to_sanitized_subject_when_x_notification_id_header_is_absent() {
    let dir = tempfile::tempdir().unwrap();
    let no_id = MailMessage {
        subject: "Order #42 Ready!".into(),
        headers: BTreeMap::new(),
        ..message()
    };
    FileDropMailClient::new(dir.path())
        .send(&no_id)
        .await
        .unwrap();
    assert_eq!(
        names_without_stamp(&sorted_files(dir.path())),
        vec![
            "Order_42_Ready.eml".to_string(),
            "Order_42_Ready.html".to_string()
        ]
    );
}

#[tokio::test]
async fn file_drop_reports_an_unwritable_directory_as_a_transient_error() {
    let dir = tempfile::tempdir().unwrap();
    let file = dir.path().join("not-a-dir");
    std::fs::write(&file, b"x").unwrap();
    let err = FileDropMailClient::new(&file)
        .send(&message())
        .await
        .unwrap_err();
    assert!(!err.permanent);
    assert!(
        err.message.starts_with("Cannot write mail to "),
        "{}",
        err.message
    );
}
