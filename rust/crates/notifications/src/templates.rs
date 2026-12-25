//! EN/CS customer e-mail templates (Scala `02-o-templates` `EmailNotificationRenderer.scala`): the
//! [`EmailNotificationRenderer`] adapter, [`BrandingSettings`], [`EmailTemplates`] and [`money_format`].
//!
//! The copy, the markup and every whitespace detail are ported verbatim; `tests/templates.rs` compares the output
//! with goldens rendered by the Scala code.

use async_trait::async_trait;
use mp_shared::{Currency, Language, Money, decimal};
use rust_decimal::Decimal;

use crate::model::*;
use crate::ports::NotificationRenderer;

/// Store branding used when rendering e-mail templates. `storefront_url` (the storefront's public base URL) turns
/// on the links to the customer's order; without it mails carry no links. `Default` = `"PrintCraft Studio"`, no URL.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct BrandingSettings {
    pub shop_name: String,
    pub storefront_url: Option<String>,
}

impl Default for BrandingSettings {
    fn default() -> Self {
        BrandingSettings {
            shop_name: "PrintCraft Studio".to_string(),
            storefront_url: None,
        }
    }
}

impl BrandingSettings {
    pub fn new(shop_name: impl Into<String>, storefront_url: Option<String>) -> BrandingSettings {
        BrandingSettings {
            shop_name: shop_name.into(),
            storefront_url,
        }
    }

    /// The storefront page following the order: *My account*, or a guest order's own page (`#/order/<key>`).
    pub fn order_url(&self, page: &OrderPage) -> Option<String> {
        self.storefront_url.as_ref().map(|url| {
            let base = url.strip_suffix('/').unwrap_or(url);
            match page {
                OrderPage::Account {} => format!("{base}/#/account"),
                OrderPage::Guest { access_key } => format!("{base}/#/order/{access_key}"),
            }
        })
    }
}

/// [`NotificationRenderer`] adapter for [`NotificationChannel::Email`] in English and Czech; any other channel fails
/// with [`NotificationError::UnsupportedChannel`].
#[derive(Debug, Clone, Default)]
pub struct EmailNotificationRenderer {
    branding: BrandingSettings,
}

impl EmailNotificationRenderer {
    pub fn new(branding: BrandingSettings) -> EmailNotificationRenderer {
        EmailNotificationRenderer { branding }
    }

    pub fn branding(&self) -> &BrandingSettings {
        &self.branding
    }
}

#[async_trait]
impl NotificationRenderer for EmailNotificationRenderer {
    async fn render(
        &self,
        content: &NotificationContent,
        recipient: &Recipient,
    ) -> Result<RenderedMessage, NotificationError> {
        if recipient.channel() != NotificationChannel::Email {
            Err(NotificationError::UnsupportedChannel {
                channel: recipient.channel(),
            })
        } else {
            Ok(EmailTemplates::render(content, recipient, &self.branding).into())
        }
    }
}

/// A rendered e-mail (the fields of [`RenderedMessage::Email`]).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RenderedEmail {
    pub subject: String,
    pub text: String,
    pub html: String,
}

impl From<RenderedEmail> for RenderedMessage {
    fn from(e: RenderedEmail) -> RenderedMessage {
        RenderedMessage::Email {
            subject: e.subject,
            text: e.text,
            html: e.html,
        }
    }
}

/// Customer e-mail templates in English and Czech.
///
/// Each [`NotificationContent`] becomes a small mail (subject + blocks), which is rendered twice: as plain text and
/// as simple, inline-styled HTML that survives mail clients.
pub struct EmailTemplates;

/// Content blocks a mail is made of.
enum Block {
    Para(String),
    /// Highlighted quote of what staff wrote (hold reason, artwork notes, …).
    Callout(String, String),
    /// Label/value rows; `total` is rendered emphasised under them.
    Table(Vec<(String, String)>, Option<(String, String)>),
    Button(String, String),
}

struct Mail {
    subject: String,
    heading: String,
    blocks: Vec<Block>,
}

