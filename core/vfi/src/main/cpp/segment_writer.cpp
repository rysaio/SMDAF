#include "segment_writer.h"
#ifdef __ANDROID__
#include <android/log.h>
#endif
extern "C" {
#include <libavutil/frame.h>
#include <libavutil/imgutils.h>
#include <libavutil/time.h>
#include <libswscale/swscale.h>
}
#include <cstdio>
#include <cstring>
#include <dlfcn.h>
#include <fcntl.h>
#include <media/NdkMediaExtractor.h>
#include <memory>
#include <sys/stat.h>
#include <unistd.h>

void SegmentWriter::close()
{
    if (encoder) {
        AMediaCodec_stop(encoder);
        AMediaCodec_delete(encoder);
        encoder = nullptr;
    }
    if (muxer) {
        AMediaMuxer_delete(muxer);
        muxer = nullptr;
    }
    sws_free_context(&converter);
    av_frame_free(&input);
}

SegmentWriter::SegmentWriter(int64_t epoch, int w, int h, OutputCadence rate, int64_t duration,
                             bool parallel, const char *output, bool software_encoder)
    : epoch(epoch), output(output), width(w), height(h), softwareEncoder(software_encoder),
      cadence(rate), clock(duration, rate.period_us)
{
    pending = output ? std::string(output) + ".pending" : "cache/pending";
    if (output) {
        for (;;) {
            const auto part = std::string(output) + "." + std::to_string(number);
            if (access(part.c_str(), F_OK)) break;
            int length = segment_frames();
            if (FILE *cut = fopen((part + ".cut").c_str(), "r")) {
                if (fscanf(cut, "%d", &length) != 1) length = 0;
                fclose(cut);
            }
            ends.push_back(resume_frame() + length);
            ++number;
        }
        committedFrames.store(resume_frame(), std::memory_order_release);
        encodedFrames.store(resume_frame(), std::memory_order_release);
    }
    if (parallel) {
        for (auto& slot : queue) slot.pixels.resize((size_t)w * h * 3);
        worker = std::thread(&SegmentWriter::encode, this);
    }
}

SegmentWriter::~SegmentWriter()
{
    if (worker.joinable()) finish();
    close();
}

