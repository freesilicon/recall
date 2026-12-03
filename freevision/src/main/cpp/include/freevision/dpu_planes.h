/* SPDX-License-Identifier: Apache-2.0 */
#ifndef FREEVISION_DPU_PLANES_H
#define FREEVISION_DPU_PLANES_H

#include "freevision/ndk_mock.h"

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define FV_DPU_TOTAL_PLANES            14U
#define FV_DPU_CLUSTERS                3U
#define FV_DPU_KRGB_PLANES             8U
#define FV_DPU_KRGB_PER_CLUSTER        4U
#define FV_DPU_KRGBYUV_PLANES          4U
#define FV_DPU_KRGBYUV_PER_CLUSTER     2U
#define FV_DPU_KRCD_PLANES             2U
#define FV_DPU_DEFAULT_WB_RESERVED     1U

#define FV_DPU_SCALE_MIN               0.125f
#define FV_DPU_SCALE_MAX               4.0f

#define FV_DPU_SRAM_DMA_PER_CLUSTER    512U
#define FV_DPU_SRAM_DMA_ALIGN          64U
#define FV_DPU_SRAM_SCALER_PER_CLUSTER 144U
#define FV_DPU_SRAM_SCALER_ALIGN       36U

#define FV_DPU_STRIDE_ALIGN_PX         64U
#define FV_DPU_STRIDE_ALIGN_BYTES      64U

#define FV_DPU_MAX_LAYERS              64U

typedef enum fv_pixel_format {
    FV_FMT_RGBA_8888 = AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM,
    FV_FMT_RGBX_8888 = AHARDWAREBUFFER_FORMAT_R8G8B8X8_UNORM,
    FV_FMT_RGB_888 = AHARDWAREBUFFER_FORMAT_R8G8B8_UNORM,
    FV_FMT_RGB_565 = AHARDWAREBUFFER_FORMAT_R5G6B5_UNORM,
    FV_FMT_RGBA_FP16 = AHARDWAREBUFFER_FORMAT_R16G16B16A16_FLOAT,
    FV_FMT_RGBA_1010102 = AHARDWAREBUFFER_FORMAT_R10G10B10A2_UNORM,
    FV_FMT_Y8CB8CR8_420 = AHARDWAREBUFFER_FORMAT_Y8Cb8Cr8_420,
    FV_FMT_YCBCR_P010 = AHARDWAREBUFFER_FORMAT_YCbCr_P010,
    FV_FMT_R8_UNORM = AHARDWAREBUFFER_FORMAT_R8_UNORM
} fv_pixel_format_t;

typedef enum fv_comp_type {
    FV_COMP_HW_OVERLAY = 0,
    FV_COMP_HW_RCD = 1,
    FV_COMP_GPU_FALLBACK = 2
} fv_comp_type_t;

typedef enum fv_plane_class {
    FV_PLANE_NONE = 0,
    FV_PLANE_KRGB = 1,
    FV_PLANE_KRGB_YUV = 2,
    FV_PLANE_KRCD = 3
} fv_plane_class_t;

enum {
    FV_TRANSFORM_NONE = 0,
    FV_TRANSFORM_FLIP_H = 1,
    FV_TRANSFORM_FLIP_V = 2,
    FV_TRANSFORM_ROT_180 = 3,
    FV_TRANSFORM_ROT_90 = 4,
    FV_TRANSFORM_ROT_270 = 7
};

typedef struct fv_dpu_config {
    uint32_t writeback_reserved_planes;
    uint32_t cluster_dma_limit[2];
    uint32_t cluster_scaler_limit[2];
    bool allow_krgb_spillover;
    bool force_gpu_fallback;
} fv_dpu_config_t;

typedef struct fv_dpu_layer {
    uint32_t layer_id;
    fv_pixel_format_t format;
    uint32_t width;
    uint32_t height;
    uint32_t stride_px;
    uint32_t stride_bytes;
    ARect src_rect;
    ARect dst_rect;
    float scale_x;
    float scale_y;
    uint32_t transform;
    int32_t z_order;
    bool is_decoration;
    bool visible;
    uint32_t sram_dma_units;
    uint32_t sram_scaler_units;
    ASurfaceControl *surface_control;
    AHardwareBuffer *buffer;
} fv_dpu_layer_t;

typedef struct fv_dpu_layer_assignment {
    uint32_t layer_id;
    fv_comp_type_t composition;
    fv_plane_class_t plane_class;
    uint8_t cluster_id;
    uint16_t hw_plane_id;
    uint32_t sram_dma_allocated;
    uint32_t sram_scaler_allocated;
    fv_status_t status;
    const char *fallback_reason;
} fv_dpu_layer_assignment_t;

typedef struct fv_dpu_plan {
    uint32_t total_layers;
    uint32_t hw_overlay_count;
    uint32_t hw_rcd_count;
    uint32_t gpu_fallback_count;
    uint32_t used_krgb;
    uint32_t used_krgb_yuv;
    uint32_t used_krcd;
    uint32_t active_krgb_yuv_budget;
    uint32_t cluster_dma_used[2];
    uint32_t cluster_scaler_used[2];
    bool zero_gpu_composition;
    bool gpu_fallback_active;
    fv_dpu_layer_assignment_t assignments[FV_DPU_MAX_LAYERS];
} fv_dpu_plan_t;

typedef struct fv_dpu_submit_result {
    bool gpu_fallback_active;
    uint32_t submitted_hw_layers;
    uint32_t fallback_gpu_layers;
    fv_status_t hw_tx_status;
} fv_dpu_submit_result_t;

fv_dpu_config_t fv_dpu_default_config(void);

uint32_t fv_dpu_aligned_stride_px(uint32_t width);

uint32_t fv_dpu_format_bpp_bytes(fv_pixel_format_t format);

fv_status_t fv_dpu_validate_format(fv_pixel_format_t format,
                                   fv_comp_type_t *out_comp);

fv_status_t fv_dpu_validate_stride(fv_pixel_format_t format,
                                   uint32_t width,
                                   uint32_t stride_px,
                                   uint32_t stride_bytes);

fv_status_t fv_dpu_validate_scale(float scale_x, float scale_y);

fv_status_t fv_dpu_plan_layers(const fv_dpu_config_t *config,
                               const fv_dpu_layer_t *layers,
                               size_t layer_count,
                               fv_dpu_plan_t *out_plan);

fv_status_t fv_dpu_submit_plan(const fv_dpu_layer_t *layers,
                               const fv_dpu_plan_t *plan,
                               const fv_surface_tx_ops_t *ops);

fv_status_t fv_dpu_submit_plan_with_fallback(const fv_dpu_layer_t *layers,
                                             fv_dpu_plan_t *plan,
                                             const fv_surface_tx_ops_t *ops,
                                             fv_dpu_submit_result_t *out_result);

const char *fv_comp_type_str(fv_comp_type_t comp);
const char *fv_plane_class_str(fv_plane_class_t plane_class);

#ifdef __cplusplus
}
#endif

#endif /* FREEVISION_DPU_PLANES_H */
