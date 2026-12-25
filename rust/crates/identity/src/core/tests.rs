//! Port of `modules/identity/01-c-core/src/test/.../IdentityDomainSpec.scala`.

use std::collections::HashMap;
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Arc, Mutex};

use async_trait::async_trait;
use chrono::{DateTime, Duration, Utc};
use pretty_assertions::assert_eq;

use mp_shared::{
    CustomerId, EmailAddress, EmployeeId, EventBus, GuestId, Language, ManualClock, NonEmptyString,
};

use super::*;
use crate::memory;
use crate::model::*;

fn customer_principal() -> Principal {
    Principal::customer(
        CustomerId::unchecked("cust-1"),
        NonEmptyString::unchecked("Jan Novák"),
        EmailAddress::unchecked("jan@printshoppro.cz"),
    )
}

fn employee_principal() -> Principal {
    Principal::employee(
        EmployeeId::unchecked("emp-1"),
        NonEmptyString::unchecked("Admin Operator"),
        EmailAddress::unchecked("admin@printshop.cz"),
        [EmployeeRole::Admin, EmployeeRole::Operator],
    )
}

fn suspended_principal() -> Principal {
    Principal::customer(
        CustomerId::unchecked("cust-susp"),
        NonEmptyString::unchecked("Karel Malý"),
        EmailAddress::unchecked("karel@suspendedco.cz"),
    )
}

#[derive(Default)]
struct RecordingOtpDelivery {
    codes: Mutex<HashMap<OtpChallengeId, OtpCode>>,
}

impl RecordingOtpDelivery {
    fn code_for(&self, id: &OtpChallengeId) -> Option<OtpCode> {
        self.codes.lock().unwrap().get(id).cloned()
    }
}

#[async_trait]
impl OtpDeliveryPort for RecordingOtpDelivery {
    async fn send_otp(
        &self,
        challenge_id: &OtpChallengeId,
        _principal: &Principal,
        code: &OtpCode,
        _language: Language,
        _ttl: Duration,
    ) {
        self.codes
            .lock()
            .unwrap()
            .insert(challenge_id.clone(), code.clone());
    }
}

struct Lookup;

#[async_trait]
impl CustomerAccountLookupPort for Lookup {
    async fn resolve_customer(&self, identifier: &LoginIdentifier) -> Option<ResolvedAccount> {
        match identifier {
            LoginIdentifier::Email { email } if email == customer_principal().email() => {
                Some(ResolvedAccount::active(customer_principal()))
            }
            LoginIdentifier::CompanyRegNo {
                registration_number,
            } if registration_number.value() == "12345601" => {
                Some(ResolvedAccount::active(customer_principal()))
            }
            LoginIdentifier::VatId { vat_id } if vat_id.value() == "CZ12345601" => {
                Some(ResolvedAccount::active(customer_principal()))
            }
            LoginIdentifier::Email { email } if email == suspended_principal().email() => {
                Some(ResolvedAccount {
                    principal: suspended_principal(),
                    is_active: false,
                    inactive_reason: Some("Account is Suspended".to_string()),
                })
            }
            _ => None,
        }
    }
}

#[derive(Default)]
struct TestTokens {
    counter: AtomicI64,
}

impl TestTokens {
    fn next(&self) -> i64 {
        self.counter.fetch_add(1, Ordering::SeqCst) + 1
    }
}

impl TokenGenerator for TestTokens {
    fn generate_session_token(&self) -> SessionToken {
        SessionToken::unchecked(format!("tok-{}", self.next()))
    }
    fn generate_guest_id(&self) -> GuestId {
        GuestId::unchecked(format!("guest-{}", self.next()))
    }
    fn generate_otp_challenge_id(&self) -> OtpChallengeId {
        OtpChallengeId::unchecked(format!("otp-{}", self.next()))
    }
    fn generate_otp_code(&self) -> OtpCode {
        OtpCode::unchecked(format!("{:06}", (100000 + self.next()) % 1000000))
    }
    fn generate_salt(&self) -> String {
        format!("salt-{}", self.next())
    }
}

struct Fixture {
    svc: Arc<dyn IdentityService>,
    bus: EventBus,
    delivery: Arc<RecordingOtpDelivery>,
}

fn t0() -> DateTime<Utc> {
    "2026-04-01T10:00:00Z".parse().unwrap()
}

fn fixture() -> Fixture {
    let bus = EventBus::new();
    let delivery = Arc::new(RecordingOtpDelivery::default());
    let repos = memory::repositories();
    let svc = Arc::new(IdentityServiceLive {
        credentials: repos.credentials,
        otps: repos.otps,
        sessions: repos.sessions,
        customer_lookup: Arc::new(Lookup),
        otp_delivery: delivery.clone(),
        tokens: Arc::new(TestTokens::default()),
        event_bus: bus.clone(),
        config: IdentityConfig {
            otp_ttl: Duration::minutes(5),
            otp_max_attempts: 3,
            session_ttl: Duration::hours(1),
            guest_session_ttl: Duration::days(30),
        },
    });
    Fixture { svc, bus, delivery }
}

