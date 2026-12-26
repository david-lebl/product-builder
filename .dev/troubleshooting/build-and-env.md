# Troubleshooting: Build, Mill & Environment

Back to [Troubleshooting Index](README.md).

---

### Mill StackOverflow on `DeriveJsonCodec.gen[PricingRule]`

**Symptom:** JVM StackOverflow error when compiling with Mill, specifically when the Scala 3 compiler expands macros for `PricingRule` (19+ enum variants).

**Solution:** The file `.mill-jvm-opts` must contain `-Xss8m` to increase the JVM stack size. This file is committed to the repo and must not be removed or added to `.gitignore`.

**Files:** `.mill-jvm-opts`, `.gitignore`

---

### `OutOfMemoryError: Java heap space` while linking Scala.js bundles

**Symptom:** `./mill '{ui,ui-admin,ui-calculator,ui-editor}.fastLinkJS'` (CI step "Link Scala.js bundles", or `./scripts/dev.scala site`) fails with `java.lang.OutOfMemoryError: Java heap space` in `org.scalajs.linker.backend.javascript.ByteArrayWriter` / `SourceMapWriter`.

**Cause:** The Scala.js linker runs inside the Mill daemon JVM. Without `-Xmx` the JVM caps its heap at ¼ of physical RAM (4 GB on the 16 GB `ubuntu-latest` runner). The four bundles are linked in parallel and each one, with its source map, is held in memory while it is written (fastLink output is 60–107 MB of JS plus 38–57 MB of source map per bundle). After `__.compile` and `__.test` have already filled the daemon, 4 GB is not enough.

**Solution:** `.mill-jvm-opts` sets `-Xmx6g` (next to `-Xss8m`). Mill restarts the daemon when this file changes. If a bundle grows enough to hit the limit again, raise `-Xmx` or link with fewer parallel jobs (`./mill -j 2 …`).

**Production variant (`fullLinkJS`, deploy workflows):** 6 GB is still not enough for four parallel `fullLinkJS` runs (optimizer + Closure Compiler per bundle; the log ends with `Emitter: Class tree cache stats …` then `OutOfMemoryError`). `./scripts/dev.scala site` (and multi-app `--prod` builds) therefore compiles the apps in one parallel invocation, then links each production bundle in its own `./mill <app>.fullLinkJS` and runs `./mill shutdown` after each, so every link starts in a fresh daemon with the full heap and no linker caches from the previous bundle.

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

**Symptom:** `./mill __.compile` fails in `ui.kit.jvm.compile` (or any Kyo module) with
*"kyo/Frame$package$Frame$ has been compiled by a more recent version of the Java Runtime (class file version 69.0), this version of the Java Runtime only recognizes class file versions up to 61.0"*.

**Cause:** Kyo 1.0.0-RC7 targets JDK 25, but the shell's default `java` (and therefore the Mill daemon) is an older JDK (here 17). Kyo macros run inside the compiler and can't load the class files.

**Solution:** Fixed permanently — the `build.mill` header pins `//| mill-jvm-version: temurin:25.0.1` (it used to be `system`, i.e. "whatever `java` is on `PATH`"). The `./mill` launcher downloads that JDK via Coursier once (cached under `~/Library/Caches/Coursier/arc` on macOS) and runs the daemon, compiler and tests on it, so the shell's `java`/`JAVA_HOME` no longer matter. If you still see this error, check the header wasn't reverted to `system`, then restart the daemon: `./mill shutdown && ./mill __.compile`.

**Files:** `build.mill`

---

### PostgreSQL tests: `Connect to 127.0.0.1:<port> failed … Connection refused` (Colima / Docker VM)

**Symptom:** The kyo-pod container starts and is healthy, but every connection to its mapped port is refused.

**Cause:** The Docker VM (seen with Colima/Lima) stopped forwarding newly published ports to the host — even `docker run -p 5432 postgres` is unreachable. Not a code problem.

**Solution:** Restart the VM (`colima restart`), or point the tests at a reachable server:
`TEST_DATABASE_URL=postgresql://user:pw@127.0.0.1:5432/postgres ./mill __.test` (role needs `CREATEDB`; each test creates and later drops its own database).

**Files:** `platform/db/src/test/scala/mpbuilder/platform/db/PostgresTestSupport.scala`

---

### Agent sandbox restrictions

- **Cannot push directly:** Direct `git push` may fail in sandboxed agent environments — use the environment's progress/PR tool if provided, or leave commits locally for the user.
- **Cannot read `.github/agents/`:** Security restriction in some sandboxes; use `CLAUDE.md` and `AGENTS.md` for agent configuration instead.
