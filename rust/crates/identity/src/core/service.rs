//! Scala `IdentityServiceLive`.

use std::sync::Arc;

use async_trait::async_trait;
use chrono::Duration;

use mp_shared::time::{self, Instant};
use mp_shared::{EmailAddress, EmployeeId, EventBus, Language, NonEmptyString};

use super::hasher;
use super::{
    CredentialRepository, CustomerAccountLookupPort, IdentityConfig, OtpChallenge, OtpDeliveryPort,
    OtpRepository, PasswordCredential, SessionRepository, StoredSession, TokenGenerator,
};
use crate::model::*;

pub(crate) struct IdentityServiceLive {
    pub credentials: Arc<dyn CredentialRepository>,
    pub otps: Arc<dyn OtpRepository>,
    pub sessions: Arc<dyn SessionRepository>,
    pub customer_lookup: Arc<dyn CustomerAccountLookupPort>,
    pub otp_delivery: Arc<dyn OtpDeliveryPort>,
    pub tokens: Arc<dyn TokenGenerator>,
    pub event_bus: EventBus,
    pub config: IdentityConfig,
}

impl IdentityServiceLive {
    async fn issue_session(
        &self,
        principal: Principal,
        method: AuthMethod,
        now: Instant,
    ) -> AuthSession {
        let session = self
            .store_session(
                SessionSubject::Authenticated {
                    principal: principal.clone(),
                    method,
                },
                now,
                self.config.session_ttl,
            )
            .await;
        self.event_bus
            .publish(UserLoggedIn {
                principal,
                method,
                occurred_at: now,
            })
            .await;
        session
    }

    async fn store_session(
        &self,
        subject: SessionSubject,
        now: Instant,
        ttl: Duration,
    ) -> AuthSession {
        let stored = StoredSession {
            token: self.tokens.generate_session_token(),
            subject,
            issued_at: now,
            expires_at: now + ttl,
            revoked: false,
        };
        let public = stored.to_public();
        self.sessions.save(stored).await;
        public
    }

    /// The first credential (in `list_all` order) whose principal is the employee `employee_id`.
    async fn find_staff(
        &self,
        employee_id: &EmployeeId,
    ) -> Result<(PasswordCredential, EmployeePrincipal), IdentityError> {
        let not_found = || IdentityError::StaffNotFound {
            employee_id: employee_id.clone(),
        };
        let cred = self
            .credentials
            .list_all()
            .await
            .into_iter()
            .find(|c| c.principal.employee_id() == Some(employee_id))
            .ok_or_else(not_found)?;
        let emp = cred
            .principal
            .as_employee()
            .cloned()
            .ok_or_else(not_found)?;
        Ok((cred, emp))
    }
}

#[async_trait]
impl IdentityService for IdentityServiceLive {
    async fn start_guest_session(&self) -> AuthSession {
        let now = time::now();
        let guest_id = self.tokens.generate_guest_id();
        self.store_session(
            SessionSubject::Guest { guest_id },
            now,
            self.config.guest_session_ttl,
        )
        .await
    }

    async fn register_password_credential(
        &self,
        cmd: RegisterPasswordCmd,
    ) -> Result<(), IdentityError> {
        if self.credentials.find_by_email(&cmd.email).await.is_some() {
            return Err(IdentityError::CredentialAlreadyExists { email: cmd.email });
        }
        let salt = self.tokens.generate_salt();
        let password_hash = hasher::hash(cmd.raw_password.value(), &salt);
        self.credentials
            .save(PasswordCredential {
                email: cmd.email,
                password_hash,
                salt,
                principal: cmd.principal,
                is_active: true,
            })
            .await;
        Ok(())
    }

