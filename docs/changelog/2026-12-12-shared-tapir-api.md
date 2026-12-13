# 2026-12-12 — Shared Tapir API Definitions Between Backend & Frontend

**PR:** follow-up stacked on #319 (`refactor/laminar-cats-effect`)
**Type:** refactoring

## Summary

Extracted all Storefront (56) and Backoffice (77) Tapir endpoint definitions out of the JVM-only route classes into
the cross-compiled `01-i-http-api` modules (`StorefrontEndpoints`, `BackofficeEndpoints`), and rewrote `ui/http-client`
on `tapir-sttp-client4` (`SttpClientInterpreter`) so backend routes, OpenAPI generation, and frontend HTTP clients
(JVM + Scala.js) share a single typed endpoint contract.

## Changes Made

- **Build (`build.mill`, `modules/package.mill`, `modules/{storefront,backoffice}/package.mill`, `ui/package.mill`)** —
  bumped Scala.js `1.22.0` → `1.23.0` (matching `tapir-core_sjs1_3:1.14.2`); added cross-compiled `tapir-core` +
  `tapir-json-circe` to `api-kernel` and `{storefront,backoffice}/01-i-http-api`, and `tapir-sttp-client4` + sttp4
  4.1.3 (`http4s-backend` on JVM, `cats` `FetchCatsBackend` on Scala.js) to `ui/http-client`.
- **`modules/api-kernel`** — added cross-compiled `ApiEndpoints` (`api` base path, `Failure[E]`, `errorOutput[E]`,
  `opaqueCodec`, `enumCodec`, `authorization: EndpointInput[Option[SessionToken]]`, `contentLength`); split
  `ApiSchemas` across `scala-jvm` (full OpenAPI `Schema.derived` givens + `apiErrorSchema`) and `scala-js` (single
  erased `Schema.any[A]` stub so the 270+ OpenAPI derivations never enter the browser bundles); trimmed `ApiServer`
  to JVM-only streaming helpers (`octets`, `consumingBody`).
- **`modules/{storefront,backoffice}/01-i-http-api`** — added `StorefrontEndpoints` and `BackofficeEndpoints`, and
  moved `*ApiSchemas` from `02-i-http` into `01-i-http-api/src/main/scala-jvm` with empty JS stubs.
- **`modules/{storefront,backoffice}/02-i-http`** — `StorefrontRoutes` (773 → 209 lines) and `BackofficeRoutes`
  (934 → 252 lines) now only bind `.serverLogic(...)` to the shared endpoints (attaching streamed `octets` on the
  binary upload/download bases).
- **`ui/http-client`** — replaced hand-rolled `HttpTransport` / `ApiCaller` with `TapirCaller[E]` (over
  `SttpClientInterpreter` + `sttp.client4.Backend[IO]`) and `HttpBackend` (Ember `Http4sBackend` on JVM,
  `FetchCatsBackend` on JS, `HttpBackend.tracked` for `NetworkActivity`). Rewrote `HttpStorefrontFacade`,
  `HttpBackofficeFacade`, and `HttpUploadTransport.begin` to invoke the shared Tapir endpoints directly (binary
  upload parts and downloads add `byteArrayBody` on top of the shared endpoint bases; `BinaryUpload` / XHR stays for
  byte-level upload progress). Added `TapirCallerSpec` (5 contract tests).

## Verification

- `./mill verifyDeps` (105 main modules), `./mill __.compile`, and `./mill __.test` (497 tests, 0 failures) all green.
- `/openapi.json` serves all 137 operations across 120 paths (957 schemas).
- All six `fullLinkJS` bundles link cleanly (total 3.73 MB gzip vs 3.44 MB before — demo bundles unchanged; ~+70 KB
  gzip per HTTP bundle for Tapir + sttp4).
- Live jsdom smoke test booted `apps.web.storefront` and `apps.web.backoffice` (`fullLinkJS`) against `MemoryMain`
  with zero errors and zero missing translation keys.
