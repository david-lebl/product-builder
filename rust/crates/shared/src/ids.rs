//! Cross-context opaque identifiers and component keys (Scala `Ids.scala`), plus the [`string_id!`](crate::string_id)
//! macro context crates use to declare their own validated string newtypes.

/// Scala `IdValidation.nonEmpty`: trims and rejects blank input with `"<Name> must not be empty"`.
pub fn non_empty_trimmed(name: &str, raw: &str) -> Result<String, String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        Err(format!("{name} must not be empty"))
    } else {
        Ok(trimmed.to_string())
    }
}

/// Declares a validated string newtype (a Scala `opaque type X = String` with a smart constructor).
///
/// ```
/// mp_shared::string_id! {
///     /// A pricing rule identifier.
///     pub RuleId
/// }
/// // Custom validation (receives the raw input, returns the normalized value or the error message):
/// mp_shared::string_id! {
///     pub Sku, validate = |raw: &str| {
///         let t = raw.trim().to_uppercase();
///         if t.len() == 6 { Ok(t) } else { Err(format!("Invalid SKU: '{raw}'")) }
///     }
/// }
/// let id = RuleId::new("  r-1 ").unwrap();
/// assert_eq!(id.value(), "r-1");
/// assert_eq!(RuleId::new(" ").unwrap_err(), "RuleId must not be empty");
/// assert!(Sku::new("abc").is_err());
/// ```
///
/// A third form `validate = …, unchecked = |raw: String| …` also normalizes in `unchecked` (as `EmailAddress` does),
/// and a fourth adds `error = MyError` when `new` fails with a non-`String` error (it must implement `Display`,
/// used for the decode error text).
///
/// The generated type has: `new(raw) -> Result<Self, String>` (default rule: trimmed, non-empty, error
/// `"<Name> must not be empty"`), `unchecked(raw)` (Scala `.unsafe`: no validation, no trimming), `value() -> &str`,
/// `into_inner()`, `Display`, `Debug`, `Clone`, `Eq`, `Ord`, `Hash`, `AsRef<str>`, `Borrow<str>` (so
/// `BTreeMap<Id, _>::get("raw")` works), `FromStr`, `TryFrom<String>`, `From<Id> for String`, and serde as a JSON
/// string validated on decode (`"Invalid <Name>: <reason>"`) — usable as a map key (JSON object key).
#[macro_export]
macro_rules! string_id {
    ($(#[$meta:meta])* $vis:vis $name:ident) => {
        $crate::string_id! {
            $(#[$meta])* $vis $name,
            validate = |raw: &str| $crate::ids::non_empty_trimmed(stringify!($name), raw)
        }
    };
    ($(#[$meta:meta])* $vis:vis $name:ident, validate = $validate:expr) => {
        $crate::string_id! {
            $(#[$meta])* $vis $name,
            validate = $validate,
            unchecked = |raw: ::std::string::String| raw
        }
    };
    ($(#[$meta:meta])* $vis:vis $name:ident, validate = $validate:expr, unchecked = $unchecked:expr) => {
        $crate::string_id! {
            $(#[$meta])* $vis $name,
            validate = $validate,
            unchecked = $unchecked,
            error = ::std::string::String
        }
    };
    ($(#[$meta:meta])* $vis:vis $name:ident, validate = $validate:expr, unchecked = $unchecked:expr, error = $err:ty) => {
        $(#[$meta])*
        #[derive(Clone, PartialEq, Eq, PartialOrd, Ord, Hash)]
        $vis struct $name(::std::string::String);

        impl $name {
            /// Validating smart constructor (Scala `apply`).
            pub fn new(raw: impl ::std::convert::AsRef<str>) -> ::std::result::Result<Self, $err> {
                let validate: fn(&str) -> ::std::result::Result<::std::string::String, $err> = $validate;
                validate(raw.as_ref()).map($name)
            }

            /// Unvalidated constructor for fixtures and tests (Scala `unsafe`).
            pub fn unchecked(raw: impl ::std::convert::Into<::std::string::String>) -> Self {
                let unchecked: fn(::std::string::String) -> ::std::string::String = $unchecked;
                $name(unchecked(raw.into()))
            }

            pub fn value(&self) -> &str {
                &self.0
            }

            pub fn into_inner(self) -> ::std::string::String {
                self.0
            }
        }

        impl ::std::fmt::Display for $name {
            fn fmt(&self, f: &mut ::std::fmt::Formatter<'_>) -> ::std::fmt::Result {
                f.write_str(&self.0)
            }
        }

        impl ::std::fmt::Debug for $name {
            fn fmt(&self, f: &mut ::std::fmt::Formatter<'_>) -> ::std::fmt::Result {
                write!(f, "{}({:?})", stringify!($name), self.0)
            }
        }

        impl ::std::convert::AsRef<str> for $name {
            fn as_ref(&self) -> &str {
                &self.0
            }
        }

        impl ::std::borrow::Borrow<str> for $name {
            fn borrow(&self) -> &str {
                &self.0
            }
        }

        impl ::std::str::FromStr for $name {
            type Err = $err;
            fn from_str(s: &str) -> ::std::result::Result<Self, Self::Err> {
                $name::new(s)
            }
        }

        impl ::std::convert::TryFrom<::std::string::String> for $name {
            type Error = $err;
            fn try_from(s: ::std::string::String) -> ::std::result::Result<Self, Self::Error> {
                $name::new(s)
            }
        }

        impl ::std::convert::From<$name> for ::std::string::String {
            fn from(id: $name) -> ::std::string::String {
                id.0
            }
        }

        impl $crate::__private::serde::Serialize for $name {
            fn serialize<S: $crate::__private::serde::Serializer>(&self, s: S) -> ::std::result::Result<S::Ok, S::Error> {
                s.serialize_str(&self.0)
            }
        }

        impl<'de> $crate::__private::serde::Deserialize<'de> for $name {
            fn deserialize<D: $crate::__private::serde::Deserializer<'de>>(d: D) -> ::std::result::Result<Self, D::Error> {
                let raw = <::std::string::String as $crate::__private::serde::Deserialize>::deserialize(d)?;
                $name::new(&raw).map_err(|e| {
                    <D::Error as $crate::__private::serde::de::Error>::custom(format!("Invalid {}: {}", stringify!($name), e))
                })
            }
        }
    };
}

string_id!(pub CategoryId);
string_id!(pub MaterialId);
string_id!(pub FinishId);
string_id!(pub PrintingMethodId);
string_id!(pub StockFormatId);
string_id!(pub PricelistId);
string_id!(pub QuoteId);
string_id!(pub CustomerId);
string_id! {
    /// Anonymous storefront visitor, issued by the identity context with a guest session (not a secret).
    pub GuestId
}
string_id!(pub OrderId);
string_id!(pub ArtworkId);
string_id! {
    /// A customer design project created in the Visual Editor (owned by `design`, referenced by cart / order lines).
    pub DesignId
}
string_id! {
    /// An immutable design snapshot frozen at checkout for manufacturing PDF generation.
    pub DesignSnapshotId
}
string_id!(pub DiscountCodeId);
string_id!(pub JobId);
string_id!(pub EmployeeId);
string_id!(pub MachineId);
string_id! {
    /// Extensible key identifying a physical part of a product (e.g. cover, body, stand, pocket, lid).
    pub ComponentKey
}

impl ComponentKey {
    pub fn main() -> Self {
        Self::unchecked("main")
    }
    pub fn cover() -> Self {
        Self::unchecked("cover")
    }
    pub fn body() -> Self {
        Self::unchecked("body")
    }
    pub fn stand() -> Self {
        Self::unchecked("stand")
    }
    pub fn insert() -> Self {
        Self::unchecked("insert")
    }
    pub fn box_base() -> Self {
        Self::unchecked("box-base")
    }
    pub fn box_lid() -> Self {
        Self::unchecked("box-lid")
    }
    pub fn front_print() -> Self {
        Self::unchecked("front-print")
    }
    pub fn back_print() -> Self {
        Self::unchecked("back-print")
    }
}
