#include <jni.h>

#include <cstdint>
#include <mutex>

#include "gtcrn_stream.h"

// GTCRN's generated intermediate tensors are static (the model itself is deliberately allocation-free),
// so concurrent frames are serialized here. Dictation uses one microphone stream; the lock is normally uncontended.
static std::mutex gtcrn_lock;

extern "C" JNIEXPORT jlong JNICALL
Java_com_oddbitlab_hox_speech_GtcrnDenoiser_nativeCreate(JNIEnv *, jobject) {
    try {
        return reinterpret_cast<jlong>(new GtcrnStream());
    } catch (...) {
        return 0;
    }
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_oddbitlab_hox_speech_GtcrnDenoiser_nativeProcess(JNIEnv *env, jobject, jlong handle, jshortArray pcm, jint offset, jint count) {
    if (!handle || !pcm || offset < 0 || count < 0 || count > 1024) return JNI_FALSE;
    GtcrnStream *stream = reinterpret_cast<GtcrnStream *>(handle);
    int16_t input[1024], output[1024];
    if (env->GetArrayLength(pcm) < offset + count) return JNI_FALSE;
    env->GetShortArrayRegion(pcm, offset, count, reinterpret_cast<jshort *>(input));
    if (env->ExceptionCheck()) return JNI_FALSE;
    try {
        std::lock_guard<std::mutex> hold(gtcrn_lock);
        stream->process(input, output, count);
    } catch (...) {
        return JNI_FALSE;
    }
    env->SetShortArrayRegion(pcm, offset, count, reinterpret_cast<jshort *>(output));
    return env->ExceptionCheck() ? JNI_FALSE : JNI_TRUE;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_oddbitlab_hox_speech_GtcrnDenoiser_nativeFlush(JNIEnv *env, jobject, jlong handle, jshortArray pcm, jint offset) {
    if (!handle || !pcm || offset < 0 || env->GetArrayLength(pcm) < offset + GtcrnStream::DELAY) return -1;
    GtcrnStream *stream = reinterpret_cast<GtcrnStream *>(handle);
    int16_t tail[GtcrnStream::DELAY];
    try {
        std::lock_guard<std::mutex> hold(gtcrn_lock);
        stream->flush(tail);
    } catch (...) {
        return -1;
    }
    env->SetShortArrayRegion(pcm, offset, GtcrnStream::DELAY, reinterpret_cast<jshort *>(tail));
    return env->ExceptionCheck() ? -1 : GtcrnStream::DELAY;
}

extern "C" JNIEXPORT void JNICALL
Java_com_oddbitlab_hox_speech_GtcrnDenoiser_nativeFree(JNIEnv *, jobject, jlong handle) {
    delete reinterpret_cast<GtcrnStream *>(handle);
}
