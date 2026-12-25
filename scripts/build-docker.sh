#!/usr/bin/env bash
# Builds the PrintCraft Studio Docker images locally (`backend` + `web`).
#
# Usage:
#   ./scripts/build-docker.sh   # The same steps as the publish-images workflow
#
# Environment overrides:
#   IMAGE_REGISTRY=local   (default: local)
#   IMAGE_TAG=local        (default: local)
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT_DIR"

IMAGE_REGISTRY="${IMAGE_REGISTRY:-local}"
IMAGE_TAG="${IMAGE_TAG:-local}"

for arg in "$@"; do
  case "$arg" in
    -h|--help)
      sed -n '2,9p' "$0" | sed 's/^# \{0,1\}//'
      exit 0
      ;;
    *)
      echo "Unknown option: $arg" >&2
      exit 1
      ;;
  esac
done

echo "[docker] 1/3 Bundling the backend server..."
pnpm build:server

echo "[docker] 2/3 Building the production site..."
pnpm build:web prod

echo "[docker] 3/3 Building Docker images (${IMAGE_REGISTRY}/product-builder-{backend,web}:${IMAGE_TAG})..."
docker build -f deploy/Dockerfile.backend -t "${IMAGE_REGISTRY}/product-builder-backend:${IMAGE_TAG}" .
docker build -f deploy/Dockerfile.web     -t "${IMAGE_REGISTRY}/product-builder-web:${IMAGE_TAG}" .

echo ""
echo "[docker] Done! To test the staging stack locally on http://localhost:8088:"
echo "  POSTGRES_PASSWORD=local docker compose -f deploy/staging/docker-compose.yml -f deploy/staging/docker-compose.local.yml up"
