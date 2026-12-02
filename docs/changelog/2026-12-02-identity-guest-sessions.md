# 2026-12-02 — Guest Sessions in Identity

**PR:** t3/identity-guest-sessions
**Author:** agent
**Type:** feature

## Summary

Added anonymous guest-session primitives to the shared kernel and `identity` bounded context (`GuestId`, `Shopper`, `SessionSubject`, `IdentityService.startGuestSession`, `identity.sessions` guest persistence, and startup/hourly `purgeEndedSessions`) without altering storefront or cart behavior yet.

## Changes Made

- `backend/shared/src/main/scala/mpbuilder/shared/Ids.scala`, `backend/json/.../SharedCodecs.scala`, `backend/platform/.../SqlColumns.scala`, `SharedPrimitivesSpec.scala`: added `GuestId` and `Shopper` (`Guest(GuestId)` | `Customer(CustomerId)`) with a single canonical storage encoding (`storageKind` / `storageRef` / `fromStorage`).
- `backend/identity/01-c-core/src/main/scala/mpbuilder/identity/{IdentityApi.scala,core/IdentityCore.scala}`, `IdentityCodecs.scala`: introduced `SessionSubject` (`Guest` | `Authenticated`), updated `AuthSession` with `Option` helpers (`principal`, `authMethod`, `customerId`, `employee`, `displayName`, `shopper`, `isGuest`, `isAuthenticated`), and updated `backoffice`, `storefront`, `sample`, and `ui-core` callers.
- `IdentityService.startGuestSession`: added `TokenGenerator.generateGuestId` and `IdentityConfig.guestSessionTtl` (`30.days`), issuing guest sessions without emitting `UserLoggedIn`/`UserLoggedOut` events.
- `backend/identity/02-o-db/.../V1__identity.sql`, `PostgresIdentityRepositories.scala`, `IdentityRepositoryContractSpec.scala`: updated `identity.sessions` in-place with `subject_kind`/`subject_ref`, nullable principal/method columns guarded by a `CHECK` constraint, and `deleteEnded(now)`.
- `backend/app/src/main/scala/mpbuilder/app/{AppRuntime.scala,Main.scala}`: exposed `identity` on `AppRuntime` and scheduled `purgeEndedSessions` at startup and hourly inside the app scope.
- `docs/backend-persistence-and-http-api.md`: documented guest session persistence and periodic cleanup.

## Decisions & Rationale

- Defining `Shopper.storageKind` / `Shopper.storageRef` / `Shopper.fromStorage` once in `backend/shared` guarantees `identity`, `artwork`, and `ordering` share the exact same database representation.
- Editing `V1__identity.sql` in-place follows `CLAUDE.md` pre-deployment conventions; local dev databases need to be reset.

## Issues Encountered

- None.

## Follow-up Items

- [ ] Wire single storefront session and draft artwork ownership in PR 3.
- [ ] Key carts by `Shopper` in PR 4.
