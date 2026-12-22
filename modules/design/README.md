# `modules/design` — Design Studio & Manufacturing PDFs

Bounded context for customer-authored print designs (business cards, flyers, posters, postcards, wall/desk calendars, photo books, and die-cut/kiss-cut stickers) and backoffice-only, multi-RIP manufacturing PDF generation.

For historical design rationale and earlier phase breakdowns, see:
- [docs/archive/visual-editor-architecture.md](../../docs/archive/visual-editor-architecture.md)
- [docs/archive/sticker-die-cut-and-pdf.md](../../docs/archive/sticker-die-cut-and-pdf.md)

---

## Module Boundaries

| Package | Role & Dependencies |
|---|---|
| `01-c-core` (`@mpb/design-core`) | Pure domain & ports (`@mpb/shared` only, runs in the browser too): `DesignDocument` model, `DesignOps`, `DesignGeometry`, `CutGeometry`, `ContourTracer`, `CalendarMath`, `DesignTemplates`, `FontCatalog`, `Clipart`, `DesignValidation`, `DesignPreflight`, `DesignSvg` renderer, `DesignService`, `DesignProductionService`, multi-RIP `ProductionProfiles`, `PdfRenderer` port (+ `StubPdfRenderer`). Repository ports and service factories are exported from `@mpb/design-core/ports`. |
| `02-o-db` (`@mpb/design-db`) | PostgreSQL `design` schema (`V1__design.sql`, `designMigrations`) and `createPostgresDesignServices` / `createPostgresDesignRepositories`. |
| `02-o-memory` (`@mpb/design-memory`) | In-memory repositories + `createMemoryDesignServices`; reference adapter of the repository contract test. |
| `02-o-pdf` (`@mpb/design-pdf`) | `createPdfRenderer()`: the manufacturing PDF renderer. Currently the stub; a real engine plugs in here. |

### UI & Storefront Integration

- **`ui/studio`** — the editor (canvas, panels, EN/CS translations, alpha-mask extraction for auto-contour, IndexedDB stores).
- **`apps/web/studio`** — standalone `/editor/` bundle, embedded by the storefront in a full-screen `<iframe>` (query params in, same-origin `postMessage` out).
- Documents are plain JSON validated by the Zod schemas of the model; `decodeDocument` / `decodeProject` read stored or foreign JSON.

---

## Print-True Document Model

Defined in `01-c-core/src/{document,elements,format,geometry,paint}.ts`:

- **Physical units only** — Geometry is stored in **millimetres** relative to the **trim box** top-left (bleed extends to `-bleed … trim + bleed`), font sizes in **points**, and rotation in **degrees clockwise** around the element centre. The same coordinates drive canvas zoom, thumbnails, customer proofs, and manufacturing PDFs.
- **Format & page policy** — `DesignFormat` (trim size, bleed, safe margin, binding, cut) and `PagePolicy` (min, max, step) are derived from `DesignProductKind` / storefront configuration (`DesignPresets.kindForCategory`).
- **Smart elements** — `ElementContent` supports `Text`, `Image`, `Shape`, `Clipart`, and parametric `Calendar` (ISO weeks, Czech holidays including Easter via `CalendarMath`).
- **Content-addressed image refs** — `ImageAsset` references photos by deterministic `AssetId` (`img-<sha256.take(24)>`) with `AssetStorage = DeviceOnly | Uploaded(storageKey) | Builtin(url)`. Documents never embed image bytes; crop (`ImageCrop`) is resolution-independent and `DesignGeometry.effectiveDpi` drives live preflight.
- **Curated fonts & colour** — `FontCatalog` restricts text to embeddable OFL fonts (`latin-ext` for Czech). Document colours are sRGB (`DesignColor`); CMYK conversion belongs to the PDF renderer.
- **Versioning & validation** — `DesignDocument.formatVersion` evolves via defaulted additive fields or JSON-level migrations in `decodeDocument`. `DesignValidation.validate` runs after decode and before server persistence.

---

## Shared SVG Renderer (`DesignSvg`)

`DesignSvg.renderPage(doc, page, options)` is a pure function returning SVG text:

