cmake_minimum_required(VERSION 3.22)
project(hexspeech LANGUAGES C CXX)

include(FetchContent)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "Link Whisper and ggml into the JNI library" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "")
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "")
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "")
set(GGML_NATIVE OFF CACHE BOOL "")
set(GGML_OPENMP OFF CACHE BOOL "")
set(GGML_LLAMAFILE OFF CACHE BOOL "")
set(GGML_CPU_ARM_ARCH armv8-a CACHE STRING "")
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
# Interactive decoding needs optimized kernels even in the debuggable APK.
add_compile_options($<$<CONFIG:Debug>:-O2>)
# Only the JNI entry points (JNIEXPORT) are exported; unused code, such as ggml's backend loader, is dropped.
set(CMAKE_C_VISIBILITY_PRESET hidden)
set(CMAKE_CXX_VISIBILITY_PRESET hidden)
set(CMAKE_VISIBILITY_INLINES_HIDDEN ON)
add_compile_options(-fvisibility=hidden -ffunction-sections -fdata-sections)
# A keyboard's process should not carry code that forks, executes programs, sets a ptracer or loads shared objects from
# a path: the patch keeps ggml_abort's backtrace in process (stock ggml forks gdb or lldb). A bump it no longer fits fails.
# whisper-state-timings.patch reads a decode's encoder and decoder time from its own state, and whisper-threadpool.patch
# lets a decode's state run on a thread pool kept with the model, which dictation keeps and Labs › Diagnostics compares.
# whisper-language-choice.patch lets Labs › Automatic listens for the language pick a decode's language among a few, from
# the first window the decode encodes anyway.
find_program(PATCH_EXECUTABLE patch REQUIRED)
FetchContent_Declare(whisper_cpp
    URL https://codeload.github.com/ggml-org/whisper.cpp/tar.gz/d1be6fde11ac6e0407606b4e42fe72d34add8037
    URL_HASH SHA256=645445da884df6dbd52b30f82d7be7c01d1767c938714e477e786b88d529e9f4
    TLS_VERIFY ON
    PATCH_COMMAND ${PATCH_EXECUTABLE} -p1 -N -t -F0 -i ${CMAKE_CURRENT_LIST_DIR}/ggml-no-debugger.patch
          COMMAND ${PATCH_EXECUTABLE} -p1 -N -t -F0 -i ${CMAKE_CURRENT_LIST_DIR}/whisper-state-timings.patch
          COMMAND ${PATCH_EXECUTABLE} -p1 -N -t -F0 -i ${CMAKE_CURRENT_LIST_DIR}/whisper-threadpool.patch
          COMMAND ${PATCH_EXECUTABLE} -p1 -N -t -F0 -i ${CMAKE_CURRENT_LIST_DIR}/whisper-language-choice.patch)
FetchContent_MakeAvailable(whisper_cpp)

add_library(hexspeech SHARED hexspeech.cpp gtcrn_model.c gtcrn_stream.cpp hexdenoise.cpp)
target_compile_features(hexspeech PRIVATE cxx_std_17)
target_link_libraries(hexspeech PRIVATE whisper android log)
target_link_options(hexspeech PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL -Wl,--pack-dyn-relocs=android+relr -Wl,--icf=safe)
add_custom_command(TARGET hexspeech POST_BUILD VERBATIM
    COMMAND ${CMAKE_COMMAND} -DNM=${CMAKE_NM} -DLIB=$<TARGET_FILE:hexspeech> -P ${CMAKE_CURRENT_LIST_DIR}/check-imports.cmake)

