#!/usr/bin/env bash
# Public-roads clean-room boundary audit for freesilicon/recall.
# Fails closed on private paths, internal identifiers, ADB serials,
# or checked-in native binaries.
#
# Copyright 2026 FreeSilicon Contributors
# SPDX-License-Identifier: Apache-2.0
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

python3 - <<'PY'
import hashlib
import os
import re
import subprocess
import sys
from pathlib import Path

def list_files():
    if Path(".git").exists():
        out = subprocess.check_output(["git", "ls-files"], text=True).splitlines()
        if out:
            return out
    files = []
    for root, dirs, filenames in os.walk("."):
        dirs[:] = [d for d in dirs if d not in (".git", ".gradle", "build", ".third_party")]
        for fn in filenames:
            files.append((Path(root) / fn).as_posix().lstrip("./"))
    return sorted(files)

files = list_files()
bad_exts = (".so", ".aar", ".jar", ".apk", ".aab", ".ko", ".img", ".gguf", ".tflite", ".rcl1", ".onnx", ".bin", ".a", ".o", ".dylib")

forbidden_pats = [
    (r"/" + r"Users/", "private macOS home path"),
    (r"/" + r"home/", "private Linux home path"),
    (r"_machine" + r"-runs", "private machine run path"),
    (r"saari" + r"-co", "private org reference"),
    (r"saarius" + r"lystoned", "private fork reference"),
    (r"dinkus" + r"kit", "private commerce reference"),
    (r"\bre-" + r"(tpus|gpus|kernels)\b", "internal skill reference"),
    (r"ro\.boot\.hw\." + r"soc\.id", "device hardware serial property"),
    (r"Co-Authored" + r"-By:", "AI commit trailer"),
    (r"[A-Za-z0-9._%+-]+@(gm" + r"ail|goo" + r"gle|smoky" + r"product)\.[A-Za-z]{2,}", "private email address"),
]

# SHA-256 prefixes of restricted internal tokens so they are never stored in plaintext.
forbidden_token_hashes = {
    "6c60158cf3b504d6",
    "2dadabdfcfc35f0e",
    "a22f21d4b19c9e1e",
    "a92f6bdb75789bcc",
    "5f16c3e2f49a617d",
    "613bcee5ec761d59",
}

errors = []
for rel in files:
    p = Path(rel)
    if not p.exists():
        continue
    if p.name.endswith(bad_exts) or ".so." in p.name:
        errors.append(f"Forbidden binary artifact tracked in git: {rel}")
        continue
    data = p.read_bytes()
    if data[:4] in (b"\x7fELF", b"TFL3", b"GGUF", b"\xcf\xfa\xed\xfe", b"\xfe\xed\xfa\xcf"):
        errors.append(f"Forbidden binary magic in: {rel}")
        continue
    if p.suffix.lower() not in (".png", ".jpg", ".jpeg", ".webp", ".gif", ".jar"):
        text = data.decode("utf-8", errors="ignore")
        for pat, desc in forbidden_pats:
            if re.search(pat, text, re.IGNORECASE):
                errors.append(f"Forbidden {desc} ({pat!r}) in {rel}")
        for tok in set(re.findall(r"[A-Za-z0-9_]+", text.lower())):
            if hashlib.sha256(tok.encode("utf-8")).hexdigest()[:16] in forbidden_token_hashes:
                errors.append(f"Forbidden restricted internal token in {rel}")

if errors:
    for e in errors:
        print("ERROR:", e, file=sys.stderr)
    sys.exit(1)

print(f"Clean-room audit PASSED across {len(files)} files (0 errors).")
PY
