# Recall

> **Offline screenshot search powered by [FreeSched](https://github.com/freesilicon/freesched) — 100% air-gapped, zero `INTERNET` permission, zero gallery permissions, 16 KiB page-aligned.**

Recall (`org.freesilicon.recall`) indexes and searches your screenshots locally on Android using SQLite FTS5, quantized INT8 vector similarity, and FreeSched's `AHardwareBuffer` (`0x1000000`) + `sync_file` GPU↔NPU pipeline (`arm64-v8a`).

## Security & Privacy Guarantees

- **Zero `<uses-permission>` declarations:** No `INTERNET`, no `ACCESS_NETWORK_STATE`, no `READ_MEDIA_IMAGES`, no `MANAGE_EXTERNAL_STORAGE`, and no `AccessibilityService`.
- **Scoped user-driven import only:** Android Photo Picker (`PickMultipleVisualMedia`), Android Share Sheet (`ACTION_SEND` / `ACTION_SEND_MULTIPLE`), and SAF Folder Picker (`ACTION_OPEN_DOCUMENT_TREE`).
- **Owner-only local store (`0600`):** SQLite FTS5 + INT8 embedding index and cached thumbnails reside strictly in app-private `noBackupFilesDir` / `databases` with cloud backup disabled.
- **Cancel-safe & non-resurrecting deletes:** Monotonic `import_generation` fencing ensures deleting a screenshot while indexing is in flight never resurrects it on late completion.
- **16 KiB Page Alignment:** Built for `arm64-v8a` with `PT_LOAD >= 0x4000`, uncompressed `jniLibs`, and `zipalign -P 16`.

## Architecture

1. **Import & Dedupe (`ImportManager`, `Sha256Hasher`)** — Streams incoming URIs through SHA-256 deduplication and reserves a monotonic `import_generation` in SQLite.
2. **FreeSched Hardware Telemetry (`FreeSchedEngine`)** — Discovers NNAPI accelerators (`google-edgetpu`, `qti-htp`/`qti-dsp`, `mtk-neuron`/`mtk-mdla`) via `freesilicon/freesched` and reports honest active-backend telemetry (falling back to Vulkan GPU / CPU without faking NPU acceleration).
3. **Hybrid Store (`RecallDatabase`)** — Combines SQLite `fts5` (`bm25`) lexical search with quantized 512-d INT8 cosine similarity and normalized OCR bounding boxes.
4. **3-Screen Jetpack Compose UI** —
   - **Search Home:** Instant semantic + OCR search, matched snippet pills, masonry grid, and `+ Import` sheet.
   - **Indexing & Benchmark Card:** Live batch telemetry + 1-tap dark-mode PNG **Hardware Card** exporter (zero personal screenshots included).
   - **Result Detail & Crop Jump:** Pinch/pan zoom focused on matched OCR bounding boxes, `Copy`, `Share`, `Redact` (v1.1 hook), and atomic `Delete`.

## Build & Verify

```bash
# 1. Sync pinned freesilicon/freesched (c795eed1) & build its 16 KiB arm64-v8a AAR
./scripts/build-freesched-aar.sh

# 2. Run JVM + Robolectric unit tests & assemble debug APK
./gradlew testDebugUnitTest assembleDebug

# 3. Verify zero platform permissions, 16 KiB ELF alignment, and clean-room boundaries
./scripts/check-zero-permissions.sh
./scripts/check-16k-alignment.sh
./scripts/clean-room-audit.sh
```

## License

Apache License 2.0 — see [LICENSE](LICENSE).
