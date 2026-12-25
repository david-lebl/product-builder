//! Scala `apps/server/prod/.../identity/wiring/IdentityWiring.scala` `SecureTokenGenerator`: cryptographically
//! secure tokens for real deployments (in-memory runtimes use [`crate::memory::SequentialTokenGenerator`]).

use base64::Engine;
use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use rand::rngs::OsRng;
use rand::{Rng, RngCore};

use mp_shared::GuestId;

use crate::core::TokenGenerator;
use crate::model::{OtpChallengeId, OtpCode, SessionToken};

/// Formats (identical to Scala): session token = URL-safe Base64 without padding of 32 random bytes (43 chars);
/// guest id = `guest-<uuid v4>`; challenge id = `otp-<uuid v4>`; code = 6 digits in `100000..=999999`;
/// salt = 16 random bytes as lower-case hex. All drawn from the OS CSPRNG.
#[derive(Debug, Default, Clone, Copy)]
pub struct SecureTokenGenerator;

impl SecureTokenGenerator {
    pub fn new() -> SecureTokenGenerator {
        SecureTokenGenerator
    }
}

fn random_bytes<const N: usize>() -> [u8; N] {
    let mut bytes = [0u8; N];
    OsRng.fill_bytes(&mut bytes);
    bytes
}

impl TokenGenerator for SecureTokenGenerator {
    fn generate_session_token(&self) -> SessionToken {
        SessionToken::unchecked(URL_SAFE_NO_PAD.encode(random_bytes::<32>()))
    }

    fn generate_guest_id(&self) -> GuestId {
        GuestId::unchecked(format!("guest-{}", uuid::Uuid::new_v4()))
    }

    fn generate_otp_challenge_id(&self) -> OtpChallengeId {
        OtpChallengeId::unchecked(format!("otp-{}", uuid::Uuid::new_v4()))
    }

    fn generate_otp_code(&self) -> OtpCode {
        OtpCode::unchecked(format!("{:06}", OsRng.gen_range(0..900000) + 100000))
    }

    fn generate_salt(&self) -> String {
        hex::encode(random_bytes::<16>())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn formats_match_the_scala_generator() {
        let g = SecureTokenGenerator::new();
        let token = g.generate_session_token();
        assert_eq!(token.value().len(), 43);
        assert!(
            token
                .value()
                .chars()
                .all(|c| c.is_ascii_alphanumeric() || c == '-' || c == '_')
        );
        assert!(SessionToken::new(token.value()).is_ok());
        assert_ne!(g.generate_session_token(), token);

        let guest = g.generate_guest_id();
        assert!(guest.value().starts_with("guest-") && guest.value().len() == 6 + 36);
        let challenge = g.generate_otp_challenge_id();
        assert!(challenge.value().starts_with("otp-") && challenge.value().len() == 4 + 36);
        for _ in 0..200 {
            let code = g.generate_otp_code();
            assert!(OtpCode::new(code.value()).is_ok(), "{code:?}");
            assert!(!code.value().starts_with('0'));
        }
        let salt = g.generate_salt();
        assert_eq!(salt.len(), 32);
        assert!(salt.chars().all(|c| matches!(c, '0'..='9' | 'a'..='f')));
    }
}
