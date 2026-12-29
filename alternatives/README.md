# Stack Alternatives

The same print-shop platform, implemented on nine stacks. Domain rules, module layering, URLs, features, EN/CS copy and
look are meant to be the same everywhere, so the stacks can be compared on code and on measurements. `develop` runs Kyo;
every other stack lives on its own long-lived branch.

| Stack | Branch | Scope | Missing compared with `develop` |
|---|---|---|---|
| [Kyo](kyo.md) | [`develop`](https://github.com/david-lebl/product-builder/tree/develop) | Full stack, Kyo UI | — |
| [ZIO](zio.md) | [`zio`](https://github.com/david-lebl/product-builder/tree/zio) | Full stack, Laminar | — |
| [cats-effect](cats.md) | [`cats`](https://github.com/david-lebl/product-builder/tree/cats) | Full stack, Laminar | — |
| [Ox](ox.md) | [`ox`](https://github.com/david-lebl/product-builder/tree/ox) | Full stack, Laminar | AI assistant demo; two UI test suites hang |
| [TypeScript](typescript.md) | [`typescript`](https://github.com/david-lebl/product-builder/tree/typescript) | Full stack, SolidJS | PDF rendering (stub) |
| [Rust](rust.md) | [`rust`](https://github.com/david-lebl/product-builder/tree/rust) | Backend only | PDF rendering (stub) |
| [Go](go.md) | [`go`](https://github.com/david-lebl/product-builder/tree/go) | Backend only | PDF rendering (stub) |
| [Scala Native + cats-effect](cats-native.md) | [`cats-native`](https://github.com/david-lebl/product-builder/tree/cats-native) | Backend only | PDF rendering (stub) |
| [Scala Native + Kyo](kyo-native.md) | [`kyo-native`](https://github.com/david-lebl/product-builder/tree/kyo-native) | Backend only | PDF rendering, SMTP and GCS (stubs) |

"Backend only" stacks serve the unchanged Scala.js frontend of the branch they come from.

## Results

All servers were measured on 2026-12-29, one after the other, on the same machine with the same tools; the bundles of
Kyo, Ox and TypeScript are from 2026-12-26. Best value per column in bold.
[benchmarks.md](benchmarks.md) has latency, CPU, build times, caveats and the commands.

| Stack | Catalog, 65 KB JSON (req/s) | Price quote (req/s) | 16 MiB upload (MiB/s) | Server start | Memory idle / after load (MiB) | Server artifact | Browser bundles (gzip) |
|---|---:|---:|---:|---:|---:|---:|---:|
| Kyo | 36.5 k | 87.8 k | 78 | 1.8 s | 956 / 2 786 | 125 MB jar | 7.36 MB |
| ZIO | 74.0 k | 83.2 k | 196 | 2.5 s | 369 / 1 548 | 117 MB jar | 4.12 MB |
| cats-effect | 39.9 k | 65.5 k | 197 | 2.4 s | 374 / 1 681 | 147 MB jar | 4.38 MB |
| Ox | 42.2 k | 88.4 k | 199 | 3.1 s | 561 / 1 751 | 151 MB jar | 3.51 MB |
| TypeScript | 5.9 k | 22.3 k | **886** | 0.4 s | 180 / 277 | 4.7 MB + Node | **1.33 MB** |
| Rust | **87.6 k** | **125.8 k** | 323 | **< 0.1 s** | **16 / 23** | 34 MB binary | — |
| Go | 45.7 k | 117.1 k | 865 | **< 0.1 s** | 23 / 128 | 18 MB binary | — |
| cats-native | 6.3 k | 32.9 k | 204 | **< 0.1 s** | 28 / 215 | 45 MB binary | — |
| kyo-native | 3.1 k | 10.3 k | 63 \* | 0.9 s | 1 122 / 9 685 | 90 MB binary | — |

\* Only one of three rounds finished; the others got no answer within 60 s.

## Which stack for what

- **Rust** is the fastest server and uses the least memory by a wide margin. The price is a second language: the browser
  demo and the frontend still need the Scala domain code.
- **Go** is the simplest way to a small, fast server: close to Rust on quotes, memory and start, with a build of seconds and
  almost no libraries. It serves large JSON at half of Rust's rate, checks less at compile time, and is a second language
  too.
- **ZIO** is the strongest full stack on the JVM: more than twice Kyo's catalog throughput, lowest JVM memory, little
  more than half of Kyo's bundle size.
- **Ox** matches Kyo and ZIO on quotes with plain direct-style code and has the smallest Scala bundles. It is the least
  finished full stack.
- **Kyo** has one effect system from UI to database and the shortest Scala test run, without Node. It pays with the
  largest bundles, slow uploads and the highest idle memory of the JVM stacks.
- **cats-effect** has the most established libraries and one endpoint definition for server, OpenAPI and client. With
  jsoniter-scala ([#380](https://github.com/david-lebl/product-builder/pull/380)) it is level with Kyo on the catalog; on
  quotes it is the slowest JVM stack.
- **TypeScript** has by far the smallest bundles and the fastest feedback loop. One Node process uses one CPU core, so
  CPU-heavy requests are slow, and it still needs a PDF renderer.
- **cats-native** starts instantly and idles at 28 MiB while sharing all domain code with the Scala frontend. It serves half
  the quotes of `cats` and a sixth of its catalog requests.
- **kyo-native** needed almost no code changes, but garbage collection pauses of several seconds and unbounded memory
  growth make it unusable under load today.

## Library findings

Bugs, footguns and gaps found along the way, written as input for upstream issues: [findings/](findings/README.md).

## Rules

- **Same platform, different toolkit.** A stack may change libraries, not behaviour. Deviations are listed on its page.
- **Done means green:** all tests, the layering check, formatting and all browser bundles pass on the branch.
- **One branch per stack**, with its own `AGENTS.md`. Work targets that branch, never `develop`.
- **Syncing:** Scala branches merge `develop` in; `rust`, `go` and `typescript` port changes by hand and check them against
  golden files recorded from a Scala stack.
- **This folder on `develop` is the only maintained copy** of these pages. Copies on the stack branches are outdated.
- **Re-measure all stacks together** when updating results. Numbers from different sessions are not comparable: even a
  JDK patch release moved one result by 28 % ([details](benchmarks.md#sensitivity-to-the-jdk-build)).
