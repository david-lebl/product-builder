# Product Builder – Architecture

| | |
|---|---|
| **Platform** | Product Builder / PrintCraft Studio · Cross-compiled modular monolith |
| **Stack** | Scala 3.9.0 · Scala.js 1.22.0 · Kyo 1.0.0-RC7 (`kyo-core`, `kyo-http`, `kyo-sql`, `kyo-schema`, `kyo-ui`) · PostgreSQL 17 · Mill 1.1.3 |
| **Runtime modes** | Production / Staging (Docker + PostgreSQL + HTTP) · Static Browser Demo (GitHub Pages, in-memory) |
| **Updated** | 2026-12-12 |
| **Related** | [Module Layout](module-layout.md) · [Persistence & HTTP API](persistence-and-http-api.md) · [UI Design System](ui-design-system.md) · [SaaS Multi-Tenancy](saas-multitenancy.md) · [Design Studio & PDF Pipeline](../../modules/design/README.md) · [Artwork & Staged Uploads](../../modules/artwork/README.md) · [Customer Notifications](../../modules/notifications/README.md) |

The print-shop platform in standard notation. The **C4 model** zooms in from system context to dual-mode containers to the hexagonal modular monolith. **UML** shows checkout orchestration, staged artwork upload + 3-stage manufacturing PDF rendering, and the order intake state machine. Detailed layering rules, SQL schema design, and module-local specs live in the linked documents above.

> **Diagrams:** PNG figures live in [`img/`](img/). For zoomable vector SVGs with automatic light/dark theme support, open [`architecture-diagrams.html`](architecture-diagrams.html) in any browser.

| # | View | Notation |
|---|---|---|
| 1 | System context | C4 level 1 |
| 2 | Containers & dual deployment modes | C4 level 2 |
| 3 | Inside the modular monolith | C4 level 3, hexagonal (ports & adapters) |
| 4 | Configure, price & checkout | UML sequence |
| 5 | Staged artwork upload & 3-stage manufacturing PDF | UML sequence |
| 6 | Order intake lifecycle | UML state machine |

**Key used in all figures**

- **Green (rounded person):** human actors. **Blue:** core platform containers and driving/driven adapters. **Purple:** BFF use-case orchestrators and the application core hexagon. **Green (boxes):** pure cross-compiled bounded-context cores (`01-c-core`) and the in-browser showcase runtime. **Grey:** internal UI containers or stores. **Darker grey:** external systems. **Dashed:** planned capabilities, not yet wired.
- **Pills:** `JVM + JS`, `CORE`, `HTTP`, `RBAC`, `DEMO`, and `LATER` mark runtime mode, boundary, or roadmap status.
- **Arrows:** labelled with what moves and the technology in `[brackets]`. **Orange** highlights the manufacturing press-ready PDF output path.
- **Shapes:** a vertical cylinder is a data/blob store, a horizontal cylinder is the in-process `EventBus`, and a ball-and-socket on the hexagon edge is a UML port interface.

---

## Core architectural guarantees

The platform is built as a **cross-compiled modular monolith** where both the JVM server and the browser-only GitHub Pages demo execute the exact same domain, rule, pricing, and checkout code. Five structural invariants keep that possible:

| Guarantee | How it is enforced |
|---|---|
| **Bounded-context isolation** | Every `modules/<ctx>/01-c-core` depends **only** on `modules/shared` (zero cross-core imports). Verified before compilation by `./mill verifyDeps` in `build.mill`. |
| **Dual-mode parity (zero UI changes)** | UI libraries program strictly against transport-agnostic BFF traits (`StorefrontFacade`, `BackofficeFacade`). Separate Scala.js entrypoints link either `ui/http-client` (production) or `apps/runtime/showcase` (static demo) — never both. |
| **Behavioral DB parity** | Every `02-o-db` PostgreSQL repository shares a contract test suite with its `02-o-memory` (`AtomicRef`) counterpart (`kyo-pod` throwaway Postgres 17 containers), including SQL search ordering. |
| **Schema-per-context persistence** | Each persisted bounded context owns its PostgreSQL schema (`identity`, `customers`, `catalog`, `pricing`, `ordering`, `artwork`, `design`, `notifications`, plus `platform`) with independent advisory-locked SHA-256 migrations. |
| **Server-authoritative pricing & safe files** | Clients never submit prices (`configureAndQuote` / `submitCheckout` price from catalog, rules, imposition, live shop-floor load, and B2B agreements). Artwork binaries stream through staged part uploads (`ContentIngest` magic-byte sniffing + SHA-256) and are referenced only by opaque `BlobKey`s. |