# Faster English dictation (Labs): transcribe.cpp at the commit desktop Hex pins, in a library of its own,
# libhexenglish.so, loaded only when that switch is on. It vendors its own ggml, which builds whisper.cpp's targets'
# names, so it is a separate CMake build. The same patch keeps ggml_abort in process, and a second one leaves only
# Parakeet and custom Cohere v2 in transcribe.cpp's model registry, so the linker drops the other families. Either
# failing to apply fails the build.
include(ExternalProject)
set(HEXENGLISH_FLAGS "-fvisibility=hidden -ffunction-sections -fdata-sections")
# One transcribe.cpp build per Arm feature level. Both carry the same JNI symbols; Parakeet.kt loads the i8mm one
# only when the kernel reports i8mm, and otherwise today's base one. The fifth patch places supported quantized
# matmul weights in ggml's CPU extra layouts (TRANSCRIBE_NO_REPACK=1 disables it for benchmarks). The sixth lets a
# cohere_v2 file omit its unused word-timestamp tensors; hexenglish.cpp then asks that model for no timestamps. The
# seventh decodes one encoder output once per language in a comma-separated candidate list and scores the passages.
# The eighth never lets the decoder write the automatic-language prompt word, and decodes "en,auto" once when the model
# file says that word was trained (stt.cohere_v2.prompt.auto_language_trained).
# The ninth changes no result, the encoder's output is the same bit for bit: a cohere_v2 session keeps its CPU threads
# between graphs and stops inside a graph when aborted, the encoder's convolutions run in small pieces that fit the
# cache, and ggml takes several f32 dot products at a time. The next three speed up cohere_v2 without changing its
# interface: x86 repack kernels (inert on ARM), fused encoder attention/RoPE plus folded BatchNorm, and a faster CPU
# decoder. The thirteenth adds the optional session CPU-mask entry point used by the JNI layer. The fifteenth speeds up
# ARM64 CPU inference (NEON Q8_0 activation packing, NEON sigmoid, L1-tiled FlashAttention, NEON conv0 + Q8_0 repacked
# pointwise pre-encode convs, in-place encoder elementwise ops, and threadpool pause between runs). The sixteenth,
# applied last, changes no result either: the ordinary cohere_v2 greedy decode also reports the raw-softmax
# log-probability of the end-of-text token at the first decode step (one read of the same logits row the first
# token was chosen from, before any boost, block or language re-pick, the lowest over the run's pieces), which
# hexenglish.cpp hands to Kotlin for the doubt rule that offers a dictation Hox is not sure it heard instead of
# typing it.
set(HEXENGLISH_PATCHES
    "ggml-no-debugger.patch"
    "transcribe-parakeet-only.patch"
    "transcribe-q3k-linear-types.patch"
    "transcribe-cohere-v2-boost.patch"
    "transcribe-cpu-repack.patch"
    "transcribe-cohere-v2-optional-ts.patch"
    "transcribe-cohere-v2-language-pick.patch"
    "transcribe-cohere-v2-one-pass.patch"
    "transcribe-cohere-v2-faster-cpu.patch"
    "transcribe-avx2-fast-q4_0-repack.patch"
    "transcribe-cohere-v2-enc-flash-rope-bnfold.patch"
    "transcribe-cohere-v2-dec-fast-cpu.patch"
    "transcribe-session-cpu-mask.patch"
    "transcribe-no-bin-models.patch"
    "transcribe-cohere-v2-arm-neon-speed.patch"
    "transcribe-cohere-v2-greedy-logprob.patch")
string(JOIN "," HEXENGLISH_PATCHES_CSV ${HEXENGLISH_PATCHES})
macro(hexenglish_transcribe_project project_name arm_arch)
    ExternalProject_Add(${project_name}
        URL https://codeload.github.com/anomalyco/transcribe.cpp/tar.gz/5c01a045f55ba0068b61f1a82a2628aa7bf8919f
        URL_HASH SHA256=911004bff25115288278e336c072498d53fc09841a85b2a1e02545fd85eb8bda
        TLS_VERIFY ON
        DOWNLOAD_EXTRACT_TIMESTAMP ON
        PATCH_COMMAND ${CMAKE_COMMAND}
            -DPATCH_EXE=${PATCH_EXECUTABLE}
            -DPATCH_DIR=${CMAKE_CURRENT_LIST_DIR}
            -DPATCHES=${HEXENGLISH_PATCHES_CSV}
            -P ${CMAKE_CURRENT_LIST_DIR}/apply-patches.cmake
        CMAKE_ARGS -DCMAKE_TOOLCHAIN_FILE=${CMAKE_TOOLCHAIN_FILE} -DANDROID_ABI=${ANDROID_ABI}
            -DANDROID_PLATFORM=${ANDROID_PLATFORM} -DANDROID_STL=${ANDROID_STL}
            -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=${ANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES}
            -DCMAKE_MAKE_PROGRAM=${CMAKE_MAKE_PROGRAM} -DCMAKE_BUILD_TYPE=Release -DCMAKE_POSITION_INDEPENDENT_CODE=ON
            "-DCMAKE_C_FLAGS=${HEXENGLISH_FLAGS}" "-DCMAKE_CXX_FLAGS=${HEXENGLISH_FLAGS} -fvisibility-inlines-hidden"
            -DTRANSCRIBE_BUILD_TESTS=OFF -DTRANSCRIBE_BUILD_EXAMPLES=OFF -DTRANSCRIBE_BUILD_TOOLS=OFF -DTRANSCRIBE_METAL=OFF
            -DTRANSCRIBE_VULKAN=OFF -DTRANSCRIBE_USE_SYSTEM_BLAS=OFF -DTRANSCRIBE_USE_OPENMP=OFF -DTRANSCRIBE_BUILD_SHARED=OFF
            -DTRANSCRIBE_GGML_BACKEND_DL=OFF -DTRANSCRIBE_INSTALL=OFF -DGGML_NATIVE=OFF -DGGML_OPENMP=OFF -DGGML_LLAMAFILE=OFF
            -DGGML_CPU_ARM_ARCH=${arm_arch}
        INSTALL_COMMAND ""
        BUILD_BYPRODUCTS <BINARY_DIR>/src/libtranscribe.a <BINARY_DIR>/ggml/src/libggml.a
            <BINARY_DIR>/ggml/src/libggml-cpu.a <BINARY_DIR>/ggml/src/libggml-base.a)
