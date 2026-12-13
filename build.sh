#!/usr/bin/env bash
# Run with `bash build.sh` from a Termux checkout (or a Linux Android SDK shell).
set -euo pipefail
cd "$(dirname "$0")"
umask 077

for tool in java javac keytool aapt2 d8 zip zipalign apksigner; do
    if ! command -v "$tool" >/dev/null; then
        echo "Missing $tool. In Termux: pkg install openjdk-21 aapt aapt2 d8 apksigner zip openssl libcurl curl" >&2
        exit 1
    fi
done

# Prefer an installed SDK. A bare Termux installation needs only this one platform file.
sdk_root=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
if [[ -z ${ANDROID_JAR:-} && -n "$sdk_root" && -f "$sdk_root/platforms/android-35/android.jar" ]]; then
    ANDROID_JAR="$sdk_root/platforms/android-35/android.jar"
fi
if [[ -z ${ANDROID_JAR:-} ]]; then
    ANDROID_JAR=build/platform/android-35.jar
    revision=1e98db1a199e8f7f85541af26bfc27019501b132
    sha=4566663c3876e022b4fa4ced8c8697c4ab1688267f090114fd92d027b32e619b
    mkdir -p build/platform
    if [[ ! -f "$ANDROID_JAR" ]]; then
        echo 'Fetching the pinned API 35 compilation stubs (26 MiB)…'
        curl -fsSL --retry 2 --proto '=https' -H 'Accept: application/vnd.github.raw+json' \
            "https://api.github.com/repos/Sable/android-platforms/contents/android-35/android.jar?ref=$revision" \
            -o "$ANDROID_JAR.part"
        echo "$sha  $ANDROID_JAR.part" | sha256sum -c -
        mv "$ANDROID_JAR.part" "$ANDROID_JAR"
    fi
    echo "$sha  $ANDROID_JAR" | sha256sum -c -
fi
[[ -f "$ANDROID_JAR" ]] || { echo "Cannot read ANDROID_JAR=$ANDROID_JAR" >&2; exit 1; }

work=build/work
apk=build/Keyloom.apk
rm -rf "$work"
mkdir -p "$work"/{gen,classes,dex}
echo 'Compiling Android resources and Java…'
aapt2 compile --dir res -o "$work/res.zip"
aapt2 link -I "$ANDROID_JAR" --manifest AndroidManifest.xml --java "$work/gen" \
    -o "$work/unsigned.apk" "$work/res.zip"
javac -encoding UTF-8 --release 8 -Xlint:-options -classpath "$ANDROID_JAR" \
    -d "$work/classes" src/app/keyloom/*.java "$work/gen/app/keyloom/R.java"
(cd "$work/classes" && zip -q -r ../classes.jar .)
d8 --min-api 27 --lib "$ANDROID_JAR" --output "$work/dex" "$work/classes.jar"
zip -q -j "$work/unsigned.apk" "$work/dex/classes.dex"
zipalign -f 4 "$work/unsigned.apk" "$work/aligned.apk"

# Keep a private, stable local identity so the next build can update this install.
keys=${XDG_CONFIG_HOME:-"$HOME/.config"}/keyloom
mkdir -p "$keys"
store="$keys/signing.p12"
pass="$keys/signing.pass"
if [[ ! -f "$store" && ! -f "$pass" ]]; then
    echo 'Creating a local signing key…'
    head -c 32 /dev/urandom | base64 > "$pass"
    keytool -genkeypair -noprompt -storetype PKCS12 -keystore "$store" -storepass:file "$pass" \
        -alias keyloom -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=Keyloom Local Build'
fi
if [[ ! -s "$store" || ! -s "$pass" ]]; then
    echo "Incomplete signing identity. Restore signing.p12 and signing.pass in $keys." >&2
    exit 1
fi
apksigner sign --ks "$store" --ks-pass "file:$pass" --ks-key-alias keyloom \
    --out "$apk" "$work/aligned.apk"
apksigner verify --min-sdk-version 27 "$apk"
zipalign -c 4 "$apk"
echo "Signed and verified: $apk"
