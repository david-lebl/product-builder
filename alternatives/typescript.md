# TypeScript (`typescript`)

| | |
|---|---|
| **Branch** | [`typescript`](https://github.com/david-lebl/product-builder/tree/typescript), ported from `zio` |
| **Scope** | Full stack, without PDF rendering |
| **Pull requests** | [#339](https://github.com/david-lebl/product-builder/pull/339) |
| **Findings** | [TypeScript](findings/typescript-ecosystem-findings.md) |

## Stack

| Concern | Library |
|---|---|
| Runtime and build | Node 24 running `.ts` files directly, pnpm workspaces, TypeScript 7 for type checking, Vite 8, Biome |
| Domain | Plain `async`/`await` and `Result<A, E>`, branded types, no effect library |
| Schemas and JSON | Zod 4: one definition for type, decoder and OpenAPI |
| Database | postgres.js, plain SQL migrations |
| HTTP | Fastify 5; one endpoint contract drives routes, client and OpenAPI |
| UI | SolidJS 1.9, plain CSS strings, Fluent |
| Tests | Vitest 5, Testcontainers, jsdom |

## Strengths

- Smallest browser bundles: 62 % below the smallest Scala stack.
- Fastest feedback: about a second to type-check everything, two seconds to build both web sites.
- One language and one toolchain, no linker, no cross-compilation.
- Fastest uploads, and the quickest start and lowest memory of the full stacks.
- The largest ecosystem and hiring pool.

## Weaknesses

- One process uses one CPU core. Catalog requests are 13 times and quotes 4 times slower than on `zio`, and heavy work
  blocks every other request. Running several processes was not built or measured.
- PDF rendering is a stub; print files are placeholders. Adopting this stack needs a real renderer first.
- Weaker guarantees than Scala: immutability, handled promises and comparing decimals correctly rest on conventions, lint and tests.
- Cancelling outdated work means passing an `AbortSignal` by hand.
- More transitive packages and faster churn.

## Differences visible from outside

- Unions are `{"_tag": "Case", …}` instead of `{"Case": {…}}`: clients and stored JSON are not interchangeable with the
  Scala stacks.
- Malformed requests get the same status and error name, but different message texts.

## Parity

391 HTTP exchanges and about 390 type fixtures recorded from the Scala stack are replayed in the tests; prices, ids,
statuses and error texts match. Not checked: a pixel comparison of the UI, and storage in a real GCS bucket.

## Maintenance

Port changes from `develop` by hand, then check them against the golden files. New behaviour needs new recordings from a
Scala stack.
