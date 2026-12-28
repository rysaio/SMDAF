#include "rife_v4.h"
#include "rife.h"
#include "rife_motion.h"
#include <pipelinecache.h>
#include <algorithm>
#include <array>
#include <chrono>
#include <cstdio>
#include <cstring>
#include <memory>
#include <cstdlib>
#include <string>
#include <vector>

struct RifeV4 {
    std::unique_ptr<ncnn::PipelineCache> pipelines;
    std::string pendingCache;
    RIFE network;
    MotionLayout layout;
    std::unique_ptr<RifeMotion> motion;

    RifeV4(int gpu, MotionLayout graph)
        : network(gpu, false, false, false, 3, false, true, graph.padding), layout(graph) {}
};

// 4.6 末级的八层 64 通道卷积。ncnn 的第 6 位仅禁用这些层的 Winograd。
static void use_tail_gemm(ncnn::Net& net)
{
    for (auto *layer : net.mutable_layers()) {
        const auto& name = layer->name;
        if (name.size() == 7 && name.compare(0, 6, "conv_5") == 0 && name[6] >= '2' && name[6] <= '9')
            layer->featmask |= 1 << 6;
    }
}

static RifeV4 *open_model(const char *directory, const char *model, int gpu, bool gemm)
{
    // 固定模型中最终双向位移和 sigmoid 后遮罩的输出名。
    MotionLayout layout;
    if (!strcmp(model, "4.6")) layout = {32, "327", "332"};
    else if (!strcmp(model, "4.25")) layout = {64, "460", "464"};
    else if (!strcmp(model, "4.25-lite")) layout = {128, "714", "727"};
    else return nullptr;

    if (gpu >= 0 && gpu >= ncnn::get_gpu_count()) return nullptr;
    auto *engine = new RifeV4(gpu, layout);
    if (gpu >= 0) {
        auto *device = ncnn::get_gpu_device(gpu);
        auto& opt = engine->network.motion_network().opt;
        // Adreno 840 在创建协作矩阵管线时会卡在 load_model。
        if (device->info.vendor_id() == 0x5143 && std::strstr(device->info.device_name(), "840"))
            opt.use_cooperative_matrix = false;
        if (gemm) engine->network.configure_flownet = use_tail_gemm;
        const std::string path = std::string(directory) + (gemm ? "/vulkan-gemm.cache" : "/vulkan.cache");
        engine->pipelines = std::make_unique<ncnn::PipelineCache>(device);
        if (engine->pipelines->load_cache(path.c_str()) != 0) engine->pendingCache = path;
        opt.pipeline_cache = engine->pipelines.get();
    }
    if (engine->network.load(directory)) {
        delete engine;
        return nullptr;
    }
    return engine;
}

RifeV4 *rife_open(const char *directory, const char *model, int gpu)
{
    return open_model(directory, model, gpu, false);
}

int rife_enable_guided(RifeV4 *engine, int divisor)
{
    auto& net = engine->network.motion_network();
    if (!net.opt.use_vulkan_compute || divisor < 1 || divisor > 4) return -1;
    auto motion = std::make_unique<RifeMotion>(net, engine->layout, divisor);
    if (motion->init()) return -1;
    engine->motion = std::move(motion);
    return 0;
}

void rife_close(RifeV4 *engine)
{
    if (!engine->pendingCache.empty())
        engine->pipelines->save_cache(engine->pendingCache.c_str());
    delete engine;
}

// 同一帧对交替测量，两条路径分别预热。结果接近时保留 ncnn 默认卷积。
static bool faster_tail(RifeMotion& normal, RifeMotion& gemm, const unsigned char *a,
                        const unsigned char *b, int w, int h)
{
    using namespace std::chrono;
    const size_t bytes = (size_t)w * h * 3;
    std::vector<unsigned char> image[2] = {std::vector<unsigned char>(bytes), std::vector<unsigned char>(bytes)};
    std::array<int64_t, 4> times[2];
    int wins = 0;
    for (int round = -1; round < 4; ++round) {
        const bool reverse = (round + 1) % 2;
        for (int j = 0; j < 2; ++j) {
            int i = j ^ reverse;
            auto start = steady_clock::now();
            if ((i ? gemm : normal).interpolate(reverse ? b : a, reverse ? a : b, w, h, .5f,
                                                image[i].data(), round >= 0)) return false;
            if (round >= 0)
                times[i][round] = duration_cast<microseconds>(steady_clock::now() - start).count();
        }
        if (round < 0) {
            int64_t error = 0;
            size_t outliers = 0;
            for (size_t i = 0; i < bytes; ++i) {
                int delta = std::abs(image[0][i] - image[1][i]);
                error += delta;
                outliers += delta > 8;
            }
            if (error > (int64_t)bytes || outliers > bytes / 100) return false;
        } else if (times[1][round] < times[0][round]) {
            ++wins;
        }
    }
    for (auto& t : times) std::sort(t.begin(), t.end());
    const auto base = times[0][1] + times[0][2];
    const auto trial = times[1][1] + times[1][2];
    const bool selected = wins >= 3 && trial * 100 <= base * 95;
    fprintf(stderr, "RIFE %dx%d: default=%lldus GEMM=%lldus selected=%s\n", w, h,
            (long long)base / 2, (long long)trial / 2, selected ? "GEMM" : "default");
    return selected;
}

