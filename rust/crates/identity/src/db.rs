//! Scala `02-o-db` `PostgresIdentityRepositories.scala`: the relational `identity` schema and the PostgreSQL
//! `IdentityService` (Scala `IdentityDb` + `IdentityWiring.postgres`).

use std::sync::Arc;

use async_trait::async_trait;

use mp_platform_db::{Database, MigrationSet, columns};
use mp_shared::time::Instant;
use mp_shared::{CustomerId, EmailAddress, EmployeeId, EventBus, GuestId, NonEmptyString};

use crate::core::{
    CredentialRepository, CustomerAccountLookupPort, IdentityConfig, IdentityServiceLive,
    OtpChallenge, OtpDeliveryPort, OtpRepository, PasswordCredential, SessionRepository,
    StoredSession, TokenGenerator,
};
use crate::model::*;
use crate::secure_random::SecureTokenGenerator;

/// `identity` schema migrations (`V1__identity.sql`, verbatim from Scala).
pub fn migrations() -> MigrationSet {
    mp_platform_db::migration_set!("identity", ["V1__identity.sql"])
}

/// `IdentityService` on PostgreSQL with secure random tokens (Scala `IdentityWiring.postgres`): customer accounts
/// are resolved through `lookup`, sign-in codes leave through `otp_delivery`. `db` must have [`migrations`] applied.
pub fn service(
    db: Database,
    lookup: Arc<dyn CustomerAccountLookupPort>,
    otp_delivery: Arc<dyn OtpDeliveryPort>,
    event_bus: EventBus,
) -> Arc<dyn IdentityService> {
    service_with(
        db,
        lookup,
        otp_delivery,
        Arc::new(SecureTokenGenerator::new()),
        event_bus,
        IdentityConfig::default(),
    )
}

/// [`service`] with an explicit token generator (e.g. [`crate::memory::SequentialTokenGenerator`] for
/// deterministic tests) and configuration.
pub fn service_with(
    db: Database,
    lookup: Arc<dyn CustomerAccountLookupPort>,
    otp_delivery: Arc<dyn OtpDeliveryPort>,
    tokens: Arc<dyn TokenGenerator>,
    event_bus: EventBus,
    config: IdentityConfig,
) -> Arc<dyn IdentityService> {
    let repos = repositories(db);
    Arc::new(IdentityServiceLive {
        credentials: repos.credentials,
        otps: repos.otps,
        sessions: repos.sessions,
        customer_lookup: lookup,
        otp_delivery,
        tokens,
        event_bus,
        config,
    })
}

/// PostgreSQL-backed identity repositories (Scala `IdentityRepositories`).
pub(crate) struct IdentityRepositories {
    pub credentials: Arc<dyn CredentialRepository>,
    pub otps: Arc<dyn OtpRepository>,
    pub sessions: Arc<dyn SessionRepository>,
}

pub(crate) fn repositories(db: Database) -> IdentityRepositories {
    IdentityRepositories {
        credentials: Arc::new(PostgresCredentialRepository { db: db.clone() }),
        otps: Arc::new(PostgresOtpRepository { db: db.clone() }),
        sessions: Arc::new(PostgresSessionRepository { db }),
    }
}

// ── Row shapes ───────────────────────────────────────────────────────────────

/// The flattened `principal_*` column group shared by every identity table.
struct PrincipalCols {
    kind: &'static str,
    reference: String,
    name: String,
    email: String,
    /// Role names, sorted (like Scala).
    roles: Vec<String>,
}

impl PrincipalCols {
    fn of(p: &Principal) -> PrincipalCols {
        match p {
            Principal::Customer(c) => PrincipalCols {
                kind: "Customer",
                reference: c.customer_id.value().to_string(),
                name: c.display_name.value().to_string(),
                email: c.email.value().to_string(),
                roles: Vec::new(),
            },
            Principal::Employee(e) => {
                let mut roles: Vec<String> = e.roles.iter().map(|r| r.name().to_string()).collect();
                roles.sort();
                PrincipalCols {
                    kind: "Employee",
                    reference: e.employee_id.value().to_string(),
                    name: e.display_name.value().to_string(),
                    email: e.email.value().to_string(),
                    roles,
                }
            }
        }
    }
}

