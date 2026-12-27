#pragma once

#include <algorithm>
#include <cstdint>

// 1x 播放。分段完成时更新候选起播时刻，时间零点为预处理开始。-1 表示还在采样。
class PreparationClock {
public:
    PreparationClock(int64_t duration, int64_t period) : duration_us(duration), period_us(period) {}

    int64_t on_ready(int64_t through, int64_t now) {
        if (deadline >= 0 && deadline <= now) return deadline;
        if (duration_us > 0 && through >= duration_us - 1) return deadline = now;
        if (last_ready == 0 || duration_us <= 0) {
            last_ready = now;
            return -1;
        }

        // 略过带模型加载的首段。以最近三段最慢耗时加 10% 预测，给解码预留 150ms。
        recent[next++ % 3] = now - last_ready;
        last_ready = now;
        const int64_t cost = *std::max_element(recent, recent + 3) * 11 / 10;
        const int64_t remaining = duration_us - through;
        const int64_t full = remaining / period_us;
        const int64_t tail = remaining % period_us;
        int64_t wait = 0;
        // 完整段的预计就绪时间减去其播放起点为等差数列，只需检查首尾。
        if (full) {
            const int64_t last = cost * full - (full - 1) * period_us;
            wait = std::max(cost, last) + 150000 - through;
        }
        if (tail) {
            const int64_t tail_ready = cost * full + cost * tail / period_us;
            wait = std::max(wait, tail_ready + 150000 - through - full * period_us);
        }
        return deadline = now + std::max<int64_t>(wait, 0);
    }

private:
    int64_t duration_us, period_us;
    int64_t last_ready = 0, deadline = -1;
    int64_t recent[3]{};
    int next = 0;
};
