//! Port of `platform/mail/src/test/scala/mpbuilder/platform/mail/FilteredMailClientSpec.scala`.

use std::collections::BTreeMap;
use std::sync::{Arc, Mutex};

use async_trait::async_trait;
use mp_platform_mail::{FilteredMailClient, MailClient, MailError, MailMessage, Mailbox};
use mp_shared::EmailAddress;
use pretty_assertions::assert_eq;

fn make_message(to: &str) -> MailMessage {
    MailMessage {
        from: Mailbox::named(
            EmailAddress::unchecked("orders@shop.test"),
            "PrintCraft Studio",
        ),
        to: Mailbox::new(EmailAddress::unchecked(to)),
        reply_to: None,
        subject: "Order confirmation".into(),
        text: "Hello".into(),
        html: "<p>Hello</p>".into(),
        headers: BTreeMap::new(),
    }
}

#[derive(Default)]
struct RecordingMailClient {
    sent: Mutex<Vec<MailMessage>>,
}

#[async_trait]
impl MailClient for RecordingMailClient {
    async fn send(&self, message: &MailMessage) -> Result<(), MailError> {
        self.sent.lock().unwrap().push(message.clone());
        Ok(())
    }
}

#[tokio::test]
async fn filtered_mail_client_forwards_matching_recipients_case_insensitive_and_silently_drops_others()
 {
    let delegate = Arc::new(RecordingMailClient::default());
    let client = FilteredMailClient::wrap(
        delegate.clone(),
        &[" @Company.CZ ".into(), "tester@gmail.com".into()],
    );
    assert!(client.send(&make_message("Alice@company.cz")).await.is_ok());
    assert!(client.send(&make_message("TESTER@GMAIL.COM")).await.is_ok());
    assert!(
        client
            .send(&make_message("jan@printshoppro.cz"))
            .await
            .is_ok()
    );
    assert!(client.send(&make_message("other@gmail.com")).await.is_ok());
    let sent: Vec<String> = delegate
        .sent
        .lock()
        .unwrap()
        .iter()
        .map(|m| m.to.email.value().to_string())
        .collect();
    assert_eq!(
        sent,
        vec![
            "alice@company.cz".to_string(),
            "tester@gmail.com".to_string()
        ]
    );
}

#[test]
fn filtered_mail_client_returns_the_delegate_unwrapped_when_the_allowlist_is_empty_or_blank() {
    let delegate: Arc<dyn MailClient> = Arc::new(RecordingMailClient::default());
    assert!(Arc::ptr_eq(
        &FilteredMailClient::wrap(delegate.clone(), &[]),
        &delegate
    ));
    assert!(Arc::ptr_eq(
        &FilteredMailClient::wrap(delegate.clone(), &[" ".into(), "".into()]),
        &delegate
    ));
}
