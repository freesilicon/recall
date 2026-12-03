/* SPDX-License-Identifier: Apache-2.0 */
#ifdef __ANDROID__

#include "freevision/ndk_mock.h"

#include <android/surface_control.h>

static ASurfaceTransaction *fv_ndk_tx_create(void *ctx) {
    (void)ctx;
    return ASurfaceTransaction_create();
}

static void fv_ndk_tx_delete(void *ctx, ASurfaceTransaction *tx) {
    (void)ctx;
    ASurfaceTransaction_delete(tx);
}

static void fv_ndk_tx_set_buffer(void *ctx,
                                 ASurfaceTransaction *tx,
                                 ASurfaceControl *sc,
                                 AHardwareBuffer *buffer) {
    (void)ctx;
    if (buffer != nullptr) {
        ASurfaceTransaction_setBuffer(tx, sc, buffer, -1);
    }
}

static void fv_ndk_tx_set_geometry(void *ctx,
                                   ASurfaceTransaction *tx,
                                   ASurfaceControl *sc,
                                   const ARect *src,
                                   const ARect *dst,
                                   int32_t transform) {
    (void)ctx;
#if defined(__ANDROID_API__) && (__ANDROID_API__ >= 31)
    if (src != nullptr) {
        ASurfaceTransaction_setCrop(tx, sc, *src);
    }
    if (dst != nullptr) {
        ASurfaceTransaction_setPosition(tx, sc, dst->left, dst->top);
        if (src != nullptr) {
            int64_t sw = static_cast<int64_t>(src->right) - static_cast<int64_t>(src->left);
            int64_t sh = static_cast<int64_t>(src->bottom) - static_cast<int64_t>(src->top);
            int64_t dw = static_cast<int64_t>(dst->right) - static_cast<int64_t>(dst->left);
            int64_t dh = static_cast<int64_t>(dst->bottom) - static_cast<int64_t>(dst->top);
            if (sw > 0 && sh > 0 && dw > 0 && dh > 0) {
                ASurfaceTransaction_setScale(
                    tx, sc, static_cast<float>(dw) / static_cast<float>(sw),
                    static_cast<float>(dh) / static_cast<float>(sh));
            }
        }
    }
    ASurfaceTransaction_setBufferTransform(tx, sc, transform);
#else
    if (src != nullptr && dst != nullptr) {
        ASurfaceTransaction_setGeometry(tx, sc, *src, *dst, transform);
    }
#endif
}

static void fv_ndk_tx_set_z_order(void *ctx,
                                  ASurfaceTransaction *tx,
                                  ASurfaceControl *sc,
                                  int32_t z_order) {
    (void)ctx;
    ASurfaceTransaction_setZOrder(tx, sc, z_order);
}

static void fv_ndk_tx_set_visibility(void *ctx,
                                     ASurfaceTransaction *tx,
                                     ASurfaceControl *sc,
                                     int8_t visibility) {
    (void)ctx;
    const enum ASurfaceTransactionVisibility vis =
        (visibility == FV_SURFACE_VISIBILITY_SHOW)
            ? ASURFACE_TRANSACTION_VISIBILITY_SHOW
            : ASURFACE_TRANSACTION_VISIBILITY_HIDE;
    ASurfaceTransaction_setVisibility(tx, sc, vis);
}

static int fv_ndk_tx_apply(void *ctx, ASurfaceTransaction *tx) {
    (void)ctx;
    ASurfaceTransaction_apply(tx);
    return 0;
}

extern "C" fv_surface_tx_ops_t fv_surface_tx_get_default_ops(void) {
    fv_surface_tx_ops_t ops;
    ops.ctx = nullptr;
    ops.create = fv_ndk_tx_create;
    ops.delete_tx = fv_ndk_tx_delete;
    ops.set_buffer = fv_ndk_tx_set_buffer;
    ops.set_geometry = fv_ndk_tx_set_geometry;
    ops.set_z_order = fv_ndk_tx_set_z_order;
    ops.set_visibility = fv_ndk_tx_set_visibility;
    ops.apply = fv_ndk_tx_apply;
    return ops;
}

#endif /* __ANDROID__ */