---

## 1. System context

![C4 system context](img/arch-1-context.png)

- **Product Builder** serves two primary user groups:
  - **Customers & B2B buyers** configure print products with live rule validation and pricing, upload artwork (or design it online in the embedded Design Studio), and place/track orders.
  - **Print-shop staff** (`Operator`, `Prepress`, `Manager`, `Admin`) manage order intake, artwork preflight review, catalog/rules, pricing/B2B agreements, customers, and store settings in a role-based backoffice.
- **Partner websites** embed the standalone calculator widget (`MPCalculator.mount(selector, config)`) for live pricing and e-mail ordering.
- **Czech ARES Registry** supplies real-time company autofill by IČO / DIČ (directly from the browser in demo mode, or cached server-side in production).
- **Object storage** (local filesystem or Google Cloud Storage) holds staged uploads, artwork originals/previews, deduplicated Design Studio photo assets, and private manufacturing PDFs.
- **SMTP / mail server** (or local file-drop / log transport) delivers transactional order/artwork emails and passwordless login OTP codes.
- **Print RIP & press floor** (orange) receives multi-RIP CMYK + spot-cut/white-ink PDF/X-4 files generated by the backoffice 3-stage pipeline.
- **Payment gateway** and **SMS / WhatsApp providers** are planned (`LATER`): today orders settle via QR bank transfer, card placeholder, or approved B2B invoice on net terms, and `modules/notifications` already models `Email | Sms | WhatsApp` channels cleanly in its core.

---

## 2. Containers & dual deployment modes

![C4 container view](img/arch-2-containers.png)

The **exact same Kyo UI libraries and cross-compiled domain cores** run in two mutually exclusive compile-time modes — production Docker (`apps/web/{storefront,backoffice,calculator}`) talking to `apps/server/prod` over HTTP, or static GitHub Pages (`apps/web/demo*`) running `SampleShowcaseRuntime` directly in the browser. The numbers in the figure match this table.

