/* SPDX-License-Identifier: Apache-2.0 */
#include "freevision/dpu_planes.h"

#include <math.h>
#include <stdlib.h>
#include <string.h>

static const uint16_t k_krgb_plane_ids[2][FV_DPU_KRGB_PER_CLUSTER] = {
    {233U, 253U, 273U, 293U},
    {365U, 385U, 405U, 425U}
};

static const uint16_t k_krgb_yuv_plane_ids[2][FV_DPU_KRGBYUV_PER_CLUSTER] = {
    {181U, 207U},
    {313U, 339U}
};

static const uint16_t k_krcd_plane_ids[FV_DPU_KRCD_PLANES] = {445U, 450U};

const char *fv_comp_type_str(fv_comp_type_t comp) {
    switch (comp) {
        case FV_COMP_HW_OVERLAY:
            return "FV_COMP_HW_OVERLAY";
        case FV_COMP_HW_RCD:
            return "FV_COMP_HW_RCD";
        case FV_COMP_GPU_FALLBACK:
            return "FV_COMP_GPU_FALLBACK";
    }
    return "FV_COMP_UNKNOWN";
}

const char *fv_plane_class_str(fv_plane_class_t plane_class) {
    switch (plane_class) {
        case FV_PLANE_NONE:
            return "FV_PLANE_NONE";
        case FV_PLANE_KRGB:
            return "FV_PLANE_KRGB";
        case FV_PLANE_KRGB_YUV:
            return "FV_PLANE_KRGB_YUV";
        case FV_PLANE_KRCD:
            return "FV_PLANE_KRCD";
    }
    return "FV_PLANE_UNKNOWN";
}

fv_dpu_config_t fv_dpu_default_config(void) {
    fv_dpu_config_t cfg;
    memset(&cfg, 0, sizeof(cfg));
    cfg.writeback_reserved_planes = FV_DPU_DEFAULT_WB_RESERVED;
    cfg.cluster_dma_limit[0] = FV_DPU_SRAM_DMA_PER_CLUSTER;
    cfg.cluster_dma_limit[1] = FV_DPU_SRAM_DMA_PER_CLUSTER;
    cfg.cluster_scaler_limit[0] = FV_DPU_SRAM_SCALER_PER_CLUSTER;
    cfg.cluster_scaler_limit[1] = FV_DPU_SRAM_SCALER_PER_CLUSTER;
    cfg.allow_krgb_spillover = true;
    cfg.force_gpu_fallback = false;
    return cfg;
}

static uint32_t fv_align_up_u32(uint32_t value, uint32_t align) {
    uint32_t rem;
    if (align <= 1U) {
        return value;
    }
    if (value == 0U) {
        return 0U;
    }
    rem = value % align;
    if (rem == 0U) {
        return value;
    }
    if (value > UINT32_MAX - (align - rem)) {
        return 0U;
    }
    return value + (align - rem);
}

uint32_t fv_dpu_aligned_stride_px(uint32_t width) {
    if (width == 0U) {
        return 0U;
    }
    return fv_align_up_u32(width, FV_DPU_STRIDE_ALIGN_PX);
}

uint32_t fv_dpu_format_bpp_bytes(fv_pixel_format_t format) {
    switch (format) {
        case FV_FMT_RGBA_8888:
        case FV_FMT_RGBX_8888:
        case FV_FMT_RGBA_1010102:
            return 4U;
        case FV_FMT_RGB_888:
            return 3U;
        case FV_FMT_RGB_565:
        case FV_FMT_YCBCR_P010:
            return 2U;
        case FV_FMT_RGBA_FP16:
            return 8U;
        case FV_FMT_Y8CB8CR8_420:
        case FV_FMT_R8_UNORM:
            return 1U;
    }
    return 0U;
}

static bool fv_format_is_yuv(fv_pixel_format_t format) {
    return (format == FV_FMT_Y8CB8CR8_420) || (format == FV_FMT_YCBCR_P010);
}

