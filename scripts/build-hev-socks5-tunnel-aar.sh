#!/usr/bin/env bash
set -euo pipefail

# Builds app/libs/hev-socks5-tunnel.aar directly from the official heiher/hev-socks5-tunnel
# source release with APP_PLATFORM=android-26 so Nod genuinely supports Android 8.0+ (API 26)
# without any unsafe manifest override hacks.

HEV_TAG="${1:-2.21.0}"
ABIS="${HEV_ABIS:-arm64-v8a armeabi-v7a x86_64}"
NDK_DIR="${NDK_HOME:-${ANDROID_NDK_HOME:-}}"

if [[ -z "$NDK_DIR" || ! -d "$NDK_DIR" ]]; then
  SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
  if [[ -n "$SDK_ROOT" && -d "$SDK_ROOT/ndk" ]]; then
    NDK_DIR="$(ls -d "$SDK_ROOT"/ndk/* 2>/dev/null | sort -V | tail -n 1 || true)"
  fi
fi

if [[ -z "$NDK_DIR" || ! -x "$NDK_DIR/ndk-build" ]]; then
  echo "Error: Android NDK (ndk-build) not found. Set NDK_HOME or install NDK via sdkmanager." >&2
  exit 1
fi

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT_AAR="${ROOT_DIR}/app/libs/hev-socks5-tunnel.aar"
WORK_DIR="$(mktemp -d)"
cleanup() {
  rm -rf "$WORK_DIR"
}
trap cleanup EXIT

echo "Building hev-socks5-tunnel (${HEV_TAG}) for android-26 using NDK: ${NDK_DIR}"
git clone --depth 1 --branch "$HEV_TAG" --recursive https://github.com/heiher/hev-socks5-tunnel.git "$WORK_DIR/src"

ln -s "$WORK_DIR/src" "$WORK_DIR/src/jni"
"$NDK_DIR/ndk-build" \
  -C "$WORK_DIR/src" \
  NDK_PROJECT_PATH="$WORK_DIR/src" \
  APP_MODULES="hev-socks5-tunnel" \
  APP_PLATFORM="android-26" \
  APP_ABI="$ABIS" \
  -j"$(nproc)"

mkdir -p "$WORK_DIR/aar/jni" "$WORK_DIR/classes"
for abi in $ABIS; do
  SO_FILE="$WORK_DIR/src/libs/$abi/libhev-socks5-tunnel.so"
  if [[ ! -s "$SO_FILE" ]]; then
    echo "Error: missing compiled native library $SO_FILE" >&2
    exit 1
  fi
  mkdir -p "$WORK_DIR/aar/jni/$abi"
  cp "$SO_FILE" "$WORK_DIR/aar/jni/$abi/libhev-socks5-tunnel.so"
done

javac --release 8 -Xlint:-options -d "$WORK_DIR/classes" \
  "$WORK_DIR/src/android/hev/htproxy/TProxyService.java"
(cd "$WORK_DIR/classes" && jar cf "$WORK_DIR/aar/classes.jar" .)

cat > "$WORK_DIR/aar/proguard.txt" <<'EOF'
-keep class hev.htproxy.** { *; }
EOF

cat > "$WORK_DIR/aar/AndroidManifest.xml" <<'EOF'
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="hev.socks5.tunnel">
  <uses-sdk android:minSdkVersion="26"/>
</manifest>
EOF

mkdir -p "$(dirname "$OUT_AAR")"
rm -f "$OUT_AAR"
(cd "$WORK_DIR/aar" && zip -q -r "$OUT_AAR" .)

unzip -t "$OUT_AAR" >/dev/null
echo "Built $OUT_AAR ($(du -h "$OUT_AAR" | cut -f1)) with minSdkVersion=26"
