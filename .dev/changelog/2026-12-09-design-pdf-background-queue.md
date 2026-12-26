# 2026-12-09 — Background Manufacturing PDF Queue & Worker (Off Checkout Path)

**PR:** feat/design-pdf-background-queue
**Author:** Antigravity
**Type:** refactoring

## Summary

Moved automatic manufacturing PDF generation out of the synchronous `StorefrontFacade.submitCheckout` request path into a durable outbox-style queue drained asynchronously by `ProductionPdfDispatcher` (mirroring `NotificationDispatcher`). Checkout now freezes the immutable `DesignSnapshot` and enqueues a `Queued` `ProductionOutput` row in milliseconds, never blocking order confirmation on Chromium/Ghostscript/PDFBox rendering.

## Changes Made

- **Design Core & Persistence (`backend/design/01-c-core`, `02-o-db`, `backend/sample`)**:
  - Persisted `includeWhiteUnderprint` (`include_white_underprint`) and `started_at` on `design.production_outputs`, plus partial queue index `production_outputs_queued_idx` on `status = 'Queued'`.
  - Added `enqueue`, `processQueued`, `recoverStaleGenerating`, and `ProductionDispatchReport` to `DesignProductionService`.
  - Implemented atomic multi-replica-safe `claimQueued` (`UPDATE ... WHERE id IN (... FOR UPDATE SKIP LOCKED LIMIT $limit) RETURNING ...` in PostgreSQL; atomic `AtomicRef.modify` in-memory) and `requeueStaleGenerating` crash recovery.
  - Added `ProductionPdfDispatcher.loop` (recovers stale `Generating` jobs on startup, polls & renders queued jobs every `interval`, logs & persists failures without stopping the worker).
- **Checkout & Runtime Wiring (`backend/storefront`, `backend/app-server`, `backend/app`, `backend/app-dev`, `modules/ui`)**:
  - Switched `StorefrontFacade.submitCheckout` from `productionService.generate` to `productionService.enqueue`.
  - Added `production: DesignProductionService` to `AppRuntime` and started `ProductionPdfDispatcher.loop(rt.production, 1.second)` inside `AppServer.run` (and in `modules/ui/Main.scala` for static browser demo mode).
- **Backoffice UI & Verification (`modules/ui-admin-core`, tests)**:
  - Added a 1-click **Refresh status** (`Obnovit stav`) button in `OrderDetailView` whenever a snapshot has a `Queued` or `Generating` output.
  - Updated `DesignCoreSpec`, `DesignRepositoryContractSpec`, `DesignProductionRoutesSpec`, and `BackofficeUiSpec` to explicitly assert checkout enqueues `Queued` without rendering synchronously and background processing transitions outputs to `Ready`.
