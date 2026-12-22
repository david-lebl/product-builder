# 2026-12-22 — TypeScript rewrite

**PR:** see branch `refactor/typescript-rewrite`
**Author:** Claude (agent session)
**Type:** refactor (whole platform)

## Summary

The platform is rewritten from Scala 3 (ZIO + Laminar) in TypeScript: all bounded contexts, both BFFs, the HTTP API, the
servers, the UI libraries, the web bundles, build, CI and deployment. Bounded contexts, layering, BFF contracts, URLs, error
texts, EN/CS copy and look stay the same. Golden files recorded from the Scala stack (`fixtures/golden`) check it.

## Changes Made

- **Stack:** Node 24, pnpm workspaces, TypeScript 7 (type check only), Vite 8, Vitest 5, Biome 2; Fastify 5, postgres.js with
  PostgreSQL 17, Zod 4, `decimal.js-light`; SolidJS 1.9 with Fluent.
- **Layout:** the same four layers (`platform`, `modules/<context>`, `ui`, `apps`); every folder with a `package.json` is a package
  `@mpb/<name>`. `pnpm verify-deps` replaces the Mill dependency check.
- **Persistence:** migrations and table layout are defined by this branch's SQL scripts; there is no migration from a Scala
  stack's database.
- **Build and deployment:** `pnpm build:server` (one bundled file), `pnpm build:web`, Node image instead of a JVM one.
- **Docs:** rewritten for this stack. `alternatives/` now only points to the comparison on `develop`.

## Key Decisions & Rationale

- **`Result` + `async`/`await`, no effect library.** Expected failures are `_tag` unions in a `Result`; bugs and outages throw.
  Plain promises keep the code readable for any TypeScript developer and stack traces short.
- **A Zod schema is the single source** of a type, its wire and JSONB decoder and its OpenAPI schema. Domain values are plain
  JSON-able objects, so `JSON.stringify` is the encoder.
- **One endpoint contract** (`StorefrontApi`, `BackofficeApi`) types the server routes, the browser client and the OpenAPI document.
- **SolidJS 1.9:** fine-grained signals fit the existing state classes, and components run once.
- **Node runs the `.ts` sources directly:** no compile step in development or tests; only erasable syntax is allowed.

## Deliberate differences

- **No print-ready PDFs.** The PDF pipeline is only a stub renderer behind the `PdfRenderer` port (`modules/design/02-o-pdf`); profiles,
  queue and downloads work, the files are placeholders.
- **Union wire format** is `{ "_tag": "Case", … }`. Clients and stored JSON of the Scala stacks are not compatible.

## Follow-ups

- A real engine behind `PdfRenderer`.

Benchmarks and the comparison with the other stacks are maintained in `alternatives/` on `develop`.