struct Labels {
    view_order: &'static str,
    upload_artwork: &'static str,
    keep_link: &'static str,
    total_incl_vat: &'static str,
    pcs: &'static str,
    reason: &'static str,
    prepress_notes: &'static str,
    pickup_at: &'static str,
    opening_hours: &'static str,
    delivered_by: &'static str,
    to: &'static str,
    questions: &'static str,
    thanks: &'static str,
    team_prefix: &'static str,
    team_suffix: &'static str,
}

impl Labels {
    fn team(&self, shop: &str) -> String {
        format!("{}{shop}{}", self.team_prefix, self.team_suffix)
    }
}

fn labels(lang: Language) -> Labels {
    match lang {
        Language::En => Labels {
            view_order: "View your order",
            upload_artwork: "Upload a corrected file",
            keep_link: "Keep this e-mail: the button below opens your order, where you can follow its progress and upload print files. Anyone with the link can see the order, so do not share it.",
            total_incl_vat: "Total incl. VAT & delivery",
            pcs: "pcs",
            reason: "Reason",
            prepress_notes: "Notes from our prepress team",
            pickup_at: "Pickup at",
            opening_hours: "Opening hours",
            delivered_by: "Delivery by",
            to: "to",
            questions: "Questions? Just reply to this e-mail.",
            thanks: "Thank you,",
            team_prefix: "the ",
            team_suffix: " team",
        },
        Language::Cs => Labels {
            view_order: "Zobrazit objednávku",
            upload_artwork: "Nahrát upravený soubor",
            keep_link: "Tento e-mail si uschovejte: tlačítko níže otevře vaši objednávku, kde můžete sledovat její průběh a nahrávat tisková data. Objednávku uvidí každý, kdo má odkaz, proto jej nikomu nepřeposílejte.",
            total_incl_vat: "Celkem vč. DPH a dopravy",
            pcs: "ks",
            reason: "Důvod",
            prepress_notes: "Poznámka z předtiskové přípravy",
            pickup_at: "Vyzvednutí:",
            opening_hours: "Otevírací doba",
            delivered_by: "Doručí",
            to: "na adresu",
            questions: "Máte dotaz? Stačí odpovědět na tento e-mail.",
            thanks: "Děkujeme,",
            team_prefix: "tým ",
            team_suffix: "",
        },
    }
}

/// `en` or `cs` text by language (the Scala `if isCs then … else …`).
fn pick(is_cs: bool, cs: impl Into<String>, en: impl Into<String>) -> String {
    if is_cs { cs.into() } else { en.into() }
}

fn para(s: String) -> Block {
    Block::Para(s)
}

fn row(k: impl Into<String>, v: impl Into<String>) -> (String, String) {
    (k.into(), v.into())
}

impl EmailTemplates {
    /// Renders `content` for `recipient` (subject `"<subject> | <shop>"`, plain text, HTML) in the recipient's
    /// language.
    pub fn render(
        content: &NotificationContent,
        recipient: &Recipient,
        branding: &BrandingSettings,
    ) -> RenderedEmail {
        let lang = recipient.language;
        let mail = compose(content, lang, branding);
        let l = labels(lang);
        let greeting = match lang {
            Language::En => {
                let name = java_trim(&recipient.name);
                if name.is_empty() {
                    "Hello,".to_string()
                } else {
                    format!("Hello {name},")
                }
            }
            Language::Cs => "Dobrý den,".to_string(),
        };
        let sign_off = vec![
            l.questions.to_string(),
            format!("{}\n{}", l.thanks, l.team(&branding.shop_name)),
        ];
        RenderedEmail {
            subject: format!("{} | {}", mail.subject, branding.shop_name),
            text: render_text(&greeting, &mail, &sign_off),
            html: render_html(&greeting, &mail, &sign_off, &branding.shop_name, lang),
        }
    }
}

// ── Content per kind ───────────────────────────────────────────────────────

