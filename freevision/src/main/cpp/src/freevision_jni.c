/* SPDX-License-Identifier: Apache-2.0 */
#ifdef __ANDROID__

#include "freevision/dpu_planes.h"
#include "freevision/pframe_gate.h"

#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

static void fv_jni_pack_result(JNIEnv *env,
                               jdoubleArray out_doubles,
                               jintArray out_ints,
                               const fv_pframe_result_t *res,
                               fv_status_t status) {
    if (out_doubles != NULL && (*env)->GetArrayLength(env, out_doubles) >= 4) {
        jdouble d[4];
        d[0] = res->effective_bytes;
        d[1] = res->qp_delta;
        d[2] = res->used_ref_qp;
        d[3] = res->cpu_max_tile_sad;
        (*env)->SetDoubleArrayRegion(env, out_doubles, 0, 4, d);
    }
    if (out_ints != NULL && (*env)->GetArrayLength(env, out_ints) >= 8) {
        jint v[8];
        v[0] = (jint)res->wake_class;
        v[1] = res->should_wake ? 1 : 0;
        v[2] = (jint)res->backend;
        v[3] = res->fallback_active ? 1 : 0;
        v[4] = res->qp_drift_detected ? 1 : 0;
        v[5] = res->rebaselined ? 1 : 0;
        v[6] = (jint)res->cpu_changed_tiles;
        v[7] = (jint)status;
        (*env)->SetIntArrayRegion(env, out_ints, 0, 8, v);
    }
}

JNIEXPORT jlong JNICALL
Java_io_freesilicon_freevision_FreeVisionWakeFilter_nativeCreateGate(
    JNIEnv *env,
    jobject thiz,
    jint width,
    jint height,
    jint bitrate_mode,
    jboolean allow_qp_vbr,
    jint stats_level,
    jboolean wake_on_scroll) {
    fv_pframe_gate_t *gate;
    fv_pframe_gate_config_t cfg;
    fv_status_t rc;

    (void)env;
    (void)thiz;

    if (width <= 0 || height <= 0) {
        return 0;
    }

    gate = (fv_pframe_gate_t *)calloc(1U, sizeof(*gate));
    if (gate == NULL) {
        return 0;
    }

    cfg = fv_pframe_gate_default_config((uint32_t)width, (uint32_t)height);
    cfg.bitrate_mode = (int32_t)bitrate_mode;
    cfg.allow_qp_normalized_vbr = (allow_qp_vbr == JNI_TRUE);
    cfg.encoding_statistics_level = (int32_t)stats_level;
    cfg.wake_on_scroll = (wake_on_scroll == JNI_TRUE);

    rc = fv_pframe_gate_init(gate, &cfg);
    if (rc != FV_OK) {
        /* Silent fallback initialization so CPU luma-diff path remains operational. */
        fv_pframe_gate_config_t fallback_cfg =
            fv_pframe_gate_default_config((uint32_t)width, (uint32_t)height);
        fallback_cfg.wake_on_scroll = (wake_on_scroll == JNI_TRUE);
        if (fv_pframe_gate_init(gate, &fallback_cfg) != FV_OK) {
            free(gate);
            return 0;
        }
        gate->hw_codec_unavailable = true;
    }

    return (jlong)(uintptr_t)gate;
}

JNIEXPORT void JNICALL
Java_io_freesilicon_freevision_FreeVisionWakeFilter_nativeDestroyGate(
    JNIEnv *env,
    jobject thiz,
    jlong handle) {
    fv_pframe_gate_t *gate = (fv_pframe_gate_t *)(uintptr_t)handle;
    (void)env;
    (void)thiz;
    free(gate);
}

