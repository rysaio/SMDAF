#include "rife_predictor.h"
#include <android/log.h>
#include <jni.h>
#include <onnxruntime_cxx_api.h>
#include <algorithm>
#include <cstdlib>
#include <cstring>
#include <stdexcept>
#include <string>

namespace {
constexpr int modelWidth = 1280, modelHeight = 768, plane = modelWidth * modelHeight;
constexpr char provider[] = "QNNExecutionProvider";

Ort::Session openSession(const std::string& directory, const std::string& libraries)
{
    static Ort::Env environment = [&] {
        setenv("ADSP_LIBRARY_PATH", directory.c_str(), 1);
        Ort::Env runtime(ORT_LOGGING_LEVEL_WARNING, "RifeQnn");
        runtime.RegisterExecutionProviderLibrary(provider, libraries + "/libonnxruntime_providers_qnn.so");
        return runtime;
    }();
    auto devices = environment.GetEpDevices();
    auto device = std::find_if(devices.begin(), devices.end(), [](const auto& candidate) {
        return !strcmp(candidate.EpName(), provider) && candidate.Device().Type() == OrtHardwareDeviceType_NPU;
    });
    if (device == devices.end()) throw std::runtime_error("QNN NPU unavailable");

    Ort::SessionOptions options;
    options.SetIntraOpNumThreads(1);
    options.AddConfigEntry("session.disable_cpu_ep_fallback", "1");
    options.AppendExecutionProvider_V2(environment, {*device}, {
        {"backend_path", libraries + "/libQnnHtp.so"},
        {"htp_performance_mode", "sustained_high_performance"},
        {"enable_htp_fp16_precision", "1"}, {"offload_graph_io_quantization", "0"},
    });
    return Ort::Session(environment, (directory + "/model.onnx").c_str(), options);
}

Ort::Value tensor(int channels)
{
    const int64_t shape[] = {1, channels, modelHeight, modelWidth};
    Ort::AllocatorWithDefaultOptions allocator;
    auto value = Ort::Value::CreateTensor<float>(allocator, shape, 4);
    std::fill_n(value.GetTensorMutableData<float>(), channels * plane, 0.f);
    return value;
}

void pack(const uint8_t *rgb, int width, int height, float *values)
{
    for (int row = 0; row < height; ++row) {
        float *red = values + row * modelWidth;
        for (int col = 0; col < width; ++col) {
            red[col] = *rgb++ * (1.f / 255.f);
            red[plane + col] = *rgb++ * (1.f / 255.f);
            red[2 * plane + col] = *rgb++ * (1.f / 255.f);
        }
    }
}

void unpack(const float *values, int width, int height, uint8_t *rgb)
{
    for (int row = 0; row < height; ++row) {
        const float *red = values + row * modelWidth;
        for (int col = 0; col < width; ++col) {
            for (int channel = 0; channel < 3; ++channel) {
                float value = red[channel * plane + col];
                *rgb++ = static_cast<uint8_t>(std::clamp(value * 255.f + .5f, 0.f, 255.f));
            }
        }
    }
}

class QnnPredictor final : public RifePredictor {
    Ort::Session session;
    Ort::Value inputs[3] = {tensor(3), tensor(3), tensor(1)};
    Ort::Value result = tensor(3);
    int64_t lastPair = -2;
    float lastTime = -1;

public:
    QnnPredictor(const std::string& directory, const std::string& libraries)
        : session(openSession(directory, libraries)) {}

    bool interpolate(const uint8_t *first, const uint8_t *second, int width, int height,
                     float timestep, uint8_t *output, int64_t pairId) override
    {
        if (width > modelWidth || height > modelHeight) return false;
        try {
            if (lastPair != pairId) {
                if (lastPair + 1 == pairId) std::swap(inputs[0], inputs[1]);
                else pack(first, width, height, inputs[0].GetTensorMutableData<float>());
                pack(second, width, height, inputs[1].GetTensorMutableData<float>());
                lastPair = pairId;
            }
            if (lastTime != timestep) {
                std::fill_n(inputs[2].GetTensorMutableData<float>(), plane, timestep);
                lastTime = timestep;
            }
            const char *names[] = {"in0", "in1", "in2"};
            const char *outputs[] = {"out0"};
            session.Run(Ort::RunOptions{nullptr}, names, inputs, 3, outputs, &result, 1);
            unpack(result.GetTensorData<float>(), width, height, output);
            return true;
        } catch (const Ort::Exception& error) {
            __android_log_print(ANDROID_LOG_ERROR, "RifeQnn", "Run: %s", error.what());
            return false;
        }
    }
};
}

extern "C" JNIEXPORT jlong JNICALL Java_com_smdaf_app_vfi_qnn_QnnRife_create(
    JNIEnv *env, jobject, jstring directory, jstring libraries)
{
    auto path = [env](jstring value) {
        const char *chars = env->GetStringUTFChars(value, nullptr);
        std::string result(chars);
        env->ReleaseStringUTFChars(value, chars);
        return result;
    };
    try {
        RifePredictor *predictor = new QnnPredictor(path(directory), path(libraries));
        return reinterpret_cast<jlong>(predictor);
    } catch (const std::exception& error) {
        __android_log_print(ANDROID_LOG_ERROR, "RifeQnn", "Init: %s", error.what());
        return 0;
    }
}
