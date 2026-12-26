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

### Testcontainers: `Could not find a valid Docker environment` (colima)

**Symptom:** PostgreSQL-backed test suites fail at start-up although `docker ps` works in the shell.

**Cause:** colima (and other non-default Docker contexts) expose the socket somewhere other than `/var/run/docker.sock`; the forked test JVM doesn't know the active Docker context.

**Solution:** `build.mill`'s `dockerTestEnv` reads the active context's endpoint (`docker context inspect`) and passes it to backend test JVMs as `DOCKER_HOST` (+ `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE` for Ryuk). An explicit `DOCKER_HOST` or `TEST_DATABASE_URL` takes precedence.

**Files:** `build.mill`, `platform/db/src/test/scala/mpbuilder/platform/db/PostgresTestSupport.scala`

---

### Scala.js UI tests fail with `Cannot find module 'jsdom'` or `node: command not found`

**Symptom:** `./mill ui.<lib>.test` fails before running specs with a Node or `jsdom` resolution error.

**Cause:** UI specs run on Scala.js under Mill's `JsEnvConfig.JsDom`, which launches Node.js with `NODE_PATH=<repo>/node_modules`.

**Solution:** Ensure Node.js (v24+) is on `PATH` and run `npm ci` at the repository root to populate `node_modules/jsdom`.

**Files:** `package.json`, `build.mill` (`UiJsModule.UiTests`)

---

### Agent sandbox restrictions

- **Cannot push directly:** Direct `git push` may fail in sandboxed agent environments — use the environment's progress/PR tool if provided, or leave commits locally for the user.
- **Cannot read `.github/agents/`:** Security restriction in some sandboxes; use `CLAUDE.md` and `AGENTS.md` for agent configuration instead.
