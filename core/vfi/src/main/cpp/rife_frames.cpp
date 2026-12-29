// Android 离线预处理，按显示顺序解码，逐对送入 RIFE 并在独立线程编码。
#include "rife_v4.h"
#include "rife_frames.h"
#include "rife_predictor.h"
#include "segment_writer.h"
#ifdef __ANDROID__
#include <android/log.h>
#endif
extern "C" {
#include "h264_file.h"
#include <libavutil/imgutils.h>
#include <libavutil/time.h>
#include <libswscale/swscale.h>
}
#include <cstdio>
#include <cmath>
#include <cstdlib>
#include <cstring>
#include <memory>
#include <unistd.h>
#include <vector>

using Pixels = std::vector<unsigned char>;

struct Sequence {
    std::unique_ptr<RifeV4, decltype(&rife_close)> engine;
    FILE *out;
    int64_t epoch;
    const char *output = nullptr;
    const char *directory = nullptr, *model = nullptr;
    int divisor = 0;
    RifePredictor *predictor = nullptr;
    bool software_encoder = false;
    std::unique_ptr<SegmentWriter> cache;
    OutputCadence cadence;
    int width = 0, height = 0;
    int64_t start = 0, previous_pts = 0, index = 0;
    Pixels previous, current, result;
    int64_t last_inferred = -1, pair_id = 0;

    int committed_frames() const { return cache ? (int)cache->committed_frames() : 0; }

    void resize(int w, int h) {
        width = w;
        height = h;
        size_t bytes = (size_t)w * h * 3;
        previous.resize(bytes);
        current.resize(bytes);
        result.resize(bytes);
    }

    int emit(int64_t pts, float t, const RifeProgress *progress = nullptr, int64_t duration_us = 0) {
        int64_t begin = av_gettime_relative();
        if (t > 0 && t < 1) {
            if (predictor) {
                if (!rife_hold_frame(previous.data(), current.data(), width, height, result.data()) &&
                    !predictor->interpolate(previous.data(), current.data(), width, height, t, result.data(), pair_id)) {
#ifdef __ANDROID__
                    __android_log_print(ANDROID_LOG_WARN, "RifeVfi", "qnn interpolate failed frames=%lld committed=%d",
                                        (long long)index, committed_frames());
#endif
                    return RIFE_ERR_INFERENCE;
                }
            } else {
                if (!engine) {
                    if (progress && *progress &&
                        !(*progress)(pts - start, duration_us, (int)index, committed_frames(), RIFE_STAGE_MODEL_INIT))
                        return AVERROR_EXIT;
                    int64_t initStart = av_gettime_relative();
                    engine.reset(rife_open_video(directory, model, divisor, previous.data(), current.data(), width, height));
                    if (!engine) {
#ifdef __ANDROID__
                        __android_log_print(ANDROID_LOG_WARN, "RifeVfi", "vulkan model=%s %dx%d open failed",
                                            model ? model : "", width, height);
#endif
                        return RIFE_ERR_MODEL_INIT;
                    }
#ifdef __ANDROID__
                    __android_log_print(ANDROID_LOG_INFO, "RifeVfi", "vulkan model=%s %dx%d init=%lldms",
                                        model ? model : "", width, height,
                                        (long long)((av_gettime_relative() - initStart) / 1000));
#endif
                    if (progress && *progress &&
                        !(*progress)(pts - start, duration_us, (int)index, committed_frames(), RIFE_STAGE_INFERENCING))
                        return AVERROR_EXIT;
                }
                if (rife_step(engine.get(), previous.data(), current.data(), width, height, t, result.data(),
                              pair_id && last_inferred == pair_id - 1)) {
#ifdef __ANDROID__
                    __android_log_print(ANDROID_LOG_WARN, "RifeVfi", "vulkan step failed frames=%lld committed=%d",
                                        (long long)index, committed_frames());
#endif
                    return RIFE_ERR_INFERENCE;
                }
            }
            last_inferred = pair_id;
        }
        int64_t elapsed = av_gettime_relative() - begin;
        Pixels& rgb = t == 0 ? previous : t == 1 ? current : result;
        if (cache) {
            int ret = cache->append(rgb, pts - start, t > 0 && t < 1);
            if (ret < 0) return ret;
        } else if (fwrite(rgb.data(), 1, rgb.size(), out) != rgb.size()) return AVERROR(EIO);
        if (!output) printf("%" PRId64 ",%d,%d,%.7f,%" PRId64 ",%" PRId64 "\n",
               pts, width, height, t, elapsed, av_gettime_relative() - begin - elapsed);
        return 0;
    }
};

