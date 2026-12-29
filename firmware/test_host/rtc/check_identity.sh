#!/usr/bin/env bash
# Verify the real RTC diagnostic branch and INFO bytes on a synthetic host.
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d/branch.inc" "$d/test"; rmdir "$d"' EXIT
sed -n '/^  if (!clockx::rtcPresent()) c\[n++\]/,/^  else c\[n++\] = {9,/p' src/main.cpp > "$d/branch.inc"
test -s "$d/branch.inc"
"${CXX:-g++}" -std=gnu++17 -Wall -Wextra -Werror -Isrc -Ilib/core -I"$d" \
  test_host/rtc/identity_test.cpp lib/core/proto.cpp -o "$d/test" "$@"
"$d/test"
