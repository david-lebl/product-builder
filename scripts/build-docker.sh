#!/usr/bin/env bash
# Builds the PrintCraft Studio Docker images locally (`backend` + `web`).
#
# Usage:
#   ./scripts/build-docker.sh          # Production Scala.js bundles (fullLinkJS) — matches CI
#   ./scripts/build-docker.sh --fast   # Fast Scala.js bundles (fastLinkJS) — quicker local test
#
# Environment overrides:
#   IMAGE_REGISTRY=local   (default: local)
#   IMAGE_TAG=local        (default: local)
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT_DIR"

IMAGE_REGISTRY="${IMAGE_REGISTRY:-local}"
IMAGE_TAG="${IMAGE_TAG:-local}"
LINK_MODE="full"

for arg in "$@"; do
  case "$arg" in
    --fast) LINK_MODE="fast" ;;
    --full) LINK_MODE="full" ;;
    -h|--help)
      sed -n '2,11p' "$0" | sed 's/^# \{0,1\}//'
      exit 0
      ;;
    *)
      echo "Unknown option: $arg" >&2
      exit 1
      ;;
  esac
done

echo "[docker] 1/3 Building backend assembly JAR..."
./mill apps.server.prod.assembly

echo "[docker] 2/3 Building frontend bundles (mode=$LINK_MODE)..."
if [[ "$LINK_MODE" == "full" ]]; then
  ./scripts/dev.scala site out/site
else
  ./mill 'apps.web.{demo,backoffice,calculator,studio}.fastLinkJS'
  rm -rf out/site
  mkdir -p out/site/admin out/site/calculator out/site/editor
  cp apps/web/demo/src/main/resources/index.html out/site/
  cp out/apps/web/demo/fastLinkJS.dest/main.js out/site/
  cp apps/web/backoffice/src/main/resources/index.html out/site/admin/
  cp out/apps/web/backoffice/fastLinkJS.dest/main.js out/site/admin/
  cp apps/web/calculator/src/main/resources/* out/site/calculator/
  cp out/apps/web/calculator/fastLinkJS.dest/main.js out/site/calculator/
  cp apps/web/studio/src/main/resources/index.html out/site/editor/
  cp out/apps/web/studio/fastLinkJS.dest/main.js out/site/editor/
fi

echo "[docker] 3/3 Building Docker images (${IMAGE_REGISTRY}/product-builder-{backend,web}:${IMAGE_TAG})..."
docker build -f deploy/Dockerfile.backend -t "${IMAGE_REGISTRY}/product-builder-backend:${IMAGE_TAG}" .
docker build -f deploy/Dockerfile.web     -t "${IMAGE_REGISTRY}/product-builder-web:${IMAGE_TAG}" .

echo ""
echo "[docker] Done! To test the staging stack locally on http://localhost:8088:"
echo "  POSTGRES_PASSWORD=local docker compose -f deploy/staging/docker-compose.yml -f deploy/staging/docker-compose.local.yml up"
