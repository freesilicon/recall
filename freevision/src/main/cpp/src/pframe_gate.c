/* SPDX-License-Identifier: Apache-2.0 */
#include "freevision/pframe_gate.h"

#include <math.h>
#include <stdlib.h>
#include <string.h>

const char *fv_status_str(fv_status_t status) {
    switch (status) {
        case FV_OK:
            return "FV_OK";
        case FV_ERR_INVALID_ARG:
            return "FV_ERR_INVALID_ARG";
        case FV_ERR_RC_DRIFT_UNSAFE:
            return "FV_ERR_RC_DRIFT_UNSAFE";
        case FV_ERR_STATS_REQUIRED:
            return "FV_ERR_STATS_REQUIRED";
        case FV_ERR_UNSUPPORTED_CODEC:
            return "FV_ERR_UNSUPPORTED_CODEC";
        case FV_ERR_NV12_SIZE_MISMATCH:
            return "FV_ERR_NV12_SIZE_MISMATCH";
        case FV_ERR_BUFFER_TOO_SMALL:
            return "FV_ERR_BUFFER_TOO_SMALL";
        case FV_ERR_UNSUPPORTED_FORMAT:
            return "FV_ERR_UNSUPPORTED_FORMAT";
        case FV_ERR_STRIDE_UNALIGNED:
            return "FV_ERR_STRIDE_UNALIGNED";
        case FV_ERR_INVALID_SCALE:
            return "FV_ERR_INVALID_SCALE";
        case FV_ERR_INVALID_USAGE:
            return "FV_ERR_INVALID_USAGE";
        case FV_ERR_TX_FAILED:
            return "FV_ERR_TX_FAILED";
        case FV_ERR_OUT_OF_RANGE:
            return "FV_ERR_OUT_OF_RANGE";
    }
    return "FV_ERR_UNKNOWN";
}

const char *fv_wake_class_str(fv_wake_class_t wake_class) {
    switch (wake_class) {
        case FV_WAKE_STATIC:
            return "FV_WAKE_STATIC";
        case FV_WAKE_SUBTLE:
            return "FV_WAKE_SUBTLE";
        case FV_WAKE_SCROLL:
            return "FV_WAKE_SCROLL";
        case FV_WAKE_MOTION:
            return "FV_WAKE_MOTION";
        case FV_WAKE_KEYFRAME:
            return "FV_WAKE_KEYFRAME";
    }
    return "FV_WAKE_UNKNOWN";
}

const char *fv_wake_backend_str(fv_wake_backend_t backend) {
    switch (backend) {
        case FV_WAKE_BACKEND_HW_HEVC_CQ:
            return "FV_WAKE_BACKEND_HW_HEVC_CQ";
        case FV_WAKE_BACKEND_HW_AV1_CQ:
            return "FV_WAKE_BACKEND_HW_AV1_CQ";
        case FV_WAKE_BACKEND_HW_QP_NORMALIZED_VBR:
            return "FV_WAKE_BACKEND_HW_QP_NORMALIZED_VBR";
        case FV_WAKE_BACKEND_CPU_FALLBACK:
            return "FV_WAKE_BACKEND_CPU_FALLBACK";
    }
    return "FV_WAKE_BACKEND_UNKNOWN";
}

fv_pframe_gate_config_t fv_pframe_gate_default_config(uint32_t width, uint32_t height) {
    fv_pframe_gate_config_t cfg;
    memset(&cfg, 0, sizeof(cfg));
    cfg.codec_name = FV_CODEC_HEVC_NAME;
    cfg.width = width;
    cfg.height = height;
    cfg.bitrate_mode = FV_BITRATE_MODE_CQ;
    cfg.max_bframes = 0;
    cfg.encoding_statistics_level = FV_DEFAULT_ENCODING_STATS_LEVEL;
    cfg.allow_qp_normalized_vbr = false;
    cfg.auto_rebaseline_on_drift = false;
    cfg.require_ahb_zero_copy = true;
    cfg.wake_on_scroll = false;
    cfg.ref_qp = FV_DEFAULT_CQ_REF_QP;
    cfg.qp_drift_tolerance = FV_DEFAULT_QP_DRIFT_TOLERANCE;
    cfg.static_max_bytes = FV_DEFAULT_STATIC_MAX_BYTES;
    cfg.subtle_max_bytes = FV_DEFAULT_SUBTLE_MAX_BYTES;
    cfg.scroll_max_bytes = FV_DEFAULT_SCROLL_MAX_BYTES;
    return cfg;
}