fn pw(raw: &str) -> NonEmptyString {
    NonEmptyString::unchecked(raw)
}

#[tokio::test]
async fn password_login_for_customers_and_employees_validates_and_revokes_sessions() {
    ManualClock::run(t0(), |_clock| async move {
        let fx = fixture();
        let svc = &fx.svc;
        let queue = fx.bus.subscribe();
        let customer = customer_principal();
        let employee = employee_principal();
        svc.register_password_credential(RegisterPasswordCmd {
            principal: customer.clone(),
            email: customer.email().clone(),
            raw_password: pw("secret123"),
        })
        .await
        .unwrap();
        svc.register_password_credential(RegisterPasswordCmd {
            principal: employee.clone(),
            email: employee.email().clone(),
            raw_password: pw("empPass!"),
        })
        .await
        .unwrap();
        let bad_login = svc
            .login_with_password(customer.email(), &pw("wrong"))
            .await;
        let cust_sess = svc
            .login_with_password(customer.email(), &pw("secret123"))
            .await
            .unwrap();
        let emp_sess = svc
            .login_with_password(employee.email(), &pw("empPass!"))
            .await
            .unwrap();
        let validated = svc.validate_session(&cust_sess.token).await.unwrap();
        svc.logout(&cust_sess.token).await;
        let revoked = svc.validate_session(&cust_sess.token).await;
        let events = queue.drain();

        assert_eq!(bad_login, Err(IdentityError::InvalidCredentials {}));
        assert_eq!(
            cust_sess.subject,
            SessionSubject::Authenticated {
                principal: customer.clone(),
                method: AuthMethod::Password
            }
        );
        assert_eq!(emp_sess.principal(), Some(&employee));
        assert_eq!(
            emp_sess.employee().map(|e| e.employee_id.clone()),
            Some(EmployeeId::unchecked("emp-1"))
        );
        assert_eq!(validated.token, cust_sess.token);
        assert_eq!(revoked, Err(IdentityError::SessionNotFound {}));
        assert_eq!(events.len(), 3);
        assert!(events[0].is::<UserLoggedIn>());
        assert!(events[1].is::<UserLoggedIn>());
        assert!(events[2].is::<UserLoggedOut>());
    })
    .await
}

#[tokio::test]
async fn otp_login_by_ico_dic_rejects_inactive_accounts_and_enforces_single_use_and_attempt_limits()
{
    ManualClock::run(t0(), |clock| async move {
        let fx = fixture();
        let svc = &fx.svc;
        let suspended = svc
            .request_customer_otp(
                LoginIdentifier::Email {
                    email: suspended_principal().email().clone(),
                },
                Language::En,
            )
            .await;
        let ch_ico = svc
            .request_customer_otp(
                LoginIdentifier::CompanyRegNo {
                    registration_number: NonEmptyString::unchecked("12345601"),
                },
                Language::En,
            )
            .await
            .unwrap();
        let code = fx.delivery.code_for(&ch_ico.challenge_id).unwrap();
        let wrong = svc
            .verify_otp(&ch_ico.challenge_id, &OtpCode::unchecked("000000"))
            .await;
        let session = svc.verify_otp(&ch_ico.challenge_id, &code).await.unwrap();
        let replay = svc.verify_otp(&ch_ico.challenge_id, &code).await;
        // Second challenge via VAT ID (DIČ) to test expiry
        let ch_vat = svc
            .request_customer_otp(
                LoginIdentifier::VatId {
                    vat_id: NonEmptyString::unchecked("CZ12345601"),
                },
                Language::En,
            )
            .await
            .unwrap();
        let vat_code = fx.delivery.code_for(&ch_vat.challenge_id).unwrap();
        clock.advance(Duration::minutes(6));
        let expired = svc.verify_otp(&ch_vat.challenge_id, &vat_code).await;

        assert_eq!(
            suspended,
            Err(IdentityError::AccountNotActive {
                reason: "Account is Suspended".to_string()
            })
        );
        assert_eq!(ch_ico.masked_destination, "ja***@printshoppro.cz");
        assert_eq!(ch_ico.expires_at, t0() + Duration::minutes(5));
        assert_eq!(
            wrong,
            Err(IdentityError::OtpInvalid {
                remaining_attempts: 2
            })
        );
        assert_eq!(
            session.subject,
            SessionSubject::Authenticated {
                principal: customer_principal(),
                method: AuthMethod::Otp
            }
        );
        assert_eq!(
            replay,
            Err(IdentityError::OtpAlreadyUsed {
                challenge_id: ch_ico.challenge_id.clone()
            })
        );
        assert_eq!(
            expired,
            Err(IdentityError::OtpExpired {
                challenge_id: ch_vat.challenge_id.clone()
            })
        );
    })
    .await
}

