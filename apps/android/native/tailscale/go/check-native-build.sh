#!/usr/bin/env bash
# Validates and verifies the Tailscale native build prerequisites and output
# (Android netlink fallback, upstream CL 507415). Used by the Gradle tasks in
# native/tailscale/build.gradle.kts and unit-testable via --symbol-source.
#
# The embedded tsnet node requires the Android netlink ioctl fallback: on
# Android 11+ SELinux denies the netlink route/interface query, so a stock Go
# toolchain fails tsnet.Start() with "netlinkrib: permission denied" and the
# APK cannot ever reach Tailscale. This checker is the guard that makes such a
# broken build impossible instead of silent.
#
# Usage:
#   check-native-build.sh validate --root <patched-go-root>
#   check-native-build.sh verify   --go <go-binary> --so <libgojni.so> [--symbol-source <file>]
#
# Exit codes:
#   0  ok
#   1  usage/argument error
#   2  patched Go toolchain missing
#   3  patched Go toolchain invalid (patch not applied to the source)
#   4  native library missing the required netlink fallback symbol
set -euo pipefail

CMD="${1:-}"
shift || true

EXIT_OK=0
EXIT_USAGE=1
EXIT_MISSING=2
EXIT_UNPATCHED=3
EXIT_SYMBOL=4

die() {
    echo "check-native-build: $*" >&2
    exit "$EXIT_USAGE"
}

case "$CMD" in
validate)
    root=""
    while [[ $# -gt 0 ]]; do
        case "$1" in
        --root)
            root="${2:-}"
            shift 2
            ;;
        *) die "unknown argument: $1" ;;
        esac
    done
    [[ -n "$root" ]] || die "--root is required"

    if [[ ! -x "$root/bin/go" ]]; then
        echo "error: patched Go toolchain not found (no executable at '$root/bin/go')." >&2
        echo "The Android native build requires the Go 1.26.5 toolchain built from" >&2
        echo "source with the Android netlink fallback patch applied." >&2
        echo "Reproduce it per 'README.md — Tailscale networking (Toolchain requirement)':" >&2
        echo "  patch is at apps/android/native/tailscale/go/patches/cl507415-android-netlink.patch" >&2
        echo "Refusing to build with the stock Go toolchain: the produced APK would fail to" >&2
        echo "start tsnet on Android 11+ with 'netlinkrib: permission denied'." >&2
        exit "$EXIT_MISSING"
    fi

    src="$root/src/net/interface_linux.go"
    if [[ ! -f "$src" ]] || ! grep -q "interfaceTableAndroid" "$src"; then
        echo "error: patched Go toolchain at '$root' is invalid: the Android netlink" >&2
        echo "fallback ('interfaceTableAndroid') is not present in $src." >&2
        echo "An unpatched or partially patched toolchain would still produce a device-" >&2
        echo "broken APK. Rebuild the toolchain with" >&2
        echo "apps/android/native/tailscale/go/patches/cl507415-android-netlink.patch applied." >&2
        exit "$EXIT_UNPATCHED"
    fi

    echo "patched Go toolchain OK: $root ($("$root/bin/go" version))"
    exit "$EXIT_OK"
    ;;
verify)
    gobin=""
    so=""
    symbols=""
    while [[ $# -gt 0 ]]; do
        case "$1" in
        --go)
            gobin="${2:-}"
            shift 2
            ;;
        --so)
            so="${2:-}"
            shift 2
            ;;
        --symbol-source)
            symbols="${2:-}"
            shift 2
            ;;
        *) die "unknown argument: $1" ;;
        esac
    done
    [[ -n "$so" && -f "$so" ]] || die "--so must point to an existing native library"

    if [[ -n "$symbols" ]]; then
        [[ -f "$symbols" ]] || die "--symbol-source file not found: $symbols"
        table="$(cat "$symbols" || true)"
    elif [[ -n "$gobin" && -x "$gobin" ]]; then
        table="$("$gobin" tool nm "$so" 2>/dev/null || true)"
        if [[ -z "$table" ]]; then
            table="$(strings "$so" 2>/dev/null || true)"
        fi
    else
        table="$(strings "$so" 2>/dev/null || true)"
    fi

    # NOTE: use `grep -c` (not `grep -q`) for the decision. `grep -q` exits as
    # soon as it finds a match, and on the multi-megabyte symbol table the
    # early close SIGPIPEs the producer — the shell then observes exit 141 and
    # spuriously fails. `grep -c` reads deterministically and returns 0 when at
    # least one match exists.
    if ! printf '%s\n' "$table" | grep -c "net.interfaceTableAndroid" >/dev/null; then
        echo "error: '$(basename "$so")' does not contain the Android netlink fallback" >&2
        echo "symbol 'net.interfaceTableAndroid'." >&2
        echo "The native library was built without the patched Go toolchain, so tsnet" >&2
        echo "cannot run on Android 11+. Rebuild with the patched toolchain and do not" >&2
        echo "install this APK." >&2
        exit "$EXIT_SYMBOL"
    fi

    echo "native Android netlink fallback verified in: $so"
    exit "$EXIT_OK"
    ;;
*) die "usage: check-native-build.sh {validate|verify} ..." ;;
esac