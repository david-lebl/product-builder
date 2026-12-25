//! Error-accumulating validation (Scala `zio.prelude.Validation`).
//!
//! A single smart constructor returns `Result<A, String>`; combining several of them so that *all* errors are
//! reported (Scala `Validation.validateWith(a, b, c)(f)`) uses [`validate_all!`](crate::validate_all), which
//! returns `Result<A, Vec<E>>`:
//!
//! ```
//! use mp_shared::{validate_all, PositiveMm, Quantity};
//! use rust_decimal::Decimal;
//! let r: Result<(PositiveMm, Quantity), Vec<String>> = validate_all!(
//!     w = PositiveMm::new(Decimal::ZERO),
//!     q = Quantity::new(0)
//!     => (w, q)
//! );
//! assert_eq!(r.unwrap_err().len(), 2);
//! ```
//!
//! Each expression may fail with one error `E` or with several (`Vec<E>` / `NonEmptyVec<E>`): anything
//! implementing [`IntoErrors<E>`]. Context crates implement `IntoErrors<MyError> for MyError` for their own
//! error enums (`String` is covered here).

use crate::NonEmptyVec;

/// Something that contributes zero or more errors of type `E` to an accumulated validation.
pub trait IntoErrors<E> {
    fn into_errors(self) -> Vec<E>;
}

impl IntoErrors<String> for String {
    fn into_errors(self) -> Vec<String> {
        vec![self]
    }
}

impl IntoErrors<String> for &str {
    fn into_errors(self) -> Vec<String> {
        vec![self.to_string()]
    }
}

impl<E> IntoErrors<E> for Vec<E> {
    fn into_errors(self) -> Vec<E> {
        self
    }
}

impl<E> IntoErrors<E> for NonEmptyVec<E> {
    fn into_errors(self) -> Vec<E> {
        self.into_vec()
    }
}

/// Runs every `name = expr` (each a `Result<_, impl IntoErrors<E>>`), then evaluates `body` with the unwrapped
/// values if all succeeded, else returns *all* the errors in order: `Result<T, Vec<E>>`.
#[macro_export]
macro_rules! validate_all {
    ($($name:ident = $e:expr),+ $(,)? => $body:expr) => {{
        let mut __errors = ::std::vec::Vec::new();
        $(
            let $name = match $e {
                ::std::result::Result::Ok(v) => ::std::option::Option::Some(v),
                ::std::result::Result::Err(e) => {
                    __errors.extend($crate::validation::IntoErrors::into_errors(e));
                    ::std::option::Option::None
                }
            };
        )+
        if __errors.is_empty() {
            $( let $name = $name.unwrap(); )+
            ::std::result::Result::Ok($body)
        } else {
            ::std::result::Result::Err(__errors)
        }
    }};
}

/// `Err(error)` when `cond` holds (Scala `Effects.failWhen`).
pub fn fail_when<E>(cond: bool, error: impl FnOnce() -> E) -> Result<(), E> {
    if cond { Err(error()) } else { Ok(()) }
}

/// `Err(error)` unless `cond` holds (Scala `Effects.failUnless`).
pub fn fail_unless<E>(cond: bool, error: impl FnOnce() -> E) -> Result<(), E> {
    if cond { Ok(()) } else { Err(error()) }
}