fn compose(content: &NotificationContent, lang: Language, branding: &BrandingSettings) -> Mail {
    let l = labels(lang);
    let is_cs = lang == Language::Cs;
    let money = |m: Money, c: Currency| money_format(m, c, lang);
    let link = |order: &OrderRef| -> Vec<Block> {
        branding
            .order_url(&order.page)
            .map(|url| Block::Button(l.view_order.to_string(), url))
            .into_iter()
            .collect()
    };
    // A guest's link is the only way back to the order: say so, and that it opens the order for anyone holding it.
    let keep_link = |order: &OrderRef| -> Vec<Block> {
        match order.page {
            OrderPage::Guest { .. } if branding.storefront_url.is_some() => {
                vec![para(l.keep_link.to_string())]
            }
            _ => Vec::new(),
        }
    };

    match content {
        NotificationContent::OrderReceived {
            order,
            lines,
            total_gross,
            currency,
            delivery,
            payment,
        } => {
            let rows: Vec<(String, String)> = lines
                .iter()
                .map(|line| {
                    let qty = if line.copies > 1 {
                        format!("{} × {} {}", line.copies, line.quantity, l.pcs)
                    } else {
                        format!("{} {}", line.quantity, l.pcs)
                    };
                    (line.description.clone(), qty)
                })
                .collect();
            let delivery_block = match delivery {
                DeliveryInfo::Pickup { place } => para(format!(
                    "{} {}, {}{}.",
                    l.pickup_at,
                    place.name,
                    place.address,
                    place
                        .opening_hours
                        .as_ref()
                        .map(|h| format!(" ({}: {h})", l.opening_hours))
                        .unwrap_or_default()
                )),
                DeliveryInfo::Courier { service, address } => {
                    para(format!("{} {service} {} {address}.", l.delivered_by, l.to))
                }
            };
            let payment_blocks = match payment {
                PaymentInfo::BankTransfer {
                    iban,
                    bic,
                    account_holder,
                    variable_symbol,
                } => {
                    let mut table_rows =
                        vec![row(pick(is_cs, "Účet (IBAN)", "Account (IBAN)"), iban)];
                    if let Some(b) = bic {
                        table_rows.push(row("BIC", b));
                    }
                    table_rows.push(row(
                        pick(is_cs, "Majitel účtu", "Account holder"),
                        account_holder,
                    ));
                    table_rows.push(row(
                        pick(is_cs, "Variabilní symbol", "Variable symbol"),
                        variable_symbol,
                    ));
                    vec![
                        para(pick(
                            is_cs,
                            "Objednávku prosím uhraďte bankovním převodem. Jakmile platbu přijmeme, dáme vám vědět.",
                            "Please pay by bank transfer. We will let you know as soon as the payment arrives.",
                        )),
                        Block::Table(
                            table_rows,
                            Some(row(
                                pick(is_cs, "Částka", "Amount"),
                                money(*total_gross, *currency),
                            )),
                        ),
                    ]
                }
                PaymentInfo::Card {} => vec![para(pick(
                    is_cs,
                    "Platba kartou: potvrzení platby vám pošleme zvlášť.",
                    "Card payment: we will confirm the payment separately.",
                ))],
                PaymentInfo::OnAccount { due_days } => {
                    let due = due_days
                        .map(|d| {
                            pick(
                                is_cs,
                                format!(" se splatností {d} dní"),
                                format!(", due in {d} days"),
                            )
                        })
                        .unwrap_or_default();
                    vec![para(pick(
                        is_cs,
                        format!("Fakturu vystavíme na váš účet{due}."),
                        format!("We will invoice your account{due}."),
                    ))]
                }
            };
            let mut blocks = vec![
                para(pick(
                    is_cs,
                    "Vaši objednávku jsme přijali. Než ji pošleme do výroby, zkontrolujeme tiskové podklady — pokud bude něco potřeba upravit, ozveme se.",
                    "We have received your order. Before it goes to production we check your print files — if anything needs fixing, we will get in touch.",
                )),
                Block::Table(
                    rows,
                    Some(row(l.total_incl_vat, money(*total_gross, *currency))),
                ),
                delivery_block,
            ];
            blocks.extend(payment_blocks);
            blocks.extend(keep_link(order));
            blocks.extend(link(order));
            Mail {
                subject: pick(
                    is_cs,
                    format!("Přijali jsme vaši objednávku {}", order.number),
                    format!("We received your order {}", order.number),
                ),
                heading: pick(
                    is_cs,
                    format!("Děkujeme za objednávku {}", order.number),
                    format!("Thank you for your order {}", order.number),
                ),
                blocks,
            }
        }

        NotificationContent::PaymentReceived {
            order,
            amount,
            currency,
        } => {
            let mut blocks = vec![para(pick(
                is_cs,
                format!(
                    "Obdrželi jsme platbu {} za objednávku {}. Děkujeme!",
                    money(*amount, *currency),
                    order.number
                ),
                format!(
                    "We have received your payment of {} for order {}. Thank you!",
                    money(*amount, *currency),
                    order.number
                ),
            ))];
            blocks.extend(link(order));
            Mail {
                subject: pick(
                    is_cs,
                    format!("Platba za objednávku {} přijata", order.number),
                    format!("Payment received for order {}", order.number),
                ),
                heading: pick(is_cs, "Platba přijata", "Payment received"),
                blocks,
            }
        }

        NotificationContent::OrderAccepted { order } => {
            let mut blocks = vec![para(pick(
                is_cs,
                format!(
                    "Podklady k objednávce {} jsou v pořádku a objednávka míří do výroby.",
                    order.number
                ),
                format!(
                    "The print files for order {} are fine and the order is heading into production.",
                    order.number
                ),
            ))];
            blocks.extend(link(order));
            Mail {
                subject: pick(
                    is_cs,
                    format!("Objednávka {} je přijata ke zpracování", order.number),
                    format!("Order {} accepted", order.number),
                ),
                heading: pick(
                    is_cs,
                    "Objednávku jsme přijali ke zpracování",
                    "Your order is accepted",
                ),
                blocks,
            }
        }

        NotificationContent::OrderOnHold { order, reason } => {
            let mut blocks = vec![
                para(pick(
                    is_cs,
                    format!(
                        "Objednávku {} jsme museli pozastavit. Abychom mohli pokračovat, potřebujeme od vás reakci:",
                        order.number
                    ),
                    format!(
                        "We had to put order {} on hold. We need your input to continue:",
                        order.number
                    ),
                )),
                Block::Callout(l.reason.to_string(), reason.clone()),
                para(pick(
                    is_cs,
                    "Stačí odpovědět na tento e-mail.",
                    "Simply reply to this e-mail.",
                )),
            ];
            blocks.extend(link(order));
            Mail {
                subject: pick(
                    is_cs,
                    format!("Objednávka {} je pozastavena", order.number),
                    format!("Order {} is on hold", order.number),
                ),
                heading: pick(
                    is_cs,
                    "Objednávku jsme pozastavili",
                    "Your order is on hold",
                ),
                blocks,
            }
        }

        NotificationContent::OrderResumed { order } => {
            let mut blocks = vec![para(pick(
                is_cs,
                format!(
                    "Objednávka {} už není pozastavená a pokračujeme v jejím zpracování.",
                    order.number
                ),
                format!(
                    "Order {} is no longer on hold and we are processing it again.",
                    order.number
                ),
            ))];
            blocks.extend(link(order));
            Mail {
                subject: pick(
                    is_cs,
                    format!("Objednávka {} pokračuje", order.number),
                    format!("Order {} resumed", order.number),
                ),
                heading: pick(is_cs, "Pokračujeme ve zpracování", "We are back on it"),
                blocks,
            }
        }

        NotificationContent::ReadyForPickup { order, place } => {
            let place_where = match place {
                None => pick(is_cs, "na naší provozovně", "at our shop"),
                Some(p) => format!("{}, {}", p.name, p.address),
            };
            let mut blocks = vec![para(pick(
                is_cs,
                format!(
                    "Objednávka {} je hotová a čeká na vás: {place_where}.",
                    order.number
                ),
                format!(
                    "Order {} is done and waiting for you: {place_where}.",
                    order.number
                ),
            ))];
            if let Some(hours) = place.as_ref().and_then(|p| p.opening_hours.as_ref()) {
                blocks.push(Block::Table(vec![row(l.opening_hours, hours)], None));
            }
            blocks.extend(link(order));
            Mail {
                subject: pick(
                    is_cs,
                    format!("Objednávka {} je připravena k vyzvednutí", order.number),
                    format!("Order {} is ready for pickup", order.number),
                ),
                heading: pick(is_cs, "Připraveno k vyzvednutí", "Ready for pickup"),
                blocks,
            }
        }

        NotificationContent::OrderDispatched { order, service } => {
            let via = service
                .as_ref()
                .map(|s| {
                    pick(
                        is_cs,
                        format!(" přepravní službou {s}"),
                        format!(" with {s}"),
                    )
                })
                .unwrap_or_default();
            let mut blocks = vec![para(pick(
                is_cs,
                format!("Objednávku {} jsme odeslali{via}.", order.number),
                format!("We have dispatched order {}{via}.", order.number),
            ))];
            blocks.extend(link(order));
            Mail {
                subject: pick(
                    is_cs,
                    format!("Objednávka {} je na cestě", order.number),
                    format!("Order {} is on its way", order.number),
                ),
                heading: pick(is_cs, "Objednávka je na cestě", "Your order is on its way"),
                blocks,
            }
        }

        NotificationContent::OrderCancelled { order, reason } => {
            let mut blocks = vec![
                para(pick(
                    is_cs,
                    format!("Objednávka {} byla zrušena.", order.number),
                    format!("Order {} was cancelled.", order.number),
                )),
                Block::Callout(l.reason.to_string(), reason.clone()),
                para(pick(
                    is_cs,
                    "Pokud jste již platili, peníze vám vrátíme. Pokud jde o omyl, odpovězte prosím na tento e-mail.",
                    "If you have already paid, we will refund you. If this is a mistake, please reply to this e-mail.",
                )),
            ];
            blocks.extend(link(order));
            Mail {
                subject: pick(
                    is_cs,
                    format!("Objednávka {} byla zrušena", order.number),
                    format!("Order {} was cancelled", order.number),
                ),
                heading: pick(is_cs, "Objednávka zrušena", "Order cancelled"),
                blocks,
            }
        }

        NotificationContent::ArtworkChangesRequested { order, item, notes } => {
            let mut blocks = vec![
                para(pick(
                    is_cs,
                    format!(
                        "Při kontrole podkladů k položce „{item}“ objednávky {} jsme narazili na problém. Nahrajte prosím upravený soubor.",
                        order.number
                    ),
                    format!(
                        "While checking the print file for “{item}” in order {} we found a problem. Please upload a corrected file.",
                        order.number
                    ),
                )),
                Block::Callout(l.prepress_notes.to_string(), notes.clone()),
            ];
            match branding.order_url(&order.page) {
                None => blocks.push(para(pick(
                    is_cs,
                    "Upravený soubor nám můžete poslat odpovědí na tento e-mail.",
                    "You can send the corrected file by replying to this e-mail.",
                ))),
                Some(url) => blocks.push(Block::Button(l.upload_artwork.to_string(), url)),
            }
            Mail {
                subject: pick(
                    is_cs,
                    format!("Objednávka {}: potřebujeme upravené podklady", order.number),
                    format!("Order {}: please upload new artwork", order.number),
                ),
                heading: pick(
                    is_cs,
                    "Potřebujeme upravené tiskové podklady",
                    "We need updated artwork",
                ),
                blocks,
            }
        }

        NotificationContent::ArtworkRejected {
            order,
            item,
            reason,
        } => {
            let mut blocks = vec![
                para(pick(
                    is_cs,
                    format!(
                        "Soubor k položce „{item}“ objednávky {} nemůžeme použít pro tisk.",
                        order.number
                    ),
                    format!(
                        "We cannot use the file for “{item}” in order {} for printing.",
                        order.number
                    ),
                )),
                Block::Callout(l.reason.to_string(), reason.clone()),
                para(pick(
                    is_cs,
                    "Odpovězte prosím na tento e-mail a domluvíme se, jak dál.",
                    "Please reply to this e-mail so we can agree on how to proceed.",
                )),
            ];
            blocks.extend(link(order));
            Mail {
                subject: pick(
                    is_cs,
                    format!("Objednávka {}: podklady nelze použít", order.number),
                    format!("Order {}: artwork rejected", order.number),
                ),
                heading: pick(
                    is_cs,
                    "Tiskové podklady nelze použít",
                    "We cannot print this artwork",
                ),
                blocks,
            }
        }

        NotificationContent::LoginOtp {
            code,
            expires_in_minutes,
        } => {
            let m = *expires_in_minutes;
            let expiry_cs = if m == 1 {
                "1 minutu".to_string()
            } else if (2..=4).contains(&m) {
                format!("{m} minuty")
            } else {
                format!("{m} minut")
            };
            let expiry_en = if m == 1 {
                "1 minute".to_string()
            } else {
                format!("{m} minutes")
            };
            Mail {
                subject: pick(
                    is_cs,
                    format!("Váš přihlašovací kód: {code}"),
                    format!("Your sign-in code: {code}"),
                ),
                heading: pick(is_cs, "Přihlašovací kód", "Your sign-in code"),
                blocks: vec![
                    para(pick(
                        is_cs,
                        format!(
                            "Pro přihlášení do svého účtu zadejte tento jednorázový kód. Kód je platný {expiry_cs}."
                        ),
                        format!(
                            "Use this one-time code to sign in to your account. It expires in {expiry_en}."
                        ),
                    )),
                    Block::Callout(
                        pick(is_cs, "Jednorázový kód", "One-time code"),
                        code.clone(),
                    ),
                    para(pick(
                        is_cs,
                        "Pokud jste o přihlášení nežádali, můžete tento e-mail bezpečně ignorovat.",
                        "If you did not request this code, you can safely ignore this e-mail.",
                    )),
                ],
            }
        }
    }
}