struct Video {
    Sequence& sequence;
    int requested;
    bool parallel;
    const RifeProgress& progress;
    VideoTiming timing{};
    SwsContext *converter = sws_alloc_context();
    AVFrame *rgb = av_frame_alloc();
    ~Video() {
        av_frame_free(&rgb);
        sws_free_context(&converter);
    }
};

static int accept_frame(AVFrame *frame, void *opaque)
{
    auto& video = *static_cast<Video *>(opaque);
    auto& s = video.sequence;
    if (frame->pts == AV_NOPTS_VALUE) return AVERROR_INVALIDDATA;
    if (frame->color_trc == AVCOL_TRC_SMPTE2084 || frame->color_trc == AVCOL_TRC_ARIB_STD_B67)
        return AVERROR(ENOSYS);
    if (!s.width) {
        s.resize(frame->width, frame->height);
        s.start = frame->pts;
        auto rate = video.timing.frame_rate;
        s.cadence = OutputCadence::select(rate.num, rate.den, video.requested);
        s.cadence.setSourceTick(video.timing.tick_us);
        if (!s.out)
            s.cache = std::make_unique<SegmentWriter>(s.epoch, s.width, s.height,
                                                      s.cadence, video.timing.duration_us, video.parallel,
                                                      s.output, s.software_encoder);
        video.rgb->width = s.width;
        video.rgb->height = s.height;
        video.rgb->format = AV_PIX_FMT_RGB24;
        video.rgb->color_range = AVCOL_RANGE_JPEG;
        video.rgb->colorspace = AVCOL_SPC_RGB;
        if (s.output) {
            if (access((std::string(s.output) + ".tail").c_str(), F_OK) == 0) return AVERROR_EOF;
            s.index = s.cache->resume_frame();
            if (s.cadence.timestamp(s.index) > AV_TIME_BASE) {
                video.timing.resume_us = s.start + s.cadence.timestamp(s.index) - AV_TIME_BASE;
                s.previous_pts = AV_NOPTS_VALUE;
                return 0;
            }
        }
    } else if (frame->width != s.width || frame->height != s.height || frame->pts <= s.previous_pts) {
        return AVERROR_INVALIDDATA;
    }
    if (s.previous_pts == AV_NOPTS_VALUE && frame->pts > s.start + s.cadence.timestamp(s.index))
        return AVERROR_INVALIDDATA;
    const int stage = (s.predictor || s.engine) ? RIFE_STAGE_INFERENCING : RIFE_STAGE_MODEL_INIT;
    if (video.progress &&
        !video.progress(s.cadence.timestamp(s.index), video.timing.duration_us, (int)s.index, s.committed_frames(), stage))
        return AVERROR_EXIT;
    int ret = sws_scale_frame(video.converter, video.rgb, frame);
    if (ret < 0) return ret;
    ret = av_image_copy_to_buffer(s.current.data(), s.current.size(), video.rgb->data,
                                  video.rgb->linesize, AV_PIX_FMT_RGB24, s.width, s.height, 1);
    if (ret < 0) return ret;

    for (;;) {
        int64_t pts = s.start + s.cadence.timestamp(s.index);
        float t = s.cadence.blend(pts, s.previous_pts, frame->pts);
        if (t < 0) break;
        ret = s.emit(pts, t, &video.progress, video.timing.duration_us);
        if (ret < 0) return ret;
        ++s.index;
    }
    s.previous_pts = frame->pts;
    s.previous.swap(s.current);
    ++s.pair_id;
    return 0;
}

