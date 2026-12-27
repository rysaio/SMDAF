#pragma once

#include <stdbool.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#include <libavutil/frame.h>

typedef struct H264Decoder H264Decoder;

// 输入为 avcC 配置和长度前缀样本，或 Annex B 配置和样本。时间单位均为微秒。
int h264_open(H264Decoder **out, const uint8_t *config, int size, bool export_mvs);
void h264_close(H264Decoder **decoder);

// 按解码顺序提交完整访问单元。返回 AVERROR(EAGAIN) 时先取帧再重试。传 NULL 排出尾帧。
int h264_send(H264Decoder *decoder, const uint8_t *data, int size, int64_t pts_us);

// 调用方持有输出 AVFrame，按显示顺序取到 EAGAIN 或 EOF。可选运动矢量随帧保存。
int h264_receive(H264Decoder *decoder, AVFrame *frame);
void h264_reset(H264Decoder *decoder);

#ifdef __cplusplus
}
#endif