RifeV4 *rife_open_video(const char *directory, const char *model, int divisor,
                        const unsigned char *first, const unsigned char *second, int width, int height)
{
    auto open = [&](bool gemm) {
        // 仅在正式任务结束后保存胜出路径的 Vulkan 缓存。
        std::unique_ptr<RifeV4> engine(open_model(directory, model, 0, gemm));
        if (engine && rife_enable_guided(engine.get(), divisor)) engine.reset();
        return engine;
    };
    if (!ncnn::get_gpu_count()) return nullptr;
    const auto& gpu = ncnn::get_gpu_device(0)->info;
    if (gpu.vendor_id() != 0x5143 || strcmp(model, "4.6")) return open(false).release();

    const std::string profile = std::string(directory) + "/adreno-" NCNN_VERSION_STRING "-" +
        std::to_string(gpu.device_id()) + "-" + std::to_string(gpu.driver_version()) + "-" +
        std::to_string(width) + "x" + std::to_string(height) + "-" + std::to_string(divisor);
    if (FILE *file = fopen(profile.c_str(), "rb")) {
        int choice = fgetc(file);
        fclose(file);
        if (choice == '0') return open(false).release();
        if (choice == '1') {
            auto cached = open(true);
            if (cached) return cached.release();
        }
    }

    auto normal = open(false);
    if (!normal) return nullptr;
    auto gemm = open(true);
    const bool selected = gemm && faster_tail(*normal->motion, *gemm->motion, first, second, width, height);
    (selected ? gemm : normal)->motion->reset();
    if (FILE *file = fopen(profile.c_str(), "wb")) {
        fputc(selected ? '1' : '0', file);
        fclose(file);
    }
    return selected ? gemm.release() : normal.release();
}

int rife_interpolate(RifeV4 *engine, const unsigned char *first, const unsigned char *second,
                     int width, int height, float t, unsigned char *output)
{
    return rife_step(engine, first, second, width, height, t, output, 0);
}

// 仅在大范围像素变化且颜色分布明显不同的硬切处保留前帧。
static bool scene_cut(const unsigned char *a, const unsigned char *b, int w, int h)
{
    int histogram[512]{};
    int pixels = 0, changed = 0;
    auto bin = [](const unsigned char *p) {
        return (p[0] >> 5) * 64 + (p[1] >> 5) * 8 + (p[2] >> 5);
    };
    for (int y = 0; y < h; y += 9) {
        for (int x = 0; x < w; x += 11) {
            int i = (y * w + x) * 3;
            ++histogram[bin(a + i)];
            --histogram[bin(b + i)];
            int diff = 0;
            for (int c = 0; c < 3; ++c) diff += std::abs(a[i+c] - b[i+c]);
            changed += diff > 105;
            ++pixels;
        }
    }
    int distance = 0;
    for (int n : histogram) distance += std::abs(n);
    return changed > pixels * 0.7 && distance > pixels * 1.3;
}

int rife_hold_frame(const unsigned char *first, const unsigned char *second,
                    int width, int height, unsigned char *output)
{
    const size_t bytes = (size_t)width * height * 3;
    if (!scene_cut(first, second, width, height) && memcmp(first, second, bytes)) return 0;
    memcpy(output, first, bytes);
    return 1;
}

int rife_step(RifeV4 *engine, const unsigned char *first, const unsigned char *second,
              int width, int height, float t, unsigned char *output, int adjacent)
{
    if (!(t > 0 && t < 1)) return -1;
    if (rife_hold_frame(first, second, width, height, output)) {
        if (engine->motion) engine->motion->reset();
        return 0;
    }
    if (engine->motion)
        return engine->motion->interpolate(first, second, width, height, t, output, adjacent);
    ncnn::Mat a(width, height, const_cast<unsigned char *>(first), 3u, 1);
    ncnn::Mat b(width, height, const_cast<unsigned char *>(second), 3u, 1);
    ncnn::Mat result(width, height, output, 3u, 1);
    return engine->network.process(a, b, t, result);
}