int SegmentWriter::open()
{
    count = written = 0;
    track = -1;
    AMediaFormat *format = AMediaFormat_new();
    AMediaFormat_setString(format, AMEDIAFORMAT_KEY_MIME, "video/avc");
    AMediaFormat_setInt32(format, AMEDIAFORMAT_KEY_WIDTH, width);
    AMediaFormat_setInt32(format, AMEDIAFORMAT_KEY_HEIGHT, height);
    AMediaFormat_setFloat(format, AMEDIAFORMAT_KEY_FRAME_RATE,
                          cadence.frames * 1000000.f / cadence.period_us);
    AMediaFormat_setInt32(format, AMEDIAFORMAT_KEY_BIT_RATE, width * height * 8);
    AMediaFormat_setInt32(format, AMEDIAFORMAT_KEY_I_FRAME_INTERVAL, 1);
    constexpr int planar = 19, semiPlanar = 21;
    int color = planar;
    auto tryOpen = [&](const char *codecName) {
        for (int candidate : {planar, semiPlanar}) {
            encoder = codecName
                ? AMediaCodec_createCodecByName(codecName)
                : AMediaCodec_createEncoderByType("video/avc");
            if (!encoder) break;
            AMediaFormat_setInt32(format, AMEDIAFORMAT_KEY_COLOR_FORMAT, candidate);
            if (!AMediaCodec_configure(encoder, format, nullptr, nullptr, AMEDIACODEC_CONFIGURE_FLAG_ENCODE)
                && !AMediaCodec_start(encoder)) {
                color = candidate;
                return true;
            }
            AMediaCodec_delete(encoder);
            encoder = nullptr;
        }
        return false;
    };
    const char *candidates[3];
    if (softwareEncoder) {
        candidates[0] = "c2.android.avc.encoder";
        candidates[1] = "OMX.google.h264.encoder";
        candidates[2] = nullptr;
    } else {
        candidates[0] = nullptr;
        candidates[1] = "c2.android.avc.encoder";
        candidates[2] = "OMX.google.h264.encoder";
    }
    for (const char *name : candidates) {
        if (tryOpen(name)) {
            if (name && !softwareEncoder) {
                softwareEncoder = true;
#ifdef __ANDROID__
                __android_log_print(ANDROID_LOG_WARN, "RifeVfi", "encoder fallback to %s %dx%d",
                                    name, width, height);
#endif
            }
            break;
        }
    }
    AMediaFormat_delete(format);
    if (!encoder) {
#ifdef __ANDROID__
        __android_log_print(ANDROID_LOG_WARN, "RifeVfi", "encoder open failed %dx%d sw=%d",
                            width, height, softwareEncoder ? 1 : 0);
#endif
        return RIFE_ERR_ENCODER;
    }

    stride = width;
    sliceHeight = height;
    // AMediaCodec_getInputFormat is available beginning with Android API 28.
    static auto getInputFormat = reinterpret_cast<AMediaFormat *(*)(AMediaCodec *)>(
        dlsym(RTLD_DEFAULT, "AMediaCodec_getInputFormat"));
    if (getInputFormat) {
        if (auto *actual = getInputFormat(encoder)) {
            int32_t value;
            if (AMediaFormat_getInt32(actual, "stride", &value) && value > 0) stride = value;
            if (AMediaFormat_getInt32(actual, "slice-height", &value) && value > 0) sliceHeight = value;
            if (AMediaFormat_getInt32(actual, AMEDIAFORMAT_KEY_COLOR_FORMAT, &value)
                && (value == planar || value == semiPlanar)) color = value;
            AMediaFormat_delete(actual);
        }
    }
    if (stride < width || sliceHeight < height || (color == semiPlanar && stride % 2))
        return AVERROR(EINVAL);
    input = av_frame_alloc();
    if (!input) return AVERROR(ENOMEM);
    input->format = color == planar ? AV_PIX_FMT_YUV420P : AV_PIX_FMT_NV12;
    input->width = width;
    input->height = height;
    int ret = av_frame_get_buffer(input, 32);
    if (ret < 0) return ret;
    converter = sws_getContext(width, height, AV_PIX_FMT_RGB24, width, height,
                               (AVPixelFormat)input->format, SWS_BILINEAR, nullptr, nullptr, nullptr);
    if (!converter) return AVERROR_EXTERNAL;

    int fd = ::open(pending.c_str(), O_CREAT | O_TRUNC | O_RDWR, 0600);
    if (fd < 0) return AVERROR(errno);
    muxer = AMediaMuxer_new(fd, AMEDIAMUXER_OUTPUT_FORMAT_MPEG_4);
    ::close(fd);
    return muxer ? 0 : RIFE_ERR_MUXER;
}

int SegmentWriter::drain(int64_t timeout)
{
    AMediaCodecBufferInfo info{};
    ssize_t i = AMediaCodec_dequeueOutputBuffer(encoder, &info, timeout);
    if (i == AMEDIACODEC_INFO_OUTPUT_FORMAT_CHANGED) {
        AMediaFormat *format = AMediaCodec_getOutputFormat(encoder);
        track = AMediaMuxer_addTrack(muxer, format);
        AMediaFormat_delete(format);
        return track < 0 || AMediaMuxer_start(muxer) ? RIFE_ERR_MUXER : 0;
    }
    if (i == AMEDIACODEC_INFO_OUTPUT_BUFFERS_CHANGED) return 0;
    if (i == AMEDIACODEC_INFO_TRY_AGAIN_LATER) return AVERROR(EAGAIN);
    if (i < 0) {
#ifdef __ANDROID__
        __android_log_print(ANDROID_LOG_WARN, "RifeVfi",
                            "encoder dequeueOutput failed status=%zd count=%d written=%d sw=%d",
                            i, count, written, softwareEncoder ? 1 : 0);
#endif
        return RIFE_ERR_ENCODER;
    }
    int status = 0;
    if (info.size && !(info.flags & AMEDIACODEC_BUFFER_FLAG_CODEC_CONFIG)) {
        size_t size;
        auto *data = AMediaCodec_getOutputBuffer(encoder, i, &size);
        if (track < 0 || !data || AMediaMuxer_writeSampleData(muxer, track, data, &info))
            status = RIFE_ERR_MUXER;
        else {
            ++written;
            encodedFrames.fetch_add(1, std::memory_order_relaxed);
        }
    }
    AMediaCodec_releaseOutputBuffer(encoder, i, false);
    if (status) return status;
    return (info.flags & AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM) ? AVERROR_EOF : 0;
}

