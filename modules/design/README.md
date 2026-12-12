# `modules/design` — Design Studio & Manufacturing PDF Pipeline

Bounded context for customer-authored print designs (business cards, flyers, posters, postcards, wall/desk calendars, photo books, and die-cut/kiss-cut stickers) and backoffice-only, multi-RIP manufacturing PDF generation.

For historical design rationale and earlier phase breakdowns, see:
- [docs/archive/visual-editor-architecture.md](../../docs/archive/visual-editor-architecture.md)
- [docs/archive/sticker-die-cut-and-pdf.md](../../docs/archive/sticker-die-cut-and-pdf.md)

---

## Module Boundaries

| Module | Platform | Role & Dependencies |
|---|---|---|
| `modules/design/01-c-core` | JVM + JS | Pure domain & ports (`modules/shared` only): `DesignDocument` model, `DesignOps`, `DesignGeometry`, `CutGeometry`, `ContourTracer`, `CalendarMath`, `DesignTemplates`, `FontCatalog`, `Clipart`, `DesignValidation`, `DesignPreflight`, `DesignSvg` renderer, `DesignService`, `DesignProductionService`, multi-RIP `ProductionProfiles`, `PdfRenderer` port (+ `StubPdfRenderer`). |
| `modules/design/02-o-db` | JVM | PostgreSQL `design` schema (`V1__design.sql`: `projects`, `assets`, `owner_assets`, `snapshots`, `production_outputs`, `production_output_files`) and `PostgresDesignRepositories`. |
| `modules/design/02-o-memory` | JVM + JS | In-memory (`AtomicRef`) repositories + `DesignMemory` constructors; reference adapter for `DesignRepositoryContractSpec`. |
| `modules/design/02-o-pdf` | JVM | 3-stage manufacturing PDF renderer (`ProductionPdfRenderer`) over `mpbuilder.platform.pdf` (Headless Chromium / Pure-JVM PDFBox → Ghostscript → Apache PDFBox). |

### UI & Storefront Integration

- **`ui/studio`** (JVM + JS) — Cross-compiled Kyo UI editor (`EditorController`, views, EN/CS `EditorTranslations`, `EditorTheme.css`). Shared sources are DOM-free; `src/main/scala-js` holds `BrowserEditor` (pointer/keyboard/drop bridge, Canvas2D alpha-mask extraction for auto-contour) and `IndexedDbStores`.
- **`apps/web/studio`** (Scala.js) — Standalone `/editor/` bundle (`mpbuilder.editor.EditorMain`), embedded by the storefront inside a full-screen `<iframe>` via `EmbedProtocol` (query params in, same-origin `postMessage` out; `DesignStudioFrame` in `ui/storefront`). Using an iframe keeps the storefront bundle small and isolates Kyo UI's document-wide `data-kyo-path` IDs.
- **`modules/json`** (`DesignCodecs`) — kyo-schema codecs shared across IndexedDB, HTTP, and PostgreSQL JSONB columns.

---

## Print-True Document Model

Defined in `mpbuilder.design.DesignModel`:

- **Physical units only** — Geometry is stored in **millimetres** relative to the **trim box** top-left (bleed extends to `-bleed … trim + bleed`), font sizes in **points**, and rotation in **degrees clockwise** around the element centre. The same coordinates drive canvas zoom, thumbnails, customer proofs, and manufacturing PDFs.
- **Format & page policy** — `DesignFormat(trimWidthMm, trimHeightMm, bleedMm, safeMarginMm, binding, cut)` and `PagePolicy(min, max, step)` are derived from `DesignProductKind` / storefront configuration (`DesignPresets.kindForCategory`).
- **Smart elements** — `ElementContent` supports `Text`, `Image`, `Shape`, `Clipart`, and parametric `Calendar(CalendarSpec)` (ISO weeks, Czech holidays including Easter via `CalendarMath`).
- **Content-addressed image refs** — `ImageAsset` references photos by deterministic `AssetId` (`img-<sha256.take(24)>`) with `AssetStorage = DeviceOnly | Uploaded(storageKey) | Builtin(url)`. Documents never embed image bytes; crop (`ImageCrop`) is resolution-independent and `DesignGeometry.effectiveDpi` drives live preflight.
- **Curated fonts & colour** — `FontCatalog` restricts text to embeddable OFL fonts (`latin-ext` for Czech). Document colours are sRGB (`DesignColor`); CMYK conversion happens in the backend PDF pipeline.
- **Versioning & validation** — `DesignDocument.formatVersion` evolves via defaulted additive fields or JSON-level migrations in `DesignCodecs.decodeDocument`. `DesignValidation.validate` runs after decode and before server persistence.