- Uses **10 SVG units per mm** so browsers never clamp small text sizes.
- Renders wrapped text via XHTML `<foreignObject>` with exact `TextStyle` CSS, images via clipped `<image>` + `feColorMatrix` filters, and optional cut-contour clipping/strokes.
- Mode `Editor` emits `data-ve-el` hit-test attributes and empty-slot placeholders; mode `Print` omits placeholders. The editor canvas, thumbnails, customer review proof all share this renderer.

---

## Die-Cut & Auto-Contour Support

- **Model** — the optional `DesignFormat.cut` (`CutSpec`) defines `CutKind` (`ThruCut` | `KissCut`), `BorderFill` (`Material` | `Solid` | `FullBleed`), and `CutShape`:
  - Parametric shapes (`Rectangle`, `Ellipse`, `Pill`, `Polygon`, `Star`, `Heart`, `Arch`, `ScallopedBadge`) evaluated analytically in `CutGeometry`.
  - `AutoContour(source, offsetMm, smoothingMm, bridgeGapsMm, includeHoles, cachedPath)` caching the resolved trim-relative `VectorPath` (`LineTo` / `CubicTo`) directly in the document so every renderer reproduces the exact approved contour.
- **Tracing (`ContourTracer`)** — Pure pipeline over alpha masks: padded 2D Euclidean Distance Transform (Felzenszwalb & Huttenlocher), morphological closing for gap bridging, Marching Squares, loop/hole filtering, Ramer–Douglas–Peucker simplification, and corner-preserving Catmull–Rom → Cubic Bézier fitting.
- **Cut-aware preflight (`DesignPreflight`)** — Checks `EmptyCutPath`, `DisconnectedCutIslands`, `SharpCutCorners` (`< 30°`), and cut-contour-aware `OutsideSafeArea` alongside DPI, bleed, binding-zone, and un-uploaded asset checks.

---

## Local-First Persistence, Server Sync & Checkout Snapshots

- **Local-first (`IndexedDbStores`)** — Every edit autosaves (900 ms debounce) to IndexedDB (`mpbuilder-design-studio`: `designs` and `assets` object stores).
- **Server sync (`DesignService`)** — Scoped by `Shopper` (`Guest` or `Customer`):
  - Optimistic concurrency via `SaveDesignCmd.expectedRevision` (`RevisionConflict`).
  - `transferDesigns(from, to)` moves guest designs and owned asset grants on sign-in.
  - Background upload of used photos with SHA-256 deduplication (`checkAssets` / `registerAsset`) into private `DesignAssetArea` (`designs/assets/<sha256>`), never served through the public `/api/v1/blobs/` route (`openAsset` enforces owner checks).
- **Immutable checkout snapshots (`DesignSnapshot`)** — At checkout, `createSnapshot` freezes the exact `DesignDocument` revision per order line (rejecting if any used photo is still `DeviceOnly`) and attaches the `DesignSnapshotId` to the line's `ArtworkSource.DesignStudio` record. Customers only ever see low-res proofs; editing a submitted design later never mutates placed orders.

---

## Manufacturing PDFs

`DesignProductionService` (backoffice-only, never exposed on the storefront facade) turns a snapshot plus one of the `ProductionProfiles` (press PDF/X, RasterLink, GoSign, VersaWorks, Onyx/Caldera, …) into files under the private `ProductionArea` (`production/<orderId>/<outputId>/<role>.pdf`). Jobs are generated on demand or enqueued and drained by `ProductionPdfDispatcher.loop`, which also requeues jobs a crash left `Generating`. Renderer and storage failures end as a `Failed(reason)` output.

The renderer itself is a **stub**: `StubPdfRenderer` writes small valid PDFs with the design's page count, page boxes and packaging (combined / print + cut), whose pages only describe the job. A real engine implements `PdfRenderer` and is returned from `createPdfRenderer()` in `02-o-pdf`; profiles already carry what it needs (PDF standard, colour profile, spot colour & layer names per `CutRole` / `SpecialInkRole`, choke, marks) and `CutGeometry` provides the cut and inset paths.

---

## Testing

```bash
pnpm exec vitest run --project node modules/design   # contract tests need Docker or TEST_DATABASE_URL
```
