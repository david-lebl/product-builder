# Troubleshooting

> Known problems and their solutions. Add an entry when you run into and solve a new one (template at the end).

---

## Setup & build

### `node` or `pnpm` not found, `SyntaxError` on TypeScript syntax, `jsdom` missing

**Cause:** Node older than 24 (which runs `.ts` files directly), or dependencies not installed.

**Solution:** Install Node 24 and pnpm (`corepack enable`), then `pnpm install`.

---

### `ERR_UNSUPPORTED_TYPESCRIPT_SYNTAX`

**Cause:** Node only strips types. Enums, namespaces and constructor parameter properties need code generation.

**Solution:** Use `z.enum` or a union, plain modules, and explicit fields. Relative imports need their `.ts` / `.tsx` extension.

---

### `pnpm build:server`: `import.meta.… does not work in the single-file server bundle`

**Cause:** The server is bundled into one file, where paths relative to a source file no longer exist.

**Solution:** The build inlines SQL scripts only when they are found through exactly
`join(import.meta.dirname, '../migrations')`. Embed other resources as modules.

**Files:** `scripts/build-server.ts`

---

### The server refuses to start after a migration was edited

**Cause:** Applied migrations are stored with a checksum; a changed script no longer matches.

**Solution:** Add a new `V<n>__….sql` instead. For a local database that may be lost: `docker compose down -v`.

**Files:** `platform/db/src/migrations.ts`

---

## Tests

### Testcontainers: `Could not find a working container runtime strategy`

**Cause:** Docker is not running, or its socket is not at the default place. Colima's default profile
(`~/.colima/default/docker.sock`) is found automatically, other profiles are not.

**Solution:** Start Docker (`colima start`), or set the socket:

```bash
export DOCKER_HOST="unix://$HOME/.colima/<profile>/docker.sock"
export TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock
```

Or use an existing server; the role needs `CREATEDB`, each spec creates and drops its own database:
`TEST_DATABASE_URL=postgresql://user:pw@127.0.0.1:5432/postgres pnpm test`

**Files:** `platform/db/src/testing.ts`

---

### PostgreSQL tests: `ECONNREFUSED 127.0.0.1:<port>` although the container runs

**Cause:** The Docker VM (seen with Colima) stopped forwarding newly published ports to the host.

**Solution:** `colima restart`, or `TEST_DATABASE_URL` as above.

---

## Domain & pricing

### The price does not change with the production speed

**Cause:** The active pricelist has no `speedPolicies` entry for that speed; the engine then uses × 1.

**Solution:** Add the policy to every pricelist in `apps/runtime/seed/src/data/`, or in the backoffice for an existing database.

---

### Ink or finish cost is missing from the price, without an error

**Cause:** There is no `InkRate` for that printing method and ink configuration (or no `FinishRate` / `FinishTypeRate`). Only a
missing material rate is an error; other lines are left out.

**Solution:** Add the rate, or exclude the combination with a compatibility rule (as `rule-stickers-vinyl-requires-large-format`
does).

**Files:** `modules/pricing/01-c-core/src/pricing-engine.ts`, `apps/runtime/seed/src/data/ruleset.json`

---

### `MissingDiscreteRate` for creasing or grommets

**Cause:** `ByDiscreteParam` rates are exact lookups (crease count, spacing in mm); the pricelist has no entry for that value.

**Solution:** Add the value to the rate table, or limit the parameter with a rule (`FinishParamMax`).

---

### Seed changes do not appear

**Cause:** A PostgreSQL database is seeded once, when it is empty.

**Solution:** Use the in-memory server or a fresh database, or change the data in the backoffice.

---

## API & files

### A frontend on another origin can't load data (CORS)

**Symptom:** The catalog loads, but quotes, cart and login fail with *"Response to preflight request doesn't pass access control
check"*.

**Cause:** Browsers send an `OPTIONS` preflight before JSON requests and requests with `Authorization` or `X-Order-Key`. Only the
headers listed in `cors.ts` are allowed.

**Solution:** Set the allowed origin, add a new request header to `allowedHeaders`, and check with:

```bash
curl -i -X OPTIONS localhost:8080/api/v1/storefront/builder/quote \
  -H "Origin: http://localhost:3000" -H "Access-Control-Request-Method: POST" \
  -H "Access-Control-Request-Headers: content-type,authorization"
```

**Files:** `apps/server/core/src/cors.ts`

---

### Artwork upload is rejected / "This file type is not accepted"

**Cause:** The content is checked (`FileFormat.sniff`) against `ArtworkStoragePolicy.default`; file name and declared type are
ignored.

**Solution:** Use a real file (tests: a payload starting with `%PDF-1.7`), or add the format or a higher size limit to the policy.

**Files:** `modules/artwork/01-c-core/src/storage-policy.ts`

---

## UI

### An older response overwrites a newer one

**Cause:** A load was started from an event handler; a slower earlier request finished last.

**Solution:** Handlers change state; loads that depend on it go through `Loaders.latest(key, (value, signal) => …)`, which aborts and
ignores superseded ones. Tests await `loaders.settled()`.

**Files:** `ui/kit/src/reactive/loaders.ts`

---

### A component does not update

**Cause:** Props were destructured, or a value was read once outside JSX or a tracked function, or with `peek()`.

**Solution:** Read `props.x` and `state.x()` where they are used; derive values with functions or `derived`.

---

### Children are stacked instead of being in a row

**Cause:** The kit's base CSS makes `div`, `header` and `section` flex columns.

**Solution:** Set `'flex-direction': 'row'` explicitly. For fields side by side use `mp-field-row`; a `flex-basis` on a field in a
column would become its height.

**Files:** `ui/kit/src/theme/kit-theme.ts`

---

### The configurator's draft resets right after opening the builder

**Cause:** Entering a different builder route starts a fresh product.

**Solution:** Load a cart line or proposal *after* `await navigate(…)`. Navigating to the route already shown keeps the draft.

**Files:** `ui/storefront/src/storefront-state.ts`

---

### `‹some-key›` is shown instead of a text

**Cause:** The Fluent key is missing in the current language.

**Solution:** Add it to both `en.ftl.ts` and `cs.ftl.ts` of the lowest library using it.

---

## Entry template

```markdown
### Short descriptive title

**Symptom:** What you observe (error message, unexpected behaviour).

**Cause:** Why it happens (if known).

**Solution:** Step-by-step fix.

**Files:** Relevant paths (optional).
```