    async fn login_with_password(
        &self,
        email: &EmailAddress,
        raw_password: &NonEmptyString,
    ) -> Result<AuthSession, IdentityError> {
        let now = time::now();
        let cred = self
            .credentials
            .find_by_email(email)
            .await
            .ok_or(IdentityError::InvalidCredentials {})?;
        if !cred.is_active {
            return Err(IdentityError::AccountNotActive {
                reason: "Account is disabled".to_string(),
            });
        }
        if !hasher::verify(raw_password.value(), &cred.salt, &cred.password_hash) {
            return Err(IdentityError::InvalidCredentials {});
        }
        Ok(self
            .issue_session(cred.principal, AuthMethod::Password, now)
            .await)
    }

    async fn request_customer_otp(
        &self,
        identifier: LoginIdentifier,
        language: Language,
    ) -> Result<OtpChallengeView, IdentityError> {
        let now = time::now();
        let resolved = match self.customer_lookup.resolve_customer(&identifier).await {
            Some(r) => r,
            None => return Err(IdentityError::AccountNotFound { identifier }),
        };
        if !resolved.is_active {
            return Err(IdentityError::AccountNotActive {
                reason: resolved
                    .inactive_reason
                    .unwrap_or_else(|| "Account not active".to_string()),
            });
        }
        let cid = self.tokens.generate_otp_challenge_id();
        let code = self.tokens.generate_otp_code();
        let salt = self.tokens.generate_salt();
        let challenge = OtpChallenge {
            id: cid.clone(),
            principal: resolved.principal.clone(),
            code_hash: hasher::hash(code.value(), &salt),
            salt,
            masked_destination: hasher::mask_email(resolved.principal.email()),
            issued_at: now,
            expires_at: now + self.config.otp_ttl,
            attempts: 0,
            max_attempts: self.config.otp_max_attempts,
            consumed: false,
        };
        let view = challenge.to_view();
        self.otps.save(challenge).await;
        self.otp_delivery
            .send_otp(
                &cid,
                &resolved.principal,
                &code,
                language,
                self.config.otp_ttl,
            )
            .await;
        self.event_bus
            .publish(OtpRequested {
                challenge_id: cid,
                principal: resolved.principal,
                occurred_at: now,
            })
            .await;
        Ok(view)
    }

    async fn verify_otp(
        &self,
        challenge_id: &OtpChallengeId,
        code: &OtpCode,
    ) -> Result<AuthSession, IdentityError> {
        let now = time::now();
        let challenge = self.otps.find_by_id(challenge_id).await.ok_or_else(|| {
            IdentityError::OtpChallengeNotFound {
                challenge_id: challenge_id.clone(),
            }
        })?;
        if challenge.consumed {
            return Err(IdentityError::OtpAlreadyUsed {
                challenge_id: challenge_id.clone(),
            });
        }
        if now > challenge.expires_at {
            return Err(IdentityError::OtpExpired {
                challenge_id: challenge_id.clone(),
            });
        }
        if challenge.attempts >= challenge.max_attempts {
            return Err(IdentityError::OtpTooManyAttempts {
                challenge_id: challenge_id.clone(),
            });
        }
        if hasher::verify(code.value(), &challenge.salt, &challenge.code_hash) {
            let principal = challenge.principal.clone();
            self.otps
                .save(OtpChallenge {
                    consumed: true,
                    ..challenge
                })
                .await;
            Ok(self.issue_session(principal, AuthMethod::Otp, now).await)
        } else {
            let next_attempts = challenge.attempts + 1;
            let remaining = (challenge.max_attempts - next_attempts).max(0);
            self.otps
                .save(OtpChallenge {
                    attempts: next_attempts,
                    ..challenge
                })
                .await;
            if remaining == 0 {
                Err(IdentityError::OtpTooManyAttempts {
                    challenge_id: challenge_id.clone(),
                })
            } else {
                Err(IdentityError::OtpInvalid {
                    remaining_attempts: remaining,
                })
            }
        }
    }

    async fn validate_session(&self, token: &SessionToken) -> Result<AuthSession, IdentityError> {
        let now = time::now();
        let session = self
            .sessions
            .find_by_token(token)
            .await
            .ok_or(IdentityError::SessionNotFound {})?;
        if session.revoked {
            return Err(IdentityError::SessionNotFound {});
        }
        if now > session.expires_at {
            return Err(IdentityError::SessionExpired {});
        }
        Ok(session.to_public())
    }

