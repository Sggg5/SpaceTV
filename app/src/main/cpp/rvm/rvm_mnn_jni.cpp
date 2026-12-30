#include <jni.h>
#include <android/log.h>
#include <MNN/Interpreter.hpp>
#include <MNN/Tensor.hpp>
#include <MNN/MNNForwardType.h>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <memory>
#include <string>
#include <vector>
#include <chrono>
#include <algorithm>

#define LOG_TAG "RvmMatting"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)

namespace {

struct StateTensor {
    MNN::Tensor* in = nullptr;
    MNN::Tensor* out = nullptr;
    std::unique_ptr<MNN::Tensor> host;
    void reset() {
        if (host) {
            std::memset(host->host<void>(), 0, host->size());
        }
    }
};

struct RvmHandle {
    std::unique_ptr<MNN::Interpreter> net;
    MNN::Session* session = nullptr;
    std::string backend;
    int size = 512;
    int plane = 512 * 512;

    MNN::Tensor* srcIn = nullptr;
    MNN::Tensor* phaOut = nullptr;
    std::unique_ptr<MNN::Tensor> srcHost;
    std::unique_ptr<MNN::Tensor> phaHost;

    StateTensor r[4];
    std::vector<float> prevAlpha;
    bool hasPrev = false;
    int frameCount = 0;

