//! Scala `IdentityApi.scala`: the public identity model, errors, domain events and the `IdentityService` port,
//! with the wire encodings of `modules/json/IdentityCodecs.scala`.

use std::fmt;
use std::sync::LazyLock;

use async_trait::async_trait;
use indexmap::IndexSet;
use regex::Regex;
use serde::{Deserialize, Serialize};

use mp_shared::time::Instant;
use mp_shared::{
    CustomerId, DomainEvent, EmailAddress, EmployeeId, GuestId, Language, NonEmptyString, Shopper,
};

// ── Context-local opaque types ───────────────────────────────────────────────

mp_shared::string_id! {
    /// A bearer session token (trimmed, non-empty: `"SessionToken must not be empty"`). The frontend stores it and
    /// sends it back as `Authorization: Bearer <token>`. JSON: a string.
    pub SessionToken
}

mp_shared::string_id! {
    /// Id of a passwordless sign-in challenge (trimmed, non-empty). JSON: a string.
    pub OtpChallengeId
}

static DIGITS6: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"^[0-9]{6}$").expect("regex"));

mp_shared::string_id! {
    /// A 6-digit one-time sign-in code (trimmed; error `"OtpCode must be exactly 6 digits, got '<raw>'"`).
    pub OtpCode,
    validate = |raw: &str| {
        let t = raw.trim();
        if DIGITS6.is_match(t) {
            Ok(t.to_string())
        } else {
            Err(format!("OtpCode must be exactly 6 digits, got '{raw}'"))
        }
    }
}

// ── Principals & authentication models ───────────────────────────────────────

mp_shared::named_enum! {
    /// Staff role. JSON: `"Operator"` / `"Prepress"` / `"Manager"` / `"Admin"` (`ALL` is in Scala `values` order).
    pub enum EmployeeRole { Operator, Prepress, Manager, Admin }
}

/// A Scala `Set[EmployeeRole]`: insertion-ordered like Scala's small sets (≤ 4 elements), so values round-trip in
/// the order they were written; equality ignores the order.
pub type RoleSet = IndexSet<EmployeeRole>;

/// Scala `Principal.Customer`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CustomerPrincipal {
    pub customer_id: CustomerId,
    pub display_name: NonEmptyString,
    pub email: EmailAddress,
}

/// Scala `Principal.Employee`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct EmployeePrincipal {
    pub employee_id: EmployeeId,
    pub display_name: NonEmptyString,
    pub email: EmailAddress,
    #[serde(default)]
    pub roles: RoleSet,
}

/// Authenticated actor: a customer or an employee.
/// JSON: `{"Customer": {"customerId", "displayName", "email"}}` / `{"Employee": {…, "roles": [...]}}`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub enum Principal {
    Customer(CustomerPrincipal),
    Employee(EmployeePrincipal),
}

impl Principal {
    pub fn customer(
        customer_id: CustomerId,
        display_name: NonEmptyString,
        email: EmailAddress,
    ) -> Principal {
        Principal::Customer(CustomerPrincipal {
            customer_id,
            display_name,
            email,
        })
    }

    pub fn employee(
        employee_id: EmployeeId,
        display_name: NonEmptyString,
        email: EmailAddress,
        roles: impl IntoIterator<Item = EmployeeRole>,
    ) -> Principal {
        Principal::Employee(EmployeePrincipal {
            employee_id,
            display_name,
            email,
            roles: roles.into_iter().collect(),
        })
    }

    pub fn email(&self) -> &EmailAddress {
        match self {
            Principal::Customer(c) => &c.email,
            Principal::Employee(e) => &e.email,
        }
    }

    pub fn display_name(&self) -> &NonEmptyString {
        match self {
            Principal::Customer(c) => &c.display_name,
            Principal::Employee(e) => &e.display_name,
        }
    }

    /// Scala `customerIdOpt`.
    pub fn customer_id(&self) -> Option<&CustomerId> {
        match self {
            Principal::Customer(c) => Some(&c.customer_id),
            Principal::Employee(_) => None,
        }
    }

    /// Scala `employeeIdOpt`.
    pub fn employee_id(&self) -> Option<&EmployeeId> {
        match self {
            Principal::Employee(e) => Some(&e.employee_id),
            Principal::Customer(_) => None,
        }
    }

    /// The employee case, if this is one.
    pub fn as_employee(&self) -> Option<&EmployeePrincipal> {
        match self {
            Principal::Employee(e) => Some(e),
            Principal::Customer(_) => None,
        }
    }
}

impl From<CustomerPrincipal> for Principal {
    fn from(c: CustomerPrincipal) -> Principal {
        Principal::Customer(c)
    }
}

impl From<EmployeePrincipal> for Principal {
    fn from(e: EmployeePrincipal) -> Principal {
        Principal::Employee(e)
    }
}

