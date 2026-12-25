//! Port of `02-o-templates` `EmailNotificationRendererSpec`, plus byte-exact comparisons with e-mails rendered by the
//! Scala templates (`tests/golden/email_renders.json`, `money_format.json` — see `tests/golden/generate.sh`).

use std::str::FromStr;

use mp_notifications::templates::*;
use mp_notifications::*;
use mp_shared::{Currency, EmailAddress, Language, Money, NonEmptyString};
use pretty_assertions::assert_eq;
use serde::Deserialize;

fn golden(name: &str) -> String {
    std::fs::read_to_string(format!(
        "{}/tests/golden/{name}",
        env!("CARGO_MANIFEST_DIR")
    ))
    .unwrap()
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct GoldenBranding {
    shop_name: String,
    storefront_url: Option<String>,
}

#[derive(Deserialize)]
struct GoldenEmail {
    content: NotificationContent,
    recipient: Recipient,
    branding: GoldenBranding,
    rendered: RenderedMessage,
}

#[test]
fn renders_exactly_like_the_scala_templates() {
    let cases: Vec<GoldenEmail> = serde_json::from_str(&golden("email_renders.json")).unwrap();
    assert!(cases.len() > 150);
    for (i, case) in cases.iter().enumerate() {
        let branding = BrandingSettings::new(
            case.branding.shop_name.clone(),
            case.branding.storefront_url.clone(),
        );
        let mail: RenderedMessage =
            EmailTemplates::render(&case.content, &case.recipient, &branding).into();
        assert_eq!(
            mail, case.rendered,
            "case {i}: {:?} / {:?}",
            case.content, case.recipient.language
        );
    }
}

#[derive(Deserialize)]
struct GoldenMoney {
    amount: String,
    currency: Currency,
    language: Language,
    formatted: String,
}

#[test]
fn money_format_matches_scala() {
    let cases: Vec<GoldenMoney> = serde_json::from_str(&golden("money_format.json")).unwrap();
    for c in cases {
        let money = Money::from_str(&c.amount).unwrap();
        assert_eq!(
            money_format(money, c.currency, c.language),
            c.formatted,
            "{} {} {}",
            c.amount,
            c.currency,
            c.language
        );
    }
}

// ── EmailNotificationRendererSpec ───────────────────────────────────────────

fn branding() -> BrandingSettings {
    BrandingSettings::new("PrintCraft Studio", Some("https://shop.test".to_string()))
}

fn email_recipient(lang: Language, name: &str) -> Recipient {
    Recipient::new(
        name,
        lang,
        RecipientAddress::Email {
            address: EmailAddress::unchecked("alice@example.com"),
        },
    )
}

fn account_order() -> OrderRef {
    OrderRef::new("ORD-2026-0042", OrderPage::Account {})
}

fn guest_order() -> OrderRef {
    OrderRef::new(
        "ORD-2026-0043",
        OrderPage::Guest {
            access_key: "guest-order-link-key-43".to_string(),
        },
    )
}

fn sample_pickup() -> PickupPlace {
    PickupPlace {
        name: "Prague Flagship".to_string(),
        address: "Spálená 12, Praha".to_string(),
        opening_hours: Some("Mon–Fri 9–18".to_string()),
    }
}

fn all_contents() -> Vec<NotificationContent> {
    let o = account_order;
    vec![
        NotificationContent::OrderReceived {
            order: o(),
            lines: vec![
                OrderLineSummary {
                    description: "Business Cards".into(),
                    quantity: 500,
                    copies: 1,
                },
                OrderLineSummary {
                    description: "A4 Flyers".into(),
                    quantity: 1000,
                    copies: 2,
                },
            ],
            total_gross: Money::lit("1234.50"),
            currency: Currency::CZK,
            delivery: DeliveryInfo::Pickup {
                place: sample_pickup(),
            },
            payment: PaymentInfo::BankTransfer {
                iban: "CZ6508000000192000145399".into(),
                bic: Some("GIBACZPX".into()),
                account_holder: "PrintCraft Studio s.r.o.".into(),
                variable_symbol: "20260042".into(),
            },
        },
        NotificationContent::PaymentReceived {
            order: o(),
            amount: Money::lit("1234.50"),
            currency: Currency::CZK,
        },
        NotificationContent::OrderAccepted { order: o() },
        NotificationContent::OrderOnHold {
            order: o(),
            reason: "Missing 3 mm bleed on cover".into(),
        },
        NotificationContent::OrderResumed { order: o() },
        NotificationContent::ReadyForPickup {
            order: o(),
            place: Some(sample_pickup()),
        },
        NotificationContent::OrderDispatched {
            order: o(),
            service: Some("PPL".into()),
        },
        NotificationContent::OrderCancelled {
            order: o(),
            reason: "Cancelled on customer request".into(),
        },
        NotificationContent::ArtworkChangesRequested {
            order: o(),
            item: "Business Cards".into(),
            notes: "Low image resolution (72 DPI)".into(),
        },
        NotificationContent::ArtworkRejected {
            order: o(),
            item: "A4 Flyers".into(),
            reason: "Corrupted PDF file".into(),
        },
        NotificationContent::LoginOtp {
            code: "482910".into(),
            expires_in_minutes: 5,
        },
    ]
}

#[tokio::test]
async fn renders_non_empty_subject_text_and_html_for_all_notification_kinds_in_en_and_cs() {
    let renderer = EmailNotificationRenderer::new(branding());
    let kinds: Vec<NotificationKind> = all_contents().iter().map(|c| c.kind()).collect();
    assert_eq!(kinds, NotificationKind::ALL.to_vec());
    for lang in [Language::En, Language::Cs] {
        let recipient = email_recipient(lang, "Alice Novak");
        for content in all_contents() {
            let kind = content.kind();
            match renderer.render(&content, &recipient).await.unwrap() {
                RenderedMessage::Email {
                    subject,
                    text,
                    html,
                } => {
                    assert!(
                        !subject.trim().is_empty(),
                        "{lang}/{kind} subject was empty"
                    );
                    let token = if kind == NotificationKind::LoginOtp {
                        "482910"
                    } else {
                        "ORD-2026-0042"
                    };
                    assert!(subject.contains(token), "{lang}/{kind}: {subject}");
                    assert!(
                        subject.ends_with("| PrintCraft Studio"),
                        "{lang}/{kind}: {subject}"
                    );
                    assert!(!text.trim().is_empty());
                    assert!(!html.trim().is_empty());
                    assert!(html.contains(&format!("<html lang=\"{}\">", lang.code())));
                }
                other => panic!("Expected RenderedMessage::Email for {lang}/{kind}, got {other:?}"),
            }
        }
    }
}

#[test]
fn escapes_html_special_characters_in_user_supplied_strings() {
    let malicious = r#"<script>alert("xss" & 'boom')</script>"#;
    let recipient = email_recipient(Language::En, r#"Bob <b>"Admin"</b> & Co"#);
    let content = NotificationContent::OrderOnHold {
        order: account_order(),
        reason: malicious.into(),
    };
    let custom = BrandingSettings::new(
        "Print & <Craft>",
        Some("https://shop.test/?a=1&b=2".to_string()),
    );
    let mail = EmailTemplates::render(&content, &recipient, &custom);

    assert!(!mail.html.contains("<script>"));
    assert!(
        mail.html
            .contains("&lt;script&gt;alert(&quot;xss&quot; &amp; &#39;boom&#39;)&lt;/script&gt;")
    );
    assert!(
        mail.html
            .contains("Bob &lt;b&gt;&quot;Admin&quot;&lt;/b&gt; &amp; Co")
    );
    assert!(mail.html.contains("Print &amp; &lt;Craft&gt;"));
    assert!(mail.html.contains("https://shop.test/?a=1&amp;b=2"));
}

#[test]
fn links_account_orders_to_my_account_and_guest_orders_to_their_own_page_only_with_a_storefront_url()
 {
    let with_url = BrandingSettings {
        storefront_url: Some("https://shop.test/".into()),
        ..Default::default()
    };
    let no_url = BrandingSettings::default();
    let recipient = email_recipient(Language::En, "Alice Novak");
    let account = "https://shop.test/#/account";
    let guest = "https://shop.test/#/order/guest-order-link-key-43";
    let accepted = |order: OrderRef| NotificationContent::OrderAccepted { order };

    let m1 = EmailTemplates::render(&accepted(account_order()), &recipient, &with_url);
    let m2 = EmailTemplates::render(&accepted(guest_order()), &recipient, &with_url);
    let m3 = EmailTemplates::render(&accepted(account_order()), &recipient, &no_url);
    let m4 = EmailTemplates::render(&accepted(guest_order()), &recipient, &no_url);

    assert!(
        m1.text.contains(account) && m1.html.contains(account) && !m1.text.contains("#/order/")
    );
    assert!(m2.text.contains(guest) && m2.html.contains(guest) && !m2.text.contains(account));
    assert!(!m3.text.contains("https://") && !m3.html.contains("shop.test"));
    assert!(!m4.text.contains("https://") && !m4.html.contains("shop.test"));
}

#[test]
fn a_guests_order_mail_says_to_keep_its_private_link_their_artwork_request_links_to_the_upload_page()
 {
    let with_url = BrandingSettings {
        storefront_url: Some("https://shop.test".into()),
        ..Default::default()
    };
    let no_url = BrandingSettings::default();
    let received = |order: OrderRef| NotificationContent::OrderReceived {
        order,
        lines: vec![OrderLineSummary {
            description: "Flyers".into(),
            quantity: 100,
            copies: 1,
        }],
        total_gross: Money::lit("100"),
        currency: Currency::CZK,
        delivery: DeliveryInfo::Pickup {
            place: sample_pickup(),
        },
        payment: PaymentInfo::Card {},
    };
    let changes = NotificationContent::ArtworkChangesRequested {
        order: guest_order(),
        item: "Flyers".into(),
        notes: "Missing bleed".into(),
    };
    let en = email_recipient(Language::En, "Alice Novak");
    let cs = email_recipient(Language::Cs, "Alice Novak");

    let guest_mail = EmailTemplates::render(&received(guest_order()), &en, &with_url);
    let account_mail = EmailTemplates::render(&received(account_order()), &en, &with_url);
    let guest_cs = EmailTemplates::render(&received(guest_order()), &cs, &with_url);
    let linked = EmailTemplates::render(&changes, &en, &with_url);
    let unlinked = EmailTemplates::render(&changes, &en, &no_url);

    assert!(
        guest_mail.text.contains("Keep this e-mail")
            && !account_mail.text.contains("Keep this e-mail")
    );
    assert!(guest_cs.text.contains("uschovejte"));
    assert!(
        linked
            .text
            .contains("Upload a corrected file: https://shop.test/#/order/guest-order-link-key-43")
    );
    assert!(!linked.text.contains("replying to this e-mail"));
    assert!(unlinked.text.contains("replying to this e-mail"));
}

#[tokio::test]
async fn fails_with_unsupported_channel_for_non_email_recipients() {
    let sms = Recipient::new(
        "Bob",
        Language::Cs,
        RecipientAddress::Sms {
            phone: NonEmptyString::unchecked("+420777123456"),
        },
    );
    let result = EmailNotificationRenderer::new(branding())
        .render(
            &NotificationContent::OrderAccepted {
                order: account_order(),
            },
            &sms,
        )
        .await;
    assert_eq!(
        result,
        Err(NotificationError::UnsupportedChannel {
            channel: NotificationChannel::Sms
        })
    );
}

#[test]
fn formats_money_in_en_and_cs() {
    let amount = Money::lit("1234.5");
    let neg = Money::lit("-99.95");
    assert_eq!(
        money_format(amount, Currency::CZK, Language::En),
        "CZK 1,234.50"
    );
    assert_eq!(
        money_format(amount, Currency::CZK, Language::Cs),
        "1\u{a0}234,50\u{a0}Kč"
    );
    assert_eq!(
        money_format(amount, Currency::EUR, Language::En),
        "€1,234.50"
    );
    assert_eq!(
        money_format(amount, Currency::EUR, Language::Cs),
        "1\u{a0}234,50\u{a0}€"
    );
    assert_eq!(
        money_format(amount, Currency::USD, Language::En),
        "$1,234.50"
    );
    assert_eq!(
        money_format(amount, Currency::GBP, Language::En),
        "£1,234.50"
    );
    assert_eq!(money_format(neg, Currency::CZK, Language::En), "CZK −99.95");
    assert_eq!(
        money_format(neg, Currency::CZK, Language::Cs),
        "−99,95\u{a0}Kč"
    );
}

/// The scenario e-mails in `rust/fixtures/notifications/RenderedMessage.json` were rendered by the Scala server; one
/// is reproduced from its (known) inputs.
#[test]
fn reproduces_a_scenario_mail_from_the_fixtures() {
    let fixture = mp_shared::testing::read_fixture("notifications/RenderedMessage.json");
    let expected: RenderedMessage = serde_json::from_value(fixture[0].clone()).unwrap();
    let mail: RenderedMessage = EmailTemplates::render(
        &NotificationContent::ArtworkRejected {
            order: OrderRef::new("ORD-2026-0901", OrderPage::Account {}),
            item: "Vizitky".into(),
            reason: "Wrong file".into(),
        },
        &email_recipient(Language::Cs, "Anna"),
        &BrandingSettings::default(),
    )
    .into();
    assert_eq!(mail, expected);
}