fv_cpu_sad_config_t fv_cpu_sad_default_config(void) {
    fv_cpu_sad_config_t cfg;
    cfg.tile_size = FV_DEFAULT_CPU_TILE_SIZE;
    cfg.static_tile_sad_max = FV_DEFAULT_CPU_TILE_SAD_MAX;
    cfg.subtle_changed_ratio_max = FV_DEFAULT_CPU_SUBTLE_RATIO_MAX;
    cfg.scroll_changed_ratio_max = FV_DEFAULT_CPU_SCROLL_RATIO_MAX;
    return cfg;
}

fv_status_t fv_pframe_validate_ahb_desc(const AHardwareBuffer_Desc *desc) {
    if (desc == NULL || desc->width == 0U || desc->height == 0U) {
        return FV_ERR_INVALID_ARG;
    }
    if ((desc->usage & FV_AHB_USAGE_ENCODE_ZERO_COPY) != FV_AHB_USAGE_ENCODE_ZERO_COPY) {
        return FV_ERR_INVALID_USAGE;
    }
    return FV_OK;
}

static bool fv_is_supported_codec(const char *codec_name) {
    if (codec_name == NULL) {
        return true;
    }
    return (strcmp(codec_name, FV_CODEC_HEVC_NAME) == 0) ||
           (strcmp(codec_name, FV_CODEC_AV1_NAME) == 0);
}

static fv_wake_backend_t fv_hw_backend_for_config(const fv_pframe_gate_config_t *cfg) {
    if (cfg->bitrate_mode != FV_BITRATE_MODE_CQ) {
        return FV_WAKE_BACKEND_HW_QP_NORMALIZED_VBR;
    }
    if (cfg->codec_name != NULL && strcmp(cfg->codec_name, FV_CODEC_AV1_NAME) == 0) {
        return FV_WAKE_BACKEND_HW_AV1_CQ;
    }
    return FV_WAKE_BACKEND_HW_HEVC_CQ;
}

fv_status_t fv_pframe_gate_init(fv_pframe_gate_t *gate,
                                const fv_pframe_gate_config_t *config) {
    if (gate == NULL || config == NULL) {
        return FV_ERR_INVALID_ARG;
    }
    if (config->width == 0U || config->height == 0U) {
        return FV_ERR_INVALID_ARG;
    }
    if (!fv_is_supported_codec(config->codec_name)) {
        return FV_ERR_UNSUPPORTED_CODEC;
    }
    if (config->max_bframes != 0) {
        return FV_ERR_INVALID_ARG;
    }
    if (config->bitrate_mode != FV_BITRATE_MODE_CQ &&
        config->bitrate_mode != FV_BITRATE_MODE_VBR &&
        config->bitrate_mode != FV_BITRATE_MODE_CBR) {
        return FV_ERR_UNSUPPORTED_CODEC;
    }

    /*
     * VBR/CBR rate-control lowers QP on static scenes, inflating P-frame byte
     * sizes ~21x and causing false wakes unless explicit QP-normalized mode
     * AND video-encoding-statistics-level == 1 are both enabled.
     */
    if (config->bitrate_mode == FV_BITRATE_MODE_VBR ||
        config->bitrate_mode == FV_BITRATE_MODE_CBR) {
        if (!config->allow_qp_normalized_vbr ||
            config->encoding_statistics_level != 1) {
            return FV_ERR_RC_DRIFT_UNSAFE;
        }
    } else {
        if (config->encoding_statistics_level < 0 ||
            config->encoding_statistics_level > 1) {
            return FV_ERR_INVALID_ARG;
        }
    }

    if (!isfinite(config->ref_qp) || !isfinite(config->qp_drift_tolerance) ||
        config->qp_drift_tolerance < 0.0) {
        return FV_ERR_INVALID_ARG;
    }
    if (!isfinite(config->static_max_bytes) ||
        !isfinite(config->subtle_max_bytes) ||
        !isfinite(config->scroll_max_bytes) ||
        config->static_max_bytes < 0.0 ||
        config->subtle_max_bytes < config->static_max_bytes ||
        config->scroll_max_bytes < config->subtle_max_bytes) {
        return FV_ERR_INVALID_ARG;
    }

    memset(gate, 0, sizeof(*gate));
    gate->config = *config;
    if (gate->config.codec_name == NULL) {
        gate->config.codec_name = FV_CODEC_HEVC_NAME;
    }
    gate->active_ref_qp = (config->ref_qp > 0.0) ? config->ref_qp : FV_DEFAULT_CQ_REF_QP;
    gate->last_class = FV_WAKE_KEYFRAME;
    gate->hw_codec_unavailable = false;
    gate->initialized = true;
    return FV_OK;
}

