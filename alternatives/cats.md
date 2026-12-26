# cats-effect + Laminar (`cats`)

| | |
|---|---|
| **Branch** | [`cats`](https://github.com/david-lebl/product-builder/tree/cats) |
| **Scope** | Full stack, feature-complete |
| **Pull requests** | [#314](https://github.com/david-lebl/product-builder/pull/314) backend, [#319](https://github.com/david-lebl/product-builder/pull/319) UI, [#321](https://github.com/david-lebl/product-builder/pull/321) shared endpoints |
| **Findings** | [Typelevel](findings/typelevel-ecosystem-findings.md), [Laminar](findings/laminar-ecosystem-findings.md) |

## Stack

| Concern | Library |
|---|---|
| Effects | cats-effect 3.7: `IO`, `EitherT[IO, E, A]`, `Resource`; fs2 |
| JSON | circe |
| Database | Doobie over JDBC and HikariCP |
| HTTP | Tapir 1.14 endpoints shared by server (http4s Ember), OpenAPI and clients (sttp 4) |
| UI | Laminar 17, plain CSS strings, own Fluent parser |
| Tests | munit on JVM and JavaScript, Testcontainers, UI tests on Node + jsdom |

## Strengths

- The most established libraries of all the Scala stacks.
- One endpoint definition drives the server, a complete OpenAPI document (all 137 operations) and the JVM and browser
  clients, so they cannot drift apart. Route files shrank to about a quarter.
- `Resource` handles every lifetime the same way: server, page, loader and test fixture.
- An effect nested by mistake in a UI handler is a compile error.

## Weaknesses

- circe makes large responses slow: the lowest catalog throughput of the JVM stacks. Encoding responses with jsoniter-scala is
  the obvious fix and has not been done ([#15](findings/typelevel-ecosystem-findings.md)).
- Typed errors through `EitherT` need more syntax than ZIO or Kyo.
- The shared endpoints cost about 70 KB (gzip) per HTTP bundle ([#21](findings/typelevel-ecosystem-findings.md)).
- Ember needs care with early answers to uploads ([#3, #4](findings/typelevel-ecosystem-findings.md)).
- UI tests need Node; CSS typos are not caught by the compiler.

## Differences visible from outside

- Same enum format as Kyo, but absent fields are written as `null`.
- Uploads over the limit answer `413` (Kyo: `417`). Malformed request bodies get a plain-text `400`.
- Recursive types appear as plain objects in OpenAPI.

## Maintenance

Merge `develop` into `cats` and port new code following the branch's `AGENTS.md`. Two traps when porting from Kyo: `map`
does not flatten effects here, and `Ref.modify` takes `(state, result)` where Kyo-style code returns `(result, state)`.
