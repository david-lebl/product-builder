# Scala Native + cats-effect (`cats-native`)

| | |
|---|---|
| **Branch** | [`cats-native`](https://github.com/david-lebl/product-builder/tree/cats-native), based on `cats` |
| **Scope** | Backend compiled to a native binary, without PDF rendering; the frontend is the one from `cats` |
| **Pull requests** | [#362](https://github.com/david-lebl/product-builder/pull/362), [#363](https://github.com/david-lebl/product-builder/pull/363), [#364](https://github.com/david-lebl/product-builder/pull/364), [#365](https://github.com/david-lebl/product-builder/pull/365) |
| **Findings** | [Scala Native + cats-effect](findings/cats-native-ecosystem-findings.md), [Typelevel](findings/typelevel-ecosystem-findings.md) |

## Stack

Domain code, JSON codecs and Tapir endpoints are the same as on [`cats`](cats.md) before its change to jsoniter-scala. Only the adapters that depended on
JVM libraries changed. They still compile for the JVM too.

| Concern | Library |
|---|---|
| Compiler | Scala Native 0.5.14, multithreaded, Immix garbage collector |
| Database | Skunk 2.0 instead of Doobie and JDBC; migrations embedded in the binary |
| HTTP | http4s Ember; OpenAPI generated on the JVM at build time and embedded |
| Files and mail | fs2 files, GCS over REST, own SMTP client on fs2 |
| C libraries | s2n-tls, OpenSSL, libidn2, utf8proc |

## Strengths

- Starts in under 0.1 s and idles at 28 MiB, close to Rust, without a second language.
- An eighth of the memory of `cats` after load, and the same upload speed.
- A 45 MB binary, no Java runtime.
- No long pauses: the slowest request took under 40 ms, against up to 125 ms on `cats`.

## Weaknesses

- About half the throughput of `cats` on small responses and a sixth on the catalog. It still uses circe, while `cats` moved
  to jsoniter-scala
  ([#7](findings/cats-native-ecosystem-findings.md)).
- PDF rendering is a stub; the renderer needs JVM libraries.
- The build needs clang, four C libraries and still a JVM (`java` on the `PATH`).
- A clean production build can hang in dependency resolution. Resolve dependencies with `./mill -j 1` first
  ([#8](findings/cats-native-ecosystem-findings.md)).

## Parity

All PostgreSQL repository contract suites and the HTTP server tests passed on Scala Native when the branch was completed;
they were not run again for the current benchmarks.

## Maintenance

Merge `cats` into `cats-native`. New code must avoid JVM-only libraries outside the `scala-jvm` folders.
