#include "rife_frames.h"
#include "rife_predictor.h"
#include <jni.h>
#include <memory>
#include <string>

extern "C" JNIEXPORT jint JNICALL Java_com_smdaf_app_vfi_NativeRife_prepare(
    JNIEnv *env, jobject, jstring input, jstring output, jstring dir, jstring model, jint divisor,
    jlong predictor, jboolean softwareEncoder, jobject callback)
{
    std::unique_ptr<RifePredictor> backend(reinterpret_cast<RifePredictor *>(predictor));
    auto path = [env](jstring value) {
        const char *chars = env->GetStringUTFChars(value, nullptr);
        std::string result(chars);
        env->ReleaseStringUTFChars(value, chars);
        return result;
    };
    auto update = env->GetMethodID(env->GetObjectClass(callback), "update", "(JJIII)Z");
    if (!update) return -1;
    return prepare_video(path(input).c_str(), path(output).c_str(), path(dir).c_str(), path(model).c_str(),
                         divisor, backend.get(), [&](int64_t position, int64_t duration, int frames, int committed, int stage) {
        return env->CallBooleanMethod(callback, update, (jlong)position, (jlong)duration, frames, committed, stage)
            && !env->ExceptionCheck();
    }, softwareEncoder != JNI_FALSE);
}
