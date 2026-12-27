#pragma once
#include <functional>

using RifeProgress = std::function<bool(int)>;
int prepare_video(const char *input, const char *output, const char *dir, const RifeProgress& progress);
