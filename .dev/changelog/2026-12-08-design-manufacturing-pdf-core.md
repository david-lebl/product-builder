# 2026-12-08 — Design Studio Persistence, Background Asset Sync & Multi-RIP Manufacturing PDF Core (Part 1)

**PR:** feat/design-print-pdf-core
**Author:** Antigravity
**Type:** feature

## Summary

Implemented **Part 1** of the manufacturing-ready PDF pipeline for Design Studio: end-to-end backend design persistence unified on `Shopper` (`Guest | Customer`), non-blocking background upload of used photos with SHA-256 deduplication, immutable order-time design snapshots, multi-RIP manufacturing PDF profile modeling and generation (`DesignProductionService` + `PdfRenderer` port + `StubPdfRenderer`), strict customer vs. staff access isolation, and Backoffice multi-RIP generation & PDF download UI.

Part 2 will drop in the real JVM print-PDF rendering engine (Chromium → Ghostscript PDF/X-4 CMYK → PDFBox spot-color cut/white layers & split packaging) behind the `PdfRenderer` port without changing core, HTTP APIs, DB schema, or UI.

## Changes Made

### Shared, Platform & Artwork
- `backend/shared/src/main/scala/mpbuilder/shared/Ids.scala`: added cross-context `DesignSnapshotId`.
- `backend/platform/src/main/scala/mpbuilder/platform/db/SqlColumns.scala`: added SQL column codecs for `DesignId` and `DesignSnapshotId`.
- `backend/api-kernel/src/main/scala/mpbuilder/api/ApiKernelModels.scala`: mapped `AccessDenied` → 403 and `NotEditable` / `PendingAssetUploads` → 409.
- `backend/artwork/01-c-core/.../{ArtworkApi,ArtworkCore}.scala` & `02-o-db`: added `ArtworkSource` (`CustomerUpload | DesignStudio(designId, snapshotId)`), `UploadPurpose.DesignAsset`, `claimDesignAssetUpload` (SHA-256 dedup), and `attachDesignSnapshot`; updated `V1__artwork.sql` & `PostgresArtworkRepository`.

### Design Bounded Context (`backend/design/01-c-core` & `02-o-db`)
- `backend/design/01-c-core/src/main/scala/mpbuilder/design/ProductionModel.scala`: added `DesignAssetArea` (`designs/`), `ProductionArea` (`production/`), `ProductionProfile` / `ProductionProfiles` (code-defined presets: `GenericPressPdfX4`, `MimakiRasterLink`, `SummaGoSignCombined`, `SummaGoSignSplit`, `RolandVersaWorks`, `OnyxCaldera` + `recommendFor`), extensible `CutRole` & `SpecialInkRole`, `ProductionOutput`, `PdfRenderer` outbound port, and `StubPdfRenderer`.
- `backend/design/01-c-core/src/main/scala/mpbuilder/design/{DesignApi,core/DesignCore}.scala`: unified ownership on `Shopper`, added guest→customer `transferDesigns`, per-owner asset dedup/registration/streaming (`checkAssets`, `registerAsset`, `getAsset`, `openAsset`), immutable `createSnapshot` (with pending `DeviceOnly` photo guard), and `DesignProductionService` (`listProfiles`, `listOutputsForOrder`, `generate`, `openFile`).
- `backend/design/02-o-db`: created `V1__design.sql` (`design` schema: `projects`, `assets`, `owner_assets`, `snapshots`, `production_outputs`, `production_output_files`), `PostgresDesignRepositories`, `DesignDb`, and `DesignRepositoryContractSpec`.
- `backend/json/src/main/scala/mpbuilder/json/{SharedCodecs,ArtworkCodecs,DesignCodecs}.scala`: added codecs for all new types.

