#include "rife_v4.h"
#include "rife.h"
#include "rife_motion.h"
#include <pipelinecache.h>
#include <cstdlib>
#include <cstring>
#include <memory>
#include <string>

struct RifeV4 {
    std::unique_ptr<ncnn::PipelineCache> pipelines;
    std::string pendingCache;
    RIFE network;
    MotionLayout layout;
    std::unique_ptr<RifeMotion> motion;

    RifeV4(int gpu, MotionLayout graph)
        : network(gpu, false, false, false, 3, false, true, graph.padding), layout(graph) {}
};

RifeV4 *rife_open(const char *directory, const char *model, int gpu)
{
    // 固定模型中最终双向位移和 sigmoid 后遮罩的输出名。
    MotionLayout layout;
    if (!strcmp(model, "4.25")) layout = {64, "460", "464"};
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
        const std::string path = std::string(directory) + "/vulkan.cache";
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

RifeV4 *rife_open_video(const char *directory, const char *model, int divisor)
{
    std::unique_ptr<RifeV4> engine(rife_open(directory, model, 0));
    if (!engine || rife_enable_guided(engine.get(), divisor)) return nullptr;
    return engine.release();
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
