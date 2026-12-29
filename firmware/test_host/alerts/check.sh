#!/usr/bin/env bash
# Real paused second tick, SD qualification, alarm decisions, packet and acknowledgement.
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$(mktemp -d)"
trap 'rm -f "$d/paused.inc" "$d/ack.inc" "$d/test"; rmdir "$d"' EXIT
sed -n '/^bool sdFault() {/,/^}/p; /^void updateAlerts(uint8_t active) {/,/^}/p; /^void secondTick(uint32_t elapsedMs) {/,/^  }$/p' src/main.cpp > "$d/paused.inc"
echo '  (void)elapsedMs; (void)ms; assert(false); }' >> "$d/paused.inc"
sed -n '/^    case proto::CMD_ACK_ALERT:/,/^      break;$/p' src/main.cpp > "$d/ack.inc"
grep -q 'measurementsPaused()' "$d/paused.inc"
grep -q 'CMD_ACK_ALERT:' "$d/ack.inc"
"${CXX:-g++}" -std=gnu++17 -Wall -Wextra -Werror -Ilib/core -Isrc -Iinclude -I"$d" \
   -O1 test_host/alerts/paused.cpp lib/core/{logic,proto}.cpp -o "$d/test" "$@"
"$d/test"