### Facades, Security, HTTP APIs & Runtime Wiring
- `backend/storefront`: wired `DesignService` + `DesignProductionService`; guest→customer design & asset transfer on login; Design Studio CRUD/asset endpoints; `designId` verification on `uploadDraftArtwork`; checkout pre-validation for pending `DeviceOnly` assets + immutable `DesignSnapshot` creation + auto-triggered default manufacturing PDF generation (best-effort). **Zero manufacturing PDF endpoints on storefront.**
- `backend/backoffice`: added staff-only `listProductionProfiles`, `listOrderDesignSnapshots`, `listOrderProductionOutputs`, `generateProductionPdf`, and `downloadProductionFile`.
- `backend/app-server/src/main/scala/mpbuilder/app/http/SystemRoutes.scala`: blocked `designs/` (`DesignAssetArea`) and `production/` (`ProductionArea`) on unauthenticated `/api/v1/blobs/<key>`.
- `backend/storefront/01-i-http-api`, `02-i-http`, `backend/backoffice/01-i-http-api`, `02-i-http`, `backend/app`, `backend/sample`, `modules/ui-http-client`: added all HTTP routes, binary download transport (`getBytes`/`callBytes`), and runtime wiring.
- `backend/app-server/src/test/scala/mpbuilder/app/DesignProductionRoutesSpec.scala`: full HTTP E2E spec covering guest design + SHA-256 asset dedup + login transfer + checkout pending-photo 409 guard + checkout auto-PDF + public blob 404 isolation + customer 403 / anon 401 isolation on admin PDF download + Backoffice GoSign Split Print+Cut generation & download.

### Design Studio & Backoffice UI
- `modules/ui-editor-core` & `modules/ui-editor`: switched ownership to `Shopper`, added `DesignSync`, `AssetUploader`, `PreviewRasterizer`, non-blocking background upload queue for **used** photos (SHA-256 batch dedup, concurrency 2, mutex-serialized, final-step confirm gate), cross-device remote asset fetch, and shared `localStorage["mpbuilder.session"]`. Removed customer `sticker-cutcontour.svg` / vector SVG downloads; replaced with a simple low-resolution PNG preview download (max 960 px, no watermark).
- `modules/ui-core` & `modules/ui`: forwarded `api` query param to Design Studio iframe, wired `designId` into `ArtworkUploadPayload` when server-synced (preserving static demo fallback), and detected PNG vs. SVG proof bytes in `DesignArtwork.proofFile`.
- `modules/ui-admin-core`, `modules/ui-admin`, `modules/ui-browser`: added authenticated `BrowserGlue.triggerBinaryDownload` and Backoffice `OrderDetailView` Manufacturing PDF (RIP) panel (recommended RIP profile selector, Generate button, output history/status, staff-only Download buttons for Combined / Print / Cut) with complete EN & CS translations and `BackofficeUiSpec` coverage.

## Decisions & Rationale

- **Shopper-unified ownership**: Reused `Shopper` (`Guest | Customer`) from `shared` rather than keeping a separate `DesignOwner` enum, aligning designs with carts and draft artworks and enabling seamless guest→customer transfer on sign-in.
- **Per-owner asset privacy with physical dedup**: `checkAssets` checks `design.owner_assets` scoped to the caller (preventing cross-user SHA-256 existence oracles) while `BlobStorage` deduplicates raw bytes under `designs/assets/<sha256>`.
- **Customer download isolation**: Customers can only download a rasterized low-res PNG preview (no watermark, no CutContour vectors, no print PDFs). All `designs/` and `production/` blobs are blocked on public `/api/v1/blobs/`, and manufacturing PDFs are exclusively served via staff-authenticated Backoffice routes.
- **Code-defined multi-RIP presets**: `ProductionProfiles` ships 6 built-in presets (`GenericPressPdfX4`, `MimakiRasterLink`, `SummaGoSignCombined`, `SummaGoSignSplit`, `RolandVersaWorks`, `OnyxCaldera`) with extensible `CutRole` and `SpecialInkRole` enums, auto-selected at checkout via `recommendFor(doc)` and freely re-targeted in Backoffice.

## Follow-up Items

- [ ] **Part 2**: Implement real JVM `PdfRenderer` adapter (`backend/design/02-o-pdf`) using headless Chromium → Ghostscript (PDF/X-4 CMYK ICC) → PDFBox (spot-color `CutContour` / `PerfCutContour` / `RDG_WHITE` / OCG layers, crop/reg marks, combined & split print/cut packaging).
- [ ] Optional: Wire async background job queue/retry worker if multi-page photo book PDF rendering exceeds request latency budgets.