fn to_principal(
    kind: &str,
    reference: &str,
    name: &str,
    email: &str,
    roles: &[String],
) -> Principal {
    let display_name = columns::decoded("NonEmptyString", name, NonEmptyString::new(name));
    let email = columns::decoded("EmailAddress", email, EmailAddress::new(email));
    match kind {
        "Employee" => Principal::Employee(EmployeePrincipal {
            employee_id: columns::decoded("EmployeeId", reference, EmployeeId::new(reference)),
            display_name,
            email,
            roles: roles
                .iter()
                .map(|r| columns::enum_name("EmployeeRole", r, EmployeeRole::ALL, |e| e.name()))
                .collect(),
        }),
        _ => Principal::Customer(CustomerPrincipal {
            customer_id: columns::decoded("CustomerId", reference, CustomerId::new(reference)),
            display_name,
            email,
        }),
    }
}

#[derive(sqlx::FromRow)]
struct CredentialRow {
    email: String,
    password_hash: String,
    salt: String,
    principal_kind: String,
    principal_ref: String,
    principal_name: String,
    principal_email: String,
    principal_roles: Vec<String>,
    is_active: bool,
}

impl CredentialRow {
    fn into_domain(self) -> PasswordCredential {
        PasswordCredential {
            email: columns::decoded("EmailAddress", &self.email, EmailAddress::new(&self.email)),
            principal: to_principal(
                &self.principal_kind,
                &self.principal_ref,
                &self.principal_name,
                &self.principal_email,
                &self.principal_roles,
            ),
            password_hash: self.password_hash,
            salt: self.salt,
            is_active: self.is_active,
        }
    }
}

#[derive(sqlx::FromRow)]
struct OtpRow {
    id: String,
    principal_kind: String,
    principal_ref: String,
    principal_name: String,
    principal_email: String,
    principal_roles: Vec<String>,
    code_hash: String,
    salt: String,
    masked_destination: String,
    issued_at: Instant,
    expires_at: Instant,
    attempts: i32,
    max_attempts: i32,
    consumed: bool,
}

impl OtpRow {
    fn into_domain(self) -> OtpChallenge {
        OtpChallenge {
            id: columns::decoded("OtpChallengeId", &self.id, OtpChallengeId::new(&self.id)),
            principal: to_principal(
                &self.principal_kind,
                &self.principal_ref,
                &self.principal_name,
                &self.principal_email,
                &self.principal_roles,
            ),
            code_hash: self.code_hash,
            salt: self.salt,
            masked_destination: self.masked_destination,
            issued_at: self.issued_at,
            expires_at: self.expires_at,
            attempts: self.attempts,
            max_attempts: self.max_attempts,
            consumed: self.consumed,
        }
    }
}

/// `subject_kind` / `subject_ref` identify the subject; guests have no principal columns and no method.
#[derive(sqlx::FromRow)]
struct SessionRow {
    token: String,
    subject_kind: String,
    subject_ref: String,
    principal_name: Option<String>,
    principal_email: Option<String>,
    principal_roles: Vec<String>,
    method: Option<String>,
    issued_at: Instant,
    expires_at: Instant,
    revoked: bool,
}

impl SessionRow {
    fn of(s: &StoredSession) -> SessionRow {
        let (subject_kind, subject_ref, principal_name, principal_email, principal_roles, method) =
            match &s.subject {
                SessionSubject::Guest { guest_id } => (
                    "Guest".to_string(),
                    guest_id.value().to_string(),
                    None,
                    None,
                    Vec::new(),
                    None,
                ),
                SessionSubject::Authenticated { principal, method } => {
                    let p = PrincipalCols::of(principal);
                    (
                        p.kind.to_string(),
                        p.reference,
                        Some(p.name),
                        Some(p.email),
                        p.roles,
                        Some(method.name().to_string()),
                    )
                }
            };
        SessionRow {
            token: s.token.value().to_string(),
            subject_kind,
            subject_ref,
            principal_name,
            principal_email,
            principal_roles,
            method,
            issued_at: s.issued_at,
            expires_at: s.expires_at,
            revoked: s.revoked,
        }
    }

