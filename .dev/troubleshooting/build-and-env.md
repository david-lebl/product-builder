# Troubleshooting: Build, Mill & Environment

Back to [Troubleshooting Index](README.md).

---

### Mill StackOverflow on `DeriveJsonCodec.gen[PricingRule]`

**Symptom:** JVM StackOverflow error when compiling with Mill, specifically when the Scala 3 compiler expands macros for `PricingRule` (19+ enum variants).

**Solution:** The file `.mill-jvm-opts` must contain `-Xss8m` to increase the JVM stack size. This file is committed to the repo and must not be removed or added to `.gitignore`.

**Files:** `.mill-jvm-opts`, `.gitignore`

---

### `OutOfMemoryError: Java heap space` while linking Scala.js bundles

**Symptom:** `./mill 'apps.web._.fastLinkJS'` (CI step "Link Scala.js bundles", or `./scripts/dev.scala site`) fails with `java.lang.OutOfMemoryError: Java heap space` in `org.scalajs.linker.backend.javascript.ByteArrayWriter` / `SourceMapWriter`.

**Cause:** The Scala.js linker runs inside the Mill daemon JVM. Without `-Xmx` the JVM caps its heap at ¼ of physical RAM (4 GB on the 16 GB `ubuntu-latest` runner).

**Solution:** `.mill-jvm-opts` sets `-Xmx6g` (next to `-Xss8m`). For `fullLinkJS`, link each production bundle in its own `./mill <app>.fullLinkJS` invocation and run `./mill shutdown` between bundles.

**Files:** `.mill-jvm-opts`, `scripts/dev.scala`

---

### Mill not pre-installed in CI/sandbox environments

**Symptom:** `mill: command not found` in CI or sandbox.

**Solution:** CI installs Mill 1.1.3 via:
```bash
curl -fL "https://repo1.maven.org/maven2/com/lihaoyi/mill-dist/1.1.3/mill-dist-1.1.3-mill.sh" -o /usr/local/bin/mill
chmod +x /usr/local/bin/mill
```
Note: Use the `-mill.sh` suffix for Linux (not `.exe`).

**Files:** `.github/workflows/ci.yml`

---

### Mill compile fails with `UnsupportedClassVersionError` (class file version 69.0)

**Symptom:** `./mill __.compile` fails with an unsupported class file version error because the shell's default `java` is older than JDK 25.

**Solution:** Leave `//| mill-jvm-version: temurin:25.0.1` pinned at the top of `build.mill`, then restart the daemon: `./mill shutdown && ./mill __.compile`.

**Files:** `build.mill`

---

### PostgreSQL tests: `Connect to 127.0.0.1:<port> failed … Connection refused` (Colima / Docker VM)

**Symptom:** The PostgreSQL container starts and is healthy, but every connection to its mapped port is refused.

**Cause:** The Docker VM (seen with Colima/Lima) stopped forwarding newly published ports to the host.

**Solution:** Restart the VM (`colima restart`), or point tests at a reachable server:
`TEST_DATABASE_URL=postgresql://user:pw@127.0.0.1:5432/postgres ./mill __.test` (role needs `CREATEDB`).

**Files:** `platform/db/src/test/scala/mpbuilder/platform/db/PostgresTestSupport.scala`

---

### UI tests: `Cannot run program "node"` / `Cannot find module 'jsdom'`

**Symptom:** `./mill ui.<lib>.test` fails before running any test.

**Cause:** The `ui/*` suites are Scala.js tests on Node + jsdom. `node` is looked up in the *invoking shell's* `NODE` / `PATH` (`UiJsTests.jsEnvConfig`, a `Task.Input`), and jsdom comes from the repository's `node_modules`.

**Solution:** Install Node (22+), run `npm ci` once at the repository root, and make `node` available on `PATH` (or point `NODE` at the executable) in the shell that runs `./mill`.

**Files:** `build.mill` (`UiJsTests`), `package.json`, `ui/jsdom-setup.js`

---

### UI tests crash with `ECONNREFUSED` (jsdom fetching `<img>` / `<iframe>` sources)

**Symptom:** A UI suite aborts with an unhandled `ECONNREFUSED` after rendering images or the Design Studio iframe.

**Cause:** `scalajs-env-jsdom-nodejs` creates the window with `resources: "usable"`, so jsdom fetches every `src`.

**Solution:** `ui/jsdom-setup.js` (preloaded with `--require`) makes jsdom's resource loader skip `http(s):` URLs; the test bundle itself is a `file:` script and still loads.

**Files:** `ui/jsdom-setup.js`, `build.mill` (`UiJsTests.jsEnvConfig`)

---

### Agent sandbox restrictions

- **Cannot push directly:** Direct `git push` may fail in sandboxed agent environments — use the environment's progress/PR tool if provided, or leave commits locally for the user.
- **Cannot read `.github/agents/`:** Security restriction in some sandboxes; use `CLAUDE.md` and `AGENTS.md` for agent configuration instead.
