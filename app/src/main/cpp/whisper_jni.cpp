#include <jni.h>
#include <string>
#include <vector>
#include <mutex>
#include <cstring>
#include <thread>
#include <unordered_map>
#include "whisper.h"
#include "ggml-backend.h"

// NOTE: app/src/main/jniLibs/arm64-v8a/libwhisper_jni.so is prebuilt from this file; after editing it,
// rebuild with scripts/build-whisper-jni.sh (whisper.cpp + Vulkan headers + Android NDK).

static std::mutex g_whisper_mutex;
static std::unordered_map<jlong, bool> g_whisper_gpu_map;

static jstring new_utf8_jstring(JNIEnv* env, const std::string& utf8) {
    jclass strCls = env->FindClass("java/lang/String");
    jmethodID ctor = strCls ? env->GetMethodID(strCls, "<init>", "([BLjava/lang/String;)V") : nullptr;
    if (!strCls || !ctor) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        return env->NewStringUTF("");
    }
    const jsize len = static_cast<jsize>(utf8.size());
    jbyteArray bytes = env->NewByteArray(len);
    jstring charset = env->NewStringUTF("UTF-8");
    if (!bytes || !charset) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        if (bytes) env->DeleteLocalRef(bytes);
        if (charset) env->DeleteLocalRef(charset);
        env->DeleteLocalRef(strCls);
        return env->NewStringUTF("");
    }
    if (len > 0) {
        env->SetByteArrayRegion(bytes, 0, len, reinterpret_cast<const jbyte*>(utf8.data()));
    }
    jstring out = static_cast<jstring>(env->NewObject(strCls, ctor, bytes, charset));
    env->DeleteLocalRef(bytes);
    env->DeleteLocalRef(charset);
    env->DeleteLocalRef(strCls);
    if (!out || env->ExceptionCheck()) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        return env->NewStringUTF("");
    }
    return out;
}

