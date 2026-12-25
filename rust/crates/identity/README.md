# mp-identity

Rust port of the Scala `identity` bounded context:

| Rust module | Scala source |
|---|---|
| `model` (re-exported at the crate root) | `modules/identity/01-c-core/.../IdentityApi.scala` + wire encodings of `modules/json/IdentityCodecs.scala` |
| `core` | `.../core/IdentityCore.scala` (aggregates, `IdentityConfig`, ports, repositories, `IdentityServiceLive`, `SecretHasher`) |
| `memory` | `modules/identity/02-o-memory` (`IdentityMemory`, `InMemoryOtpInbox`, `SequentialTokenGenerator`) |
| `db` + `migrations/V1__identity.sql` | `modules/identity/02-o-db` (`IdentityDb`, Postgres repositories) + `IdentityWiring.postgres` |
| `secure_random` | `apps/server/prod/.../identity/wiring/IdentityWiring.scala` `SecureTokenGenerator` |

The cross-context ACL adapters (`CustomerServiceLookupAdapter`, `NotificationOtpDelivery` in
`apps/runtime/wiring`) are **not** here: `mp-wiring` implements the two ports below.

## Public API

### Value types (`mp_identity::*`)

| Type | Rust | JSON |
|---|---|---|
| `SessionToken` | `string_id!`: `new(raw)` trims, rejects blank (`"SessionToken must not be empty"`); `unchecked`, `value()` | string. **HTTP layer:** take the `Authorization: Bearer <token>` value and build it with `SessionToken::new` (a blank token is invalid) |
| `OtpChallengeId` | `string_id!`, trimmed non-empty | string |
| `OtpCode` | `new` trims, must be exactly 6 ASCII digits (`"OtpCode must be exactly 6 digits, got '<raw>'"`) | string |
| `EmployeeRole` | `named_enum! { Operator, Prepress, Manager, Admin }` (`ALL` = Scala `values` order, `name()`, `from_name()`) | `"Admin"` |
| `RoleSet` | `= indexmap::IndexSet<EmployeeRole>` (Scala `Set`): keeps insertion order like Scala's small sets, equality ignores order. `IndexSet` is re-exported; build with `[..].into_iter().collect()` | array |
| `Principal` | `Customer(CustomerPrincipal { customer_id, display_name, email })` / `Employee(EmployeePrincipal { employee_id, display_name, email, roles: RoleSet })`; ctors `Principal::customer(..)`, `Principal::employee(id, name, email, roles_iter)`; `email()`, `display_name()`, `customer_id() -> Option<&CustomerId>` (Scala `customerIdOpt`), `employee_id()` (`employeeIdOpt`), `as_employee() -> Option<&EmployeePrincipal>` | `{"Customer":{…}}` / `{"Employee":{…,"roles":[…]}}` |
| `LoginIdentifier` | `Email { email }`, `CompanyRegNo { registration_number: NonEmptyString }`, `VatId { vat_id: NonEmptyString }`; `Display` = Scala `toString` (`Email(a@b.cz)`) | `{"Email":{"email"}}`, `{"CompanyRegNo":{"registrationNumber"}}`, `{"VatId":{"vatId"}}` |
| `AuthMethod` | `named_enum! { Password, Otp }` | `"Otp"` |
| `SessionSubject` | `Guest { guest_id }` / `Authenticated { principal, method }` | wrapped |
| `AuthSession` | `{ token, subject, issued_at, expires_at }`; `principal()`, `customer_id()`, `display_name()`, `employee() -> Option<&EmployeePrincipal>`, `shopper() -> Option<Shopper>` (guest → `Shopper::Guest`, customer → `Shopper::Customer`, staff → `None`) | camelCase |
| `OtpChallengeView` | `{ challenge_id, principal, masked_destination, expires_at }` | camelCase |
| `RegisterPasswordCmd` | `{ principal, email, raw_password: NonEmptyString }` (no Scala codec; shape of `demo-data/data/demo-credentials.json`) | camelCase |
| `StaffMemberView` | `{ employee_id, display_name, email, roles, is_active }` | camelCase |
| `CreateStaffCmd` | `{ employee_id, display_name, email, roles, initial_password }` | camelCase |

### Errors — `IdentityError`

Wrapped (`{"Case":{…}}`, singletons `{"Case":{}}` = empty struct variants). `message()` / `Display` = Scala text;
`case_name()` = Scala case name for `ApiConventions.statusOf`.

