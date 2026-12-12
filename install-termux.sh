#!/usr/bin/env bash
# Standalone installer for Keyloom. Run with: bash install-termux.sh
set -euo pipefail

repo='https://github.com/heavensassunder/arena.git'
branch='arena/bb3569fc-arena'
checkout="$HOME/keyloom-git"

fail() {
    printf 'Keyloom: %s\n' "$1" >&2
    exit 1
}

install_tools() {
    local tool sdk prop=/system/bin/getprop
    if [[ ! -x "$prop" ]]; then prop=getprop; fi
    if ! command -v pkg >/dev/null || ! command -v "$prop" >/dev/null; then
        fail 'Run this script in Termux on Android 11 or newer.'
    fi
    sdk=$("$prop" ro.build.version.sdk)
    if [[ ! "$sdk" =~ ^[0-9]+$ ]] || (( sdk < 30 )); then
        fail 'Android 11 (API 30) or newer is required.'
    fi

    for tool in git curl java javac keytool aapt2 zipalign d8 apksigner zip termux-open; do
        if ! command -v "$tool" >/dev/null; then
            echo 'Installing the Termux build tools…'
            pkg install -y git curl openjdk-21 aapt aapt2 d8 apksigner zip termux-tools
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
        git pull --ff-only origin "$branch"
        [[ $(git rev-parse HEAD) == "$(git rev-parse FETCH_HEAD)" ]] ||
            fail "Local commits found in $checkout. Build them manually with bash build.sh."
    fi
}

main() {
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

main
