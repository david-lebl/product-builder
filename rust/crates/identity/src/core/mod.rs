//! Scala `core/IdentityCore.scala`: internal aggregates, configuration, outbound ports, repositories and the
//! `IdentityService` implementation.

pub(crate) mod hasher;
mod service;

#[cfg(test)]
mod tests;

use async_trait::async_trait;
use chrono::Duration;

use mp_shared::time::Instant;
use mp_shared::{EmailAddress, GuestId, Language};

use crate::model::{
    AuthSession, LoginIdentifier, OtpChallengeId, OtpChallengeView, OtpCode, Principal,
    SessionSubject, SessionToken,
};

pub(crate) use service::IdentityServiceLive;

// ── Internal aggregates (Scala `private[identity]`) ──────────────────────────

#[derive(Debug, Clone, PartialEq, Eq)]
pub(crate) struct PasswordCredential {
    pub email: EmailAddress,
    pub password_hash: String,
    pub salt: String,
    pub principal: Principal,
    pub is_active: bool,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub(crate) struct OtpChallenge {
    pub id: OtpChallengeId,
    pub principal: Principal,
    pub code_hash: String,
    pub salt: String,
    pub masked_destination: String,
    pub issued_at: Instant,
    pub expires_at: Instant,
    pub attempts: i32,
    pub max_attempts: i32,
    pub consumed: bool,
}

impl OtpChallenge {
    pub fn to_view(&self) -> OtpChallengeView {
        OtpChallengeView {
            challenge_id: self.id.clone(),
            principal: self.principal.clone(),
            masked_destination: self.masked_destination.clone(),
            expires_at: self.expires_at,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub(crate) struct StoredSession {
    pub token: SessionToken,
    pub subject: SessionSubject,
    pub issued_at: Instant,
    pub expires_at: Instant,
    pub revoked: bool,
}

impl StoredSession {
    pub fn to_public(&self) -> AuthSession {
        AuthSession {
            token: self.token.clone(),
            subject: self.subject.clone(),
            issued_at: self.issued_at,
            expires_at: self.expires_at,
        }
    }
}

// ── Public configuration & ACL projection ────────────────────────────────────

/// ACL projection returned by [`CustomerAccountLookupPort`] (decouples `identity` from `customers`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ResolvedAccount {
    pub principal: Principal,
    pub is_active: bool,
    /// Shown as `AccountNotActive(reason)`; `None` → `"Account not active"`.
    pub inactive_reason: Option<String>,
}

impl ResolvedAccount {
    pub fn active(principal: Principal) -> ResolvedAccount {
        ResolvedAccount {
            principal,
            is_active: true,
            inactive_reason: None,
        }
    }
}

/// Lifetimes and limits (Scala `IdentityConfig`; `Default` = the Scala defaults).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct IdentityConfig {
    pub otp_ttl: Duration,
    pub otp_max_attempts: i32,
    pub session_ttl: Duration,
    /// Guests keep their cart and drafts between visits, so their sessions live longer than signed-in ones.
    pub guest_session_ttl: Duration,
}

impl Default for IdentityConfig {
    fn default() -> IdentityConfig {
        IdentityConfig {
            otp_ttl: Duration::minutes(5),
            otp_max_attempts: 5,
            session_ttl: Duration::hours(24),
            guest_session_ttl: Duration::days(30),
        }
    }
}

// ── Outbound ports implemented by the composition root ───────────────────────

/// Delivers a one-time sign-in code (e.g. by e-mail). Infallible from the service's point of view: an adapter
/// logs its own failures (Scala `OtpDeliveryPort`, `UIO[Unit]`).
#[async_trait]
pub trait OtpDeliveryPort: Send + Sync {
    async fn send_otp(
        &self,
        challenge_id: &OtpChallengeId,
        principal: &Principal,
        code: &OtpCode,
        language: Language,
        ttl: Duration,
    );
}

/// Resolves customer accounts by e-mail / IČO / DIČ without depending on `customers` (Scala
/// `CustomerAccountLookupPort`). `None` = no such account.
#[async_trait]
pub trait CustomerAccountLookupPort: Send + Sync {
    async fn resolve_customer(&self, identifier: &LoginIdentifier) -> Option<ResolvedAccount>;
}

/// Source of session tokens, guest ids, OTP challenge ids/codes and salts. Randomness is injected (the Scala core
/// is cross-platform): [`crate::secure_random::SecureTokenGenerator`] for real deployments,
/// [`crate::memory::SequentialTokenGenerator`] for demos and tests.
pub trait TokenGenerator: Send + Sync {
    fn generate_session_token(&self) -> SessionToken;
    fn generate_guest_id(&self) -> GuestId;
    fn generate_otp_challenge_id(&self) -> OtpChallengeId;
    fn generate_otp_code(&self) -> OtpCode;
    fn generate_salt(&self) -> String;
}

// ── Repositories (Scala `private[identity]`) ─────────────────────────────────

#[async_trait]
pub(crate) trait CredentialRepository: Send + Sync {
    async fn find_by_email(&self, email: &EmailAddress) -> Option<PasswordCredential>;
    async fn list_all(&self) -> Vec<PasswordCredential>;
    async fn save(&self, credential: PasswordCredential);
}

#[async_trait]
pub(crate) trait OtpRepository: Send + Sync {
    async fn find_by_id(&self, id: &OtpChallengeId) -> Option<OtpChallenge>;
    async fn save(&self, challenge: OtpChallenge);
}

#[async_trait]
pub(crate) trait SessionRepository: Send + Sync {
    async fn find_by_token(&self, token: &SessionToken) -> Option<StoredSession>;
    async fn save(&self, session: StoredSession);
    async fn revoke(&self, token: &SessionToken);
    /// Deletes sessions that are revoked or expired before `now`; returns how many.
    async fn delete_ended(&self, now: Instant) -> i32;
}
