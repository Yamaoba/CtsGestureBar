#!/usr/bin/env bash
# Manual build (no Gradle): aapt2 -> javac -> d8 -> zipalign -> apksigner.
# Needs: JDK 17, Android SDK platform android-34 + build-tools 34.0.0,
# and the libxposed API 101 AAR (compile-only, not packaged).
set -euo pipefail
cd "$(dirname "$0")"

if [ -z "${JAVA_HOME:-}" ]; then
  for d in "$PWD"/tools/jdk-17* /usr/lib/jvm/java-17-openjdk-amd64; do
    if [ -x "$d/bin/javac" ]; then JAVA_HOME="$d"; break; fi
  done
fi
export JAVA_HOME="${JAVA_HOME:?JDK 17 not found, set JAVA_HOME}"
export PATH="$JAVA_HOME/bin:$PATH"
ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
BT="$ANDROID_HOME/build-tools/34.0.0"
ANDROID_JAR="$ANDROID_HOME/platforms/android-34/android.jar"
XPOSED_AAR="tools/libxposed-api-101.aar"
XPOSED_JAR="tools/libxposed-aar/classes.jar"
if [ ! -f "$XPOSED_JAR" ]; then
  curl -L --fail -o "$XPOSED_AAR" \
    "https://repo1.maven.org/maven2/io/github/libxposed/api/101.0.0/api-101.0.0.aar"
  mkdir -p tools/libxposed-aar
  (cd tools/libxposed-aar && jar xf "../libxposed-api-101.aar")
fi

VERSION_CODE="$(sed -n 's/^VERSION_CODE=//p' gradle.properties)"
VERSION_NAME="$(sed -n 's/^VERSION_NAME=//p' gradle.properties)"
echo "Building CtsGestureBar $VERSION_NAME ($VERSION_CODE)"

OUT="app/build/manual"
rm -rf "$OUT"
mkdir -p "$OUT/res" "$OUT/gen" "$OUT/classes" "$OUT/dex" "$OUT/stubs"

"$BT/aapt2" compile --dir app/src/main/res -o "$OUT/res/res.zip"
"$BT/aapt2" link \
  -o "$OUT/unsigned.apk" \
  -I "$ANDROID_JAR" \
  --manifest app/src/main/AndroidManifest.xml \
  --java "$OUT/gen" \
  --min-sdk-version 29 --target-sdk-version 34 \
  --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" \
  "$OUT/res/res.zip"

# Hidden framework classes (InputChannel/InputEventReceiver) are not in
# the SDK stub jar; compile against local stubs, never package them.
javac -source 8 -target 8 -nowarn \
  -bootclasspath "$ANDROID_JAR" \
  -d "$OUT/stubs" tools/stubs/android/view/InputChannel.java \
  tools/stubs/android/view/InputEventReceiver.java
find app/src/main/java "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
javac -source 8 -target 8 -nowarn \
  -bootclasspath "$ANDROID_JAR" \
  -classpath "$OUT/stubs:$XPOSED_JAR" \
  -d "$OUT/classes" @"$OUT/sources.txt"

# Only our classes go into the dex; the Xposed API is provided by LSPosed.
"$BT/d8" --lib "$ANDROID_JAR" --min-api 29 --output "$OUT/dex" \
  $(find "$OUT/classes" -name '*.class')

cp "$OUT/unsigned.apk" "$OUT/with-dex.apk"
(cd "$OUT/dex" && jar uf "../with-dex.apk" classes.dex)
# libxposed module metadata (module.prop, java_init.list, scope.list)
(cd app/src/main/resources && jar uf "../../../../$OUT/with-dex.apk" META-INF/xposed/module.prop META-INF/xposed/java_init.list META-INF/xposed/scope.list)
"$BT/zipalign" -f 4 "$OUT/with-dex.apk" "$OUT/aligned.apk"

KEYSTORE="app/build/debug.keystore"
mkdir -p app/build
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -keystore "$KEYSTORE" -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
fi
APK="app/build/outputs/apk/debug/app-debug.apk"
mkdir -p "$(dirname "$APK")"
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass pass:android \
  --key-pass pass:android --out "$APK" "$OUT/aligned.apk"
"$BT/apksigner" verify "$APK"
"$BT/aapt2" dump badging "$APK" | head -5
ls -lh "$APK"
sha256sum "$APK"
