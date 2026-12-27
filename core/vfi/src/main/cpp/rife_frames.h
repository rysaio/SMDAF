#pragma once
#include <cstdint>
#include <functional>

using RifeProgress = std::function<bool(int64_t, int64_t, int)>;
int prepare_video(const char *input, const char *output, const char *dir, const char *model, int divisor, const RifeProgress& progress);
