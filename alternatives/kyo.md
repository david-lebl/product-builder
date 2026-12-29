# Kyo (`develop`)

| | |
|---|---|
| **Branch** | [`develop`](https://github.com/david-lebl/product-builder/tree/develop), the current stack and the reference for all others |
| **Scope** | Full stack |
| **Findings** | [Kyo](findings/kyo-ecosystem-findings.md) |

## Stack

Everything runs on Kyo 1.0.0-RC7, backend and frontend.

| Concern | Library |
|---|---|
| Effects | `kyo-core`, `kyo-combinators`: `A < (Async & Abort[E])` |
| JSON | `kyo-schema-json` |
| Database | `kyo-sql-postgres` (native wire driver, no JDBC), own migration runner |
| HTTP | `kyo-http`: typed routes, server, generated OpenAPI, JVM client; hand-written `fetch` client in the browser |
| UI | `kyo-ui` with typed CSS, `kyo-i18n` (Fluent) |
| Tests | `kyo-test`, `kyo-pod` for PostgreSQL containers; UI tests render HTML on the JVM |

## Strengths

- One effect system from the browser to the database, with no bridge code.
- The shortest Scala test run, and no Node installation needed.
- CSS properties and values are checked at compile time.
- Quote throughput on par with ZIO and Ox, and the fastest start of the JVM stacks.

## Weaknesses

- Browser bundles are 1.7 to 2.1 times the size of the Laminar stacks', and linking them takes 2.5 times as long.
- UI code is compiled twice (JVM and JavaScript), so recompiling it is about eight times slower.
- All UI events of a page run on one queue: a handler that waits for the network freezes the page
  ([#23](findings/kyo-ecosystem-findings.md)).
- UI tests on the JVM cannot see bugs that exist only in the browser build ([#28](findings/kyo-ecosystem-findings.md)).
- Highest idle memory of the JVM stacks, slowest uploads of them, and a 32.8 MB OpenAPI document
  ([#6](findings/kyo-ecosystem-findings.md)).
- An effect that is dropped by mistake compiles and never runs ([#2](findings/kyo-ecosystem-findings.md)).
- Pre-1.0 libraries, a small community, and JDK 25 is required.

## Maintenance

If `develop` ever moves to another stack, keep the last Kyo commit on a branch of its own first.
