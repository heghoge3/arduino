#!/usr/bin/env bash
# Host-only: exercise the exact sleep decisions and deep sleep preparation.
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d/handlers.inc" "$d/test"; rmdir "$d"' EXIT
sed -n '/^bool inputsReleased() {/,/^}/p; /^campsleep::Action sleepAction(/,/^}/p; /^void goToSleep(/,/^}/p' src/main.cpp > "$d/handlers.inc"
for case in test_host/sleep/*_test.cpp; do
  "${CXX:-g++}" -std=gnu++17 -Wall -Wextra -Werror -Ilib/core -Isrc -Iinclude -I"$d" \
    -O1 "$case" -o "$d/test" "$@"
  "$d/test"
done
