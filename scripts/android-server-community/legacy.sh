#!/usr/bin/env bash
# Isolate historical server sources and SQLite state from the working copy.
set -euo pipefail
cd "$(dirname "$0")/../.."
dir=$(mktemp -d)
trap 'rm -rf "$dir"' EXIT
git archive 157f3c0d6f76bc8b758774cc66e1b37aeeec5ae4 src scripts/demo-cleanup-lib.mjs | tar -x -C "$dir"
mkdir -p "$dir/scripts/android-server-community"
cp scripts/android-server-community/legacy.test.mts "$dir/scripts/android-server-community/fixture.test.mts"
cp scripts/android-server-community/vitest.config.mts "$dir/"
cp package.json "$dir/"
ln -s "$PWD/node_modules" "$dir/node_modules"
cd "$dir"
SOUS_CHEF_DATA_DIR="$dir/data" corepack pnpm exec vitest run --config vitest.config.mts
