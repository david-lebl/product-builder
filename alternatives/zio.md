# ZIO + Laminar (`zio`)

| | |
|---|---|
| **Branch** | [`zio`](https://github.com/david-lebl/product-builder/tree/zio) |
| **Scope** | Full stack, feature-complete |
| **Pull requests** | [#306](https://github.com/david-lebl/product-builder/pull/306) backend, [#307](https://github.com/david-lebl/product-builder/pull/307) JSON, [#322](https://github.com/david-lebl/product-builder/pull/322) UI |
| **Findings** | [ZIO](findings/zio-ecosystem-findings.md), [Laminar](findings/laminar-ecosystem-findings.md) |

## Stack

| Concern | Library |
|---|---|
| Effects | ZIO 2.1: `IO[E, A]`, `Ref`, `Scope`; validation from `zio-prelude` |
| JSON | jsoniter-scala; `zio-schema` on the JVM only, for OpenAPI |
| Database | Magnum 2 over JDBC and HikariCP |
| HTTP | `zio-http` 3.12 Endpoint API; hand-written `fetch` client in the browser |
| UI | Laminar 17, plain CSS strings, own Fluent parser, 308 lines of bridge code in `ui/kit` |
| Tests | ZIO Test on JVM and JavaScript, Testcontainers, UI tests on Node + jsdom |

## Strengths

- Highest catalog throughput of the JVM stacks, more than twice Kyo's, and the lowest JVM memory.
- Fastest clean server build and smallest jar of the JVM stacks.
- Browser bundles little more than half the size of Kyo's.
- Laminar updates only the DOM nodes that change, so there is no shared event queue and no lost focus or selection. UI
  tests run the real JavaScript build.

## Weaknesses

- Every wire type is described twice on the JVM, as a jsoniter codec and as a `zio-schema`. Two contract tests keep them
  in step.
- The browser HTTP client repeats paths and methods by hand.
- UI tests need Node and `npm ci`; CSS typos are not caught by the compiler.
- Quote throughput depends strongly on the JDK build ([benchmarks](benchmarks.md#sensitivity-to-the-jdk-build)).

## Differences visible from outside

- Enums without fields are JSON strings (`"CZK"`, on Kyo `{"CZK":{}}`) and absent fields are omitted. Recreate local
  databases when switching from Kyo.
- Uploads over the limit answer `413` (Kyo: `417`). Malformed request bodies use zio-http's own error format.
- OpenAPI lists 133 operations; the raw file downloads are served but not listed.

## Maintenance

Merge `develop` into `zio` and port new code following the branch's `AGENTS.md`.
