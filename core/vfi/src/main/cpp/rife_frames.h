#pragma once
#include <cstdint>
#include <functional>

constexpr int RIFE_STAGE_MODEL_INIT = 1;
constexpr int RIFE_STAGE_INFERENCING = 2;
constexpr int RIFE_STAGE_ASSEMBLING = 3;

using RifeProgress = std::function<bool(int64_t, int64_t, int, int, int)>;
struct RifePredictor;
int prepare_video(const char *input, const char *output, const char *dir, const char *model,
                  int divisor, RifePredictor *predictor, const RifeProgress& progress);
