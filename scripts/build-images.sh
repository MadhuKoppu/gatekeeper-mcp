#!/usr/bin/env bash
# Builds and pushes the multi-arch image (amd64 for laptops/CI, arm64 for the A1 VM).
# Requires: docker buildx, and `docker login ghcr.io` with a token that can write packages.
set -euo pipefail
cd "$(dirname "$0")/.."
IMAGE=${IMAGE:-ghcr.io/madhukoppu/gatekeeper-mcp}
TAG=${TAG:-$(git rev-parse --short HEAD)}
docker buildx inspect gatekeeper-builder >/dev/null 2>&1 || docker buildx create --name gatekeeper-builder --use
docker buildx build --builder gatekeeper-builder \
  --platform linux/amd64,linux/arm64 \
  -t "$IMAGE:$TAG" -t "$IMAGE:latest" \
  --push .
echo "Pushed $IMAGE:$TAG (linux/amd64, linux/arm64)"