JNIEXPORT jint JNICALL
Java_io_freesilicon_freevision_FreeVisionWakeFilter_nativeEvalWithFallback(
    JNIEnv *env,
    jobject thiz,
    jlong handle,
    jboolean hw_codec_available,
    jint hw_status,
    jlong frame_bytes,
    jint picture_type,
    jdouble qp_avg,
    jboolean has_qp_stat,
    jbyteArray prev_luma_arr,
    jbyteArray curr_luma_arr,
    jint luma_width,
    jint luma_height,
    jint luma_stride,
    jdoubleArray out_doubles,
    jintArray out_ints) {
    fv_pframe_gate_t *gate = (fv_pframe_gate_t *)(uintptr_t)handle;
    fv_pframe_frame_info_t hw_frame;
    fv_cpu_luma_frame_t prev_luma;
    fv_cpu_luma_frame_t curr_luma;
    fv_pframe_fallback_input_t input;
    fv_pframe_result_t res;
    jbyte *prev_ptr = NULL;
    jbyte *curr_ptr = NULL;
    fv_status_t rc;
    uint32_t eff_stride;
    uint64_t min_luma_bytes = 0ULL;

    (void)thiz;

    if (gate == NULL || frame_bytes < 0 || luma_width < 0 || luma_height < 0 || luma_stride < 0) {
        return (jint)FV_ERR_INVALID_ARG;
    }

    eff_stride = (luma_stride == 0) ? (uint32_t)luma_width : (uint32_t)luma_stride;
    if (luma_width > 0 && luma_height > 0 && eff_stride >= (uint32_t)luma_width) {
        min_luma_bytes = (uint64_t)(uint32_t)(luma_height - 1) * (uint64_t)eff_stride +
                         (uint64_t)(uint32_t)luma_width;
    }

    memset(&hw_frame, 0, sizeof(hw_frame));
    hw_frame.frame_bytes = (size_t)frame_bytes;
    hw_frame.picture_type = (int32_t)picture_type;
    hw_frame.video_qp_average = (double)qp_avg;
    hw_frame.has_qp_stat = (has_qp_stat == JNI_TRUE);
    hw_frame.ahb_desc = NULL;

    memset(&prev_luma, 0, sizeof(prev_luma));
    memset(&curr_luma, 0, sizeof(curr_luma));
    memset(&res, 0, sizeof(res));

    if (prev_luma_arr != NULL && min_luma_bytes > 0ULL &&
        (uint64_t)(*env)->GetArrayLength(env, prev_luma_arr) >= min_luma_bytes) {
        prev_ptr = (*env)->GetByteArrayElements(env, prev_luma_arr, NULL);
        if (prev_ptr != NULL) {
            prev_luma.luma = (const uint8_t *)prev_ptr;
            prev_luma.width = (uint32_t)luma_width;
            prev_luma.height = (uint32_t)luma_height;
            prev_luma.stride_bytes = eff_stride;
        }
    }
    if (curr_luma_arr != NULL && min_luma_bytes > 0ULL &&
        (uint64_t)(*env)->GetArrayLength(env, curr_luma_arr) >= min_luma_bytes) {
        curr_ptr = (*env)->GetByteArrayElements(env, curr_luma_arr, NULL);
        if (curr_ptr != NULL) {
            curr_luma.luma = (const uint8_t *)curr_ptr;
            curr_luma.width = (uint32_t)luma_width;
            curr_luma.height = (uint32_t)luma_height;
            curr_luma.stride_bytes = eff_stride;
        }
    }

    memset(&input, 0, sizeof(input));
    input.hw_codec_available = (hw_codec_available == JNI_TRUE) && !gate->hw_codec_unavailable;
    input.hw_codec_status = (fv_status_t)hw_status;
    input.hw_frame = &hw_frame;
    input.prev_luma = (prev_ptr != NULL) ? &prev_luma : NULL;
    input.curr_luma = (curr_ptr != NULL) ? &curr_luma : NULL;

    rc = fv_pframe_eval_with_fallback(gate, &input, &res);

    if (prev_ptr != NULL) {
        (*env)->ReleaseByteArrayElements(env, prev_luma_arr, prev_ptr, JNI_ABORT);
    }
    if (curr_ptr != NULL) {
        (*env)->ReleaseByteArrayElements(env, curr_luma_arr, curr_ptr, JNI_ABORT);
    }

    fv_jni_pack_result(env, out_doubles, out_ints, &res, rc);
    return (jint)rc;
}