    async fn logout(&self, token: &SessionToken) {
        let now = time::now();
        let existing = self.sessions.find_by_token(token).await;
        self.sessions.revoke(token).await;
        let principal = existing
            .filter(|s| !s.revoked)
            .and_then(|s| s.to_public().principal().cloned());
        if let Some(principal) = principal {
            self.event_bus
                .publish(UserLoggedOut {
                    principal,
                    occurred_at: now,
                })
                .await;
        }
    }

    async fn purge_ended_sessions(&self) -> i32 {
        self.sessions.delete_ended(time::now()).await
    }

    async fn list_staff_members(&self) -> Vec<StaffMemberView> {
        let mut staff: Vec<StaffMemberView> = self
            .credentials
            .list_all()
            .await
            .into_iter()
            .filter_map(|c| match c.principal {
                Principal::Employee(e) => Some(StaffMemberView {
                    employee_id: e.employee_id,
                    display_name: e.display_name,
                    email: c.email,
                    roles: e.roles,
                    is_active: c.is_active,
                }),
                Principal::Customer(_) => None,
            })
            .collect();
        staff.sort_by(|a, b| a.employee_id.value().cmp(b.employee_id.value()));
        staff
    }

    async fn create_staff_member(
        &self,
        cmd: CreateStaffCmd,
    ) -> Result<StaffMemberView, IdentityError> {
        let principal = Principal::Employee(EmployeePrincipal {
            employee_id: cmd.employee_id.clone(),
            display_name: cmd.display_name.clone(),
            email: cmd.email.clone(),
            roles: cmd.roles.clone(),
        });
        self.register_password_credential(RegisterPasswordCmd {
            principal,
            email: cmd.email.clone(),
            raw_password: cmd.initial_password,
        })
        .await?;
        Ok(StaffMemberView {
            employee_id: cmd.employee_id,
            display_name: cmd.display_name,
            email: cmd.email,
            roles: cmd.roles,
            is_active: true,
        })
    }

    async fn update_staff_roles(
        &self,
        employee_id: &EmployeeId,
        roles: RoleSet,
    ) -> Result<StaffMemberView, IdentityError> {
        let (cred, emp) = self.find_staff(employee_id).await?;
        let emp = EmployeePrincipal { roles, ..emp };
        let updated = PasswordCredential {
            principal: Principal::Employee(emp.clone()),
            ..cred
        };
        let view = StaffMemberView {
            employee_id: emp.employee_id,
            display_name: emp.display_name,
            email: updated.email.clone(),
            roles: emp.roles,
            is_active: updated.is_active,
        };
        self.credentials.save(updated).await;
        Ok(view)
    }

    async fn set_staff_active(
        &self,
        employee_id: &EmployeeId,
        is_active: bool,
    ) -> Result<StaffMemberView, IdentityError> {
        let (cred, emp) = self.find_staff(employee_id).await?;
        let updated = PasswordCredential { is_active, ..cred };
        let view = StaffMemberView {
            employee_id: emp.employee_id,
            display_name: emp.display_name,
            email: updated.email.clone(),
            roles: emp.roles,
            is_active: updated.is_active,
        };
        self.credentials.save(updated).await;
        Ok(view)
    }

    async fn reset_password(
        &self,
        email: &EmailAddress,
        new_raw_password: &NonEmptyString,
    ) -> Result<(), IdentityError> {
        let cred = self.credentials.find_by_email(email).await.ok_or_else(|| {
            IdentityError::AccountNotFound {
                identifier: LoginIdentifier::Email {
                    email: email.clone(),
                },
            }
        })?;
        let salt = self.tokens.generate_salt();
        let password_hash = hasher::hash(new_raw_password.value(), &salt);
        self.credentials
            .save(PasswordCredential {
                password_hash,
                salt,
                ..cred
            })
            .await;
        Ok(())
    }
}
