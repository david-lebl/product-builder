# 2026-12-09 — Manufacturing-Ready PDF Generator (Phase 2: Chromium → Ghostscript → PDFBox)

**PR:** feat/design-pdf-phase2-renderer
**Author:** Antigravity
**Type:** feature

## Summary

Implemented **Phase 2** of the Design Studio manufacturing PDF pipeline: a real 3-stage JVM PDF generator (`backend/design/02-o-pdf`) built over reusable PDF/Chromium/Ghostscript infrastructure in `backend/platform` (`mpbuilder.platform.pdf`), producing RIP-ready PDF/X-4 files with exact page boxes, `/Separation` spot cut contours and white underprint plates, PDF OCG layers, `OP=true / OPM=1` overprint, press marks, and Combined or Split Print+Cut packaging.

## Changes Made

### Pure Geometry (`backend/design/01-c-core`)
- `backend/design/01-c-core/src/main/scala/mpbuilder/design/CutGeometry.scala`: added `insetPath` / `insetContour` (winding-aware miter-clamped inward polygon offset for White/special-ink underprint choke) + unit tests in `DesignCoreSpec`.

### Platform PDF Infrastructure (`backend/platform`)
- `build.mill` & `backend/package.mill`: added `org.apache.pdfbox:pdfbox:3.0.4` (`pdfDeps`) to `backend.platform` and registered `backend.design.02-o-pdf` (wired into `backend.app` / `backend.app-dev`).
- `backend/platform/src/main/scala/mpbuilder/platform/pdf/PdfPlatformModels.scala`: `PdfStage`, `PdfError`, `PdfEngineMode` (`Auto | Chromium | JvmOnly | Stub`), `PdfRendererConfig`, `HtmlToPdfRenderer`, `CmykPdfConverter`, and timeout-guarded `ProcessRunner`.
- `backend/platform/src/main/scala/mpbuilder/platform/pdf/ChromiumProcessPrinter.scala`: Stage 1 headless Chrome/Chromium `--headless=new --print-to-pdf` adapter with binary auto-detection and isolated temp profile cleanup.
- `backend/platform/src/main/scala/mpbuilder/platform/pdf/GhostscriptProcessConverter.scala`: Stage 2 Ghostscript (`gs`) CMYK/ICC converter (`-dSAFER`, `-dBlackTextPreserve=true`, lossless `/FlateEncode` images, FOGRA51/FOGRA39/SWOP ICC lookup).
- `backend/platform/src/main/scala/mpbuilder/platform/pdf/PdfBoxPrimitives.scala`: Apache PDFBox 3.x helpers for `/Separation` spot color spaces (Type 2 CMYK tint transforms), `/Separation /All` registration color, `PDExtendedGraphicsState` overprint (`OP=true, op=true, OPM=1`), OCG PDF layers, Form XObject page shifting for press marks, crop/bleed/registration marks + page slug, and PDF/X-4 XMP & OutputIntent metadata.
- `backend/platform/src/test/scala/mpbuilder/platform/PdfPlatformSpec.scala`: PDFBox round-trip assertions.

### Design PDF Adapter (`backend/design/02-o-pdf`)
- `DesignHtmlComposer.scala`: composes multi-page print HTML from `DesignSnapshot` via `DesignSvg.renderPage(..., RenderMode.Print, includeCutLines = false)` with materialized full-res asset files and local `@font-face` support.
- `PureJvmArtworkRenderer.scala`: zero-Chromium pure-JVM PDFBox vector/image fallback renderer (backgrounds, solid cut borders, embedded PNG/JPEG originals with exact crop placement, shapes, text, calendars).
- `VectorCutAndSpotStamper.scala`: Stage 3 Apache PDFBox post-processor stamping exact `MediaBox` / `BleedBox` / `TrimBox`, RIP-mapped `/Separation` spot cut contours (`CutContour`, `CutContourThru`, `Kiss-cut`, `Thru-cut`, `PerfCutContour`, etc.) in named OCG layers with overprint, choked White underprint (`White`, `RDG_WHITE`, `Spot1`), press marks, PDF/X-4 metadata, and all 4 `OutputPackaging` modes (`CombinedPdf`, `SeparatePrintAndCut`, `PrintOnly`, `CutOnly`).
- `ProductionPdfRenderer.scala`: implements `mpbuilder.design.PdfRenderer` orchestrating Stage 1 → Stage 2 → Stage 3 with strict temp-dir cleanup.
- `ProductionPdfRendererSpec.scala`: deep PDFBox verification across Mimaki RasterLink, Summa GoSign Split (1:1 box-matched Print + Cut with zero cut spots on Print), Roland VersaWorks (`PerfCutContour` + choked `RDG_WHITE`), GenericPressPdfX4 (multi-page + crop marks), embedded `BlobStorage` photos, Stage 2→3 ordering & `requireGhostscript` handling, plus a real headless Chrome + PDFBox end-to-end test.

