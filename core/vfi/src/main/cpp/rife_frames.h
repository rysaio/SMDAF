#pragma once
#include <cstdint>
#include <functional>

using RifeProgress = std::function<bool(int64_t, int64_t, int)>;
struct RifePredictor;
int prepare_video(const char *input, const char *output, const char *dir, const char *model,
                  int divisor, RifePredictor *predictor, const RifeProgress& progress);
