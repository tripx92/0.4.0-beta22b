// Хост-тест: Loop Start (возврат петли не в 0) и фейды краёв клипа (Fade In / кроссфейд петли / Fade Out без цикла).
#include "Engine.h"
#include <algorithm>
#include <cmath>
#include <cstdio>
#include <memory>
#include <vector>
using namespace mdaw;
static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
// 8 долей по 24000 кадров (120 BPM, 48 кГц): доля k имеет постоянный уровень 0.1*(k+1)
static std::vector<float> makeClip() { std::vector<float> v(2 * 24000 * 8); for (int k = 0; k < 8; k++) for (int i = 0; i < 24000; i++) v[2 * (k * 24000 + i)] = v[2 * (k * 24000 + i) + 1] = 0.04f * (k + 1); return v; }
struct Run { std::vector<float> out; int onset = -1; };
static Run play(float loopStart, float fadeMs, bool loop, int beats, float fadeIn = 0.f, bool sine = false) {
    auto e = std::make_unique<Engine>(); std::vector<float> o(2048); int T = 10, s = 0;
    e->cmd(OP_TRK_CREATE, T, TT_AUDIO, -1, 0, 0); e->process(o.data(), 256, nullptr, 0);
    auto clip = makeClip(); if (sine) for (int i = 0; i < 24000 * 8; i++) clip[2 * i] = clip[2 * i + 1] = 0.3f * std::sin(2.f * 3.14159265f * 100.f * i / 48000.f);
    /* 100 Гц: целое число периодов на петлю */ e->setClipAudio(T, s, clip.data(), 24000 * 8, 2, 48000, 2.f); e->process(o.data(), 256, nullptr, 0);
    e->cmd(OP_CLIP_SET, T, s, 4, 0.f, 0);              // Warp Off: чистое чтение
    e->cmd(OP_CLIP_SET, T, s, 16, 120.f, 0); e->cmd(OP_CLIP_SET, T, s, 5, 8.f, 0);
    e->cmd(OP_CLIP_SET, T, s, 2, loop ? 1.f : 0.f, 0); e->cmd(OP_CLIP_SET, T, s, 20, loopStart, 0); e->cmd(OP_CLIP_SET, T, s, 21, fadeMs, 0); e->cmd(OP_CLIP_SET, T, s, 22, fadeIn, 0);
    e->cmd(OP_BPM, 0, 0, 0, 120.f, 0); e->cmd(OP_TRK_SET, T, 0, 0, 1.f, 0); e->cmd(OP_PLAY, 0, 0, 0, 0, 0); e->cmd(OP_LAUNCH, T, s, 0, 0, 0);
    Run r; int total = 24000 * beats + 48000 * 4;
    for (int done = 0; done < total; done += 192) { e->process(o.data(), 192, nullptr, 0); for (int i = 0; i < 192; i++) r.out.push_back(o[2 * i]); }
    for (size_t i = 0; i < r.out.size(); i++) if (r.out[i] > 0.002f) { r.onset = (int)i; break; }
    return r;
}
static double meanAt(const Run& r, double beat) { int a = r.onset + (int)(beat * 24000) + 6000, b = a + 12000; double m = 0; for (int i = a; i < b; i++) m += r.out[i]; return m / (b - a); }
int main() {
    // 1. без Loop Start: ... 8-я доля (уровень 0.8), затем снова 1-я (0.1)
    { Run r = play(0.f, 5.f, true, 12); CK(r.onset >= 0, "onset"); double b0 = meanAt(r, 0), b7 = meanAt(r, 7), b8 = meanAt(r, 8);
      printf("plain loop: b0=%.4f b7=%.4f b8=%.4f\n", b0, b7, b8); CK(std::fabs(b8 / b0 - 1.0) < 0.05, "plain loop returns to beat 0"); CK(b7 / b0 > 7.0, "beat 7 is eight times beat 0"); }
    // 2. Loop Start = 4: после доли 8 возвращаемся на 5-ю (уровень 0.5), а не на первую
    { Run r = play(4.f, 5.f, true, 14); double b0 = meanAt(r, 0), b4 = meanAt(r, 4), b8 = meanAt(r, 8), b9 = meanAt(r, 9), b12 = meanAt(r, 12);
      printf("loopStart=4: b0=%.4f b4=%.4f b8=%.4f b9=%.4f b12=%.4f\\n", b0, b4, b8, b9, b12);
      CK(std::fabs(b8 / b4 - 1.0) < 0.05, "after end returns to loop start (beat 4)"); CK(std::fabs(b9 / meanAt(r, 5) - 1.0) < 0.05, "second pass beat 5"); CK(std::fabs(b12 / b4 - 1.0) < 0.05, "periodic with 4-beat loop");
      CK(b0 < b4 * 0.5, "first pass starts from clip start (beat 0 quiet)"); }
    // 3. Fade In (линейный): при 100 мс первые 10 мс заметно тише установившегося, при 0 - сразу полный уровень
    { Run a = play(0.f, 5.f, true, 4, 100.f), b = play(0.f, 5.f, true, 4, 0.f); double ss = a.out[a.onset + 12000];
      double e10 = 0; for (int i = 0; i < 480; i++) e10 += a.out[a.onset + i]; e10 /= 480; double f10 = 0; for (int i = 0; i < 480; i++) f10 += b.out[b.onset + i]; f10 /= 480;
      double mid = a.out[a.onset + 2400];
      printf("fade in: 100ms first10ms=%.4f at50ms=%.4f steady=%.4f  off first10ms=%.4f\n", e10, mid, ss, f10);
      CK(e10 < 0.15 * ss, "100 ms fade-in attenuates the first 10 ms"); CK(std::fabs(mid / ss - 0.5) < 0.12, "fade-in is linear (half level at half time)"); CK(f10 > 0.8 * ss, "fade-in off: attack preserved"); }
    // 4. Fade Out без цикла: последние 50 мс клипа затухают до нуля, и нет скачка
    { Run r = play(0.f, 50.f, false, 8); int endI = r.onset + 8 * 24000; double pre = r.out[endI - 4800], lastv = r.out[endI - 20];
      printf("fade out: before=%.4f at end=%.5f\n", pre, lastv); CK(lastv < 0.05 * pre, "fade-out reaches ~0 at clip end");
      double maxStep = 0; for (int i = endI - 4800; i < endI + 200; i++) maxStep = std::max(maxStep, (double)std::fabs(r.out[i + 1] - r.out[i])); CK(maxStep < 0.01, "no click at the end"); }
    // 5. стык петли на непрерывном сигнале (синус 100 Гц, целое число периодов): без щелчка
    { Run r = play(0.f, 5.f, true, 10, 0.f, true); int j = r.onset + 8 * 24000; double mx = 0, ref = 0; for (int i = j - 400; i < j - 100; i++) ref = std::max(ref, (double)std::fabs(r.out[i + 1] - r.out[i]));
      for (int i = j - 100; i < j + 600; i++) mx = std::max(mx, (double)std::fabs(r.out[i + 1] - r.out[i]));
      printf("loop join (sine): max step %.4f vs normal %.4f\n", mx, ref); CK(mx < ref * 1.6 + 0.002, "loop join without click"); }
    printf(fails ? "FAILED\n" : "ALL OK\n"); return fails ? 1 : 0;
}