endmacro()
hexenglish_transcribe_project(transcribe_cpp armv8.2-a+dotprod)
ExternalProject_Get_Property(transcribe_cpp SOURCE_DIR BINARY_DIR)
set(HEXENGLISH_SOURCE_DIR ${SOURCE_DIR})
set(HEXENGLISH_BINARY_DIR ${BINARY_DIR})
hexenglish_transcribe_project(transcribe_cpp_i8mm armv8.6-a+dotprod+i8mm+fp16)
ExternalProject_Get_Property(transcribe_cpp_i8mm SOURCE_DIR BINARY_DIR)
set(HEXENGLISH_I8MM_SOURCE_DIR ${SOURCE_DIR})
set(HEXENGLISH_I8MM_BINARY_DIR ${BINARY_DIR})

add_library(hexenglish SHARED hexenglish.cpp)
add_dependencies(hexenglish transcribe_cpp)
target_compile_features(hexenglish PRIVATE cxx_std_17)
target_include_directories(hexenglish PRIVATE ${HEXENGLISH_SOURCE_DIR}/include)
target_link_libraries(hexenglish PRIVATE -Wl,--start-group ${HEXENGLISH_BINARY_DIR}/src/libtranscribe.a
    ${HEXENGLISH_BINARY_DIR}/ggml/src/libggml.a ${HEXENGLISH_BINARY_DIR}/ggml/src/libggml-cpu.a
    ${HEXENGLISH_BINARY_DIR}/ggml/src/libggml-base.a -Wl,--end-group android log)
target_link_options(hexenglish PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL -Wl,--pack-dyn-relocs=android+relr -Wl,--icf=safe)
add_custom_command(TARGET hexenglish POST_BUILD VERBATIM
    COMMAND ${CMAKE_COMMAND} -DNM=${CMAKE_NM} -DLIB=$<TARGET_FILE:hexenglish> -P ${CMAKE_CURRENT_LIST_DIR}/check-imports.cmake)

add_library(hexenglish_i8mm SHARED hexenglish.cpp)
add_dependencies(hexenglish_i8mm transcribe_cpp_i8mm)
target_compile_features(hexenglish_i8mm PRIVATE cxx_std_17)
target_include_directories(hexenglish_i8mm PRIVATE ${HEXENGLISH_I8MM_SOURCE_DIR}/include)
target_link_libraries(hexenglish_i8mm PRIVATE -Wl,--start-group ${HEXENGLISH_I8MM_BINARY_DIR}/src/libtranscribe.a
    ${HEXENGLISH_I8MM_BINARY_DIR}/ggml/src/libggml.a ${HEXENGLISH_I8MM_BINARY_DIR}/ggml/src/libggml-cpu.a
    ${HEXENGLISH_I8MM_BINARY_DIR}/ggml/src/libggml-base.a -Wl,--end-group android log)
target_link_options(hexenglish_i8mm PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL -Wl,--pack-dyn-relocs=android+relr -Wl,--icf=safe)
add_custom_command(TARGET hexenglish_i8mm POST_BUILD VERBATIM
    COMMAND ${CMAKE_COMMAND} -DNM=${CMAKE_NM} -DLIB=$<TARGET_FILE:hexenglish_i8mm> -P ${CMAKE_CURRENT_LIST_DIR}/check-imports.cmake)
