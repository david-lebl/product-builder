# TypeScript Ecosystem Findings

Found while porting the platform to Node 24, TypeScript 7, Zod 4, Fastify 5, SolidJS 1.9, Vite 8, Vitest 5 and pnpm 12
(branch [`typescript`](../typescript.md), PR [#339](https://github.com/david-lebl/product-builder/pull/339)). None of
these was checked against the projects' issue trackers yet, so search there before reporting one.

---

## 1. A refused streaming upload stalls the connection (Fastify / Node HTTP) (`Footgun`)

- **Impact:** High. After an upload was refused (401, 409, …) without reading its body, the next request on the same
  keep-alive connection waited until the 72 s keep-alive timeout.
- **Cause:** a route that takes the raw body stream owns it. If the handler answers early, the rest of the body stays in
  the socket in front of the next request.
- **Workaround:** drain what is left once the answer is sent: `reply.raw.once('finish', () => req.raw.resume())`
  (`modules/api-kernel/src/server/routes.ts`).
- **Suggestion:** Fastify's docs on custom content type parsers could show this next to the streaming example.

## 2. 413 answers can be lost as a connection reset (Fastify) (`Footgun`)

- **Impact:** Medium. A body over `bodyLimit` sent without `Content-Length` sometimes ended in a reset instead of the 413,
  because the connection was closed while the client was still sending.
- **Workaround:** remove the `connection` header in the error handler and drain the body, bounded by `requestTimeout`
  (`apps/server/core/src/api-server.ts`).

## 3. Serialising large JSON occupies the only thread (Node) (`Perf`)

- **Impact:** High for read-heavy endpoints. `JSON.stringify` of the ~65 KB catalog limits one process to 5.8 k req/s;
  `zio` with jsoniter-scala on 12 cores reaches 74.4 k on the same host.
- **Options, not implemented:** cache the serialised catalog until it changes, or run several processes.

## 4. Zod schemas already have `.parse` (Zod 4) (`DX`)

- **Impact:** Low. With "a type and its schema share one name", domain functions become extra properties of the schema. A
  domain `parse(string)` would overwrite Zod's own, so `PartNumber.parse` became `fromString` and `DesignColor.parse`
  became `of`.

## 5. Inferred schema types do not survive circular imports (TypeScript + Zod) (`Footgun`)

- **Impact:** Medium. Two files whose schemas use each other fail with circular inference errors, although each type is
  simple.
- **Workaround:** move the shared primitive to its own file (`media-type.ts` was split out of `file-format.ts`).

## 6. `===` on decimals compiles (decimal.js-light) (`Footgun`)

- **Impact:** High where money is involved. `===` between two decimals compares references and TypeScript accepts it.
- **Workaround:** `a.eq(b)`, or the shared `deepEqual` for structures; written down in `AGENTS.md`. A lint rule would be
  better.

## 7. Superseded async loads are not interrupted (SolidJS / promises) (`Gap`)

- **Impact:** Medium. Effect fibers are cancelled; a promise keeps running and may write old data over new.
- **Workaround:** `Loaders` in `ui/kit` (219 lines) passes an `AbortSignal` plus `wait` / `publish` helpers that drop
  stale results.

## 8. Solid must be a root dependency under strict pnpm (Vite + vite-plugin-solid) (`DX`)

- **Impact:** Low. Vite's dev server could not pre-bundle `solid-js` when only the workspace packages declared it.
- **Workaround:** also list it in the root `package.json`.

## 9. pnpm fails the install on unapproved build scripts (pnpm 12) (`DX`)

- **Impact:** Low. Optional native add-ons of Testcontainers' SSH support end in `ERR_PNPM_IGNORED_BUILDS`.
- **Workaround:** `ignoredBuiltDependencies` and `strictDepBuilds: false` in `pnpm-workspace.yaml`.

## 10. GCS rewrites may drop the new content type (`@google-cloud/storage` 9.1) (`Bug`, unconfirmed)

- **Impact:** Low here. From reading the client's code: when a copy needs several rewrite calls, the `contentType` option
  is not sent again. We believe this only happens across locations or storage classes and have not reproduced it.

---

## What worked well

- **Node running `.ts` directly**: no build step for the server, scripts or tests. The price is erasable syntax only (no
  enums, namespaces or parameter properties).
- **TypeScript 7**: both projects, tests included, typecheck in about 1 s.
- **One Zod definition** for type, decoder and OpenAPI removed a whole layer of codecs.
- **SolidJS** matched the existing Laminar state classes closely: signals map to signals and components run once.
- **Golden files recorded from another stack** were the best porting tool: they settled field names, enum spellings,
  rounding and error texts without discussion.
