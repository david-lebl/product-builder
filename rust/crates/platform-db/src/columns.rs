//! Column decoding helpers (the reading side of Scala `SqlColumns`).
//!
//! sqlx row structs hold primitive column types (`String`, `i32`, `Decimal`, `sqlx::types::Json<T>`, …); adapters
//! convert them into domain types through the same validating smart constructors as the JSON codecs. A value that
//! violates a domain invariant can only come from a corrupt row, so it fails loudly (a panic, the Scala defect)
//! rather than leaking an invalid value into the domain.

use std::fmt::{Debug, Display};

/// Unwraps a smart-constructor result for a value read from a (trusted) row; a failure panics with
/// `Corrupt <type> column value '<raw>': <errors>`.
pub fn decoded<A, E: Debug>(type_name: &str, raw: impl Display, value: Result<A, E>) -> A {
    value.unwrap_or_else(|e| corrupt(type_name, raw, format!("{e:?}")))
}

/// Panics with the Scala corrupt-column message.
pub fn corrupt(type_name: &str, raw: impl Display, errors: impl Display) -> ! {
    panic!("Corrupt {type_name} column value '{raw}': {errors}")
}

/// A singleton-case enum stored as its case name (`TEXT`): looks `raw` up among `values` by `name`.
pub fn enum_name<E: Copy>(
    type_name: &str,
    raw: &str,
    values: &[E],
    name: impl Fn(&E) -> &str,
) -> E {
    values
        .iter()
        .find(|v| name(v) == raw)
        .copied()
        .unwrap_or_else(|| corrupt(type_name, raw, format!("unknown {type_name} '{raw}'")))
}
