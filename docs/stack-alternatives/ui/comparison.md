# UI Comparison: Kyo UI vs Laminar

Measured 2026-12-10 on one machine in one session: `kyo-ui` (= `develop` @ `964c4376`) and `laminar-ui` (@ `1335591e`,
based on `6024fb4a`; the two bases differ only in docs and one test line). Method and reproduction at the end.

## Browser bundles (`fullLinkJS`)

Raw / gzip -9 / brotli -q 11, in MB, of `out/apps/web/<bundle>/fullLinkJS.dest/main.js`.

| Bundle | Kyo UI | Laminar | Change (raw / gzip / brotli) |
|---|---|---|---|
| demo (storefront + backoffice, in-memory) | 8.52 / 1.64 / 1.13 | 6.03 / **1.28** / **0.90** | −29 % / −22 % / −21 % |
| demo-calculator | 3.67 / 0.84 / 0.62 | 2.28 / **0.57** / **0.43** | −38 % / −32 % / −30 % |
| storefront (HTTP) | 8.19 / 1.36 / 0.88 | 6.44 / **1.09** / **0.70** | −21 % / −20 % / −20 % |
| backoffice (HTTP) | 9.23 / 1.49 / 0.96 | 7.48 / **1.22** / **0.78** | −19 % / −19 % / −19 % |
| calculator (HTTP) | 5.36 / 0.95 / 0.63 | 4.25 / **0.75** / **0.50** | −21 % / −21 % / −21 % |
| studio | 5.25 / 1.01 / 0.71 | 4.09 / **0.80** / **0.57** | −22 % / −21 % / −19 % |
| **all six** | 40.2 / 7.29 / 4.94 | 30.6 / **5.70** / **3.88** | −24 % / −22 % / −21 % |

`fastLinkJS` (development) bundles shrink by about the same share: demo 50.4 → 33.1 MB raw, 4.68 → 3.02 MB gzip.

**Laminar on cats-effect** (the `cats-backend` follow-up, 2026-12-12, same machine, a later session): the same
Laminar UI with its workflows on `IO`, over the cats-effect backend instead of Kyo — so the numbers include the
smaller cats-effect domain code, not only the UI change.

| Bundle | Laminar (Kyo backend) | Laminar on cats-effect | Change (raw / gzip / brotli) |
|---|---|---|---|
| demo | 6.03 / 1.28 / 0.90 | 3.14 / **0.81** / **0.61** | −48 % / −37 % / −32 % |
| demo-calculator | 2.28 / 0.57 / 0.43 | 1.78 / **0.48** / **0.36** | −22 % / −16 % / −15 % |
| storefront (HTTP) | 6.44 / 1.09 / 0.70 | 2.35 / **0.58** / **0.44** | −63 % / −46 % / −37 % |
| backoffice (HTTP) | 7.48 / 1.22 / 0.78 | 2.58 / **0.63** / **0.47** | −66 % / −49 % / −40 % |
| calculator (HTTP) | 4.25 / 0.75 / 0.50 | 1.70 / **0.43** / **0.33** | −60 % / −42 % / −34 % |
| studio | 4.09 / 0.80 / 0.57 | 1.97 / **0.51** / **0.39** | −52 % / −36 % / −32 % |
| **all six** | 30.6 / 5.70 / 3.88 | 13.5 / **3.44** / **2.61** | −56 % / −40 % / −33 % |

All six `fullLinkJS` links took 57 s (one per invocation, warm daemon).

## Build and test times

Wall-clock seconds, `./mill` with a warm daemon; everything outside `ui/` and `apps/web/` cached.

| | Kyo UI | Laminar | Notes |
|---|---|---|---|
| Compile `ui/` + `apps/web/` from clean, tests included (`./mill clean ui; ./mill clean apps.web; ./mill __.compile`) | 104–278 (4 rounds, median 231) | **60–64** (2 rounds) | Kyo UI compiles every UI library twice (JVM + JS) |
| `fullLinkJS`, all six bundles, one per invocation | 150.7 | **114.9** | sum of the six links |
| UI tests right after the clean compile (six suites, one per invocation; test sources already compiled) | 87.5 / 119.6 | **22.3 / 20.7** | two rounds; Kyo UI's storefront and backoffice suites took 36–50 s each on their first run |
| UI tests, warm (six suites, nothing to recompile) | **8.3** | 9.5 | Laminar links nothing new but starts Node + jsdom per suite |