fv_status_t fv_dpu_validate_format(fv_pixel_format_t format,
                                   fv_comp_type_t *out_comp) {
    switch (format) {
        case FV_FMT_RGBA_8888:
        case FV_FMT_RGBX_8888:
        case FV_FMT_RGB_565:
        case FV_FMT_RGBA_FP16:
        case FV_FMT_RGBA_1010102:
        case FV_FMT_Y8CB8CR8_420:
        case FV_FMT_YCBCR_P010:
            if (out_comp != NULL) {
                *out_comp = FV_COMP_HW_OVERLAY;
            }
            return FV_OK;
        case FV_FMT_R8_UNORM:
            if (out_comp != NULL) {
                *out_comp = FV_COMP_GPU_FALLBACK;
            }
            return FV_OK;
        case FV_FMT_RGB_888:
        default:
            if (out_comp != NULL) {
                *out_comp = FV_COMP_GPU_FALLBACK;
            }
            return FV_ERR_UNSUPPORTED_FORMAT;
    }
}

fv_status_t fv_dpu_validate_stride(fv_pixel_format_t format,
                                   uint32_t width,
                                   uint32_t stride_px,
                                   uint32_t stride_bytes) {
    uint32_t bpp = fv_dpu_format_bpp_bytes(format);
    uint64_t min_bytes;

    if (bpp == 0U || width == 0U) {
        return FV_ERR_INVALID_ARG;
    }
    if (stride_px < width || (stride_px % FV_DPU_STRIDE_ALIGN_PX) != 0U) {
        return FV_ERR_STRIDE_UNALIGNED;
    }

    min_bytes = (uint64_t)stride_px * (uint64_t)bpp;
    if (stride_bytes > 0U) {
        if ((uint64_t)stride_bytes < min_bytes ||
            (stride_bytes % FV_DPU_STRIDE_ALIGN_BYTES) != 0U) {
            return FV_ERR_STRIDE_UNALIGNED;
        }
    } else if ((min_bytes % FV_DPU_STRIDE_ALIGN_BYTES) != 0ULL) {
        return FV_ERR_STRIDE_UNALIGNED;
    }

    return FV_OK;
}

fv_status_t fv_dpu_validate_scale(float scale_x, float scale_y) {
    if (!isfinite(scale_x) || !isfinite(scale_y)) {
        return FV_ERR_INVALID_SCALE;
    }
    if (scale_x < FV_DPU_SCALE_MIN || scale_x > FV_DPU_SCALE_MAX ||
        scale_y < FV_DPU_SCALE_MIN || scale_y > FV_DPU_SCALE_MAX) {
        return FV_ERR_INVALID_SCALE;
    }
    return FV_OK;
}

static fv_status_t fv_resolve_layer_scale(const fv_dpu_layer_t *layer,
                                          float *out_sx,
                                          float *out_sy) {
    int64_t src_w = (int64_t)layer->src_rect.right - (int64_t)layer->src_rect.left;
    int64_t src_h = (int64_t)layer->src_rect.bottom - (int64_t)layer->src_rect.top;
    int64_t dst_w = (int64_t)layer->dst_rect.right - (int64_t)layer->dst_rect.left;
    int64_t dst_h = (int64_t)layer->dst_rect.bottom - (int64_t)layer->dst_rect.top;

    if (layer->scale_x != 0.0f || layer->scale_y != 0.0f) {
        if (layer->scale_x <= 0.0f || layer->scale_y <= 0.0f) {
            *out_sx = layer->scale_x;
            *out_sy = layer->scale_y;
            return FV_ERR_INVALID_SCALE;
        }
        *out_sx = layer->scale_x;
        *out_sy = layer->scale_y;
        return FV_OK;
    }

    if (src_w > 0 && src_h > 0 && dst_w > 0 && dst_h > 0) {
        *out_sx = (float)dst_w / (float)src_w;
        *out_sy = (float)dst_h / (float)src_h;
        return FV_OK;
    }

    *out_sx = 1.0f;
    *out_sy = 1.0f;
    return FV_OK;
}

static bool fv_scale_is_unity(float sx, float sy) {
    return (fabsf(sx - 1.0f) < 1e-4f) && (fabsf(sy - 1.0f) < 1e-4f);
}

static uint32_t fv_layer_req_dma(const fv_dpu_layer_t *layer) {
    uint32_t base = (layer->sram_dma_units > 0U) ? layer->sram_dma_units : FV_DPU_SRAM_DMA_ALIGN;
    uint32_t aligned = fv_align_up_u32(base, FV_DPU_SRAM_DMA_ALIGN);
    return (aligned == 0U) ? UINT32_MAX : aligned;
}

