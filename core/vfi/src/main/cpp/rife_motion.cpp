#include "rife_motion.h"
#include <command.h>
#ifdef __ARM_NEON
#include <arm_neon.h>
#endif
#include "motion_input.comp.h"
#include "motion_compose.comp.h"

RifeMotion::RifeMotion(ncnn::Net& net, MotionLayout graph, int divisor)
    : net(net), device(net.vulkan_device()), layout(graph), divisor(divisor),
      opt(net.opt), downsample(device), compose(device)
{
    opt.blob_vkallocator = device->acquire_blob_allocator();
    opt.workspace_vkallocator = opt.blob_vkallocator;
    opt.staging_vkallocator = device->acquire_staging_allocator();
}

RifeMotion::~RifeMotion()
{
    reset();
    device->reclaim_blob_allocator(opt.blob_vkallocator);
    device->reclaim_staging_allocator(opt.staging_vkallocator);
}

int RifeMotion::init()
{
    auto build = [&](ncnn::Pipeline& pipeline, const char *source) {
        std::vector<uint32_t> code;
        if (ncnn::compile_spirv_module(source, opt, code)) return -1;
        pipeline.set_local_size_xyz(16, 16, 1);
        if (pipeline.create(code.data(), code.size() * 4, {})) return -1;
        return pipeline.shader_info().push_constant_count == 8 ? 0 : -1;
    };
    return build(downsample, motion_input) || build(compose, motion_compose);
}

static ncnn::Mat rgba(const unsigned char *rgb, int w, int h)
{
    ncnn::Mat packed(w, h, (size_t)4);
    auto *dst = static_cast<unsigned char *>(packed.data);
    int i = 0;
#ifdef __ARM_NEON
    for (; i + 16 <= w * h; i += 16) {
        auto pixels = vld3q_u8(rgb + 3*i);
        uint8x16x4_t block = {{pixels.val[0], pixels.val[1], pixels.val[2], vdupq_n_u8(255)}};
        vst4q_u8(dst + 4*i, block);
    }
#endif
    for (; i < w * h; i++) {
        dst[4*i] = rgb[3*i];
        dst[4*i+1] = rgb[3*i+1];
        dst[4*i+2] = rgb[3*i+2];
        dst[4*i+3] = 255;
    }
    return packed;
}

int RifeMotion::interpolate(const unsigned char *a, const unsigned char *b, int w, int h,
                            float t, unsigned char *output, bool adjacent)
{
    using namespace ncnn;
    const int lowW = (w + divisor - 1) / divisor, lowH = (h + divisor - 1) / divisor;
    const int pad = layout.padding;
    const int pw = (lowW + pad - 1) / pad * pad, ph = (lowH + pad - 1) / pad * pad;
    const size_t bytes = opt.use_fp16_storage ? 2 : 4;
    VkAllocator *pool = opt.blob_vkallocator;
    VkCompute cmd(device);
    VkMat fullA, fullB;
    if (adjacent && last.w == w && last.h == h) fullA = last;
    else cmd.record_clone(rgba(a, w, h), fullA, opt);
    cmd.record_clone(rgba(b, w, h), fullB, opt);
    VkMat smallA(pw, ph, 3, bytes, 1, pool), smallB(pw, ph, 3, bytes, 1, pool);
    VkMat time(pw, ph, 1, bytes, 1, pool);
    std::vector<vk_constant_type> params(8);
    params[0].i = w;
    params[1].i = h;
    params[2].i = lowW;
    params[3].i = lowH;
    params[4].i = pw;
    params[5].i = smallA.cstep;
    params[6].i = divisor;
    params[7].f = t;
    cmd.record_pipeline(&downsample, {fullA, fullB, smallA, smallB, time}, params, time);

    auto ex = net.create_extractor();
    ex.set_blob_vkallocator(pool);
    ex.set_workspace_vkallocator(pool);
    ex.set_staging_vkallocator(opt.staging_vkallocator);
    VkMat flow, mask;
    if (ex.input("in0", smallA) || ex.input("in1", smallB) || ex.input("in2", time) ||
        ex.extract(layout.flow, flow, cmd) || ex.extract(layout.mask, mask, cmd)) return -1;
    if (flow.w != pw || flow.h != ph || flow.c * flow.elempack != 4 ||
        mask.w != pw || mask.h != ph || mask.c * mask.elempack != 1) return -1;

    VkMat planar;
    device->convert_packing(flow, planar, 1, cmd, opt);
    params[5].i = planar.cstep;
    VkMat result(w, h, (size_t)4, pool);
    cmd.record_pipeline(&compose, {fullA, fullB, planar, mask, result}, params, result);
    Mat rgbx;
    cmd.record_clone(result, rgbx, opt);
    if (cmd.submit_and_wait()) return -1;
    last = fullB;
    const auto *src = static_cast<const unsigned char *>(rgbx.data);
    int i = 0;
#ifdef __ARM_NEON
    for (; i + 16 <= w * h; i += 16) {
        auto pixels = vld4q_u8(src + 4*i);
        uint8x16x3_t block = {{pixels.val[0], pixels.val[1], pixels.val[2]}};
        vst3q_u8(output + 3*i, block);
    }
#endif
    for (; i < w * h; i++) {
        output[3*i] = src[4*i];
        output[3*i+1] = src[4*i+1];
        output[3*i+2] = src[4*i+2];
    }
    return 0;
}
