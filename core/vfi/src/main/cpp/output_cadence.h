#pragma once

#include <algorithm>
#include <cstdint>

// 每段使用整数帧数，24000/1001 片源每 48 帧覆盖 1001 ms。
struct OutputCadence {
    int frames = 60;
    int64_t period_us = 1000000;
    int64_t tolerance_us = 1;

    static OutputCadence select(int num, int den, int requested) {
        if (requested) return {requested, 1000000};
        if (den > 0 && num == 24LL * den) return {48, 1000000};
        if (den > 0 && num * 1001LL == 24000LL * den) return {48, 1001000};
        if (den > 0 && num == 25LL * den) return {50, 1000000};
        if (den > 0 && num * 1001LL == 30000LL * den) return {60, 1001000};
        return {};
    }

    // 片源的一个时基刻度内复用原帧，最多容忍 1 ms，输出时间线保持不变。
    void setSourceTick(int64_t tick_us) {
        tolerance_us = std::clamp<int64_t>(tick_us, 1, 1000);
    }

    int64_t timestamp(int64_t index) const {
        return (index * period_us + frames / 2) / frames;
    }

    float blend(int64_t pts, int64_t previous, int64_t current) const {
        if (pts > current + tolerance_us) return -1.f;
        if (pts >= current - tolerance_us) return 1.f;
        return float(pts - previous) / float(current - previous);
    }
};
