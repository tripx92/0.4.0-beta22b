// Wavetable Pro (итерация B): OSC C, режим Sampler (loop fwd/ping-pong/one-shot, питч-трекинг), Granular (позиция, питч, плотность), слой Attack, затухание шума, нагрузка CPU.
#include "Engine.h"
#include <chrono>
#include <cmath>
#include <cstdio>
#include <memory>
using namespace mdaw;
static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
static std::unique_ptr<Engine> mk() {
    auto ep = std::make_unique<Engine>(); Engine& e = *ep; std::vector<float> o(1024);
    e.cmd(OP_TRK_CREATE, 0, TT_INST, -1, 0, 0); e.process(o.data(), 512, nullptr, 0); e.setInstrument(0, 7); e.process(o.data(), 512, nullptr, 0); return ep;
}
static void P(Engine& e, int i, float v) { e.cmd(OP_INST_SET, 0, i, 0, v, 0); }
static void X(Engine& e, int id, float v) { e.cmd(OP_INST_SET, 0, 16 + id, 0, v, 0); }
static std::vector<float> grab(Engine& e, int frames) {
    std::vector<float> o(1024), r; r.reserve(frames);
    for (int done = 0; done < frames; done += 512) { e.process(o.data(), 512, nullptr, 0); for (int i = 0; i < 512 && (int)r.size() < frames; i++) r.push_back(o[i * 2]); }
    return r;
}
static float zcFreq(const std::vector<float>& s, int a, int b) { int zc = 0; for (int i = a + 1; i < b; i++) if (s[i - 1] <= 0 && s[i] > 0) zc++; return zc * 48000.f / (float)(b - a); }
static float rmsOf(const std::vector<float>& s, int a, int b) { double q = 0; for (int i = a; i < b; i++) q += s[i] * s[i]; return (float)std::sqrt(q / std::max(1, b - a)); }
static std::vector<float> sine(int frames, float hz) { std::vector<float> v(frames); for (int i = 0; i < frames; i++) v[i] = 0.8f * std::sin(2.f * 3.14159265f * hz * i / 48000.f); return v; }
// изолирует осциллятор: B, Sub, Noise выключены, унисон 1, фильтр открыт
static void solo(Engine& e) { P(e, 2, 0.f); P(e, 4, 0.f); P(e, 5, 0.f); P(e, 7, 1.f); P(e, 10, 0.f); P(e, 12, 1.f); X(e, X_NOISE, 0.f); X(e, X_LEVEL_A, 1.f); X(e, X_LEVEL_C, 0.f); }
static void load(Engine& e, int slot, const std::vector<float>& d, int root) { e.setInstrumentSample(0, d.data(), (int)d.size(), 1, 48000, root + 128 * (slot + 1)); grab(e, 1024); }
int main() {
    // 1) OSC C: уровень 0 по умолчанию (совместимость), при включении добавляет звук на своей высоте
    { auto ep = mk(); Engine& e = *ep; solo(e); X(e, X_LEVEL_A, 0.f); e.cmd(OP_NOTE_ON, 0, 69, 110, 0, 0); auto s0 = grab(e, 24000); float r0 = rmsOf(s0, 8000, 24000);
      X(e, X_LEVEL_C, 1.f); X(e, X_OCT_C, 1.f); X(e, X_TAB_C, 0.f); e.cmd(OP_NOTE_OFF, 0, 69, 0, 0, 0); grab(e, 30000); e.cmd(OP_NOTE_ON, 0, 57, 110, 0, 0); auto s1 = grab(e, 48000);
      float f = zcFreq(s1, 12000, 48000); printf("OSC C off rms %.4f, on %.4f, f %.1f (want 440 from note 57+1oct)\n", r0, rmsOf(s1, 12000, 48000), f);
      CK(r0 < 1e-4f, "OSC C silent at level 0"); CK(rmsOf(s1, 12000, 48000) > 0.02f, "OSC C audible"); CK(std::fabs(f - 440.f) < 8.f, "OSC C follows octave"); }
    // 2) Sampler: питч-трекинг (корень 69 -> нота 81 = 2x)
    { auto ep = mk(); Engine& e = *ep; solo(e); load(e, 0, sine(48000, 440.f), 69); X(e, X_OSCMODE, 2.f); X(e, X_GR + G_ROOT, 69.f); X(e, X_GR + G_LOOP, 1.f);
      float fr[2]; int notes[2] = {69, 81};
      for (int k = 0; k < 2; k++) { e.cmd(OP_NOTE_ON, 0, notes[k], 110, 0, 0); auto s = grab(e, 36000); fr[k] = zcFreq(s, 12000, 36000); e.cmd(OP_NOTE_OFF, 0, notes[k], 0, 0, 0); grab(e, 20000); }
      printf("sampler pitch: %.1f / %.1f\n", fr[0], fr[1]); CK(std::fabs(fr[0] - 440.f) < 8.f, "sampler plays at root"); CK(std::fabs(fr[1] - 880.f) < 16.f, "sampler tracks pitch +12"); }
    // 3) Sampler: петля держит звук дольше сэмпла; one-shot замолкает; ping-pong тоже держит
    { float rl[3];
      for (int k = 0; k < 3; k++) { auto ep = mk(); Engine& e = *ep; solo(e); load(e, 0, sine(4800, 440.f), 69); X(e, X_OSCMODE, 2.f); X(e, X_GR + G_ROOT, 69.f); X(e, X_GR + G_LOOP, (float)k);   // 0 one-shot, 1 fwd, 2 ping-pong
        e.cmd(OP_NOTE_ON, 0, 69, 110, 0, 0); auto s = grab(e, 48000); rl[k] = rmsOf(s, 24000, 48000); }
      printf("sampler tail rms one-shot %.4f fwd %.4f pp %.4f\n", rl[0], rl[1], rl[2]); CK(rl[0] < 1e-3f, "one-shot ends"); CK(rl[1] > 0.1f, "forward loop sustains"); CK(rl[2] > 0.1f, "ping-pong loop sustains"); }
    // 4) Granular: звучит на питче, держится вечно (позиция фиксирована), позиция выбирает участок, плотность меняет уровень
    { auto ep = mk(); Engine& e = *ep; solo(e); std::vector<float> d(48000, 0.f); auto sn = sine(24000, 440.f); for (int i = 0; i < 24000; i++) d[24000 + i] = sn[i];   // первая половина тишина
      load(e, 0, d, 69); X(e, X_OSCMODE, 1.f); X(e, X_GR + G_ROOT, 69.f); X(e, X_GR + G_SPRAY, 0.f); X(e, X_GR + G_SIZE, 0.5f); X(e, X_GR + G_DENS, 0.5f);
      X(e, X_GR + G_POS, 0.2f); e.cmd(OP_NOTE_ON, 0, 69, 110, 0, 0); auto sil = grab(e, 36000); float rs = rmsOf(sil, 12000, 36000);
      e.cmd(OP_NOTE_OFF, 0, 69, 0, 0, 0); grab(e, 30000); X(e, X_GR + G_POS, 0.75f); e.cmd(OP_NOTE_ON, 0, 69, 110, 0, 0); auto snd = grab(e, 96000); float rn = rmsOf(snd, 24000, 96000), f = zcFreq(snd, 24000, 96000);
      printf("granular: silent region %.5f, tone region %.4f, f %.1f\n", rs, rn, f);
      CK(rs < 1e-3f, "granular position selects silent region"); CK(rn > 0.05f, "granular sustains beyond sample end"); CK(std::fabs(f - 440.f) < 22.f, "granular pitch-tracks"); }
    // 5) Granular: spray и jitter размывают высоту (но звук остаётся)
    { auto ep = mk(); Engine& e = *ep; solo(e); load(e, 0, sine(48000, 440.f), 69); X(e, X_OSCMODE, 1.f); X(e, X_GR + G_ROOT, 69.f); X(e, X_GR + G_POS, 0.5f); X(e, X_GR + G_SPRAY, 1.f); X(e, X_GR + G_JIT, 1.f); X(e, X_GR + G_DENS, 1.f);
      e.cmd(OP_NOTE_ON, 0, 69, 110, 0, 0); auto s = grab(e, 48000); float rr = rmsOf(s, 12000, 48000); printf("granular spray+jitter rms %.4f\n", rr); CK(rr > 0.05f && rr < 1.5f, "granular with spray/jitter is stable and audible"); }
    // 6) Attack: сэмпл-клик добавляет транзиент, затем ничего (len)
    { std::vector<float> sw, so;
      for (int k = 0; k < 2; k++) { auto ep = mk(); Engine& e = *ep; solo(e); X(e, X_LEVEL_A, 0.5f);
        if (k) { std::vector<float> clk(480); for (int i = 0; i < 480; i++) clk[i] = std::sin(i * 0.9f) * std::exp(-i / 60.f); load(e, 3, clk, 60); X(e, X_ATK_LVL, 1.f); X(e, X_ATK_LEN, 0.f); }
        e.cmd(OP_NOTE_ON, 0, 60, 127, 0, 0); (k ? sw : so) = grab(e, 4096); }
      std::vector<float> df(300); for (int i = 0; i < 300; i++) df[i] = sw[i] - so[i]; float dr = rmsOf(df, 0, 300), late = 0; for (int i = 2000; i < 4000; i++) late = std::max(late, std::fabs(sw[i] - so[i]));
      printf("attack diff rms %.4f late %.6f\n", dr, late); CK(dr > 0.02f, "attack layer adds transient"); CK(late < 1e-4f, "attack layer ends"); }
    // 7) Noise decay
    { float er[2], lr[2];
      for (int k = 0; k < 2; k++) { auto ep = mk(); Engine& e = *ep; solo(e); X(e, X_LEVEL_A, 0.f); X(e, X_NOISE, 1.f); X(e, X_NOISE_DEC, k ? 0.2f : 0.f);
        e.cmd(OP_NOTE_ON, 0, 60, 127, 0, 0); auto s = grab(e, 48000); er[k] = rmsOf(s, 100, 600); lr[k] = rmsOf(s, 40000, 48000); }
      printf("noise early/late: sustained %.4f/%.4f decaying %.4f/%.5f\n", er[0], lr[0], er[1], lr[1]); CK(lr[0] > er[0] * 0.6f, "noise sustains without decay"); CK(lr[1] < er[1] * 0.1f, "noise decays"); }
    // 8) CPU: 8 нот, три осциллятора в режиме Granular
    { auto ep = mk(); Engine& e = *ep; solo(e); for (int s = 0; s < 3; s++) load(e, s, sine(48000, 220.f), 57);
      for (int o = 0; o < 3; o++) { X(e, X_OSCMODE + o, 1.f); X(e, X_GR + o * G_STRIDE + G_ROOT, 57.f); X(e, X_GR + o * G_STRIDE + G_DENS, 1.f); X(e, X_GR + o * G_STRIDE + G_SIZE, 0.8f); X(e, X_GR + o * G_STRIDE + G_SPRAY, 0.5f); }
      X(e, X_LEVEL_C, 1.f); P(e, 2, 1.f); for (int n = 0; n < 8; n++) e.cmd(OP_NOTE_ON, 0, 48 + n * 3, 100, 0, 0); grab(e, 4800);
      auto t0 = std::chrono::steady_clock::now(); grab(e, 48000 * 2); double sec = std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count();
      printf("granular 8 voices x 3 oscs: %.1f %% of one core (host)\n", 100.0 * sec / 2.0); CK(sec / 2.0 < 0.5, "granular CPU budget"); }
    printf(fails ? "FAILED %d\n" : "OK\n", fails); return fails ? 1 : 0;
}