#[tokio::test]
async fn otp_attempt_limit_and_unknown_accounts() {
    ManualClock::run(t0(), |_clock| async move {
        let fx = fixture();
        let svc = &fx.svc;
        let unknown = LoginIdentifier::Email {
            email: EmailAddress::unchecked("nobody@example.cz"),
        };
        assert_eq!(
            svc.request_customer_otp(unknown.clone(), Language::Cs)
                .await,
            Err(IdentityError::AccountNotFound {
                identifier: unknown
            })
        );
        let ch = svc
            .request_customer_otp(
                LoginIdentifier::Email {
                    email: customer_principal().email().clone(),
                },
                Language::En,
            )
            .await
            .unwrap();
        let wrong = OtpCode::unchecked("000000");
        let id = &ch.challenge_id;
        let too_many = IdentityError::OtpTooManyAttempts {
            challenge_id: id.clone(),
        };
        assert_eq!(
            svc.verify_otp(id, &wrong).await,
            Err(IdentityError::OtpInvalid {
                remaining_attempts: 2
            })
        );
        assert_eq!(
            svc.verify_otp(id, &wrong).await,
            Err(IdentityError::OtpInvalid {
                remaining_attempts: 1
            })
        );
        assert_eq!(svc.verify_otp(id, &wrong).await, Err(too_many.clone()));
        // Even the right code is refused once the attempts are used up.
        let code = fx.delivery.code_for(id).unwrap();
        assert_eq!(svc.verify_otp(id, &code).await, Err(too_many));
        let missing = OtpChallengeId::unchecked("otp-missing");
        assert_eq!(
            svc.verify_otp(&missing, &code).await,
            Err(IdentityError::OtpChallengeNotFound {
                challenge_id: missing.clone()
            })
        );
    })
    .await
}

#[tokio::test]
async fn session_expires_after_configured_ttl() {
    ManualClock::run(t0(), |clock| async move {
        let fx = fixture();
        let customer = customer_principal();
        fx.svc
            .register_password_credential(RegisterPasswordCmd {
                principal: customer.clone(),
                email: customer.email().clone(),
                raw_password: pw("pass123"),
            })
            .await
            .unwrap();
        let sess = fx
            .svc
            .login_with_password(customer.email(), &pw("pass123"))
            .await
            .unwrap();
        clock.advance(Duration::hours(2));
        let res = fx.svc.validate_session(&sess.token).await;
        assert_eq!(res, Err(IdentityError::SessionExpired {}));
    })
    .await
}

#[tokio::test]
async fn guest_sessions_get_fresh_ids_outlive_signed_in_sessions_and_log_no_events() {
    ManualClock::run(t0(), |clock| async move {
        let fx = fixture();
        let svc = &fx.svc;
        let queue = fx.bus.subscribe();
        let a = svc.start_guest_session().await;
        let b = svc.start_guest_session().await;
        clock.advance(Duration::days(29));
        let still_ok = svc.validate_session(&a.token).await.unwrap();
        clock.advance(Duration::days(2));
        let expired = svc.validate_session(&a.token).await;
        svc.logout(&b.token).await;
        let logged_out = svc.validate_session(&b.token).await;
        let events = queue.drain();

        assert!(matches!(a.subject, SessionSubject::Guest { .. }));
        assert!(a.subject != b.subject && a.token != b.token);
        assert!(a.principal().is_none() && a.customer_id().is_none() && a.employee().is_none());
        assert_eq!(a.expires_at, t0() + Duration::seconds(30 * 24 * 3600));
        assert_eq!(still_ok.subject, a.subject);
        assert_eq!(expired, Err(IdentityError::SessionExpired {}));
        assert_eq!(logged_out, Err(IdentityError::SessionNotFound {}));
        assert!(events.is_empty());
        assert_eq!(svc.purge_ended_sessions().await, 2);
    })
    .await
}