static uint32_t fv_layer_req_scaler(const fv_dpu_layer_t *layer, bool is_scaled) {
    uint32_t base;
    uint32_t aligned;
    if (!is_scaled && layer->sram_scaler_units == 0U) {
        return 0U;
    }
    base = (layer->sram_scaler_units > 0U) ? layer->sram_scaler_units : FV_DPU_SRAM_SCALER_ALIGN;
    aligned = fv_align_up_u32(base, FV_DPU_SRAM_SCALER_ALIGN);
    return (aligned == 0U) ? UINT32_MAX : aligned;
}

typedef struct fv_dpu_hw_state {
    bool krgb_used[2][FV_DPU_KRGB_PER_CLUSTER];
    bool krgb_yuv_used[2][FV_DPU_KRGBYUV_PER_CLUSTER];
    bool krgb_yuv_reserved[2][FV_DPU_KRGBYUV_PER_CLUSTER];
    bool krcd_used[FV_DPU_KRCD_PLANES];
    uint32_t dma_used[2];
    uint32_t scaler_used[2];
} fv_dpu_hw_state_t;

static void fv_mark_fallback(fv_dpu_layer_assignment_t *assign,
                             uint32_t layer_id,
                             fv_status_t status,
                             const char *reason) {
    assign->layer_id = layer_id;
    assign->composition = FV_COMP_GPU_FALLBACK;
    assign->plane_class = FV_PLANE_NONE;
    assign->cluster_id = 0xFFU;
    assign->hw_plane_id = 0U;
    assign->sram_dma_allocated = 0U;
    assign->sram_scaler_allocated = 0U;
    assign->status = status;
    assign->fallback_reason = reason;
}

static bool fv_try_alloc_krgb(const fv_dpu_config_t *cfg,
                              fv_dpu_hw_state_t *hw,
                              uint32_t req_dma,
                              uint32_t layer_id,
                              fv_dpu_layer_assignment_t *assign,
                              const char **out_fail_reason) {
    uint32_t best_cluster = UINT32_MAX;
    uint32_t best_slot = UINT32_MAX;
    uint32_t best_dma = UINT32_MAX;
    bool saw_plane_slot = false;

    for (uint32_t c = 0U; c < 2U; c++) {
        for (uint32_t s = 0U; s < FV_DPU_KRGB_PER_CLUSTER; s++) {
            if (!hw->krgb_used[c][s]) {
                saw_plane_slot = true;
                if (req_dma <= cfg->cluster_dma_limit[c] &&
                    hw->dma_used[c] <= cfg->cluster_dma_limit[c] - req_dma) {
                    if (hw->dma_used[c] < best_dma) {
                        best_dma = hw->dma_used[c];
                        best_cluster = c;
                        best_slot = s;
                    }
                }
                break;
            }
        }
    }

    if (best_cluster == UINT32_MAX) {
        *out_fail_reason = saw_plane_slot ? "sram_dma_exceeded" : "plane_budget_exceeded";
        return false;
    }

    hw->krgb_used[best_cluster][best_slot] = true;
    hw->dma_used[best_cluster] += req_dma;

    assign->layer_id = layer_id;
    assign->composition = FV_COMP_HW_OVERLAY;
    assign->plane_class = FV_PLANE_KRGB;
    assign->cluster_id = (uint8_t)best_cluster;
    assign->hw_plane_id = k_krgb_plane_ids[best_cluster][best_slot];
    assign->sram_dma_allocated = req_dma;
    assign->sram_scaler_allocated = 0U;
    assign->status = FV_OK;
    assign->fallback_reason = "none";
    return true;
}