| # | From → to | What | Protocol |
|---|---|---|---|
| 1 | Customer / B2B → Storefront & Calculator | Loads static Scala.js SPAs served by Caddy (`/`, `/calculator/`) | HTTPS |
| 2 | Storefront ↔ Design Studio | Embeds `/editor/` in a same-origin `<iframe>` via `EmbedProtocol` (query params in, `postMessage` out) | Browser iframe · `postMessage` |
| 3 | Print-Shop Staff → Staff Backoffice | Loads `/admin/` RBAC SPA served by Caddy | HTTPS |
| 4 | Storefront & Calculator → API Server | Catalog, rule-guided configuration, live quotes/matrix, auth, cart, checkout, `/me/**` (`HttpStorefrontFacade`, 32 routes) | HTTPS · JSON (`fetch`) |
| 5 | Design Studio → API Server | Autosaved project sync (`expectedRevision` optimistic locking), SHA-256 asset dedup, part-based uploads | HTTPS · JSON + raw `PUT` parts |
| 6 | Staff Backoffice → API Server | Role-gated order intake, artwork review, catalog/pricing CRUD, margin simulator, manufacturing PDF triggers (`HttpBackofficeFacade`, 70 routes) | HTTPS · Bearer · JSON |
| 7 | API Server ↔ Background Workers | Shared `AppServices` inside one JVM process (`AppServer.run` launches Kyo fibers under the server `Scope`) | In-process Kyo fibers |
| 8 | API Server → PostgreSQL 17 | Relational transactional queries + JSONB config documents (with in-memory read-through cache for catalog & pricing) | `kyo-sql` native wire protocol |
| 9 | API Server → BlobStorage | Streams staged upload parts (`≤ 8 MiB`), verifies & promotes artwork/design blobs, serves `/api/v1/blobs/<key>` | Local File I/O or GCS |
| 10 | Background Workers → PostgreSQL 17 | Polls due notification outbox rows (`2 s`), queued PDF render jobs (`1 s`), and purges expired sessions/uploads (`1 h`) | `kyo-sql` native wire protocol |
| 11 | Background Workers → BlobStorage | Reads full-resolution design assets (`designs/assets/<sha256>`) and writes private `production/<orderId>/<outputId>/<role>.pdf` | Local File I/O or GCS |
| 12 | Background Workers → 3-Stage PDF | Runs `ProductionPdfRenderer` (`design/02-o-pdf` over `platform/pdf`: Chromium/PDFBox → Ghostscript → PDFBox) | Local process / JVM |
| 13 | API Server → Czech ARES API | Cached IČO / DIČ company lookup (`AresCompanyRegistry`, `kyo-http` client on JVM) | HTTPS · REST JSON |
| 14 | Background Workers → SMTP / Mail Server | `NotificationDispatcher` sends queued emails (6-step retry backoff) and `NotificationOtpDelivery` sends direct OTP codes | SMTP / STARTTLS (or FileDrop) |
| 15 | 3-Stage PDF → Print RIP & Press | Backoffice staff download press-ready `CombinedPdf` or `SeparatePrintAndCut` outputs for Mimaki, Summa, Roland, Onyx, or offset press | HTTPS download (backoffice-only) |
| 16 | Background Workers → Payment / SMS | Planned future outbound integrations for card webhooks and SMS / WhatsApp notification channels | HTTPS · later |
| 17 | Customer & Staff → Demo Unified Bundle | GitHub Pages loads `apps/web/demo` (`/` + `#/admin`) and `apps/web/demo-calculator` (`/calculator/`); zero backend required | Static HTTPS |
| 18 | Demo Unified Bundle → `SampleShowcaseRuntime` | Calls `StorefrontFacadeLive` and `BackofficeFacadeLive` directly in-process over one shared `AppAssembly` (orders land immediately in backoffice) | Direct Scala.js method calls |
| 19 | `SampleShowcaseRuntime` → Browser Store | Stores in-memory `AtomicRef` state (`02-o-memory`), `BrowserBlobStore` demo files, and IndexedDB Design Studio drafts | RAM · IndexedDB |
| 20 | `SampleShowcaseRuntime` → Czech ARES API | `AresCompanyRegistry` (`scala-js`) calls ARES directly via `window.fetch` (ARES allows any CORS origin) | HTTPS · `fetch` |

---

## 3. Inside the modular monolith

![C4 component view, hexagonal](img/arch-3-components.png)

Internally the backend is a **hexagonal (ports & adapters) modular monolith** wired once in `apps/runtime/wiring` (`AppAssembly.assemble(adapters: ContextAdapters, …)`). On the left are the **driving adapters** (HTTP routes, in-browser showcase calls, `EventBus` subscriber, and background fibers); in the center are the two **BFF facades** and **nine isolated bounded-context cores**; on the right are the **driven adapters** that swap cleanly between PostgreSQL (`PostgresAdapters`) and in-memory (`MemoryAdapters`).

**What each bounded context owns**

| Context (`modules/<ctx>/01-c-core`) | Responsibilities | Persistence (`02-o-db` vs `02-o-memory`) |
|---|---|---|
| `shared` | Top kernel: opaque IDs, `Money` (`BigDecimal`), `Validation[E, A]`, `LocalizedString`, `Shopper`, `EventBus`, `BlobStorage`, `IdSequence` | `platform.id_sequence` (starts at `10000`) / in-memory counter |
| `catalog` | 15 product categories, materials, printing methods, ink configs, finishes, declarative compatibility rules, press-sheet imposition, versioning | `catalog` schema (`JSONB` documents + version history + read-through cache) |
| `pricing` | Commercial pricelists, B2B customer agreements, promo codes, production cost sheets, margin simulation, dynamic speed-tier surcharges | `pricing` schema (`JSONB` configs + relational `promo_codes` with atomic redemption) |
| `customers` | Customer accounts, organizations, B2B approvals, tiers, net credit terms, internal notes, audit log, `CompanyRegistry` port | `customers` schema (relational + SQL search) + `02-o-ares` |
| `identity` | Sessions (`Guest` 30 d / `Customer` 24 h / `Staff`), password & passwordless OTP auth, RBAC staff directory | `identity` schema (relational; `SecureRandom` tokens in prod) |
| `artwork` | Artwork submissions, immutable revisions, prepress preflight checks, `ArtworkStoragePolicy`, 2-phase CAS staged uploads | `artwork` schema (relational) + `BlobStorage` |
| `ordering` | Shopper carts, checkout options (pickup/courier/bank), order placement, manual intake lifecycle, immutable `OrderStatusEvent` audit trail | `ordering` schema (relational + frozen `ProductSnapshot` JSONB + SQL search) |
| `manufacturing` | Shop-floor capacity, load utilization, speed policies (`express` / `standard` / `economy`), production workflows | `02-o-memory` only in both modes (bridged into `pricing` via `ManufacturingCapacityBridge`) |
| `design` | Print-true mm/pt `DesignDocument`, templates, `CalendarMath`, auto-contour `ContourTracer`, pure `DesignSvg`, snapshots, `DesignProductionService` | `design` schema (relational + JSONB doc) + `02-o-pdf` (`ProductionPdfRenderer`) |
| `notifications` | Channel-agnostic `NotificationContent`, `NotificationRenderer` & `NotificationSender` ports, idempotent outbox, `RetryPolicy` | `notifications` schema (outbox + due-queue index) + `02-o-templates`, `02-o-email`, `02-i-events` |

