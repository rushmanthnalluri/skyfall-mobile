#!/usr/bin/env bash
# Sign a non-debuggable test candidate with an external test keystore.
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK}"
keydir="${SKYFALL_TEST_KEY_DIR:-$HOME/.android/skyfall-preview}"
tools="$ANDROID_HOME/build-tools/35.0.0"
unsigned=app/build/outputs/apk/release/app-release-unsigned.apk
version=$("$tools/aapt" dump badging "$unsigned" | sed -n "s/^package: .*versionName='\([^']*\)'.*/\1/p")
[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+-rc\.[0-9]+$ ]] || {
    echo "Expected a built release candidate with an x.y.z-rc.n version name." >&2
    exit 1
}
mkdir -p dist
name="Skyfall-$version-test.apk"
"$tools/apksigner" sign --ks "$keydir/test.p12" --ks-key-alias skyfall-test \
    --ks-pass "file:$keydir/password" --v4-signing-enabled false --out "dist/$name" "$unsigned"
"$tools/apksigner" verify --verbose --print-certs "dist/$name"
"$tools/zipalign" -c 4 "dist/$name"
(cd dist && sha256sum "$name" > "$name.sha256" && sha256sum --check "$name.sha256")
