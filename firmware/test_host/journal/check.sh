#!/usr/bin/env bash
# Real diagnostic log implementation, fake clocks and byte store.
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d/test"; rmdir "$d"' EXIT
for case in test_host/journal/*_test.cpp; do
  "${CXX:-g++}" -std=gnu++17 -Wall -Wextra -Wno-format -Wno-sign-compare \
    -Itest_host/journal -Isrc -Iinclude -Ilib/core -O1 "$case" src/dlog.cpp \
    lib/core/{logbuf,proto}.cpp -o "$d/test" "$@"
  "$d/test"
done
