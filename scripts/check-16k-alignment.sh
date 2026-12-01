#!/usr/bin/env bash
# Verify 16 KiB ELF PT_LOAD alignment, uncompressed .so packaging, and zipalign -P 16
# on the built Recall APK (or AAR).
#
# Copyright 2026 FreeSilicon Contributors
# SPDX-License-Identifier: Apache-2.0
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

SDK_DIR="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
NDK_DIR="${ANDROID_NDK_HOME:-}"
if [ -z "$NDK_DIR" ] && [ -d "$SDK_DIR/ndk" ]; then
  NDK_DIR="$(ls -d "$SDK_DIR"/ndk/* 2>/dev/null | sort -V | tail -n 1 || true)"
fi

READELF="${READELF:-}"
if [ -z "$READELF" ]; then
  if command -v readelf >/dev/null 2>&1; then
    READELF="readelf"
  elif command -v llvm-readelf >/dev/null 2>&1; then
    READELF="llvm-readelf"
  elif [ -n "$NDK_DIR" ]; then
    READELF="$(ls "$NDK_DIR"/toolchains/llvm/prebuilt/*/bin/llvm-readelf 2>/dev/null | head -n 1 || true)"
  fi
fi
if [ -z "$READELF" ]; then
  echo "ERROR: readelf / llvm-readelf not found" >&2
  exit 1
fi

ZIPALIGN="${ZIPALIGN:-$(command -v zipalign || true)}"
if [ -z "$ZIPALIGN" ] && [ -d "$SDK_DIR/build-tools" ]; then
  BT_DIR="$(ls -d "$SDK_DIR"/build-tools/* 2>/dev/null | sort -V | tail -n 1 || true)"
  if [ -n "$BT_DIR" ] && [ -x "$BT_DIR/zipalign" ]; then
    ZIPALIGN="$BT_DIR/zipalign"
  fi
fi

APK="${1:-$(find app/build/outputs/apk -name '*.apk' 2>/dev/null | head -n 1 || true)}"
if [ -z "$APK" ] || [ ! -f "$APK" ]; then
  echo "ERROR: APK not found (pass path or run ./gradlew assembleDebug)" >&2
  exit 1
fi

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

python3 - "$APK" "$TMP" <<'PY'
import os, sys, zipfile
apk_path, out_dir = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(apk_path, "r") as zf:
    so_entries = [i for i in zf.infolist() if i.filename.endswith(".so")]
    if not so_entries:
        print(f"ERROR: no .so native libraries found in {apk_path}", file=sys.stderr)
        sys.exit(1)
    for info in so_entries:
        if info.compress_type != zipfile.ZIP_STORED:
            print(f"ERROR: native lib not stored uncompressed (ZIP_STORED): {info.filename}", file=sys.stderr)
            sys.exit(1)
        dest = os.path.join(out_dir, os.path.basename(info.filename))
        with open(dest, "wb") as f:
            f.write(zf.read(info.filename))
        print(f"OK uncompressed native lib: {info.filename} ({info.file_size} bytes)")
PY

for so in "$TMP"/*.so; do
  ALIGNS="$("$READELF" -lW "$so" | awk '$1=="LOAD" {print $NF}')"
  if [ -z "$ALIGNS" ]; then
    echo "ERROR: no PT_LOAD segments in $so" >&2
    exit 1
  fi
  for a in $ALIGNS; do
    if [ "$((a))" -lt 16384 ]; then
      echo "ERROR: $so PT_LOAD alignment $a < 16384" >&2
      exit 1
    fi
  done
  echo "OK PT_LOAD >= 16384: $(basename "$so") [$(echo "$ALIGNS" | tr '\n' ' ')]"
done

if [ -n "$ZIPALIGN" ]; then
  "$ZIPALIGN" -c -P 16 -v 4 "$APK" >/dev/null
  echo "OK zipalign -P 16: $APK"
else
  echo "ERROR: zipalign not found for -P 16 check" >&2
  exit 1
fi

echo "16 KiB APK audit PASSED."
