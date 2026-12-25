//! Scala `02-o-memory` `IdentityMemory.scala`: in-memory repositories, deterministic demo tokens, the demo OTP inbox
//! and the in-memory `IdentityService`.

use std::collections::HashMap;
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Arc, Mutex};

use async_trait::async_trait;
use chrono::Duration;

use mp_shared::time::Instant;
use mp_shared::{EmailAddress, EventBus, GuestId, Language};

use crate::core::{
    CredentialRepository, CustomerAccountLookupPort, IdentityConfig, IdentityServiceLive,
    OtpChallenge, OtpDeliveryPort, OtpRepository, PasswordCredential, SessionRepository,
    StoredSession, TokenGenerator,
};
use crate::model::{IdentityService, OtpChallengeId, OtpCode, Principal, SessionToken};

// ── Repositories ─────────────────────────────────────────────────────────────

#[derive(Default)]
pub(crate) struct InMemoryCredentialRepository {
    by_email: Mutex<HashMap<EmailAddress, PasswordCredential>>,
}

#[async_trait]
impl CredentialRepository for InMemoryCredentialRepository {
    async fn find_by_email(&self, email: &EmailAddress) -> Option<PasswordCredential> {
        self.by_email.lock().expect("lock").get(email).cloned()
    }

    async fn list_all(&self) -> Vec<PasswordCredential> {
        let mut all: Vec<PasswordCredential> = self
            .by_email
            .lock()
            .expect("lock")
            .values()
            .cloned()
            .collect();
        all.sort_by(|a, b| a.email.value().cmp(b.email.value()));
        all
    }

    async fn save(&self, credential: PasswordCredential) {
        self.by_email
            .lock()
            .expect("lock")
            .insert(credential.email.clone(), credential);
    }
}

#[derive(Default)]
pub(crate) struct InMemoryOtpRepository {
    by_id: Mutex<HashMap<OtpChallengeId, OtpChallenge>>,
}

#[async_trait]
impl OtpRepository for InMemoryOtpRepository {
    async fn find_by_id(&self, id: &OtpChallengeId) -> Option<OtpChallenge> {
        self.by_id.lock().expect("lock").get(id).cloned()
    }

    async fn save(&self, challenge: OtpChallenge) {
        self.by_id
            .lock()
            .expect("lock")
            .insert(challenge.id.clone(), challenge);
    }
}

#[derive(Default)]
pub(crate) struct InMemorySessionRepository {
    by_token: Mutex<HashMap<SessionToken, StoredSession>>,
}

#[async_trait]
impl SessionRepository for InMemorySessionRepository {
    async fn find_by_token(&self, token: &SessionToken) -> Option<StoredSession> {
        self.by_token.lock().expect("lock").get(token).cloned()
    }

    async fn save(&self, session: StoredSession) {
        self.by_token
            .lock()
            .expect("lock")
            .insert(session.token.clone(), session);
    }

    async fn revoke(&self, token: &SessionToken) {
        if let Some(s) = self.by_token.lock().expect("lock").get_mut(token) {
            s.revoked = true;
        }
    }

    async fn delete_ended(&self, now: Instant) -> i32 {
        let mut all = self.by_token.lock().expect("lock");
        let before = all.len();
        all.retain(|_, s| !(s.revoked || s.expires_at < now));
        (before - all.len()) as i32
    }
}

/// The three in-memory repositories (Scala `IdentityMemory.Repositories`).
#[derive(Clone)]
pub(crate) struct Repositories {
    pub credentials: Arc<InMemoryCredentialRepository>,
    pub otps: Arc<InMemoryOtpRepository>,
    pub sessions: Arc<InMemorySessionRepository>,
}

pub(crate) fn repositories() -> Repositories {
    Repositories {
        credentials: Arc::default(),
        otps: Arc::default(),
        sessions: Arc::default(),
    }
}

// ── Deterministic tokens ─────────────────────────────────────────────────────

/// Deterministic, sequential tokens & OTP codes (`sess-token-1001`, `guest-1002`, `otp-ch-1003`, …; one counter
/// shared by every kind): predictable demo sessions, NEVER for a real deployment.
pub struct SequentialTokenGenerator {
    seq: AtomicI64,
}