int SegmentWriter::send(const uint8_t *rgb, int64_t pts)
{
    ssize_t i;
    int64_t lastOutput = av_gettime_relative();
    for (;;) {
        int ret;
        while ((ret = drain(0)) == 0) lastOutput = av_gettime_relative();
        if (ret != AVERROR(EAGAIN)) return ret;
        i = AMediaCodec_dequeueInputBuffer(encoder, 10000);
        if (i >= 0) break;
        if (i != AMEDIACODEC_INFO_TRY_AGAIN_LATER) {
#ifdef __ANDROID__
            __android_log_print(ANDROID_LOG_WARN, "RifeVfi",
                                "encoder dequeueInput failed status=%zd count=%d written=%d sw=%d",
                                i, count, written, softwareEncoder ? 1 : 0);
#endif
            return RIFE_ERR_ENCODER;
        }
        if (av_gettime_relative() - lastOutput >= 30000000) {
#ifdef __ANDROID__
            __android_log_print(ANDROID_LOG_WARN, "RifeVfi", "encoder send timeout count=%d written=%d committed=%lld",
                                count, written, (long long)committed_frames());
#endif
            return AVERROR(ETIMEDOUT);
        }
    }
    size_t bytes = 0;
    if (rgb) {
        size_t capacity;
        auto *data = AMediaCodec_getInputBuffer(encoder, i, &capacity);
        const bool planar = input->format == AV_PIX_FMT_YUV420P;
        const int chromaStride = planar ? stride / 2 + stride % 2 : stride;
        const int chromaHeight = height / 2 + height % 2;
        const int chromaSlice = sliceHeight / 2 + sliceHeight % 2;
        const int chromaWidth = width / 2 + width % 2;
        const uint64_t lumaBytes = (uint64_t)stride * sliceHeight;
        const uint64_t chromaBytes = (uint64_t)chromaStride * chromaSlice;
        if (!data || lumaBytes > capacity || chromaBytes > (capacity - lumaBytes) / (planar ? 2 : 1))
            return AVERROR(EINVAL);
        bytes = lumaBytes + chromaBytes * (planar ? 2 : 1);
        int pitch = width * 3;
        if (sws_scale(converter, &rgb, &pitch, 0, height, input->data, input->linesize) != height)
            return AVERROR_EXTERNAL;
        memset(data, 16, lumaBytes);
        memset(data + lumaBytes, 128, bytes - lumaBytes);
        av_image_copy_plane(data, stride, input->data[0], input->linesize[0], width, height);
        av_image_copy_plane(data + lumaBytes, chromaStride, input->data[1], input->linesize[1],
                            chromaWidth * (planar ? 1 : 2), chromaHeight);
        if (planar)
            av_image_copy_plane(data + lumaBytes + chromaBytes, chromaStride, input->data[2],
                                input->linesize[2], chromaWidth, chromaHeight);
    }
    int flags = rgb ? 0 : AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM;
    media_status_t qret = AMediaCodec_queueInputBuffer(encoder, i, 0, bytes, pts, flags);
    if (qret != AMEDIA_OK) {
#ifdef __ANDROID__
        __android_log_print(ANDROID_LOG_WARN, "RifeVfi",
                            "encoder queueInput failed status=%d count=%d written=%d sw=%d",
                            (int)qret, count, written, softwareEncoder ? 1 : 0);
#endif
        return RIFE_ERR_ENCODER;
    }
    return 0;
}

int SegmentWriter::write(const uint8_t *rgb, int64_t pts)
{
    if (!encoder) {
        int ret = open();
        if (ret) return ret;
        start = pts;
        segmentStartUs = av_gettime_relative();
    }
    int ret = send(rgb, pts - start);
    if (ret) return ret;
    ++count;
    const bool full = count == segment_frames();
    const bool interval = output && count >= cadence.frames &&
        av_gettime_relative() - segmentStartUs >= COMMIT_INTERVAL_US;
    if (!full && !interval) return 0;
    ret = seal();
    if (ret) return ret;
    return full ? 0 : checkpoint();
}