---

## Shared SVG Renderer (`DesignSvg`)

`DesignSvg.renderPage(doc, page, RenderOptions)` is pure Scala (JVM + JS):

- Uses **10 SVG units per mm** so browsers never clamp small text sizes.
- Renders wrapped text via XHTML `<foreignObject>` with exact `TextStyle` CSS, images via clipped `<image>` + `feColorMatrix` filters, and optional cut-contour clipping/strokes.
- `RenderMode.Editor` emits `data-ve-el` hit-test attributes and empty-slot placeholders; `RenderMode.Print` omits placeholders. The editor canvas, thumbnails, customer review proof, and Stage 1 of the PDF pipeline all share this renderer.

---

## Die-Cut & Auto-Contour Support

- **Model (`DesignModel`)** — `DesignFormat.cut: Option[CutSpec]` defines `CutKind` (`ThruCut` | `KissCut`), `BorderFill` (`Material` | `Solid` | `FullBleed`), and `CutShape`:
  - Parametric shapes (`Rectangle`, `Ellipse`, `Pill`, `Polygon`, `Star`, `Heart`, `Arch`, `ScallopedBadge`) evaluated analytically in `CutGeometry`.
  - `AutoContour(source, offsetMm, smoothingMm, bridgeGapsMm, includeHoles, cachedPath)` caching the resolved trim-relative `VectorPath` (`LineTo` / `CubicTo`) directly in the document so `DesignSvg` stays pure and the PDF pipeline cuts the exact approved contour.
- **Tracing (`ContourTracer`)** — Pure-Scala, JVM-tested pipeline (runs `< 40 ms` in browser over Canvas2D alpha masks): padded 2D Euclidean Distance Transform (Felzenszwalb & Huttenlocher), morphological closing for gap bridging, Marching Squares, loop/hole filtering, Ramer–Douglas–Peucker simplification, and corner-preserving Catmull–Rom → Cubic Bézier fitting.
- **Cut-aware preflight (`DesignPreflight`)** — Checks `EmptyCutPath`, `DisconnectedCutIslands`, `SharpCutCorners` (`< 30°`), and cut-contour-aware `OutsideSafeArea` alongside DPI, bleed, binding-zone, and un-uploaded asset checks.

---

## Local-First Persistence, Server Sync & Checkout Snapshots

- **Local-first (`IndexedDbStores`)** — Every edit autosaves (900 ms debounce) to IndexedDB (`mpbuilder-design-studio`: `designs` and `assets` object stores).
- **Server sync (`DesignService`)** — Scoped by `Shopper` (`Guest` or `Customer`):
  - Optimistic concurrency via `SaveDesignCmd(expectedRevision)` (`DesignError.RevisionConflict`).
  - `transferDesigns(from, to)` moves guest designs and owned asset grants on sign-in.
  - Background upload of used photos with SHA-256 deduplication (`checkAssets` / `registerAsset`) into private `DesignAssetArea` (`designs/assets/<sha256>`), never served through the public `/api/v1/blobs/` route (`openAsset` enforces owner checks).
- **Immutable checkout snapshots (`DesignSnapshot`)** — At checkout, `createSnapshot` freezes the exact `DesignDocument` revision per order line (rejecting if any used photo is still `DeviceOnly`) and attaches the `DesignSnapshotId` to the line's `ArtworkSource.DesignStudio` record. Customers only ever see low-res proofs; editing a submitted design later never mutates placed orders.