    fn into_domain(self) -> StoredSession {
        let subject = match (&self.principal_name, &self.principal_email, &self.method) {
            (Some(name), Some(email), Some(method)) => SessionSubject::Authenticated {
                principal: to_principal(
                    &self.subject_kind,
                    &self.subject_ref,
                    name,
                    email,
                    &self.principal_roles,
                ),
                method: columns::enum_name("AuthMethod", method, AuthMethod::ALL, |m| m.name()),
            },
            _ => SessionSubject::Guest {
                guest_id: columns::decoded(
                    "GuestId",
                    &self.subject_ref,
                    GuestId::new(&self.subject_ref),
                ),
            },
        };
        StoredSession {
            token: columns::decoded("SessionToken", &self.token, SessionToken::new(&self.token)),
            subject,
            issued_at: self.issued_at,
            expires_at: self.expires_at,
            revoked: self.revoked,
        }
    }
}

// ── Repositories ─────────────────────────────────────────────────────────────

const SELECT_CREDENTIALS: &str = "SELECT email, password_hash, salt, principal_kind, principal_ref, principal_name, \
     principal_email, principal_roles, is_active FROM identity.password_credentials";

struct PostgresCredentialRepository {
    db: Database,
}

#[async_trait]
impl CredentialRepository for PostgresCredentialRepository {
    async fn find_by_email(&self, email: &EmailAddress) -> Option<PasswordCredential> {
        let email = email.value().to_string();
        self.db
            .run(async |c| {
                sqlx::query_as::<_, CredentialRow>(&format!(
                    "{SELECT_CREDENTIALS} WHERE email = $1"
                ))
                .bind(email)
                .fetch_optional(&mut *c)
                .await
            })
            .await
            .map(CredentialRow::into_domain)
    }

    async fn list_all(&self) -> Vec<PasswordCredential> {
        self.db
            .run(async |c| {
                sqlx::query_as::<_, CredentialRow>(&format!("{SELECT_CREDENTIALS} ORDER BY email"))
                    .fetch_all(&mut *c)
                    .await
            })
            .await
            .into_iter()
            .map(CredentialRow::into_domain)
            .collect()
    }

    async fn save(&self, cred: PasswordCredential) {
        let p = PrincipalCols::of(&cred.principal);
        self.db
            .tx(async |c| {
                sqlx::query(
                    "INSERT INTO identity.password_credentials
                       (email, password_hash, salt, principal_kind, principal_ref, principal_name, principal_email,
                        principal_roles, is_active)
                     VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9)
                     ON CONFLICT (email) DO UPDATE SET
                       password_hash   = EXCLUDED.password_hash,
                       salt            = EXCLUDED.salt,
                       principal_kind  = EXCLUDED.principal_kind,
                       principal_ref   = EXCLUDED.principal_ref,
                       principal_name  = EXCLUDED.principal_name,
                       principal_email = EXCLUDED.principal_email,
                       principal_roles = EXCLUDED.principal_roles,
                       is_active       = EXCLUDED.is_active,
                       updated_at      = now()",
                )
                .bind(cred.email.value())
                .bind(&cred.password_hash)
                .bind(&cred.salt)
                .bind(p.kind)
                .bind(&p.reference)
                .bind(&p.name)
                .bind(&p.email)
                .bind(&p.roles)
                .bind(cred.is_active)
                .execute(&mut *c)
                .await
            })
            .await;
    }
}

struct PostgresOtpRepository {
    db: Database,
}

