/* SPDX-License-Identifier: Apache-2.0 */
#include "freevision/dpu_planes.h"
#include "freevision/ndk_mock.h"
#include "freevision/pframe_gate.h"

#include <inttypes.h>
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static int g_tests_run = 0;
static int g_tests_failed = 0;

#define ASSERT_TRUE(cond)                                                     \
    do {                                                                      \
        if (!(cond)) {                                                        \
            fprintf(stderr, "FAIL %s:%d: assertion failed: %s\n", __FILE__,   \
                    __LINE__, #cond);                                         \
            return 1;                                                         \
        }                                                                     \
    } while (0)

#define ASSERT_EQ_INT(expected, actual)                                       \
    do {                                                                      \
        long long exp_v = (long long)(expected);                              \
        long long act_v = (long long)(actual);                                \
        if (exp_v != act_v) {                                                 \
            fprintf(stderr, "FAIL %s:%d: expected %lld, got %lld (%s)\n",     \
                    __FILE__, __LINE__, exp_v, act_v, #actual);               \
            return 1;                                                         \
        }                                                                     \
    } while (0)

#define ASSERT_EQ_U32(expected, actual)                                       \
    do {                                                                      \
        uint32_t exp_v = (uint32_t)(expected);                                \
        uint32_t act_v = (uint32_t)(actual);                                  \
        if (exp_v != act_v) {                                                 \
            fprintf(stderr,                                                   \
                    "FAIL %s:%d: expected %" PRIu32 ", got %" PRIu32 "\n",    \
                    __FILE__, __LINE__, exp_v, act_v);                        \
            return 1;                                                         \
        }                                                                     \
    } while (0)

#define ASSERT_EQ_SIZE(expected, actual)                                      \
    do {                                                                      \
        size_t exp_v = (size_t)(expected);                                    \
        size_t act_v = (size_t)(actual);                                      \
        if (exp_v != act_v) {                                                 \
            fprintf(stderr, "FAIL %s:%d: expected %zu, got %zu\n", __FILE__,  \
                    __LINE__, exp_v, act_v);                                  \
            return 1;                                                         \
        }                                                                     \
    } while (0)

#define ASSERT_NEAR(expected, actual, tol)                                    \
    do {                                                                      \
        double exp_v = (double)(expected);                                    \
        double act_v = (double)(actual);                                      \
        if (fabs(exp_v - act_v) > (tol)) {                                    \
            fprintf(stderr, "FAIL %s:%d: expected %.4f, got %.4f\n",          \
                    __FILE__, __LINE__, exp_v, act_v);                        \
            return 1;                                                         \
        }                                                                     \
    } while (0)

#define RUN_TEST(fn)                                                          \
    do {                                                                      \
        int rc;                                                               \
        g_tests_run++;                                                        \
        rc = fn();                                                            \
        if (rc != 0) {                                                        \
            g_tests_failed++;                                                 \
            fprintf(stderr, "[FAIL] %s\n", #fn);                              \
        } else {                                                              \
            printf("[PASS] %s\n", #fn);                                       \
        }                                                                     \
    } while (0)

static int test_pframe_cq_state_transitions(void) {
    fv_pframe_gate_config_t cfg = fv_pframe_gate_default_config(640U, 384U);
    fv_pframe_gate_t gate;
    fv_pframe_result_t res;
    AHardwareBuffer_Desc ahb;

    memset(&ahb, 0, sizeof(ahb));
    ahb.width = 640U;
    ahb.height = 384U;
    ahb.layers = 1U;
    ahb.format = AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM;
    ahb.usage = FV_AHB_USAGE_ENCODE_ZERO_COPY;
    ahb.stride = 640U;

    ASSERT_EQ_INT(0x10100ULL, FV_AHB_USAGE_ENCODE_ZERO_COPY);
    ASSERT_EQ_INT(FV_OK, fv_pframe_gate_init(&gate, &cfg));

    /* Frame 0: Keyframe (I-frame) */
    {
        fv_pframe_frame_info_t f = {4338U, FV_PICTURE_TYPE_I, 11.0, true, &ahb};
        ASSERT_EQ_INT(FV_OK, fv_pframe_gate_classify(&gate, &f, &res));
        ASSERT_EQ_INT(FV_WAKE_KEYFRAME, res.wake_class);
        ASSERT_EQ_INT(FV_RC_EVENT_KEYFRAME_RESET, res.rc_event);
        ASSERT_EQ_INT(FV_WAKE_BACKEND_HW_HEVC_CQ, res.backend);
        ASSERT_TRUE(!res.fallback_active);
        ASSERT_TRUE(!res.should_wake);
    }

    /* Frame 1: Static P-frame floor (28 B) */
    {
        fv_pframe_frame_info_t f = {28U, FV_PICTURE_TYPE_P, 11.0, true, &ahb};
        ASSERT_EQ_INT(FV_OK, fv_pframe_gate_classify(&gate, &f, &res));
        ASSERT_EQ_INT(FV_WAKE_STATIC, res.wake_class);
        ASSERT_TRUE(!res.should_wake);
        ASSERT_NEAR(28.0, res.effective_bytes, 1e-6);
    }

    /* Frame 2: Subtle 64x64 patch (44-45 B) */
    {
        fv_pframe_frame_info_t f = {44U, FV_PICTURE_TYPE_P, 11.0, true, &ahb};
        ASSERT_EQ_INT(FV_OK, fv_pframe_gate_classify(&gate, &f, &res));
        ASSERT_EQ_INT(FV_WAKE_SUBTLE, res.wake_class);
        ASSERT_TRUE(!res.should_wake);
    }

    /* Frame 3: UI scroll (81-342 B, mean ~206 B) */
    {
        fv_pframe_frame_info_t f = {206U, FV_PICTURE_TYPE_P, 11.0, true, &ahb};
        ASSERT_EQ_INT(FV_OK, fv_pframe_gate_classify(&gate, &f, &res));
        ASSERT_EQ_INT(FV_WAKE_SCROLL, res.wake_class);
        ASSERT_TRUE(!res.should_wake);
    }

    /* Frame 4: Full scene cut (~150 KB) -> triggers wake */
    {
        fv_pframe_frame_info_t f = {150690U, FV_PICTURE_TYPE_P, 11.0, true, &ahb};
        ASSERT_EQ_INT(FV_OK, fv_pframe_gate_classify(&gate, &f, &res));
        ASSERT_EQ_INT(FV_WAKE_MOTION, res.wake_class);
        ASSERT_TRUE(res.should_wake);
    }

    /* Frame 5: Large IDR/I-frame reset MUST NOT trigger false motion wake */
    {
        fv_pframe_frame_info_t f = {150000U, FV_PICTURE_TYPE_I, 11.0, true, &ahb};
        ASSERT_EQ_INT(FV_OK, fv_pframe_gate_classify(&gate, &f, &res));
        ASSERT_EQ_INT(FV_WAKE_KEYFRAME, res.wake_class);
        ASSERT_TRUE(!res.should_wake);
    }

    ASSERT_EQ_INT(6, (long long)gate.total_frames);
    ASSERT_EQ_INT(2, (long long)gate.keyframe_count);
    ASSERT_EQ_INT(1, (long long)gate.static_count);
    ASSERT_EQ_INT(1, (long long)gate.subtle_count);
    ASSERT_EQ_INT(1, (long long)gate.scroll_count);
    ASSERT_EQ_INT(1, (long long)gate.motion_count);
    return 0;
}

static int test_pframe_vbr_cbr_drift_guard(void) {
    fv_pframe_gate_config_t cfg = fv_pframe_gate_default_config(1920U, 1080U);
    fv_pframe_gate_t gate;
    fv_pframe_result_t res;

    /* VBR rejected by default */
    cfg.bitrate_mode = FV_BITRATE_MODE_VBR;
    ASSERT_EQ_INT(FV_ERR_RC_DRIFT_UNSAFE, fv_pframe_gate_init(&gate, &cfg));

    /* CBR rejected by default */
    cfg.bitrate_mode = FV_BITRATE_MODE_CBR;
    ASSERT_EQ_INT(FV_ERR_RC_DRIFT_UNSAFE, fv_pframe_gate_init(&gate, &cfg));

    /* VBR opt-in WITHOUT statistics-level=1 MUST still be rejected */
    cfg.bitrate_mode = FV_BITRATE_MODE_VBR;
    cfg.allow_qp_normalized_vbr = true;
    cfg.encoding_statistics_level = 0;
    ASSERT_EQ_INT(FV_ERR_RC_DRIFT_UNSAFE, fv_pframe_gate_init(&gate, &cfg));

    /* VBR opt-in WITH statistics-level=1 succeeds */
    cfg.encoding_statistics_level = 1;
    cfg.ref_qp = 35.0;
    cfg.qp_drift_tolerance = 4.0;
    cfg.auto_rebaseline_on_drift = false;
    ASSERT_EQ_INT(FV_OK, fv_pframe_gate_init(&gate, &cfg));

    /* Missing per-frame QP stat in VBR mode must error */
    {
        fv_pframe_frame_info_t no_stat = {200U, FV_PICTURE_TYPE_P, 0.0, false, NULL};
        ASSERT_EQ_INT(FV_ERR_STATS_REQUIRED,
                      fv_pframe_gate_classify(&gate, &no_stat, &res));
    }

    /* QP dropped from 35 -> 23 (-12 QP): 100 B * 2^(-12/6) = 25.0 B (STATIC) + drift warn */
    {
        fv_pframe_frame_info_t f = {100U, FV_PICTURE_TYPE_P, 23.0, true, NULL};
        ASSERT_EQ_INT(FV_OK, fv_pframe_gate_classify(&gate, &f, &res));
        ASSERT_NEAR(25.0, res.effective_bytes, 1e-6);
        ASSERT_EQ_INT(FV_WAKE_STATIC, res.wake_class);
        ASSERT_EQ_INT(FV_WAKE_BACKEND_HW_QP_NORMALIZED_VBR, res.backend);
        ASSERT_TRUE(res.qp_drift_detected);
        ASSERT_TRUE(!res.rebaselined);
        ASSERT_EQ_INT(FV_RC_EVENT_QP_DRIFT_WARN, res.rc_event);
        ASSERT_NEAR(-12.0, res.qp_delta, 1e-6);
    }

    /* Enable auto-rebaseline on CBR opt-in */
    cfg.bitrate_mode = FV_BITRATE_MODE_CBR;
    cfg.auto_rebaseline_on_drift = true;
    ASSERT_EQ_INT(FV_OK, fv_pframe_gate_init(&gate, &cfg));
    {
        fv_pframe_frame_info_t f = {120U, FV_PICTURE_TYPE_P, 23.0, true, NULL};
        ASSERT_EQ_INT(FV_OK, fv_pframe_gate_classify(&gate, &f, &res));
        ASSERT_NEAR(30.0, res.effective_bytes, 1e-6);
        ASSERT_TRUE(res.qp_drift_detected);
        ASSERT_TRUE(res.rebaselined);
        ASSERT_EQ_INT(FV_RC_EVENT_REBASELINED, res.rc_event);
        ASSERT_NEAR(23.0, gate.active_ref_qp, 1e-6);
    }

    /* Next frame at qp=23 has zero drift against new baseline */
    {
        fv_pframe_frame_info_t f = {32U, FV_PICTURE_TYPE_P, 23.0, true, NULL};
        ASSERT_EQ_INT(FV_OK, fv_pframe_gate_classify(&gate, &f, &res));
        ASSERT_TRUE(!res.qp_drift_detected);
        ASSERT_EQ_INT(FV_WAKE_STATIC, res.wake_class);
    }

    ASSERT_EQ_INT(FV_OK, fv_pframe_gate_rebaseline(&gate, 28.0));
    ASSERT_NEAR(28.0, gate.active_ref_qp, 1e-6);
    return 0;
}

static int test_pframe_ahb_and_nv12_1088_guard(void) {
    fv_pframe_gate_config_t cfg = fv_pframe_gate_default_config(1920U, 1080U);
    fv_pframe_gate_t gate;
    fv_pframe_result_t res;
    AHardwareBuffer_Desc bad_ahb;
    fv_nv12_size_check_t info;

    ASSERT_EQ_INT(FV_OK, fv_pframe_gate_init(&gate, &cfg));

    /* AHB missing VIDEO_ENCODE (0x10000) must fail */
    memset(&bad_ahb, 0, sizeof(bad_ahb));
    bad_ahb.width = 1920U;
    bad_ahb.height = 1080U;
    bad_ahb.usage = AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE;
    ASSERT_EQ_INT(FV_ERR_INVALID_USAGE, fv_pframe_validate_ahb_desc(&bad_ahb));
    {
        fv_pframe_frame_info_t f = {28U, FV_PICTURE_TYPE_P, 11.0, true, &bad_ahb};
        ASSERT_EQ_INT(FV_ERR_INVALID_USAGE,
                      fv_pframe_gate_classify(&gate, &f, &res));
    }

    /* 1080p NV12 slice-height=1088 mismatch: queuing 3,133,440 into 3,125,760 fails */
    ASSERT_EQ_INT(FV_ERR_NV12_SIZE_MISMATCH,
                  fv_nv12_validate_input_size(1920U, 1080U, 1920U, 1088U,
                                              3125760U, 3133440U, false, &info));
    ASSERT_EQ_SIZE(3110400U, info.tight_size_bytes);
    ASSERT_EQ_SIZE(3133440U, info.slice_padded_bytes);
    ASSERT_EQ_SIZE(3110400U, info.recommended_queue_bytes);
    ASSERT_TRUE(info.slice_mismatch_detected);

    /* Queuing tight 3,110,400 into 3,125,760 succeeds */
    ASSERT_EQ_INT(FV_OK,
                  fv_nv12_validate_input_size(1920U, 1080U, 1920U, 1088U,
                                              3125760U, 3110400U, false, &info));

    /* Zero-copy AHardwareBuffer bypasses NV12 ByteBuffer mismatch completely */
    ASSERT_EQ_INT(FV_OK,
                  fv_nv12_validate_input_size(1920U, 1080U, 1920U, 1088U,
                                              0U, 0U, true, &info));

    /* Invalid bounds & overflow */
    ASSERT_EQ_INT(FV_ERR_BUFFER_TOO_SMALL,
                  fv_nv12_validate_input_size(1920U, 1080U, 1920U, 1088U,
                                              3125760U, 1024U, false, &info));
    ASSERT_EQ_INT(FV_ERR_INVALID_ARG,
                  fv_nv12_validate_input_size(1921U, 1080U, 1921U, 1080U,
                                              4000000U, 4000000U, false, NULL));
    ASSERT_EQ_INT(FV_ERR_OUT_OF_RANGE,
                  fv_nv12_validate_input_size(UINT32_MAX - 1U, UINT32_MAX - 1U,
                                              0U, 0U, 0U, 0U, false, NULL));

    cfg.max_bframes = 1;
    ASSERT_EQ_INT(FV_ERR_INVALID_ARG, fv_pframe_gate_init(&gate, &cfg));
    cfg.max_bframes = 0;
    cfg.codec_name = "c2.unknown.encoder";
    ASSERT_EQ_INT(FV_ERR_UNSUPPORTED_CODEC, fv_pframe_gate_init(&gate, &cfg));
    return 0;
}

static void fill_rect(uint8_t *buf,
                      uint32_t stride,
                      uint32_t x0,
                      uint32_t y0,
                      uint32_t w,
                      uint32_t h,
                      uint8_t val) {
    for (uint32_t y = y0; y < y0 + h; y++) {
        memset(buf + (size_t)y * stride + x0, val, w);
    }
}

static int test_pframe_silent_codec_cpu_fallback(void) {
    const uint32_t w = 640U;
    const uint32_t h = 384U;
    const size_t sz = (size_t)w * (size_t)h;
    uint8_t *prev = (uint8_t *)malloc(sz);
    uint8_t *curr = (uint8_t *)malloc(sz);
    fv_pframe_gate_config_t cfg = fv_pframe_gate_default_config(w, h);
    fv_pframe_gate_t gate;
    fv_pframe_result_t res;
    fv_cpu_luma_frame_t f_prev;
    fv_cpu_luma_frame_t f_curr;
    fv_pframe_fallback_input_t in;

    ASSERT_TRUE(prev != NULL && curr != NULL);
    memset(prev, 32, sz);
    memset(curr, 32, sz);

    f_prev.luma = prev;
    f_prev.width = w;
    f_prev.height = h;
    f_prev.stride_bytes = w;

    f_curr.luma = curr;
    f_curr.width = w;
    f_curr.height = h;
    f_curr.stride_bytes = w;

    ASSERT_EQ_INT(FV_OK, fv_pframe_gate_init(&gate, &cfg));

    /* 1. Hardware codec unavailable -> keyframe on first frame (prev == NULL) */
    memset(&in, 0, sizeof(in));
    in.hw_codec_available = false;
    in.hw_codec_status = FV_ERR_UNSUPPORTED_CODEC;
    in.prev_luma = NULL;
    in.curr_luma = &f_curr;
    ASSERT_EQ_INT(FV_OK, fv_pframe_eval_with_fallback(&gate, &in, &res));
    ASSERT_EQ_INT(FV_WAKE_BACKEND_CPU_FALLBACK, res.backend);
    ASSERT_TRUE(res.fallback_active);
    ASSERT_EQ_INT(FV_WAKE_KEYFRAME, res.wake_class);
    ASSERT_TRUE(!res.should_wake);
    ASSERT_TRUE(gate.hw_codec_unavailable);

    /* 2. Identical frames -> CPU static (0 changed tiles, no wake) */
    in.prev_luma = &f_prev;
    ASSERT_EQ_INT(FV_OK, fv_pframe_eval_with_fallback(&gate, &in, &res));
    ASSERT_EQ_INT(FV_WAKE_BACKEND_CPU_FALLBACK, res.backend);
    ASSERT_TRUE(res.fallback_active);
    ASSERT_EQ_INT(FV_WAKE_STATIC, res.wake_class);
    ASSERT_EQ_U32(0U, res.cpu_changed_tiles);
    ASSERT_TRUE(!res.should_wake);

    /* 3. Subtle 64x64 UI patch (16 / 960 tiles = 1.67%) -> SUBTLE, no wake */
    fill_rect(curr, w, 64U, 64U, 64U, 64U, 160U);
    ASSERT_EQ_INT(FV_OK, fv_pframe_eval_with_fallback(&gate, &in, &res));
    ASSERT_EQ_INT(FV_WAKE_BACKEND_CPU_FALLBACK, res.backend);
    ASSERT_EQ_INT(FV_WAKE_SUBTLE, res.wake_class);
    ASSERT_EQ_U32(16U, res.cpu_changed_tiles);
    ASSERT_TRUE(!res.should_wake);

    /* 4. Partial scroll (~15% of tiles) -> SCROLL, no wake when wake_on_scroll=false */
    memset(curr, 32, sz);
    fill_rect(curr, w, 0U, 0U, 640U, 48U, 180U);
    ASSERT_EQ_INT(FV_OK, fv_pframe_eval_with_fallback(&gate, &in, &res));
    ASSERT_EQ_INT(FV_WAKE_SCROLL, res.wake_class);
    ASSERT_TRUE(!res.should_wake);

    /* 5. Full scene cut -> MOTION, triggers wake! */
    memset(curr, 200, sz);
    ASSERT_EQ_INT(FV_OK, fv_pframe_eval_with_fallback(&gate, &in, &res));
    ASSERT_EQ_INT(FV_WAKE_MOTION, res.wake_class);
    ASSERT_TRUE(res.should_wake);
    ASSERT_TRUE(res.fallback_active);

    /* 6. HW codec claims available, but reports invalid AHB usage -> silent fallback */
    {
        AHardwareBuffer_Desc bad_ahb;
        fv_pframe_frame_info_t bad_hw;
        memset(&bad_ahb, 0, sizeof(bad_ahb));
        bad_ahb.width = w;
        bad_ahb.height = h;
        bad_ahb.usage = AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE;
        bad_hw.frame_bytes = 28U;
        bad_hw.picture_type = FV_PICTURE_TYPE_P;
        bad_hw.video_qp_average = 11.0;
        bad_hw.has_qp_stat = true;
        bad_hw.ahb_desc = &bad_ahb;

        memset(curr, 32, sz);
        in.hw_codec_available = true;
        in.hw_codec_status = FV_OK;
        in.hw_frame = &bad_hw;
        ASSERT_EQ_INT(FV_OK, fv_pframe_eval_with_fallback(&gate, &in, &res));
        ASSERT_EQ_INT(FV_WAKE_BACKEND_CPU_FALLBACK, res.backend);
        ASSERT_TRUE(res.fallback_active);
        ASSERT_EQ_INT(FV_WAKE_STATIC, res.wake_class);
    }

    /* 7. HW codec available & valid -> uses HW backend with fallback_active=false */
    {
        AHardwareBuffer_Desc good_ahb;
        fv_pframe_frame_info_t good_hw;
        memset(&good_ahb, 0, sizeof(good_ahb));
        good_ahb.width = w;
        good_ahb.height = h;
        good_ahb.usage = FV_AHB_USAGE_ENCODE_ZERO_COPY;
        good_hw.frame_bytes = 150000U;
        good_hw.picture_type = FV_PICTURE_TYPE_P;
        good_hw.video_qp_average = 11.0;
        good_hw.has_qp_stat = true;
        good_hw.ahb_desc = &good_ahb;

        in.hw_codec_available = true;
        in.hw_codec_status = FV_OK;
        in.hw_frame = &good_hw;
        ASSERT_EQ_INT(FV_OK, fv_pframe_eval_with_fallback(&gate, &in, &res));
        ASSERT_EQ_INT(FV_WAKE_BACKEND_HW_HEVC_CQ, res.backend);
        ASSERT_TRUE(!res.fallback_active);
        ASSERT_EQ_INT(FV_WAKE_MOTION, res.wake_class);
        ASSERT_TRUE(res.should_wake);
    }

    /* 8. NULL luma buffers during fallback must never crash */
    in.hw_codec_available = false;
    in.hw_codec_status = FV_ERR_STATS_REQUIRED;
    in.hw_frame = NULL;
    in.prev_luma = NULL;
    in.curr_luma = NULL;
    ASSERT_EQ_INT(FV_OK, fv_pframe_eval_with_fallback(&gate, &in, &res));
    ASSERT_EQ_INT(FV_WAKE_BACKEND_CPU_FALLBACK, res.backend);
    ASSERT_TRUE(res.fallback_active);
    ASSERT_EQ_INT(FV_WAKE_STATIC, res.wake_class);

    free(prev);
    free(curr);
    return 0;
}

static fv_dpu_layer_t make_layer(uint32_t id,
                                 fv_pixel_format_t fmt,
                                 uint32_t w,
                                 uint32_t h,
                                 float scale,
                                 uint32_t transform,
                                 bool is_rcd) {
    fv_dpu_layer_t l;
    memset(&l, 0, sizeof(l));
    l.layer_id = id;
    l.format = fmt;
    l.width = w;
    l.height = h;
    l.stride_px = fv_dpu_aligned_stride_px(w);
    l.scale_x = scale;
    l.scale_y = scale;
    l.transform = transform;
    l.is_decoration = is_rcd;
    l.visible = true;
    l.src_rect.right = (int32_t)w;
    l.src_rect.bottom = (int32_t)h;
    l.dst_rect.right = (int32_t)w;
    l.dst_rect.bottom = (int32_t)h;
    return l;
}

static int test_dpu_14_plane_packing(void) {
    fv_dpu_config_t cfg = fv_dpu_default_config();
    fv_dpu_layer_t layers[14];
    fv_dpu_plan_t plan;

    ASSERT_EQ_U32(1U, cfg.writeback_reserved_planes);

    /* 8 unscaled RGB + 3 kRgbYuv + 2 kRcd = 13 active planes (default 1 WB reserved) */
    for (uint32_t i = 0U; i < 8U; i++) {
        fv_pixel_format_t fmts[5] = {FV_FMT_RGBA_8888, FV_FMT_RGBX_8888,
                                     FV_FMT_RGB_565, FV_FMT_RGBA_FP16,
                                     FV_FMT_RGBA_1010102};
        layers[i] = make_layer(i, fmts[i % 5U], 1080U, 2404U, 1.0f,
                               FV_TRANSFORM_NONE, false);
    }
    layers[8] = make_layer(8U, FV_FMT_Y8CB8CR8_420, 1920U, 1080U, 0.5f,
                           FV_TRANSFORM_NONE, false);
    layers[9] = make_layer(9U, FV_FMT_YCBCR_P010, 1920U, 1080U, 2.0f,
                           FV_TRANSFORM_ROT_90, false);
    layers[10] = make_layer(10U, FV_FMT_RGBA_8888, 1080U, 1080U, 4.0f,
                            FV_TRANSFORM_NONE, false);
    layers[11] = make_layer(11U, FV_FMT_RGBA_8888, 1080U, 64U, 1.0f,
                            FV_TRANSFORM_NONE, true);
    layers[12] = make_layer(12U, FV_FMT_RGBA_8888, 1080U, 64U, 1.0f,
                            FV_TRANSFORM_NONE, true);

    ASSERT_EQ_INT(FV_OK, fv_dpu_plan_layers(&cfg, layers, 13U, &plan));
    ASSERT_TRUE(plan.zero_gpu_composition);
    ASSERT_TRUE(!plan.gpu_fallback_active);
    ASSERT_EQ_U32(8U, plan.used_krgb);
    ASSERT_EQ_U32(3U, plan.used_krgb_yuv);
    ASSERT_EQ_U32(2U, plan.used_krcd);
    ASSERT_EQ_U32(3U, plan.active_krgb_yuv_budget);
    ASSERT_EQ_U32(0U, plan.gpu_fallback_count);

    /* With writeback_reserved_planes = 0, full 14 planes (8 + 4 + 2) fit zero-GPU */
    cfg.writeback_reserved_planes = 0U;
    layers[13] = make_layer(13U, FV_FMT_Y8CB8CR8_420, 640U, 384U, 0.125f,
                            FV_TRANSFORM_FLIP_H, false);
    ASSERT_EQ_INT(FV_OK, fv_dpu_plan_layers(&cfg, layers, 14U, &plan));
    ASSERT_TRUE(plan.zero_gpu_composition);
    ASSERT_EQ_U32(8U, plan.used_krgb);
    ASSERT_EQ_U32(4U, plan.used_krgb_yuv);
    ASSERT_EQ_U32(2U, plan.used_krcd);
    ASSERT_EQ_U32(12U, plan.hw_overlay_count);
    ASSERT_EQ_U32(2U, plan.hw_rcd_count);
    return 0;
}

static int test_dpu_formats_stride_scale_and_overflow(void) {
    fv_dpu_config_t cfg = fv_dpu_default_config();
    fv_dpu_layer_t layers[16];
    fv_dpu_plan_t plan;
    fv_comp_type_t comp;

    /* 1080 -> 1088 (64-px alignment) */
    ASSERT_EQ_U32(1088U, fv_dpu_aligned_stride_px(1080U));
    ASSERT_EQ_U32(1920U, fv_dpu_aligned_stride_px(1920U));
    ASSERT_EQ_INT(FV_OK,
                  fv_dpu_validate_stride(FV_FMT_RGBA_8888, 1080U, 1088U, 1088U * 4U));
    ASSERT_EQ_INT(FV_ERR_STRIDE_UNALIGNED,
                  fv_dpu_validate_stride(FV_FMT_RGBA_8888, 1080U, 1080U, 0U));
    ASSERT_EQ_INT(FV_ERR_STRIDE_UNALIGNED,
                  fv_dpu_validate_stride(FV_FMT_RGBA_8888, 1080U, 1088U, 1088U * 4U + 4U));

    /* RGB_888 must be rejected; R8_UNORM must flag GPU fallback */
    ASSERT_EQ_INT(FV_ERR_UNSUPPORTED_FORMAT,
                  fv_dpu_validate_format(FV_FMT_RGB_888, &comp));
    ASSERT_EQ_INT(FV_OK, fv_dpu_validate_format(FV_FMT_R8_UNORM, &comp));
    ASSERT_EQ_INT(FV_COMP_GPU_FALLBACK, comp);

    layers[0] = make_layer(0U, FV_FMT_RGB_888, 1080U, 1920U, 1.0f,
                           FV_TRANSFORM_NONE, false);
    ASSERT_EQ_INT(FV_ERR_UNSUPPORTED_FORMAT,
                  fv_dpu_plan_layers(&cfg, layers, 1U, &plan));

    /* Scale bounds [0.125x, 4.0x] */
    ASSERT_EQ_INT(FV_OK, fv_dpu_validate_scale(0.125f, 4.0f));
    ASSERT_EQ_INT(FV_ERR_INVALID_SCALE, fv_dpu_validate_scale(0.124f, 1.0f));
    ASSERT_EQ_INT(FV_ERR_INVALID_SCALE, fv_dpu_validate_scale(1.0f, 4.01f));

    /* Mixed: R8_UNORM + out-of-range scale + valid layer */
    layers[0] = make_layer(0U, FV_FMT_R8_UNORM, 1080U, 1920U, 1.0f,
                           FV_TRANSFORM_NONE, false);
    layers[1] = make_layer(1U, FV_FMT_RGBA_8888, 1080U, 1920U, 5.0f,
                           FV_TRANSFORM_NONE, false);
    layers[2] = make_layer(2U, FV_FMT_RGBA_8888, 1080U, 1920U, 1.0f,
                           FV_TRANSFORM_NONE, false);
    ASSERT_EQ_INT(FV_OK, fv_dpu_plan_layers(&cfg, layers, 3U, &plan));
    ASSERT_EQ_INT(FV_COMP_GPU_FALLBACK, plan.assignments[0].composition);
    ASSERT_EQ_INT(FV_COMP_GPU_FALLBACK, plan.assignments[1].composition);
    ASSERT_EQ_INT(FV_COMP_HW_OVERLAY, plan.assignments[2].composition);
    ASSERT_EQ_U32(2U, plan.gpu_fallback_count);
    ASSERT_TRUE(!plan.zero_gpu_composition);
    ASSERT_TRUE(plan.gpu_fallback_active);

    /* Plane overflow: 15 unscaled RGB layers -> 11 fit (8 kRgb + 3 kRgbYuv), 4 fallback */
    for (uint32_t i = 0U; i < 15U; i++) {
        layers[i] = make_layer(i, FV_FMT_RGBA_8888, 1080U, 1920U, 1.0f,
                               FV_TRANSFORM_NONE, false);
    }
    ASSERT_EQ_INT(FV_OK, fv_dpu_plan_layers(&cfg, layers, 15U, &plan));
    ASSERT_EQ_U32(11U, plan.hw_overlay_count);
    ASSERT_EQ_U32(4U, plan.gpu_fallback_count);

    /* SRAM DMA / scaler overflow fallback */
    layers[0] = make_layer(0U, FV_FMT_Y8CB8CR8_420, 1920U, 1080U, 2.0f,
                           FV_TRANSFORM_NONE, false);
    layers[0].sram_scaler_units = 200U; /* exceeds 144 per cluster */
    ASSERT_EQ_INT(FV_OK, fv_dpu_plan_layers(&cfg, layers, 1U, &plan));
    ASSERT_EQ_INT(FV_COMP_GPU_FALLBACK, plan.assignments[0].composition);
    ASSERT_TRUE(strcmp(plan.assignments[0].fallback_reason, "sram_scaler_exceeded") == 0);

    /* SRAM DMA overflow fallback (512 per cluster limit, 64-unit aligned) */
    layers[0] = make_layer(0U, FV_FMT_RGBA_8888, 1080U, 1920U, 1.0f,
                           FV_TRANSFORM_NONE, false);
    layers[0].sram_dma_units = 520U; /* aligns to 576 > 512 */
    ASSERT_EQ_INT(FV_OK, fv_dpu_plan_layers(&cfg, layers, 1U, &plan));
    ASSERT_EQ_INT(FV_COMP_GPU_FALLBACK, plan.assignments[0].composition);
    ASSERT_TRUE(strcmp(plan.assignments[0].fallback_reason, "sram_dma_exceeded") == 0);

    /* Rect-derived scaling (scale_x/y == 0) routes to kRgbYuv */
    layers[0] = make_layer(0U, FV_FMT_RGBA_8888, 1080U, 1920U, 0.0f,
                           FV_TRANSFORM_NONE, false);
    layers[0].dst_rect.right = 540;
    layers[0].dst_rect.bottom = 960;
    ASSERT_EQ_INT(FV_OK, fv_dpu_plan_layers(&cfg, layers, 1U, &plan));
    ASSERT_EQ_INT(FV_PLANE_KRGB_YUV, plan.assignments[0].plane_class);

    /* Strict kRgb cap when allow_krgb_spillover = false */
    cfg.allow_krgb_spillover = false;
    for (uint32_t i = 0U; i < 9U; i++) {
        layers[i] = make_layer(i, FV_FMT_RGBA_8888, 1080U, 1920U, 1.0f,
                               FV_TRANSFORM_NONE, false);
    }
    ASSERT_EQ_INT(FV_OK, fv_dpu_plan_layers(&cfg, layers, 9U, &plan));
    ASSERT_EQ_U32(8U, plan.used_krgb);
    ASSERT_EQ_U32(0U, plan.used_krgb_yuv);
    ASSERT_EQ_U32(1U, plan.gpu_fallback_count);
    return 0;
}

static int test_dpu_mock_surface_tx_submission(void) {
    fv_dpu_config_t cfg = fv_dpu_default_config();
    fv_dpu_layer_t layers[3];
    fv_dpu_plan_t plan;
    ASurfaceControl sc[3];
    AHardwareBuffer bufs[3];
    fv_surface_tx_mock_state_t mock_state;
    fv_surface_tx_ops_t mock_ops;

    memset(sc, 0, sizeof(sc));
    memset(bufs, 0, sizeof(bufs));
    for (uint32_t i = 0U; i < 3U; i++) {
        sc[i].id = i + 1U;
        bufs[i].mock_id = i + 100U;
        bufs[i].desc.width = 1080U;
        bufs[i].desc.height = 2404U;
        bufs[i].desc.stride = 1088U;
        bufs[i].desc.usage = FV_AHB_USAGE_OVERLAY_RENDER;
    }

    layers[0] = make_layer(0U, FV_FMT_RGBA_8888, 1080U, 2404U, 1.0f,
                           FV_TRANSFORM_NONE, false);
    layers[1] = make_layer(1U, FV_FMT_R8_UNORM, 1080U, 2404U, 1.0f,
                           FV_TRANSFORM_NONE, false);
    layers[2] = make_layer(2U, FV_FMT_RGBA_8888, 1080U, 64U, 1.0f,
                           FV_TRANSFORM_NONE, true);

    for (uint32_t i = 0U; i < 3U; i++) {
        layers[i].surface_control = &sc[i];
        layers[i].buffer = &bufs[i];
        layers[i].z_order = (int32_t)i;
    }

    ASSERT_EQ_INT(FV_OK, fv_dpu_plan_layers(&cfg, layers, 3U, &plan));
    ASSERT_EQ_U32(1U, plan.hw_overlay_count);
    ASSERT_EQ_U32(1U, plan.hw_rcd_count);
    ASSERT_EQ_U32(1U, plan.gpu_fallback_count);

    fv_surface_tx_mock_init(&mock_state, &mock_ops);
    ASSERT_EQ_INT(FV_OK, fv_dpu_submit_plan(layers, &plan, &mock_ops));
    ASSERT_EQ_U32(1U, mock_state.create_count);
    ASSERT_EQ_U32(1U, mock_state.apply_count);
    ASSERT_EQ_U32(1U, mock_state.delete_count);
    ASSERT_EQ_U32(0U, mock_state.open_tx_count);
    /* Only the 2 HW-composed layers should be submitted to ASurfaceTransaction */
    ASSERT_EQ_U32(2U, mock_state.recorded_layers);
    ASSERT_TRUE(mock_state.records[0].surface == &sc[0]);
    ASSERT_TRUE(mock_state.records[1].surface == &sc[2]);

    /* Verify apply failure still cleans up tx cleanly (no leaks) */
    mock_state.force_apply_fail = 1;
    ASSERT_EQ_INT(FV_ERR_TX_FAILED, fv_dpu_submit_plan(layers, &plan, &mock_ops));
    ASSERT_EQ_U32(0U, mock_state.open_tx_count);
    ASSERT_EQ_U32(2U, mock_state.delete_count);

    /* Verify OOB total_layers guard in fv_dpu_submit_plan */
    mock_state.force_apply_fail = 0;
    plan.total_layers = FV_DPU_MAX_LAYERS + 1U;
    ASSERT_EQ_INT(FV_ERR_INVALID_ARG, fv_dpu_submit_plan(layers, &plan, &mock_ops));
    ASSERT_EQ_U32(2U, mock_state.create_count);
    ASSERT_EQ_U32(0U, mock_state.open_tx_count);
    return 0;
}

static int test_dpu_silent_gpu_fallback(void) {
    fv_dpu_config_t cfg = fv_dpu_default_config();
    fv_dpu_layer_t layers[2];
    fv_dpu_plan_t plan;
    fv_dpu_submit_result_t submit_res;
    ASurfaceControl sc[2];
    AHardwareBuffer bufs[2];
    fv_surface_tx_mock_state_t mock_state;
    fv_surface_tx_ops_t mock_ops;
    fv_surface_tx_ops_t empty_ops;

    memset(sc, 0, sizeof(sc));
    memset(bufs, 0, sizeof(bufs));
    layers[0] = make_layer(0U, FV_FMT_RGBA_8888, 1080U, 2404U, 1.0f,
                           FV_TRANSFORM_NONE, false);
    layers[1] = make_layer(1U, FV_FMT_RGBA_8888, 1080U, 64U, 1.0f,
                           FV_TRANSFORM_NONE, true);
    for (uint32_t i = 0U; i < 2U; i++) {
        sc[i].id = i + 10U;
        bufs[i].mock_id = i + 200U;
        layers[i].surface_control = &sc[i];
        layers[i].buffer = &bufs[i];
    }

    /* 1. Config forces silent GPU fallback -> all valid layers go GPU without error */
    cfg.force_gpu_fallback = true;
    ASSERT_EQ_INT(FV_OK, fv_dpu_plan_layers(&cfg, layers, 2U, &plan));
    ASSERT_EQ_U32(0U, plan.hw_overlay_count);
    ASSERT_EQ_U32(0U, plan.hw_rcd_count);
    ASSERT_EQ_U32(2U, plan.gpu_fallback_count);
    ASSERT_TRUE(plan.gpu_fallback_active);
    ASSERT_TRUE(!plan.zero_gpu_composition);
    ASSERT_TRUE(strcmp(plan.assignments[0].fallback_reason, "dpu_unavailable") == 0);

    /* 2. Unavailable ASurfaceTransaction ops -> silent GPU fallback */
    cfg.force_gpu_fallback = false;
    ASSERT_EQ_INT(FV_OK, fv_dpu_plan_layers(&cfg, layers, 2U, &plan));
    ASSERT_TRUE(plan.zero_gpu_composition);

    memset(&empty_ops, 0, sizeof(empty_ops));
    ASSERT_EQ_INT(FV_OK,
                  fv_dpu_submit_plan_with_fallback(layers, &plan, &empty_ops, &submit_res));
    ASSERT_TRUE(submit_res.gpu_fallback_active);
    ASSERT_EQ_U32(0U, submit_res.submitted_hw_layers);
    ASSERT_EQ_U32(2U, submit_res.fallback_gpu_layers);
    ASSERT_EQ_INT(FV_ERR_INVALID_ARG, submit_res.hw_tx_status);
    ASSERT_EQ_U32(2U, plan.gpu_fallback_count);
    ASSERT_TRUE(strcmp(plan.assignments[0].fallback_reason, "surface_tx_unavailable") == 0);

    /* 3. ASurfaceTransaction apply failure -> silent GPU fallback, zero open tx leaks */
    ASSERT_EQ_INT(FV_OK, fv_dpu_plan_layers(&cfg, layers, 2U, &plan));
    fv_surface_tx_mock_init(&mock_state, &mock_ops);
    mock_state.force_apply_fail = 1;
    ASSERT_EQ_INT(FV_OK,
                  fv_dpu_submit_plan_with_fallback(layers, &plan, &mock_ops, &submit_res));
    ASSERT_TRUE(submit_res.gpu_fallback_active);
    ASSERT_EQ_U32(0U, submit_res.submitted_hw_layers);
    ASSERT_EQ_U32(2U, submit_res.fallback_gpu_layers);
    ASSERT_EQ_INT(FV_ERR_TX_FAILED, submit_res.hw_tx_status);
    ASSERT_EQ_U32(0U, mock_state.open_tx_count);
    ASSERT_TRUE(strcmp(plan.assignments[1].fallback_reason, "surface_tx_failed") == 0);

    return 0;
}

int main(void) {
    RUN_TEST(test_pframe_cq_state_transitions);
    RUN_TEST(test_pframe_vbr_cbr_drift_guard);
    RUN_TEST(test_pframe_ahb_and_nv12_1088_guard);
    RUN_TEST(test_pframe_silent_codec_cpu_fallback);
    RUN_TEST(test_dpu_14_plane_packing);
    RUN_TEST(test_dpu_formats_stride_scale_and_overflow);
    RUN_TEST(test_dpu_mock_surface_tx_submission);
    RUN_TEST(test_dpu_silent_gpu_fallback);

    printf("freevision tests: %d/%d passed\n",
           g_tests_run - g_tests_failed, g_tests_run);
    return (g_tests_failed == 0) ? 0 : 1;
}
