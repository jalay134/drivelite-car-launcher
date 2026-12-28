#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SDK_DIR="${ANDROID_HOME:-/opt/android-sdk}"
BUILD_TOOLS="$SDK_DIR/build-tools/35.0.0"
PLATFORM_JAR="$SDK_DIR/platforms/android-34/android.jar"

OUT_DIR="$PROJECT_DIR/build"
DIST_DIR="$PROJECT_DIR/dist"
APK_UNSIGNED="$OUT_DIR/DriveLite-unsigned.apk"
APK_ALIGNED="$OUT_DIR/DriveLite-aligned.apk"
APK_SIGNED="$DIST_DIR/DriveLite.apk"
KEYSTORE="$PROJECT_DIR/drivelite-release.jks"

rm -rf "$OUT_DIR"
mkdir -p "$OUT_DIR/compiled_res" "$OUT_DIR/gen" "$OUT_DIR/classes" "$OUT_DIR/dex" "$DIST_DIR"

echo "[1/6] Compiling resources with aapt2..."
"$BUILD_TOOLS/aapt2" compile --dir "$PROJECT_DIR/res" -o "$OUT_DIR/compiled_res.zip"

echo "[2/6] Linking resources and generating R.java..."
"$BUILD_TOOLS/aapt2" link \
  -o "$APK_UNSIGNED" \
  -I "$PLATFORM_JAR" \
  --manifest "$PROJECT_DIR/AndroidManifest.xml" \
  --java "$OUT_DIR/gen" \
  --auto-add-overlay \
  "$OUT_DIR/compiled_res.zip"

echo "[3/6] Compiling Java sources..."
javac -Xlint:-options -source 1.8 -target 1.8 \
  -bootclasspath "$PLATFORM_JAR" \
  -d "$OUT_DIR/classes" \
  $(find "$PROJECT_DIR/src" "$OUT_DIR/gen" -name '*.java')

echo "[4/6] Converting bytecode to DEX with d8..."
"$BUILD_TOOLS/d8" \
  --lib "$PLATFORM_JAR" \
  --min-api 23 \
  --output "$OUT_DIR/dex" \
  $(find "$OUT_DIR/classes" -name '*.class')

echo "[5/6] Packaging classes.dex and aligning APK..."
(
  cd "$OUT_DIR/dex"
  zip -q -u "$APK_UNSIGNED" classes.dex
)
"$BUILD_TOOLS/zipalign" -f -p 4 "$APK_UNSIGNED" "$APK_ALIGNED"

echo "[6/6] Signing APK..."
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -v \
    -keystore "$KEYSTORE" \
    -storepass drivelite123 \
    -keypass drivelite123 \
    -alias drivelite \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=DriveLite Car Launcher, O=DriveLite, C=IN" >/dev/null 2>&1
fi

"$BUILD_TOOLS/apksigner" sign \
  --ks "$KEYSTORE" \
  --ks-pass pass:drivelite123 \
  --key-pass pass:drivelite123 \
  --ks-key-alias drivelite \
  --v1-signing-enabled true \
  --v2-signing-enabled true \
  --out "$APK_SIGNED" \
  "$APK_ALIGNED"

echo "Verifying APK signature and manifest..."
"$BUILD_TOOLS/apksigner" verify --verbose "$APK_SIGNED" | head -n 10
ls -lh "$APK_SIGNED"
echo "DONE: $APK_SIGNED"
