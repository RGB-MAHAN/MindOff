#!/bin/sh
set -e
APP_HOME=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd -P)
GRADLE_VERSION=9.5.0
GRADLE_HOME="${GRADLE_USER_HOME:-$HOME/.gradle}/wrapper/dists/gradle-$GRADLE_VERSION-bin/mindoff-portable/gradle-$GRADLE_VERSION"
GRADLE_ZIP="${GRADLE_HOME%/gradle-$GRADLE_VERSION}/gradle-$GRADLE_VERSION-bin.zip"
GRADLE_URL="https://services.gradle.org/distributions/gradle-$GRADLE_VERSION-bin.zip"
GRADLE_SHA256=553c78f50dafcd54d65b9a444649057857469edf836431389695608536d6b746

if [ -x "$GRADLE_HOME/bin/gradle" ]; then
  exec "$GRADLE_HOME/bin/gradle" "$@"
fi

mkdir -p "$(dirname "$GRADLE_HOME")"
TMP_ZIP="${GRADLE_ZIP}.tmp"
if [ ! -f "$GRADLE_ZIP" ]; then
  echo "Downloading Gradle $GRADLE_VERSION..."
  if command -v curl >/dev/null 2>&1; then
    curl -fL --retry 3 --connect-timeout 15 -o "$TMP_ZIP" "$GRADLE_URL"
  elif command -v wget >/dev/null 2>&1; then
    wget -O "$TMP_ZIP" "$GRADLE_URL"
  else
    echo "Error: curl or wget is required to download Gradle." >&2
    exit 1
  fi
  if command -v shasum >/dev/null 2>&1; then
    ACTUAL=$(shasum -a 256 "$TMP_ZIP" | awk '{print $1}')
  elif command -v sha256sum >/dev/null 2>&1; then
    ACTUAL=$(sha256sum "$TMP_ZIP" | awk '{print $1}')
  else
    echo "Error: shasum or sha256sum is required." >&2
    rm -f "$TMP_ZIP"
    exit 1
  fi
  if [ "$ACTUAL" != "$GRADLE_SHA256" ]; then
    echo "Error: Gradle checksum mismatch." >&2
    rm -f "$TMP_ZIP"
    exit 1
  fi
  mv "$TMP_ZIP" "$GRADLE_ZIP"
fi

EXTRACT_ROOT="$(dirname "$GRADLE_HOME")"
if [ ! -x "$GRADLE_HOME/bin/gradle" ]; then
  TMP_DIR="$EXTRACT_ROOT/.extract-$$"
  rm -rf "$TMP_DIR"
  mkdir -p "$TMP_DIR"
  unzip -q "$GRADLE_ZIP" -d "$TMP_DIR"
  FOUND="$TMP_DIR/gradle-$GRADLE_VERSION"
  if [ ! -x "$FOUND/bin/gradle" ]; then
    echo "Error: Gradle archive did not contain the expected distribution." >&2
    rm -rf "$TMP_DIR"
    exit 1
  fi
  rm -rf "$GRADLE_HOME"
  mv "$FOUND" "$GRADLE_HOME"
  rm -rf "$TMP_DIR"
fi

exec "$GRADLE_HOME/bin/gradle" "$@"
