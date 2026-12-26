# Rust (`rust`)

| | |
|---|---|
| **Branch** | [`rust`](https://github.com/david-lebl/product-builder/tree/rust), in the `rust/` folder on top of `zio` |
| **Scope** | Backend only, without PDF rendering; serves the unchanged Scala.js frontend |
| **Pull requests** | [#341](https://github.com/david-lebl/product-builder/pull/341) |
| **Findings** | [Rust](findings/rust-ecosystem-findings.md) |

## Stack

A Cargo workspace of 23 crates in Rust 2024, covering all bounded contexts, both APIs and the server.

| Concern | Library |
|---|---|
| Async runtime | tokio |
| JSON | serde, matching jsoniter-scala byte for byte |
| Database | sqlx 0.8 with runtime queries; reuses the Scala SQL migrations unchanged |
| HTTP | axum 0.8; `/openapi.json` is a static copy exported from Scala |
| Files and mail | Local files or GCS over REST, lettre for SMTP |
| Tests | tokio tests, testcontainers, golden fixtures recorded from Scala |

## Strengths

- Highest throughput and lowest p99 latency on all three measured endpoints.
- 16 MiB of memory when idle, 23 MiB after load, and a start under 0.1 s.
- A single 34 MB binary, no Java runtime.
- Cargo enforces the layering between bounded contexts at compile time.

## Weaknesses

- Two languages to maintain: the frontend and the browser demo still need the Scala domain code, so every domain change is
  made twice.
- PDF rendering is a stub; no Rust library covers print-ready PDF ([#5](findings/rust-ecosystem-findings.md)).
- The OpenAPI document has to be exported from Scala again after route changes ([#7](findings/rust-ecosystem-findings.md)).
- About 1.5 times as much backend code as Scala.
- Speed is not automatic: the first version copied the catalog on every request and was slower than ZIO
  ([#3](findings/rust-ecosystem-findings.md)).

## Differences visible from outside

- Same JSON as `zio`.
- When every requested CORS header is refused, the response omits `access-control-allow-headers` instead of sending it empty.
- Passwords use the same salted SHA-256 as the Scala stacks, so accounts work on both. Move to Argon2id if Rust ever
  becomes the only backend.

## Parity

Fixtures for 394 types and 391 recorded HTTP exchanges match, and Scala's own end-to-end test (`PlatformE2ESpec`) passes
against the Rust server.

## Maintenance

After a change in the Scala domain or API, export the fixtures again, update the crates and check both sides:

```bash
./mill apps.server.dev.test.runMain mpbuilder.rustfixtures.ExportRustFixtures rust
cargo test --workspace                       # in rust/
RUST_SERVER_BIN=$PWD/rust/target/debug/mp-server ./mill apps.server.dev.test.testOnly mpbuilder.app.dev.PlatformE2ESpec
```
