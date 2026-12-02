#!/usr/bin/env bash
# Build the overlay APK with aapt2 alone - no Gradle, no Android project.
# Needs: Android SDK build-tools + one platform (android.jar), a JDK for keytool/apksigner.
#
#   ./build.sh              -> build/overlay-unsigned.apk (signed in place)
#
set -euo pipefail

SDK=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}
BT=$(ls -d "$SDK"/build-tools/* 2>/dev/null | sort -V | tail -1)
PLATFORM=$(ls -d "$SDK"/platforms/android-* 2>/dev/null | sort -V | tail -1)
[ -n "${BT:-}" ] && [ -n "${PLATFORM:-}" ] || {
    echo "Android SDK not found (set ANDROID_HOME)" >&2
    exit 1
}

OUT=${1:-build}
mkdir -p "$OUT"

"$BT/aapt2" compile --dir res -o "$OUT/res.zip"
"$BT/aapt2" link \
    -o "$OUT/overlay-unsigned.apk" \
    -I "$PLATFORM/android.jar" \
    --manifest AndroidManifest.xml \
    "$OUT/res.zip"

# throwaway key: an RRO only has to be signed, not with a specific key
if [ ! -f "$OUT/debug.jks" ]; then
    keytool -genkeypair -keystore "$OUT/debug.jks" \
        -storepass android -keypass android -alias kj5 \
        -dname "CN=kj5-volume" -keyalg RSA -keysize 2048 -validity 10000
fi

"$BT/apksigner" sign --ks "$OUT/debug.jks" --ks-pass pass:android --key-pass pass:android \
    "$OUT/overlay-unsigned.apk"

echo "signed: $OUT/overlay-unsigned.apk"
echo "install: adb install -r $OUT/overlay-unsigned.apk"
echo "enable : adb shell cmd overlay enable --user 0 dev.kj5.volume.overlay"