extern "C" JNIEXPORT jlong JNICALL
Java_org_fossistant_assistant_engine_WhisperMultilingualSttEngine_nativeInitWhisper(
    JNIEnv* env,
    jobject /* thiz */,
    jstring modelPath,
    jboolean useGpu
) {
    std::lock_guard<std::mutex> lock(g_whisper_mutex);
    if (!modelPath) return 0L;
    const char* path = env->GetStringUTFChars(modelPath, nullptr);
    if (!path) return 0L;

    struct whisper_context_params cparams = whisper_context_default_params();
    cparams.use_gpu = static_cast<bool>(useGpu);
    cparams.flash_attn = true; // fused attention kernels: faster encoder/decoder
    struct whisper_context* ctx = whisper_init_from_file_with_params(path, cparams);
    if (!ctx && cparams.use_gpu) {
        cparams.use_gpu = false;
        ctx = whisper_init_from_file_with_params(path, cparams);
    }
    env->ReleaseStringUTFChars(modelPath, path);

    const jlong handle = reinterpret_cast<jlong>(ctx);
    if (ctx) {
        const bool active_gpu = cparams.use_gpu &&
            (ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_GPU) != nullptr ||
             ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_IGPU) != nullptr);
        g_whisper_gpu_map[handle] = active_gpu;
    }
    return handle;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_org_fossistant_assistant_engine_WhisperMultilingualSttEngine_nativeIsUsingGpu(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jlong handle
) {
    std::lock_guard<std::mutex> lock(g_whisper_mutex);
    auto it = g_whisper_gpu_map.find(handle);
    return (it != g_whisper_gpu_map.end() && it->second) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jstring JNICALL
Java_org_fossistant_assistant_engine_WhisperMultilingualSttEngine_nativeTranscribePcm16(
    JNIEnv* env,
    jobject /* thiz */,
    jlong handle,
    jshortArray pcmSamples,
    jint sampleCount,
    jstring langCode
) {
    std::lock_guard<std::mutex> lock(g_whisper_mutex);
    if (handle == 0L || g_whisper_gpu_map.find(handle) == g_whisper_gpu_map.end()) {
        return env->NewStringUTF("");
    }
    auto* ctx = reinterpret_cast<struct whisper_context*>(handle);
    if (!ctx || !pcmSamples || sampleCount <= 0) {
        return env->NewStringUTF("");
    }

    jsize len = env->GetArrayLength(pcmSamples);
    int count = (sampleCount < len) ? sampleCount : static_cast<int>(len);
    if (count <= 0) {
        return env->NewStringUTF("");
    }
    std::vector<float> pcmf32(static_cast<size_t>(count));

    // Read PCM in small stack chunks via GetShortArrayRegion to avoid pinning or duplicating the whole Java array.
    constexpr int kChunk = 4096;
    jshort chunk[kChunk];
    constexpr float kInvShortMax = 1.0f / 32768.0f;
    for (int offset = 0; offset < count; offset += kChunk) {
        const int n = (count - offset < kChunk) ? (count - offset) : kChunk;
        env->GetShortArrayRegion(pcmSamples, offset, n, chunk);
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            return env->NewStringUTF("");
        }
        for (int i = 0; i < n; ++i) {
            pcmf32[static_cast<size_t>(offset + i)] = static_cast<float>(chunk[i]) * kInvShortMax;
        }
    }

    const char* rawLangChars = nullptr;
    if (langCode) {
        rawLangChars = env->GetStringUTFChars(langCode, nullptr);
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            if (rawLangChars) {
                env->ReleaseStringUTFChars(langCode, rawLangChars);
                rawLangChars = nullptr;
            }
        }
    }
    const char* langStr = (rawLangChars && strlen(rawLangChars) > 0) ? rawLangChars : "en";

    whisper_full_params wparams = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    const unsigned hw = std::thread::hardware_concurrency();
    wparams.n_threads = static_cast<int>(hw >= 4 ? 4 : (hw > 0 ? hw : 2));
    wparams.no_context = true;
    wparams.single_segment = true;
    wparams.no_timestamps = true;   // voice commands never need timestamps; skips timestamp token decoding
    wparams.print_progress = false;
    wparams.print_realtime = false;
    wparams.print_special = false;
    wparams.print_timestamps = false;
    wparams.suppress_blank = true;
    wparams.suppress_nst = true;    // suppress non-speech tokens ([Music], (sighs), ...) at decode time
    wparams.temperature_inc = 0.0f; // no temperature-fallback re-decodes: predictable latency for live voice
    wparams.language = langStr;

    // Size the encoder window to the utterance instead of always encoding a padded 30s window
    // (1500 frames = 30s, i.e. 320 samples per frame). Short commands still decode 2-3x faster. Smaller
    // windows (256-512) made whisper-tiny repeat short clips ("And so my fellow Americans!" x2-3), hence
    // the 768 floor, measured on whisper.cpp v1.9.5 with the bundled tiny and small-q5_1 models.
    const int needed_ctx = count / 320 + 192;
    wparams.audio_ctx = needed_ctx < 768 ? 768 : (needed_ctx > 1500 ? 0 : needed_ctx);
    // Cap output length to what the clip can plausibly contain so a repetition loop cannot run away.
    wparams.max_tokens = 24 + (count / 16000 + 1) * 10;

    int rc = whisper_full(ctx, wparams, pcmf32.data(), count);
    if (langCode && rawLangChars) {
        env->ReleaseStringUTFChars(langCode, rawLangChars);
    }

    if (rc != 0) {
        return env->NewStringUTF("");
    }

    // Result format: "<language code>\t<transcript>". With langCode "auto" whisper detects the spoken
    // language (99 supported); otherwise the requested language is echoed back.
    const int langId = whisper_full_lang_id(ctx);
    const char* detected = langId >= 0 ? whisper_lang_str(langId) : nullptr;
    std::string result = detected ? detected : "";
    result += '\t';
    const int n_segments = whisper_full_n_segments(ctx);
    for (int i = 0; i < n_segments; ++i) {
        const char* text = whisper_full_get_segment_text(ctx, i);
        if (text) {
            result += text;
        }
    }
    return new_utf8_jstring(env, result);
}

extern "C" JNIEXPORT void JNICALL
Java_org_fossistant_assistant_engine_WhisperMultilingualSttEngine_nativeFreeWhisper(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jlong handle
) {
    std::lock_guard<std::mutex> lock(g_whisper_mutex);
    if (g_whisper_gpu_map.erase(handle) == 0) {
        return;
    }
    auto* ctx = reinterpret_cast<struct whisper_context*>(handle);
    if (ctx) {
        whisper_free(ctx);
    }
}
