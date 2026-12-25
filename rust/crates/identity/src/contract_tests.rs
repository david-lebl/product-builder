//! Port of `modules/identity/02-o-db/src/test/.../IdentityRepositoryContractSpec.scala`: the SAME behavioural
//! contract runs against the in-memory and the PostgreSQL adapters.

use std::sync::Arc;

use chrono::{DateTime, Duration, Utc};
use pretty_assertions::assert_eq;

use mp_shared::{CustomerId, EmailAddress, EmployeeId, GuestId, NonEmptyString};

use crate::core::{
    CredentialRepository, OtpChallenge, OtpRepository, PasswordCredential, SessionRepository,
    StoredSession,
};
use crate::model::*;
use crate::{db, memory};

struct Repos {
    credentials: Arc<dyn CredentialRepository>,
    otps: Arc<dyn OtpRepository>,
    sessions: Arc<dyn SessionRepository>,
}

fn in_memory() -> Repos {
    let r = memory::repositories();
    Repos {
        credentials: r.credentials,
        otps: r.otps,
        sessions: r.sessions,
    }
}

async fn postgres() -> Repos {
    let database = mp_platform_db::testing::fresh_database([db::migrations()]).await;
    let r = db::repositories(database);
    Repos {
        credentials: r.credentials,
        otps: r.otps,
        sessions: r.sessions,
    }
}

fn now() -> DateTime<Utc> {
    "2026-01-10T10:00:00Z".parse().unwrap()
}

fn employee() -> Principal {
    Principal::employee(
        EmployeeId::unchecked("emp-9"),
        NonEmptyString::unchecked("Contract Tester"),
        EmailAddress::unchecked("tester@printshop.cz"),
        [EmployeeRole::Admin, EmployeeRole::Prepress],
    )
}

fn customer() -> Principal {
    Principal::customer(
        CustomerId::unchecked("cust-1"),
        NonEmptyString::unchecked("Jan"),
        EmailAddress::unchecked("jan@example.cz"),
    )
}

async fn credentials_save_find_update_list(repos: Repos) {
    let repo = repos.credentials;
    let cred = PasswordCredential {
        email: employee().email().clone(),
        password_hash: "hash".into(),
        salt: "salt".into(),
        principal: employee(),
        is_active: true,
    };
    repo.save(cred.clone()).await;
    repo.save(PasswordCredential {
        email: customer().email().clone(),
        password_hash: "h2".into(),
        salt: "s2".into(),
        principal: customer(),
        is_active: true,
    })
    .await;
    let found = repo.find_by_email(&cred.email).await;
    repo.save(PasswordCredential {
        is_active: false,
        password_hash: "hash-2".into(),
        ..cred.clone()
    })
    .await;
    let updated = repo.find_by_email(&cred.email).await;
    let all = repo.list_all().await;
    let none = repo
        .find_by_email(&EmailAddress::unchecked("nobody@example.cz"))
        .await;

    assert_eq!(found, Some(cred));
    assert!(updated.is_some_and(|c| !c.is_active && c.password_hash == "hash-2"));
    assert_eq!(
        all.iter().map(|c| c.email.value()).collect::<Vec<_>>(),
        vec!["jan@example.cz", "tester@printshop.cz"]
    );
    assert_eq!(none, None);
}

async fn otp_challenges_save_find_update_attempts(repos: Repos) {
    let repo = repos.otps;
    let ch = OtpChallenge {
        id: OtpChallengeId::unchecked("otp-1"),
        principal: customer(),
        code_hash: "codehash".into(),
        salt: "salt".into(),
        masked_destination: "ja***@example.cz".into(),
        issued_at: now(),
        expires_at: now() + Duration::seconds(300),
        attempts: 0,
        max_attempts: 5,
        consumed: false,
    };
    repo.save(ch.clone()).await;
    repo.save(OtpChallenge {
        attempts: 2,
        ..ch.clone()
    })
    .await;
    let back = repo.find_by_id(&ch.id).await;
    assert_eq!(back, Some(OtpChallenge { attempts: 2, ..ch }));
}

async fn sessions_save_find_revoke(repos: Repos) {
    let repo = repos.sessions;
    let sess = StoredSession {
        token: SessionToken::unchecked("tok-1"),
        subject: SessionSubject::Authenticated {
            principal: employee(),
            method: AuthMethod::Password,
        },
        issued_at: now(),
        expires_at: now() + Duration::seconds(3600),
        revoked: false,
    };
    let guest = StoredSession {
        token: SessionToken::unchecked("tok-2"),
        subject: SessionSubject::Guest {
            guest_id: GuestId::unchecked("guest-1"),
        },
        issued_at: now(),
        expires_at: now() + Duration::seconds(3600),
        revoked: false,
    };
    repo.save(sess.clone()).await;
    repo.save(guest.clone()).await;
    let a = repo.find_by_token(&sess.token).await;
    let g = repo.find_by_token(&guest.token).await;
    repo.revoke(&sess.token).await;
    let b = repo.find_by_token(&sess.token).await;
    repo.revoke(&SessionToken::unchecked("missing")).await;

    assert_eq!(a, Some(sess));
    assert_eq!(g, Some(guest));
    assert!(b.is_some_and(|s| s.revoked));
}

