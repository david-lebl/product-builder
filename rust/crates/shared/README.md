# mp-shared

Rust port of `modules/shared` (the cross-context kernel), the shared-type encodings of
`modules/json/SharedCodecs.scala`, the generic helpers of `JsonSupport.scala`, and the testkit `ManualClock`.
Every other crate of the rewrite builds on it.

| Module | Scala source | Contents |
|---|---|---|
| `ids` | `Ids.scala` | `string_id!` macro; `CategoryId`, `MaterialId`, `FinishId`, `PrintingMethodId`, `StockFormatId`, `PricelistId`, `QuoteId`, `CustomerId`, `GuestId`, `OrderId`, `ArtworkId`, `DesignId`, `DesignSnapshotId`, `DiscountCodeId`, `JobId`, `EmployeeId`, `MachineId`, `ComponentKey` (+ `ComponentKey::main()`, `cover()`, `body()`, `stand()`, `insert()`, `box_base()`, `box_lid()`, `front_print()`, `back_print()`) |
| `common` | `CommonTypes.scala` | `Language`, `LocalizedString`, `NonEmptyString`, `EmailAddress`, `Version`, `ManufacturingSpeed`, `CustomerTier`, `CustomerSegment`, `Address` |
| `named_enum` | – | `named_enum!` macro (singleton-case Scala enums) |
| `measurement` | `Measurement.scala` | `PositiveMm`, `NonNegativeMm`, `SquareMeters`, `Grams`, `PaperWeight`, `Quantity`, `VersionCount`, `Dimension2D`, `Dimension3D` |
| `money` | `Money.scala` | `Money`, `Currency`, `Price`, `Percentage`, `TaxRate` |
| `decimal` | – | `BigDecimal` semantics: `div`, `round_half_up`, `parse`, `plain` |
| `byte_size` | `ByteSize.scala` | `ByteSize` |
| `file_format` | `FileFormat.scala` | `FileFormat` (sniffing, SVG safety check) |
| `sha256` | `Sha256.scala` | `Sha256Digest`, `Sha256` (one-shot), `Sha256State` (incremental, `sha2` crate) |
| `blob` | `BlobStorage.scala` | `BlobKey`, `MediaType`, `BlobInfo`, `ByteStream`, `BlobContent`, `BlobError`, `ContentRejection`, `BlobStorage` trait, `InMemoryBlobStorage`, `TransferMethod`, `PresignedRequest`, `DirectUploads`, `stream_of`, `stream_of_chunks`, `collect` |
| `content_ingest` | `ContentIngest.scala` | `ContentRules`, `VerifiedContent`, `ContentIngest::{verify, inspect, exactly}`, `drain` |
| `id_sequence` | `IdSequence` in `BlobStorage.scala` | `IdSequence` trait, `InMemoryIdSequence` |
| `event_bus` | `EventBus.scala` | `DomainEvent`, `AsAny`, `EventHandler`, `EventBus`, `Subscription`, `HandlerAlreadyRegistered`, `HandlerOutcome`, `event_type` |
| `cached_value` | `CachedValue.scala` | `CachedValue<A>` |
| `shopper` | `Shopper.scala` | `Shopper` |
| `non_empty` | `zio.NonEmptyChunk` | `NonEmptyVec<T>`, `nonempty!` |
| `validation` | `zio.prelude.Validation`, `Effects.scala` | `validate_all!`, `IntoErrors`, `fail_when`, `fail_unless` |
| `time` | `java.time.Instant`, testkit `ManualClock` | `Instant`, `now()`, `ManualClock`, `in_current_clock`, `spawn`, `sleep` |
| `testing` | – | fixture round-trip helpers (public, usable from any crate's tests) |

## How to model Scala types in Rust (cheat sheet)

### Opaque string types → `string_id!`

```rust
mp_shared::string_id! {
    /// Docs go here.
    pub RuleId                                   // trimmed, non-empty, error "RuleId must not be empty"
}
mp_shared::string_id! {
    pub Sku, validate = |raw: &str| { /* -> Result<String, String>: the normalized value or the message */ }
}
mp_shared::string_id! {                           // also normalize in `unchecked`, and/or a non-String error type
    pub Email2, validate = |raw: &str| …, unchecked = |raw: String| raw.to_lowercase(), error = MyError
}
```

Generated API: `new(raw) -> Result<Self, String>` (Scala `apply`), `unchecked(raw)` (Scala `unsafe`: no
validation, no trimming), `value() -> &str`, `into_inner()`, `Display`, `Debug` (`RuleId("x")`), `Clone`, `Eq`,
`Ord`, `Hash`, `AsRef<str>`, `Borrow<str>` (`map.get("raw")`), `FromStr`, `TryFrom<String>`, `From<Id> for String`,
serde as a JSON string validated on decode (`"Invalid RuleId: RuleId must not be empty"`). Works as a `BTreeMap`
key → JSON object key.

### Enums

| Scala | Rust |
|---|---|
| all cases singletons (`enum Currency { case CZK, EUR }`) | `mp_shared::named_enum! { pub enum Currency { CZK, EUR } }` → `"CZK"`; gives `ALL`, `name()`, `from_name()`, `Display`, `FromStr`; `Put = "PUT"` sets a wire name. (A plain `#[derive(Serialize, Deserialize)]` enum of unit variants is wire-identical; the macro adds the name helpers that DB `TEXT` columns need.) |
| mixed sum (`enum Shopper { case Guest(guestId: GuestId) … }`) | externally tagged enum, `#[serde(rename_all_fields = "camelCase")]`, struct variants; singleton cases as **`Case {}`** (→ `{"Case":{}}`) — see `Shopper`, `ContentRejection` |
| `Option` field | `#[serde_with::skip_serializing_none]` on the type (also on enums with `Option` fields in struct variants) |
| `Set[A]` | `BTreeSet<A>` (needs `Ord`; Scala writes sets in hash order, so use `assert_json_roundtrip_unordered` if a fixture's order differs) |
| `NonEmptyChunk[A]` | `NonEmptyVec<A>` (`nonempty![a, b]`, `NonEmptyVec::from_vec`, `first()`, derefs to `[A]`) |

Error enums that are *not* serialized (e.g. `BlobError`) may use tuple variants and `thiserror`'s `#[error(...)]`
for the Scala `message` text.

### Numbers & money

- `BigDecimal` → `rust_decimal::Decimal`. Its own serde already matches the wire (plain string with the scale kept:
  `"12.50"`, `"0.0010"`; decodes strings incl. scientific notation — it also accepts JSON numbers, which the Scala
  codecs refuse; harmless). **No `serde(with)` helper is needed** for `Decimal` fields.
- Equality of `Decimal` ignores the scale (`1.0 == 1.00`) like Scala; the scale still shows on the wire.
- Division: always `mp_shared::decimal::div(a, b)` (Scala `/` with `DECIMAL128` and Java's preferred scale:
  `10.00 / 4 = 2.50`, `62370 / 1000000 = 0.06237`); `a / b` on `Decimal` differs in scale. Rounding:
  `decimal::round_half_up(d, 2)` = `setScale(2, HALF_UP)` (pads: `10` → `10.00`); `Money::round2(d)` /
  `money.rounded()` do this for money.
- `Money` is `Copy`: `+ - neg`, `* Decimal`, `* i32`, `/ i32`, `/ Decimal` (via `decimal::div`), `Sum`,
  `at_least`, `at_most`, `is_zero/positive/negative`; literals `Money::lit("10.005")`, `Money::from(100)`,
  `Money::new(dec!(…))`. `Price::add(&other) -> Result<Price, String>` (Scala `+`), `price * factor` rounds.
- Validated decimal / integer newtypes (`PositiveMm`, `Percentage`, `Quantity`, …) have `new(v) -> Result<_, String>`,
  `unchecked(v)`, `value()` (`PaperWeight::gsm()`), `Display`; decimal ones serialize as strings, integer ones as
  numbers, validated on decode (`"Invalid Quantity: Quantity must be positive, got 0"`). `PositiveMm::unchecked_int(210)`
  = Scala `PositiveMm.unsafe(210)`. Constants are associated consts (`Money::ZERO`, `TaxRate::CZ_STANDARD`,
  `Quantity::ONE`, `VersionCount::SINGLE`, `ByteSize::ZERO`); `Dimension2D::a4()` etc. are functions.
- `ByteSize`: `ByteSize::{bytes, kib, mib, gib}(n)` (Scala `5.mib`), saturating `+`, clamping `-`, `show()` / `Display`
  (`"64.mib"`), JSON number.

### Validation

A single smart constructor returns `Result<A, String>`. To accumulate several (Scala `Validation.validateWith`):

```rust
let dim: Result<Dimension2D, Vec<String>> = mp_shared::validate_all!(
    w = PositiveMm::new(width),
    h = PositiveMm::new(height)
    => Dimension2D::new(w, h)
);
```

Each expression may fail with `E` or `Vec<E>` / `NonEmptyVec<E>` (`IntoErrors<E>`; implemented for `String` —
implement `IntoErrors<MyError> for MyError` for your own error enums). Most other `Effects` helpers become `?`,
`ok_or`, `ok_or_else`; `validation::fail_when(cond, || err)` / `fail_unless` remain.

### Time

- `mp_shared::time::Instant` (= `chrono::DateTime<Utc>`) serializes exactly like Java `Instant.toString`
  (`2025-06-15T12:00:00Z`, `…:00.120Z`, `…:00.123456Z`) with chrono's own serde — **no helper needed**.
  `LocalDate` → `chrono::NaiveDate` (`"2025-06-15"`). Careful: `chrono::Weekday`'s serde is `"Mon"`, not Java's
  `"MONDAY"` (not on the shared wire today).
- Read the time only with `mp_shared::time::now()` (never `Utc::now()`); the system clock is truncated to
  microseconds like the JVM (so values survive a PostgreSQL round trip; `time::system_now()` ignores overrides). Tests:
  `ManualClock::run(t0, |clock| async move { …; clock.advance(chrono::Duration::hours(2)); … }).await`, or
  `clock.scope(fut).await`. The override is task-local: it covers everything awaited inside, but **not**
  `tokio::spawn`ed tasks — spawn with `mp_shared::time::spawn(fut)` (or wrap with `time::in_current_clock(fut)`)
  to carry it over. `time::sleep` stays live.

### Ports & services

- `IdSequence`: `#[async_trait] trait IdSequence: Send + Sync { async fn next(&self) -> i64; }`;
  `InMemoryIdSequence::new(start)` (first `next()` = `start + 1`), `Default` = start 0.
- `EventBus` is a concrete, cheaply clonable struct (Scala has one implementation): `EventBus::new()`,
  `bus.register(handler) -> Result<(), HandlerAlreadyRegistered>` (sync), `bus.publish(event).await` (or
  `publish_arc(Arc<dyn DomainEvent>)`), `bus.subscribe()` → `Subscription` (`drain()`, `drain_of::<E>()`;
  unsubscribes on drop). Events: `#[derive(Debug, Clone)] struct OrderPlaced {…}` +
  `impl DomainEvent for OrderPlaced { fn occurred_at(&self) -> Instant { self.at } }` (`as_any()` comes from the
  blanket `AsAny`). Downcast with `event.downcast_ref::<OrderPlaced>()` / `event.is::<T>()` on `dyn DomainEvent`.
  Handlers:
  - one type: `EventHandler::for_type("name", |e: OrderPlaced| async move { … })` (receives a clone);
  - several types: `EventHandler::for_types("name", [event_type::<A>(), event_type::<B>()], |e: Arc<dyn DomainEvent>| async move { … })`;
  - all: `EventHandler::for_all(…)`; custom predicate: `EventHandler::when(name, |e| …, handle)`.
  The future may return `()` or `Result<(), E: Display>`; an `Err` or a panic is logged (`tracing::error!`) and
  skipped — never fails the publisher. Delivery is sequential, in registration order.
- `BlobStorage` (`#[async_trait]`, implementable outside the crate): `put(&key, &content_type, body: ByteStream)`,
  `stat`, `open` → `Option<BlobContent { info, body }>`, `copy`, `move_to` (Scala `move`), `delete`.
  `ByteStream = Pin<Box<dyn Stream<Item = Result<Bytes, BlobError>> + Send>>`; a stream ends at its first `Err`
  and an atomic `put` must then store nothing and return that error unchanged.
- `ContentIngest::verify(body, &rules, |verified| async move { store.put(&k, &ct, verified).await }).await`
  → `(A, VerifiedContent)`; `inspect(body, &rules)`; `exactly(body, size) -> ByteStream`.
  `ContentRules::new(formats, max).with_declared_size(..).with_max_svg_size(..)`.
- `CachedValue::new(|| async { … })`, `get().await` (clones the value; panics if the load it waited for panicked),
  `try_get()`, `invalidate()`. Loads run in their own task (under the caller's clock).

### Golden-fixture tests (`mp_shared::testing`)

Fixture files from the Scala exporter are **arrays of samples** named after the Scala type
(`rust/fixtures/<ctx>/<Type>.json`; `<Type>.messages.json` = `[{value, message, status}]`).

```rust
use mp_shared::testing::*;
assert_json_roundtrip_all::<Shopper>("shared/Shopper.json");     // each array element separately
assert_json_roundtrip::<Vec<Shopper>>("shared/Shopper.json");    // the whole file as one value
assert_json_roundtrip_unordered::<T>("…");                        // arrays compared as multisets (Scala Sets)
assert_roundtrip_value::<T>(&json!(…)); assert_encodes(&value, &json!(…));
let back = roundtrip_value::<T>(&json); let diffs = json_diff(&expected, &actual, false);
fixtures_dir(); fixture_path("shared/Money.json"); fixture_exists(…); read_fixture(…);
```

Comparison is on `serde_json::Value`s (object key order ignored), with a per-path diff on failure.

## Deviations from Scala (and why)

- **`move` → `move_to`**, **`Shopper.ref` → `reference()`**, **`customerIdOpt` → `customer_id()`**: Rust keywords /
  naming.
- **`EventBus` is a struct, not a trait**; `register` is synchronous; handlers receive events by value (clone) or as
  `Arc<dyn DomainEvent>` instead of a Scala `TypeTest`/union type; a handler failure is an `Err` or a panic.
  Subscriptions are excluded from the handler-name uniqueness check (Scala names them all `"subscription"`).
- **`EventHandler` type tests** use `TypeId` (exact types): a handler for a "parent" type is expressed with
  `for_types` / `when`.
- **SHA-256** uses the `sha2` crate; `Sha256State::update` consumes and returns the state (plus `update_mut`);
  `digest()` leaves it usable — same observable behaviour as the immutable Scala state.
- **`ByteStream`** is a boxed `futures::Stream` of `Bytes` chunks; ZIO interruption ↔ dropping the future/stream.
- **`CachedValue`**: a "dying" load = a panic; `get` re-panics, `try_get` returns it as `Err`.
- **`MediaType` constants** are `&'static str` consts (`MediaType::PDF`) plus constructors (`MediaType::pdf()`),
  because a `String` newtype cannot be `const`. Likewise `ComponentKey::cover()` and `Dimension2D::a4()`.
- **`BlobError`** uses tuple variants (it is never serialized); `BlobKey::new` fails with
  `BlobError::InvalidKey(raw)` like Scala.
- **Decimal division** rounds inexact quotients to 28 significant digits (Java `DECIMAL128`: 34); results are rounded
  before they matter. Negative scales (Java `1E+3`) don't exist: such values are written in plain notation anyway.
- **`ManualClock`** is a task-local override, not a ZIO `Clock` service (see Time above).
- `LocalizedString` lookup is `get(lang)`; constructors `LocalizedString::en(en)` / `new(en, cs)` / `from_map`.

Not ported: `Effects` combinators that are plain Rust (`orFail` → `ok_or`, `orAbort` → `?`, `traverse` → loops /
`futures` combinators, `describe` → `Display`), and `Effects.now` (→ `time::now()`).
