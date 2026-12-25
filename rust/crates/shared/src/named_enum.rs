//! [`named_enum!`](crate::named_enum): Scala enums whose cases are all singletons (`enum Currency { case CZK, EUR }`).

/// Declares an enum of unit variants serialized as its case name (a JSON string, also as a map key), with
/// `ALL` (declaration order), `name()`, `from_name()`, `Display`, `FromStr`, and the usual derives
/// (`Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash`; ordering = declaration order).
/// A case may carry an explicit wire name (`Put = "PUT"`).
///
/// ```
/// mp_shared::named_enum! {
///     /// Paper finish.
///     pub enum Finish { Matte, Gloss, SoftTouch = "soft-touch" }
/// }
/// assert_eq!(Finish::SoftTouch.name(), "soft-touch");
/// assert_eq!(Finish::from_name("Gloss"), Some(Finish::Gloss));
/// assert_eq!(serde_json::to_string(&Finish::Matte).unwrap(), "\"Matte\"");
/// assert_eq!(Finish::ALL.len(), 3);
/// ```
///
/// Use it for DB `TEXT` columns too (Scala `SqlColumns.enumName`): bind `e.name()`, read with `from_name`.
/// Decoding an unknown name fails with `"Invalid <Enum>: unknown value '<raw>'"`.
#[macro_export]
macro_rules! named_enum {
    (
        $(#[$meta:meta])*
        $vis:vis enum $name:ident { $($(#[$vmeta:meta])* $variant:ident $(= $wire:literal)?),+ $(,)? }
    ) => {
        $(#[$meta])*
        #[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash)]
        $vis enum $name {
            $($(#[$vmeta])* $variant),+
        }

        impl $name {
            /// Every case, in declaration order.
            pub const ALL: &'static [$name] = &[$($name::$variant),+];

            /// The case name as written on the wire.
            pub const fn name(self) -> &'static str {
                match self {
                    $($name::$variant => $crate::__wire_name!($variant $(, $wire)?)),+
                }
            }

            /// The case with this exact name.
            pub fn from_name(raw: &str) -> ::std::option::Option<$name> {
                match raw {
                    $($crate::__wire_name!($variant $(, $wire)?) => ::std::option::Option::Some($name::$variant),)+
                    _ => ::std::option::Option::None,
                }
            }
        }

        impl ::std::fmt::Display for $name {
            fn fmt(&self, f: &mut ::std::fmt::Formatter<'_>) -> ::std::fmt::Result {
                f.write_str(self.name())
            }
        }

        impl ::std::str::FromStr for $name {
            type Err = ::std::string::String;
            fn from_str(s: &str) -> ::std::result::Result<$name, ::std::string::String> {
                $name::from_name(s).ok_or_else(|| format!("unknown value '{s}'"))
            }
        }

        impl $crate::__private::serde::Serialize for $name {
            fn serialize<S: $crate::__private::serde::Serializer>(&self, s: S) -> ::std::result::Result<S::Ok, S::Error> {
                s.serialize_str(self.name())
            }
        }

        impl<'de> $crate::__private::serde::Deserialize<'de> for $name {
            fn deserialize<D: $crate::__private::serde::Deserializer<'de>>(d: D) -> ::std::result::Result<Self, D::Error> {
                let raw = <::std::borrow::Cow<'de, str> as $crate::__private::serde::Deserialize>::deserialize(d)?;
                $name::from_name(&raw).ok_or_else(|| {
                    <D::Error as $crate::__private::serde::de::Error>::custom(format!(
                        "Invalid {}: unknown value '{}'",
                        stringify!($name),
                        raw
                    ))
                })
            }
        }
    };
}

#[doc(hidden)]
#[macro_export]
macro_rules! __wire_name {
    ($variant:ident) => {
        stringify!($variant)
    };
    ($variant:ident, $wire:literal) => {
        $wire
    };
}
