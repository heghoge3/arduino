#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d/queue"; rmdir "$d"' EXIT
g++ -std=gnu++17 -Wall -Wextra -Wno-sign-compare -Itest_host/gps -Itest_host -Iinclude -Isrc -Ilib/core \
  test_host/gps/queue.cpp src/gps.cpp lib/core/nmea.cpp -o "$d/queue" "$@"
"$d/queue"
