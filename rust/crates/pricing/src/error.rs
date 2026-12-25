//! Scala `PricingError.scala`.

use mp_shared::{ComponentKey, Currency, MaterialId, NonEmptyVec, SquareMeters};
use serde::{Deserialize, Serialize};

use crate::models::PricingTarget;

/// Typed domain errors of the pricing context. `message()` reproduces the Scala texts exactly.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, thiserror::Error)]
#[serde(rename_all_fields = "camelCase")]
#[error("{}", self.message())]
pub enum PricingError {
    PricelistNotFound {
        currency: Currency,
    },
    MissingMaterialRate {
        material_id: MaterialId,
        component_key: ComponentKey,
    },
    NoMatchingAreaTier {
        material_id: MaterialId,
        area_sq_m: SquareMeters,
    },
    MissingDiscreteParam {
        target: PricingTarget,
        component_key: ComponentKey,
    },
    MissingDiscreteRate {
        target: PricingTarget,
        param_value: i32,
    },
    MissingLinearLength {
        target: PricingTarget,
        component_key: ComponentKey,
    },
    CurrencyMismatch {
        expected: Currency,
        actual: Currency,
    },
    PromoCodeNotFound {
        code: String,
    },
    PromoCodeInactive {
        code: String,
    },
    PromoCodeExpired {
        code: String,
    },
    PromoCodeUsageLimitReached {
        code: String,
    },
    PromoCodeNotEligible {
        code: String,
        reason: String,
    },
    PricingValidationFailed {
        errors: NonEmptyVec<PricingError>,
    },
}

impl PricingError {
    pub fn message(&self) -> String {
        match self {
            PricingError::PricelistNotFound { currency } => {
                format!("No active pricelist found for currency {currency}")
            }
            PricingError::MissingMaterialRate {
                material_id,
                component_key,
            } => {
                format!("No rate found for material '{material_id}' on component '{component_key}'")
            }
            PricingError::NoMatchingAreaTier {
                material_id,
                area_sq_m,
            } => format!(
                "No area tier covers {} m² for material '{material_id}'",
                java_decimal_string(area_sq_m.value())
            ),
            PricingError::MissingDiscreteParam {
                target,
                component_key,
            } => format!("Discrete parameter required to price {target} on '{component_key}'"),
            PricingError::MissingDiscreteRate {
                target,
                param_value,
            } => format!("No discrete rate defined for {target} with value {param_value}"),
            PricingError::MissingLinearLength {
                target,
                component_key,
            } => format!("Linear length (meters) required to price {target} on '{component_key}'"),
            PricingError::CurrencyMismatch { expected, actual } => {
                format!("Currency mismatch: expected {expected}, got {actual}")
            }
            PricingError::PromoCodeNotFound { code } => format!("Promo code '{code}' not found"),
            PricingError::PromoCodeInactive { code } => format!("Promo code '{code}' is inactive"),
            PricingError::PromoCodeExpired { code } => {
                format!("Promo code '{code}' is outside its validity window")
            }
            PricingError::PromoCodeUsageLimitReached { code } => {
                format!("Promo code '{code}' has reached its usage limit")
            }
            PricingError::PromoCodeNotEligible { code, reason } => {
                format!("Promo code '{code}' is not eligible: {reason}")
            }
            PricingError::PricingValidationFailed { errors } => format!(
                "Pricing failed with {} error(s): {}",
                errors.len(),
                errors
                    .iter()
                    .map(PricingError::message)
                    .collect::<Vec<_>>()
                    .join("; ")
            ),
        }
    }

    /// Scala service convention: one error as itself, several wrapped in `PricingValidationFailed`.
    pub(crate) fn from_accumulated(errors: NonEmptyVec<PricingError>) -> PricingError {
        if errors.len() == 1 {
            errors.into_vec().remove(0)
        } else {
            PricingError::PricingValidationFailed { errors }
        }
    }
}

/// Java `BigDecimal.toString` (what Scala string interpolation prints): plain notation unless the adjusted
/// exponent is below -6 (`0.0000001` → `1E-7`).
pub(crate) fn java_decimal_string(d: rust_decimal::Decimal) -> String {
    let scale = d.scale() as i64;
    let digits = d.mantissa().unsigned_abs().to_string();
    let adjusted = -scale + (digits.len() as i64 - 1);
    if scale == 0 || adjusted >= -6 {
        return d.to_string();
    }
    let sign = if d.is_sign_negative() && !d.is_zero() {
        "-"
    } else {
        ""
    };
    let (head, tail) = digits.split_at(1);
    let coefficient = if tail.is_empty() {
        head.to_string()
    } else {
        format!("{head}.{tail}")
    };
    format!("{sign}{coefficient}E{adjusted}")
}

#[cfg(test)]
mod tests {
    use super::java_decimal_string;
    use rust_decimal_macros::dec;

    #[test]
    fn decimal_to_string_like_java() {
        assert_eq!(java_decimal_string(dec!(0.0045)), "0.0045");
        assert_eq!(java_decimal_string(dec!(12.50)), "12.50");
        assert_eq!(java_decimal_string(dec!(15)), "15");
        assert_eq!(java_decimal_string(dec!(0.000001)), "0.000001");
        assert_eq!(java_decimal_string(dec!(0.0000001)), "1E-7");
        assert_eq!(java_decimal_string(dec!(0.00000012)), "1.2E-7");
        assert_eq!(java_decimal_string(dec!(-0.00000012)), "-1.2E-7");
    }
}
