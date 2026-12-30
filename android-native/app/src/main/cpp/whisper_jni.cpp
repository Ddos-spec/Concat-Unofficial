#include <jni.h>
#include <algorithm>
#include <memory>
#include <string>
#include <vector>
#include "whisper.h"

extern "C" JNIEXPORT jobjectArray JNICALL
Java_org_standalones_concat_spike_LocalWhisper_transcribeNative(
    JNIEnv * env, jobject, jstring model, jfloatArray pcm, jint threads, jboolean low_end, jboolean words) {
    auto config = whisper_context_default_params();
    config.use_gpu = false;
    const char * path = env->GetStringUTFChars(model, nullptr);
    if (path == nullptr) return nullptr;
    std::unique_ptr<whisper_context, decltype(&whisper_free)> ctx(
        whisper_init_from_file_with_params(path, config), whisper_free);
    env->ReleaseStringUTFChars(model, path);
    if (!ctx) return nullptr;

    const auto length = env->GetArrayLength(pcm);
    std::vector<float> samples(length);
    env->GetFloatArrayRegion(pcm, 0, length, samples.data());
    if (env->ExceptionCheck()) return nullptr;
    auto params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.language = "auto";
    params.n_threads = threads;
    params.print_progress = false;
    params.print_realtime = false;
    params.print_timestamps = false;
    params.no_context = true;
    if (words) {
        // One segment per word, each with its own times: for karaoke captions and filler words.
        params.token_timestamps = true;
        params.max_len = 1;
        params.split_on_word = true;
    }
    if (low_end) {
        params.greedy.best_of = 1;
        params.temperature_inc = 0.0f;
        // Whisper's encoder context represents 20 ms per item. Leave two seconds
        // of tail padding for short clips and use the full context for long ones.
        const int full_context = whisper_n_audio_ctx(ctx.get());
        params.audio_ctx = std::min(full_context, std::max(128, (length + 319) / 320 + 100));
    }
    if (whisper_full(ctx.get(), params, samples.data(), length) != 0) return nullptr;

    const int count = whisper_full_n_segments(ctx.get());
    const auto byte_array = env->FindClass("[B");
    if (byte_array == nullptr) return nullptr;
    const auto out = env->NewObjectArray(count, byte_array, nullptr);
    if (out == nullptr) return nullptr;
    for (int i = 0; i < count; ++i) {
        const auto start = whisper_full_get_segment_t0(ctx.get(), i);
        const auto end = whisper_full_get_segment_t1(ctx.get(), i);
        const std::string record = std::to_string(start) + "\n" +
            std::to_string(end) + "\n" + whisper_full_get_segment_text(ctx.get(), i);
        const auto size = static_cast<jsize>(record.size());
        const auto bytes = env->NewByteArray(size);
        if (bytes == nullptr) return nullptr;
        env->SetByteArrayRegion(bytes, 0, size, reinterpret_cast<const jbyte *>(record.data()));
        env->SetObjectArrayElement(out, i, bytes);
        env->DeleteLocalRef(bytes);
        if (env->ExceptionCheck()) return nullptr;
    }
    return out;
}