static bool fv_try_alloc_krgb_yuv(const fv_dpu_config_t *cfg,
                                  fv_dpu_hw_state_t *hw,
                                  uint32_t req_dma,
                                  uint32_t req_scaler,
                                  uint32_t layer_id,
                                  fv_dpu_layer_assignment_t *assign,
                                  const char **out_fail_reason) {
    uint32_t best_cluster = UINT32_MAX;
    uint32_t best_slot = UINT32_MAX;
    uint32_t best_load = UINT32_MAX;
    bool saw_plane_slot = false;
    bool saw_dma_fit = false;

    for (uint32_t c = 0U; c < 2U; c++) {
        for (uint32_t s = 0U; s < FV_DPU_KRGBYUV_PER_CLUSTER; s++) {
            if (!hw->krgb_yuv_reserved[c][s] && !hw->krgb_yuv_used[c][s]) {
                bool dma_ok = (req_dma <= cfg->cluster_dma_limit[c]) &&
                              (hw->dma_used[c] <= cfg->cluster_dma_limit[c] - req_dma);
                bool scaler_ok = (req_scaler <= cfg->cluster_scaler_limit[c]) &&
                                 (hw->scaler_used[c] <= cfg->cluster_scaler_limit[c] - req_scaler);
                saw_plane_slot = true;
                if (dma_ok) {
                    saw_dma_fit = true;
                }
                if (dma_ok && scaler_ok) {
                    uint32_t load = hw->dma_used[c] + hw->scaler_used[c];
                    if (load < best_load) {
                        best_load = load;
                        best_cluster = c;
                        best_slot = s;
                    }
                }
                break;
            }
        }
    }

    if (best_cluster == UINT32_MAX) {
        if (!saw_plane_slot) {
            *out_fail_reason = "plane_budget_exceeded";
        } else if (!saw_dma_fit) {
            *out_fail_reason = "sram_dma_exceeded";
        } else {
            *out_fail_reason = "sram_scaler_exceeded";
        }
        return false;
    }

    hw->krgb_yuv_used[best_cluster][best_slot] = true;
    hw->dma_used[best_cluster] += req_dma;
    hw->scaler_used[best_cluster] += req_scaler;

    assign->layer_id = layer_id;
    assign->composition = FV_COMP_HW_OVERLAY;
    assign->plane_class = FV_PLANE_KRGB_YUV;
    assign->cluster_id = (uint8_t)best_cluster;
    assign->hw_plane_id = k_krgb_yuv_plane_ids[best_cluster][best_slot];
    assign->sram_dma_allocated = req_dma;
    assign->sram_scaler_allocated = req_scaler;
    assign->status = FV_OK;
    assign->fallback_reason = "none";
    return true;
}

