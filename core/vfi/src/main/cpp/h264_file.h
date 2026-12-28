#pragma once

#include <stdbool.h>
#include <libavutil/frame.h>

typedef int (*FrameSink)(AVFrame *frame, void *opaque);
typedef struct {
    int64_t duration_us;
    AVRational frame_rate;
    int64_t tick_us;
    int64_t resume_us;
} VideoTiming;

int read_h264(const char *path, bool mvs, bool reset, FrameSink sink, void *opaque,
              VideoTiming *timing);