Test cases (kit / storefront / calculator / backoffice / studio / e2e): Kyo UI 9 / 42 / 2 / 27 / 12 / 4 = **96**;
Laminar 14 / 42 / 2 / 27 / 12 / 4 = **101** (the same scenarios plus five `RenderSpec` regression cases).

The clean-compile numbers varied a lot between Kyo UI rounds (cause unclear; another session's Mill daemon shared the
machine), but every round was well above Laminar's: Laminar compiles each UI library once, for Scala.js only.

## Code size

| | Kyo UI | Laminar |
|---|---|---|
| `ui/**/src/main` Scala lines (files) | 34,588 (108) | 35,356 (114), +2 % |
| `ui/**/src/test` Scala lines (files) | 4,433 (14) | 4,552 (15) |
| Kyo ↔ UI bridge in the kit (`dsl`, `state`, `task`) | not needed | 585 lines |
| Fluent parser | kyo-i18n | 84 lines (`ui/kit/…/i18n/Fluent.scala`) |
| Extra toolchain | none | Node 22+, `npm ci` (jsdom 26.1.0) |

## Qualitative

| | Kyo UI | Laminar |
|---|---|---|
| Effect systems in the browser | one (Kyo) | two models: Airstream for UI state, Kyo for the facades, bridged in the kit |
| Slow handler | blocks every later event of the page ([Kyo #23](../../analysis/kyo-ecosystem-findings.md)) | cannot block other events |
| DOM updates | regions re-rendered as HTML and morphed | only the nodes a signal feeds |
| Styles | typed `kyo.Style`, some CSS missing (Kyo #21, #25) | CSS strings, any CSS, unchecked |
| Tests run | the JVM (misses Scala.js-only failures, Kyo #28) | the linked Scala.js code on Node + jsdom |
| Main footgun | awaiting I/O in a handler (#23) | a shared `child <--` region re-wrapped on mount ([Laminar #1](../../analysis/laminar-ecosystem-findings.md)) |
| Library maturity | 1.0.0-RC7, young | 17.x, stable, widely used |

## Method

- **Machine:** 12-core Apple Silicon, 32 GB RAM, macOS; Mill 1.1.3 on Temurin 25.0.1 (`-Xmx6g`), Node 22.24.0.
  Another session's Mill daemon was running.
- **Checkouts:** one worktree, measured one branch after the other (never in parallel): first `laminar-ui`, then
  `kyo-ui`. Each started with `./mill __.compile` so nothing outside the UI was recompiled during measurement.
- **Bundles:** `./mill apps.web.<bundle>.fullLinkJS`, one bundle per invocation; `stat -f %z`, `gzip -9 -c | wc -c`,
  `brotli -c -q 11 | wc -c` on `main.js`. Link times are single runs.
- **Compile from clean:** `./mill clean ui; ./mill clean apps.web`, then `./mill __.compile`, repeated per round:
  two rounds for Laminar, four for Kyo UI (its first two rounds' test timings were lost to a script error, so it
  was measured again). All rounds are reported.
- **Tests:** `ui.{kit,storefront,calculator,backoffice,studio}.test` + `ui.e2e.test` (Laminar) and
  `ui.{kit,storefront,calculator,backoffice,studio}.jvm.test` + `ui.e2e.test` (Kyo UI), one per invocation, timed
  with the shell's `time`: right after the clean compile (includes compiling and linking the tests), and again warm.
- **Lines:** `git grep -c '' <rev> -- 'ui/**/src/main/**.scala'` (and `src/test`).

Re-measure after a refresh of either branch that touches the kit or the dependencies, and add a column for every new
UI alternative.