fv_status_t fv_pframe_gate_rebaseline(fv_pframe_gate_t *gate, double new_ref_qp) {
    if (gate == NULL || !gate->initialized || !isfinite(new_ref_qp) || new_ref_qp <= 0.0) {
        return FV_ERR_INVALID_ARG;
    }
    gate->active_ref_qp = new_ref_qp;
    return FV_OK;
}

double fv_pframe_compute_qp_normalized_bytes(size_t frame_bytes,
                                             double qp,
                                             double ref_qp) {
    double delta;
    if (!isfinite(qp) || !isfinite(ref_qp)) {
        return (double)frame_bytes;
    }
    delta = qp - ref_qp;
    return (double)frame_bytes * pow(2.0, delta / 6.0);
}

fv_status_t fv_pframe_gate_classify(fv_pframe_gate_t *gate,
                                    const fv_pframe_frame_info_t *frame,
                                    fv_pframe_result_t *out_result) {
    double effective_bytes;

    if (gate == NULL || !gate->initialized || frame == NULL || out_result == NULL) {
        return FV_ERR_INVALID_ARG;
    }

    memset(out_result, 0, sizeof(*out_result));
    out_result->backend = fv_hw_backend_for_config(&gate->config);
    out_result->fallback_active = false;

    if (gate->config.require_ahb_zero_copy && frame->ahb_desc != NULL) {
        fv_status_t ahb_rc = fv_pframe_validate_ahb_desc(frame->ahb_desc);
        if (ahb_rc != FV_OK) {
            return ahb_rc;
        }
    }

    if (gate->config.bitrate_mode != FV_BITRATE_MODE_CQ) {
        if (gate->config.encoding_statistics_level != 1 || !frame->has_qp_stat) {
            return FV_ERR_STATS_REQUIRED;
        }
    }

    if (frame->has_qp_stat && !isfinite(frame->video_qp_average)) {
        return FV_ERR_INVALID_ARG;
    }

    if (frame->picture_type == FV_PICTURE_TYPE_I) {
        out_result->wake_class = FV_WAKE_KEYFRAME;
        out_result->rc_event = FV_RC_EVENT_KEYFRAME_RESET;
        out_result->should_wake = false;
        out_result->used_ref_qp = gate->active_ref_qp;
        if (frame->has_qp_stat) {
            out_result->qp_delta = frame->video_qp_average - gate->active_ref_qp;
            out_result->effective_bytes = fv_pframe_compute_qp_normalized_bytes(
                frame->frame_bytes, frame->video_qp_average, gate->active_ref_qp);
        } else {
            out_result->qp_delta = 0.0;
            out_result->effective_bytes = (double)frame->frame_bytes;
        }
        gate->total_frames++;
        gate->keyframe_count++;
        gate->last_class = FV_WAKE_KEYFRAME;
        return FV_OK;
    }

    if (frame->picture_type != FV_PICTURE_TYPE_P) {
        return FV_ERR_INVALID_ARG;
    }

    out_result->used_ref_qp = gate->active_ref_qp;
    if (frame->has_qp_stat) {
        double qp_delta = frame->video_qp_average - gate->active_ref_qp;
        effective_bytes = fv_pframe_compute_qp_normalized_bytes(
            frame->frame_bytes, frame->video_qp_average, gate->active_ref_qp);
        out_result->qp_delta = qp_delta;
        out_result->effective_bytes = effective_bytes;

        if (fabs(qp_delta) > gate->config.qp_drift_tolerance) {
            out_result->qp_drift_detected = true;
            gate->drift_event_count++;
            if (gate->config.auto_rebaseline_on_drift) {
                gate->active_ref_qp = frame->video_qp_average;
                out_result->rebaselined = true;
                out_result->rc_event = FV_RC_EVENT_REBASELINED;
            } else {
                out_result->rc_event = FV_RC_EVENT_QP_DRIFT_WARN;
            }
        }
    } else {
        effective_bytes = (double)frame->frame_bytes;
        out_result->effective_bytes = effective_bytes;
        out_result->qp_delta = 0.0;
    }

    if (effective_bytes <= gate->config.static_max_bytes) {
        out_result->wake_class = FV_WAKE_STATIC;
        out_result->should_wake = false;
        gate->static_count++;
    } else if (effective_bytes <= gate->config.subtle_max_bytes) {
        out_result->wake_class = FV_WAKE_SUBTLE;
        out_result->should_wake = false;
        gate->subtle_count++;
    } else if (effective_bytes <= gate->config.scroll_max_bytes) {
        out_result->wake_class = FV_WAKE_SCROLL;
        out_result->should_wake = gate->config.wake_on_scroll;
        gate->scroll_count++;
    } else {
        out_result->wake_class = FV_WAKE_MOTION;
        out_result->should_wake = true;
        gate->motion_count++;
    }

    gate->total_frames++;
    gate->last_class = out_result->wake_class;
    return FV_OK;
}

