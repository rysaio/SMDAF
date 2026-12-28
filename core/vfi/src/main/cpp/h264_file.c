#include "h264_file.h"
#include "h264_decoder.h"
#include <libavformat/avformat.h>

static int decode(AVFormatContext *input, int stream, H264Decoder *decoder,
                  AVPacket *packet, AVFrame *frame, bool reset, FrameSink sink, void *opaque, VideoTiming *timing)
{
    AVStream *video = input->streams[stream];
    for (;;) {
        int ret = av_read_frame(input, packet);
        if (ret == AVERROR_EOF) {
            ret = h264_send(decoder, NULL, 0, AV_NOPTS_VALUE);
        } else if (ret >= 0) {
            if (packet->stream_index != stream) {
                av_packet_unref(packet);
                continue;
            }
            av_packet_rescale_ts(packet, video->time_base, AV_TIME_BASE_Q);
            ret = h264_send(decoder, packet->data, packet->size, packet->pts);
            av_packet_unref(packet);
        }
        if (ret < 0) return ret;

        while ((ret = h264_receive(decoder, frame)) == 0) {
            if (reset) {
                av_frame_unref(frame);
                ret = av_seek_frame(input, stream, video->start_time, AVSEEK_FLAG_BACKWARD);
                if (ret < 0) return ret;
                h264_reset(decoder);
                reset = false;
                break;
            }
            ret = sink(frame, opaque);
            av_frame_unref(frame);
            if (ret < 0) return ret;
            if (timing && timing->resume_us > 0) {
                int64_t target = av_rescale_q(timing->resume_us, AV_TIME_BASE_Q, video->time_base);
                timing->resume_us = 0;
                if (!av_seek_frame(input, stream, target, AVSEEK_FLAG_BACKWARD)) {
                    h264_reset(decoder);
                    break;
                }
            }
        }
        if (ret == AVERROR_EOF) return 0;
        if (ret < 0 && ret != AVERROR(EAGAIN)) return ret;
    }
}

int read_h264(const char *path, bool mvs, bool reset, FrameSink sink, void *opaque,
              VideoTiming *timing)
{
    AVFormatContext *input = NULL;
    H264Decoder *decoder = NULL;
    AVPacket *packet = av_packet_alloc();
    AVFrame *frame = av_frame_alloc();
    int ret = AVERROR(ENOMEM);
    if (!packet || !frame) goto done;
    ret = avformat_open_input(&input, path, NULL, NULL);
    if (ret < 0) goto done;
    ret = avformat_find_stream_info(input, NULL);
    if (ret < 0) goto done;
    int stream = av_find_best_stream(input, AVMEDIA_TYPE_VIDEO, -1, -1, NULL, 0);
    if (stream < 0) {
        ret = stream;
        goto done;
    }
    AVStream *video = input->streams[stream];
    if (timing) {
        timing->resume_us = 0;
        timing->frame_rate = av_guess_frame_rate(input, video, NULL);
        timing->tick_us = av_rescale_q_rnd(1, video->time_base, AV_TIME_BASE_Q, AV_ROUND_UP);
        if (video->duration > 0)
            timing->duration_us = av_rescale_q(video->duration, video->time_base, AV_TIME_BASE_Q);
        else if (input->duration > 0)
            timing->duration_us = input->duration;
    }
    AVCodecParameters *params = video->codecpar;
    if (params->codec_id != AV_CODEC_ID_H264) {
        fprintf(stderr, "Expected H.264, got %s\n", avcodec_get_name(params->codec_id));
        ret = AVERROR(EINVAL);
        goto done;
    }
    ret = h264_open(&decoder, params->extradata, params->extradata_size, mvs);
    if (ret == 0) ret = decode(input, stream, decoder, packet, frame, reset, sink, opaque, timing);

done:
    h264_close(&decoder);
    av_frame_free(&frame);
    av_packet_free(&packet);
    avformat_close_input(&input);
    return ret;
}
