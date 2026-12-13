#pragma once
#include <cstddef>
#include <cstdint>

// Streaming GTCRN wrapper: fixed-size buffers only, no allocation after construction.
class GtcrnStream {
public:
    static constexpr int NFFT = 512;
    static constexpr int HOP = 256;
    static constexpr int DELAY = 512;
    static constexpr int RING = 2048;
    // Offline transcription benchmarks favored 70% enhanced speech plus 30% dry input.
    static constexpr float ENHANCED_MIX = 0.7f;

    GtcrnStream();
    // Emits one output sample for every input sample. The stream has DELAY samples of latency;
    // the first DELAY outputs are zero. Input and output may not overlap in this host API.
    void process(const int16_t *input, int16_t *output, int n);
    // Feeds enough zeros to emit the final DELAY samples and writes exactly DELAY samples.
    void flush(int16_t *output);
    long underflows() const { return underflowCount; }

private:
    float conv[2][1][16][16][33]{};
    float tra[2][3][1][1][16]{};
    float inter[2][1][33][16]{};
    float convOut[2][1][16][16][33]{};
    float traOut[2][3][1][1][16]{};
    float interOut[2][1][33][16]{};
    float enhSpec[1][257][1][2]{};

    float inwin[NFFT]{};
    float ola[NFFT]{};
    float acc[HOP]{};
    int accLen = 0;

    float fftRe[NFFT]{};
    float fftIm[NFFT]{};
    float frame[NFFT]{};
    float mix[1][257][1][2]{};

    float enhRing[RING]{};
    int16_t dryRing[RING]{};
    int enhRead = 0, enhWrite = 0;
    int dryRead = 0, dryWrite = 0;
    long emitted = 0;
    int skipRaw = HOP;
    long underflowCount = 0;

    static float window(int n);
    static int bitrev(int n);
    static float twcos(int k);
    static float twsin(int k);
    void fft(float *re, float *im, bool inverse);
    void frameOut();
    void pushFrame(const float *x);
    void emitOne(int16_t *out);
};
