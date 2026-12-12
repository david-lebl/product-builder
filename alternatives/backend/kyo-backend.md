# Kyo Backend (`kyo-backend`)

| | |
|---|---|
| **Branch** | [`kyo-backend`](https://github.com/david-lebl/product-builder/tree/kyo-backend), created from `develop` @ `6024fb4a` (2026-12-10) |
| **Status** | **The backend on `develop`**: the reference every alternative is compared with |
| **History** | Rewritten from ZIO / Tapir / Magnum / jsoniter onto Kyo in [#159](https://github.com/david-lebl/product-builder/pull/159) ([changelog](../../docs/changelog/2026-11-24-kyo-backend-rewrite.md)) |
| **Library findings** | [findings/kyo-ecosystem-findings.md](../findings/kyo-ecosystem-findings.md) (30 entries) |

## Stack

Everything is Kyo `1.0.0-RC7`, frontend and backend alike:

| Concern | Library |
|---|---|
| Effects | `kyo-core`, `kyo-combinators`: `A < (Async & Abort[E])`, `AtomicRef`, `Clock` |
| Validation | own `mpbuilder.shared.Validation` / `NonEmptyChunk` |
| JSON | `kyo-schema` (+ `kyo-schema-json`) |
| Persistence | `kyo-sql-postgres`: native PostgreSQL wire driver + pool, own `Migrations` runner |
| HTTP | `kyo-http`: typed routes, server, generated OpenAPI, JVM client; `fetch` in the browser |
| Tests | `kyo-test`, `kyo-pod` throwaway PostgreSQL containers |
| UI | `kyo-ui`, `kyo-i18n` (the facades are Kyo too, so no bridge); other UI stacks: [../ui/](../ui/README.md) |

## Strengths

- **One effect system end to end**: the UI calls the facades directly, with no interop layer.
- **Fastest framework path and start-up**: `/healthz` 121 k requests/s (8 % above zio-http) and the server answers
  0.7 s sooner. Quotes 78 k/s, catalog 32 k/s ([benchmarks](benchmarks.md)); against cats-effect (circe) the catalog
  is 1.8× and quotes 1.4× faster (session 3).
- **Fastest test run**: 23 s for 487 tests (no Testcontainers start-up).

## Weaknesses

- **Memory**: 1.6–2.1 GB resident after the load runs vs 0.9–1.3 GB for ZIO; about 1 GB idle vs 0.36–0.37 GB for ZIO
  and cats-effect.
- **Uploads**: 84–88 MiB/s vs 205 MiB/s (ZIO) and 220 MiB/s (cats-effect).
- **OpenAPI**: 32.8 MB, every schema inlined (kyo-http emits no `components`).
- **Pre-1.0 ecosystem**: the findings document lists bugs and gaps in kyo-test, kyo-http, kyo-schema and kyo-ui,
  plus two footguns where effects compile but never run (#2, #22), and no kyo-cats for RC7 (#29).
- **Wire format**: kyo-schema wraps every enum case (`{"CZK":{}}` rather than `"CZK"`).

## Keeping this alternative alive

While `develop` is on Kyo, `kyo-backend` is a frozen snapshot; `develop` itself is the maintained Kyo backend. If
`develop` moves to another backend, bring `kyo-backend` up to date with the last Kyo `develop` commit first, so the
snapshot keeps every feature built until then. Then update the table in [README.md](README.md).