async fn sessions_delete_ended_removes_revoked_and_expired_only(repos: Repos) {
    let repo = repos.sessions;
    let guest = |tok: &str, expires: DateTime<Utc>| StoredSession {
        token: SessionToken::unchecked(tok),
        subject: SessionSubject::Guest {
            guest_id: GuestId::unchecked(tok),
        },
        issued_at: now() - Duration::seconds(7200),
        expires_at: expires,
        revoked: false,
    };
    repo.save(guest("live", now() + Duration::seconds(3600)))
        .await;
    repo.save(guest("expired", now() - Duration::seconds(1)))
        .await;
    repo.save(guest("revoked", now() + Duration::seconds(3600)))
        .await;
    repo.revoke(&SessionToken::unchecked("revoked")).await;
    let deleted = repo.delete_ended(now()).await;
    let live = repo.find_by_token(&SessionToken::unchecked("live")).await;
    let expired = repo
        .find_by_token(&SessionToken::unchecked("expired"))
        .await;
    let revoked = repo
        .find_by_token(&SessionToken::unchecked("revoked"))
        .await;

    assert_eq!(deleted, 2);
    assert!(live.is_some() && expired.is_none() && revoked.is_none());
}

macro_rules! contract {
    ($($name:ident),+ $(,)?) => {
        mod in_memory {
            $(#[tokio::test] async fn $name() { super::$name(super::in_memory()).await })+
        }
        mod postgres {
            $(#[tokio::test] async fn $name() { super::$name(super::postgres().await).await })+
        }
    };
}

contract!(
    credentials_save_find_update_list,
    otp_challenges_save_find_update_attempts,
    sessions_save_find_revoke,
    sessions_delete_ended_removes_revoked_and_expired_only,
);

/// The PostgreSQL `IdentityService` end to end (sequential tokens for determinism): login, OTP, staff roles.
#[tokio::test]
async fn postgres_service_end_to_end() {
    use crate::core::{
        CustomerAccountLookupPort, IdentityConfig, OtpDeliveryPort, ResolvedAccount,
    };
    use async_trait::async_trait;

    struct Lookup;
    #[async_trait]
    impl CustomerAccountLookupPort for Lookup {
        async fn resolve_customer(&self, _: &LoginIdentifier) -> Option<ResolvedAccount> {
            Some(ResolvedAccount::active(customer()))
        }
    }
    struct NoDelivery;
    #[async_trait]
    impl OtpDeliveryPort for NoDelivery {
        async fn send_otp(
            &self,
            _: &OtpChallengeId,
            _: &Principal,
            _: &OtpCode,
            _: mp_shared::Language,
            _: Duration,
        ) {
        }
    }

    let database = mp_platform_db::testing::fresh_database([db::migrations()]).await;
    let inbox = memory::InMemoryOtpInbox::new();
    let svc = db::service_with(
        database,
        Arc::new(Lookup),
        inbox.recording(Arc::new(NoDelivery)),
        Arc::new(memory::SequentialTokenGenerator::new(0)),
        mp_shared::EventBus::new(),
        IdentityConfig::default(),
    );
    let emp_email = EmailAddress::unchecked("tester@printshop.cz");
    svc.create_staff_member(CreateStaffCmd {
        employee_id: EmployeeId::unchecked("emp-9"),
        display_name: NonEmptyString::unchecked("Contract Tester"),
        email: emp_email.clone(),
        roles: [EmployeeRole::Prepress, EmployeeRole::Admin]
            .into_iter()
            .collect(),
        initial_password: NonEmptyString::unchecked("pw"),
    })
    .await
    .unwrap();
    let sess = svc
        .login_with_password(&emp_email, &NonEmptyString::unchecked("pw"))
        .await
        .unwrap();
    assert_eq!(
        sess.employee().map(|e| e.employee_id.value()),
        Some("emp-9")
    );
    assert_eq!(svc.validate_session(&sess.token).await, Ok(sess.clone()));
    let staff = svc.list_staff_members().await;
    assert_eq!(staff.len(), 1);
    // Postgres stores role names sorted, so they read back in that order.
    assert_eq!(
        serde_json::to_value(&staff[0].roles).unwrap(),
        serde_json::json!(["Admin", "Prepress"])
    );

    let ch = svc
        .request_customer_otp(
            LoginIdentifier::Email {
                email: customer().email().clone(),
            },
            mp_shared::Language::En,
        )
        .await
        .unwrap();
    let code = inbox.code_for(&ch.challenge_id).await.unwrap();
    let otp_sess = svc.verify_otp(&ch.challenge_id, &code).await.unwrap();
    assert_eq!(otp_sess.customer_id().map(|c| c.value()), Some("cust-1"));
    assert_eq!(
        svc.verify_otp(&ch.challenge_id, &code).await,
        Err(IdentityError::OtpAlreadyUsed {
            challenge_id: ch.challenge_id.clone()
        })
    );
    svc.logout(&otp_sess.token).await;
    assert_eq!(svc.purge_ended_sessions().await, 1);
}