static void fv_eval_cpu_luma_sad_fallback(fv_pframe_gate_t *gate,
                                          const fv_cpu_luma_frame_t *prev_luma,
                                          const fv_cpu_luma_frame_t *curr_luma,
                                          const fv_cpu_sad_config_t *cpu_cfg,
                                          fv_pframe_result_t *out_result) {
    fv_cpu_sad_config_t eff = (cpu_cfg != NULL) ? *cpu_cfg : fv_cpu_sad_default_config();
    uint32_t tile_size = (eff.tile_size >= 4U) ? eff.tile_size : FV_DEFAULT_CPU_TILE_SIZE;
    double static_sad_max = (isfinite(eff.static_tile_sad_max) && eff.static_tile_sad_max >= 0.0)
                                ? eff.static_tile_sad_max
                                : FV_DEFAULT_CPU_TILE_SAD_MAX;
    double subtle_ratio_max = (isfinite(eff.subtle_changed_ratio_max) && eff.subtle_changed_ratio_max >= 0.0)
                                  ? eff.subtle_changed_ratio_max
                                  : FV_DEFAULT_CPU_SUBTLE_RATIO_MAX;
    double scroll_ratio_max = (isfinite(eff.scroll_changed_ratio_max) &&
                               eff.scroll_changed_ratio_max >= subtle_ratio_max)
                                  ? eff.scroll_changed_ratio_max
                                  : FV_DEFAULT_CPU_SCROLL_RATIO_MAX;
    uint32_t width;
    uint32_t height;
    uint32_t prev_stride;
    uint32_t curr_stride;
    uint32_t changed_tiles = 0U;
    uint32_t total_tiles = 0U;
    uint64_t total_sad = 0ULL;
    double max_tile_sad = 0.0;
    double changed_ratio;
    double mean_sad;

    memset(out_result, 0, sizeof(*out_result));
    out_result->backend = FV_WAKE_BACKEND_CPU_FALLBACK;
    out_result->fallback_active = true;
    out_result->used_ref_qp = gate->active_ref_qp;

    gate->hw_codec_unavailable = true;
    gate->fallback_count++;

    if (curr_luma == NULL || curr_luma->luma == NULL ||
        curr_luma->width == 0U || curr_luma->height == 0U) {
        out_result->wake_class = FV_WAKE_STATIC;
        out_result->should_wake = false;
        gate->static_count++;
        gate->total_frames++;
        gate->last_class = FV_WAKE_STATIC;
        return;
    }

    if (prev_luma == NULL || prev_luma->luma == NULL ||
        prev_luma->width == 0U || prev_luma->height == 0U) {
        out_result->wake_class = FV_WAKE_KEYFRAME;
        out_result->rc_event = FV_RC_EVENT_KEYFRAME_RESET;
        out_result->should_wake = false;
        gate->keyframe_count++;
        gate->total_frames++;
        gate->last_class = FV_WAKE_KEYFRAME;
        return;
    }

    if (prev_luma->width != curr_luma->width || prev_luma->height != curr_luma->height) {
        out_result->wake_class = FV_WAKE_MOTION;
        out_result->should_wake = true;
        out_result->cpu_changed_tiles = 1U;
        out_result->cpu_max_tile_sad = 255.0;
        out_result->effective_bytes = 255.0;
        gate->motion_count++;
        gate->total_frames++;
        gate->last_class = FV_WAKE_MOTION;
        return;
    }

    width = curr_luma->width;
    height = curr_luma->height;
    prev_stride = (prev_luma->stride_bytes == 0U) ? width : prev_luma->stride_bytes;
    curr_stride = (curr_luma->stride_bytes == 0U) ? width : curr_luma->stride_bytes;

    if (prev_stride < width || curr_stride < width) {
        out_result->wake_class = FV_WAKE_STATIC;
        out_result->should_wake = false;
        gate->static_count++;
        gate->total_frames++;
        gate->last_class = FV_WAKE_STATIC;
        return;
    }

    for (uint32_t ty = 0U; ty < height; ty += tile_size) {
        uint32_t th = (height - ty < tile_size) ? (height - ty) : tile_size;
        for (uint32_t tx = 0U; tx < width; tx += tile_size) {
            uint32_t tw = (width - tx < tile_size) ? (width - tx) : tile_size;
            uint64_t tile_sad = 0ULL;
            uint64_t tile_px = (uint64_t)tw * (uint64_t)th;
            double tile_mean_sad;

            for (uint32_t y = 0U; y < th; y++) {
                const uint8_t *p_row = prev_luma->luma + (size_t)(ty + y) * prev_stride + tx;
                const uint8_t *c_row = curr_luma->luma + (size_t)(ty + y) * curr_stride + tx;
                for (uint32_t x = 0U; x < tw; x++) {
                    int diff = (int)c_row[x] - (int)p_row[x];
                    tile_sad += (uint64_t)(diff < 0 ? -diff : diff);
                }
            }

            tile_mean_sad = (double)tile_sad / (double)tile_px;
            if (tile_mean_sad > max_tile_sad) {
                max_tile_sad = tile_mean_sad;
            }
            if (tile_mean_sad > static_sad_max) {
                changed_tiles++;
            }
            total_sad += tile_sad;
            total_tiles++;
        }
    }

    changed_ratio = (total_tiles > 0U) ? ((double)changed_tiles / (double)total_tiles) : 0.0;
    mean_sad = (double)total_sad / ((double)width * (double)height);

    out_result->effective_bytes = mean_sad;
    out_result->cpu_changed_tiles = changed_tiles;
    out_result->cpu_max_tile_sad = max_tile_sad;

    if (changed_tiles == 0U) {
        out_result->wake_class = FV_WAKE_STATIC;
        out_result->should_wake = false;
        gate->static_count++;
    } else if (changed_ratio <= subtle_ratio_max) {
        out_result->wake_class = FV_WAKE_SUBTLE;
        out_result->should_wake = false;
        gate->subtle_count++;
    } else if (changed_ratio <= scroll_ratio_max) {
        out_result->wake_class = FV_WAKE_SCROLL;
        out_result->should_wake = gate->config.wake_on_scroll;
        gate->scroll_count++;
    } else {
        out_result->wake_class = FV_WAKE_MOTION;
        out_result->should_wake = true;
        gate->motion_count++;
    }

    gate->total_frames++;
    gate->last_class = out_result->wake_class;
}

