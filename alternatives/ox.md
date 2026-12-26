# Ox + Laminar (`ox`)

| | |
|---|---|
| **Branch** | [`ox`](https://github.com/david-lebl/product-builder/tree/ox), started from `zio` |
| **Scope** | Full stack, without the AI assistant demo |
| **Pull requests** | [#333](https://github.com/david-lebl/product-builder/pull/333) |
| **Findings** | [Ox](findings/ox-ecosystem-findings.md), [Laminar](findings/laminar-ecosystem-findings.md) |

## Stack

Plain Scala 3 without an effect library: methods return `A` or `Either[E, A]`.

| Concern | Library |
|---|---|
| Concurrency | Ox 1.1 on JDK virtual threads, server only |
| JSON | jsoniter-scala |
| Database | Magnum 2 over JDBC and HikariCP |
| HTTP | Tapir 1.14 endpoints shared by server (Netty, synchronous), OpenAPI and clients (sttp 4) |
| UI | Laminar 17 with `Future`, plain CSS strings, own Fluent parser |
| Tests | munit on JVM and JavaScript, Testcontainers, UI tests on Node + jsdom |

## Strengths

- Ordinary code: real stack traces, standard debuggers, direct calls to blocking libraries.
- Quote throughput on par with Kyo and ZIO, second-best catalog throughput of the JVM stacks.
- No effect runtime in the browser, which gives the smallest Scala bundles.
- One endpoint definition for server, OpenAPI and clients, as on `cats`, but with fast JSON.

## Open problems

- **The `ui.storefront` and `ui.e2e` test suites hang** right after they start (Node 24 + jsdom, reproduced on its own).
  They had not been run when the branch was completed. The other 444 tests pass.
- **No logging configuration:** the server logs every request at DEBUG unless a `logback.xml` is supplied
  ([#7](findings/ox-ecosystem-findings.md)).
- The AI assistant demo from `develop` is not ported.

## Weaknesses

- Ox runs only on the JVM. The browser goes through separate `Future`-based client traits.
- A running browser request cannot be interrupted; stale results are discarded instead
  ([#6](findings/ox-ecosystem-findings.md)).
- Slowest start, largest jar and second-highest idle memory of the JVM stacks.
- A `NonFatal` handler inside an `either` block swallows its early returns ([#1](findings/ox-ecosystem-findings.md)).
- UI tests need Node; CSS typos are not caught by the compiler.

## Differences visible from outside

Same JSON format as `zio`. OpenAPI lists 135 operations.

## Maintenance

Merge `develop` or `zio` into `ox` and port new code following the branch's `AGENTS.md`.