JNIEXPORT jint JNICALL
Java_io_freesilicon_freevision_FreeVisionWakeFilter_nativeEvalLumaDirect(
    JNIEnv *env,
    jobject thiz,
    jlong handle,
    jobject prev_buf,
    jobject curr_buf,
    jint luma_width,
    jint luma_height,
    jint luma_stride,
    jdoubleArray out_doubles,
    jintArray out_ints) {
    fv_pframe_gate_t *gate = (fv_pframe_gate_t *)(uintptr_t)handle;
    fv_cpu_luma_frame_t prev_luma;
    fv_cpu_luma_frame_t curr_luma;
    fv_pframe_fallback_input_t input;
    fv_pframe_result_t res;
    const uint8_t *prev_addr = NULL;
    const uint8_t *curr_addr = NULL;
    fv_status_t rc;
    uint32_t eff_stride;
    uint64_t min_luma_bytes = 0ULL;

    (void)thiz;

    if (gate == NULL || luma_width < 0 || luma_height < 0 || luma_stride < 0) {
        return (jint)FV_ERR_INVALID_ARG;
    }

    eff_stride = (luma_stride == 0) ? (uint32_t)luma_width : (uint32_t)luma_stride;
    if (luma_width > 0 && luma_height > 0 && eff_stride >= (uint32_t)luma_width) {
        min_luma_bytes = (uint64_t)(uint32_t)(luma_height - 1) * (uint64_t)eff_stride +
                         (uint64_t)(uint32_t)luma_width;
    }

    if (prev_buf != NULL && min_luma_bytes > 0ULL) {
        jlong cap = (*env)->GetDirectBufferCapacity(env, prev_buf);
        if (cap >= 0 && (uint64_t)cap >= min_luma_bytes) {
            prev_addr = (const uint8_t *)(*env)->GetDirectBufferAddress(env, prev_buf);
        }
    }
    if (curr_buf != NULL && min_luma_bytes > 0ULL) {
        jlong cap = (*env)->GetDirectBufferCapacity(env, curr_buf);
        if (cap >= 0 && (uint64_t)cap >= min_luma_bytes) {
            curr_addr = (const uint8_t *)(*env)->GetDirectBufferAddress(env, curr_buf);
        }
    }

    memset(&res, 0, sizeof(res));
    memset(&prev_luma, 0, sizeof(prev_luma));
    prev_luma.luma = prev_addr;
    prev_luma.width = (uint32_t)luma_width;
    prev_luma.height = (uint32_t)luma_height;
    prev_luma.stride_bytes = eff_stride;

    memset(&curr_luma, 0, sizeof(curr_luma));
    curr_luma.luma = curr_addr;
    curr_luma.width = (uint32_t)luma_width;
    curr_luma.height = (uint32_t)luma_height;
    curr_luma.stride_bytes = eff_stride;

    memset(&input, 0, sizeof(input));
    input.hw_codec_available = false;
    input.hw_codec_status = FV_ERR_UNSUPPORTED_CODEC;
    input.prev_luma = (prev_addr != NULL) ? &prev_luma : NULL;
    input.curr_luma = (curr_addr != NULL) ? &curr_luma : NULL;

    rc = fv_pframe_eval_with_fallback(gate, &input, &res);
    fv_jni_pack_result(env, out_doubles, out_ints, &res, rc);
    return (jint)rc;
}

