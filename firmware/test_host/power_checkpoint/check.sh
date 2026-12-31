#!/usr/bin/env bash
# Production session writes, synthetic NVS. No filesystem image or board.
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d/session.inc" "$d/test"; rmdir "$d"' EXIT
sed -n '
  /^void saveLoadProfile(/,/^}/p
  /^void restoreLoadProfile(/,/^}/p
  /^struct EnergyCheckpoint /p
  /^bool saveLifecycle(/,/^}/p
  /^  bool saveSession(/,/^  }$/p
' src/main.cpp > "$d/session.inc"
"${CXX:-g++}" -std=gnu++17 -Wall -Wextra -Werror -Ilib/core -I"$d" \
  test_host/power_checkpoint/session.cpp -o "$d/test" "$@"
"$d/test"
