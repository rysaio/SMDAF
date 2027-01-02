#pragma once

#define CL_TARGET_OPENCL_VERSION 300
#include <CL/cl.h>
#include <CL/cl_ext.h>
#include "htp.h"

namespace {
void checkCl(cl_int result, const char *op)
{
    if (result != CL_SUCCESS) throw std::runtime_error(std::string(op) + ": " + std::to_string(result));
}

struct Adreno {
    static void *openLibrary() {
        static void *handle = dlopen("libOpenCL.so", RTLD_NOW);
        if (!handle) throw std::runtime_error("OpenCL unavailable");
        return handle;
    }
    cl_platform_id platform{};
    cl_device_id device{};
    cl_context context{};
    cl_command_queue queue{};
    cl_program program{};
    std::vector<cl_kernel> kernels;
    std::vector<cl_mem> objects;

#define CL_API(name) decltype(&::cl##name) name = symbol<decltype(name)>(openLibrary(), "cl" #name)
    CL_API(GetPlatformIDs);
    CL_API(GetDeviceIDs);
    CL_API(CreateContext);
    CL_API(CreateCommandQueueWithProperties);
    CL_API(CreateProgramWithSource);
    CL_API(BuildProgram);
    CL_API(GetProgramBuildInfo);
    CL_API(CreateKernel);
    CL_API(SetKernelArg);
    CL_API(CreateBuffer);
    CL_API(CreateImage);
    CL_API(EnqueueWriteBuffer);
    CL_API(EnqueueReadBuffer);
    CL_API(EnqueueNDRangeKernel);
    CL_API(Flush);
    CL_API(Finish);
    CL_API(ReleaseKernel);
    CL_API(ReleaseProgram);
    CL_API(ReleaseMemObject);
    CL_API(ReleaseCommandQueue);
    CL_API(ReleaseContext);
#undef CL_API

    void init(const char *source)
    {
        checkCl(GetPlatformIDs(1, &platform, nullptr), "platform");
        checkCl(GetDeviceIDs(platform, CL_DEVICE_TYPE_GPU, 1, &device, nullptr), "GPU");
        cl_int rc;
        context = CreateContext(nullptr, 1, &device, nullptr, nullptr, &rc);
        checkCl(rc, "context");
        queue = CreateCommandQueueWithProperties(context, device, nullptr, &rc);
        checkCl(rc, "queue");
        program = CreateProgramWithSource(context, 1, &source, nullptr, &rc);
        checkCl(rc, "program");
        if (BuildProgram(program, 1, &device, "-cl-fast-relaxed-math", nullptr, nullptr)) {
            size_t bytes;
            GetProgramBuildInfo(program, device, CL_PROGRAM_BUILD_LOG, 0, nullptr, &bytes);
            std::string log(bytes, 0);
            GetProgramBuildInfo(program, device, CL_PROGRAM_BUILD_LOG, bytes, log.data(), nullptr);
            throw std::runtime_error(log);
        }
    }

    cl_kernel kernel(const char *name)
    {
        cl_int rc;
        auto k = CreateKernel(program, name, &rc);
        checkCl(rc, name);
        kernels.push_back(k);
        return k;
    }

    cl_mem import(const SharedBuffer& t)
    {
        cl_int rc;
        cl_mem_ion_host_ptr info{{CL_MEM_ION_HOST_PTR_QCOM, CL_MEM_HOST_WRITEBACK_QCOM}, t.fd, t.memory};
        auto mem = CreateBuffer(context, CL_MEM_READ_WRITE | CL_MEM_USE_HOST_PTR | CL_MEM_EXT_HOST_PTR_QCOM,
                                t.bytes, &info, &rc);
        checkCl(rc, "shared buffer");
        objects.push_back(mem);
        return mem;
    }

    cl_mem buffer(size_t size)
    {
        cl_int rc;
        auto mem = CreateBuffer(context, CL_MEM_READ_WRITE, size, nullptr, &rc);
        checkCl(rc, "buffer");
        objects.push_back(mem);
        return mem;
    }

    cl_mem image(int w, int h, cl_channel_type type, cl_mem storage = nullptr)
    {
        cl_int rc;
        cl_image_format format{CL_RGBA, type};
        cl_image_desc desc{};
        desc.image_type = CL_MEM_OBJECT_IMAGE2D;
        desc.image_width = w;
        desc.image_height = h;
        desc.buffer = storage;
        if (storage) desc.image_row_pitch = w * 8;
        auto mem = CreateImage(context, CL_MEM_READ_WRITE, &format, &desc, nullptr, &rc);
        checkCl(rc, "image");
        objects.push_back(mem);
        return mem;
    }

    template<size_t groupSize = 16, class... Args>
    void launch(cl_kernel kernel, int width, int height, const Args&... args)
    {
        unsigned i = 0;
        (checkCl(SetKernelArg(kernel, i++, sizeof(args), &args), "argument"), ...);
        auto roundUp = [](int size) { return (size + groupSize - 1) / groupSize * groupSize; };
        const size_t work[] = {roundUp(width), roundUp(height)};
        const size_t group[] = {groupSize, groupSize};
        checkCl(EnqueueNDRangeKernel(queue, kernel, 2, nullptr, work, group, 0, nullptr, nullptr), "dispatch");
    }

    void flush() { checkCl(Flush(queue), "flush"); }
    void finish() { checkCl(Finish(queue), "finish"); }

    ~Adreno()
    {
        if (queue) Finish(queue);
        for (auto k : kernels) ReleaseKernel(k);
        if (program) ReleaseProgram(program);
        for (auto m : objects) ReleaseMemObject(m);
        if (queue) ReleaseCommandQueue(queue);
        if (context) ReleaseContext(context);
    }
};
}
