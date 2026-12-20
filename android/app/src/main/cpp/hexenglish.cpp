#include <jni.h>
#include <android/log.h>
#include <sched.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <mutex>
#include <new>
#include <set>
#include <string>
#include <vector>

#include "transcribe.h"
#include "hexenglish_timestamps.h"

// Faster English dictation (Labs): NVIDIA's Parakeet TDT-CTC 110M through transcribe.cpp, on the CPU only, from the
// file ModelStore verified. The library is loaded only while that switch is on.

// The dictations the person discarded (✕, or Home's Cancel), by MicCapture's job number, as in hexspeech.cpp.
// transcribe.cpp asks before each stretch of speech it decodes, so a discarded dictation ends there. One slot is not
// enough: a speculation can still be ending when its whole dictation is discarded, and writing the second must not
// make the first runnable again.
static std::mutex abandoned_lock;
static std::set<jlong> abandoned;

static bool is_abandoned(jlong job) {
    std::lock_guard<std::mutex> hold(abandoned_lock);
    return abandoned.find(job) != abandoned.end();
}
// Why the last load failed (transcribe_status), so the app can tell running out of memory from an unusable file.
static std::atomic<int> failure{TRANSCRIBE_OK};

static jlong core_bits(const cpu_set_t &set) {
    jlong bits = 0;
    for (int core = 0; core < 64; ++core) if (CPU_ISSET(core, &set)) bits |= static_cast<jlong>(1) << core;
    return bits;
}

// Mirrors hexspeech.cpp's fast-core affinity check and HyperOS touch-boost recovery (#3037):
// returns the usable fast-core mask if sched_setaffinity widens/pins to all requested cores
// and there are at least [threads] cores, else 0. Never mutates the Android UI/main thread.
static jlong pool_mask(jlong fast, int threads) {
    if (fast == 0) return 0;
    cpu_set_t allowed;
    if (sched_getaffinity(0, sizeof(allowed), &allowed) != 0) return 0;
    jlong usable = 0;
    int cores = 0;
    cpu_set_t wanted;
    CPU_ZERO(&wanted);
    for (int core = 0; core < 64; ++core) {
        const jlong bit = static_cast<jlong>(1) << core;
        if (fast & bit) { usable |= bit; ++cores; CPU_SET(core, &wanted); }
    }
    if (cores < threads) return 0;
    if (gettid() == getpid()) return (core_bits(allowed) & usable) == usable ? usable : 0;
    bool pinned = sched_setaffinity(0, sizeof(wanted), &wanted) == 0;
    cpu_set_t got;
    if (pinned) pinned = sched_getaffinity(0, sizeof(got), &got) == 0 && core_bits(got) == usable;
    sched_setaffinity(0, sizeof(allowed), &allowed);
    return pinned ? usable : 0;
}

