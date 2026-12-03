<!-- SPDX-License-Identifier: Apache-2.0 -->
# `:freevision` — Clean-Room Android NDK P-Frame Wake Filter & DPU Plane Planner

Isolated Android Gradle/NDK library module (`io.freesilicon.freevision`) providing:

1. **`pframe_gate`** (`src/main/cpp/include/freevision/pframe_gate.h`, `src/main/cpp/src/pframe_gate.c`)
   - Zero-copy `AHardwareBuffer` (`0x10100 = GPU_SAMPLED_IMAGE | VIDEO_ENCODE`) -> hardware HEVC/AV1 `CQ` (`bitrate-mode=0`, `max-bframes=0`, `"video-encoding-statistics-level"=1`) P-frame wake filter (`FV_WAKE_STATIC` ~28 B, `FV_WAKE_SUBTLE` ~44 B, `FV_WAKE_SCROLL` ~206 B, `FV_WAKE_MOTION` ~150 KB, `FV_WAKE_KEYFRAME`).
   - `VBR`/`CBR` rate-control drift guard (fails closed by default unless `allow_qp_normalized_vbr && encoding_statistics_level == 1`, applying `bytes * 2^((qp - ref_qp)/6.0)` QP normalization and drift detection).
   - NV12 `1080p` `slice-height=1088` validator (`fv_nv12_validate_input_size`).
   - **Silent Codec/CPU Fallback (`fv_pframe_eval_with_fallback`):** When hardware `MediaCodec` HEVC / `AHardwareBuffer` input surface is unavailable, fails init, or reports unsupported format/stats, silently falls back to a deterministic CPU grayscale/luma SAD tile-diff detector (`FV_WAKE_BACKEND_CPU_FALLBACK`) without crashing or aborting the pipeline.

2. **`dpu_planes`** (`src/main/cpp/include/freevision/dpu_planes.h`, `src/main/cpp/src/dpu_planes.c`, `src/main/cpp/include/freevision/ndk_mock.h`)
   - `14`-plane `ASurfaceTransaction` hardware overlay planner (`8` `1.0x` `kRgb`, `4` `0.125x-4.0x` `kRgbYuv` with writeback reserve, `2` `kRcd` rounded-corner decoration planes), SRAM DMA (`512`, align `64`) and scaler (`144`, align `36`) checks.
   - `RGB_888` reject guard (`FV_ERR_UNSUPPORTED_FORMAT`), `R8_UNORM` GPU fallback, `64`-px / `64`-byte (`1080` -> `1088`) stride validator, `plan->total_layers > FV_DPU_MAX_LAYERS` bounds guard, and `#ifdef __ANDROID__` 4-arg `ASurfaceTransaction_setBuffer(tx, sc, buffer, -1)` + API >= 31 geometry setters.
   - **Silent GPU-Composition Fallback (`fv_dpu_submit_plan_with_fallback`):** Silently falls back to full GPU composition when hardware overlay slots/SRAM are exhausted or `ASurfaceTransaction` ops fail/are unavailable.

3. **Zero User-Data Coupling (`FreeVisionWakeFilter.kt` + `freevision_jni.c`)**
   - Completely decoupled from any application database, screen-history store, screenshot archive, activity trace, or model inference data.
   - Minimal library `AndroidManifest.xml` with zero permissions and zero dependencies on `:app`.

## Integration in `freesilicon/recall`

Registered as an isolated Android NDK library module (`:freevision`) in `settings.gradle.kts`:

```kotlin
include(":app", ":models_pack", ":freevision")
```

To wire it into `:app` when ready, add it as an implementation dependency in `app/build.gradle.kts`:

```kotlin
dependencies {
    implementation(project(":freevision"))
}
```

## Graduation Path to Standalone `freesilicon/freevision`

Because `:freevision` maintains zero coupling to any host app database, storage layer, permissions, or symbols, it can graduate directly to a standalone `freesilicon/freevision` repository (or Maven/AAR artifact) by:

1. Moving the `:freevision` module root (including `src/main/cpp/`, `tests/`, `Makefile`, `LICENSE`, and `.github/workflows/`) into `freesilicon/freevision`.
2. Publishing `io.freesilicon:freevision` as a standalone Android AAR / CMake package and replacing `implementation(project(":freevision"))` with `implementation("io.freesilicon:freevision:<version>")`.

## Host Build & Test

```sh
make clean
make test
make clean
```

Host CMake build & test (without Android NDK):

```sh
cmake -S src/main/cpp -B build-cmake -DCMAKE_BUILD_TYPE=Release
cmake --build build-cmake
ctest --test-dir build-cmake --output-on-failure
```

## License

Apache License, Version 2.0 — see [LICENSE](LICENSE).