fv_status_t fv_dpu_plan_layers(const fv_dpu_config_t *config,
                               const fv_dpu_layer_t *layers,
                               size_t layer_count,
                               fv_dpu_plan_t *out_plan) {
    fv_dpu_config_t eff_cfg;
    fv_dpu_hw_state_t hw;
    bool handled[FV_DPU_MAX_LAYERS];
    bool needs_yuv_scale_xform[FV_DPU_MAX_LAYERS];
    float layer_sx[FV_DPU_MAX_LAYERS];
    float layer_sy[FV_DPU_MAX_LAYERS];
    uint32_t wb_rem;

    if (out_plan == NULL || (layer_count > 0U && layers == NULL) ||
        layer_count > FV_DPU_MAX_LAYERS) {
        return FV_ERR_INVALID_ARG;
    }

    eff_cfg = (config != NULL) ? *config : fv_dpu_default_config();
    if (eff_cfg.writeback_reserved_planes > FV_DPU_KRGBYUV_PLANES) {
        return FV_ERR_INVALID_ARG;
    }

    memset(out_plan, 0, sizeof(*out_plan));
    memset(&hw, 0, sizeof(hw));
    memset(handled, 0, sizeof(handled));
    memset(needs_yuv_scale_xform, 0, sizeof(needs_yuv_scale_xform));

    /* Reserve writeback kRgbYuv slots starting with cluster 0 slot 0 (plane 181). */
    wb_rem = eff_cfg.writeback_reserved_planes;
    for (uint32_t c = 0U; c < 2U && wb_rem > 0U; c++) {
        for (uint32_t s = 0U; s < FV_DPU_KRGBYUV_PER_CLUSTER && wb_rem > 0U; s++) {
            hw.krgb_yuv_reserved[c][s] = true;
            wb_rem--;
        }
    }

    out_plan->total_layers = (uint32_t)layer_count;
    out_plan->active_krgb_yuv_budget = FV_DPU_KRGBYUV_PLANES - eff_cfg.writeback_reserved_planes;

    /* Pass 1: Hard validation (RGB_888 rejection, stride alignment) + GPU-only tags. */
    for (size_t i = 0U; i < layer_count; i++) {
        const fv_dpu_layer_t *layer = &layers[i];
        fv_comp_type_t fmt_comp = FV_COMP_HW_OVERLAY;
        fv_status_t rc;
        uint32_t stride_px;
        float sx = 1.0f;
        float sy = 1.0f;

        rc = fv_dpu_validate_format(layer->format, &fmt_comp);
        if (rc != FV_OK) {
            fv_mark_fallback(&out_plan->assignments[i], layer->layer_id, rc,
                             "unsupported_format");
            return rc;
        }

        stride_px = (layer->stride_px == 0U) ? layer->width : layer->stride_px;
        rc = fv_dpu_validate_stride(layer->format, layer->width, stride_px,
                                    layer->stride_bytes);
        if (rc != FV_OK) {
            fv_mark_fallback(&out_plan->assignments[i], layer->layer_id, rc,
                             "stride_unaligned");
            return rc;
        }

        rc = fv_resolve_layer_scale(layer, &sx, &sy);
        layer_sx[i] = sx;
        layer_sy[i] = sy;

        if (eff_cfg.force_gpu_fallback) {
            fv_mark_fallback(&out_plan->assignments[i], layer->layer_id, FV_OK,
                             "dpu_unavailable");
            handled[i] = true;
            continue;
        }

        if (fmt_comp == FV_COMP_GPU_FALLBACK) {
            fv_mark_fallback(&out_plan->assignments[i], layer->layer_id, FV_OK,
                             "r8_no_hw_overlay");
            handled[i] = true;
            continue;
        }

        if (rc != FV_OK || fv_dpu_validate_scale(sx, sy) != FV_OK) {
            fv_mark_fallback(&out_plan->assignments[i], layer->layer_id, FV_OK,
                             "scale_out_of_range");
            handled[i] = true;
            continue;
        }

        needs_yuv_scale_xform[i] = fv_format_is_yuv(layer->format) ||
                                   !fv_scale_is_unity(sx, sy) ||
                                   (layer->transform != FV_TRANSFORM_NONE);
    }

    /* Pass 2: Assign kRcd hardware rounded-corner decoration planes. */
    for (size_t i = 0U; i < layer_count; i++) {
        const fv_dpu_layer_t *layer = &layers[i];
        if (handled[i] || !layer->is_decoration) {
            continue;
        }
        handled[i] = true;
        if (needs_yuv_scale_xform[i]) {
            fv_mark_fallback(&out_plan->assignments[i], layer->layer_id, FV_OK,
                             "rcd_transform_unsupported");
            continue;
        }
        {
            bool placed = false;
            for (uint32_t r = 0U; r < FV_DPU_KRCD_PLANES; r++) {
                if (!hw.krcd_used[r]) {
                    fv_dpu_layer_assignment_t *a = &out_plan->assignments[i];
                    hw.krcd_used[r] = true;
                    a->layer_id = layer->layer_id;
                    a->composition = FV_COMP_HW_RCD;
                    a->plane_class = FV_PLANE_KRCD;
                    a->cluster_id = 2U;
                    a->hw_plane_id = k_krcd_plane_ids[r];
                    a->sram_dma_allocated = 0U;
                    a->sram_scaler_allocated = 0U;
                    a->status = FV_OK;
                    a->fallback_reason = "none";
                    out_plan->used_krcd++;
                    out_plan->hw_rcd_count++;
                    placed = true;
                    break;
                }
            }
            if (!placed) {
                fv_mark_fallback(&out_plan->assignments[i], layer->layer_id, FV_OK,
                                 "rcd_budget_exceeded");
            }
        }
    }

    /* Pass 3: Assign kRgbYuv planes to layers requiring YUV, scale, or transform. */
    for (size_t i = 0U; i < layer_count; i++) {
        const fv_dpu_layer_t *layer = &layers[i];
        const char *reason = "plane_budget_exceeded";
        uint32_t req_dma;
        uint32_t req_scaler;
        bool is_scaled;

        if (handled[i] || !needs_yuv_scale_xform[i]) {
            continue;
        }
        handled[i] = true;
        is_scaled = !fv_scale_is_unity(layer_sx[i], layer_sy[i]);
        req_dma = fv_layer_req_dma(layer);
        req_scaler = fv_layer_req_scaler(layer, is_scaled);

        if (fv_try_alloc_krgb_yuv(&eff_cfg, &hw, req_dma, req_scaler,
                                  layer->layer_id, &out_plan->assignments[i],
                                  &reason)) {
            out_plan->used_krgb_yuv++;
            out_plan->hw_overlay_count++;
        } else {
            fv_mark_fallback(&out_plan->assignments[i], layer->layer_id, FV_OK, reason);
        }
    }

    /* Pass 4: Assign kRgb planes to unscaled/untransformed RGB layers (optional spillover). */
    for (size_t i = 0U; i < layer_count; i++) {
        const fv_dpu_layer_t *layer = &layers[i];
        const char *reason = "plane_budget_exceeded";
        uint32_t req_dma;

        if (handled[i]) {
            continue;
        }
        handled[i] = true;
        req_dma = fv_layer_req_dma(layer);

        if (fv_try_alloc_krgb(&eff_cfg, &hw, req_dma, layer->layer_id,
                              &out_plan->assignments[i], &reason)) {
            out_plan->used_krgb++;
            out_plan->hw_overlay_count++;
        } else if (eff_cfg.allow_krgb_spillover &&
                   fv_try_alloc_krgb_yuv(&eff_cfg, &hw, req_dma,
                                         fv_layer_req_scaler(layer, false),
                                         layer->layer_id, &out_plan->assignments[i],
                                         &reason)) {
            out_plan->used_krgb_yuv++;
            out_plan->hw_overlay_count++;
        } else {
            fv_mark_fallback(&out_plan->assignments[i], layer->layer_id, FV_OK, reason);
        }
    }

    out_plan->cluster_dma_used[0] = hw.dma_used[0];
    out_plan->cluster_dma_used[1] = hw.dma_used[1];
    out_plan->cluster_scaler_used[0] = hw.scaler_used[0];
    out_plan->cluster_scaler_used[1] = hw.scaler_used[1];

    for (size_t i = 0U; i < layer_count; i++) {
        if (out_plan->assignments[i].composition == FV_COMP_GPU_FALLBACK) {
            out_plan->gpu_fallback_count++;
        }
    }
    out_plan->zero_gpu_composition = (out_plan->gpu_fallback_count == 0U);
    out_plan->gpu_fallback_active = (out_plan->gpu_fallback_count > 0U);

    return FV_OK;
}

