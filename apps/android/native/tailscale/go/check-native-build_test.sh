#!/usr/bin/env bash
# Fixture tests for check-native-build.sh. No Go toolchain is required; the
# checker's decisions are exercised against crafted inputs.
#
# Run: bash native/tailscale/go/check-native-build_test.sh
set -euo pipefail

DIR="$(cd "$(dirname "$0")" && pwd)"
CHECK="$DIR/check-native-build.sh"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

fail() {
    echo "FAIL: $*" >&2
    exit 1
}

# 1) Missing patched toolchain -> exit 2 (fail-fast before native compilation).
set +e
"$CHECK" validate --root "$TMP/missing" >/dev/null 2>&1
rc=$?
set -e
[[ $rc -eq 2 ]] || fail "missing toolchain: expected exit 2, got $rc"

# 2) Invalid (present but unpatched) toolchain -> exit 3.
root="$TMP/unpatched"
mkdir -p "$root/bin" "$root/src/net"
printf '#!/bin/sh\necho go1.26.5\n' > "$root/bin/go"
chmod +x "$root/bin/go"
printf 'func interfaceTable() {}\n' > "$root/src/net/interface_linux.go"
set +e
"$CHECK" validate --root "$root" >/dev/null 2>&1
rc=$?
set -e
[[ $rc -eq 3 ]] || fail "unpatched toolchain: expected exit 3, got $rc"

# 3) Correct (patched) toolchain -> exit 0.
root="$TMP/patched"
mkdir -p "$root/bin" "$root/src/net"
printf '#!/bin/sh\necho go1.26.5-linux/amd64\n' > "$root/bin/go"
chmod +x "$root/bin/go"
printf 'func interfaceTableAndroid() {}\n' > "$root/src/net/interface_linux.go"
set +e
out="$("$CHECK" validate --root "$root" 2>&1)"
rc=$?
set -e
[[ $rc -eq 0 ]] || fail "patched toolchain: expected exit 0, got $rc"
printf '%s\n' "$out" | grep -q "patched Go toolchain OK" ||
    fail "patched toolchain: expected success message"

# 4) Native verification failure (symbol absent) -> exit 4.
printf 'fake elf bytes\n' > "$TMP/libgojni.so"
printf 'integrationWWW\n' > "$TMP/syms.txt"
set +e
"$CHECK" verify --so "$TMP/libgojni.so" --symbol-source "$TMP/syms.txt" >/dev/null 2>&1
rc=$?
set -e
[[ $rc -eq 4 ]] || fail "missing symbol: expected exit 4, got $rc"

# 5) Successful native verification -> exit 0.
printf 'net.interfaceTableAndroid\n' > "$TMP/syms.txt"
"$CHECK" verify --go "$TMP/patched/bin/go" --so "$TMP/libgojni.so" --symbol-source "$TMP/syms.txt" >/dev/null

echo "check-native-build fixture tests passed"