//! Context-local ids (Scala `OrderingApi.scala`, "Context-local IDs").

use std::sync::LazyLock;

use regex::Regex;

mp_shared::string_id! {
    /// A cart / order line id (trimmed, non-empty).
    pub OrderLineId
}

mp_shared::string_id! {
    /// A human-readable order number (`ORD-2026-0001`; trimmed, non-empty).
    pub OrderNumber
}

mp_shared::string_id! {
    /// A pickup location or courier service id (trimmed, non-empty).
    pub DeliveryOptionId
}

static ACCESS_KEY_FORMAT: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"^[A-Za-z0-9_-]{16,128}$").expect("access key regex"));

mp_shared::string_id! {
    /// The secret behind a guest order's link (e-mailed with the order): whoever holds it can follow that one order
    /// and supply its artwork — a bearer credential, like a password reset link. Only guest orders have one;
    /// customers with an account follow their orders by signing in. Random and URL-safe (`[A-Za-z0-9_-]`,
    /// 16–128 characters).
    pub OrderAccessKey, validate = |raw: &str| {
        let t = raw.trim();
        if ACCESS_KEY_FORMAT.is_match(t) {
            Ok(t.to_string())
        } else {
            Err("OrderAccessKey must be 16-128 URL-safe characters".to_string())
        }
    }
}

impl OrderAccessKey {
    /// A fresh key: two random (v4) UUIDs without dashes, 244 random bits from the OS CSPRNG (Scala
    /// `OrderAccessKey.generate`, `SecureRandom` on the JVM).
    pub fn generate() -> OrderAccessKey {
        let a = uuid::Uuid::new_v4().simple().to_string();
        let b = uuid::Uuid::new_v4().simple().to_string();
        OrderAccessKey::unchecked(format!("{a}{b}"))
    }
}