fv_status_t fv_dpu_submit_plan(const fv_dpu_layer_t *layers,
                               const fv_dpu_plan_t *plan,
                               const fv_surface_tx_ops_t *ops) {
    fv_surface_tx_ops_t default_ops;
    const fv_surface_tx_ops_t *eff_ops;
    ASurfaceTransaction *tx;
    int apply_rc;

    if (plan == NULL || plan->total_layers > FV_DPU_MAX_LAYERS ||
        (plan->total_layers > 0U && layers == NULL)) {
        return FV_ERR_INVALID_ARG;
    }

    if (ops == NULL) {
        default_ops = fv_surface_tx_get_default_ops();
        eff_ops = &default_ops;
    } else {
        eff_ops = ops;
    }

    if (eff_ops->create == NULL || eff_ops->delete_tx == NULL ||
        eff_ops->apply == NULL) {
        return FV_ERR_INVALID_ARG;
    }

    tx = eff_ops->create(eff_ops->ctx);
    if (tx == NULL) {
        return FV_ERR_TX_FAILED;
    }

    for (uint32_t i = 0U; i < plan->total_layers; i++) {
        const fv_dpu_layer_t *layer = &layers[i];
        const fv_dpu_layer_assignment_t *assign = &plan->assignments[i];
        int8_t vis;

        if (layer->surface_control == NULL) {
            continue;
        }
        if (assign->composition == FV_COMP_GPU_FALLBACK) {
            continue;
        }

        if (eff_ops->set_buffer != NULL) {
            eff_ops->set_buffer(eff_ops->ctx, tx, layer->surface_control, layer->buffer);
        }
        if (eff_ops->set_geometry != NULL) {
            eff_ops->set_geometry(eff_ops->ctx, tx, layer->surface_control,
                                  &layer->src_rect, &layer->dst_rect,
                                  (int32_t)layer->transform);
        }
        if (eff_ops->set_z_order != NULL) {
            eff_ops->set_z_order(eff_ops->ctx, tx, layer->surface_control, layer->z_order);
        }
        if (eff_ops->set_visibility != NULL) {
            vis = layer->visible ? (int8_t)FV_SURFACE_VISIBILITY_SHOW
                                 : (int8_t)FV_SURFACE_VISIBILITY_HIDE;
            eff_ops->set_visibility(eff_ops->ctx, tx, layer->surface_control, vis);
        }
    }

    apply_rc = eff_ops->apply(eff_ops->ctx, tx);
    eff_ops->delete_tx(eff_ops->ctx, tx);

    return (apply_rc == 0) ? FV_OK : FV_ERR_TX_FAILED;
}

