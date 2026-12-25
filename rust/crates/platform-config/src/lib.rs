//! mp-platform-config — Rust port of `platform/config` (`EnvReader` / `EnvParser`): a composable,
//! error-accumulating reader of environment variables (12-factor configuration). See `README.md`.

mod duration;

use std::collections::HashMap;
use std::path::PathBuf;
use std::str::FromStr;
use std::sync::Arc;
use std::time::Duration;

use rust_decimal::Decimal;

/// The environment a reader evaluates against (`System.envs` in Scala).
pub type Env = HashMap<String, String>;

/// Builds an [`Env`] from literal pairs (tests, fixed defaults).
pub fn env_of<K: Into<String>, V: Into<String>>(pairs: impl IntoIterator<Item = (K, V)>) -> Env {
    pairs
        .into_iter()
        .map(|(k, v)| (k.into(), v.into()))
        .collect()
}

/// Parses one environment value. Instances for the primitives follow ZIO's own `Config` parsers (`i32`, `i64`,
/// `bool`, `Decimal`, `Duration`, `PathBuf`, …). Foreign domain types (orphan rule) are read with the `*_with`
/// readers taking a parse function instead.
pub trait EnvParser: Sized {
    fn parse_env(raw: &str) -> Result<Self, String>;
}

impl EnvParser for String {
    fn parse_env(raw: &str) -> Result<Self, String> {
        Ok(raw.to_string())
    }
}

/// ZIO `Config.Integer` (`BigInt(text)`) narrowed to the target range.
fn integer<T: FromStr>(raw: &str) -> Result<T, String> {
    let digits = raw.strip_prefix(['+', '-']).unwrap_or(raw);
    if digits.is_empty() || !digits.chars().all(|c| c.is_ascii_digit()) {
        return Err(format!("Expected an integer value, but found {raw}"));
    }
    raw.parse::<T>()
        .map_err(|_| format!("{raw} is out of range"))
}

impl EnvParser for i32 {
    fn parse_env(raw: &str) -> Result<Self, String> {
        integer(raw)
    }
}

impl EnvParser for i64 {
    fn parse_env(raw: &str) -> Result<Self, String> {
        integer(raw)
    }
}

impl EnvParser for u16 {
    fn parse_env(raw: &str) -> Result<Self, String> {
        integer(raw)
    }
}

impl EnvParser for u32 {
    fn parse_env(raw: &str) -> Result<Self, String> {
        integer(raw)
    }
}

impl EnvParser for u64 {
    fn parse_env(raw: &str) -> Result<Self, String> {
        integer(raw)
    }
}

impl EnvParser for usize {
    fn parse_env(raw: &str) -> Result<Self, String> {
        integer(raw)
    }
}

/// ZIO `Config.Bool`: `true|yes|on|1` / `false|no|off|0`, case-insensitive.
impl EnvParser for bool {
    fn parse_env(raw: &str) -> Result<Self, String> {
        match raw.to_lowercase().as_str() {
            "true" | "yes" | "on" | "1" => Ok(true),
            "false" | "no" | "off" | "0" => Ok(false),
            _ => Err(format!("Expected a boolean value, but found {raw}")),
        }
    }
}

/// ZIO `Config.Decimal` (`BigDecimal(text)`: plain or scientific notation).
impl EnvParser for Decimal {
    fn parse_env(raw: &str) -> Result<Self, String> {
        Decimal::from_str_exact(raw)
            .or_else(|_| Decimal::from_scientific(raw))
            .map_err(|_| format!("Expected a decimal value, but found {raw}"))
    }
}

/// ZIO `Config.Duration`: ISO-8601 (`PT30S`, `P1DT2H`) or a Scala duration (`30s`, `5 minutes`, `1.5h`, `250ms`).
impl EnvParser for Duration {
    fn parse_env(raw: &str) -> Result<Self, String> {
        duration::parse(raw).ok_or_else(|| format!("Expected a duration value, but found {raw}"))
    }
}