fv_status_t fv_pframe_eval_with_fallback(fv_pframe_gate_t *gate,
                                         const fv_pframe_fallback_input_t *input,
                                         fv_pframe_result_t *out_result) {
    if (gate == NULL || !gate->initialized || input == NULL || out_result == NULL) {
        return FV_ERR_INVALID_ARG;
    }

    if (input->hw_codec_available &&
        input->hw_codec_status == FV_OK &&
        input->hw_frame != NULL) {
        fv_status_t hw_rc = fv_pframe_gate_classify(gate, input->hw_frame, out_result);
        if (hw_rc == FV_OK) {
            return FV_OK;
        }
    }

    /* Hardware MediaCodec/AHardwareBuffer unavailable or errored: silent CPU fallback. */
    fv_eval_cpu_luma_sad_fallback(gate,
                                  input->prev_luma,
                                  input->curr_luma,
                                  input->cpu_cfg,
                                  out_result);
    return FV_OK;
}

static fv_status_t fv_nv12_calc_bytes(uint32_t w, uint32_t h, size_t *out_bytes) {
    size_t px;
    if ((size_t)w > SIZE_MAX / (size_t)h) {
        return FV_ERR_OUT_OF_RANGE;
    }
    px = (size_t)w * (size_t)h;
    if (px > SIZE_MAX / 3U) {
        return FV_ERR_OUT_OF_RANGE;
    }
    *out_bytes = (px * 3U) / 2U;
    return FV_OK;
}