fv_status_t fv_dpu_submit_plan_with_fallback(const fv_dpu_layer_t *layers,
                                             fv_dpu_plan_t *plan,
                                             const fv_surface_tx_ops_t *ops,
                                             fv_dpu_submit_result_t *out_result) {
    fv_status_t tx_rc;

    if (plan == NULL || plan->total_layers > FV_DPU_MAX_LAYERS ||
        (plan->total_layers > 0U && layers == NULL) || out_result == NULL) {
        return FV_ERR_INVALID_ARG;
    }

    memset(out_result, 0, sizeof(*out_result));

    if (plan->total_layers == 0U) {
        out_result->hw_tx_status = FV_OK;
        return FV_OK;
    }

    tx_rc = fv_dpu_submit_plan(layers, plan, ops);
    if (tx_rc != FV_OK) {
        const char *reason = (tx_rc == FV_ERR_INVALID_ARG)
                                 ? "surface_tx_unavailable"
                                 : "surface_tx_failed";
        for (uint32_t i = 0U; i < plan->total_layers; i++) {
            fv_mark_fallback(&plan->assignments[i], layers[i].layer_id, FV_OK, reason);
        }
        plan->hw_overlay_count = 0U;
        plan->hw_rcd_count = 0U;
        plan->used_krgb = 0U;
        plan->used_krgb_yuv = 0U;
        plan->used_krcd = 0U;
        plan->cluster_dma_used[0] = 0U;
        plan->cluster_dma_used[1] = 0U;
        plan->cluster_scaler_used[0] = 0U;
        plan->cluster_scaler_used[1] = 0U;
        plan->gpu_fallback_count = plan->total_layers;
        plan->zero_gpu_composition = false;
        plan->gpu_fallback_active = true;

        out_result->gpu_fallback_active = true;
        out_result->submitted_hw_layers = 0U;
        out_result->fallback_gpu_layers = plan->total_layers;
        out_result->hw_tx_status = tx_rc;
        return FV_OK;
    }

    out_result->hw_tx_status = FV_OK;
    out_result->submitted_hw_layers = plan->hw_overlay_count + plan->hw_rcd_count;
    out_result->fallback_gpu_layers = plan->gpu_fallback_count;
    out_result->gpu_fallback_active = (plan->gpu_fallback_count > 0U);
    return FV_OK;
}

#ifdef __ANDROID__

/* Provided by dpu_tx_android.cpp (Android NDK surface_control.h requires C++). */

#else

struct ASurfaceTransaction {
    fv_surface_tx_mock_state_t *owner;
    uint32_t pending_ops;
};

static fv_mock_tx_record_t *fv_mock_find_or_add(fv_surface_tx_mock_state_t *st,
                                                ASurfaceControl *sc) {
    for (uint32_t i = 0U; i < st->recorded_layers; i++) {
        if (st->records[i].surface == sc) {
            return &st->records[i];
        }
    }
    if (st->recorded_layers >= FV_MOCK_MAX_TX_OPS) {
        return NULL;
    }
    fv_mock_tx_record_t *rec = &st->records[st->recorded_layers++];
    memset(rec, 0, sizeof(*rec));
    rec->surface = sc;
    return rec;
}

static ASurfaceTransaction *fv_mock_tx_create(void *ctx) {
    fv_surface_tx_mock_state_t *st = (fv_surface_tx_mock_state_t *)ctx;
    ASurfaceTransaction *tx;
    if (st != NULL && st->force_create_null) {
        return NULL;
    }
    tx = (ASurfaceTransaction *)calloc(1U, sizeof(*tx));
    if (tx == NULL) {
        return NULL;
    }
    tx->owner = st;
    if (st != NULL) {
        st->create_count++;
        st->open_tx_count++;
        st->recorded_layers = 0U;
    }
    return tx;
}

