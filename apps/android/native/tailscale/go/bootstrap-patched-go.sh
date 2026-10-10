#!/usr/bin/env bash
# Reproducibly provisions the patched Go toolchain used to build the embedded
# Tailscale (tsnet) native library for Android.
#
# The embed requires the Android netlink fallback (upstream CL 507415): the
# stock Go toolchain on Android 11+ fails tsnet.Start() with
# "netlinkrib: permission denied" because SELinux denies the netlink
# route/interface query. This script builds Go 1.26.5 (the version pinned by
# native/tailscale/go/go.mod) from an official source with the repository's
# versioned patch applied, and installs it atomically at <repo>/go-patched —
# the location the Gradle build resolves for `:native:tailscale:goBind`.
#
# It is invoked EXPLICITLY. Normal Gradle builds never download a toolchain:
# they fail fast (validateTailscaleToolchain) until a valid patched toolchain
# is provisioned.
#
# Usage:
#   apps/android/native/tailscale/go/bootstrap-patched-go.sh
#
# Environment overrides (all optional):
#   HEARTHLANE_PATCHED_GO_ROOT  target directory (default <repo>/go-patched)
#   GOROOT_BOOTSTRAP            existing Go distribution used to build Go
#                               (default: the active `go` on PATH)
#   HEARTHLANE_GO_SRC_CACHE     go/src downloaded-cache dir for re-runs
#
# A verified existing installation is reused as-is. The bootstrap never touches
# the system Go installation and never commits binaries (go-patched/ is
# git-ignored).
set -euo pipefail

GO_VERSION="go1.26.5"
# Official SHA-256 of https://go.dev/dl/go1.26.5.src.tar.gz (go.dev/dl?mode=json&include=all).
GO_SRC_SHA256="495be4bc87176ac567392e5b4116abd98466d33d7b49d41e764ccc6976b2dc42"
TOOLCHAIN_MODULE="golang.org/toolchain@v0.0.1-go1.26.5.linux-amd64"

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
REPO_ROOT="$(git -C "$SCRIPT_DIR" rev-parse --show-toplevel 2>/dev/null || dirname "$(dirname "$(dirname "$(dirname "$SCRIPT_DIR")")")")"
PATCH_FILE="$SCRIPT_DIR/patches/cl507415-android-netlink.patch"
TARGET="${HEARTHLANE_PATCHED_GO_ROOT:-$REPO_ROOT/go-patched}"
BOOTSTRAP="${GOROOT_BOOTSTRAP:-$(go env GOROOT)}"

info() { echo "bootstrap-patched-go: $*"; }
die() {
    echo "bootstrap-patched-go: ERROR: $*" >&2
    exit 1
}

# ----- reuse a verified installation -------------------------------------
verify_installation() {
    local root="$1"
    [[ -x "$root/bin/go" ]] || return 1
    grep -q "interfaceTableAndroid" "$root/src/net/interface_linux.go" 2>/dev/null || return 1
    return 0
}

if verify_installation "$TARGET"; then
    info "verified patched Go toolchain already present at $TARGET; reusing"
    "$TARGET/bin/go" version
    exit 0
fi
if [[ -e "$TARGET" ]]; then
    die "$TARGET exists but is not a valid patched toolchain. Remove it (or set HEARTHLANE_PATCHED_GO_ROOT) and re-run."
fi

[[ -f "$PATCH_FILE" ]] || die "patch file not found: $PATCH_FILE"
[[ -x "$BOOTSTRAP/bin/go" ]] || die "bootstrap Go not found at GOROOT_BOOTSTRAP=$BOOTSTRAP"
info "building patched Go toolchain $GO_VERSION"
info "  target dir  : $TARGET"
info "  bootstrap   : $BOOTSTRAP/bin/go ($("$BOOTSTRAP/bin/go" version))"

WORK="$(mktemp -d "$(dirname "$TARGET")/.go-bootstrap.XXXXXX")"
cleanup() { rm -rf "$WORK"; }
trap cleanup EXIT

# ----- obtain official Go 1.26.5 source -----------------------------------
SRC="$WORK/src"
acquire_from_module_cache() {
    local roots=(
        "$(go env GOMODCACHE 2>/dev/null || true)"
        "$(go env GOPATH 2>/dev/null || true)/mod"
        "$REPO_ROOT/.cache/go/mod"
        "$HOME/go/pkg/mod"
    )
    local root tc vf
    for root in "${roots[@]}"; do
        [[ -n "$root" && -d "$root" ]] || continue
        tc="$root/$TOOLCHAIN_MODULE"
        vf="$tc/VERSION"
        if [[ -d "$tc/src" && -f "$vf" && "$(head -n1 "$vf")" == "$GO_VERSION" ]]; then
            info "using official $GO_VERSION source from Go module cache: $tc (module-stored integrity)"
            cp -a "$tc" "$SRC"
            chmod -R u+w "$SRC"
            return 0
        fi
    done
    return 1
}

if ! acquire_from_module_cache; then
    info "downloading official source: https://go.dev/dl/$GO_VERSION.src.tar.gz"
    TARBALL="$WORK/$GO_VERSION.src.tar.gz"
    curl -fsSL --retry 3 "https://go.dev/dl/$GO_VERSION.src.tar.gz" -o "$TARBALL" \
        || die "failed to download $GO_VERSION source from go.dev/dl"
    info "verifying SHA-256 of $GO_VERSION.src.tar.gz"
    actual="$(sha256sum "$TARBALL" | awk '{print $1}')"
    [[ "$actual" == "$GO_SRC_SHA256" ]] || die "source integrity check FAILED (expected $GO_SRC_SHA256, got $actual)"
    mkdir -p "$WORK/tgz"
    tar -xzf "$TARBALL" -C "$WORK/tgz"
    mv "$WORK/tgz/go" "$SRC"
fi

# ----- apply the repository's versioned patch ----------------------------
info "applying CL 507415 Android netlink fallback patch"
( cd "$SRC" && patch -p1 --forward < "$PATCH_FILE" )
grep -q "interfaceTableAndroid" "$SRC/src/net/interface_linux.go" \
    || die "patch did not apply: interfaceTableAndroid not found in src/net/interface_linux.go"

# ----- build the toolchain -----------------------------------------------
info "building toolchain (this can take a few minutes)"
( cd "$SRC/src" && GOROOT_BOOTSTRAP="$BOOTSTRAP" ./make.bash )

# ----- validate the result ------------------------------------------------
built_go="$SRC/bin/go"
[[ -x "$built_go" ]] || die "build produced no bin/go"
built_version="$("$built_go" version)"
[[ "$built_version" == *"$GO_VERSION"* ]] || die "built toolchain version mismatch: $built_version"
grep -q "interfaceTableAndroid" "$SRC/src/net/interface_linux.go" \
    || die "built toolchain missing the required netlink fallback"
info "built toolchain verified: $built_version"

# ----- atomic install -----------------------------------------------------
mv "$SRC" "$TARGET"
info "installed patched Go toolchain at $TARGET"
"$TARGET/bin/go" version
info "done. Re-run Gradle validation: ./gradlew :native:tailscale:validateTailscaleToolchain :app:assembleUatDebug"