fv_status_t fv_nv12_validate_input_size(uint32_t width,
                                        uint32_t height,
                                        uint32_t stride,
                                        uint32_t slice_height,
                                        size_t input_buffer_capacity,
                                        size_t queued_bytes,
                                        bool zero_copy_ahb,
                                        fv_nv12_size_check_t *out_info) {
    uint32_t eff_stride;
    uint32_t eff_slice;
    size_t tight_bytes = 0;
    size_t slice_bytes = 0;
    fv_status_t rc;

    if (width == 0U || height == 0U || (width % 2U) != 0U || (height % 2U) != 0U) {
        return FV_ERR_INVALID_ARG;
    }

    eff_stride = (stride == 0U) ? width : stride;
    eff_slice = (slice_height == 0U) ? height : slice_height;

    if (eff_stride < width || eff_slice < height) {
        return FV_ERR_INVALID_ARG;
    }

    rc = fv_nv12_calc_bytes(width, height, &tight_bytes);
    if (rc != FV_OK) {
        return rc;
    }
    rc = fv_nv12_calc_bytes(eff_stride, eff_slice, &slice_bytes);
    if (rc != FV_OK) {
        return rc;
    }

    if (out_info != NULL) {
        out_info->tight_size_bytes = tight_bytes;
        out_info->slice_padded_bytes = slice_bytes;
        out_info->slice_mismatch_detected =
            (!zero_copy_ahb) && (input_buffer_capacity < slice_bytes);
        out_info->recommended_queue_bytes =
            (zero_copy_ahb || input_buffer_capacity >= slice_bytes) ? slice_bytes
                                                                    : tight_bytes;
        if (zero_copy_ahb) {
            out_info->recommended_queue_bytes = 0U;
        }
    }

    if (zero_copy_ahb) {
        return FV_OK;
    }

    if (queued_bytes > input_buffer_capacity) {
        return FV_ERR_NV12_SIZE_MISMATCH;
    }
    if (queued_bytes < tight_bytes) {
        return FV_ERR_BUFFER_TOO_SMALL;
    }

    return FV_OK;
}