JNIEXPORT jint JNICALL
Java_io_freesilicon_freevision_FreeVisionWakeFilter_nativePlanDpuOverlays(
    JNIEnv *env,
    jobject thiz,
    jintArray layers_flat,
    jfloatArray scales_flat,
    jint layer_count,
    jint writeback_reserved,
    jboolean force_gpu_fallback,
    jintArray out_stats) {
    fv_dpu_config_t cfg;
    fv_dpu_layer_t layers[FV_DPU_MAX_LAYERS];
    fv_dpu_plan_t plan;
    jint *layer_ints;
    jfloat *scale_floats;
    fv_status_t rc;
    const jint stride_ints = 10;
    const jint stride_floats = 2;

    (void)thiz;

    if (layer_count < 0 || (uint32_t)layer_count > FV_DPU_MAX_LAYERS ||
        writeback_reserved < 0 || out_stats == NULL) {
        return (jint)FV_ERR_INVALID_ARG;
    }
    if (layer_count > 0 && (layers_flat == NULL || scales_flat == NULL)) {
        return (jint)FV_ERR_INVALID_ARG;
    }
    if (layer_count > 0 &&
        ((*env)->GetArrayLength(env, layers_flat) < layer_count * stride_ints ||
         (*env)->GetArrayLength(env, scales_flat) < layer_count * stride_floats)) {
        return (jint)FV_ERR_INVALID_ARG;
    }
    if ((*env)->GetArrayLength(env, out_stats) < 10) {
        return (jint)FV_ERR_INVALID_ARG;
    }

    cfg = fv_dpu_default_config();
    cfg.writeback_reserved_planes = (uint32_t)writeback_reserved;
    cfg.force_gpu_fallback = (force_gpu_fallback == JNI_TRUE);

    memset(layers, 0, sizeof(layers));
    if (layer_count > 0) {
        layer_ints = (*env)->GetIntArrayElements(env, layers_flat, NULL);
        scale_floats = (*env)->GetFloatArrayElements(env, scales_flat, NULL);
        if (layer_ints == NULL || scale_floats == NULL) {
            if (layer_ints != NULL) {
                (*env)->ReleaseIntArrayElements(env, layers_flat, layer_ints, JNI_ABORT);
            }
            if (scale_floats != NULL) {
                (*env)->ReleaseFloatArrayElements(env, scales_flat, scale_floats, JNI_ABORT);
            }
            return (jint)FV_ERR_INVALID_ARG;
        }
        for (jint i = 0; i < layer_count; i++) {
            const jint base_i = i * stride_ints;
            const jint base_f = i * stride_floats;
            if (layer_ints[base_i + 2] < 0 ||
                layer_ints[base_i + 3] < 0 ||
                layer_ints[base_i + 4] < 0 ||
                layer_ints[base_i + 5] < 0 ||
                layer_ints[base_i + 6] < 0 ||
                layer_ints[base_i + 8] < 0 ||
                layer_ints[base_i + 9] < 0) {
                (*env)->ReleaseIntArrayElements(env, layers_flat, layer_ints, JNI_ABORT);
                (*env)->ReleaseFloatArrayElements(env, scales_flat, scale_floats, JNI_ABORT);
                return (jint)FV_ERR_INVALID_ARG;
            }
            layers[i].layer_id = (uint32_t)layer_ints[base_i + 0];
            layers[i].format = (fv_pixel_format_t)layer_ints[base_i + 1];
            layers[i].width = (uint32_t)layer_ints[base_i + 2];
            layers[i].height = (uint32_t)layer_ints[base_i + 3];
            layers[i].stride_px = (uint32_t)layer_ints[base_i + 4];
            layers[i].stride_bytes = (uint32_t)layer_ints[base_i + 5];
            layers[i].transform = (uint32_t)layer_ints[base_i + 6];
            layers[i].is_decoration = (layer_ints[base_i + 7] != 0);
            layers[i].sram_dma_units = (uint32_t)layer_ints[base_i + 8];
            layers[i].sram_scaler_units = (uint32_t)layer_ints[base_i + 9];
            layers[i].scale_x = (float)scale_floats[base_f + 0];
            layers[i].scale_y = (float)scale_floats[base_f + 1];
            layers[i].visible = true;
            layers[i].src_rect.right = (int32_t)layers[i].width;
            layers[i].src_rect.bottom = (int32_t)layers[i].height;
            layers[i].dst_rect.right = (int32_t)layers[i].width;
            layers[i].dst_rect.bottom = (int32_t)layers[i].height;
        }
        (*env)->ReleaseIntArrayElements(env, layers_flat, layer_ints, JNI_ABORT);
        (*env)->ReleaseFloatArrayElements(env, scales_flat, scale_floats, JNI_ABORT);
    }

    rc = fv_dpu_plan_layers(&cfg, layers, (size_t)layer_count, &plan);
    {
        jint stats[10];
        memset(stats, 0, sizeof(stats));
        if (rc == FV_OK) {
            stats[0] = (jint)plan.total_layers;
            stats[1] = (jint)plan.hw_overlay_count;
            stats[2] = (jint)plan.hw_rcd_count;
            stats[3] = (jint)plan.gpu_fallback_count;
            stats[4] = (jint)plan.used_krgb;
            stats[5] = (jint)plan.used_krgb_yuv;
            stats[6] = (jint)plan.used_krcd;
            stats[7] = (jint)plan.active_krgb_yuv_budget;
            stats[8] = plan.zero_gpu_composition ? 1 : 0;
            stats[9] = plan.gpu_fallback_active ? 1 : 0;
        }
        (*env)->SetIntArrayRegion(env, out_stats, 0, 10, stats);
    }
    return (jint)rc;
}

JNIEXPORT jint JNICALL
Java_io_freesilicon_freevision_FreeVisionWakeFilter_nativeValidateNv12InputSize(
    JNIEnv *env,
    jobject thiz,
    jint width,
    jint height,
    jint stride,
    jint slice_height,
    jlong capacity,
    jlong queued_bytes,
    jboolean zero_copy_ahb) {
    fv_nv12_size_check_t info;
    (void)env;
    (void)thiz;

    if (width < 0 || height < 0 || stride < 0 || slice_height < 0 ||
        capacity < 0 || queued_bytes < 0) {
        return (jint)FV_ERR_INVALID_ARG;
    }

    return (jint)fv_nv12_validate_input_size(
        (uint32_t)width, (uint32_t)height, (uint32_t)stride,
        (uint32_t)slice_height, (size_t)capacity, (size_t)queued_bytes,
        (zero_copy_ahb == JNI_TRUE), &info);
}

JNIEXPORT jboolean JNICALL
Java_io_freesilicon_freevision_FreeVisionWakeFilter_nativeIsHardwarePathActive(
    JNIEnv *env,
    jobject thiz,
    jlong handle) {
    const fv_pframe_gate_t *gate = (const fv_pframe_gate_t *)(uintptr_t)handle;
    (void)env;
    (void)thiz;
    if (gate == NULL || !gate->initialized) {
        return JNI_FALSE;
    }
    return gate->hw_codec_unavailable ? JNI_FALSE : JNI_TRUE;
}

#else

/* Keep host non-Android compilation clean under -std=c11 -Wpedantic. */
typedef int fv_jni_host_stub_t;

#endif /* __ANDROID__ */
