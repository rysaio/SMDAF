#pragma once

#include <net.h>
#include <pipeline.h>

struct MotionLayout {
    int padding;
    const char *flow;
    const char *mask;
};

class RifeMotion {
public:
    RifeMotion(ncnn::Net& net, MotionLayout layout, int divisor);
    ~RifeMotion();
    int init();
    int interpolate(const unsigned char *a, const unsigned char *b, int w, int h,
                    float t, unsigned char *output, bool adjacent);
    void reset() { last.release(); }

private:
    ncnn::Net& net;
    const ncnn::VulkanDevice *device;
    MotionLayout layout;
    int divisor;
    ncnn::Option opt;
    ncnn::Pipeline downsample, compose;
    ncnn::VkMat last;
};