| Case | Message | Status (by name) |
|---|---|---|
| `InvalidCredentials {}` | `Invalid email or password` | 401 |
| `AccountNotActive { reason }` | `Account is not active: <reason>` | 403 |
| `AccountNotFound { identifier: LoginIdentifier }` | `No account found for identifier Email(a@b.cz)` | 404 |
| `CredentialAlreadyExists { email }` | `Credentials already exist for '<email>'` | 409 |
| `StaffNotFound { employee_id }` | `Staff member '<id>' not found` | 404 |
| `OtpChallengeNotFound { challenge_id }` | `OTP challenge '<id>' not found` | 404 |
| `OtpExpired { challenge_id }` | `OTP challenge '<id>' has expired` | 400 |
| `OtpAlreadyUsed { challenge_id }` | `OTP challenge '<id>' has already been used` | 409 |
| `OtpInvalid { remaining_attempts: i32 }` | `Invalid OTP code (<n> attempts remaining)` | 400 |
| `OtpTooManyAttempts { challenge_id }` | `Too many failed OTP attempts for challenge '<id>'` | 400 |
| `SessionNotFound {}` | `Session not found or has been revoked` | 401 |
| `SessionExpired {}` | `Session has expired` | 401 |

### Domain events (`mp_shared::DomainEvent`, `Debug + Clone + PartialEq`)

- `OtpRequested { challenge_id, principal, occurred_at }` — after a challenge is stored and the code delivered.
- `UserLoggedIn { principal, method, occurred_at }` — every password / OTP sign-in (never for guest sessions).
- `UserLoggedOut { principal, occurred_at }` — `logout` of a live (non-revoked) authenticated session.

### `IdentityService` (`#[async_trait]`, shared as `Arc<dyn IdentityService>`)

```rust
async fn start_guest_session(&self) -> AuthSession;
async fn register_password_credential(&self, cmd: RegisterPasswordCmd) -> Result<(), IdentityError>;
async fn login_with_password(&self, email: &EmailAddress, raw_password: &NonEmptyString) -> Result<AuthSession, IdentityError>;
async fn request_customer_otp(&self, identifier: LoginIdentifier, language: Language) -> Result<OtpChallengeView, IdentityError>; // Scala default Language::En
async fn verify_otp(&self, challenge_id: &OtpChallengeId, code: &OtpCode) -> Result<AuthSession, IdentityError>;
async fn validate_session(&self, token: &SessionToken) -> Result<AuthSession, IdentityError>;
async fn logout(&self, token: &SessionToken);
async fn purge_ended_sessions(&self) -> i32;
async fn list_staff_members(&self) -> Vec<StaffMemberView>;            // sorted by employee id
async fn create_staff_member(&self, cmd: CreateStaffCmd) -> Result<StaffMemberView, IdentityError>;
async fn update_staff_roles(&self, employee_id: &EmployeeId, roles: RoleSet) -> Result<StaffMemberView, IdentityError>;
async fn set_staff_active(&self, employee_id: &EmployeeId, is_active: bool) -> Result<StaffMemberView, IdentityError>;
async fn reset_password(&self, email: &EmailAddress, new_raw_password: &NonEmptyString) -> Result<(), IdentityError>;
```

Behaviour (as Scala): sessions live 24 h (guests 30 days), OTP challenges 5 min with 5 attempts; a revoked token
→ `SessionNotFound`, past `expires_at` → `SessionExpired`; a disabled credential → `AccountNotActive("Account is
disabled")`; an inactive resolved customer → `AccountNotActive(inactive_reason or "Account not active")`; the
attempt that uses up the last try answers `OtpTooManyAttempts`. Time comes from `mp_shared::time::now()`.

### Ports the composition root implements (`mp_identity::*`, from `core`)

```rust
#[async_trait]
pub trait CustomerAccountLookupPort: Send + Sync {          // Scala CustomerAccountLookupPort
    async fn resolve_customer(&self, identifier: &LoginIdentifier) -> Option<ResolvedAccount>;
}
pub struct ResolvedAccount { pub principal: Principal, pub is_active: bool, pub inactive_reason: Option<String> }
// ResolvedAccount::active(principal)

#[async_trait]
pub trait OtpDeliveryPort: Send + Sync {                    // Scala OtpDeliveryPort (UIO: log failures yourself)
    async fn send_otp(&self, challenge_id: &OtpChallengeId, principal: &Principal, code: &OtpCode,
                      language: Language, ttl: chrono::Duration);
}
```

The Scala `CustomerServiceLookupAdapter` maps `LoginIdentifier` → `CustomerIdentifier`, uses the company legal name
(else `"<first> <last>"`) as display name, the contact e-mail, `is_active = status == Active` and reason
`"Customer account is <status>"`. `NotificationOtpDelivery` sends `LoginOtp(code, max(1, ttl minutes))` with id
`otp/<challengeId>/email`, bypassing the outbox.

`TokenGenerator` (sync trait: `generate_session_token`, `generate_guest_id`, `generate_otp_challenge_id`,
`generate_otp_code`, `generate_salt`) is public too, with `SecureTokenGenerator` and `SequentialTokenGenerator::new(start)`.
`IdentityConfig { otp_ttl, otp_max_attempts, session_ttl, guest_session_ttl }` (`chrono::Duration`; `Default` = Scala
defaults 5 min / 5 / 24 h / 30 days).

