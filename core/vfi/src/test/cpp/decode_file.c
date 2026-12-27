// Android 上从本地容器读取压缩样本，逐帧输出 CSV，可选导出原始画面。
#include "h264_file.h"
#include <libavutil/imgutils.h>
#include <libavutil/motion_vector.h>
#include <libavutil/pixdesc.h>
#include <stdio.h>
#include <string.h>

static int write_frame(AVFrame *frame, void *opaque)
{
    FILE *raw = opaque;
    AVFrameSideData *mv = av_frame_get_side_data(frame, AV_FRAME_DATA_MOTION_VECTORS);
    printf("%" PRId64 ",%c,%d,%d,%s,%zu\n", frame->pts,
           av_get_picture_type_char(frame->pict_type), frame->width, frame->height,
           av_get_pix_fmt_name(frame->format), mv ? mv->size / sizeof(AVMotionVector) : 0);
    if (!raw) return 0;

    int lines[4];
    int ret = av_image_fill_linesizes(lines, frame->format, frame->width);
    if (ret < 0) return ret;
    const AVPixFmtDescriptor *desc = av_pix_fmt_desc_get(frame->format);
    for (int i = 0; i < av_pix_fmt_count_planes(frame->format); i++) {
        int rows = (i == 1 || i == 2) ? AV_CEIL_RSHIFT(frame->height, desc->log2_chroma_h)
                                      : frame->height;
        for (int y = 0; y < rows; y++) {
            if (fwrite(frame->data[i] + y * frame->linesize[i], 1, lines[i], raw) != (size_t)lines[i])
                return AVERROR(EIO);
        }
    }
    return 0;
}

int main(int argc, char **argv)
{
    if (argc < 2) return 2;
    bool mvs = false, reset = false;
    FILE *raw = NULL;
    for (int i = 2; i < argc; i++) {
        if (!strcmp(argv[i], "--mvs")) mvs = true;
        if (!strcmp(argv[i], "--reset")) reset = true;
        if (!strcmp(argv[i], "--raw")) {
            raw = fopen("frames.yuv", "wb");
            if (!raw) return 1;
        }
    }
    puts("pts_us,type,width,height,format,motion_vectors");
    int ret = read_h264(argv[1], mvs, reset, write_frame, raw, NULL);
    if (raw && fclose(raw)) ret = AVERROR(EIO);
    if (ret < 0) fprintf(stderr, "decode: %s\n", av_err2str(ret));
    return ret < 0;
}
