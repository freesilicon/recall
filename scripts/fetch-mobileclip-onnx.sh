#!/usr/bin/env bash
# Fetches pinned pretrained MobileCLIP-S0 FP16 Vision + INT8 Text ONNX encoders & CLIP BPE tokenizer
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
  "onnx/vision_model_fp16.onnx" \
  "mobileclip_s0_vision_fp16.onnx" \
  "22b1d36ecc6837e8205aee05003440a25e1c1ee0c7e2945dbb9dd597211c59dc"

fetch_pinned \
  "onnx/text_model_int8.onnx" \
  "mobileclip_s0_text_int8.onnx" \
  "fc8d87978623385c17a46331ffb9cb5ab7fe8b61c513c094602b85f08edd0a0b"

fetch_pinned \
  "tokenizer.json" \
  "mobileclip_s0_tokenizer.json" \
  "72ed5c96db5729294468543e4bc75fce14ca63f58e37300290189ba1c1e52b85"

fetch_url_pinned() {
  local full_url="$1"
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
  curl -fsSL --retry 3 --retry-delay 2 -o "$tmp" "$full_url"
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

fetch_url_pinned \
  "https://huggingface.co/SWHL/RapidOCR/resolve/main/PP-OCRv4/en_PP-OCRv3_det_infer.onnx" \
  "ppocr_en_det.onnx" \
  "f139598bc2af4e4b6fe98dec11574e30edfdd91fc94ac1425c18ace3bd5a866b"

fetch_url_pinned \
  "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/languages/english/rec.onnx" \
  "ppocr_en_rec.onnx" \
  "4e16deb22c4da6468bdca539b2cd3c8687825538b67109177c47d359ab994cd7"

fetch_url_pinned \
  "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/languages/english/dict.txt" \
  "ppocr_en_dict.txt" \
  "e025a66d31f327ba0c232e03f407ae8d105e1e709e7ccb3f408aa778c24e70d6"
