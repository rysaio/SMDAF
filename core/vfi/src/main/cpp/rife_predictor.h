#pragma once
#include <cstdint>

struct RifePredictor {
    virtual ~RifePredictor() = default;
    virtual bool initialize(int width, int height) = 0;
    virtual bool interpolate(const uint8_t *first, const uint8_t *second, int width, int height,
                             float timestep, uint8_t *output, int64_t pairId) = 0;
};