### Constructors

```rust
// In-memory (Scala IdentityMemory.service): sequential demo tokens, counter starting at 1000
// (first guest session = guest-1001 / sess-token-1002, OTP challenge "otp-ch-<n>", code "(123456+n)%900000+100000").
mp_identity::memory::service(lookup: Arc<dyn CustomerAccountLookupPort>, otp_delivery: Arc<dyn OtpDeliveryPort>, event_bus: EventBus) -> Arc<dyn IdentityService>
mp_identity::memory::service_with_config(lookup, otp_delivery, event_bus, config: IdentityConfig) -> Arc<dyn IdentityService>

// Demo OTP inbox (Scala IdentityMemory.otpInbox / InMemoryOtpInbox); Clone shares the inbox.
let inbox = mp_identity::InMemoryOtpInbox::new();
let delivery: Arc<dyn OtpDeliveryPort> = inbox.recording(real_delivery);   // records, then forwards
inbox.code_for(&challenge_id).await -> Option<OtpCode>

// PostgreSQL (Scala IdentityDb + IdentityWiring.postgres): secure random tokens
mp_identity::db::migrations() -> MigrationSet                      // schema "identity", V1__identity.sql
mp_identity::db::service(db: Database, lookup, otp_delivery, event_bus) -> Arc<dyn IdentityService>
mp_identity::db::service_with(db, lookup, otp_delivery, tokens: Arc<dyn TokenGenerator>, event_bus, config) -> Arc<dyn IdentityService>
```

Demo credentials: `mp-demo-data` decodes `data/demo-credentials.json` as `Vec<RegisterPasswordCmd>` (tested here) and
replays each through `register_password_credential`, ignoring failures (Scala `SampleIdentity.registerDemoCredentials`).

## Compatibility notes

- **Secret hashing is identical** to Scala `SecretHasher`: lower-case hex `SHA-256(UTF-8("<salt>:<secret>"))`,
  compared in constant time; prod salts are 16 random bytes as hex. Uses the `sha2` crate; a test transcribes the
  Scala hand-rolled SHA-256 and checks both agree on inputs of length 0..300 (every padding boundary). Hashes in
  `identity.password_credentials` / `otp_challenges` verify across both servers.
  **Recommendation (not applied):** a single salted SHA-256 is fast to brute-force for passwords; a real deployment
  should move password hashes to Argon2id/scrypt/bcrypt (with a format prefix so old hashes can be rehashed on
  login). OTP code hashes are fine as they are (short-lived, attempt-limited).
- **Token formats are identical**: prod session token = URL-safe Base64 without padding of 32 random bytes (OS CSPRNG),
  `guest-<uuid4>`, `otp-<uuid4>`, codes `100000..=999999`; demo tokens `sess-token-<n>` etc.
- Same schema (migration copied verbatim), same SQL (upserts, `ON CONFLICT` column sets, roles stored sorted by
  name, `DELETE … WHERE revoked OR expires_at < now`).

## Deviations from Scala

- `Principal` cases are newtype variants over `CustomerPrincipal` / `EmployeePrincipal` (Scala `Principal.Employee`
  is used as a type, e.g. `AuthSession.employee`); the JSON is unchanged.
- `Set[EmployeeRole]` → `IndexSet` (see `RoleSet`) so fixtures round-trip byte-for-byte in Scala's order.
- `IdentityError` singleton cases are empty struct variants (`InvalidCredentials {}`) to keep the `{"Case":{}}` wire
  form. `case_name()` added for status mapping.
- `request_customer_otp` has no default `language` argument (pass `Language::En`).
- `TokenGenerator` methods are synchronous; repositories are `pub(crate)`, while the ports, `ResolvedAccount`,
  `IdentityConfig`, `TokenGenerator` and both generators are public (Scala `private[identity]`, reachable there
  because the wiring lives in the `mpbuilder.identity` package).
- `memory::service` is a plain function (Scala `UIO`); `InMemoryOtpInbox::new()` replaces `IdentityMemory.otpInbox`.
- `mask_email` counts Unicode scalar values where Java counts UTF-16 units (differs only for astral-plane characters
  in the local part).
- Durations are `chrono::Duration` (Scala `zio.Duration`).

## Tests

`cargo test -p mp-identity`: `core::tests` (port of `IdentityDomainSpec` + staff-directory / attempt-limit / demo
token cases), `contract_tests` (`IdentityRepositoryContractSpec` against in-memory **and** PostgreSQL, plus an
end-to-end Postgres service test), hasher / secure-random unit tests, and `tests/wire_format.rs` (every
`fixtures/identity/*.json` round-trips, `IdentityError.messages.json` messages + statuses, demo credentials decode).