#[tokio::test]
async fn staff_directory_create_list_update_roles_deactivate_and_reset_password() {
    ManualClock::run(t0(), |_clock| async move {
        let fx = fixture();
        let svc = &fx.svc;
        let customer = customer_principal();
        svc.register_password_credential(RegisterPasswordCmd {
            principal: customer.clone(),
            email: customer.email().clone(),
            raw_password: pw("secret123"),
        })
        .await
        .unwrap();
        let cmd = |id: &str, email: &str| CreateStaffCmd {
            employee_id: EmployeeId::unchecked(id),
            display_name: NonEmptyString::unchecked("Jana Novotná"),
            email: EmailAddress::unchecked(email),
            roles: [EmployeeRole::Operator].into_iter().collect(),
            initial_password: pw("newpass123"),
        };
        let created = svc
            .create_staff_member(cmd("emp-10", "jana@printshop.cz"))
            .await
            .unwrap();
        svc.create_staff_member(cmd("emp-02", "b@printshop.cz"))
            .await
            .unwrap();
        assert_eq!(
            svc.create_staff_member(cmd("emp-11", "jana@printshop.cz"))
                .await,
            Err(IdentityError::CredentialAlreadyExists {
                email: EmailAddress::unchecked("jana@printshop.cz")
            })
        );
        assert!(created.is_active);
        let listed = svc.list_staff_members().await;
        assert_eq!(
            listed
                .iter()
                .map(|s| s.employee_id.value())
                .collect::<Vec<_>>(),
            vec!["emp-02", "emp-10"]
        );

        let emp10 = EmployeeId::unchecked("emp-10");
        let updated = svc
            .update_staff_roles(
                &emp10,
                [EmployeeRole::Operator, EmployeeRole::Prepress]
                    .into_iter()
                    .collect(),
            )
            .await
            .unwrap();
        assert_eq!(
            serde_json::to_value(&updated.roles).unwrap(),
            serde_json::json!(["Operator", "Prepress"])
        );
        let deactivated = svc.set_staff_active(&emp10, false).await.unwrap();
        assert!(!deactivated.is_active);
        assert_eq!(deactivated.roles, updated.roles);
        let email = EmailAddress::unchecked("jana@printshop.cz");
        assert_eq!(
            svc.login_with_password(&email, &pw("newpass123")).await,
            Err(IdentityError::AccountNotActive {
                reason: "Account is disabled".to_string()
            })
        );
        svc.set_staff_active(&emp10, true).await.unwrap();
        svc.reset_password(&email, &pw("changed!")).await.unwrap();
        assert_eq!(
            svc.login_with_password(&email, &pw("newpass123")).await,
            Err(IdentityError::InvalidCredentials {})
        );
        let sess = svc
            .login_with_password(&email, &pw("changed!"))
            .await
            .unwrap();
        assert_eq!(
            sess.employee().map(|e| e.roles.clone()),
            Some(updated.roles.clone())
        );

        let missing = EmployeeId::unchecked("emp-missing");
        let not_found = Err(IdentityError::StaffNotFound {
            employee_id: missing.clone(),
        });
        assert_eq!(
            svc.update_staff_roles(&missing, Default::default()).await,
            not_found
        );
        assert_eq!(svc.set_staff_active(&missing, true).await, not_found);
        let nobody = EmailAddress::unchecked("nobody@example.cz");
        assert_eq!(
            svc.reset_password(&nobody, &pw("x")).await,
            Err(IdentityError::AccountNotFound {
                identifier: LoginIdentifier::Email { email: nobody }
            })
        );
    })
    .await
}

#[tokio::test]
async fn in_memory_service_uses_sequential_demo_tokens_and_the_otp_inbox_records_codes() {
    ManualClock::run(t0(), |_clock| async move {
        let inbox = memory::InMemoryOtpInbox::new();
        let delivery = Arc::new(RecordingOtpDelivery::default());
        let svc = memory::service(
            Arc::new(Lookup),
            inbox.recording(delivery.clone()),
            EventBus::new(),
        );
        let guest = svc.start_guest_session().await;
        assert_eq!(guest.token.value(), "sess-token-1002");
        assert_eq!(
            guest.subject,
            SessionSubject::Guest {
                guest_id: GuestId::unchecked("guest-1001")
            }
        );
        assert_eq!(guest.expires_at, t0() + Duration::days(30));
        let ch = svc
            .request_customer_otp(
                LoginIdentifier::Email {
                    email: customer_principal().email().clone(),
                },
                Language::En,
            )
            .await
            .unwrap();
        assert_eq!(ch.challenge_id.value(), "otp-ch-1003");
        let code = inbox.code_for(&ch.challenge_id).await.unwrap();
        assert_eq!(code.value(), "224460"); // (123456 + 1004) % 900000 + 100000
        assert_eq!(delivery.code_for(&ch.challenge_id), Some(code.clone()));
        let sess = svc.verify_otp(&ch.challenge_id, &code).await.unwrap();
        assert_eq!(sess.token.value(), "sess-token-1006");
        assert_eq!(sess.expires_at, t0() + Duration::hours(24));
        assert_eq!(
            inbox.code_for(&OtpChallengeId::unchecked("nope")).await,
            None
        );
    })
    .await
}