#[async_trait]
impl OtpRepository for PostgresOtpRepository {
    async fn find_by_id(&self, id: &OtpChallengeId) -> Option<OtpChallenge> {
        let id = id.value().to_string();
        self.db
            .run(async |c| {
                sqlx::query_as::<_, OtpRow>(
                    "SELECT id, principal_kind, principal_ref, principal_name, principal_email, principal_roles,
                            code_hash, salt, masked_destination, issued_at, expires_at, attempts, max_attempts,
                            consumed
                     FROM identity.otp_challenges WHERE id = $1",
                )
                .bind(id)
                .fetch_optional(&mut *c)
                .await
            })
            .await
            .map(OtpRow::into_domain)
    }

    async fn save(&self, ch: OtpChallenge) {
        let p = PrincipalCols::of(&ch.principal);
        self.db
            .tx(async |c| {
                sqlx::query(
                    "INSERT INTO identity.otp_challenges
                       (id, principal_kind, principal_ref, principal_name, principal_email, principal_roles,
                        code_hash, salt, masked_destination, issued_at, expires_at, attempts, max_attempts, consumed)
                     VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13, $14)
                     ON CONFLICT (id) DO UPDATE SET
                       expires_at = EXCLUDED.expires_at,
                       attempts   = EXCLUDED.attempts,
                       consumed   = EXCLUDED.consumed",
                )
                .bind(ch.id.value())
                .bind(p.kind)
                .bind(&p.reference)
                .bind(&p.name)
                .bind(&p.email)
                .bind(&p.roles)
                .bind(&ch.code_hash)
                .bind(&ch.salt)
                .bind(&ch.masked_destination)
                .bind(ch.issued_at)
                .bind(ch.expires_at)
                .bind(ch.attempts)
                .bind(ch.max_attempts)
                .bind(ch.consumed)
                .execute(&mut *c)
                .await
            })
            .await;
    }
}

struct PostgresSessionRepository {
    db: Database,
}

#[async_trait]
impl SessionRepository for PostgresSessionRepository {
    async fn find_by_token(&self, token: &SessionToken) -> Option<StoredSession> {
        let token = token.value().to_string();
        self.db
            .run(async |c| {
                sqlx::query_as::<_, SessionRow>(
                    "SELECT token, subject_kind, subject_ref, principal_name, principal_email, principal_roles,
                            method, issued_at, expires_at, revoked
                     FROM identity.sessions WHERE token = $1",
                )
                .bind(token)
                .fetch_optional(&mut *c)
                .await
            })
            .await
            .map(SessionRow::into_domain)
    }

    async fn save(&self, session: StoredSession) {
        let r = SessionRow::of(&session);
        self.db
            .tx(async |c| {
                sqlx::query(
                    "INSERT INTO identity.sessions
                       (token, subject_kind, subject_ref, principal_name, principal_email, principal_roles,
                        method, issued_at, expires_at, revoked)
                     VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10)
                     ON CONFLICT (token) DO UPDATE SET
                       expires_at = EXCLUDED.expires_at,
                       revoked    = EXCLUDED.revoked",
                )
                .bind(&r.token)
                .bind(&r.subject_kind)
                .bind(&r.subject_ref)
                .bind(&r.principal_name)
                .bind(&r.principal_email)
                .bind(&r.principal_roles)
                .bind(&r.method)
                .bind(r.issued_at)
                .bind(r.expires_at)
                .bind(r.revoked)
                .execute(&mut *c)
                .await
            })
            .await;
    }

    async fn revoke(&self, token: &SessionToken) {
        let token = token.value().to_string();
        self.db
            .tx(async |c| {
                sqlx::query("UPDATE identity.sessions SET revoked = TRUE WHERE token = $1")
                    .bind(token)
                    .execute(&mut *c)
                    .await
            })
            .await;
    }

    async fn delete_ended(&self, now: Instant) -> i32 {
        self.db
            .tx(async |c| {
                sqlx::query("DELETE FROM identity.sessions WHERE revoked OR expires_at < $1")
                    .bind(now)
                    .execute(&mut *c)
                    .await
            })
            .await
            .rows_affected() as i32
    }
}
