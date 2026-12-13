#include "gtcrn_stream.h"
#include <cmath>
#include <cstring>
#include <algorithm>

extern "C" void entry(const float mix[1][257][1][2], const float conv[2][1][16][16][33],
    const float tra[2][3][1][1][16], const float inter[2][1][33][16],
    float enh[1][257][1][2], float convo[2][1][16][16][33],
    float trao[2][3][1][1][16], float intero[2][1][33][16]);

namespace {
constexpr double PI = 3.14159265358979323846;
struct Tables {
    float win[GtcrnStream::NFFT];
    float tc[GtcrnStream::NFFT / 2];
    float ts[GtcrnStream::NFFT / 2];
    int br[GtcrnStream::NFFT];
    Tables() {
        constexpr int n = GtcrnStream::NFFT;
        for (int i = 0; i < n; i++) win[i] = std::sqrt(0.5f - 0.5f * std::cos(2.0f * float(PI) * i / n));
        for (int i = 0; i < n / 2; i++) { tc[i] = std::cos(2.0f * float(PI) * i / n); ts[i] = std::sin(2.0f * float(PI) * i / n); }
        for (int i = 0; i < n; i++) {
            int r = 0;
            for (int b = 0; b < 9; b++) r |= ((i >> b) & 1) << (8 - b);
            br[i] = r;
        }
    }
};
const Tables &tables() { static Tables t; return t; }
inline int16_t clamped(float x) {
    int v = int(std::lrintf(x));
    return int16_t(std::max(-32768, std::min(32767, v)));
}
}

GtcrnStream::GtcrnStream() = default;
float GtcrnStream::window(int n) { return tables().win[n]; }
int GtcrnStream::bitrev(int n) { return tables().br[n]; }
float GtcrnStream::twcos(int k) { return tables().tc[k & 255]; }
float GtcrnStream::twsin(int k) { return tables().ts[k & 255]; }

void GtcrnStream::fft(float *re, float *im, bool inverse) {
    float ir[NFFT], ii[NFFT];
    for (int i = 0; i < NFFT; i++) { int j = bitrev(i); ir[i] = re[j]; ii[i] = im[j]; }
    const float sign = inverse ? 1.0f : -1.0f;
    for (int len = 2; len <= NFFT; len <<= 1) {
        const int half = len >> 1, step = NFFT / len;
        for (int start = 0; start < NFFT; start += len) {
            for (int k = 0; k < half; k++) {
                const int tw = k * step;
                const float wr = twcos(tw), wi = sign * twsin(tw);
                const int even = start + k, odd = even + half;
                const float xr = ir[odd] * wr - ii[odd] * wi;
                const float xi = ir[odd] * wi + ii[odd] * wr;
                ir[odd] = ir[even] - xr; ii[odd] = ii[even] - xi;
                ir[even] += xr; ii[even] += xi;
            }
        }
    }
    const float scale = inverse ? 1.0f / NFFT : 1.0f;
    for (int i = 0; i < NFFT; i++) { re[i] = ir[i] * scale; im[i] = ii[i] * scale; }
}

void GtcrnStream::frameOut() {
    const auto &t = tables();
    for (int i = 0; i < NFFT; i++) { fftRe[i] = inwin[i] * t.win[i]; fftIm[i] = 0.0f; }
    fft(fftRe, fftIm, false);
    for (int k = 0; k <= NFFT / 2; k++) { mix[0][k][0][0] = fftRe[k]; mix[0][k][0][1] = fftIm[k]; }

    entry(mix, conv, tra, inter, enhSpec, convOut, traOut, interOut);
    std::memcpy(conv, convOut, sizeof(conv));
    std::memcpy(tra, traOut, sizeof(tra));
    std::memcpy(inter, interOut, sizeof(inter));

    std::memset(fftRe, 0, sizeof(fftRe)); std::memset(fftIm, 0, sizeof(fftIm));
    for (int k = 0; k <= NFFT / 2; k++) {
        fftRe[k] = enhSpec[0][k][0][0]; fftIm[k] = enhSpec[0][k][0][1];
        if (k > 0 && k < NFFT / 2) { fftRe[NFFT - k] = fftRe[k]; fftIm[NFFT - k] = -fftIm[k]; }
    }
    fft(fftRe, fftIm, true);
    for (int i = 0; i < NFFT; i++) ola[i] += fftRe[i] * t.win[i];
    for (int i = 0; i < HOP; i++) {
        // The first raw block reconstructs the zero-padded half-window before the
        // first input sample. Dropping it makes the ring carry the same aligned
        // enhanced sequence as the offline enhancer's delay-compensated output.
        if (skipRaw > 0) { skipRaw--; continue; }
        enhRing[enhWrite] = ola[i];
        enhWrite = (enhWrite + 1) & (RING - 1);
    }
    std::memmove(ola, ola + HOP, HOP * sizeof(float));
    std::memset(ola + HOP, 0, HOP * sizeof(float));
}

void GtcrnStream::pushFrame(const float *x) {
    std::memmove(inwin, inwin + HOP, HOP * sizeof(float));
    std::memcpy(inwin + HOP, x, HOP * sizeof(float));
    frameOut();
}

void GtcrnStream::emitOne(int16_t *out) {
    if (emitted < DELAY) {
        *out = 0;
    } else if (enhRead == enhWrite || dryRead == dryWrite) {
        *out = 0;
        underflowCount++;
    } else {
        const float enhanced = enhRing[enhRead];
        const float dry = float(dryRing[dryRead]) / 32768.0f;
        enhRead = (enhRead + 1) & (RING - 1);
        dryRead = (dryRead + 1) & (RING - 1);
        *out = clamped((ENHANCED_MIX * enhanced + (1.0f - ENHANCED_MIX) * dry) * 32768.0f);
    }
    emitted++;
}

void GtcrnStream::process(const int16_t *input, int16_t *output, int n) {
    for (int i = 0; i < n; i++) {
        const int16_t x = input[i];
        dryRing[dryWrite] = x;
        dryWrite = (dryWrite + 1) & (RING - 1);
        acc[accLen++] = float(x) / 32768.0f;
        if (accLen == HOP) {
            pushFrame(acc);
            accLen = 0;
        }
    }
    for (int i = 0; i < n; i++) emitOne(output + i);
}

void GtcrnStream::flush(int16_t *output) {
    int16_t zero = 0;
    for (int i = 0; i < DELAY; i++) {
        dryRing[dryWrite] = zero;
        dryWrite = (dryWrite + 1) & (RING - 1);
        acc[accLen++] = 0.0f;
        if (accLen == HOP) {
            pushFrame(acc);
            accLen = 0;
        }
    }
    for (int i = 0; i < DELAY; i++) emitOne(output + i);
}
