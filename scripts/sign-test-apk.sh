#!/usr/bin/env bash
# Sign a non-debuggable test candidate with an external test keystore.
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK}"
keydir="${SKYFALL_TEST_KEY_DIR:-$HOME/.android/skyfall-preview}"
tools="$ANDROID_HOME/build-tools/35.0.0"
case "${1:-release}" in
    voiceRelease)
        unsigned=app/build/outputs/apk/voiceRelease/app-voiceRelease-unsigned.apk
        product=Skyfall-HandsFree
        ;;
    release)
        unsigned=app/build/outputs/apk/release/app-release-unsigned.apk
        product=Skyfall
        ;;
    *)
        echo "Usage: $0 [voiceRelease|release]" >&2
        exit 1
        ;;
esac
version=$("$tools/aapt" dump badging "$unsigned" | sed -n "s/^package: .*versionName='\([^']*\)'.*/\1/p")
[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+-rc\.[0-9]+$ ]] || {
    echo "Expected a built release candidate with an x.y.z-rc.n version name." >&2
    exit 1
}
mkdir -p dist
name="$product-$version-test.apk"
"$tools/apksigner" sign --ks "$keydir/test.p12" --ks-key-alias skyfall-test \
    --ks-pass "file:$keydir/password" --v4-signing-enabled false --out "dist/$name" "$unsigned"
"$tools/apksigner" verify --verbose --print-certs "dist/$name"
"$tools/zipalign" -c -P 16 4 "dist/$name"
if [[ "$product" == Skyfall-HandsFree ]]; then
    python3 scripts/verify_voice_release.py "dist/$name"
fi
(cd dist && sha256sum "$name" > "$name.sha256" && sha256sum --check "$name.sha256")
