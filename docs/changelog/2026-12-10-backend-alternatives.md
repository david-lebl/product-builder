# 2026-12-10 — Backend Alternatives: `kyo-backend` & `zio-backend`

**PR:** [#308](https://github.com/david-lebl/product-builder/pull/308)
**Author:** Claude (agent)
**Type:** docs

## Summary

`develop` keeps its Kyo backend. A complete ZIO rewrite of the same backend (#306 + #307) becomes an alternative on
the `zio-backend` branch instead of replacing it, and the current Kyo backend is snapshotted as `kyo-backend`. The
new `docs/backend-alternatives/` folder documents both, compares them with benchmarks, and sets the rules for future
rewrites (cats-effect, …).

## Changes Made

- **Branches**: `kyo-backend` (= `develop` @ `6024fb4a`) and `zio-backend` (= #307 @ `dada046a`, which includes #306).
- **docs/backend-alternatives/**:
  - `README.md`: alternatives table, history, rules, how to add an alternative or move `develop` to one.
  - `kyo-backend.md` and `zio-backend.md`.
  - `benchmarks.md`: Kyo vs ZIO vs ZIO + jsoniter, with the method.
- **docs/analysis/zio-ecosystem-findings.md** (new, 19 entries) and **kyo-ecosystem-findings.md** #22 (kyo-zio lifts a
  ZIO value instead of running it).
- **scripts/backend-bench/**: `Load.java` (HTTP/1.1 closed-loop load generator), `start_server.py` (start-up time +
  pid), `upload.py` (staged upload timing).
- **README.md** (*Backend alternatives* section + documentation link), **CLAUDE.md** (pointer), **docs/INDEX.md**.
- **Test fix**: `StorefrontUiSpec` "Configurator numeric inputs…" read the quote without awaiting the background
  load (`state.settled`), so it failed now and then. The race was found while measuring the ZIO branch.

## Decisions & Rationale

- **Branches named `<stack>-backend`, documents on `develop`**: the comparison and the findings stay visible
  wherever development continues, and every stack, including the current one, has a branch to return to.
- **Library findings stay in `docs/analysis/<stack>-ecosystem-findings.md`**, next to the existing Kyo document,
  in the same format.
- **Benchmark scripts committed**, so the next alternative is measured the same way.

## Follow-up Items

- [ ] Decide what happens to PRs #306 / #307: close them in favour of `zio-backend`, or retarget them onto it.
- [ ] Report the upstream-worthy findings (zio-http #1–#3, zio-schema #8, jsoniter #13, kyo-zio #22).
