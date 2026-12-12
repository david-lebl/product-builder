# Staging Deployment Guide (Cloudflare Access + Docker Compose)

This guide explains how to deploy PrintCraft Studio to a private **staging environment** behind **Cloudflare Tunnel + Cloudflare Access**, using the exact same Docker Compose stack on either a **Google Cloud VM** or an **On-Premises Linux server**.

---

## Architecture Overview

```
Browser (Authorized Tester)
   │  HTTPS + Cloudflare Access Login Gate (staging.yourdomain.com)
   ▼
Cloudflare Edge
   │  Outbound encrypted tunnel (zero open inbound ports!)
   ▼
cloudflared container
   ▼
web container (Caddy 2, port 80 internal)
   ├── /*            -> Static HTTP-only Scala.js bundles (`site-prod`): / storefront, /admin/ backoffice,
   │                    /calculator/ calculator, /editor/ Design Studio
   ├── /env-config.js -> Runtime `window.__API_BASE_URL__ = "/";` (the studio's server-sync switch; the other
   │                    bundles default to the page origin anyway)
   └── /api/*, /docs, /openapi.json, /healthz, /readyz -> backend:8080
        ▼
backend container (Temurin 25 JRE + Tapir / http4s API)
   ├── postgres:5432 (PostgreSQL 17, auto-migrates on boot)
   └── /data/blobs   (Docker volume for uploaded artwork files)
```

### Why Same-Origin Routing Matters
Both the static SPAs and `/api/v1/*` are served under **one hostname** (`https://staging.yourdomain.com`). This ensures:
1. Browsers automatically include Cloudflare Access's `CF_Authorization` cookie on API `fetch` calls and `/api/v1/blobs/*` images.
2. The Design Studio iframe (`/editor/`) shares the Storefront's origin (`postMessage` security check passes).
3. No CORS configuration issues.

---

## Branch & Image Tag Strategy (Manual Confirmation)

To save GitHub Actions compute minutes and container registry storage, Docker images are **only built and pushed when you manually trigger** [publish-images.yml](../../.github/workflows/publish-images.yml) (nothing runs automatically on `git push`).

How to publish a new build:
1. Open **GitHub → Actions → Publish Docker Images (GHCR) → Run workflow**.
2. Select the branch (`develop` for staging, `main` for production) and leave `target` on `auto` (or override it).
3. Click **Run workflow** to confirm — CI runs tests, builds multi-arch (`linux/amd64` + `linux/arm64`) images, and pushes them to **GitHub Container Registry (`ghcr.io`)**:

| Branch / Target | Environment | Published Image Tags |
|---|---|---|
| `develop` (`target=auto` or `staging`) | **Staging** | `:staging`, `:staging-<short-sha>` |
| `main` (`target=auto` or `prod`) | **Production** | `:prod`, `:latest`, `:prod-<short-sha>` |
| Other branch (`target=auto`) | Ad-hoc test | `:sha-<short-sha>` (plus optional `extra_tag`) |

Images:
- `ghcr.io/david-lebl/product-builder-backend`
- `ghcr.io/david-lebl/product-builder-web`

---

## 1. Local Smoke Test (Before Touching Any Server)

Build both images locally (use `--fast` for quick iteration, or omit `--fast` for full production JS bundles):

```bash
./scripts/build-docker.sh --fast
```

Run the staging Compose stack locally on `http://localhost:8088` (Cloudflare Tunnel is disabled by `docker-compose.local.yml`):

```bash
POSTGRES_PASSWORD=local docker compose \
  -f deploy/staging/docker-compose.yml \
  -f deploy/staging/docker-compose.local.yml \
  up
```

