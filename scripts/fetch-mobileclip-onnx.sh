#!/usr/bin/env bash
# Fetches pinned pretrained MobileCLIP-S0 INT8 ONNX vision+text encoders & CLIP BPE tokenizer
# into Play Asset Delivery :models_pack with SHA-256 verification (zero binaries tracked in git).
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT_DIR="$REPO_ROOT/models_pack/src/main/assets/recall_models"
mkdir -p "$OUT_DIR"

BASE_URL="https://huggingface.co/Xenova/mobileclip_s0/resolve/main"

sha256_file() {
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$1" | awk '{print $1}'
  else
    shasum -a 256 "$1" | awk '{print $1}'
  fi
}

fetch_pinned() {
  local remote_path="$1"
  local local_name="$2"
  local expected_sha="$3"
  local dest="$OUT_DIR/$local_name"

  if [ -f "$dest" ]; then
    local cur_sha
    cur_sha="$(sha256_file "$dest")"
    if [ "$cur_sha" = "$expected_sha" ]; then
      echo "OK cached $local_name ($cur_sha)"
      return 0
    fi
    echo "WARN checksum mismatch for $local_name; re-downloading..."
  fi

  local tmp="$dest.tmp"
  curl -fsSL --retry 3 --retry-delay 2 -o "$tmp" "$BASE_URL/$remote_path"
  local got_sha
  got_sha="$(sha256_file "$tmp")"
  if [ "$got_sha" != "$expected_sha" ]; then
    rm -f "$tmp"
    echo "FAIL SHA-256 mismatch for $local_name: expected $expected_sha, got $got_sha" >&2
    exit 1
  fi
  mv "$tmp" "$dest"
  echo "OK fetched $local_name ($got_sha)"
}

fetch_pinned \
  "onnx/vision_model_int8.onnx" \
  "mobileclip_s0_vision_int8.onnx" \
  "7a1b45f57fb9f3cde9d325759883e9451d7281336caeb9c576ae918e72080f0b"

fetch_pinned \
  "onnx/text_model_int8.onnx" \
  "mobileclip_s0_text_int8.onnx" \
  "fc8d87978623385c17a46331ffb9cb5ab7fe8b61c513c094602b85f08edd0a0b"

fetch_pinned \
  "tokenizer.json" \
  "mobileclip_s0_tokenizer.json" \
  "72ed5c96db5729294468543e4bc75fce14ca63f58e37300290189ba1c1e52b85"
