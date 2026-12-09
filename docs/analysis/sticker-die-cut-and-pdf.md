# Design Studio — Die-Cut Stickers, Materials, 3D Preview & Print-PDF Pipeline

> Status: **Phases 1–4 implemented** (core die-cut model, auto-contour tracer, Cut UI, server persistence on `Shopper` with PostgreSQL `design` schema, non-blocking background used-photo upload with SHA-256 dedup, immutable checkout snapshots, multi-RIP `ProductionProfiles` & `DesignProductionService`, customer low-res PNG preview isolation, Backoffice multi-RIP PDF UI, and real JVM 3-stage PDF generator in `modules/design/02-o-pdf`: Headless Chromium / Pure-JVM PDFBox → Ghostscript CMYK/ICC → Apache PDFBox `/Separation` spot cut/white layers, OCGs, overprint, boxes, marks & split packaging).
> Optional follow-ups: bundled OFL font TTFs & ECI ICC profiles in container image, Material & 3D preview, veraPDF CI check.

This document analyses how to add **die-cut and kiss-cut sticker authoring** to Design Studio—supporting both parametric standard shapes and automatic contour generation from transparent images (without AI)—along with **material visualization (holographic, clear, metallic, glitter)**, **3D preview**, the **frontend vs. backend responsibility split**, and a concrete **print-ready PDF/X-4 pipeline** with spot-color cut lines and white ink underprint.

---

## 1. Domain Alignment (Existing Catalog Capabilities)

The catalog bounded context already models the core sticker concepts (`modules/catalog/01-c-core/.../CatalogModels.scala`, `SampleCatalog.scala`):

- Category: `cat-stickers`
- Materials: `mat-vinyl` (Self-Adhesive Vinyl), `mat-clear-vinyl` (Clear Vinyl), `mat-adhesive-stock` (Paper Adhesive Stock)
- Finishes: `FinishType.{DieCut, ContourCut, KissCut, RoundCorners}`
- Foil / surface effects: `FoilColor.{Gold, Silver, Copper, RoseGold, Holographic}`
- Ink configurations: `InkConfiguration.cmyk4W_0` (CMYK + White underprint for clear, holographic, metallic, and kraft stocks)

Design Studio already stores geometry in **physical millimetres** (trim-box origin), font sizes in **points**, and renders through a single pure-Scala SVG renderer (`DesignSvg`) shared between JVM and Scala.js.

---

## 2. Die-Cut & Kiss-Cut Document Model (`modules/design/01-c-core`)

For shaped products, the **cut contour is the real trim boundary**. Rather than bolting sticker special cases onto rectangular pages, `DesignFormat` gains an optional `cut: Option[CutSpec] = None` (alongside `binding: Option[BindingGuide]`).

### Core types (`DesignModel.scala`)

- **`DesignProductKind.Sticker`** — default `80 × 80 mm`, `bleedMm = 2`, `safeMarginMm = 3`, `PagePolicy(1, 1)`, mapped from `cat-stickers` / `*label*`.
- **`CutKind`**:
  - `ThruCut` — die-cut through face vinyl and backing liner.
  - `KissCut` — cuts face vinyl only; backing liner stays as a rectangular `ThruCut` (`backingPaddingMm` around trim).
- **`CutShape`**:
  - **Parametric standard shapes** (exact analytical geometry in `CutGeometry`, auto-adapting to `trimWidthMm × trimHeightMm`): `Rectangle(cornerRadiusMm)`, `Ellipse`, `Pill`, `Polygon(sides, cornerRadiusMm)`, `Star(points, innerRatio)`, `Heart`, `Arch`, `ScallopedBadge(scallops)`.
  - **`AutoContour(source, offsetMm, smoothingMm, bridgeGapsMm, includeHoles, cachedPath)`** — automatically traced from a transparent image element (`ContourSource.Element`) or the entire composited page (`ContourSource.WholePage`).
- **`BorderFill`**: `Material` (bare white/clear/holo vinyl), `Solid(color)` (coloured sticker border), or `FullBleed` (artwork bleeds past the cut contour).
- **`VectorPath` / `VectorContour` / `PathSegment`**: closed loops of `LineTo(to)` and `CubicTo(c1, c2, to)` in mm (trim-relative).

### Why `AutoContour` caches `VectorPath` in the document

1. `DesignSvg` remains **100% pure JVM + JS** with zero Canvas/DOM dependency.
2. **What the customer approves is what cuts** — the backend PDF pipeline reads the exact Bézier path stored in the frozen `DesignDocument` revision without re-tracing pixels.
3. Saved designs render immediately on reopen without re-decoding every asset.
4. A future manual anchor/node editor can edit the same `VectorPath` directly.

---