static void fv_mock_tx_delete(void *ctx, ASurfaceTransaction *tx) {
    fv_surface_tx_mock_state_t *st = (fv_surface_tx_mock_state_t *)ctx;
    if (tx == NULL) {
        return;
    }
    if (st != NULL) {
        st->delete_count++;
        if (st->open_tx_count > 0U) {
            st->open_tx_count--;
        }
    }
    free(tx);
}

static void fv_mock_tx_set_buffer(void *ctx,
                                  ASurfaceTransaction *tx,
                                  ASurfaceControl *sc,
                                  AHardwareBuffer *buffer) {
    fv_surface_tx_mock_state_t *st = (fv_surface_tx_mock_state_t *)ctx;
    if (tx == NULL || st == NULL) {
        return;
    }
    fv_mock_tx_record_t *rec = fv_mock_find_or_add(st, sc);
    if (rec != NULL) {
        rec->buffer = buffer;
        rec->has_buffer = true;
    }
    tx->pending_ops++;
}

static void fv_mock_tx_set_geometry(void *ctx,
                                    ASurfaceTransaction *tx,
                                    ASurfaceControl *sc,
                                    const ARect *src,
                                    const ARect *dst,
                                    int32_t transform) {
    fv_surface_tx_mock_state_t *st = (fv_surface_tx_mock_state_t *)ctx;
    if (tx == NULL || st == NULL) {
        return;
    }
    fv_mock_tx_record_t *rec = fv_mock_find_or_add(st, sc);
    if (rec != NULL) {
        if (src != NULL) {
            rec->src = *src;
        }
        if (dst != NULL) {
            rec->dst = *dst;
        }
        rec->transform = transform;
        rec->has_geometry = true;
    }
    tx->pending_ops++;
}

static void fv_mock_tx_set_z_order(void *ctx,
                                   ASurfaceTransaction *tx,
                                   ASurfaceControl *sc,
                                   int32_t z_order) {
    fv_surface_tx_mock_state_t *st = (fv_surface_tx_mock_state_t *)ctx;
    if (tx == NULL || st == NULL) {
        return;
    }
    fv_mock_tx_record_t *rec = fv_mock_find_or_add(st, sc);
    if (rec != NULL) {
        rec->z_order = z_order;
        rec->has_z_order = true;
    }
    tx->pending_ops++;
}

static void fv_mock_tx_set_visibility(void *ctx,
                                      ASurfaceTransaction *tx,
                                      ASurfaceControl *sc,
                                      int8_t visibility) {
    fv_surface_tx_mock_state_t *st = (fv_surface_tx_mock_state_t *)ctx;
    if (tx == NULL || st == NULL) {
        return;
    }
    fv_mock_tx_record_t *rec = fv_mock_find_or_add(st, sc);
    if (rec != NULL) {
        rec->visibility = visibility;
        rec->has_visibility = true;
    }
    tx->pending_ops++;
}

static int fv_mock_tx_apply(void *ctx, ASurfaceTransaction *tx) {
    fv_surface_tx_mock_state_t *st = (fv_surface_tx_mock_state_t *)ctx;
    if (tx == NULL) {
        return -1;
    }
    if (st != NULL) {
        st->apply_count++;
        if (st->force_apply_fail) {
            return -1;
        }
    }
    return 0;
}

void fv_surface_tx_mock_init(fv_surface_tx_mock_state_t *state,
                             fv_surface_tx_ops_t *out_ops) {
    if (state != NULL) {
        memset(state, 0, sizeof(*state));
    }
    if (out_ops != NULL) {
        out_ops->ctx = state;
        out_ops->create = fv_mock_tx_create;
        out_ops->delete_tx = fv_mock_tx_delete;
        out_ops->set_buffer = fv_mock_tx_set_buffer;
        out_ops->set_geometry = fv_mock_tx_set_geometry;
        out_ops->set_z_order = fv_mock_tx_set_z_order;
        out_ops->set_visibility = fv_mock_tx_set_visibility;
        out_ops->apply = fv_mock_tx_apply;
    }
}

fv_surface_tx_ops_t fv_surface_tx_get_default_ops(void) {
    fv_surface_tx_ops_t ops;
    fv_surface_tx_mock_init(NULL, &ops);
    return ops;
}

#endif /* __ANDROID__ */
