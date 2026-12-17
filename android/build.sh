#!/usr/bin/env bash
# GridTray APK build: standard JDK + Android SDK build-tools only (no Gradle, no third-party jars).
set -euo pipefail
cd "$(dirname "$0")"
: "${ANDROID_HOME:?Set ANDROID_HOME to your Android SDK directory}"
export PATH="${JAVA_HOME:+$JAVA_HOME/bin:}$ANDROID_HOME/build-tools/${BUILD_TOOLS:-35.0.1}:$PATH"
platform="$ANDROID_HOME/platforms/android-35/android.jar"
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
mkdir -p "$out"/{assets,classes,dex} ../dist
cp web/* "$out/assets/"
aapt2 compile --dir res -o "$out/res.zip"
aapt2 link -I "$platform" --manifest AndroidManifest.xml -A "$out/assets" -o "$out/app.apk" "$out/res.zip"
javac -encoding UTF-8 --release 8 -classpath "$platform" -d "$out/classes" src/io/github/rayyu999/gridtray/*.java
jar cf "$out/code.jar" -C "$out/classes" .
d8 --min-api 26 --lib "$platform" --output "$out/dex" "$out/code.jar"
jar uf "$out/app.apk" -C "$out/dex" classes.dex
zipalign -f 4 "$out/app.apk" "$out/aligned.apk"
key="${GRIDTRAY_KEYSTORE:-$HOME/.android/gridtray-local.p12}"
if [[ -z "${GRIDTRAY_KEYSTORE:-}" ]]; then
    export GRIDTRAY_KEY_PASS=android
    if [[ ! -e "$key" ]]; then
        (umask 077; mkdir -p "$(dirname "$key")"
         keytool -genkeypair -keystore "$key" -storepass:env GRIDTRAY_KEY_PASS -keyalg RSA -keysize 3072 \
             -alias gridtray -validity 10000 -dname "CN=GridTray Local Test")
    fi
fi
apksigner sign --ks "$key" --ks-pass env:GRIDTRAY_KEY_PASS --out ../dist/GridTray-Android.apk "$out/aligned.apk"
apksigner verify --verbose ../dist/GridTray-Android.apk
( shasum -a 256 ../dist/GridTray-Android.apk 2>/dev/null || sha256sum ../dist/GridTray-Android.apk )