/// `java.nio.file.Paths.get`: any string without a NUL character.
impl EnvParser for PathBuf {
    fn parse_env(raw: &str) -> Result<Self, String> {
        if raw.contains('\0') {
            Err(format!("Nul character not allowed: {raw}"))
        } else {
            Ok(PathBuf::from(raw))
        }
    }
}

type RunFn<A> = dyn Fn(&Env) -> Result<A, Vec<String>> + Send + Sync;

/// Composable, error-accumulating reader of environment variables (Scala `EnvReader[A]`).
///
/// Typed values are parsed with an [`EnvParser`]; readers combined with [`EnvReader::product`] (or
/// [`EnvReader::zip`]) report every invalid variable in one pass. Blank / whitespace-only values are treated as
/// unset, matching docker-compose's `VAR: ${VAR:-}` convention. Cheap to clone (`Arc`).
pub struct EnvReader<A> {
    run: Arc<RunFn<A>>,
}

impl<A> Clone for EnvReader<A> {
    fn clone(&self) -> Self {
        Self {
            run: Arc::clone(&self.run),
        }
    }
}

impl<A: 'static> EnvReader<A> {
    /// A reader from its evaluation function (`Validation` → `Result<A, Vec<String>>`, errors non-empty).
    pub fn new(run: impl Fn(&Env) -> Result<A, Vec<String>> + Send + Sync + 'static) -> Self {
        Self { run: Arc::new(run) }
    }

    /// Evaluates against `env`, keeping the individual errors.
    pub fn run(&self, env: &Env) -> Result<A, Vec<String>> {
        (self.run)(env)
    }

    pub fn map<B: 'static>(self, f: impl Fn(A) -> B + Send + Sync + 'static) -> EnvReader<B> {
        EnvReader::new(move |env| self.run(env).map(&f))
    }

    /// Sequential: the second reader depends on the first value (e.g. `MAIL=smtp` → read `SMTP_*`).
    pub fn flat_map<B: 'static>(
        self,
        f: impl Fn(A) -> EnvReader<B> + Send + Sync + 'static,
    ) -> EnvReader<B> {
        EnvReader::new(move |env| self.run(env).and_then(|a| f(a).run(env)))
    }

    pub fn ensure(
        self,
        pred: impl Fn(&A) -> bool + Send + Sync + 'static,
        message: impl Fn(&A) -> String + Send + Sync + 'static,
    ) -> EnvReader<A> {
        EnvReader::new(move |env| {
            self.run(env).and_then(|a| {
                if pred(&a) {
                    Ok(a)
                } else {
                    Err(vec![message(&a)])
                }
            })
        })
    }

    /// Both readers, accumulating the errors of both.
    pub fn zip<B: 'static>(self, other: EnvReader<B>) -> EnvReader<(A, B)> {
        EnvReader::new(move |env| match (self.run(env), other.run(env)) {
            (Ok(a), Ok(b)) => Ok((a, b)),
            (a, b) => {
                let mut errors = a.err().unwrap_or_default();
                errors.extend(b.err().unwrap_or_default());
                Err(errors)
            }
        })
    }

    /// Evaluates against an explicit map, failing with every accumulated error joined by `"; "`.
    pub fn parse(&self, env: &Env) -> Result<A, String> {
        self.run(env).map_err(|errors| errors.join("; "))
    }

    /// Reads the process environment and parses it (non-UTF-8 variables are skipped).
    pub fn load(&self) -> Result<A, String> {
        let env: Env = std::env::vars_os()
            .filter_map(|(k, v)| Some((k.into_string().ok()?, v.into_string().ok()?)))
            .collect();
        self.parse(&env)
    }

    /// Builds a struct (or tuple) from one reader per field, accumulating the errors of all of them:
    /// `EnvReader::product((host, port, cors)).map(|(host, port, cors)| HttpConfig { host, port, cors })`.
    /// Implemented for tuples of 1 to 12 readers.
    pub fn product<T: ReaderTuple<Output = A>>(readers: T) -> EnvReader<A> {
        readers.product()
    }
}

