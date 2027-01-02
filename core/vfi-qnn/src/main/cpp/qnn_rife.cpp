// RIFE 4.25. HTP runs the head and five flow blocks. Adreno owns sampling and composition.
#include "rife_predictor.h"
#include "adreno.h"
#include "rife.cl.h"
#include <android/log.h>
#include <jni.h>
#include <algorithm>

namespace {
struct Frame {
    cl_mem image{}, edges{}, features{};
};

class QnnPredictor final : public RifePredictor {
    Htp htp;
    Adreno gpu;
    std::string directory;
    cl_kernel consensus, track, gradients, prepare, seed, refine, compose;
    cl_mem input, motion[4];
    Frame frames[2];
    cl_mem raw{}, field{}, staging{};
    int width{}, height{}, cols{}, rows{};
    int64_t lastPair = -2;
    int left = 0;

    void setup(int w, int h)
    {
        const int longSide = std::max(w, h), shortSide = std::min(w, h);
        const bool hd = longSide <= 1280 && shortSide <= 768;
        htp.init(directory, hd ? "1280x768" : "1920x1088");
        width = htp.graphs[0].input.v1.dimensions[2];
        height = htp.graphs[0].input.v1.dimensions[1];
        if (longSide > width || shortSide > height) throw std::runtime_error("Frame size");
        input = gpu.import(htp.input);
        for (int i = 0; i < 4; ++i) motion[i] = gpu.import(htp.motion[i]);
        for (int i = 0; i < 2; ++i)
            frames[i].features = gpu.image(width, height, CL_HALF_FLOAT, gpu.import(htp.features[i]));
        cols = (longSide + 15) / 16 + 1;
        rows = (shortSide + 15) / 16 + 1;
        raw = gpu.image(cols, rows, CL_HALF_FLOAT);
        field = gpu.image(cols, rows, CL_HALF_FLOAT);
        staging = gpu.buffer(w*h*3);
        for (auto& frame : frames) {
            frame.edges = gpu.image(width, height, CL_SNORM_INT8);
            frame.image = gpu.image(width, height, CL_UNORM_INT8);
        }
    }

    void findText(const Frame& a, const Frame& b, float t)
    {
        gpu.launch<8>(track, cols*8, rows*8, a.edges, b.edges, raw, t);
        gpu.launch(consensus, cols, rows, raw, field);
        gpu.flush();
    }

    void encode(const uint8_t *rgb, int w, int h, int slot)
    {
        auto& frame = frames[slot];
        checkCl(gpu.EnqueueWriteBuffer(gpu.queue, staging, CL_FALSE, 0, w*h*3, rgb, 0, nullptr, nullptr), "input");
        gpu.launch(prepare, width, height, staging, frame.image, input, w, h);
        gpu.finish();
        gpu.launch(gradients, width, height, frame.image, frame.edges);
        gpu.flush();
        htp.run(0, slot == 1);
    }

public:
    explicit QnnPredictor(const std::string& path) : directory(path) {}

    bool initialize(int w, int h) override try
    {
        gpu.init(rifeKernels);
        gradients = gpu.kernel("gradients");
        consensus = gpu.kernel("consensus");
        track = gpu.kernel("track");
        prepare = gpu.kernel("prepare");
        seed = gpu.kernel("seed");
        refine = gpu.kernel("refine");
        compose = gpu.kernel("compose");
        setup(w, h);
        return true;
    } catch (const std::exception& error) {
        __android_log_print(ANDROID_LOG_ERROR, "RifeQnn", "Setup: %s", error.what());
        return false;
    }

    bool interpolate(const uint8_t *first, const uint8_t *second, int w, int h,
                     float t, uint8_t *output, int64_t pairId) override
    {
        try {
            if (lastPair != pairId) {
                if (lastPair + 1 == pairId) left = 1-left;
                else encode(first, w, h, left);
                encode(second, w, h, 1-left);
                lastPair = pairId;
            }
            auto& a = frames[left];
            auto& b = frames[1-left];
            gpu.launch(seed, width/16, height/16, a.image, b.image, a.features, b.features, input, t);
            gpu.finish();
            htp.run(1);
            for (int i = 2; i <= 5; ++i) {
                int scale = 1 << (5-i);
                gpu.launch(refine, width/scale, height/scale, a.image, b.image, a.features, b.features,
                           motion[0], motion[1], motion[2], motion[3], motion[i-2], input, scale, t);
                gpu.finish();
                if (i == 5) findText(a, b, t);
                htp.run(i);
            }
            gpu.launch(compose, w, h, a.image, b.image, input, motion[3], field, staging, w, h, t);
            checkCl(gpu.EnqueueReadBuffer(gpu.queue, staging, CL_TRUE, 0, w*h*3, output, 0, nullptr, nullptr), "output");
            return true;
        } catch (const std::exception& error) {
            __android_log_print(ANDROID_LOG_ERROR, "RifeQnn", "Run: %s", error.what());
            return false;
        }
    }
};
}

RifePredictor *openQnnRife(const std::string& directory)
{
    return new QnnPredictor(directory);
}

extern "C" JNIEXPORT jlong JNICALL Java_com_smdaf_app_vfi_qnn_QnnRife_create(
    JNIEnv *env, jobject, jstring directory)
{
    auto *chars = env->GetStringUTFChars(directory, nullptr);
    std::string path(chars);
    env->ReleaseStringUTFChars(directory, chars);
    try {
        return reinterpret_cast<jlong>(openQnnRife(path));
    } catch (const std::exception& error) {
        __android_log_print(ANDROID_LOG_ERROR, "RifeQnn", "Init: %s", error.what());
        return 0;
    }
}