/// Identifiers accepted for passwordless OTP login (e-mail / IČO / DIČ).
/// JSON: `{"Email": {"email"}}`, `{"CompanyRegNo": {"registrationNumber"}}`, `{"VatId": {"vatId"}}`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum LoginIdentifier {
    Email { email: EmailAddress },
    CompanyRegNo { registration_number: NonEmptyString },
    VatId { vat_id: NonEmptyString },
}

/// Scala `toString` (`Email(jan@x.cz)`, `CompanyRegNo(12345601)`, `VatId(CZ12345601)`), used in error messages.
impl fmt::Display for LoginIdentifier {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            LoginIdentifier::Email { email } => write!(f, "Email({email})"),
            LoginIdentifier::CompanyRegNo {
                registration_number,
            } => write!(f, "CompanyRegNo({registration_number})"),
            LoginIdentifier::VatId { vat_id } => write!(f, "VatId({vat_id})"),
        }
    }
}

mp_shared::named_enum! {
    /// How a session was authenticated. JSON: `"Password"` / `"Otp"`.
    pub enum AuthMethod { Password, Otp }
}

/// Who a session acts for: an anonymous guest (storefront visitors before signing in) or a signed-in principal.
/// JSON: `{"Guest": {"guestId"}}` / `{"Authenticated": {"principal", "method"}}`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum SessionSubject {
    Guest {
        guest_id: GuestId,
    },
    Authenticated {
        principal: Principal,
        method: AuthMethod,
    },
}

/// A bearer session. Every storefront client holds one (guest until sign-in); staff only ever hold authenticated
/// ones.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AuthSession {
    pub token: SessionToken,
    pub subject: SessionSubject,
    pub issued_at: Instant,
    pub expires_at: Instant,
}

impl AuthSession {
    pub fn principal(&self) -> Option<&Principal> {
        match &self.subject {
            SessionSubject::Authenticated { principal, .. } => Some(principal),
            SessionSubject::Guest { .. } => None,
        }
    }

    pub fn customer_id(&self) -> Option<&CustomerId> {
        self.principal().and_then(Principal::customer_id)
    }

    pub fn display_name(&self) -> Option<&NonEmptyString> {
        self.principal().map(Principal::display_name)
    }

    pub fn employee(&self) -> Option<&EmployeePrincipal> {
        self.principal().and_then(Principal::as_employee)
    }