impl SequentialTokenGenerator {
    /// The first value drawn is `start + 1` (the in-memory service starts at 1000).
    pub fn new(start: i64) -> SequentialTokenGenerator {
        SequentialTokenGenerator {
            seq: AtomicI64::new(start),
        }
    }

    fn next(&self) -> i64 {
        self.seq.fetch_add(1, Ordering::SeqCst) + 1
    }
}

impl TokenGenerator for SequentialTokenGenerator {
    fn generate_session_token(&self) -> SessionToken {
        SessionToken::unchecked(format!("sess-token-{}", self.next()))
    }

    fn generate_guest_id(&self) -> GuestId {
        GuestId::unchecked(format!("guest-{}", self.next()))
    }

    fn generate_otp_challenge_id(&self) -> OtpChallengeId {
        OtpChallengeId::unchecked(format!("otp-ch-{}", self.next()))
    }

    fn generate_otp_code(&self) -> OtpCode {
        let n = self.next();
        OtpCode::unchecked(format!("{:06}", (123456 + n) % 900000 + 100000))
    }

    fn generate_salt(&self) -> String {
        format!("sample-salt-{}", self.next())
    }
}

// ── Demo OTP inbox ───────────────────────────────────────────────────────────

/// Remembers every sign-in code sent, so demo UIs & tests can read the 6-digit code of a challenge. Clones share
/// the same inbox.
#[derive(Clone, Default)]
pub struct InMemoryOtpInbox {
    codes: Arc<Mutex<HashMap<OtpChallengeId, OtpCode>>>,
}

impl InMemoryOtpInbox {
    /// Scala `IdentityMemory.otpInbox`.
    pub fn new() -> InMemoryOtpInbox {
        InMemoryOtpInbox::default()
    }

    /// The code sent for `challenge_id`, if any.
    pub async fn code_for(&self, challenge_id: &OtpChallengeId) -> Option<OtpCode> {
        self.codes.lock().expect("lock").get(challenge_id).cloned()
    }

    /// OTP delivery recording each code in this inbox before forwarding it to `delegate` (e.g. the e-mail sender).
    pub fn recording(&self, delegate: Arc<dyn OtpDeliveryPort>) -> Arc<dyn OtpDeliveryPort> {
        Arc::new(RecordingOtpDelivery {
            inbox: self.clone(),
            delegate,
        })
    }
}

struct RecordingOtpDelivery {
    inbox: InMemoryOtpInbox,
    delegate: Arc<dyn OtpDeliveryPort>,
}

#[async_trait]
impl OtpDeliveryPort for RecordingOtpDelivery {
    async fn send_otp(
        &self,
        challenge_id: &OtpChallengeId,
        principal: &Principal,
        code: &OtpCode,
        language: Language,
        ttl: Duration,
    ) {
        self.inbox
            .codes
            .lock()
            .expect("lock")
            .insert(challenge_id.clone(), code.clone());
        self.delegate
            .send_otp(challenge_id, principal, code, language, ttl)
            .await;
    }
}

// ── Service constructors ─────────────────────────────────────────────────────

/// In-memory `IdentityService` with sequential demo tokens (counter starting at 1000); customer accounts are
/// resolved through `lookup` and sign-in codes leave through `otp_delivery` (both cross-context ACLs supplied by
/// the composition root). Scala `IdentityMemory.service(lookup, otpDelivery, eventBus)`.
pub fn service(
    lookup: Arc<dyn CustomerAccountLookupPort>,
    otp_delivery: Arc<dyn OtpDeliveryPort>,
    event_bus: EventBus,
) -> Arc<dyn IdentityService> {
    service_with_config(lookup, otp_delivery, event_bus, IdentityConfig::default())
}

/// [`service`] with explicit lifetimes / limits.
pub fn service_with_config(
    lookup: Arc<dyn CustomerAccountLookupPort>,
    otp_delivery: Arc<dyn OtpDeliveryPort>,
    event_bus: EventBus,
    config: IdentityConfig,
) -> Arc<dyn IdentityService> {
    let repos = repositories();
    Arc::new(IdentityServiceLive {
        credentials: repos.credentials,
        otps: repos.otps,
        sessions: repos.sessions,
        customer_lookup: lookup,
        otp_delivery,
        tokens: Arc::new(SequentialTokenGenerator::new(1000)),
        event_bus,
        config,
    })
}
