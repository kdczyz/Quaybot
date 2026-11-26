#!/usr/bin/env bash
# Rebuild app/src/main/assets/web/open-bot-avatar.js from the upstream
# github.com/DominikScholz/open-bot-avatar package (MIT).
#
# Requirements: node >= 22.18, pnpm, network access to npm on first run.
#
# Usage:
#   tools/build-bot-avatar-bundle.sh [/path/to/open-bot-avatar]
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
UPSTREAM="${1:-/tmp/open-bot-avatar}"
OUT_JS="$REPO_ROOT/app/src/main/assets/web/open-bot-avatar.js"

if [ ! -d "$UPSTREAM" ]; then
  echo "Cloning upstream into $UPSTREAM"
  git clone --depth 1 https://github.com/DominikScholz/open-bot-avatar.git "$UPSTREAM"
fi

pushd "$UPSTREAM" >/dev/null
pnpm install --frozen-lockfile
pnpm --filter open-bot-avatar build
popd >/dev/null

# Bundle the DOM mount entry into a single IIFE, exposing window.BotAvatarHost.
ENTRY="$REPO_ROOT/tools/bot-avatar-host-entry.js"
npx --yes esbuild@0.25.0 "$ENTRY" \
  --bundle --format=iife --minify --target=es2019 \
  --resolve-extensions=.js,.ts \
  --alias:open-bot-avatar/dom="$UPSTREAM/packages/core/dist/dom/index.js" \
  --alias:open-bot-avatar="$UPSTREAM/packages/core/dist/index.js" \
  --outfile="$OUT_JS"

echo "Bundled -> $OUT_JS"
OPEN_BOT_AVATAR_DIR="$UPSTREAM" node "$REPO_ROOT/tools/gen-bot-avatar-catalog.mjs"