    /// The storefront shopper this session acts for; `None` for staff, who never own carts or drafts.
    pub fn shopper(&self) -> Option<Shopper> {
        match &self.subject {
            SessionSubject::Guest { guest_id } => Some(Shopper::guest(guest_id.clone())),
            SessionSubject::Authenticated {
                principal: Principal::Customer(c),
                ..
            } => Some(Shopper::customer(c.customer_id.clone())),
            SessionSubject::Authenticated {
                principal: Principal::Employee(_),
                ..
            } => None,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct OtpChallengeView {
    pub challenge_id: OtpChallengeId,
    pub principal: Principal,
    pub masked_destination: String,
    pub expires_at: Instant,
}

/// Registers an e-mail + password login for `principal`. (No codec in `modules/json`; this is the exporter-derived
/// shape of `demo-credentials.json`.)
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RegisterPasswordCmd {
    pub principal: Principal,
    pub email: EmailAddress,
    pub raw_password: NonEmptyString,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct StaffMemberView {
    pub employee_id: EmployeeId,
    pub display_name: NonEmptyString,
    pub email: EmailAddress,
    #[serde(default)]
    pub roles: RoleSet,
    pub is_active: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CreateStaffCmd {
    pub employee_id: EmployeeId,
    pub display_name: NonEmptyString,
    pub email: EmailAddress,
    #[serde(default)]
    pub roles: RoleSet,
    pub initial_password: NonEmptyString,
}

// ── Errors ───────────────────────────────────────────────────────────────────

/// JSON: wrapped (`{"InvalidCredentials": {}}`, `{"OtpInvalid": {"remainingAttempts": 4}}`, …).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, thiserror::Error)]
#[serde(rename_all_fields = "camelCase")]
pub enum IdentityError {
    #[error("Invalid email or password")]
    InvalidCredentials {},
    #[error("Account is not active: {reason}")]
    AccountNotActive { reason: String },
    #[error("No account found for identifier {identifier}")]
    AccountNotFound { identifier: LoginIdentifier },
    #[error("Credentials already exist for '{email}'")]
    CredentialAlreadyExists { email: EmailAddress },
    #[error("Staff member '{employee_id}' not found")]
    StaffNotFound { employee_id: EmployeeId },
    #[error("OTP challenge '{challenge_id}' not found")]
    OtpChallengeNotFound { challenge_id: OtpChallengeId },
    #[error("OTP challenge '{challenge_id}' has expired")]
    OtpExpired { challenge_id: OtpChallengeId },
    #[error("OTP challenge '{challenge_id}' has already been used")]
    OtpAlreadyUsed { challenge_id: OtpChallengeId },
    #[error("Invalid OTP code ({remaining_attempts} attempts remaining)")]
    OtpInvalid { remaining_attempts: i32 },
    #[error("Too many failed OTP attempts for challenge '{challenge_id}'")]
    OtpTooManyAttempts { challenge_id: OtpChallengeId },
    #[error("Session not found or has been revoked")]
    SessionNotFound {},
    #[error("Session has expired")]
    SessionExpired {},
}

impl IdentityError {
    /// The Scala `message` text.
    pub fn message(&self) -> String {
        self.to_string()
    }

    /// The Scala case name (`productPrefix`) — what `ApiConventions.statusOf` maps to an HTTP status.
    pub fn case_name(&self) -> &'static str {
        match self {
            IdentityError::InvalidCredentials {} => "InvalidCredentials",
            IdentityError::AccountNotActive { .. } => "AccountNotActive",
            IdentityError::AccountNotFound { .. } => "AccountNotFound",
            IdentityError::CredentialAlreadyExists { .. } => "CredentialAlreadyExists",
            IdentityError::StaffNotFound { .. } => "StaffNotFound",
            IdentityError::OtpChallengeNotFound { .. } => "OtpChallengeNotFound",
            IdentityError::OtpExpired { .. } => "OtpExpired",
            IdentityError::OtpAlreadyUsed { .. } => "OtpAlreadyUsed",
            IdentityError::OtpInvalid { .. } => "OtpInvalid",
            IdentityError::OtpTooManyAttempts { .. } => "OtpTooManyAttempts",
            IdentityError::SessionNotFound {} => "SessionNotFound",
            IdentityError::SessionExpired {} => "SessionExpired",
        }
    }
}

// ── Domain events ────────────────────────────────────────────────────────────

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct OtpRequested {
    pub challenge_id: OtpChallengeId,
    pub principal: Principal,
    pub occurred_at: Instant,
}

impl DomainEvent for OtpRequested {
    fn occurred_at(&self) -> Instant {
        self.occurred_at
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct UserLoggedIn {
    pub principal: Principal,
    pub method: AuthMethod,
    pub occurred_at: Instant,
}

impl DomainEvent for UserLoggedIn {
    fn occurred_at(&self) -> Instant {
        self.occurred_at
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct UserLoggedOut {
    pub principal: Principal,
    pub occurred_at: Instant,
}

impl DomainEvent for UserLoggedOut {
    fn occurred_at(&self) -> Instant {
        self.occurred_at
    }
}

// ── Public inbound port ──────────────────────────────────────────────────────

/// The identity module API (Scala `IdentityService`).
#[async_trait]
pub trait IdentityService: Send + Sync {
    /// Starts an anonymous session for a new storefront visitor (fresh [`GuestId`], guest TTL).
    async fn start_guest_session(&self) -> AuthSession;

    async fn register_password_credential(
        &self,
        cmd: RegisterPasswordCmd,
    ) -> Result<(), IdentityError>;

    async fn login_with_password(
        &self,
        email: &EmailAddress,
        raw_password: &NonEmptyString,
    ) -> Result<AuthSession, IdentityError>;

    /// Scala default `language = Language.En`.
    async fn request_customer_otp(
        &self,
        identifier: LoginIdentifier,
        language: Language,
    ) -> Result<OtpChallengeView, IdentityError>;

    async fn verify_otp(
        &self,
        challenge_id: &OtpChallengeId,
        code: &OtpCode,
    ) -> Result<AuthSession, IdentityError>;

    async fn validate_session(&self, token: &SessionToken) -> Result<AuthSession, IdentityError>;

    async fn logout(&self, token: &SessionToken);

    /// Deletes expired and revoked sessions (every guest visit leaves one); returns how many. Run periodically.
    async fn purge_ended_sessions(&self) -> i32;

    // ── Staff directory management ──
    async fn list_staff_members(&self) -> Vec<StaffMemberView>;

    async fn create_staff_member(
        &self,
        cmd: CreateStaffCmd,
    ) -> Result<StaffMemberView, IdentityError>;

    async fn update_staff_roles(
        &self,
        employee_id: &EmployeeId,
        roles: RoleSet,
    ) -> Result<StaffMemberView, IdentityError>;

    async fn set_staff_active(
        &self,
        employee_id: &EmployeeId,
        is_active: bool,
    ) -> Result<StaffMemberView, IdentityError>;

    async fn reset_password(
        &self,
        email: &EmailAddress,
        new_raw_password: &NonEmptyString,
    ) -> Result<(), IdentityError>;
}