## 3. Automatic Contour Generation from Supported Images (No AI)

### Supported inputs

- **PNG & WebP with alpha transparency** (already accepted by `BrowserEditor`).
- **SVG (`image/svg+xml`)** — high value for logos; rasterize to an offscreen `<canvas>` at 512–1024 px and run the same pipeline.
- **Opaque images (JPEG / opaque PNG)** — detect `hasTransparency == false` and:
  1. Fall back to a standard shape (`Rectangle` / `Ellipse`) with a non-blocking hint to upload a transparent PNG/WebP/SVG, and
  2. Optionally provide a deterministic **corner flood-fill background knockout** toggle (color tolerance slider, zero AI) for logos on solid white backgrounds.

### Pure-Scala Tracing Pipeline (`ContourTracer.scala`)

Runs in `< 40 ms` in the browser and is fully unit-tested on the JVM:

1. **Alpha mask extraction (Frontend `<canvas>`)**: rasterize the target element (or all visible page elements composited) onto an offscreen canvas capped at ~512 px on the longest side (~0.15–0.2 mm resolution on a 100 mm sticker).
2. **Grid padding**: pad the binary mask by `ceil((offsetMm + bridgeGapsMm) * pxPerMm) + 2` px on every side so expanded borders never clip against image edges.
3. **Exact 2D Euclidean Distance Transform (Felzenszwalb & Huttenlocher, `O(W·H)`)**:
   - Compute once per artwork change (`ContourTracer.buildDistanceField`).
   - Moving the **border width slider (`0–8 mm`)** re-thresholds the cached distance field in `< 5 ms` with naturally rounded outer corners.
   - **Island merging (morphological closing)**: when `bridgeGapsMm > 0`, dilate by `offset + bridgeGaps`, compute the exterior EDT, and iso-contour at `bridgeGaps`. Nearby letters, dots on `"i"`, and detached icons merge into a single cuttable sticker.
4. **Marching Squares (`iso = 0`)**: extracts sub-pixel interpolated closed contours with saddle-point disambiguation (no self-intersections).
5. **Loop classification & filtering**: drops specks below `minLoopAreaMm2` (default `2 mm²`), classifies outer islands vs. inner holes via nesting depth, and drops holes unless `includeHoles = true`.
6. **Simplification & cubic Bézier fitting**:
   - Closed-loop **Ramer–Douglas–Peucker** (`ε = smoothingMm`) collapses pixel staircases.
   - Corner-preserving **Catmull–Rom → Cubic Bézier** conversion produces smooth C¹ curves with clamped control points (no overshoot) while preserving sharp corners (`LineTo`), yielding compact ~30–120 segment paths ideal for vinyl cutters (Summa, Graphtec, Zünd).

---

## 4. Preflight Checks for Die-Cut Stickers (`DesignPreflight.scala`)

- **`EmptyCutPath` (Error)**: `AutoContour` has no traced contour yet.
- **`DisconnectedCutIslands(count)` (Warning)**: `ThruCut` has `> 1` outer loop (sticker will cut into separate pieces — suggests increasing border width or gap bridging).
- **`SharpCutCorners(minAngleDeg)` (Warning)**: acute interior angle `< 30°` that can tear vinyl during cutting or weeding.
- **Cut-aware `OutsideSafeArea` (Warning)**: when `format.cut` is active, text and calendar elements are checked for `safeMarginMm` clearance against the actual cut contour (point-in-contour + boundary distance), not just the rectangular `trimBox`.
- **Future Phase 2+ checks**: full-bleed edge coverage outside the cut contour (plus optional raster edge-mirror auto-bleed) and white-ink underprint coverage preview.

---

## 5. Material Visualization & 3D Preview

### Material presets (preview-only — never baked into `RenderMode.Print`)

Passed from the storefront via `EmbedProtocol` (e.g. `material=mat-clear-vinyl&finish=fin-die-cut`) and selectable inside the editor for visual exploration:

| Material | Visual technique (CSS + SVG, ~0 KB bundle) | White underprint preview |
|---|---|---|
| **White Vinyl (Gloss / Matte)** | Crisp white cut-clipped base + diagonal specular sheen or matte micro-grain | Not needed |
| **Clear Vinyl** | Transparency grid or surface backdrop (laptop / bottle / dark / light) | Toggle *Auto White Ink* (opaque colours) vs. *No White Ink* (translucent stained-glass look) |
| **Holographic** | Multi-stop rainbow gradient + `mix-blend-mode: color-dodge / overlay` driven by pointer/tilt angle | Toggle *Auto White Ink* (vibrant colours + holo border/cutouts) vs. *Selective / Full Holo* (metallic rainbow colours) |
| **Metallic Silver / Gold** | Anisotropic brushed-metal gradient + `multiply` ink blend | Same white-ink toggle as Holographic |
| **Glitter** | SVG `<feTurbulence>` sparkle overlay shifted by tilt angle | Same white-ink toggle |
| **Kraft Paper** | Warm fibrous texture + `multiply` ink blend | Optional white ink |

