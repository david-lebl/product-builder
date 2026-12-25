//! Cross-context ACL adapters (Scala `apps/runtime/wiring` `mpbuilder.{identity,pricing}.adapters`).

use std::sync::Arc;

use async_trait::async_trait;
use mp_customers::{CustomerIdentifier, CustomerService, CustomerStatus};
use mp_identity::{
    CustomerAccountLookupPort, LoginIdentifier, OtpChallengeId, OtpCode, OtpDeliveryPort,
    Principal, ResolvedAccount,
};
use mp_manufacturing::{CapacitySnapshot, ManufacturingService};
use mp_notifications::{
    NotificationContent, NotificationId, NotificationKind, NotificationRenderer,
    NotificationSender, OutboundNotification, Recipient, RecipientAddress,
};
use mp_pricing::{BusyPeriodMultiplier, CapacitySupplier, DynamicPricingContext, capacity_from};
use mp_shared::{Language, NonEmptyString};
use rust_decimal::Decimal;

/// ACL adapter bridging `identity`'s `CustomerAccountLookupPort` to `customers`'s `CustomerService` (Scala
/// `CustomerServiceLookupAdapter`).
pub struct CustomerServiceLookupAdapter {
    customer_service: Arc<dyn CustomerService>,
}

impl CustomerServiceLookupAdapter {
    pub fn new(customer_service: Arc<dyn CustomerService>) -> CustomerServiceLookupAdapter {
        CustomerServiceLookupAdapter { customer_service }
    }
}

#[async_trait]
impl CustomerAccountLookupPort for CustomerServiceLookupAdapter {
    async fn resolve_customer(&self, identifier: &LoginIdentifier) -> Option<ResolvedAccount> {
        let cust_id = match identifier {
            LoginIdentifier::Email { email } => CustomerIdentifier::Email {
                email: email.clone(),
            },
            LoginIdentifier::CompanyRegNo {
                registration_number,
            } => CustomerIdentifier::CompanyRegNo {
                registration_number: registration_number.clone(),
            },
            LoginIdentifier::VatId { vat_id } => CustomerIdentifier::VatId {
                vat_id: vat_id.clone(),
            },
        };
        let view = self
            .customer_service
            .find_by_identifier(&cust_id)
            .await
            .ok()?;
        let display = NonEmptyString::unchecked(match &view.company {
            Some(c) => c.legal_name.value().to_string(),
            None => format!(
                "{} {}",
                view.contact.first_name.value(),
                view.contact.last_name.value()
            ),
        });
        let principal = Principal::customer(view.id.clone(), display, view.contact.email.clone());
        let is_active = view.status == CustomerStatus::Active;
        let inactive_reason =
            (!is_active).then(|| format!("Customer account is {}", view.status.name()));
        Some(ResolvedAccount {
            principal,
            is_active,
            inactive_reason,
        })
    }
}

/// Delivers one-time sign-in codes directly through the [`NotificationRenderer`] and [`NotificationSender`] (Scala
/// `NotificationOtpDelivery`).
///
/// Intentionally bypasses the persistent notification outbox so plaintext OTP codes are never stored in
/// PostgreSQL and expired codes are never retried later.
pub struct NotificationOtpDelivery {
    renderer: Arc<dyn NotificationRenderer>,
    sender: Arc<dyn NotificationSender>,
}

impl NotificationOtpDelivery {
    pub fn new(
        renderer: Arc<dyn NotificationRenderer>,
        sender: Arc<dyn NotificationSender>,
    ) -> NotificationOtpDelivery {
        NotificationOtpDelivery { renderer, sender }
    }
}

#[async_trait]
impl OtpDeliveryPort for NotificationOtpDelivery {
    async fn send_otp(
        &self,
        challenge_id: &OtpChallengeId,
        principal: &Principal,
        code: &OtpCode,
        language: Language,
        ttl: chrono::Duration,
    ) {
        let minutes = std::cmp::max(1, (ttl.num_milliseconds() / 60000) as i32);
        let recipient = Recipient::new(
            principal.display_name().value(),
            language,
            RecipientAddress::email(principal.email().clone()),
        );
        let content = NotificationContent::LoginOtp {
            code: code.value().to_string(),
            expires_in_minutes: minutes,
        };
        let id = NotificationId::unchecked(format!("otp/{}/email", challenge_id.value()));
        match self.renderer.render(&content, &recipient).await {
            Ok(rendered) => {
                let outbound = OutboundNotification {
                    id,
                    kind: NotificationKind::LoginOtp,
                    recipient,
                    message: rendered,
                };
                if let Err(e) = self.sender.send(&outbound).await {
                    tracing::error!(
                        "OTP e-mail delivery failed for {}: {:?}",
                        principal.email().value(),
                        e
                    );
                }
            }
            Err(e) => tracing::error!(
                "OTP e-mail rendering failed for {}: {:?}",
                principal.email().value(),
                e
            ),
        }
    }
}

/// ACL bridge translating `manufacturing`'s live [`CapacitySnapshot`] into `pricing`'s [`DynamicPricingContext`]
/// (Scala `ManufacturingCapacityBridge`).
pub struct ManufacturingCapacityBridge;

impl ManufacturingCapacityBridge {
    /// Scala default `expressMultiplierCap = 2`.
    pub const DEFAULT_EXPRESS_MULTIPLIER_CAP: Decimal = Decimal::TWO;

    pub fn to_dynamic_pricing_context(
        snapshot: &CapacitySnapshot,
        busy_periods: Vec<BusyPeriodMultiplier>,
        express_multiplier_cap: Decimal,
    ) -> DynamicPricingContext {
        DynamicPricingContext {
            global_utilisation: snapshot.global_utilisation,
            busy_periods,
            express_multiplier_cap,
        }
    }

    /// The pricing capacity supplier re-reading the live shop-floor load of `manufacturing` on every quote, plus the
    /// seasonal `busy_periods` (what `AppAssembly` hands `ContextAdapters::pricing`).
    pub fn supplier(
        manufacturing: Arc<dyn ManufacturingService>,
        busy_periods: Vec<BusyPeriodMultiplier>,
    ) -> CapacitySupplier {
        capacity_from(move || {
            let manufacturing = manufacturing.clone();
            let busy_periods = busy_periods.clone();
            async move {
                let snapshot = manufacturing.current_capacity().await;
                ManufacturingCapacityBridge::to_dynamic_pricing_context(
                    &snapshot,
                    busy_periods,
                    Self::DEFAULT_EXPRESS_MULTIPLIER_CAP,
                )
            }
        })
    }
}
