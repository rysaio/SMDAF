// Standalone ARM64 probe. Video mode runs the same decoder, predictor and segment writer as the app.
#include "rife_frames.h"
#include "rife_predictor.h"
#include "rife_v4.h"
#include <chrono>
#include <cstdio>
#include <dlfcn.h>
#include <fstream>
#include <memory>
#include <string>
#include <vector>

RifePredictor *openQnnRife(const std::string& directory);

static long long now()
{
    using namespace std::chrono;
    return duration_cast<microseconds>(steady_clock::now().time_since_epoch()).count();
}

struct Bench : RifePredictor {
    std::unique_ptr<RifePredictor> engine;
    bool initialize(int w, int h) override {
        auto start = now();
        bool ok = engine->initialize(w, h);
        printf("init,%lld\n", now() - start);
        return ok;
    }
    bool interpolate(const uint8_t *a, const uint8_t *b, int w, int h,
                     float t, uint8_t *output, int64_t pair) override {
        auto start = now();
        bool ok = engine->interpolate(a, b, w, h, t, output, pair);
        auto end = now();
        printf("step,%lld,%lld,%lld\n", (long long)pair, end-start, end);
        return ok;
    }
};

int main(int argc, char **argv) try {
    if (argc != 2 && argc != 5) return 2;
    auto pool = reinterpret_cast<void (*)()>(dlsym(dlopen("libbinder_ndk.so", RTLD_NOW), "ABinderProcess_startThreadPool"));
    if (pool) pool();
    auto start = now();
    Bench run;
    run.engine.reset(openQnnRife(argv[1]));
    if (argc == 2) {
        int status = prepare_video("input", "output.mp4", argv[1], "4.25-qnn", 1, &run,
                                   [](int64_t, int64_t, int, int, int) { return true; }, false);
        printf("done,%d,%lld\n", status, now()-start);
        return status ? 1 : 0;
    }
    int w = atoi(argv[2]), h = atoi(argv[3]);
    float t = atof(argv[4]);
    if (!run.initialize(w, h)) return 1;
    std::ifstream input("input", std::ios::binary);
    std::ofstream output("output.rgb", std::ios::binary);
    size_t bytes = size_t(w) * h * 3;
    std::vector<uint8_t> first(bytes), second(bytes), result(bytes);
    input.read(reinterpret_cast<char *>(first.data()), bytes);
    int pairs = 0;
    while (input.read(reinterpret_cast<char *>(second.data()), bytes)) {
        if (!rife_hold_frame(first.data(), second.data(), w, h, result.data()) &&
            !run.interpolate(first.data(), second.data(), w, h, t, result.data(), pairs)) return 1;
        output.write(reinterpret_cast<char *>(result.data()), bytes);
        first.swap(second);
        ++pairs;
    }
    printf("done,%d,%lld\n", pairs, now()-start);
    return pairs && !input.gcount() && output ? 0 : 1;
} catch (const std::exception& error) {
    fprintf(stderr, "%s\n", error.what());
    return 1;
}