### 3D Preview (Two-Tier Rollout)

- **Tier 1 — Interactive CSS 3D Tilt + Dynamic Specular/Holo Glint (Phase 2, 0 KB dependencies)**:
  - Wrap the cut-clipped sticker preview in `perspective(900px) rotateX(...) rotateY(...)` driven by pointer drag or subtle sway.
  - Couple `--rx` / `--ry` CSS custom properties to the holographic gradient phase shift, specular highlight band, and directional drop shadow.
  - For `KissCut`, render the raised vinyl sticker sitting on the rectangular backing liner with a subtle bevel.
  - Provide selectable surface backdrops (Desk, Dark Laptop, Water Bottle, Light Wall, Transparency Grid).
- **Tier 2 — True WebGL / Three.js Preview (Optional later, lazy-loaded inside iframe)**:
  - Extrude `VectorPath` to vinyl thickness (~0.15 mm), animate a corner-peel curl, wrap onto curved 3D meshes (water bottle, laptop lid) with a PBR iridescence shader. Lazy-loaded only when the user opens "3D View".

---

## 6. Additional High-Value Sticker Ideas

1. **Auto-aspect trim sync**: when uploading a non-square logo into a square sticker slot, offer 1-click "Fit sticker dimensions to artwork" and return updated `trimWidthMm` / `trimHeightMm` via `EmbedProtocol.postComplete` so storefront pricing updates accurately.
2. **Text-to-Sticker mode**: straight or arched text + automatic chunky stroke → instant die-cut around lettering.
3. **Real-world scale reference**: toggle a faint credit card / coin / ruler beside the sticker so customers judge physical size accurately.
4. **Kiss-Cut Sticker Sheets**: multiple cut contours on a single A5/A4 backing sheet with optional auto-nesting.
5. **Selective Holographic / White-Ink Mask**: mark individual elements as *"Let material show through"* (excluded from the white underprint plate).
6. **QR Code element**: vector QR code element for promotional stickers and labels.

---

## 7. Frontend vs. Backend Responsibility Split

| Capability | Owner | Why |
|---|---|---|
| Parametric cut shapes (`CutGeometry`) | **Shared Scala** (`modules/design/01-c-core`) | Exact same geometry on browser canvas & server PDF. |
| Auto-contour math (`ContourTracer`) | **Shared Scala** (`modules/design/01-c-core`) | JVM unit-tested; runs interactively in browser; reproducible on server. |
| Image rasterization, alpha mask & white-bg flood-fill | **Frontend** (`BrowserEditor` / Canvas2D) | Instant `< 40 ms` feedback, works offline with IndexedDB assets. |
| Material effects, holographic tilt, CSS 3D & mockups | **Frontend** (`ui-editor-core`) | Purely visual preview; never enters print files. |
| Live preflight checks (`DesignPreflight`) | **Shared Scala** (`modules/design/01-c-core`) | Instant feedback in editor; re-verified authoritatively on server at checkout. |
| Customer proof (clipped SVG) & optional debug SVG cut export | **Frontend** (available immediately) | Unblocks testing & cart proofs before the PDF backend exists. |
| **Print-ready PDF/X-4 (CMYK + Spot `CutContour` + `White` overprint)** | **Backend (mandatory)** | Browsers cannot produce CMYK ICC conversion, PDF/X-4 output intents, or named PDF `/Separation` spot colors with `/OP true` overprint required by RIPs. |
| Original asset storage, font embedding, sheet imposition/nesting | **Backend** | Immutable originals in `BlobStorage`, trusted server font files, press-specific nesting. |

---

## 8. Print-Ready PDF Generation Plan (CMYK + Die-Cut + White Ink)

### Why Chromium + Ghostscript alone is not enough

`docs/analysis/visual-editor-architecture.md` §3.1 recommends **Headless Chromium → Ghostscript** for standard print products. However, **Chromium only emits RGB PDFs** — it cannot create PDF `/Separation` spot color spaces (`/CutContour`, `/KissCut`, `/White`) or overprint flags (`/OP true /op true /OPM 1`). Drawing a magenta stroke in SVG and converting via Ghostscript would turn the cut line into **printed CMYK process ink** instead of a cutter path.

### 3-Stage Backend Pipeline (Chromium → Ghostscript → Apache PDFBox)