int SegmentWriter::append(std::vector<uint8_t>& rgb, int64_t pts, bool generated)
{
    if (!worker.joinable()) return write(rgb.data(), pts);
    std::unique_lock<std::mutex> lock(mutex);
    changed.wait(lock, [&]{ return used < 2 || error; });
    if (error) return error;
    auto& slot = queue[(head + used) % 2];
    if (generated) slot.pixels.swap(rgb);
    else memcpy(slot.pixels.data(), rgb.data(), slot.pixels.size());
    slot.pts = pts;
    ++used;
    changed.notify_one();
    return 0;
}

void SegmentWriter::encode()
{
    std::unique_lock<std::mutex> lock(mutex);
    for (;;) {
        changed.wait(lock, [&]{ return used || done; });
        if (!used) break;
        const auto& slot = queue[head];
        lock.unlock();
        int ret = write(slot.pixels.data(), slot.pts);
        lock.lock();
        head = (head + 1) % 2;
        --used;
        error = ret;
        changed.notify_one();
        if (error) return;
    }
    lock.unlock();
    error = seal();
}

int SegmentWriter::finish()
{
    if (!worker.joinable()) return seal();
    {
        std::lock_guard<std::mutex> lock(mutex);
        done = true;
    }
    changed.notify_one();
    worker.join();
    return error;
}

int SegmentWriter::seal()
{
    if (!encoder) return 0;
    const int64_t duration = cadence.timestamp(count);
    int ret = send(nullptr, duration);
    if (ret < 0) return ret;
    int64_t lastOutput = av_gettime_relative();
    for (;;) {
        ret = drain(100000);
        if (ret == 0) lastOutput = av_gettime_relative();
        else if (ret != AVERROR(EAGAIN)) break;
        else if (av_gettime_relative() - lastOutput >= 30000000) {
#ifdef __ANDROID__
            __android_log_print(ANDROID_LOG_WARN, "RifeVfi", "encoder seal timeout count=%d written=%d committed=%lld",
                                count, written, (long long)committed_frames());
#endif
            return AVERROR(ETIMEDOUT);
        }
    }
    if (ret != AVERROR_EOF || written != count) {
#ifdef __ANDROID__
        __android_log_print(ANDROID_LOG_WARN, "RifeVfi", "encoder seal failed ret=%d count=%d written=%d sw=%d",
                            ret, count, written, softwareEncoder ? 1 : 0);
#endif
        return ret < 0 && ret != AVERROR_EOF ? ret : RIFE_ERR_ENCODER;
    }
    if (AMediaMuxer_stop(muxer)) {
#ifdef __ANDROID__
        __android_log_print(ANDROID_LOG_WARN, "RifeVfi", "muxer stop failed count=%d written=%d", count, written);
#endif
        return RIFE_ERR_MUXER;
    }
    close();
    if (output) {
        if (count < segment_frames()) return 0;
        return checkpoint();
    }
    char name[64];
    snprintf(name, sizeof(name), "cache/%05d.mp4", number++);
    if (rename("cache/pending", name)) return AVERROR(errno);
    FILE *index = fopen("cache/segments.csv", "a");
    if (!index) return AVERROR(errno);
    const int64_t ready = av_gettime_relative() - epoch;
    const int64_t launch = clock.on_ready(start + duration, ready);
    if (number == 1) fputs("segment,start_us,duration_us,ready_us,frames,launch_us\n", index);
    fprintf(index, "%s,%lld,%lld,%lld,%d,%lld\n", name + 6, (long long)start,
            (long long)duration, (long long)ready, count, (long long)launch);
    return fclose(index) ? AVERROR(EIO) : 0;
}

