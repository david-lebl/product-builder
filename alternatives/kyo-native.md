# Scala Native + Kyo (`kyo-native`)

| | |
|---|---|
| **Branch** | [`kyo-native`](https://github.com/david-lebl/product-builder/tree/kyo-native), based on `develop` |
| **Scope** | Backend and UI tests compiled to native binaries; the frontend is the one from `develop` |
| **Not ported** | PDF rendering, SMTP and GCS storage (stubs) |
| **Pull requests** | [#367](https://github.com/david-lebl/product-builder/pull/367), [#368](https://github.com/david-lebl/product-builder/pull/368), [#370](https://github.com/david-lebl/product-builder/pull/370) |
| **Findings** | [Scala Native + Kyo](findings/kyo-native-ecosystem-findings.md), [Kyo](findings/kyo-ecosystem-findings.md) |

## Stack

The same code and the same Kyo 1.0.0-RC7 libraries as [`develop`](kyo.md), compiled with Scala Native 0.5.14
(multithreaded, Immix garbage collector). SQL migrations are embedded in the binary. The build needs clang and OpenSSL.

## Strengths

- Almost no code changes: every Kyo library already ships for Scala Native, so domain, repositories and routes are untouched.
- 139 k requests/s on `/healthz`, close to Kyo on the JVM and more than twice `cats-native`.
- Starts in 0.9 s, half the time of Kyo on the JVM.
- A 90 MB binary, no Java runtime.

## Not usable under load yet

- **Memory grows without limit:** 10–14 GB after the load test ([#3](findings/kyo-native-ecosystem-findings.md)).
- **Pauses of up to 7.2 s** for garbage collection. The catalog reaches 3 k requests/s, against 36 k on the JVM.
- **Uploads hang** after load, and often also on a fresh server ([#4](findings/kyo-native-ecosystem-findings.md)).

## Other weaknesses

- Idles at 1.1 GiB, more than Kyo on the JVM.
- Kyo's macOS networking library was published without its bindings; the branch carries a replacement
  ([#1](findings/kyo-native-ecosystem-findings.md)).
- Every test module is linked into its own binary. The first full test run took about 13 minutes when the branch was
  completed; it was not run again for the current benchmarks.

## Maintenance

Merge `develop` into `kyo-native`. New code must avoid regex lookaheads, `java.text.Normalizer` and
`java.net.http.HttpClient`, which Scala Native does not support.
