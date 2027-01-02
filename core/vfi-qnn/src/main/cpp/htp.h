#pragma once

#include <QnnInterface.h>
#include <System/QnnSystemInterface.h>
#include <HTP/QnnHtpDevice.h>
#include <HTP/QnnHtpMem.h>
#ifdef VFI_PROBE
#include <HTP/QnnHtpSystemContext.h>
#endif
#include <algorithm>
#include <dlfcn.h>
#include <fstream>
#include <stdexcept>
#include <string>
#include <vector>

namespace {
void checkHtp(Qnn_ErrorHandle_t result, const char *op)
{
    if (result != QNN_SUCCESS) throw std::runtime_error(std::string(op) + ": " + std::to_string(result));
}

template<class F>
F symbol(void *library, const char *name)
{
    auto fn = reinterpret_cast<F>(dlsym(library, name));
    if (!fn) throw std::runtime_error(name);
    return fn;
}

struct SharedBuffer {
    void *memory = nullptr;
    int fd = -1;
    size_t bytes = 0;
};

struct Graph {
    Qnn_ContextHandle_t context = nullptr;
    QnnSystemContext_Handle_t metadata = nullptr;
    Qnn_GraphHandle_t handle = nullptr;
    Qnn_Tensor_t input{}, output{};
};

struct Htp {
    const QNN_INTERFACE_VER_TYPE *api{};
    const QNN_SYSTEM_INTERFACE_VER_TYPE *sys{};
    Qnn_BackendHandle_t backend{};
    Qnn_DeviceHandle_t device{};
    QnnDevice_Infrastructure_t infra{};
    uint32_t powerId{};
    void *rpc{};
    void *(*allocate)(int, unsigned, int){};
    void (*release)(void *){};
    int (*descriptor)(void *){};
    Graph graphs[6];
    Qnn_Tensor_t nextFeatures{};
    SharedBuffer input, features[2], motion[4];

    void init(const std::string& directory, const std::string& shape)
    {
        setenv("ADSP_LIBRARY_PATH", directory.c_str(), 1);
        rpc = dlopen("libcdsprpc.so", RTLD_NOW);
        if (!rpc) throw std::runtime_error(dlerror());
        allocate = symbol<decltype(allocate)>(rpc, "rpcmem_alloc");
        release = symbol<decltype(release)>(rpc, "rpcmem_free");
        descriptor = symbol<decltype(descriptor)>(rpc, "rpcmem_to_fd");
        const QnnInterface_t **providers;
        const QnnSystemInterface_t **systems;
        uint32_t count;
        checkHtp(QnnInterface_getProviders(&providers, &count), "HTP");
        checkHtp(QnnSystemInterface_getProviders(&systems, &count), "QNN system");
        api = &providers[0]->QNN_INTERFACE_VER_NAME;
        sys = &systems[0]->QNN_SYSTEM_INTERFACE_VER_NAME;
        checkHtp(api->backendCreate(nullptr, nullptr, &backend), "backend");
        checkHtp(api->deviceCreate(nullptr, nullptr, &device), "device");
#ifdef VFI_PROBE
        const QnnDevice_PlatformInfo_t *platform;
        checkHtp(api->deviceGetPlatformInfo(nullptr, &platform), "platform");
        const auto& hw = platform->v1.hwDevices[0].v1;
        const auto& chip = hw.deviceInfoExtension->onChipDevice;
        printf("device,%u,%u,%u,%zu\n", chip.socModel, chip.arch, hw.numCores, chip.vtcmSize);
        api->deviceFreePlatformInfo(nullptr, platform);
#endif
        checkHtp(api->deviceGetInfrastructure(&infra), "infrastructure");
        checkHtp(infra->perfInfra.createPowerConfigId(0, 0, &powerId), "power id");
        QnnHtpPerfInfrastructure_PowerConfig_t power{}, latency{}, poll{};
        power.option = QNN_HTP_PERF_INFRASTRUCTURE_POWER_CONFIGOPTION_DCVS_V3;
        auto& d = power.dcvsV3Config;
        d.contextId = powerId;
        d.setDcvsEnable = 1;
        d.powerMode = QNN_HTP_PERF_INFRASTRUCTURE_POWERMODE_PERFORMANCE_MODE;
        d.setSleepLatency = 1;
        d.sleepLatency = 40;
        d.setBusParams = d.setCoreParams = 1;
        d.busVoltageCornerMin = d.busVoltageCornerTarget = d.busVoltageCornerMax = DCVS_VOLTAGE_VCORNER_TURBO;
        d.coreVoltageCornerMin = d.coreVoltageCornerTarget = d.coreVoltageCornerMax = DCVS_VOLTAGE_VCORNER_TURBO;
        latency.option = QNN_HTP_PERF_INFRASTRUCTURE_POWER_CONFIGOPTION_RPC_CONTROL_LATENCY;
        latency.rpcControlLatencyConfig = 100;
        poll.option = QNN_HTP_PERF_INFRASTRUCTURE_POWER_CONFIGOPTION_RPC_POLLING_TIME;
        poll.rpcPollingTimeConfig = 1000;
        const QnnHtpPerfInfrastructure_PowerConfig_t *config[] = {&power, &latency, &poll, nullptr};
        checkHtp(infra->perfInfra.setPowerConfig(powerId, config), "power");
        // Each graph consumes its input before the next one is packed. The final delta replaces level 3.
        for (int i = 5; i >= 0; --i) {
            std::string name = i ? "block" + std::to_string(i - 1) : "head";
            auto& output = i ? motion[std::min(i - 1, 3)] : features[0];
            load(graphs[i], directory + "/" + shape + "/" + name + ".bin", output);
        }
        bind(nextFeatures, graphs[0].context, graphs[0].output, features[1]);
    }