---

## 3-Stage Manufacturing PDF Pipeline (`02-o-pdf`)

`DesignProductionService` (backoffice-only, never exposed on `StorefrontFacade`) orchestrates `ProductionProfiles` (`GenericPressPdfX4`, `MimakiRasterLink`, `SummaGoSign`, `RolandVersaWorks`, `OnyxCaldera`, …) and persists outputs under private `ProductionArea` (`production/<orderId>/<outputId>/<role>.pdf`). Jobs can be enqueued asynchronously (`ProductionPdfDispatcher`) or generated on demand in Backoffice.

`ProductionPdfRenderer` executes three stages:

1. **Stage 1 — Artwork PDF** (`DesignHtmlComposer` + `ChromiumProcessPrinter` / `PureJvmArtworkRenderer`): renders `DesignSvg` (`RenderMode.Print`, without cut strokes) using full-resolution originals from `BlobStorage` into an RGB vector PDF with embedded fonts and exact `<foreignObject>` line breaks (falls back to pure-JVM PDFBox when Chromium is unavailable or `PdfEngineMode.JvmOnly` is set).
2. **Stage 2 — CMYK / ICC Conversion** (`GhostscriptProcessConverter`): converts device RGB to CMYK using the profile's ICC output intent (e.g. FOGRA51 / FOGRA39 / SWOP v2) unless `ColorProfile.PreserveRgb` is selected.
3. **Stage 3 — Prepress Stamping & Packaging** (`VectorCutAndSpotStamper`, Apache PDFBox 3.x): runs **strictly after** CMYK conversion so spot colors are never flattened to process ink. Stamps exact `MediaBox` / `BleedBox` / `TrimBox`, named `/Separation` spot color spaces and PDF OCG layers for semantic `CutRole` / `SpecialInkRole` mappings (with `OP=true` / `op=true` / `OPM=1` overprint and configurable inward white-ink choke), optional press marks, and packages as `CombinedPdf`, `SeparatePrintAndCut`, `PrintOnly`, or `CutOnly`.

---

## Key Paths

- Core API & models: `modules/design/01-c-core/src/main/scala/mpbuilder/design/{DesignApi,DesignModel,ProductionModel}.scala`
- Core engine: `modules/design/01-c-core/src/main/scala/mpbuilder/design/{DesignOps,DesignGeometry,CutGeometry,ContourTracer,DesignSvg,DesignPreflight}.scala`
- Service implementation: `modules/design/01-c-core/src/main/scala/mpbuilder/design/core/DesignCore.scala`
- PostgreSQL adapter & schema: `modules/design/02-o-db/src/main/scala/mpbuilder/design/db/PostgresDesignRepositories.scala`, `modules/design/02-o-db/src/main/resources/db/migration/design/V1__design.sql`
- PDF pipeline: `modules/design/02-o-pdf/src/main/scala/mpbuilder/design/pdf/{ProductionPdfRenderer,DesignHtmlComposer,PureJvmArtworkRenderer,VectorCutAndSpotStamper}.scala`
- Platform PDF wrappers: `platform/src/main/scala/mpbuilder/platform/pdf/`
- Studio UI & web app: `ui/studio/`, `apps/web/studio/`

---

## Testing & Local Preview

```bash
# Core domain, geometry, contour tracer, SVG, preflight, service & production specs
./mill 'modules.design.01-c-core.jvm.test'

# In-memory vs PostgreSQL repository contract tests (requires Docker/Podman or TEST_DATABASE_URL)
./mill 'modules.design.02-o-db.test'

# 3-stage manufacturing PDF renderer tests (PDFBox box/spot/OCG/overprint assertions)
./mill 'modules.design.02-o-pdf.test'

# Studio UI controller & view tests (JVM)
./mill ui.studio.jvm.test

# Local preview of the Design Studio bundle (/editor/)
./scripts/dev.scala frontend --app editor
```
