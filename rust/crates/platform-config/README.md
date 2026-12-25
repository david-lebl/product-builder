# mp-platform-config

Rust port of `platform/config` (`EnvReader.scala`): a composable, **error-accumulating** reader of environment
variables (12-factor configuration). Environment variable *names* live only in the server's config readers (port of
`apps/server/prod/.../ConfigReaders.scala`); this crate only provides the combinators.

```rust
use mp_platform_config::{self as env, EnvReader};

let reader = EnvReader::product((
    env::with_default("HOST", "0.0.0.0".to_string()),
    env::optional::<u16>("PORT").ensure(|p| p.is_none_or(|p| p >= 1), |p| format!("Invalid PORT '{}'", p.unwrap())),
    env::csv("CORS_ORIGINS"),
))
.map(|(host, port, cors)| HttpConfig { host, port: port.unwrap_or(8080), cors });
let cfg = reader.load()?;            // process environment, every error joined by "; "
let cfg = reader.parse(&env_map)?;   // explicit map (tests)
```

- `EnvReader<A>` (cheap `Clone`, `Send + Sync`): `map`, `flat_map`, `flatten` (Scala `flatMap(identity)`), `ensure`,
  `zip`, `product((r1, …, r12))` (accumulates the errors of all elements), `run` (→ `Result<A, Vec<String>>`),
  `parse(&Env)` / `load()` (→ `Result<A, String>`, errors joined by `"; "`).
- Readers: `optional::<A>(key)`, `required::<A>(key, hint)`, `with_default(key, default)`, `csv(key)`,
  `one_of(key, default_case, [(name, value), …])` (case-insensitive), `succeed(a)`, `fail(msg)`, and `*_with`
  variants taking a parse function (`optional_with`, `required_with`, `with_default_with`) for foreign types such as
  `mp_shared::EmailAddress` (the orphan rule prevents implementing `EnvParser` for them outside their crate).
- Blank / whitespace-only values are unset; values are trimmed. Error messages are the Scala ones:
  `KEY is not set (hint)`, `Invalid KEY 'raw'`, `Unknown KEY 'raw' (expected one of: a, b)`.
- `EnvParser` instances follow ZIO `Config` primitives: `String`, `i32`, `i64`, `u16`, `u32`, `u64`, `usize`
  (integers, `+`/`-` sign), `bool` (`true|yes|on|1` / `false|no|off|0`), `rust_decimal::Decimal` (plain or
  scientific), `std::time::Duration` (ISO-8601 `PT30S` or Scala `30s` / `5 minutes` / `1.5h`), `PathBuf`.

## Left out

- `EnvParser[URI]` (no URI type in std; nothing reads one).
- Negative durations (`std::time::Duration` is unsigned) and Scala's `Inf` durations.