    void load(Graph& g, const std::string& path, SharedBuffer& output)
    {
        std::ifstream file(path, std::ios::binary | std::ios::ate);
        if (!file) throw std::runtime_error(path);
        std::vector<char> bytes(file.tellg());
        file.seekg(0);
        file.read(bytes.data(), bytes.size());
        checkHtp(sys->systemContextCreate(&g.metadata), "system context");
        const QnnSystemContext_BinaryInfo_t *meta;
        checkHtp(sys->systemContextGetMetaData(g.metadata, bytes.data(), bytes.size(), &meta), "metadata");
        if (meta->version != QNN_SYSTEM_CONTEXT_BINARY_INFO_VERSION_3 ||
            meta->contextBinaryInfoV3.graphs[0].version != QNN_SYSTEM_CONTEXT_GRAPH_INFO_VERSION_3)
            throw std::runtime_error("QNN graph version");
        auto& graph = meta->contextBinaryInfoV3.graphs[0].graphInfoV3;
#ifdef VFI_PROBE
        auto *blob = static_cast<QnnHtpSystemContext_GraphBlobInfo_t *>(graph.graphBlobInfo);
        if (blob && blob->version == QNN_SYSTEM_CONTEXT_HTP_GRAPH_INFO_BLOB_VERSION_V1) {
            const auto& info = blob->contextBinaryGraphBlobInfoV1;
            printf("graph,%s,%u,%u,%zu\n", path.substr(path.rfind('/')+1).c_str(),
                   info.optimizationLevel, info.vtcmSize, size_t(info.spillFillBufferSize));
        }
#endif
        checkHtp(api->contextCreateFromBinary(backend, device, nullptr, bytes.data(), bytes.size(),
                                              &g.context, nullptr), "context");
        checkHtp(api->graphRetrieve(g.context, graph.graphName, &g.handle), "retrieve");
        bind(g.input, g.context, graph.graphInputs[0], input);
        bind(g.output, g.context, graph.graphOutputs[0], output);
    }

    void bind(Qnn_Tensor_t& tensor, Qnn_ContextHandle_t context, const Qnn_Tensor_t& src, SharedBuffer& buffer)
    {
        if (src.version != QNN_TENSOR_VERSION_1 || src.v1.dataType != QNN_DATATYPE_FLOAT_16 || src.v1.rank != 4)
            throw std::runtime_error("Expected NHWC FP16");
        tensor = src;
        auto& t = tensor.v1;
        t.memType = QNN_TENSORMEMTYPE_MEMHANDLE;
        t.memHandle = nullptr;
        size_t size = 2;
        for (unsigned i = 0; i < t.rank; ++i) size *= t.dimensions[i];
        if (!buffer.memory) {
            buffer.bytes = size;
            buffer.memory = allocate(25, 1, size);
            if (!buffer.memory) throw std::bad_alloc();
            buffer.fd = descriptor(buffer.memory);
        }
        if (size > buffer.bytes) throw std::runtime_error("HTP buffer too small");
        Qnn_MemDescriptor_t desc = QNN_MEM_DESCRIPTOR_INIT;
        desc.memShape = {t.rank, t.dimensions, nullptr};
        desc.dataType = t.dataType;
        QnnMemHtp_Descriptor_t shared{};
        shared.type = QNN_HTP_MEM_SHARED_BUFFER;
        shared.size = buffer.bytes;
        shared.sharedBufferConfig = {buffer.fd, 0};
        desc.memType = QNN_MEM_TYPE_CUSTOM;
        desc.customInfo = &shared;
        checkHtp(api->memRegister(context, &desc, 1, &t.memHandle), "memRegister");
#ifdef VFI_PROBE
        printf("bind,%s,%d,%zu,%zu\n", t.name, buffer.fd, size, buffer.bytes);
#endif
    }

    void run(int index, bool alternate = false)
    {
        auto& g = graphs[index];
        auto& out = alternate ? nextFeatures : g.output;
        checkHtp(api->graphExecute(g.handle, &g.input, 1, &out, 1, nullptr, nullptr), "execute");
    }

    ~Htp()
    {
        auto drop = [&](Qnn_Tensor_t& t) {
            if (t.v1.memHandle) api->memDeRegister(&t.v1.memHandle, 1);
        };
        drop(nextFeatures);
        for (auto& g : graphs) {
            drop(g.input);
            drop(g.output);
            if (g.context) api->contextFree(g.context, nullptr);
            if (g.metadata) sys->systemContextFree(g.metadata);
        }
        if (input.memory) release(input.memory);
        for (auto& b : features) if (b.memory) release(b.memory);
        for (auto& b : motion) if (b.memory) release(b.memory);
        if (powerId) infra->perfInfra.destroyPowerConfigId(powerId);
        if (device) api->deviceFree(device);
        if (backend) api->backendFree(backend);
        if (rpc) dlclose(rpc);
    }
};
}