**Cross-context bridges (wired strictly outside context cores)**

- **BFF facades (`storefront/01-c-core`, `backoffice/01-c-core`):** the only application orchestrators that coordinate multiple bounded contexts synchronously; consumers depend only on their `01-c-api` contracts.
- **`EventBus` ACL (`notifications/02-i-events`):** `CustomerNotificationHandler` subscribes to `OrderPlaced`, `OrderStatusChanged`, `OrderPaymentStatusChanged`, `ArtworkChangesRequested`, and `ArtworkRejected`, enriches them via `OrderService` / `CheckoutOptionsService`, and enqueues deterministic outbox rows.
- **Capacity → pricing bridge (`apps/runtime/wiring`):** `ManufacturingCapacityBridge` translates live shop-floor utilization into dynamic speed-tier multipliers for `PricingService`.
- **Direct OTP delivery (`apps/runtime/wiring`):** `NotificationOtpDelivery` renders and sends login OTP codes directly through `NotificationSender` without persisting plaintext codes in the outbox.

**Known follow-ups & roadmap items**

- **Manufacturing persistence:** `manufacturing` currently runs in-memory in both server and demo modes; its `02-o-db` chapter is deferred.
- **Blob storage hardening:** per-shopper/global storage quotas, automated retention sweeper with `LegalHold` tombstones, signed download URLs, and direct-to-GCS resumable uploads (`UploadTarget.Direct` state machine already exists in `artwork/01-c-core`).
- **Multi-tenancy:** proposed `Env[CallContext]` + PostgreSQL RLS architecture is designed in [saas-multitenancy.md](saas-multitenancy.md).
- **Additional channels & payments:** live payment gateway webhook integration and SMS / WhatsApp senders.

---

## 4. Configure, price & checkout

![UML sequence, configure and checkout](img/arch-4-seq-checkout.png)

- **Server-authoritative pricing:** requests carry product configuration specs (`ConfigureProductCmd`), never client-calculated prices. `StorefrontFacadeLive` validates compatibility rules and press-sheet imposition in `catalog`, pulls live shop-floor load from `manufacturing`, and evaluates pricelists + signed-in B2B agreements in `pricing`.
- **Configuration caching:** in PostgreSQL mode, catalog and pricing documents sit behind single-flight read-through `CachedValue` caches (invalidated on admin writes), so a 12-quantity price matrix hits the database once (for its quote ID).
- **Pre-flight checkout guards:** before `OrderService.placeOrder` runs, `submitCheckout` resolves the server-side `Shopper` (`Guest` or `Customer` from the session bearer token), checks delivery and B2B invoice eligibility, verifies every attached artwork is still an unclaimed draft owned by the caller, and ensures no Design Studio project still has `DeviceOnly` (un-uploaded) images.
- **Post-order orchestration:**
  - `placeOrder` creates the order (`Confirmed` for approved B2B `InvoiceOnAccount`, otherwise `AwaitingPayment`) and publishes `OrderPlaced` on `EventBus`.
  - Every attached draft artwork is reassigned to `ArtworkOwner.OrderLineRef(orderId, lineIndex)`.
  - For `ArtworkSource.DesignStudio` items, `createSnapshot` freezes the exact `DesignDocument` revision, links the `DesignSnapshotId` to the artwork, and enqueues a recommended-profile background manufacturing PDF job (`Queued`) — checkout never blocks on rendering.
  - Promo usage increments atomically (`UPDATE … SET current_uses = current_uses + 1`), and `FromCart` checkouts clear the shopper's cart.
