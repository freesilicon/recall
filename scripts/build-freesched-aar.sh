#!/usr/bin/env bash
# Fetch/sync freesilicon/freesched at the pinned commit and build its
# 16 KiB-aligned arm64-v8a Android AAR into app/libs/freesched-android.aar.
#
# Copyright 2026 FreeSilicon Contributors
# SPDX-License-Identifier: Apache-2.0
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
FREESCHED_COMMIT="c795eed1dea055fdade0929bf8654bcccfa06f66"
FREESCHED_REPO_URL="https://github.com/freesilicon/freesched.git"
SRC_DIR="${FREESCHED_SRC_DIR:-$REPO_ROOT/.third_party/freesched}"
OUT_AAR="$REPO_ROOT/app/libs/freesched-android.aar"

mkdir -p "$REPO_ROOT/.third_party" "$REPO_ROOT/app/libs"

if [ -n "${FREESCHED_SRC_DIR:-}" ]; then
  if [ ! -d "$SRC_DIR/.git" ]; then
    echo "ERROR: FREESCHED_SRC_DIR ($SRC_DIR) is not a git repository" >&2
    exit 1
  fi
  ACTUAL_SHA="$(git -C "$SRC_DIR" rev-parse HEAD)"
  if [ "$ACTUAL_SHA" != "$FREESCHED_COMMIT" ]; then
    echo "ERROR: FREESCHED_SRC_DIR HEAD ($ACTUAL_SHA) != pinned $FREESCHED_COMMIT" >&2
    exit 1
  fi
else
  if [ ! -d "$SRC_DIR/.git" ]; then
    git init -q "$SRC_DIR"
    git -C "$SRC_DIR" remote add origin "$FREESCHED_REPO_URL"
  fi
  CURRENT_SHA="$(git -C "$SRC_DIR" rev-parse --verify HEAD 2>/dev/null || true)"
  if [ "$CURRENT_SHA" != "$FREESCHED_COMMIT" ]; then
    git -C "$SRC_DIR" fetch --depth 1 origin "$FREESCHED_COMMIT"
    git -C "$SRC_DIR" checkout --detach --force "$FREESCHED_COMMIT"
  fi
fi

# Resolve Android SDK and NDK paths if not explicitly exported.
SDK_DIR="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -z "$SDK_DIR" ] && [ -d "$HOME/Library/Android/sdk" ]; then
  SDK_DIR="$HOME/Library/Android/sdk"
fi
if [ -z "$SDK_DIR" ] || [ ! -d "$SDK_DIR" ]; then
  echo "ERROR: Android SDK not found (set ANDROID_HOME or ANDROID_SDK_ROOT)" >&2
  exit 1
fi
export ANDROID_HOME="$SDK_DIR"
export ANDROID_SDK_ROOT="$SDK_DIR"

if [ -z "${ANDROID_NDK_HOME:-}" ] && [ -d "$SDK_DIR/ndk" ]; then
  ANDROID_NDK_HOME="$(ls -d "$SDK_DIR"/ndk/* 2>/dev/null | sort -V | tail -n 1 || true)"
  export ANDROID_NDK_HOME
fi

# Write ephemeral local.properties inside the synced freesched/android checkout.
printf 'sdk.dir=%s\n' "$SDK_DIR" > "$SRC_DIR/android/local.properties"

GRADLE_BIN="$REPO_ROOT/gradlew"
if [ ! -f "$REPO_ROOT/gradle/wrapper/gradle-wrapper.jar" ]; then
  if command -v gradle >/dev/null 2>&1; then
    gradle -p "$REPO_ROOT" wrapper --gradle-version 8.10.2
  else
    echo "ERROR: gradle/wrapper/gradle-wrapper.jar missing and gradle not on PATH" >&2
    exit 1
  fi
fi
if [ ! -x "$GRADLE_BIN" ]; then
  if command -v gradle >/dev/null 2>&1; then
    GRADLE_BIN="$(command -v gradle)"
  else
    echo "ERROR: gradlew not found at $REPO_ROOT/gradlew and gradle not on PATH" >&2
    exit 1
  fi
fi

"$GRADLE_BIN" -p "$SRC_DIR/android" --no-daemon assembleRelease

BUILT_AAR="$SRC_DIR/android/build/outputs/aar/android-release.aar"
if [ ! -f "$BUILT_AAR" ]; then
  BUILT_AAR="$(find "$SRC_DIR/android/build/outputs/aar" -name '*.aar' | head -n 1 || true)"
fi
if [ -z "$BUILT_AAR" ] || [ ! -f "$BUILT_AAR" ]; then
  echo "ERROR: freesched AAR build succeeded but no .aar output was found" >&2
  exit 1
fi

# Repackage .so entries with ZIP_STORED and 16 KiB zipalign so the AAR passes
# strict 16 KiB verification directly in addition to APK-time jniLibs packaging.
TMP_AAR="$(mktemp "${TMPDIR:-/tmp}/freesched-aar.XXXXXX.aar")"
python3 - "$BUILT_AAR" "$TMP_AAR" <<'PY'
import sys, zipfile
src_path, dst_path = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(src_path, "r") as zin, zipfile.ZipFile(dst_path, "w") as zout:
    for info in zin.infolist():
        data = zin.read(info.filename)
        comp = zipfile.ZIP_STORED if info.filename.endswith(".so") else zipfile.ZIP_DEFLATED
        new_info = zipfile.ZipInfo(info.filename, date_time=info.date_time)
        new_info.compress_type = comp
        new_info.external_attr = info.external_attr or (0o644 << 16)
        zout.writestr(new_info, data)
PY

ZIPALIGN_BIN="$(command -v zipalign || true)"
if [ -z "$ZIPALIGN_BIN" ]; then
  ZIPALIGN_DIR="$(ls -d "$SDK_DIR"/build-tools/* 2>/dev/null | sort -V | tail -n 1 || true)"
  if [ -n "$ZIPALIGN_DIR" ] && [ -x "$ZIPALIGN_DIR/zipalign" ]; then
    ZIPALIGN_BIN="$ZIPALIGN_DIR/zipalign"
  fi
fi

if [ -n "$ZIPALIGN_BIN" ]; then
  "$ZIPALIGN_BIN" -P 16 -f 4 "$TMP_AAR" "$OUT_AAR"
  rm -f "$TMP_AAR"
else
  mv "$TMP_AAR" "$OUT_AAR"
fi
echo "Built FreeSched AAR -> $OUT_AAR"

if [ -x "$SRC_DIR/scripts/verify-android-16k-aar.sh" ]; then
  if [ -n "$ZIPALIGN_BIN" ]; then
    ZIPALIGN="$ZIPALIGN_BIN" "$SRC_DIR/scripts/verify-android-16k-aar.sh" "$OUT_AAR"
  else
    "$SRC_DIR/scripts/verify-android-16k-aar.sh" "$OUT_AAR"
  fi
fi