Verify in your browser:
- Storefront: `http://localhost:8088/`
- Staff Backoffice: `http://localhost:8088/admin/` (the storefront's "Admin" link)
- Design Studio: `http://localhost:8088/editor/`
- Price Calculator: `http://localhost:8088/calculator/`
- Swagger UI: `http://localhost:8088/docs`
- Health / Readiness: `http://localhost:8088/healthz` and `http://localhost:8088/readyz`

Stop and clean up local test volumes:
```bash
POSTGRES_PASSWORD=local docker compose \
  -f deploy/staging/docker-compose.yml \
  -f deploy/staging/docker-compose.local.yml \
  down -v
```

---

## 2. One-Time Cloudflare Tunnel & Access Setup

1. Ensure your domain's DNS is managed by Cloudflare (Free plan works) and activate **Cloudflare Zero Trust** (Free plan covers up to 50 users).
2. **Create a Tunnel:**
   - Go to **Zero Trust → Networks → Tunnels → Create a tunnel → Cloudflared**.
   - Name it `printcraft-staging`.
   - Copy the **Tunnel Token** (you will paste it into `.env` as `CLOUDFLARE_TUNNEL_TOKEN`).
   - Add a **Public Hostname**:
     - Subdomain: `staging` (e.g., `staging.yourdomain.com`)
     - Service Type: `HTTP`
     - URL: `web:80`
3. **Protect It with Cloudflare Access:**
   - Go to **Zero Trust → Access → Applications → Add an application → Self-hosted**.
   - Application domain: `staging.yourdomain.com`.
   - **Session Duration:** `1 week` (prevents mid-testing session timeouts).
   - **Policy:** Action `Allow`, Include your allowed tester emails or domain (e.g., `@yourcompany.cz`).
   - Enable **One-time PIN** login (zero identity provider setup needed) and/or Google/GitHub login.

---

## 3. Server Setup (GCP Compute Engine VM *or* On-Premises Linux)

Minimum server: **Ubuntu 24.04 LTS**, 2+ vCPU, 4 GB RAM, 40+ GB SSD.
*(On GCP: an `e2-medium` in `europe-west3` or `europe-central2` with **all inbound HTTP/HTTPS firewall ports closed** — Cloudflare Tunnel only needs outbound internet.)*

```bash
# 1. Install Docker Engine + Compose plugin
curl -fsSL https://get.docker.com | sh
sudo usermod -aG docker "$USER"
# Log out and back in so the docker group takes effect.

# 2. If the GitHub repository is private, log in to GHCR once
#    (use a GitHub Personal Access Token with `read:packages` scope):
echo "<GITHUB_PAT>" | docker login ghcr.io -u <GITHUB_USERNAME> --password-stdin

# 3. Create deployment directory and copy files
sudo mkdir -p /srv/printcraft && sudo chown "$USER:$USER" /srv/printcraft
cd /srv/printcraft
```

Copy `docker-compose.yml`, `.env.example`, and `bootstrap-admin.sh` from `deploy/staging/` into `/srv/printcraft/`, then configure `.env`:

```bash
cp .env.example .env
chmod 600 .env
# Edit .env and set:
#   POSTGRES_PASSWORD=$(openssl rand -hex 24)
#   CLOUDFLARE_TUNNEL_TOKEN=<token from Cloudflare>
#   IMAGE_TAG=staging
nano .env
```

Start the stack:

```bash
docker compose pull
docker compose up -d
docker compose ps
```

Open `https://staging.yourdomain.com/` — complete the Cloudflare Access login prompt, and PrintCraft Studio will load connected to PostgreSQL.

---

## 3.5 Optional: Real Outbound Email (SMTP) with Test-User Filtering

By default (`MAIL=log`), order notifications and passwordless OTP codes are only printed to the `backend` container logs. To send real emails from staging while ensuring seeded demo addresses (`jan@printshoppro.cz`, `admin@printshop.cz`, etc.) or external addresses can never be emailed by accident:

1. **Pick an SMTP relay** (Resend, Postmark, Brevo, AWS SES, or any standard SMTP server) and verify your sending domain (SPF/DKIM) for `MAIL_FROM`.
2. **Configure `.env`** in `/srv/printcraft/`:
   ```dotenv
   MAIL=smtp
   MAIL_FROM=orders@staging.yourdomain.com
   MAIL_FROM_NAME=PrintCraft Studio (Staging)
   # MAIL_REPLY_TO=support@yourdomain.com
   STOREFRONT_URL=https://staging.yourdomain.com

   # Only deliver to recipients whose email ends with one of these (comma-separated, case-insensitive).
   # Any other recipient is logged and silently dropped (never retried or marked failed).
   MAIL_ALLOW_SUFFIXES=@yourcompany.cz,tester@gmail.com

   SMTP_HOST=smtp.resend.com
   SMTP_PORT=587
   SMTP_SECURITY=starttls
   SMTP_USER=resend
   SMTP_PASSWORD=<your-smtp-password-or-api-key>
   ```
   - `SMTP_SECURITY` accepts `starttls` (default, port `587`), `tls` / `smtps` (port `465`), or `plain` (local catcher like Mailpit).
   - Both customer notification emails (order confirmation, status updates, artwork review) and passwordless login OTP emails go through `SmtpClient` and obey `MAIL_ALLOW_SUFFIXES`.
   - `STOREFRONT_URL` populates the account link inside emails (`https://staging.yourdomain.com/#/account`).
3. **Recreate the backend container** so it picks up the new `.env`:
   ```bash
   docker compose up -d backend
   docker compose logs -f backend
   ```
   Startup logs confirm the active mail config (with `SMTP_PASSWORD` redacted) and allowlist. Suppressed deliveries appear as `Mail suppressed by recipient allowlist (to=..., subject=...)`.

---

## 3.6 Bootstrapping an Admin Account

The production/staging backend (`ProdMain`) only bootstraps the product catalog and pricing on an empty database — it never seeds demo staff, customer accounts, or demo orders. After starting the stack once (`docker compose up -d`) so the backend creates the database tables, run [`bootstrap-admin.sh`](bootstrap-admin.sh) to create an Admin user with a generated random password:

```bash
cd /srv/printcraft
chmod +x bootstrap-admin.sh
./bootstrap-admin.sh admin@yourdomain.com
```

The script prints the email and generated password (pass no argument to default to `admin@printcraft.local`). Sign in at `/admin/` and add the rest of your staff under **Staff Directory**.

---

## 4. Everyday Staging Operations

The `watchtower` container polls GHCR every 5 minutes (`WATCHTOWER_POLL_INTERVAL=300`) and automatically redeploys updated `:staging` images while pruning old ones.

Run these commands inside `/srv/printcraft` for manual operations:

| Action | Command |
|---|---|
| **Update to latest `develop` build immediately** | `docker compose pull && docker compose up -d` |
| **Pin / roll back to a specific commit** | Set `IMAGE_TAG=staging-<sha>` in `.env`, then `docker compose up -d` |
| **View backend logs (incl. dev OTP codes)** | `docker compose logs -f backend` |
| **Check container health** | `docker compose ps` |
| **Manual PostgreSQL backup** | `docker compose exec -T postgres pg_dump -Fc -U printcraft printcraft > backup-$(date +%F).dump` |
| **Wipe & reset staging database** | `docker compose down -v && docker compose up -d` (re-run `./bootstrap-admin.sh` afterwards) |

*(For local development with seeded demo staff/customer logins and demo orders, run `DevPostgresMain` or `MemoryMain` via `./scripts/dev.scala fullstack` / `./scripts/dev.scala frontend-api`.)*

---

## 5. Moving to Production (`main` Branch) Later

Before exposing a **public** production instance (without Cloudflare Access in front), complete the production-hardening items tracked in [backend-persistence-and-http-api.md](../../docs/architecture/persistence-and-http-api.md#7-known-limitations--follow-ups):
- Bootstrap real admin credentials (see [Section 3.6](#36-bootstrapping-an-admin-account)).
- Upgrade password hashing in `../../modules/identity` from salted SHA-256 to Argon2id/bcrypt.
- Enforce auth/ownership checks on `GET /api/v1/blobs/<key>` and `DELETE /artwork/drafts/{id}`.
- Set `MAIL=smtp` with a verified production domain and clear `MAIL_ALLOW_SUFFIXES` so all customers receive notifications and OTP codes.
- Disable or restrict `/docs` and `/openapi.json` at the reverse proxy.
- Set up automated off-server PostgreSQL + blob backups (and test restores).