- **Asynchronous side effects:** in PostgreSQL mode (`DispatchMode.Background`), `CustomerNotificationHandler` enqueues an idempotent outbox row and `NotificationDispatcher` delivers it on a 2-second loop (with 6-step backoff: `1m, 5m, 15m, 1h, 4h`); `ProductionPdfDispatcher` picks up queued PDF renders on a 1-second loop. In the in-memory showcase (`DispatchMode.Inline`), notifications dispatch immediately.

---

## 5. Staged artwork upload & 3-stage manufacturing PDF pipeline

![UML sequence, staged upload and 3-stage PDF](img/arch-5-seq-upload-pdf.png)

- **Zero base64 in JSON:** print originals, previews, and Design Studio photo assets all follow one two-phase staged upload protocol governed by `ArtworkStoragePolicy` (`50 MiB` / `10` revisions Standard, `100 MiB` / `25` revisions B2B, `100 MiB` / unlimited Staff, `20` open uploads cap, `24 h` staging TTL):
  1. **Begin:** `beginUpload` checks size and open-upload limits up front and issues a 122-bit random `UploadTicket(upl_<32 hex>)`.
  2. **Stream parts:** clients slice files into `≤ 8 MiB` raw `application/octet-stream` `PUT` parts. `ContentIngest` sniffs real formats from magic bytes (never client MIME headers), computes SHA-256 incrementally, and checks SVG safety. Single-part uploads verify in one pass and move with no re-read; multi-part uploads assemble into `staging/<id>` on the final part.
  3. **Compare-and-set claim:** `StagedUploadRepository.transition` guards `Receiving → Received → Claiming → deleted`. On claim, verified bytes move out of private `staging/` to their final key, aggregates store only `StoredFile(key, format, size, sha256)` (never URLs), and `ArtworkCore` runs automated prepress preflight (DPI, bleed, trim, color space, page count, fonts, transparency).
- **3-stage manufacturing PDF renderer (`design/02-o-pdf`, backoffice-only):**
  1. **Stage 1 — Artwork PDF:** renders `DesignSvg` (`RenderMode.Print`, 10 units/mm, cut strokes suppressed) with full-resolution assets from `BlobStorage` via Headless Chromium (or pure-JVM PDFBox fallback) into an RGB vector PDF with embedded fonts and exact `<foreignObject>` line breaks.
  2. **Stage 2 — CMYK / ICC conversion:** Ghostscript converts device RGB to CMYK using the selected RIP profile's ICC output intent (e.g. FOGRA51, FOGRA39, SWOP v2), skipped only when `ColorProfile.PreserveRgb` is configured.
  3. **Stage 3 — Prepress stamping & packaging:** Apache PDFBox 3.x runs **strictly after** CMYK conversion so spot inks are never flattened to process color. It stamps exact `MediaBox` / `BleedBox` / `TrimBox`, named `/Separation` spot color spaces (e.g. `CutContour`, `KissCut`, `RDG_WHITE`) and PDF OCG layers with `OP=true` / `op=true` / `OPM=1` overprint and white-ink choke, optional press marks, and packages as `CombinedPdf`, `SeparatePrintAndCut`, `PrintOnly`, or `CutOnly` under private `production/<orderId>/<outputId>/<role>.pdf`.

---

## 6. Order intake lifecycle

![UML state machine, order intake lifecycle](img/arch-6-order-states.png)

All order state transitions are enforced purely inside `OrderingCore` (`modules/ordering/01-c-core`). Every valid transition appends an immutable `OrderStatusEvent(from, to, actor, note, occurredAt)` to `ordering.order_status_events` (insert-only) and publishes `OrderStatusChanged` on `EventBus`.

