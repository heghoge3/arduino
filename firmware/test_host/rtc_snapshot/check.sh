#!/usr/bin/env bash
# Production state type and sleep transitions, no actual RTC hardware.
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d/save.inc" "$d/resume.inc" "$d/test"; rmdir "$d"' EXIT
sed -n '/^  rtcsnapshot::save(P,/p' src/main.cpp > "$d/save.inc"
sed -n '/^  const bool badSnapshot = /,/^  guardedboot::inspect(cold);/p' src/main.cpp > "$d/resume.inc"
test -s "$d/save.inc"
test -s "$d/resume.inc"
"${CXX:-g++}" -std=gnu++17 -Wall -Wextra -Werror -Ilib/core -Isrc -Iinclude -I"$d" \
    -O2 test_host/rtc_snapshot/resume.cpp -o "$d/test" "$@"
"$d/test"