impl<A: Clone + Send + Sync + 'static> EnvReader<A> {
    pub fn succeed(a: A) -> EnvReader<A> {
        EnvReader::new(move |_| Ok(a.clone()))
    }
}

impl<A: 'static> EnvReader<EnvReader<A>> {
    /// `flatMap(identity)`: runs the reader chosen by this one (e.g. the branch picked by [`one_of`]).
    pub fn flatten(self) -> EnvReader<A> {
        self.flat_map(|inner| inner)
    }
}

impl<A: 'static> EnvReader<Option<A>> {
    /// Fallback when the optional value is missing.
    pub fn or_default_value(self, default: A) -> EnvReader<A>
    where
        A: Clone + Send + Sync,
    {
        self.map(move |a| a.unwrap_or_else(|| default.clone()))
    }
}

/// A reader that always fails with `message`.
pub fn fail<A: 'static>(message: impl Into<String>) -> EnvReader<A> {
    let message = message.into();
    EnvReader::new(move |_| Err(vec![message.clone()]))
}

/// A reader that always succeeds with `a`.
pub fn succeed<A: Clone + Send + Sync + 'static>(a: A) -> EnvReader<A> {
    EnvReader::succeed(a)
}

/// Typed optional variable; missing or blank is `None`, an unparsable value is `Invalid KEY 'raw'`.
pub fn optional<A: EnvParser + 'static>(key: &str) -> EnvReader<Option<A>> {
    optional_with(key, A::parse_env)
}

/// [`optional`] with an explicit parser (for types without an [`EnvParser`] instance, e.g. `EmailAddress`).
pub fn optional_with<A: 'static>(
    key: &str,
    parser: impl Fn(&str) -> Result<A, String> + Send + Sync + 'static,
) -> EnvReader<Option<A>> {
    let key = key.to_string();
    EnvReader::new(
        move |env| match env.get(&key).map(|v| v.trim()).filter(|v| !v.is_empty()) {
            None => Ok(None),
            Some(raw) => parser(raw)
                .map(Some)
                .map_err(|_| vec![format!("Invalid {key} '{raw}'")]),
        },
    )
}

/// Typed required variable; a non-empty `hint` is appended to the "not set" message: `KEY is not set (hint)`.
pub fn required<A: EnvParser + 'static>(key: &str, hint: &str) -> EnvReader<A> {
    required_with(key, hint, A::parse_env)
}

/// [`required`] with an explicit parser.
pub fn required_with<A: 'static>(
    key: &str,
    hint: &str,
    parser: impl Fn(&str) -> Result<A, String> + Send + Sync + 'static,
) -> EnvReader<A> {
    let message = if hint.is_empty() {
        format!("{key} is not set")
    } else {
        format!("{key} is not set ({hint})")
    };
    let inner = optional_with(key, parser);
    EnvReader::new(move |env| inner.run(env)?.ok_or_else(|| vec![message.clone()]))
}

/// Typed variable with a fallback when missing or blank.
pub fn with_default<A: EnvParser + Clone + Send + Sync + 'static>(
    key: &str,
    default: A,
) -> EnvReader<A> {
    optional::<A>(key).or_default_value(default)
}

/// [`with_default`] with an explicit parser.
pub fn with_default_with<A: Clone + Send + Sync + 'static>(
    key: &str,
    default: A,
    parser: impl Fn(&str) -> Result<A, String> + Send + Sync + 'static,
) -> EnvReader<A> {
    optional_with(key, parser).or_default_value(default)
}

/// Comma-separated list: trims items and drops blanks.
pub fn csv(key: &str) -> EnvReader<Vec<String>> {
    optional::<String>(key).map(|raw| {
        raw.map(|r| {
            r.split(',')
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(String::from)
                .collect()
        })
        .unwrap_or_default()
    })
}

