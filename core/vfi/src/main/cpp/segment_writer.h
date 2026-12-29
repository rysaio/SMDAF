#pragma once
#include "preparation_clock.h"
#include "output_cadence.h"
#include "rife_frames.h"

#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <media/NdkMediaCodec.h>
#include <media/NdkMediaMuxer.h>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

struct SwsContext;
struct AVFrame;

// 每段从关键帧开始，完成封装后才对读取端可见。
class SegmentWriter {
public:
    static constexpr int64_t COMMIT_INTERVAL_US = 20000000;

    SegmentWriter(int64_t epoch, int width, int height, OutputCadence cadence, int64_t duration,
                  bool parallel, const char *output, bool software_encoder = false);
    ~SegmentWriter();
    int append(std::vector<uint8_t>& rgb, int64_t pts, bool generated);
    int finish();
    int assemble(int64_t frames, const RifeProgress& progress);
    int checkpoint();
    int64_t resume_frame() const { return ends.empty() ? 0 : ends.back(); }
    int64_t committed_frames() const { return committedFrames.load(std::memory_order_acquire); }
    int64_t encoded_frames() const { return encodedFrames.load(std::memory_order_acquire); }
    int segment_frames() const { return cadence.frames * (output ? 60 : 1); }

private:
    void encode();
    int write(const uint8_t *rgb, int64_t pts);
    int open();
    int seal();
    int send(const uint8_t *rgb, int64_t pts);
    int drain(int64_t timeout);
    void close();

    int64_t epoch, start = 0, segmentStartUs = 0;
    const char *output;
    std::string pending;
    std::vector<int64_t> ends;
    std::atomic<int64_t> committedFrames{0}, encodedFrames{0};
    int width, height, count = 0, number = 0;
    bool softwareEncoder = false;
    OutputCadence cadence;
    PreparationClock clock;
    int track = -1, written = 0;
    int stride = 0, sliceHeight = 0;
    AMediaCodec *encoder = nullptr;
    AMediaMuxer *muxer = nullptr;
    SwsContext *converter = nullptr;
    AVFrame *input = nullptr;

    // 单生产者、单编码线程。编码完成前该槽位仍占用，最多持有两张待编码的画面。
    struct Slot {
        std::vector<uint8_t> pixels;
        int64_t pts;
    } queue[2];
    std::mutex mutex;
    std::condition_variable changed;
    int head = 0, used = 0, error = 0;
    bool done = false;
    std::thread worker;
};