### App Configuration, Runtime Wiring & Docker
- `backend/app/src/main/scala/mpbuilder/app/{ConfigReaders,ProdConfig,PostgresRuntime}.scala` & `ConfigReadersSpec.scala`: added `ConfigReaders.pdf` (`PDF_RENDERER`, `CHROME_BIN`, `GS_BIN`, `PDF_ICC_DIR`, `PDF_FONTS_DIR`, `PDF_REQUIRE_GHOSTSCRIPT`, `PDF_ALLOW_REMOTE_FONTS`, `PDF_TIMEOUT_SECONDS`) and wired `ProductionPdfRenderer` into `PostgresRuntime`.
- `backend/app-dev/src/main/scala/mpbuilder/app/dev/{DevConfig,DevRuntime}.scala` & `SampleShowcaseRuntime.scala`: wired `ProductionPdfRenderer` into `MemoryMain` & `DevPostgresMain` (keeping `StubPdfRenderer` default for static browser demo).
- `deploy/Dockerfile.backend`: added `ARG INSTALL_PDF_TOOLS=true` installing `ghostscript`, `chromium`, and base print fonts for production containers.
- **Fix (staging):** the runtime image is now `debian:trixie-slim` with the Temurin 25 JRE copied from `eclipse-temurin:25-jre`. On the previous Ubuntu 24.04 base, `chromium` / `chromium-browser` are snap-only stubs (snaps cannot run in containers), so every Stage 1 render failed with “requires the chromium snap to be installed”. Debian ships a real `chromium` for amd64 and arm64; the build now runs `chromium --version` and `gs --version` to fail fast.
- **Fix:** `ChromiumProcessPrinter` auto-detection (`ProcessRunner.findWorkingExecutable`) now runs each candidate's `--version` once and accepts only a real `Chrome/Chromium <major>.<minor>` answer, so placeholder binaries count as not installed and `PDF_RENDERER=auto` falls back to `PureJvmArtworkRenderer`. An explicit `CHROME_BIN` is still used as is.

## Decisions & Rationale

- **Stage 3 strictly after Stage 2**: Ghostscript converts artwork RGB → press DeviceCMYK first; PDFBox then stamps `/Separation` spot cut lines, White underprint, and `OP=true, op=true, OPM=1` overprint so RIP spot colors are never flattened into process CMYK.
- **Auto mode with pure-JVM fallback**: `PdfEngineMode.Auto` uses headless Chrome/Chromium when installed (pixel-exact `<foreignObject>` layout) and falls back cleanly to `PureJvmArtworkRenderer` on minimal hosts; `PdfEngineMode.Chromium` and `PDF_REQUIRE_GHOSTSCRIPT=true` enforce strict press parity in production.
- **Zero browser overhead for CutOnly**: `OutputPackaging.CutOnly` skips Stage 1 & Stage 2 completely and generates the vector cut PDF directly in PDFBox.

## Follow-up Items

- [ ] Bundle OFL `.ttf` font files from `FontCatalog` + ICC profiles (`PSOcoated_v3.icc`, `ISOcoated_v2_eci.icc`) into production image / `PDF_FONTS_DIR` & `PDF_ICC_DIR`.
- [ ] Optional: add veraPDF CLI conformance check in CI once ICC profiles are bundled.
