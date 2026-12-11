// Pure Sub: фазовый сброс (одинаковый удар каждый раз), высота основного тона, обертоны, питч-огибающая 808, слой атаки-сэмпла, Duck, нагрузка CPU.
#include "Engine.h"
#include <chrono>
#include <cmath>
#include <cstdio>
#include <memory>
using namespace mdaw;
static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
static std::unique_ptr<Engine> mk(int note = 0) {
    auto ep = std::make_unique<Engine>(); Engine& e = *ep; std::vector<float> o(1024);
    e.cmd(OP_TRK_CREATE, 0, TT_INST, -1, 0, 0); e.process(o.data(), 512, nullptr, 0); e.setInstrument(0, 8); e.process(o.data(), 512, nullptr, 0); return ep;
}
static void P(Engine& e, int i, float v) { e.cmd(OP_INST_SET, 0, i, 0, v, 0); }
static void X(Engine& e, int id, float v) { e.cmd(OP_INST_SET, 0, 16 + id, 0, v, 0); }
static std::vector<float> grab(Engine& e, int frames) {   // моно-сумма мастера
    std::vector<float> o(1024), r; r.reserve(frames);
    for (int done = 0; done < frames; done += 512) { e.process(o.data(), 512, nullptr, 0); for (int i = 0; i < 512 && (int)r.size() < frames; i++) r.push_back(o[i * 2]); }
    return r;
}
static float zcFreq(const std::vector<float>& s, int a, int b) { int zc = 0; for (int i = a + 1; i < b; i++) if (s[i - 1] <= 0 && s[i] > 0) zc++; return zc * 48000.f / (float)(b - a); }
static float rmsOf(const std::vector<float>& s, int a, int b) { double q = 0; for (int i = a; i < b; i++) q += s[i] * s[i]; return (float)std::sqrt(q / std::max(1, b - a)); }
static float binMag(const std::vector<float>& s, int a, int n, float f) { double re = 0, im = 0; for (int i = 0; i < n; i++) { double w = 0.5 - 0.5 * std::cos(2 * M_PI * i / n); double ph = 2 * M_PI * f * (a + i) / 48000.0; re += s[a + i] * w * std::cos(ph); im += s[a + i] * w * std::sin(ph); } return (float)std::sqrt(re * re + im * im); }
int main() {
    // 1) фазовый сброс: две ноты, запущенные в разное время, дают одинаковое начало
    { auto ep = mk(); Engine& e = *ep; P(e, 5, 0.f); P(e, 2, 0.f); P(e, 3, 0.f); P(e, 7, 0.f); P(e, 9, 0.f);   // чистый sine, без питча
      e.cmd(OP_NOTE_ON, 0, 36, 110, 0, 0); grab(e, 4800); e.cmd(OP_NOTE_OFF, 0, 36, 0, 0, 0); grab(e, 48000);   // прогрев (плавный выход фейдера)
      e.cmd(OP_NOTE_ON, 0, 36, 110, 0, 0); auto a = grab(e, 4800); e.cmd(OP_NOTE_OFF, 0, 36, 0, 0, 0); grab(e, 48000);
      e.cmd(OP_NOTE_ON, 0, 36, 110, 0, 0); grab(e, 137); e.cmd(OP_ALL_OFF, 0, 0, 0, 0, 0); grab(e, 20000);
      e.cmd(OP_NOTE_ON, 0, 36, 110, 0, 0); auto b = grab(e, 4800);
      float md = 0; for (int i = 0; i < 4800; i++) md = std::max(md, std::fabs(a[i] - b[i])); printf("phase-reset max diff %.6f\n", md);
      CK(md < 1e-3f, "phase reset: identical onset every note"); CK(rmsOf(a, 1000, 4800) > 0.05f, "audible"); }
    // 2) высота: C1 (36) = 65.4 Гц на Octave 0
    { auto ep = mk(); Engine& e = *ep; P(e, 5, 0.f); P(e, 7, 0.f); P(e, 9, 0.f); P(e, 10, 1.f); P(e, 11, 1.f); e.cmd(OP_NOTE_ON, 0, 36, 110, 0, 0);
      auto s = grab(e, 48000); float f = zcFreq(s, 12000, 48000); printf("pitch %.2f Hz (want 65.41)\n", f); CK(std::fabs(f - 65.41f) < 1.5f, "sub fundamental on pitch"); }
    // 3) обертоны: 2-я гармоника появляется при Harm 2
    { float lo = 0, hi = 0;
      for (int k = 0; k < 2; k++) { auto ep = mk(); Engine& e = *ep; P(e, 5, 0.f); P(e, 9, 0.f); P(e, 10, 1.f); P(e, 11, 1.f); P(e, 4, 1.f); P(e, 2, k ? 0.8f : 0.f); e.cmd(OP_NOTE_ON, 0, 36, 110, 0, 0);
        auto s = grab(e, 48000); float m2 = binMag(s, 16000, 16384, 130.82f), m1 = binMag(s, 16000, 16384, 65.41f); (k ? hi : lo) = m2 / m1; }
      printf("h2/h1 off %.4f on %.4f\n", lo, hi); CK(hi > lo * 5.f && hi > 0.1f, "harmonic 2 adds energy at 2f"); }
    // 4) питч-огибающая: в начале выше, чем в конце
    { auto ep = mk(); Engine& e = *ep; P(e, 5, 1.f); P(e, 6, 0.5f); P(e, 2, 0.f); P(e, 7, 0.f); P(e, 9, 0.f); P(e, 10, 1.f); P(e, 11, 1.f); e.cmd(OP_NOTE_ON, 0, 36, 110, 0, 0);
      auto s = grab(e, 48000); float f0 = zcFreq(s, 100, 2000), f1 = zcFreq(s, 30000, 46000); printf("808 pitch env: %.1f -> %.1f Hz\n", f0, f1); CK(f0 > f1 * 1.6f && std::fabs(f1 - 65.41f) < 3.f, "808 pitch drop to the note"); }
    // 5) слой атаки: сэмпл-клик слышен в первых миллисекундах
    { std::vector<float> sw, so;
      for (int k = 0; k < 2; k++) { auto ep = mk(); Engine& e = *ep; P(e, 5, 0.f); P(e, 9, 0.f); P(e, 10, 1.f); P(e, 11, 1.f); P(e, 15, 0.3f);
        if (k) { std::vector<float> clk(480); for (int i = 0; i < 480; i++) clk[i] = std::sin(i * 0.9f) * std::exp(-i / 60.f); e.setInstrumentSample(0, clk.data(), 480, 1, 48000, 60); X(e, PSX_LAYER_LVL, 1.f); X(e, PSX_LAYER_LEN, 1.f); X(e, PSX_LAYER_PITCH, 0.5f); }
        e.process(std::vector<float>(1024).data(), 512, nullptr, 0); e.cmd(OP_NOTE_ON, 0, 36, 127, 0, 0); auto s = grab(e, 4096); (k ? sw : so) = s; }
      std::vector<float> df(300); for (int i = 0; i < 300; i++) df[i] = sw[i] - so[i]; float dr = rmsOf(df, 0, 300), late = 0; for (int i = 2000; i < 4000; i++) late = std::max(late, std::fabs(sw[i] - so[i]));
      printf("layer diff rms %.4f, late diff %.6f\n", dr, late); CK(dr > 0.02f, "attack sample layer adds transient"); CK(late < 1e-4f, "layer ends after its length"); }
    // 6) Duck: уровень на доле ниже, чем перед следующей
    { auto ep = mk(); Engine& e = *ep; P(e, 5, 0.f); P(e, 7, 0.f); P(e, 9, 0.f); P(e, 10, 1.f); P(e, 11, 1.f); P(e, 13, 1.f); P(e, 14, 0.5f); X(e, PSX_DUCKRATE, 0.f);
      e.cmd(OP_BPM, 0, 0, 0, 120.f, 0); e.cmd(OP_PLAY, 0, 0, 0, 0, 0); e.cmd(OP_NOTE_ON, 0, 48, 127, 0, 0); auto s = grab(e, 48000 * 2);
      int beatLen = 24000; float dip = 1e9, top = 0; for (int b = 1; b < 3; b++) { dip = std::min(dip, rmsOf(s, b * beatLen + 100, b * beatLen + 1500)); top = std::max(top, rmsOf(s, b * beatLen + 20000, b * beatLen + 22500)); }
      printf("duck: dip %.4f vs open %.4f\n", dip, top); CK(dip < top * 0.5f, "duck pumps down at each quarter"); }
    // 7) моно/легато: нота-легато не перезапускает фазу, глиссандо меняет высоту
    { auto ep = mk(); Engine& e = *ep; P(e, 5, 0.f); P(e, 7, 0.f); P(e, 9, 0.f); P(e, 10, 1.f); P(e, 11, 1.f); X(e, PSX_MONO, 1.f); X(e, PSX_GLIDE, 0.2f);
      e.cmd(OP_NOTE_ON, 0, 36, 110, 0, 0); grab(e, 24000); e.cmd(OP_NOTE_ON, 0, 43, 110, 0, 0); auto s = grab(e, 48000); float f = zcFreq(s, 30000, 48000); printf("mono glide end %.1f Hz (want 98.0)\n", f); CK(std::fabs(f - 98.0f) < 3.f, "mono legato glides to the new note"); }
    // 8) CPU: 4 одновременных ноты с питчем, обертонами, сэмплом и duck
    { auto ep = mk(); Engine& e = *ep; P(e, 2, 0.6f); P(e, 3, 0.6f); P(e, 5, 0.6f); P(e, 7, 0.5f); P(e, 13, 0.5f); P(e, 10, 1.f); P(e, 11, 1.f);
      e.cmd(OP_PLAY, 0, 0, 0, 0, 0); for (int n : {36, 40, 43, 47}) e.cmd(OP_NOTE_ON, 0, n, 110, 0, 0);
      std::vector<float> o(1024); e.process(o.data(), 512, nullptr, 0); auto t0 = std::chrono::steady_clock::now(); int blocks = 800; for (int i = 0; i < blocks; i++) e.process(o.data(), 512, nullptr, 0);
      double sec = std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count(); double pct = 100.0 * sec / (blocks * 512.0 / 48000.0); printf("CPU: %.2f%% of block budget (host -O1, 4 voices)\n", pct); CK(pct < 15.0, "Pure Sub CPU budget"); }
    printf(fails ? "FAILED\n" : "ALL OK\n"); return fails;
}