/// Case-insensitive choice between named values; `default` names the case used when the variable is unset.
/// Unknown values fail with `Unknown KEY 'raw' (expected one of: a, b)`.
pub fn one_of<A: Clone + Send + Sync + 'static>(
    key: &str,
    default: &str,
    cases: impl IntoIterator<Item = (&'static str, A)>,
) -> EnvReader<A> {
    let cases: Vec<(&'static str, A)> = cases.into_iter().collect();
    let expected = cases.iter().map(|(k, _)| *k).collect::<Vec<_>>().join(", ");
    let key_owned = key.to_string();
    with_default::<String>(key, default.to_string()).flat_map(move |raw| {
        let lower = raw.to_lowercase();
        // Scala builds a Map: a later duplicate name wins.
        match cases.iter().rev().find(|(k, _)| k.to_lowercase() == lower) {
            Some((_, a)) => succeed(a.clone()),
            None => fail(format!(
                "Unknown {key_owned} '{raw}' (expected one of: {expected})"
            )),
        }
    })
}

/// A tuple of readers that [`EnvReader::product`] combines, accumulating the errors of every element.
pub trait ReaderTuple {
    type Output;
    fn product(self) -> EnvReader<Self::Output>;
}

macro_rules! reader_tuple {
    ($($name:ident : $ty:ident),+) => {
        impl<$($ty: 'static),+> ReaderTuple for ($(EnvReader<$ty>,)+) {
            type Output = ($($ty,)+);
            fn product(self) -> EnvReader<Self::Output> {
                let ($($name,)+) = self;
                EnvReader::new(move |env| {
                    let mut errors: Vec<String> = Vec::new();
                    $(
                        let $name = match $name.run(env) {
                            Ok(v) => Some(v),
                            Err(e) => { errors.extend(e); None }
                        };
                    )+
                    if errors.is_empty() {
                        Ok(($($name.expect("checked"),)+))
                    } else {
                        Err(errors)
                    }
                })
            }
        }
    };
}

reader_tuple!(a: A);
reader_tuple!(a: A, b: B);
reader_tuple!(a: A, b: B, c: C);
reader_tuple!(a: A, b: B, c: C, d: D);
reader_tuple!(a: A, b: B, c: C, d: D, e: E);
reader_tuple!(a: A, b: B, c: C, d: D, e: E, f: F);
reader_tuple!(a: A, b: B, c: C, d: D, e: E, f: F, g: G);
reader_tuple!(a: A, b: B, c: C, d: D, e: E, f: F, g: G, h: H);
reader_tuple!(a: A, b: B, c: C, d: D, e: E, f: F, g: G, h: H, i: I);
reader_tuple!(a: A, b: B, c: C, d: D, e: E, f: F, g: G, h: H, i: I, j: J);
reader_tuple!(a: A, b: B, c: C, d: D, e: E, f: F, g: G, h: H, i: I, j: J, k: K);
reader_tuple!(a: A, b: B, c: C, d: D, e: E, f: F, g: G, h: H, i: I, j: J, k: K, l: L);

#[cfg(test)]
mod parser_tests {
    use super::*;

    #[test]
    fn primitives_follow_zio_config() {
        assert_eq!(i32::parse_env("+8080"), Ok(8080));
        assert!(i32::parse_env("99999999999").is_err());
        assert!(i32::parse_env("8080 ").is_err());
        assert_eq!(bool::parse_env("On"), Ok(true));
        assert_eq!(bool::parse_env("0"), Ok(false));
        assert!(bool::parse_env("maybe").is_err());
        assert_eq!(Decimal::parse_env("1.50"), Ok(Decimal::new(150, 2)));
        assert_eq!(
            Decimal::parse_env("1e3").map(|d| d.normalize()),
            Ok(Decimal::from(1000))
        );
        assert_eq!(Duration::parse_env("PT1M30S"), Ok(Duration::from_secs(90)));
        assert_eq!(
            Duration::parse_env("250 ms"),
            Ok(Duration::from_millis(250))
        );
        assert_eq!(Duration::parse_env("1.5h"), Ok(Duration::from_secs(5400)));
        assert_eq!(
            Duration::parse_env("2 days"),
            Ok(Duration::from_secs(172_800))
        );
        assert!(Duration::parse_env("soon").is_err());
    }
}