int SegmentWriter::checkpoint()
{
    if (!count) return 0;
    const auto part = std::string(output) + "." + std::to_string(number);
    const auto cut = part + ".cut";
    if (count < segment_frames()) {
        FILE *file = fopen(cut.c_str(), "w");
        if (!file) return AVERROR(errno);
        const int written = fprintf(file, "%d %lld\n", count, (long long)(cadence.timestamp(count) / 1000));
        if (fclose(file) || written < 0) return AVERROR(EIO);
    } else unlink(cut.c_str());
    if (rename(pending.c_str(), part.c_str())) return AVERROR(errno);
    ends.push_back(resume_frame() + count);
    committedFrames.store(ends.back(), std::memory_order_release);
#ifdef __ANDROID__
    __android_log_print(ANDROID_LOG_INFO, "RifeVfi", "checkpoint part=%d frames=%d committed=%lld encoded=%lld",
                        number, count, (long long)ends.back(), (long long)encoded_frames());
#endif
    ++number;
    count = 0;
    return 0;
}

int SegmentWriter::assemble(int64_t frames, const RifeProgress& progress)
{
    const std::string base(output);
    const auto tail = base + ".tail";
    const auto merging = base + ".merging";
    const bool hasTail = frames < 0 || frames > resume_frame();
    if (frames > resume_frame() && rename(pending.c_str(), tail.c_str())) return AVERROR(errno);
    const int parts = number + hasTail;
    auto path = [&](int part) { return part == number ? tail : base + "." + std::to_string(part); };
    if (parts == 1) {
        if (rename(path(0).c_str(), output)) return AVERROR(errno);
        unlink((path(0) + ".cut").c_str());
        return 0;
    }

    int fd = ::open(merging.c_str(), O_CREAT | O_TRUNC | O_RDWR, 0600);
    if (fd < 0) return AVERROR(errno);
    muxer = AMediaMuxer_new(fd, AMEDIAMUXER_OUTPUT_FORMAT_MPEG_4);
    ::close(fd);
    if (!muxer) return RIFE_ERR_MUXER;
    std::vector<uint8_t> sample(size_t(width) * height * 3);
    int64_t index = 0;
    for (int part = 0; part < parts; ++part) {
        std::unique_ptr<AMediaExtractor, decltype(&AMediaExtractor_delete)> reader(
            AMediaExtractor_new(), AMediaExtractor_delete);
        fd = ::open(path(part).c_str(), O_RDONLY);
        if (fd < 0) return AVERROR(errno);
        struct stat info{};
        bool opened = !fstat(fd, &info) && !AMediaExtractor_setDataSourceFd(reader.get(), fd, 0, info.st_size);
        ::close(fd);
        if (!opened || AMediaExtractor_selectTrack(reader.get(), 0)) return AVERROR_INVALIDDATA;
        if (!part) {
            auto *format = AMediaExtractor_getTrackFormat(reader.get(), 0);
            track = AMediaMuxer_addTrack(muxer, format);
            AMediaFormat_delete(format);
            if (track < 0 || AMediaMuxer_start(muxer)) return RIFE_ERR_MUXER;
        }
        do {
            if (index % 30 == 0 && !progress(-1, 0, index, (int)committed_frames(), RIFE_STAGE_ASSEMBLING)) return AVERROR_EXIT;
            ssize_t bytes = AMediaExtractor_readSampleData(reader.get(), sample.data(), sample.size());
            if (bytes <= 0) return AVERROR_INVALIDDATA;
            AMediaCodecBufferInfo buffer{};
            buffer.size = bytes;
            buffer.presentationTimeUs = cadence.timestamp(index++);
            buffer.flags = AMediaExtractor_getSampleFlags(reader.get()) & AMEDIAEXTRACTOR_SAMPLE_FLAG_SYNC;
            if (AMediaMuxer_writeSampleData(muxer, track, sample.data(), &buffer)) return RIFE_ERR_MUXER;
        } while (AMediaExtractor_advance(reader.get()));
        if (part < number && index != ends[part]) return AVERROR_INVALIDDATA;
    }
    if ((frames >= 0 && index != frames) || AMediaMuxer_stop(muxer)) return RIFE_ERR_MUXER;
    close();
    if (rename(merging.c_str(), output)) return AVERROR(errno);
    for (int part = 0; part < parts; ++part) {
        unlink(path(part).c_str());
        unlink((path(part) + ".cut").c_str());
    }
    return 0;
}
