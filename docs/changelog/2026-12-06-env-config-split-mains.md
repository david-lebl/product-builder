# 2026-12-06 — Split prod/dev composition roots & env-only typed config

**PR:** #253 (supersedes #254)
**Author:** Claude
**Type:** refactoring

## Summary

The backend now has a production binary (`backend.app`, `mpbuilder.app.ProdMain`) with no dependency on `backend.sample`, and separate dev entrypoints (`backend.app-dev`: `MemoryMain`, `DevPostgresMain`). Configuration is read from environment variables only, through a small composable `EnvReader`, into one typed config per entrypoint.

## Changes Made

- New modules: `backend/catalog-seed`, `backend/app-wiring`, `backend/app-server`, `backend/app-dev` (see `CLAUDE.md`).
- `mpbuilder.platform.config.EnvReader`: typed values through Kyo's `System.Parser` (same instances as `kyo.System.env`), `optional` / `required` / `withDefault` / `csv` / `oneOf`, and `EnvReader.product[Config]` (built from the case class's `Mirror`) which builds a config and reports every invalid variable at once.
- `mpbuilder.app.ConfigReaders` is the ONLY place that knows env-var names (`HOST`, `PORT`, `CORS_ORIGINS`, `DATABASE_*`, `BLOB_*`, `MAIL*`, `SMTP_*`, `STOREFRONT_URL`); `DbConfig`, `SmtpConfig`, `EmailEnvelopeConfig` are plain typed configs again.
- `ProdConfig(http, db, blobs, mail: MailConfig[ProdMailMode], branding)`, `MemoryConfig`, `DevPostgresConfig`; `MailConfig.notificationSender` shares the SMTP / file-drop / log sender wiring between prod and dev.
- Fixed policies (`ArtworkStoragePolicy`, rate limits) are no longer config fields; runtimes use the defaults.
- Dev seeding moved to `DemoSeeder` + `mpbuilder.<ctx>.dev.*DevSeeder`.

## Decisions & Rationale

- **Env vars over HOCON (#254):** deployment (Docker / staging compose) only sets env vars. HOCON added `com.typesafe:config`, declared every key twice in `application.conf`, and needed ~150 lines of schema-guided coercion because env values reach HOCON as strings.
- **Kyo has no config loader:** `kyo.System.env[A]` parses one variable but stops at the first error; `kyo-config` (`StaticFlag`) derives env names from the Scala object's full name (`MPBUILDER_..._PORT`), so it can't keep `DATABASE_URL` etc., and it's meant for feature flags. `EnvReader` reuses `System.Parser` and adds error accumulation.

## Breaking changes

- `mpbuilder.app.Main` / `AppConfig` / `--storage` flag removed; use `ProdMain`, `MemoryMain`, `DevPostgresMain`.
- `DbConfig.fromEnv`, `SmtpConfig.fromEnv`, `EmailEnvelopeConfig.reader` removed (use `ConfigReaders`).
