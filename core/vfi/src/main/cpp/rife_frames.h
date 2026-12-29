#pragma once
#include <cstdint>
#include <functional>

constexpr int RIFE_STAGE_MODEL_INIT = 1;
constexpr int RIFE_STAGE_INFERENCING = 2;
constexpr int RIFE_STAGE_ASSEMBLING = 3;

constexpr int RIFE_ERR_INFERENCE = -1001;
constexpr int RIFE_ERR_ENCODER = -1002;
constexpr int RIFE_ERR_MODEL_INIT = -1003;
constexpr int RIFE_ERR_MUXER = -1004;

using RifeProgress = std::function<bool(int64_t, int64_t, int, int, int)>;
struct RifePredictor;
int prepare_video(const char *input, const char *output, const char *dir, const char *model,
                  int divisor, RifePredictor *predictor, const RifeProgress& progress,
                  bool software_encoder = false);
