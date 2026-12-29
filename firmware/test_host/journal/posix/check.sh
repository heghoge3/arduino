#!/usr/bin/env bash
# Host-only. The runner owns and cleans a new temporary directory for each case.
set -euo pipefail
cd "$(dirname "$0")/../../.."
d="$(mktemp -d)"
trap 'rm -f "$d/test" "$d"/[123]/logs/{all.bin,old.bin,*.log}; rmdir "$d"/[123]/logs "$d"/[123] "$d"' EXIT
"${CXX:-g++}" -std=gnu++17 -Wall -Wextra -Wno-format -Wno-sign-compare \
  -Itest_host/journal/posix -Itest_host/journal -Isrc -Iinclude -Ilib/core \
  -O1 test_host/journal/posix/cut.cpp src/dlog.cpp lib/core/{logbuf,proto}.cpp \
  -o "$d/test" "$@"
for cut in 1 2 3; do
  mkdir "$d/$cut"
  "$d/test" "$d/$cut" "$cut"
done
