#include "output_cadence.h"
#include <cassert>
#include <cstdio>

static void double_rate(int fps, int scale, int ticks_per_second)
{
    auto cadence = OutputCadence::select(fps, scale, 0);
    cadence.setSourceTick((1000000 + ticks_per_second - 1) / ticks_per_second);
    int64_t index = 0, previous = 0;
    int originals = 0, generated = 0;
    for (int64_t frame = 0; frame < 300; ++frame) {
        const auto tick = (frame * scale * ticks_per_second + fps / 2) / fps;
        const auto pts = (tick * 1000000 + ticks_per_second / 2) / ticks_per_second;
        for (;;) {
            const float t = cadence.blend(cadence.timestamp(index), previous, pts);
            if (t < 0) break;
            if (t == 1) ++originals;
            else {
                assert(t > .46f && t < .54f);
                ++generated;
            }
            ++index;
        }
        previous = pts;
    }
    assert(originals == 300 && generated == 299);
    printf("%d/%d @ 1/%d: %d original, %d generated\n", fps, scale, ticks_per_second, originals, generated);
}

int main()
{
    double_rate(30, 1, 1000);
    double_rate(30, 1, 16000);
    double_rate(30, 1, 90000);
    double_rate(30000, 1001, 1000);
    double_rate(24, 1, 1000);
    double_rate(24000, 1001, 1000);
    double_rate(25, 1, 1000);
    auto cadence = OutputCadence::select(30, 1, 0);
    cadence.setSourceTick(1000);
    assert(cadence.blend(33333, 0, 66667) > .49f && cadence.blend(33333, 0, 66667) < .51f);
    assert(cadence.blend(33333, 0, 35000) < 1.f);
    assert(cadence.blend(33333, 0, 31000) < 0.f);
}
