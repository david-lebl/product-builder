//! Scala `SecretHasher`: salted SHA-256 secret hashing and e-mail masking.
//!
//! Format (must stay identical so hashes stored by either server verify on the other): lower-case hex of
//! `SHA-256(UTF-8("<salt>:<secret>"))`. The Scala object hand-rolls SHA-256 (cross-platform Scala.js); this uses the
//! `sha2` crate, which produces the same digest.

use sha2::{Digest, Sha256};

use mp_shared::EmailAddress;

/// `hex(sha256("$salt:$secret"))`.
pub(crate) fn hash(secret: &str, salt: &str) -> String {
    let digest = Sha256::digest(format!("{salt}:{secret}").as_bytes());
    hex::encode(digest)
}

/// Re-hashes `secret` and compares it with `expected_hash` in constant time (over the hex strings' bytes).
pub(crate) fn verify(secret: &str, salt: &str, expected_hash: &str) -> bool {
    constant_time_equals(hash(secret, salt).as_bytes(), expected_hash.as_bytes())
}

fn constant_time_equals(a: &[u8], b: &[u8]) -> bool {
    if a.len() != b.len() {
        return false;
    }
    let mut diff = 0u8;
    for (x, y) in a.iter().zip(b) {
        diff |= x ^ y;
    }
    diff == 0
}

/// `ja***@example.cz`: the first two characters of the local part (one when it is 1–2 characters long), `***`,
/// then everything from the `@`; `***` when there is no local part.
pub(crate) fn mask_email(email: &EmailAddress) -> String {
    let raw = email.value();
    let chars: Vec<char> = raw.chars().collect();
    match chars.iter().position(|c| *c == '@') {
        Some(idx) if idx > 2 => format!(
            "{}***{}",
            chars[..2].iter().collect::<String>(),
            chars[idx..].iter().collect::<String>()
        ),
        Some(idx) if idx > 0 => format!(
            "{}***{}",
            chars[..1].iter().collect::<String>(),
            chars[idx..].iter().collect::<String>()
        ),
        _ => "***".to_string(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use pretty_assertions::assert_eq;

    #[test]
    fn hash_is_hex_sha256_of_salt_colon_secret() {
        // Vectors from `printf '<salt>:<secret>' | shasum -a 256`.
        assert_eq!(
            hash("demo1234", "sample-salt-1"),
            "f0c24aa7bc5a6f57c15c7229a4bbc5c93d9f9e91b85253a2fd4f3e14ce68da1f"
        );
        assert_eq!(
            hash("", ""),
            "e7ac0786668e0ff0f02b62bd04f45ff636fd82db63b1104601c975dc005f3a67"
        );
        assert_eq!(
            hash("heslo€", "salt-ž"),
            "85237b9b7282d942ff37ea55313bf034c139882520805177d95ad1bd475d94d7"
        );
    }

    /// A line-by-line transcription of the hand-rolled Scala `SecretHasher.sha256` (Int arithmetic wraps).
    fn scala_sha256(input: &[u8]) -> [u8; 32] {
        const K: [u32; 64] = [
            0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4,
            0xab1c5ed5, 0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe,
            0x9bdc06a7, 0xc19bf174, 0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f,
            0x4a7484aa, 0x5cb0a9dc, 0x76f988da, 0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7,
            0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967, 0x27b70a85, 0x2e1b2138, 0x4d2c6dfc,
            0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85, 0xa2bfe8a1, 0xa81a664b,
            0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070, 0x19a4c116,
            0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
            0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7,
            0xc67178f2,
        ];
        let bit_len = (input.len() as u64) * 8;
        let pad_zeros = (55 - (input.len() as i64 % 64) + 64) % 64;
        let mut padded = vec![0u8; input.len() + 1 + pad_zeros as usize + 8];
        padded[..input.len()].copy_from_slice(input);
        padded[input.len()] = 0x80;
        let n = padded.len();
        for i in 0..8 {
            padded[n - 1 - i] = ((bit_len >> (i * 8)) & 0xff) as u8;
        }
        let mut h: [u32; 8] = [
            0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab,
            0x5be0cd19,
        ];
        let mut w = [0u32; 64];
        for chunk in padded.chunks(64) {
            for j in 0..16 {
                w[j] = u32::from_be_bytes([
                    chunk[j * 4],
                    chunk[j * 4 + 1],
                    chunk[j * 4 + 2],
                    chunk[j * 4 + 3],
                ]);
            }
            for j in 16..64 {
                let s0 = w[j - 15].rotate_right(7) ^ w[j - 15].rotate_right(18) ^ (w[j - 15] >> 3);
                let s1 = w[j - 2].rotate_right(17) ^ w[j - 2].rotate_right(19) ^ (w[j - 2] >> 10);
                w[j] = w[j - 16]
                    .wrapping_add(s0)
                    .wrapping_add(w[j - 7])
                    .wrapping_add(s1);
            }
            let [mut a, mut b, mut c, mut d, mut e, mut f, mut g, mut hh] = h;
            for t in 0..64 {
                let s1 = e.rotate_right(6) ^ e.rotate_right(11) ^ e.rotate_right(25);
                let ch = (e & f) ^ (!e & g);
                let temp1 = hh
                    .wrapping_add(s1)
                    .wrapping_add(ch)
                    .wrapping_add(K[t])
                    .wrapping_add(w[t]);
                let s0 = a.rotate_right(2) ^ a.rotate_right(13) ^ a.rotate_right(22);
                let maj = (a & b) ^ (a & c) ^ (b & c);
                let temp2 = s0.wrapping_add(maj);
                hh = g;
                g = f;
                f = e;
                e = d.wrapping_add(temp1);
                d = c;
                c = b;
                b = a;
                a = temp1.wrapping_add(temp2);
            }
            for (x, y) in h.iter_mut().zip([a, b, c, d, e, f, g, hh]) {
                *x = x.wrapping_add(y);
            }
        }
        let mut out = [0u8; 32];
        for (k, v) in h.iter().enumerate() {
            out[k * 4..k * 4 + 4].copy_from_slice(&v.to_be_bytes());
        }
        out
    }

    #[test]
    fn sha2_matches_the_scala_hand_rolled_sha256_on_every_padding_boundary() {
        for len in 0..300usize {
            let input: Vec<u8> = (0..len).map(|i| (i * 31 + 7) as u8).collect();
            assert_eq!(
                hex::encode(scala_sha256(&input)),
                hex::encode(Sha256::digest(&input)),
                "length {len}"
            );
        }
    }

    #[test]
    fn verify_accepts_the_right_secret_only() {
        let h = hash("secret123", "salt-1");
        assert!(verify("secret123", "salt-1", &h));
        assert!(!verify("secret124", "salt-1", &h));
        assert!(!verify("secret123", "salt-2", &h));
        assert!(!verify("secret123", "salt-1", "short"));
    }

    #[test]
    fn masks_emails_like_scala() {
        let m = |e: &str| mask_email(&EmailAddress::unchecked(e));
        assert_eq!(m("jan@printshoppro.cz"), "ja***@printshoppro.cz");
        assert_eq!(m("ab@x.cz"), "a***@x.cz");
        assert_eq!(m("a@x.cz"), "a***@x.cz");
        assert_eq!(m("@x.cz"), "***");
        assert_eq!(m("nobody"), "***");
    }
}