    ~RvmHandle() {
        if (net && session) {
            net->releaseSession(session);
            session = nullptr;
        }
    }
};

bool initSession(RvmHandle* h, MNNForwardType type, const char* name) {
    MNN::ScheduleConfig config;
    config.type = type;
    config.numThread = 2;
    MNN::BackendConfig bc;
    if (type == MNN_FORWARD_OPENCL) {
        bc.precision = MNN::BackendConfig::Precision_Low; // FP16 on Adreno GPU
        bc.memory = MNN::BackendConfig::Memory_Normal;
        bc.power = MNN::BackendConfig::Power_High;
        config.mode = MNN_GPU_MEMORY_BUFFER | MNN_GPU_TUNING_FAST;
    } else {
        bc.precision = MNN::BackendConfig::Precision_Low;
        bc.memory = MNN::BackendConfig::Memory_Normal;
    }
    config.backendConfig = &bc;

    MNN::Session* s = h->net->createSession(config);
    if (!s) {
        LOGW("createSession failed for %s", name);
        return false;
    }
    h->session = s;
    h->backend = name;
    return true;
}

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_pico_mydouyin_spatial_player_RvmNative_nativeCreate(
        JNIEnv* env, jobject /*thiz*/, jbyteArray modelBytes) {
    if (!modelBytes) return 0;
    jsize len = env->GetArrayLength(modelBytes);
    if (len <= 0) return 0;

    std::unique_ptr<RvmHandle> h(new RvmHandle());
    jbyte* ptr = env->GetByteArrayElements(modelBytes, nullptr);
    h->net.reset(MNN::Interpreter::createFromBuffer(ptr, static_cast<size_t>(len)));
    env->ReleaseByteArrayElements(modelBytes, ptr, JNI_ABORT);

    if (!h->net) {
        LOGW("Interpreter::createFromBuffer failed");
        return 0;
    }

    if (!initSession(h.get(), MNN_FORWARD_OPENCL, "OPENCL")) {
        if (!initSession(h.get(), MNN_FORWARD_CPU, "CPU")) {
            return 0;
        }
    }

    h->srcIn = h->net->getSessionInput(h->session, "src");
    h->phaOut = h->net->getSessionOutput(h->session, "pha");
    const char* rInNames[4] = {"r1i", "r2i", "r3i", "r4i"};
    const char* rOutNames[4] = {"r1o", "r2o", "r3o", "r4o"};
    for (int i = 0; i < 4; ++i) {
        h->r[i].in = h->net->getSessionInput(h->session, rInNames[i]);
        h->r[i].out = h->net->getSessionOutput(h->session, rOutNames[i]);
        if (!h->r[i].in || !h->r[i].out) {
            LOGW("Missing recurrent tensor %d", i);
            return 0;
        }
        h->r[i].host.reset(new MNN::Tensor(h->r[i].in, MNN::Tensor::CAFFE));
        h->r[i].reset();
    }
    if (!h->srcIn || !h->phaOut) {
        LOGW("Missing src/pha tensor");
        return 0;
    }

    h->srcHost.reset(new MNN::Tensor(h->srcIn, MNN::Tensor::CAFFE));
    h->phaHost.reset(new MNN::Tensor(h->phaOut, MNN::Tensor::CAFFE));
    h->size = h->srcHost->height();
    h->plane = h->size * h->size;
    h->prevAlpha.assign(static_cast<size_t>(h->plane), 0.0f);

    LOGI("Native MNN RVM ready (backend=%s, size=%d, src=[%d,%d,%d,%d])",
         h->backend.c_str(), h->size,
         h->srcHost->batch(), h->srcHost->channel(),
         h->srcHost->height(), h->srcHost->width());
    return reinterpret_cast<jlong>(h.release());
}

JNIEXPORT jstring JNICALL
Java_com_pico_mydouyin_spatial_player_RvmNative_nativeBackend(
        JNIEnv* env, jobject /*thiz*/, jlong handle) {
    auto* h = reinterpret_cast<RvmHandle*>(handle);
    return env->NewStringUTF(h ? h->backend.c_str() : "NONE");
}

JNIEXPORT void JNICALL
Java_com_pico_mydouyin_spatial_player_RvmNative_nativeReset(
        JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    auto* h = reinterpret_cast<RvmHandle*>(handle);
    if (!h) return;
    for (int i = 0; i < 4; ++i) h->r[i].reset();
    std::fill(h->prevAlpha.begin(), h->prevAlpha.end(), 0.0f);
    h->hasPrev = false;
}

JNIEXPORT jboolean JNICALL
Java_com_pico_mydouyin_spatial_player_RvmNative_nativeRun(
        JNIEnv* env, jobject /*thiz*/, jlong handle,
        jobject rgbaBuf, jint activeW, jint activeH, jobject alphaOutBuf) {
    auto* h = reinterpret_cast<RvmHandle*>(handle);
    if (!h || !rgbaBuf || !alphaOutBuf) return JNI_FALSE;

    const auto* rgba = static_cast<const uint8_t*>(env->GetDirectBufferAddress(rgbaBuf));
    auto* alphaOut = static_cast<uint8_t*>(env->GetDirectBufferAddress(alphaOutBuf));
    if (!rgba || !alphaOut) return JNI_FALSE;

    const int kSize = h->size;
    const int kPlane = h->plane;
    const int aw = std::max(1, std::min(activeW, kSize));
    const int ah = std::max(1, std::min(activeH, kSize));
    const int padX = (kSize - aw) / 2;
    const int padY = (kSize - ah) / 2;

    const auto t0 = std::chrono::steady_clock::now();

    // GL glReadPixels rows start at the bottom; RVM expects top-first planar RGB (NCHW).
    float* dst = h->srcHost->host<float>();
    const float inv255 = 1.0f / 255.0f;
    uint64_t inSum = 0;
    for (int y = 0; y < kSize; ++y) {
        const uint8_t* srcRow = rgba + (kSize - 1 - y) * kSize * 4;
        const int dstRow = y * kSize;
        for (int x = 0; x < kSize; ++x) {
            const uint8_t* p = srcRow + x * 4;
            const int r = p[0];
            const int g = p[1];
            const int b = p[2];
            inSum += (r + g + b);
            dst[dstRow + x] = r * inv255;
            dst[kPlane + dstRow + x] = g * inv255;
            dst[kPlane * 2 + dstRow + x] = b * inv255;
        }
    }
    const int inAvg = static_cast<int>(inSum / (kPlane * 3ULL));

    // Safe GPU/CPU staging copy (never dereferences OpenCL device host pointer directly!).
    h->srcIn->copyFromHostTensor(h->srcHost.get());
    for (int i = 0; i < 4; ++i) {
        h->r[i].in->copyFromHostTensor(h->r[i].host.get());
    }

    const MNN::ErrorCode err = h->net->runSession(h->session);
    if (err != MNN::NO_ERROR) {
        LOGW("runSession failed: %d (%s)", static_cast<int>(err), h->backend.c_str());
        return JNI_FALSE;
    }

    h->phaOut->copyToHostTensor(h->phaHost.get());
    for (int i = 0; i < 4; ++i) {
        h->r[i].out->copyToHostTensor(h->r[i].host.get());
    }

    const float* pha = h->phaHost->host<float>();
    int minV = 255, maxV = 0, fg = 0;
    uint64_t sumV = 0;
    const int activeCount = aw * ah;
    uint8_t* outPtr = alphaOut;
    for (int y = 0; y < ah; ++y) {
        const int rowBase = (padY + y) * kSize + padX;
        for (int x = 0; x < aw; ++x) {
            const int idx = rowBase + x;
            float cur = pha[idx];
            if (cur < 0.0f) cur = 0.0f;
            else if (cur > 1.0f) cur = 1.0f;

            float smoothed = cur;
            if (h->hasPrev) {
                const float prev = h->prevAlpha[idx];
                const float diff = std::fabs(cur - prev);
                // Crisp motion response: zero lag on fast motion, gentle stabilization on static edges.
                const float keep = (diff < 0.05f) ? 0.28f : ((diff < 0.16f) ? 0.08f : 0.0f);
                smoothed = prev * keep + cur * (1.0f - keep);
            }
            h->prevAlpha[idx] = smoothed;
            int v = static_cast<int>(smoothed * 255.0f + 0.5f);
            if (v < 0) v = 0; else if (v > 255) v = 255;
            if (v < minV) minV = v;
            if (v > maxV) maxV = v;
            if (v >= 96) fg++;
            sumV += v;
            *outPtr++ = static_cast<uint8_t>(v);
        }
    }
    h->hasPrev = true;

    const auto t1 = std::chrono::steady_clock::now();
    const long ms = std::chrono::duration_cast<std::chrono::milliseconds>(t1 - t0).count();
    if (h->frameCount < 10 || (h->frameCount % 30) == 0) {
        LOGI("[%s] frame=%d active=%dx%d %ldms inAvg=%d pha min=%d max=%d avg=%d fg=%d%%",
             h->backend.c_str(), h->frameCount, aw, ah, ms, inAvg,
             minV, maxV,
             static_cast<int>(sumV / std::max(1, activeCount)),
             (fg * 100) / std::max(1, activeCount));
    }
    h->frameCount++;

    return (maxV >= 60 && fg >= activeCount / 100) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_pico_mydouyin_spatial_player_RvmNative_nativeRelease(
        JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    auto* h = reinterpret_cast<RvmHandle*>(handle);
    delete h;
}

} // extern "C"
