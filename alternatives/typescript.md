# TypeScript Stack (`typescript`)

| | |
|---|---|
| **Branch** | [`typescript`](https://github.com/david-lebl/product-builder/tree/typescript), branched from `zio` @ `d39aca87` |
| **Status** | Alternative: complete except the PDF rendering pipeline (stub), all suites green |
| **PR** | [#339](https://github.com/david-lebl/product-builder/pull/339) (`refactor/typescript-rewrite` → `typescript`) |
| **Library findings** | [findings/typescript-ecosystem-findings.md](findings/typescript-ecosystem-findings.md) |

The only full stack here that is not Scala ([Rust](rust.md) replaces the backend only). Bounded contexts, layering, BFF contracts, URLs, error semantics, EN/CS copy and
look are the same; the code inside is ordinary TypeScript.

## Stack

| Concern | Library |
|---|---|
| Runtime & build | **Node 24** (runs `.ts` directly by type stripping), pnpm workspaces (70 packages), **TypeScript 7** (typecheck only), Vite 8, Biome 2 |
| Domain cores | Plain TypeScript: `Result<A, E>` + `async`/`await`, branded types, `_tag` unions, immutable data. No effect library |
| Schemas & JSON | **Zod 4**: one definition gives the type, the wire/JSONB decoder and the OpenAPI schema; `JSON.stringify` is the encoder |
| Decimals | `decimal.js-light` configured like `MathContext.DECIMAL128` |
| HTTP | **Fastify 5**; one endpoint contract per BFF drives the routes, the typed client and OpenAPI |
| Persistence | PostgreSQL 17 via **postgres.js** tagged templates, plain SQL migrations |
| UI | **SolidJS 1.9** (fine-grained signals), plain CSS strings, Fluent (`@fluent/bundle`) |
| Tests | **Vitest 5**, Testcontainers (PostgreSQL 17), jsdom |

## Missing: print-ready PDFs

The PDF pipeline was deliberately left out. A stub renderer sits behind the `PdfRenderer` port: the queue, profiles and
downloads work, but the files are placeholders. Switching to this stack requires a real renderer first. The server
artifact and image sizes below also benefit from this, because the Scala stacks ship a PDF engine.

## Results

Speed was measured next to `zio` in one session, separate from the 5-way session that covers the other stacks. `zio` was
4–12 % faster here than there, so compare across the two sessions only roughly (see [benchmarks.md](benchmarks.md#7-typescript-stack-measured-next-to-zio)).

| Metric | TypeScript | ZIO + Laminar, same session |
|---|---:|---:|
| `GET /healthz` | 168.3 k req/s (p99 0.37 ms) | 166.6 k req/s (0.39 ms) |
| `GET /storefront/catalog` (~65 KB JSON) | 5.8 k req/s (10.69 ms) | **76.9 k req/s** (1.35 ms) |
| `POST /builder/preset-quote` | 23.0 k req/s (2.67 ms) | **110.2 k req/s** (1.07 ms) |
| 16 MiB upload | **874 MiB/s** | 204 MiB/s |
| Start → first `/healthz` 200 | **0.25–0.48 s** | 2.35–2.44 s |
| RSS idle / after load | **0.18 / 0.14 GB** | 0.37 / 1.48 GB |

- **One process uses one core.** The server is a single Node process on a 12-core host; the JVM stacks use all cores. CPU
  work such as serialising the catalog is therefore **13× slower** and quoting **4.8× slower** per server. Several processes
  behind a load balancer would scale this, but that was not built or measured.
- **Browser bundles:** 4.85 MB raw / **1.33 MB gzip** / 1.08 MB brotli for all six, −62 % gzip vs `ox`, −64 % vs `zio` and
  −82 % vs Kyo.
- **Feedback loop:** typecheck of everything 1.0 s, both web sites built in 2.0 s, server bundle 0.2 s, all tests 15–19 s.
- **Code size:** 67.9 k lines of main code and 22.6 k of tests, vs 75.6 k and 18.8 k on `zio` (which includes about 2.4 k
  lines of PDF code, main and tests).

## Benefits

- One language, one toolchain and one package manager from SQL to CSS. No linker, no cross-compilation.
- Smallest browser bundles, fastest builds, fastest server start and lowest memory of the full stacks. The backend-only
  [Rust](rust.md) server starts faster and uses less memory.
- The same Zod schema checks HTTP bodies, JSONB columns and seed files, so OpenAPI cannot drift from the decoder.
- The largest ecosystem and hiring pool; official SDKs (GCS, Testcontainers) are used directly.

## Costs and risks

- **CPU-bound throughput per process**, see above. A large order import or heavy quoting blocks every other request.
- **Weaker guarantees than Scala 3.** Types are erased and structural. Immutability, exhaustive `switch`, not dropping a
  `Promise` and not comparing decimals with `===` are conventions, partly backed by lint and tests, not by the compiler.
- **No structured concurrency.** Superseded loads and timeouts need `AbortSignal` passed by hand; code that ignores the
  signal keeps running.
- **Dependency surface:** npm has more transitive packages and faster churn than the Maven dependencies of the other stacks.
- **No PDF pipeline** yet.

## How parity was checked

- 391 HTTP exchanges and about 390 type files were recorded from the Scala stack. The branch replays them over real HTTP
  and through every schema: prices, sequential ids, timestamps, statuses and error texts match.
- 3224 Vitest tests. Many are generated from golden files, so the count is **not** comparable with the ~495 Scala cases.
- The production bundles were driven in headless Chrome: guest order with artwork, backoffice, Czech UI, design editor.
- Not done: a pixel comparison with the Scala UI, and GCS storage against a real bucket (a fake server was used).

## Differences visible from outside

- **Unions on the wire** are `{"_tag": "Case", …}`, not `{"Case": {…}}`. Clients and stored JSON are not interchangeable
  with the Scala stacks.
- Malformed-request 400s have the same status and `name`, but other message texts.
- **OpenAPI:** 0.28 MB, 135 operations, 452 component schemas.

## Keeping this stack alive

Changes from `develop` cannot be merged as code: each one has to be ported by hand, then checked with the golden files.
New behaviour needs new golden recordings from a Scala stack, or its own tests. Follow the branch's `AGENTS.md`.