// ── Renderers ──────────────────────────────────────────────────────────────

fn render_text(greeting: &str, mail: &Mail, sign_off: &[String]) -> String {
    let body = mail.blocks.iter().map(|block| match block {
        Block::Para(t) => t.clone(),
        Block::Callout(label, t) => format!(
            "{label}:\n{}",
            scala_lines(t)
                .iter()
                .map(|l| format!("> {l}"))
                .collect::<Vec<_>>()
                .join("\n")
        ),
        Block::Table(rows, total) => {
            let width = rows
                .iter()
                .chain(total.iter())
                .map(|(k, _)| utf16_len(k))
                .max()
                .unwrap_or(0);
            rows.iter()
                .chain(total.iter())
                .map(|(k, v)| format!("  {}  {v}", pad_to(k, width)))
                .collect::<Vec<_>>()
                .join("\n")
        }
        Block::Button(label, url) => format!("{label}: {url}"),
    });
    let parts: Vec<String> = [greeting.to_string(), mail.heading.clone()]
        .into_iter()
        .chain(body)
        .chain(sign_off.iter().cloned())
        .collect();
    parts.join("\n\n") + "\n"
}

const INK: &str = "#1f2937";
const MUTED: &str = "#6b7280";
const ACCENT: &str = "#4f46e5";
const LINE: &str = "#e5e7eb";