// When unpinned, clamp thread count to the calling thread's currently allowed cores so
// spinning workers never outnumber runnable cores (HyperOS touch-boost narrows to cpu 4-6).
static int unpinned_threads(int threads) {
    cpu_set_t mine;
    if (sched_getaffinity(0, sizeof(mine), &mine) != 0) return threads;
    const int cores = CPU_COUNT(&mine);
    return cores > 0 ? std::min(threads, cores) : threads;
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_oddbitlab_hox_speech_Parakeet_load(JNIEnv *env, jobject, jstring file, jint threads, jlong fastCores) {
    try {
        // Nothing transcribe.cpp logs reaches logcat: some of it names words it heard.
        static const bool quiet = [] { transcribe_log_set([](transcribe_log_level, const char *, void *) {}, nullptr); return true; }();
        (void) quiet;
        const char *path = env->GetStringUTFChars(file, nullptr);
        if (!path) { failure.store(TRANSCRIBE_ERR_OOM); return 0; }
        transcribe_model_load_params load;
        transcribe_model_load_params_init(&load);
        load.backend = TRANSCRIBE_BACKEND_CPU;
        transcribe_session_params options;
        transcribe_session_params_init(&options);
        int n_threads = std::clamp<int>(threads, 1, 8);
        const jlong mask = pool_mask(fastCores, n_threads);
        if (mask == 0) n_threads = unpinned_threads(n_threads);
        options.n_threads = n_threads;
        transcribe_session *session = nullptr;
        transcribe_status status = TRANSCRIBE_ERR_OOM;
        try {
            status = transcribe_open(path, &load, &options, &session);
            if (status == TRANSCRIBE_OK && session != nullptr && mask != 0) {
                transcribe_set_cpu_mask(session, static_cast<uint64_t>(mask));
            }
        } catch (const std::bad_alloc &) {
            env->ReleaseStringUTFChars(file, path);
            failure.store(TRANSCRIBE_ERR_OOM);
            return 0;
        } catch (...) {
            env->ReleaseStringUTFChars(file, path);
            failure.store(-1);
            return 0;
        }
        env->ReleaseStringUTFChars(file, path);
        failure.store(status);
        return status == TRANSCRIBE_OK ? reinterpret_cast<jlong>(session) : 0;
    } catch (const std::bad_alloc &) {
        failure.store(TRANSCRIBE_ERR_OOM);
        return 0;
    } catch (...) {
        failure.store(-1);
        return 0;
    }
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_oddbitlab_hox_speech_Parakeet_outOfMemory(JNIEnv *, jobject) { return failure.load() == TRANSCRIBE_ERR_OOM; }

extern "C" JNIEXPORT jint JNICALL
Java_com_oddbitlab_hox_speech_Parakeet_repackCount(JNIEnv *, jobject, jlong handle) {
    auto session = reinterpret_cast<transcribe_session *>(handle);
    return session ? transcribe_model_weight_repack_count(transcribe_get_model(session)) : 0;
}

extern "C" JNIEXPORT void JNICALL
Java_com_oddbitlab_hox_speech_Parakeet_free(JNIEnv *, jobject, jlong handle) {
    try { transcribe_close(reinterpret_cast<transcribe_session *>(handle)); } catch (...) {}
}

extern "C" JNIEXPORT void JNICALL
Java_com_oddbitlab_hox_speech_Parakeet_abort(JNIEnv *, jobject, jlong job) {
    std::lock_guard<std::mutex> hold(abandoned_lock);
    abandoned.insert(job);
}

static bool capability_languages(transcribe_session *session, transcribe_capabilities &caps) {
    auto model = transcribe_get_model(session);
    return model && transcribe_model_get_capabilities(model, &caps) == TRANSCRIBE_OK;
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_oddbitlab_hox_speech_Parakeet_languages(JNIEnv *env, jobject, jlong handle) {
    try {
        auto session = reinterpret_cast<transcribe_session *>(handle);
        transcribe_capabilities caps;
        transcribe_capabilities_init(&caps);
        if (!session || !capability_languages(session, caps)) return nullptr;
        auto strings = env->FindClass("java/lang/String");
        if (!strings) return nullptr;
        auto result = env->NewObjectArray(caps.n_languages, strings, nullptr);
        if (!result) return nullptr;
        for (int i = 0; i < caps.n_languages; ++i) {
            auto value = env->NewStringUTF(caps.languages && caps.languages[i] ? caps.languages[i] : "");
            if (!value) return nullptr;
            env->SetObjectArrayElement(result, i, value);
            env->DeleteLocalRef(value);
            if (env->ExceptionCheck()) return nullptr;
        }
        return result;
    } catch (...) {
        return nullptr;
    }
}

static bool language_listed(const transcribe_capabilities &caps, const std::string &language) {
    for (int i = 0; i < caps.n_languages; ++i) {
        if (caps.languages && caps.languages[i] && language == caps.languages[i]) return true;
    }
    return false;
}

// Kotlin resolves aliases such as no/nb before passing a language. Accept it here only when every code is one the
// loaded model itself lists; anything else means no language parameter, which is the engine's existing automatic mode.
static std::string supported_language_list(transcribe_session *session, const std::string &languages) {
    if (languages.empty()) return "";
    transcribe_capabilities caps;
    transcribe_capabilities_init(&caps);
    if (!capability_languages(session, caps)) return "";
    for (size_t at = 0;;) {
        const size_t comma = std::min(languages.find(',', at), languages.size());
        const std::string code = languages.substr(at, comma - at);
        if (code.empty() || (code != "auto" && !language_listed(caps, code))) return "";
        if (comma == languages.size()) return languages;
        at = comma + 1;
    }
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_oddbitlab_hox_speech_Parakeet_decode(JNIEnv *env, jobject, jlong handle, jshortArray samples, jint count,
                                          jobjectArray vocabulary, jstring language, jlong job) {
    try {
    auto session = reinterpret_cast<transcribe_session *>(handle);
    if (!session || !samples || count < 1 || count > env->GetArrayLength(samples)) return nullptr;
    std::vector<float> pcm(count);
    jshort page[2048];
    for (int i = 0; i < count; i += 2048) {
        const int n = std::min(2048, count - i);
        env->GetShortArrayRegion(samples, i, n, page);
        if (env->ExceptionCheck()) return nullptr;
        for (int j = 0; j < n; ++j) pcm[i + j] = page[j] / 32768.0f;
    }
    // Custom vocabulary: transcribe.cpp rescores Parakeet's reading of these terms, in priority order.
    std::vector<std::string> terms;
    const jsize n = vocabulary ? env->GetArrayLength(vocabulary) : 0;
    for (jsize i = 0; i < n; ++i) {
        auto term = static_cast<jstring>(env->GetObjectArrayElement(vocabulary, i));
        if (!term) continue;
        const char *chars = env->GetStringUTFChars(term, nullptr);
        if (chars) { terms.emplace_back(chars); env->ReleaseStringUTFChars(term, chars); }
        env->DeleteLocalRef(term);
        if (env->ExceptionCheck()) return nullptr;
    }
    std::vector<const char *> words;
    for (const auto &term : terms) words.push_back(term.c_str());
    std::string language_list;
    if (language) {
        const char *chars = env->GetStringUTFChars(language, nullptr);
        if (!chars) return nullptr;
        language_list = supported_language_list(session, chars);
        env->ReleaseStringUTFChars(language, chars);
    }
    transcribe_run_params params;
    transcribe_run_params_init(&params);
    if (!language_list.empty()) params.language = language_list.c_str();
    params.vocabulary = words.empty() ? nullptr : words.data();
    params.n_vocabulary = static_cast<int32_t>(words.size());
    // Each word's start and end, for SentenceEnds (Kotlin), when the loaded file has its word-timing head. A file
    // without it writes the same text and would reject an explicit WORD request, so that file gets NONE.
    params.timestamps = hexenglish_timestamps(session);
    struct AbortGuard {
        transcribe_session *s;
        jlong job;
        ~AbortGuard() {
            transcribe_set_abort_callback(s, nullptr, nullptr);
            std::lock_guard<std::mutex> hold(abandoned_lock);
            abandoned.erase(job);
        }
    } clear_abort{session, job};
    transcribe_set_abort_callback(session, [](void *mine) { return is_abandoned(*static_cast<const jlong *>(mine)); }, &job);
    struct AffinityGuard {
        bool saved = false;
        cpu_set_t prev{};
        AffinityGuard() {
            if (gettid() != getpid()) saved = sched_getaffinity(0, sizeof(prev), &prev) == 0;
        }
        ~AffinityGuard() {
            if (saved) sched_setaffinity(0, sizeof(prev), &prev);
        }
    } restore_affinity;
#ifndef NDEBUG
    const auto started = std::chrono::steady_clock::now();
#endif
    const transcribe_status status = transcribe_run(session, pcm.data(), count, &params);
#ifndef NDEBUG
    // As hexspeech.cpp's line: the engine and outcome only, never audio or words.
    const auto ms = std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - started).count();
    __android_log_print(ANDROID_LOG_DEBUG, "HexSpeech", "english %s in %lld ms, %d samples, %d terms",
                        status == TRANSCRIBE_OK ? "complete" : status == TRANSCRIBE_ERR_ABORTED ? "abandoned" : "failed",
                        static_cast<long long>(ms), count, static_cast<int>(words.size()));
#endif
    if (status != TRANSCRIBE_OK) return nullptr;
    const char *text = transcribe_full_text(session);
    if (!text) return nullptr;
    // The text on the first line, then one "start\tend\tword" line (milliseconds) per word.
    std::string bytes(text);
    for (char &ch : bytes) if (ch == '\n') ch = ' ';
    const int n_words = transcribe_n_words(session);
    for (int i = 0; i < n_words; ++i) {
        transcribe_word word;
        transcribe_word_init(&word);
        if (transcribe_get_word(session, i, &word) != TRANSCRIBE_OK || !word.text) continue;
        bytes += '\n' + std::to_string(word.t0_ms) + '\t' + std::to_string(word.t1_ms) + '\t' + word.text;
    }
    // A custom language pick reports its winner and every candidate's mean score on a final control line. The first
    // line remains the text and every timestamp line keeps its three fields, so SentenceEnds skips this line.
    double language_scores[3] = {0.0, 0.0, 0.0};
    int64_t language_us = 0;
    const int chosen_language = transcribe_language_choice(session, language_scores, 3, &language_us);
    if (chosen_language >= 0) {
        bytes += "\n\x1flang\t" + std::to_string(chosen_language) + '\t' + std::to_string(language_us);
        for (double score : language_scores) bytes += '\t' + std::to_string(score);
    }
    // Durations only, as a control line outside the transcript and word rows: mel, encoder and decoder microseconds.
    transcribe_timings spent{};
    transcribe_timings_init(&spent);
    if (transcribe_get_timings(session, &spent) == TRANSCRIBE_OK) {
        const auto us = [](float ms) { return static_cast<long long>(ms * 1000.0f + 0.5f); };
        bytes += "\n\x1ftime\t" + std::to_string(us(spent.mel_ms)) + '\t' + std::to_string(us(spent.encode_ms)) +
                 '\t' + std::to_string(us(spent.decode_ms));
    }
    // The doubt rule's number, as a control line outside the transcript and word rows: the raw-softmax
    // log-probability of the end-of-text token at the first decode step, the lowest over the run's
    // pieces. Absent when the engine handed no value over (another model family, an older engine), and
    // then the doubt rule on the Kotlin side simply does not apply.
    double eot_first = 0.0;
    if (transcribe_greedy_logprob(session, &eot_first) == 1) {
        bytes += "\n\x1flp\t" + std::to_string(eot_first);
    }
    // JNI's modified UTF-8 is not standard UTF-8 (notably for supplementary code points).
    auto result = env->NewByteArray(static_cast<jsize>(bytes.size()));
    if (result) env->SetByteArrayRegion(result, 0, static_cast<jsize>(bytes.size()), reinterpret_cast<const jbyte *>(bytes.data()));
    return result;
    } catch (...) {
        return nullptr;
    }
}
