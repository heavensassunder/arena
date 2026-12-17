#!/usr/bin/env bash
# Standalone installer for Keyloom. Run with: bash install-termux.sh
set -euo pipefail

repo='https://github.com/heavensassunder/arena.git'
branch='arena/f0f0ae9f-arena'
checkout="$HOME/keyloom-update"

fail() {
    printf 'Keyloom: %s\n' "$1" >&2
    exit 1
}

ensure_curl() {
    # A partially upgraded libcurl can exist on PATH but fail to load. Termux's
    # pkg probes mirrors with curl, so use APT directly to repair this case.
    if curl --version >/dev/null 2>&1; then return; fi
    command -v apt-get >/dev/null || fail 'Repair curl with your Termux package manager, then retry.'
    echo 'Repairing the Termux OpenSSL and curl packages…'
    apt-get update
    apt-get install -y openssl libcurl curl
    curl --version >/dev/null || fail 'curl still cannot start. Run apt update && apt full-upgrade, then retry.'
}

check_android() {
    local prop=/system/bin/getprop release key raw sdk
    if [[ ! -x "$prop" ]]; then prop=getprop; fi
    if ! command -v pkg >/dev/null || ! command -v "$prop" >/dev/null; then
        fail 'Run this script in Termux on Android.'
    fi

    release=$("$prop" ro.build.version.release 2>/dev/null) || release=
    printf 'Android release: %q\n' "${release:-unavailable}"
    # Prefer the SDK reported by Android itself. Only consult the system
    # partition if the primary property is unreadable, never to override it.
    for key in ro.build.version.sdk ro.system.build.version.sdk; do
        raw=$("$prop" "$key" 2>/dev/null) || raw=
        printf '%s: %q\n' "$key" "${raw:-unavailable}"
        if [[ "$raw" =~ ^[[:space:]]*([0-9]{1,5})[[:space:]]*$ ]]; then
            sdk=$((10#${BASH_REMATCH[1]}))
            if (( sdk == 0 )); then continue; fi
            if (( sdk < 27 )); then
                fail "This phone reports API $sdk. Keyloom needs API 27 (Android 8.1) or newer."
            fi
            echo "Keyloom: API $sdk meets the Android 8.1+ requirement."
            return 0
        fi
    done
    fail 'Could not read the Android API level. This is not a confirmed version mismatch. Please share the version lines above.'
}

install_tools() {
    local tool
    ensure_curl
    for tool in git java javac keytool aapt2 zipalign d8 apksigner zip termux-open; do
        if ! command -v "$tool" >/dev/null; then
            echo 'Installing the Termux build tools…'
            pkg install -y git openssl libcurl curl openjdk-21 aapt aapt2 d8 apksigner zip termux-tools
            ensure_curl
            break
        fi
    done
}

get_source() {
    if [[ ! -e "$checkout" && ! -L "$checkout" ]]; then
        git clone --depth 1 --single-branch --branch "$branch" "$repo" "$checkout"
    else
        [[ -d "$checkout/.git" && ! -L "$checkout" ]] ||
            fail "$checkout already exists and is not a Keyloom checkout. Move it aside first."
        cd "$checkout"
        [[ $(git remote get-url origin) == "$repo" && $(git branch --show-current) == "$branch" ]] ||
            fail "Unexpected repository or branch in $checkout. No files changed."
        [[ -z $(git status --porcelain) ]] ||
            fail "Save or move your edits in $checkout before updating."
        echo "Updating the existing Keyloom checkout in place: $checkout"
        git pull --ff-only origin "$branch"
        [[ $(git rev-parse HEAD) == "$(git rev-parse FETCH_HEAD)" ]] ||
            fail "Local commits found in $checkout. Build them manually with bash build.sh."
    fi
}

main() {
    if (( $# > 1 )) || [[ $# == 1 && $1 != --check ]]; then
        fail 'Usage: bash install-termux.sh [--check]'
    fi
    check_android
    if [[ ${1:-} == --check ]]; then return 0; fi
    cd "$HOME"
    install_tools
    get_source
    cd "$checkout"
    echo "Building Keyloom from $(git rev-parse --short HEAD)…"
    bash test.sh
    bash build.sh
    echo "APK: $checkout/build/Keyloom.apk"
    echo 'Confirm the installation in Android. Allow installs from Termux if prompted.'
    termux-open --view --content-type application/vnd.android.package-archive "$checkout/build/Keyloom.apk"
}

main "$@"