```text
Frozen DesignDocument revision + BlobStorage original assets + Bundled OFL fonts
   │
   ├─► Stage 1: Headless Chromium (Playwright / CDP Page.printToPDF)
   │     Input:  DesignSvg.renderPage(RenderMode.Print, includeCutLines = false)
   │             in HTML with @page { size: (trim + 2*bleed)mm }
   │     Output: artwork-rgb.pdf (identical <foreignObject> text, embedded fonts, full-res images)
   │
   ├─► Stage 2: Ghostscript (Color Conversion)
   │     Input:  artwork-rgb.pdf + press ICC profile (e.g. PSOcoated_v3.icc / FOGRA51)
   │     Output: artwork-cmyk.pdf (device CMYK, pure K black text preserved; no spot colors yet)
   │
   └─► Stage 3: Apache PDFBox 3.x (in-process JVM Scala, AFTER color conversion)
         Input:  artwork-cmyk.pdf + CutGeometry.resolvePath(doc.format) + RipSpotProfile
         Stamps:
           1. Exact PDF boxes: MediaBox, BleedBox, TrimBox (in pt = mm * 72 / 25.4)
           2. OCG (PDF Layer) "CutContour" / "ThruCut" / "KissCut":
              - /Separation spot color space (alternate CMYK magenta 0 1 0 0)
              - Extended Graphics State: OP = true, op = true, OPM = 1 (overprint!)
              - Hairline vector stroke (0.25 pt) emitted directly from VectorPath LineTo/CubicTo
           3. OCG (PDF Layer) "White" (for clear / holographic / metallic with white underprint):
              - /Separation /White (or RIP name e.g. RDG_WHITE / Spot1), overprint enabled
              - Inset by choke (0.1–0.2 mm) so white underprint never peeks past CMYK edges
           4. PDF/X-4 OutputIntent ICC profile + XMP metadata (GTS_PDFXVersion = PDF/X-4)
         Output: print-ready.pdf → BlobStorage → new ArtworkRevision (ColorSpace.CMYKWithSpot)
```

### Key operational details

- **Configurable `RipSpotProfile`**: different RIPs/cutters expect different spot names (Roland VersaWorks: `CutContour` / `RDG_WHITE`; Summa/Onyx/Caldera: `Thru-cut` / `Kiss-cut` / `Spot1`). Parameterising spot names, choke mm, and stroke pt per press keeps `DesignDocument` machine-agnostic.
- **Event-driven production flow**: checkout calls `DesignService.markSubmitted` → publishes `DesignSubmitted` on `EventBus` → background worker runs the 3-stage pipeline → attaches the resulting PDF as an `ArtworkRevision` (`ColorSpace.CMYKWithSpot`) visible in Backoffice Order Detail.
- **Automated verification in CI**: validate PDF/X-4 conformance with **veraPDF** and assert via PDFBox that `TrimBox`/`BleedBox`, `/Separation /CutContour`, `OP=true`, and vector curve counts match the document.

---

## 9. Phased Implementation Roadmap

1. **Phase 1 — Core Die-Cut Model, Parametric Shapes & Contour Engine** *(implemented)*:
   - `DesignProductKind.Sticker`, `VectorPath`, `CutSpec`, `CutShape`, `CutKind`, `BorderFill` in `DesignModel`.
   - `CutGeometry` (analytical parametric shapes, SVG serialization, point-in-contour, boundary distance, sharp-angle detection).
   - `ContourTracer` (pure-Scala EDT, morphological closing, Marching Squares, RDP, corner-preserving cubic Bézier fit).
   - `DesignOps` cut operations, `DesignValidation`, `DesignPreflight` cut checks, `DesignSvg` cut clipping & optional cut-line layer, sticker presets/templates, `DesignCodecs`, and comprehensive JVM tests.
2. **Phase 2 — Editor UI, Auto-Contour Bridge & Material / CSS 3D Preview**:
   - SVG upload + `<canvas>` alpha mask extraction + optional white-bg flood-fill in `BrowserEditor`.
   - Sticker Cut tool panel (shape picker, Auto-Contour toggle, live border-width & gap-bridge sliders, die-cut vs kiss-cut, border fill).
   - Material & interactive CSS 3D Tilt preview (White Gloss/Matte, Clear, Holographic, Metallic, Glitter, white-ink toggle, surface backdrops).
   - Storefront `EmbedProtocol` parameters (`material`, `finish`) and auto-aspect trim sync.
3. **Phase 3 — Server Sync & Asset Upload**:
   - `design/02-o-db` PostgreSQL repository, storefront design HTTP routes, lazy original asset upload to `BlobStorage`.
4. **Phase 4 — Print-PDF Backend Worker**:
   - Chromium → Ghostscript → PDFBox 3-stage service, `RipSpotProfile`, `DesignSubmitted` consumer, and veraPDF/PDFBox contract tests.
