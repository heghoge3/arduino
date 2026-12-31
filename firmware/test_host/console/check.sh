#!/usr/bin/env bash
# Only parse the input. Do not compile or run the commands themselves.
set -euo pipefail
cd "$(dirname "$0")/../.."
d=$(mktemp -d)
trap 'rm -f "$d/console.inc" "$d/test"; rmdir "$d"' EXIT
sed -n '/^void console() {/,/^    n = 0;$/p' src/main.cpp > "$d/console.inc"
grep -Fqx '    n = 0;' "$d/console.inc"
echo '    received.emplace_back(line); } }' >> "$d/console.inc"
"${CXX:-g++}" -std=gnu++17 -Wall -Wextra -Werror -I"$d" test_host/console/console_test.cpp -o "$d/test" "$@"
"$d/test"
