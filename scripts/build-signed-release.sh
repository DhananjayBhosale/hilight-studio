#!/usr/bin/env bash
# Builds a verified HiLight release with the permanent signing identity.
# Signing settings come from the environment or from the git-ignored scripts/signing.local.env
# (copy scripts/signing.local.env.example). Passwords come from the environment or macOS Keychain
# and exist only in this short-lived, no-daemon build. The configuration cache is off here, so they
# are never written to the project's .gradle folder.
set -euo pipefail

SCRIPT_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
if [ -n "${HILIGHT_PROJECT_DIR:-}" ]; then
  ROOT="$(cd "$HILIGHT_PROJECT_DIR" && pwd)"
elif [ -x "$PWD/gradlew" ] && [ -f "$PWD/app/build.gradle.kts" ]; then
  ROOT="$PWD"
else
  ROOT="$SCRIPT_ROOT"
fi
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
DEVICE=""

usage() {
  echo "Usage: $(basename "$0") [--device SERIAL]"
  echo "Builds and verifies the signed APK. --device also installs it with Android CLI."
}

while [ "$#" -gt 0 ]; do
  case "$1" in
    --device)
      [ "$#" -ge 2 ] || { usage >&2; exit 2; }
      DEVICE="$2"
      shift 2
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      usage >&2
      exit 2
      ;;
  esac
done

SIGNING_CONFIG="${HILIGHT_SIGNING_CONFIG:-$ROOT/scripts/signing.local.env}"
if [ -f "$SIGNING_CONFIG" ]; then
  # shellcheck source=/dev/null
  . "$SIGNING_CONFIG"
fi
MISSING=""
for NAME in HILIGHT_STORE_FILE HILIGHT_KEY_ALIAS HILIGHT_EXPECTED_CERT; do
  [ -n "${!NAME:-}" ] || MISSING="$MISSING $NAME"
done
if [ -n "$MISSING" ]; then
  echo "missing signing settings:$MISSING" >&2
  echo "Set them in the environment or in $SIGNING_CONFIG (see scripts/signing.local.env.example)." >&2
  exit 1
fi
KEYSTORE="$HILIGHT_STORE_FILE"
KEY_ALIAS="$HILIGHT_KEY_ALIAS"
EXPECTED_CERT="$(printf '%s' "$HILIGHT_EXPECTED_CERT" | tr -d ':[:space:]' | tr '[:upper:]' '[:lower:]')"
OUTPUT_ROOT="${HILIGHT_RELEASE_OUTPUT_DIR:-$ROOT/app/release}"

[ -f "$KEYSTORE" ] || { echo "missing release keystore: $KEYSTORE" >&2; exit 1; }
[ -x "$ROOT/gradlew" ] || { echo "missing Gradle wrapper" >&2; exit 1; }
[ -d "$SDK" ] || { echo "missing Android SDK: $SDK" >&2; exit 1; }

cleanup() {
  unset STORE_PASSWORD KEY_PASSWORD
}
trap cleanup EXIT HUP INT TERM

STORE_PASSWORD="${HILIGHT_STORE_PASSWORD:-}"
KEY_PASSWORD="${HILIGHT_KEY_PASSWORD:-}"
if [ -z "$STORE_PASSWORD" ] || [ -z "$KEY_PASSWORD" ]; then
  [ "$(uname -s)" = "Darwin" ] \
    || { echo "signing passwords are missing and macOS Keychain is unavailable" >&2; exit 1; }
  command -v security >/dev/null || { echo "missing macOS security tool" >&2; exit 1; }
  [ -n "${HILIGHT_KEYCHAIN_STORE_ACCOUNT:-}" ] && [ -n "${HILIGHT_KEYCHAIN_KEY_ACCOUNT:-}" ] || {
    echo "signing passwords are missing: set HILIGHT_STORE_PASSWORD and HILIGHT_KEY_PASSWORD," >&2
    echo "or HILIGHT_KEYCHAIN_STORE_ACCOUNT and HILIGHT_KEYCHAIN_KEY_ACCOUNT for macOS Keychain" >&2
    exit 1
  }
  STORE_PASSWORD="$(security find-generic-password -a "$HILIGHT_KEYCHAIN_STORE_ACCOUNT" -w)" \
    || { echo "keystore password is not available in macOS Keychain" >&2; exit 1; }
  KEY_PASSWORD="$(security find-generic-password -a "$HILIGHT_KEYCHAIN_KEY_ACCOUNT" -w)" \
    || { echo "key password is not available in macOS Keychain" >&2; exit 1; }
fi

cd "$ROOT"
ANDROID_HOME="$SDK" \
HILIGHT_STORE_FILE="$KEYSTORE" \
HILIGHT_STORE_PASSWORD="$STORE_PASSWORD" \
HILIGHT_KEY_ALIAS="$KEY_ALIAS" \
HILIGHT_KEY_PASSWORD="$KEY_PASSWORD" \
  ./gradlew --no-daemon --no-configuration-cache :app:assembleGithubRelease

cleanup

APK="$ROOT/app/build/outputs/apk/github/release/app-github-release.apk"
[ -f "$APK" ] || {
  echo "signed APK was not produced; refusing any unsigned release artifact" >&2
  exit 1
}

APKSIGNER="$(find "$SDK/build-tools" -maxdepth 2 -type f -name apksigner -print \
  | sort -V | tail -1)"
AAPT2="$(find "$SDK/build-tools" -maxdepth 2 -type f -name aapt2 -print \
  | sort -V | tail -1)"
[ -x "$APKSIGNER" ] || { echo "missing apksigner" >&2; exit 1; }
[ -x "$AAPT2" ] || { echo "missing aapt2" >&2; exit 1; }

CERT="$($APKSIGNER verify --print-certs "$APK" \
  | awk -F': ' '/Signer #1 certificate SHA-256 digest:/{print tolower($2); exit}')"
[ "$CERT" = "$EXPECTED_CERT" ] || {
  echo "release certificate mismatch; refusing artifact" >&2
  exit 1
}

VERSION="$($AAPT2 dump badging "$APK" \
  | sed -n "s/^package:.*versionName='\([^']*\)'.*/\1/p" \
  | head -1)"
[ -n "$VERSION" ] || { echo "could not read APK version" >&2; exit 1; }

STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
DEST_DIR="$OUTPUT_ROOT/v$VERSION"
DEST="$DEST_DIR/HiLight-Studio-v${VERSION}-experimental-signed-${STAMP}.apk"
mkdir -p "$DEST_DIR"
chmod 700 "$OUTPUT_ROOT" "$DEST_DIR"
cp "$APK" "$DEST"
chmod 600 "$DEST"

echo "Signed APK: $DEST"
echo "Certificate SHA-256: $CERT"
shasum -a 256 "$DEST"

if [ -n "$DEVICE" ]; then
  command -v android >/dev/null || { echo "Android CLI is not installed" >&2; exit 1; }
  android install --use-delta-install --device="$DEVICE" --apks="$DEST" --install-options=-r
fi