fn render_html(
    greeting: &str,
    mail: &Mail,
    sign_off: &[String],
    shop_name: &str,
    lang: Language,
) -> String {
    let p = format!("margin:0 0 16px;font-size:15px;line-height:1.55;color:{INK}");
    let body: Vec<String> = mail
        .blocks
        .iter()
        .map(|block| match block {
            Block::Para(t) => format!(r#"<p style="{p}">{}</p>"#, esc(t)),
            Block::Callout(label, t) => format!(
                concat!(
                    r#"<div style="margin:0 0 16px;padding:12px 16px;border-left:4px solid #f59e0b;background:#fffbeb;border-radius:4px">"#,
                    r#"<div style="font-size:12px;font-weight:700;text-transform:uppercase;letter-spacing:.04em;color:#92400e;margin-bottom:4px">{label}</div>"#,
                    r#"<div style="font-size:15px;line-height:1.5;color:{ink};white-space:pre-line">{text}</div></div>"#
                ),
                label = esc(label),
                ink = INK,
                text = esc(t)
            ),
            Block::Table(rows, total) => {
                let cell = format!("padding:8px 0;border-bottom:1px solid {LINE};font-size:14px;color:{INK}");
                let trs = rows.iter().map(|(k, v)| {
                    format!(
                        r#"<tr><td style="{cell}">{}</td><td style="{cell};text-align:right;white-space:nowrap">{}</td></tr>"#,
                        esc(k),
                        esc(v)
                    )
                });
                let tot = total.iter().map(|(k, v)| {
                    format!(
                        concat!(
                            r#"<tr><td style="padding:10px 0;font-size:15px;font-weight:700;color:{ink}">{k}</td>"#,
                            r#"<td style="padding:10px 0;font-size:15px;font-weight:700;color:{ink};text-align:right;white-space:nowrap">{v}</td></tr>"#
                        ),
                        ink = INK,
                        k = esc(k),
                        v = esc(v)
                    )
                });
                format!(
                    r#"<table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="border-collapse:collapse;margin:0 0 16px">{}</table>"#,
                    trs.chain(tot).collect::<String>()
                )
            }
            Block::Button(label, url) => format!(
                r#"<p style="margin:8px 0 24px"><a href="{}" style="display:inline-block;padding:12px 20px;background:{ACCENT};color:#ffffff;text-decoration:none;border-radius:6px;font-weight:600;font-size:15px">{}</a></p>"#,
                esc(url),
                esc(label)
            ),
        })
        .collect();
    let footer: String = sign_off
        .iter()
        .map(|s| {
            format!(
                r#"<p style="margin:0 0 8px;font-size:14px;line-height:1.5;color:{MUTED};white-space:pre-line">{}</p>"#,
                esc(s)
            )
        })
        .collect();
    // The Scala source is an `s"""…|…""".stripMargin` string: the margin is stripped after interpolation, so it is
    // built the same way here.
    let template = format!(
        r#"<!doctype html>
       |<html lang="{code}"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>{title}</title></head>
       |<body style="margin:0;padding:0;background:#f3f4f6;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,Helvetica,Arial,sans-serif">
       |<table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="background:#f3f4f6"><tr><td align="center" style="padding:24px 12px">
       |<table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="max-width:600px;background:#ffffff;border-radius:8px;border:1px solid {LINE}">
       |<tr><td style="padding:20px 28px;border-bottom:1px solid {LINE};font-size:18px;font-weight:700;color:{ACCENT}">{shop}</td></tr>
       |<tr><td style="padding:28px">
       |<p style="{p}">{greeting}</p>
       |<h1 style="margin:0 0 16px;font-size:22px;line-height:1.3;color:{INK}">{heading}</h1>
       |{body}
       |<div style="margin-top:24px;padding-top:16px;border-top:1px solid {LINE}">{footer}</div>
       |</td></tr></table>
       |</td></tr></table>
       |</body></html>
       |"#,
        code = lang.code(),
        title = esc(&mail.subject),
        shop = esc(shop_name),
        greeting = esc(greeting),
        heading = esc(&mail.heading),
        body = body.join("\n"),
    );
    strip_margin(&template)
}

fn esc(s: &str) -> String {
    let mut b = String::with_capacity(s.len() + 16);
    for c in s.chars() {
        match c {
            '&' => b.push_str("&amp;"),
            '<' => b.push_str("&lt;"),
            '>' => b.push_str("&gt;"),
            '"' => b.push_str("&quot;"),
            '\'' => b.push_str("&#39;"),
            c => b.push(c),
        }
    }
    b
}

// ── Scala string semantics ─────────────────────────────────────────────────

/// Java `String.trim`: strips chars `<= ' '`.
fn java_trim(s: &str) -> &str {
    s.trim_matches(|c: char| c <= ' ')
}

/// Java `String.length` (UTF-16 code units).
fn utf16_len(s: &str) -> usize {
    s.encode_utf16().count()
}

/// Scala `padTo(width, ' ')` (width in UTF-16 code units).
fn pad_to(s: &str, width: usize) -> String {
    let len = utf16_len(s);
    let mut out = s.to_string();
    out.extend(std::iter::repeat_n(' ', width.saturating_sub(len)));
    out
}

/// Scala `linesWithSeparators`: lines split after `\n`, `\r` or `\r\n`, each keeping its terminator.
fn lines_with_separators(s: &str) -> Vec<&str> {
    let bytes = s.as_bytes();
    let mut lines = Vec::new();
    let mut start = 0;
    let mut i = 0;
    while i < bytes.len() {
        match bytes[i] {
            b'\n' => {
                lines.push(&s[start..=i]);
                start = i + 1;
            }
            b'\r' => {
                let end = if bytes.get(i + 1) == Some(&b'\n') {
                    i + 1
                } else {
                    i
                };
                lines.push(&s[start..=end]);
                i = end;
                start = end + 1;
            }
            _ => {}
        }
        i += 1;
    }
    if start < bytes.len() {
        lines.push(&s[start..]);
    }
    lines
}

/// Scala `linesIterator`: the lines without their terminators (no trailing empty line).
fn scala_lines(s: &str) -> Vec<&str> {
    lines_with_separators(s)
        .into_iter()
        .map(|l| {
            l.strip_suffix("\r\n")
                .or_else(|| l.strip_suffix('\n'))
                .or_else(|| l.strip_suffix('\r'))
                .unwrap_or(l)
        })
        .collect()
}

/// Scala `stripMargin`: on every line, leading chars `<= ' '` followed by `|` are removed (with the `|`).
fn strip_margin(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    for line in lines_with_separators(s) {
        let rest = line.trim_start_matches(|c: char| c <= ' ');
        match rest.strip_prefix('|') {
            Some(stripped) if !rest.is_empty() => out.push_str(stripped),
            _ => out.push_str(line),
        }
    }
    out
}

/// Money as customers read it in each language (`1 234,50 Kč` / `CZK 1,234.50`; Scala `MoneyFormat`).
pub fn money_format(money: Money, currency: Currency, lang: Language) -> String {
    let rounded = decimal::round_half_up(money.rounded().value(), 2);
    let neg = rounded < Decimal::ZERO;
    let abs = rounded.abs().to_string();
    let (int_part, frac_part) = match abs.split_once('.') {
        Some((i, f)) => (i.to_string(), f.to_string()),
        None => (abs.clone(), "00".to_string()),
    };
    let (group_sep, dec_sep) = if lang == Language::Cs {
        ("\u{a0}", ",")
    } else {
        (",", ".")
    };
    let digits: Vec<char> = int_part.chars().collect();
    let mut grouped = String::new();
    for (i, c) in digits.iter().enumerate() {
        if i > 0 && (digits.len() - i).is_multiple_of(3) {
            grouped.push_str(group_sep);
        }
        grouped.push(*c);
    }
    let num = format!(
        "{}{grouped}{dec_sep}{frac_part}",
        if neg { "−" } else { "" }
    );
    match currency {
        Currency::CZK => {
            if lang == Language::Cs {
                format!("{num}\u{a0}Kč")
            } else {
                format!("CZK {num}")
            }
        }
        Currency::EUR => {
            if lang == Language::Cs {
                format!("{num}\u{a0}€")
            } else {
                format!("€{num}")
            }
        }
        Currency::USD => format!("${num}"),
        Currency::GBP => format!("£{num}"),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn scala_string_helpers() {
        assert_eq!(scala_lines(""), Vec::<&str>::new());
        assert_eq!(scala_lines("a\n"), vec!["a"]);
        assert_eq!(scala_lines("a\r\nb\rc\n\nd"), vec!["a", "b", "c", "", "d"]);
        assert_eq!(strip_margin("x\n   |y\n|z\n  w\n"), "x\ny\nz\n  w\n");
        assert_eq!(pad_to("ab", 4), "ab  ");
        assert_eq!(java_trim("\t a \n"), "a");
    }
}
