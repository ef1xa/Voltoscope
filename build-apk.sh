#!/usr/bin/env bash
set -euo pipefail

# VoltScope Automated Android APK Builder
# Usage:
#   bash build-apk.sh           # Builds Debug APK (default)
#   bash build-apk.sh debug     # Builds Debug APK
#   bash build-apk.sh release   # Builds Signed Release APK
#   bash build-apk.sh all       # Builds both Debug and Release APKs

BUILD_MODE="${1:-debug}"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$SCRIPT_DIR"

OUTPUT_DIR="$SCRIPT_DIR/dist"
mkdir -p "$OUTPUT_DIR"

# 1. Resolve Gradle command (require gradle-wrapper.jar alongside ./gradlew)
if [ -f "./gradlew" ] && [ -f "gradle/wrapper/gradle-wrapper.jar" ]; then
  chmod +x ./gradlew
  GRADLE_CMD="./gradlew"
elif command -v gradle >/dev/null 2>&1; then
  GRADLE_CMD="gradle"
else
  echo "Error: Neither a complete ./gradlew wrapper nor 'gradle' was found on PATH." >&2
  echo "Install Gradle 9.3.1+ or add gradle/wrapper/gradle-wrapper.jar, then re-run this script." >&2
  exit 1
fi

# Ensure .env exists for Secrets Gradle Plugin
if [ ! -f "$SCRIPT_DIR/.env" ]; then
  if [ -f "$SCRIPT_DIR/.env.example" ]; then
    cp "$SCRIPT_DIR/.env.example" "$SCRIPT_DIR/.env"
  else
    touch "$SCRIPT_DIR/.env"
  fi
fi

# Compute a strictly increasing monotonic versionCode (1-second UTC ticks since 2025-01-01)
# matching app/build.gradle.kts so every build updates cleanly over the previous one.
if [ -z "${VERSION_CODE:-}" ]; then
  NOW_UTC="$(date -u +%s)"
  COMPUTED_CODE=$(( NOW_UTC - 1735689600 ))
  if [ "$COMPUTED_CODE" -lt 10000000 ]; then
    COMPUTED_CODE=10000000
  fi
  VERSION_CODE="$COMPUTED_CODE"
fi
export VERSION_CODE
export APP_VERSION_CODE="$VERSION_CODE"

if [ -z "${VERSION_NAME:-}" ]; then
  VERSION_NAME="1.0.$(( VERSION_CODE % 100000 ))"
fi
export VERSION_NAME
export APP_VERSION_NAME="$VERSION_NAME"

GRADLE_FLAGS=(
  --no-daemon
  --no-configuration-cache
  --stacktrace
  -Dorg.gradle.jvmargs="-Xmx3g -Dfile.encoding=UTF-8"
  "-PVERSION_CODE=${VERSION_CODE}"
  "-PVERSION_NAME=${VERSION_NAME}"
)

ensure_debug_keystore() {
  if [ ! -f "$SCRIPT_DIR/debug.keystore" ]; then
    if [ -n "${DEBUG_KEYSTORE_BASE64:-}" ]; then
      echo "Restoring debug.keystore from DEBUG_KEYSTORE_BASE64..."
      printf '%s' "$DEBUG_KEYSTORE_BASE64" | tr -d '\r\n ' | base64 --decode > "$SCRIPT_DIR/debug.keystore"
    elif [ -s "$SCRIPT_DIR/debug.keystore.base64" ]; then
      echo "Restoring deterministic debug.keystore from debug.keystore.base64..."
      tr -d '\r\n ' < "$SCRIPT_DIR/debug.keystore.base64" | base64 --decode > "$SCRIPT_DIR/debug.keystore"
    else
      echo "Generating debug.keystore..."
      keytool -genkeypair -v \
        -keystore "$SCRIPT_DIR/debug.keystore" \
        -storepass android \
        -alias androiddebugkey \
        -keypass android \
        -keyalg RSA \
        -keysize 2048 \
        -validity 10000 \
        -dname "CN=Android Debug,O=Android,C=US"
    fi
  fi
}

build_debug() {
  ensure_debug_keystore
  echo "Building VoltScope v${VERSION_NAME} (code ${VERSION_CODE}) Debug APK..."
  "$GRADLE_CMD" :app:assembleDebug "${GRADLE_FLAGS[@]}"

  local apk
  apk="$(find app/build/outputs/apk/debug -maxdepth 2 -name "*.apk" | head -n 1 || true)"
  if [ -z "$apk" ] || [ ! -f "$apk" ]; then
    echo "Error: Debug APK was not found in app/build/outputs/apk/debug." >&2
    exit 1
  fi

  cp -f "$apk" "$OUTPUT_DIR/VoltScope-v${VERSION_NAME}.apk"
  echo "Debug APK ready: $OUTPUT_DIR/VoltScope-v${VERSION_NAME}.apk"
}

build_release() {
  local keystore_file="${KEYSTORE_PATH:-$SCRIPT_DIR/my-upload-key.jks}"
  if [ ! -f "$keystore_file" ] || [ -z "${STORE_PASSWORD:-}" ] || [ -z "${KEY_PASSWORD:-}" ]; then
    echo "Error: Release builds require a keystore file plus STORE_PASSWORD and KEY_PASSWORD." >&2
    echo "Expected keystore at: $keystore_file (or set KEYSTORE_PATH)." >&2
    exit 1
  fi

  echo "Building VoltScope v${VERSION_NAME} (code ${VERSION_CODE}) Signed Release APK..."
  "$GRADLE_CMD" :app:assembleRelease "${GRADLE_FLAGS[@]}"

  local apk
  apk="$(find app/build/outputs/apk/release -maxdepth 2 -name "*.apk" | head -n 1 || true)"
  if [ -z "$apk" ] || [ ! -f "$apk" ]; then
    echo "Error: Release APK was not found in app/build/outputs/apk/release." >&2
    exit 1
  fi

  cp -f "$apk" "$OUTPUT_DIR/VoltScope-v${VERSION_NAME}-release.apk"
  echo "Release APK ready: $OUTPUT_DIR/VoltScope-v${VERSION_NAME}-release.apk"
}

case "$BUILD_MODE" in
  debug)
    build_debug
    ;;
  release)
    build_release
    ;;
  all)
    build_debug
    build_release
    ;;
  *)
    echo "Usage: bash build-apk.sh [debug|release|all]" >&2
    exit 1
    ;;
esac

ls -lh "$OUTPUT_DIR"/*.apk
