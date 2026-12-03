/* SPDX-License-Identifier: Apache-2.0 */
#ifndef FREEVISION_PFRAME_GATE_H
#define FREEVISION_PFRAME_GATE_H

#include "freevision/ndk_mock.h"

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define FV_CODEC_HEVC_NAME "c2.google.hevc.encoder"
#define FV_CODEC_AV1_NAME  "c2.google.av1.encoder"

#define FV_KEY_VIDEO_ENCODING_STATISTICS_LEVEL "video-encoding-statistics-level"
#define FV_KEY_VIDEO_QP_AVERAGE                "video-qp-average"
#define FV_KEY_PICTURE_TYPE                    "picture-type"

#define FV_BITRATE_MODE_CQ  0
#define FV_BITRATE_MODE_VBR 1
#define FV_BITRATE_MODE_CBR 2

#define FV_PICTURE_TYPE_I 1
#define FV_PICTURE_TYPE_P 2
#define FV_PICTURE_TYPE_B 3

#define FV_DEFAULT_ENCODING_STATS_LEVEL 1
#define FV_DEFAULT_STATIC_MAX_BYTES     36.0
#define FV_DEFAULT_SUBTLE_MAX_BYTES     72.0
#define FV_DEFAULT_SCROLL_MAX_BYTES     1024.0
#define FV_DEFAULT_CQ_REF_QP            11.0
#define FV_DEFAULT_QP_DRIFT_TOLERANCE   4.0

#define FV_DEFAULT_CPU_TILE_SIZE        16U
#define FV_DEFAULT_CPU_TILE_SAD_MAX     1.5
#define FV_DEFAULT_CPU_SUBTLE_RATIO_MAX 0.04
#define FV_DEFAULT_CPU_SCROLL_RATIO_MAX 0.35

typedef enum fv_wake_class {
    FV_WAKE_STATIC = 0,
    FV_WAKE_SUBTLE = 1,
    FV_WAKE_SCROLL = 2,
    FV_WAKE_MOTION = 3,
    FV_WAKE_KEYFRAME = 4
} fv_wake_class_t;

typedef enum fv_wake_backend {
    FV_WAKE_BACKEND_HW_HEVC_CQ = 0,
    FV_WAKE_BACKEND_HW_AV1_CQ = 1,
    FV_WAKE_BACKEND_HW_QP_NORMALIZED_VBR = 2,
    FV_WAKE_BACKEND_CPU_FALLBACK = 3
} fv_wake_backend_t;

typedef enum fv_rc_event {
    FV_RC_EVENT_NONE = 0,
    FV_RC_EVENT_QP_DRIFT_WARN = 1,
    FV_RC_EVENT_REBASELINED = 2,
    FV_RC_EVENT_KEYFRAME_RESET = 3
} fv_rc_event_t;

typedef struct fv_pframe_gate_config {
    const char *codec_name;
    uint32_t width;
    uint32_t height;
    int32_t bitrate_mode;
    int32_t max_bframes;
    int32_t encoding_statistics_level;
    bool allow_qp_normalized_vbr;
    bool auto_rebaseline_on_drift;
    bool require_ahb_zero_copy;
    bool wake_on_scroll;
    double ref_qp;
    double qp_drift_tolerance;
    double static_max_bytes;
    double subtle_max_bytes;
    double scroll_max_bytes;
} fv_pframe_gate_config_t;

typedef struct fv_pframe_frame_info {
    size_t frame_bytes;
    int32_t picture_type;
    double video_qp_average;
    bool has_qp_stat;
    const AHardwareBuffer_Desc *ahb_desc;
} fv_pframe_frame_info_t;

typedef struct fv_cpu_luma_frame {
    const uint8_t *luma;
    uint32_t width;
    uint32_t height;
    uint32_t stride_bytes;
} fv_cpu_luma_frame_t;

typedef struct fv_cpu_sad_config {
    uint32_t tile_size;
    double static_tile_sad_max;
    double subtle_changed_ratio_max;
    double scroll_changed_ratio_max;
} fv_cpu_sad_config_t;

typedef struct fv_pframe_fallback_input {
    bool hw_codec_available;
    fv_status_t hw_codec_status;
    const fv_pframe_frame_info_t *hw_frame;
    const fv_cpu_luma_frame_t *prev_luma;
    const fv_cpu_luma_frame_t *curr_luma;
    const fv_cpu_sad_config_t *cpu_cfg;
} fv_pframe_fallback_input_t;

typedef struct fv_pframe_result {
    fv_wake_class_t wake_class;
    fv_rc_event_t rc_event;
    fv_wake_backend_t backend;
    bool should_wake;
    bool fallback_active;
    bool qp_drift_detected;
    bool rebaselined;
    double effective_bytes;
    double qp_delta;
    double used_ref_qp;
    uint32_t cpu_changed_tiles;
    double cpu_max_tile_sad;
} fv_pframe_result_t;

typedef struct fv_pframe_gate {
    fv_pframe_gate_config_t config;
    double active_ref_qp;
    uint64_t total_frames;
    uint64_t keyframe_count;
    uint64_t static_count;
    uint64_t subtle_count;
    uint64_t scroll_count;
    uint64_t motion_count;
    uint64_t drift_event_count;
    uint64_t fallback_count;
    fv_wake_class_t last_class;
    bool hw_codec_unavailable;
    bool initialized;
} fv_pframe_gate_t;

typedef struct fv_nv12_size_check {
    size_t tight_size_bytes;
    size_t slice_padded_bytes;
    size_t recommended_queue_bytes;
    bool slice_mismatch_detected;
} fv_nv12_size_check_t;

fv_pframe_gate_config_t fv_pframe_gate_default_config(uint32_t width, uint32_t height);

fv_cpu_sad_config_t fv_cpu_sad_default_config(void);

fv_status_t fv_pframe_validate_ahb_desc(const AHardwareBuffer_Desc *desc);

fv_status_t fv_pframe_gate_init(fv_pframe_gate_t *gate,
                                const fv_pframe_gate_config_t *config);

fv_status_t fv_pframe_gate_rebaseline(fv_pframe_gate_t *gate, double new_ref_qp);

fv_status_t fv_pframe_gate_classify(fv_pframe_gate_t *gate,
                                    const fv_pframe_frame_info_t *frame,
                                    fv_pframe_result_t *out_result);

fv_status_t fv_pframe_eval_with_fallback(fv_pframe_gate_t *gate,
                                         const fv_pframe_fallback_input_t *input,
                                         fv_pframe_result_t *out_result);

double fv_pframe_compute_qp_normalized_bytes(size_t frame_bytes,
                                             double qp,
                                             double ref_qp);

fv_status_t fv_nv12_validate_input_size(uint32_t width,
                                        uint32_t height,
                                        uint32_t stride,
                                        uint32_t slice_height,
                                        size_t input_buffer_capacity,
                                        size_t queued_bytes,
                                        bool zero_copy_ahb,
                                        fv_nv12_size_check_t *out_info);

const char *fv_wake_class_str(fv_wake_class_t wake_class);
const char *fv_wake_backend_str(fv_wake_backend_t backend);

#ifdef __cplusplus
}
#endif

#endif /* FREEVISION_PFRAME_GATE_H */
