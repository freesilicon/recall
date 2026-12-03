/* SPDX-License-Identifier: Apache-2.0 */
#ifndef FREEVISION_NDK_MOCK_H
#define FREEVISION_NDK_MOCK_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/* Common status codes shared across freevision modules. */
typedef enum fv_status {
    FV_OK = 0,
    FV_ERR_INVALID_ARG = -1,
    FV_ERR_RC_DRIFT_UNSAFE = -2,
    FV_ERR_STATS_REQUIRED = -3,
    FV_ERR_UNSUPPORTED_CODEC = -4,
    FV_ERR_NV12_SIZE_MISMATCH = -5,
    FV_ERR_BUFFER_TOO_SMALL = -6,
    FV_ERR_UNSUPPORTED_FORMAT = -7,
    FV_ERR_STRIDE_UNALIGNED = -8,
    FV_ERR_INVALID_SCALE = -9,
    FV_ERR_INVALID_USAGE = -10,
    FV_ERR_TX_FAILED = -11,
    FV_ERR_OUT_OF_RANGE = -12
} fv_status_t;

const char *fv_status_str(fv_status_t status);

#ifdef __ANDROID__

#include <android/hardware_buffer.h>
#include <android/rect.h>

struct ASurfaceControl;
typedef struct ASurfaceControl ASurfaceControl;
struct ASurfaceTransaction;
typedef struct ASurfaceTransaction ASurfaceTransaction;

#else /* Host mock definitions for macOS / Linux builds */

enum {
    AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM = 1,
    AHARDWAREBUFFER_FORMAT_R8G8B8X8_UNORM = 2,
    AHARDWAREBUFFER_FORMAT_R8G8B8_UNORM = 3,
    AHARDWAREBUFFER_FORMAT_R5G6B5_UNORM = 4,
    AHARDWAREBUFFER_FORMAT_R16G16B16A16_FLOAT = 0x16,
    AHARDWAREBUFFER_FORMAT_Y8Cb8Cr8_420 = 0x23,
    AHARDWAREBUFFER_FORMAT_R10G10B10A2_UNORM = 0x2b,
    AHARDWAREBUFFER_FORMAT_YCbCr_P010 = 0x36,
    AHARDWAREBUFFER_FORMAT_R8_UNORM = 0x38
};

#define AHARDWAREBUFFER_USAGE_CPU_READ_NEVER     0ULL
#define AHARDWAREBUFFER_USAGE_CPU_READ_RARELY    2ULL
#define AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN     3ULL
#define AHARDWAREBUFFER_USAGE_CPU_WRITE_NEVER    0ULL
#define AHARDWAREBUFFER_USAGE_CPU_WRITE_RARELY   (1ULL << 4)
#define AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN    (3ULL << 4)
#define AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE  (1ULL << 8)
#define AHARDWAREBUFFER_USAGE_GPU_FRAMEBUFFER    (1ULL << 9)
#define AHARDWAREBUFFER_USAGE_COMPOSER_OVERLAY   (1ULL << 11)
#define AHARDWAREBUFFER_USAGE_VIDEO_ENCODE       (1ULL << 16)

#define ASURFACE_TRANSACTION_VISIBILITY_HIDE 0
#define ASURFACE_TRANSACTION_VISIBILITY_SHOW 1

typedef struct ARect {
    int32_t left;
    int32_t top;
    int32_t right;
    int32_t bottom;
} ARect;

typedef struct AHardwareBuffer_Desc {
    uint32_t width;
    uint32_t height;
    uint32_t layers;
    uint32_t format;
    uint64_t usage;
    uint32_t stride;
    uint32_t rfu0;
    uint64_t rfu1;
} AHardwareBuffer_Desc;

typedef struct AHardwareBuffer {
    AHardwareBuffer_Desc desc;
    uint64_t mock_id;
} AHardwareBuffer;

typedef struct ASurfaceControl {
    uint32_t id;
    const char *name;
} ASurfaceControl;

typedef struct ASurfaceTransaction ASurfaceTransaction;

#endif /* __ANDROID__ */

/* Canonical AHardwareBuffer usage masks from Android NDK hardware_buffer.h */
#define FV_AHB_USAGE_ENCODE_ZERO_COPY \
    ((uint64_t)(AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE | AHARDWAREBUFFER_USAGE_VIDEO_ENCODE))

#define FV_AHB_USAGE_OVERLAY_RENDER \
    ((uint64_t)(AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE | \
                AHARDWAREBUFFER_USAGE_GPU_FRAMEBUFFER | \
                AHARDWAREBUFFER_USAGE_COMPOSER_OVERLAY))

/* Canonical visibility values matching ASurfaceTransactionVisibility. */
#define FV_SURFACE_VISIBILITY_HIDE 0
#define FV_SURFACE_VISIBILITY_SHOW 1

/* ASurfaceTransaction ops abstraction (real NDK on Android, mockable on host). */
typedef struct fv_surface_tx_ops {
    void *ctx;
    ASurfaceTransaction *(*create)(void *ctx);
    void (*delete_tx)(void *ctx, ASurfaceTransaction *tx);
    void (*set_buffer)(void *ctx,
                       ASurfaceTransaction *tx,
                       ASurfaceControl *sc,
                       AHardwareBuffer *buffer);
    void (*set_geometry)(void *ctx,
                         ASurfaceTransaction *tx,
                         ASurfaceControl *sc,
                         const ARect *src,
                         const ARect *dst,
                         int32_t transform);
    void (*set_z_order)(void *ctx,
                        ASurfaceTransaction *tx,
                        ASurfaceControl *sc,
                        int32_t z_order);
    void (*set_visibility)(void *ctx,
                           ASurfaceTransaction *tx,
                           ASurfaceControl *sc,
                           int8_t visibility);
    int (*apply)(void *ctx, ASurfaceTransaction *tx);
} fv_surface_tx_ops_t;

#ifndef __ANDROID__

#define FV_MOCK_MAX_TX_OPS 64U

typedef struct fv_mock_tx_record {
    ASurfaceControl *surface;
    AHardwareBuffer *buffer;
    ARect src;
    ARect dst;
    int32_t transform;
    int32_t z_order;
    int8_t visibility;
    bool has_buffer;
    bool has_geometry;
    bool has_z_order;
    bool has_visibility;
} fv_mock_tx_record_t;

typedef struct fv_surface_tx_mock_state {
    uint32_t create_count;
    uint32_t delete_count;
    uint32_t apply_count;
    uint32_t open_tx_count;
    uint32_t recorded_layers;
    int force_apply_fail;
    int force_create_null;
    fv_mock_tx_record_t records[FV_MOCK_MAX_TX_OPS];
} fv_surface_tx_mock_state_t;

void fv_surface_tx_mock_init(fv_surface_tx_mock_state_t *state,
                             fv_surface_tx_ops_t *out_ops);

#endif /* !__ANDROID__ */

fv_surface_tx_ops_t fv_surface_tx_get_default_ops(void);

#ifdef __cplusplus
}
#endif

#endif /* FREEVISION_NDK_MOCK_H */
