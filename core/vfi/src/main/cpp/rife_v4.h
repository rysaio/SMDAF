#pragma once

#ifdef __cplusplus
extern "C" {
#endif

typedef struct RifeV4 RifeV4;

// model 为 4.6、4.25 或 4.25-lite，gpu 为 Vulkan 设备编号，-1 选择 CPU。
RifeV4 *rife_open(const char *directory, const char *model, int gpu);
RifeV4 *rife_open_video(const char *directory, const char *model, int divisor,
                        const unsigned char *first, const unsigned char *second, int width, int height);
// Vulkan 实验模式。只缩小运动预测输入，原图参与最终合成。
int rife_enable_guided(RifeV4 *engine, int divisor);
void rife_close(RifeV4 *engine);
int rife_hold_frame(const unsigned char *first, const unsigned char *second,
                    int width, int height, unsigned char *output);

// 三个缓冲区都是连续 RGB24，调用方持有。每个实例按顺序处理帧对，0 < t < 1。
int rife_interpolate(RifeV4 *engine, const unsigned char *first, const unsigned char *second,
                     int width, int height, float t, unsigned char *output);

// 仅在前次推理的第二张原图成为本次第一张时传入 adjacent=1。
int rife_step(RifeV4 *engine, const unsigned char *first, const unsigned char *second,
              int width, int height, float t, unsigned char *output, int adjacent);

#ifdef __cplusplus
}
#endif
