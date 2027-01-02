#include "h264_decoder.h"
#include <libavcodec/avcodec.h>
#include <string.h>

struct H264Decoder {
    AVCodecContext *codec;
    AVPacket *packet;
};

void h264_close(H264Decoder **decoder)
{
    H264Decoder *d = *decoder;
    if (!d) return;
    avcodec_free_context(&d->codec);
    av_packet_free(&d->packet);
    av_freep(decoder);
}

int h264_open(H264Decoder **out, const uint8_t *config, int size, bool export_mvs)
{
    const AVCodec *codec = avcodec_find_decoder_by_name("h264");
    if (!codec) return AVERROR_DECODER_NOT_FOUND;
    H264Decoder *d = av_mallocz(sizeof(*d));
    if (!d) return AVERROR(ENOMEM);
    int ret = AVERROR(ENOMEM);
    AVCodecContext *ctx = d->codec = avcodec_alloc_context3(codec);
    d->packet = av_packet_alloc();
    if (!ctx || !d->packet) goto fail;

    ctx->pkt_timebase = AV_TIME_BASE_Q;
    ctx->thread_count = 3;
    ctx->thread_type = FF_THREAD_FRAME;
    if (export_mvs) ctx->export_side_data |= AV_CODEC_EXPORT_DATA_MVS;
    if (size > 0) {
        ctx->extradata = av_mallocz((size_t)size + AV_INPUT_BUFFER_PADDING_SIZE);
        if (!ctx->extradata) goto fail;
        memcpy(ctx->extradata, config, size);
        ctx->extradata_size = size;
    }
    ret = avcodec_open2(ctx, codec, NULL);
    if (ret < 0) goto fail;
    *out = d;
    return 0;

fail:
    h264_close(&d);
    return ret;
}

int h264_send(H264Decoder *d, const uint8_t *data, int size, int64_t pts_us)
{
    if (!data) return avcodec_send_packet(d->codec, NULL);
    int ret = av_new_packet(d->packet, size);
    if (ret < 0) return ret;
    memcpy(d->packet->data, data, size);
    d->packet->pts = pts_us;
    ret = avcodec_send_packet(d->codec, d->packet);
    av_packet_unref(d->packet);
    return ret;
}

int h264_receive(H264Decoder *d, AVFrame *frame)
{
    int ret = avcodec_receive_frame(d->codec, frame);
    if (ret == 0) frame->time_base = AV_TIME_BASE_Q;
    return ret;
}

void h264_reset(H264Decoder *d)
{
    avcodec_flush_buffers(d->codec);
}
