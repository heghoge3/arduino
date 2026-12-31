#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d"/*.inc "$d/test"; rmdir "$d"' EXIT
sed -n '/^struct EnergyCheckpoint /p' src/main.cpp >"$d/state.inc"
sed -n '/^      EnergyCheckpoint energy{};/,/P.usedMah=energy.used;/p' src/main.cpp >"$d/restore.inc"
test -s "$d/state.inc"
test -s "$d/restore.inc"
"${CXX:-g++}" -std=gnu++17 -Wall -Wextra -Werror -O1 -fsanitize=undefined -fno-sanitize-recover=all -I"$d" test_host/energy_resume/resume.cpp -o "$d/test" "$@"
"$d/test"
