#!/usr/bin/env bash
# Enforce Recall's zero-permission posture across source manifest, merged manifests,
# and built APKs (fail on INTERNET, ACCESS_NETWORK_STATE, READ_MEDIA_IMAGES,
# MANAGE_EXTERNAL_STORAGE, AccessibilityService, or any unexpected permission).
#
# Copyright 2026 FreeSilicon Contributors
# SPDX-License-Identifier: Apache-2.0
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

for SRC_MANIFEST in app/src/main/AndroidManifest.xml freevision/src/main/AndroidManifest.xml; do
  if [ ! -f "$SRC_MANIFEST" ]; then
    echo "ERROR: missing source manifest: $SRC_MANIFEST" >&2
    exit 1
  fi
  if grep -q '<uses-permission' "$SRC_MANIFEST"; then
    echo "ERROR: $SRC_MANIFEST must contain ZERO <uses-permission> declarations" >&2
    grep -n '<uses-permission' "$SRC_MANIFEST" >&2
    exit 1
  fi
  echo "OK source manifest has 0 <uses-permission> tags: $SRC_MANIFEST"
done

python3 - <<'PY'
import re, sys
from pathlib import Path

app_merged = list(Path("app/build/intermediates/merged_manifests").glob("**/AndroidManifest.xml")) + \
             list(Path("app/build/intermediates/merged_manifest").glob("**/AndroidManifest.xml"))
fv_merged = list(Path("freevision/build/intermediates/merged_manifests").glob("**/AndroidManifest.xml")) + \
            list(Path("freevision/build/intermediates/merged_manifest").glob("**/AndroidManifest.xml"))

merged_manifests = app_merged + fv_merged
if not merged_manifests:
    print("ERROR: no merged AndroidManifest.xml found under app/build/intermediates or freevision/build/intermediates; run assembleDebug first", file=sys.stderr)
    sys.exit(1)

for mf in sorted(set(merged_manifests)):
    text = mf.read_text(encoding="utf-8")
    perms = re.findall(r'<uses-permission[^>]*android:name="([^"]+)"', text)
    # Only allow AndroidX's internal signature-level receiver permission if present;
    # forbid every platform permission (INTERNET, ACCESS_NETWORK_STATE, READ_MEDIA_IMAGES, etc.).
    bad = [p for p in perms if not p.endswith(".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")]
    if bad:
        print(f"ERROR: forbidden <uses-permission> in merged manifest {mf}: {bad}", file=sys.stderr)
        sys.exit(1)
    if re.search(r"android\.permission\.BIND_ACCESSIBILITY_SERVICE", text):
        print(f"ERROR: AccessibilityService reference found in {mf}", file=sys.stderr)
        sys.exit(1)
    print(f"OK merged manifest zero-permission check: {mf} (platform_perms=0, total_tags={len(perms)})")
PY

SDK_DIR="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
AAPT2_BIN="${AAPT2:-$(command -v aapt2 || true)}"
if [ -z "$AAPT2_BIN" ] && [ -d "$SDK_DIR/build-tools" ]; then
  BT_DIR="$(ls -d "$SDK_DIR"/build-tools/* 2>/dev/null | sort -V | tail -n 1 || true)"
  if [ -n "$BT_DIR" ] && [ -x "$BT_DIR/aapt2" ]; then
    AAPT2_BIN="$BT_DIR/aapt2"
  fi
fi

APK_PATH="${1:-$(find app/build/outputs/apk -name '*.apk' 2>/dev/null | head -n 1 || true)}"
if [ -n "$APK_PATH" ] && [ -f "$APK_PATH" ] && [ -n "$AAPT2_BIN" ]; then
  DUMP="$("$AAPT2_BIN" dump permissions "$APK_PATH")"
  echo "$DUMP"
  BAD_APK_PERMS="$(echo "$DUMP" | grep "uses-permission:" | grep -v "DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION" || true)"
  if [ -n "$BAD_APK_PERMS" ]; then
    echo "ERROR: APK declares forbidden permissions: $BAD_APK_PERMS" >&2
    exit 1
  fi
  echo "OK APK aapt2 dump permissions clean: $APK_PATH"
fi