static int process_video(Sequence& s, const char *input, int fps, bool parallel,
                         const RifeProgress& progress)
{
    Video video{s, fps, parallel, progress};
    int ret = read_h264(input, false, false, accept_frame, &video, &video.timing);
    auto suspend_work = [&]() {
        int status = s.cache->finish();
        if (!status) status = s.cache->checkpoint();
        return status ? status : AVERROR_EXIT;
    };
    if (ret == AVERROR_EXIT && s.output && s.cache) return suspend_work();
    if (ret == AVERROR_EOF && s.output && s.cache) {
        ret = s.cache->finish();
        return ret ? ret : s.cache->assemble(-1, progress);
    }
    if (ret || s.out) return ret;
    if (!s.index) return AVERROR_INVALIDDATA;
    while (s.cadence.timestamp(s.index) < video.timing.duration_us - s.cadence.tolerance_us) {
        if (progress &&
            !progress(s.cadence.timestamp(s.index), video.timing.duration_us, (int)s.index, s.committed_frames(), RIFE_STAGE_INFERENCING))
            return suspend_work();
        ret = s.emit(s.start + s.cadence.timestamp(s.index++), 0);
        if (ret) return ret;
    }
    if (progress && !progress(-1, 0, (int)s.index, s.committed_frames(), RIFE_STAGE_ASSEMBLING)) return suspend_work();
    ret = s.cache->finish();
    if (ret || !s.output) return ret;
    return s.cache->assemble(s.index, progress);
}

int prepare_video(const char *input, const char *output, const char *dir, const char *model,
                  int divisor, RifePredictor *predictor, const RifeProgress& progress,
                  bool software_encoder)
{
    Sequence sequence{{nullptr, rife_close}, nullptr, av_gettime_relative(), output, dir, model, divisor, predictor, software_encoder};
    const int result = process_video(sequence, input, 0, true, progress);
    return result == AVERROR_EXIT ? 1 : result;
}

#ifdef VFI_PROBE
static int pair(Sequence& s, int argc, char **argv)
{
    s.resize(atoi(argv[4]), atoi(argv[5]));
    FILE *input = fopen("input", "rb");
    if (!input) return AVERROR(errno);
    size_t size = s.current.size();
    bool ok = fread(s.previous.data(), 1, size, input) == size &&
              fread(s.current.data(), 1, size, input) == size && fgetc(input) == EOF;
    fclose(input);
    if (!ok) return AVERROR_INVALIDDATA;
    for (int i = 6; i < argc; ++i) {
        float t = atof(argv[i]);
        if (!(t > 0 && t < 1)) return AVERROR(EINVAL);
        int ret = s.emit(llround(t * AV_TIME_BASE), t);
        if (ret < 0) return ret;
    }
    return 0;
}

int main(int argc, char **argv)
{
    if (argc < 6) return 2;
    const int64_t epoch = av_gettime_relative();
    bool serial = !strcmp(argv[3], "cache-serial");
    bool prepare = serial || !strcmp(argv[3], "cache");
    int divisor = atoi(argv[--argc]);
    const char *model = strrchr(argv[1], '/');
    RifeV4 *engine = rife_open(argv[1], model ? model + 1 : argv[1], atoi(argv[2]));
    if (!engine) {
        fprintf(stderr, "RIFE %s initialization failed (GPU %s)\n", argv[1], argv[2]);
        return 1;
    }
    if (divisor && rife_enable_guided(engine, divisor)) {
        fprintf(stderr, "Vulkan motion setup failed\n");
        rife_close(engine);
        return 1;
    }
    Sequence s{{engine, rife_close}, prepare ? nullptr : fopen("frames.rgb", "wb"), epoch};
    if (!prepare && !s.out) return 1;
    puts("pts_us,width,height,t,inference_us,output_us");
    int ret;
    if (prepare || !strcmp(argv[3], "video")) {
        ret = process_video(s, "input", atoi(argv[4]), !serial, {});
    } else {
        ret = pair(s, argc, argv);
    }
    if (s.out && fclose(s.out)) ret = AVERROR(EIO);
    if (ret < 0) {
        char error[AV_ERROR_MAX_STRING_SIZE];
        av_strerror(ret, error, sizeof(error));
        fprintf(stderr, "RIFE: %s\n", error);
        return 1;
    }
    return 0;
}
#endif