| State | Meaning | Reached by |
|---|---|---|
| `AwaitingPayment` | Initial state for prepaid methods (`PaymentStatus.Pending`: QR bank transfer, card) | `placeOrder` (non-invoice payment) |
| `Confirmed` | Payment confirmed or B2B invoice authorized (`PaymentStatus.Authorized`) | `placeOrder` (`InvoiceOnAccount`), or `confirmPayment` from `AwaitingPayment` |
| `Accepted` | Staff accepted the order into intake; artwork review & customer revisions remain open | `acceptOrder` from `AwaitingPayment` or `Confirmed` |
| `InProduction` | Active on press / RIP; cancellation is no longer permitted | `advanceStage` from `Confirmed` or `Accepted` |
| `ReadyForDispatch` | Printed and packed for courier hand-off or shop pickup | `advanceStage` from `Accepted` or `InProduction` |
| `Dispatched` | Handed to courier service | `advanceStage` from `ReadyForDispatch` |
| `OnHold(reason)` | Paused (e.g., artwork issue or customer query); saves `previousStatusBeforeHold` | `putOnHold` from any non-terminal active state |
| `Completed` | **Terminal** — order picked up or delivered and closed | `advanceStage` from `Dispatched`, or directly from `ReadyForDispatch` (shop pickup) |
| `Cancelled(reason)` | **Terminal** — only a payment status change to `Refunded` is permitted afterwards | `cancel` / `cancelByStaff` from `AwaitingPayment`, `Confirmed`, `Accepted`, or `OnHold` |

- **Decoupled payment confirmation:** staff can record `PaymentStatus.Confirmed` even after an order has already been moved to `Accepted`, `InProduction`, `ReadyForDispatch`, or `OnHold` — it records an audit event and emits `OrderPaymentStatusChanged` without regressing the production stage.
- **Lossless resume from hold:** `resumeFromHold` restores `previousStatusBeforeHold` (defaulting to `Accepted` if absent) and clears the hold marker.

---

## Module & runtime map

The repository is organized into four top-level folders whose layering rules are checked on every CI run by `./mill verifyDeps` (see [module-layout.md](module-layout.md) for the full rule list).

| Layer / Path | Role | Key Docs |
|---|---|---|
| `platform/{config,db,blob,mail,pdf}` | JVM infrastructure submodules wrapping third-party SDKs into Kyo APIs (zero domain imports) | [persistence-and-http-api.md](persistence-and-http-api.md) |
| `modules/{shared,api-kernel,json}` | Cross-compiled shared kernel, HTTP error/status conventions, and `kyo-schema` JSON codecs | [module-layout.md](module-layout.md) |
| `modules/<ctx>/{01-c-core,02-*}` | 9 isolated bounded contexts (`catalog`, `pricing`, `customers`, `identity`, `artwork`, `ordering`, `manufacturing`, `design`, `notifications`) | [design](../../modules/design/README.md) · [artwork](../../modules/artwork/README.md) · [notifications](../../modules/notifications/README.md) |
| `modules/{storefront,backoffice}/*` | Two BFFs split into `01-c-api` (facade contract), `01-c-core` (`*FacadeLive`), `01-i-http-api` (wire DTOs), `02-i-http` (`kyo-http` routes) | [persistence-and-http-api.md](persistence-and-http-api.md) |
| `ui/{kit,shared,configurator,storefront,calculator,backoffice,studio,browser,http-client,e2e}` | Cross-compiled Kyo UI libraries (`ui/kit` is domain-free; shared sources contain zero `org.scalajs.dom` imports; tested on JVM) | [ui-design-system.md](ui-design-system.md) |
| `apps/runtime/{wiring,seed,demo-data,showcase}` | Single `AppAssembly` service graph, prod bootstrap seeds, demo-only fixtures, and in-memory `SampleShowcaseRuntime` | [module-layout.md](module-layout.md) |
| `apps/server/{core,prod,dev}` | `ApiHttpServer` + background fibers (`core`), single staging/prod binary (`ProdMain`), and local dev runners (`MemoryMain`, `DevPostgresMain`) | [staging-deployment.md](../../deploy/staging/staging-deployment.md) |
| `apps/web/{demo,demo-calculator,storefront,backoffice,calculator,studio}` | Thin per-mode Scala.js entrypoints (one bundle per app × mode; strict compile-time separation between HTTP and in-memory) | [HOW_TO_RUN.md](../../HOW_TO_RUN.md) |
