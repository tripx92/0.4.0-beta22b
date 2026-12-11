// 3-полосный OTT и стойка Multi-FX: реконструкция без сжатия, нисходящая/восходящая компрессия по полосам, порядок модулей, модуляция LFO, Mix, CPU.
#include "Effects.h"
#include <chrono>
#include <cmath>
#include <cstdio>
using namespace mdaw;
static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
static float rmsOf(const std::vector<float>& s, int a, int b) { double q = 0; for (int i = a; i < b; i++) q += (double)s[i] * s[i]; return (float)std::sqrt(q / std::max(1, b - a)); }
static std::vector<float> tone(float hz, float amp, int n, int off = 0) { std::vector<float> v(n); for (int i = 0; i < n; i++) v[i] = amp * std::sin(2.f * 3.14159265f * hz * (i + off) / 48000.f); return v; }
static void run(Effect& e, std::vector<float>& l, std::vector<float>& r) { FxCtx c{120.0, 0.0}; for (size_t i = 0; i + 64 <= l.size(); i += 64) e.process(l.data() + i, r.data() + i, 64, c); }
static float db(float x) { return 20.f * std::log10(std::max(x, 1e-9f)); }
int main() {
    // 1) depth 0, нулевые усиления: сумма полос по амплитуде = вход (LR4 + выравнивание фазы)
    for (float hz : {50.f, 500.f, 5000.f}) {
        FxOtt o; o.p[0] = 0.f; o.p[4] = 0.f; o.p[5] = 0.f; auto l = tone(hz, 0.3f, 48000), r = l; run(o, l, r);
        float d = db(rmsOf(l, 24000, 48000)) - db(0.3f / 1.4142f); printf("flat %5.0f Hz: %+.2f dB\n", hz, d); CK(std::fabs(d) < 0.6f, "bands sum flat");
    }
    // 2) нисходящая: громкий тон сжимается
    { FxOtt o; o.p[0] = 1.f; o.p[5] = 1.f; o.p[4] = 0.f; auto l = tone(500.f, 0.5f, 96000), r = l; run(o, l, r); float d = db(rmsOf(l, 48000, 96000)) - db(0.5f / 1.4142f); printf("downward: %+.1f dB\n", d); CK(d < -5.f, "loud signal is compressed down"); }
    // 3) восходящая: тихий тон подтягивается
    { FxOtt o; o.p[0] = 1.f; o.p[4] = 1.f; o.p[5] = 0.f; auto l = tone(500.f, 0.003f, 96000), r = l; run(o, l, r); float d = db(rmsOf(l, 48000, 96000)) - db(0.003f / 1.4142f); printf("upward: %+.1f dB\n", d); CK(d > 6.f, "quiet signal is boosted"); }
    // 4) динамический диапазон сужается (OTT): разница громкий/тихий меньше исходных 44 дБ
    { float lv[2]; float amp[2] = {0.5f, 0.003f}; for (int k = 0; k < 2; k++) { FxOtt o; o.p[0] = 1.f; o.p[4] = 1.f; o.p[5] = 1.f; auto l = tone(500.f, amp[k], 96000), r = l; run(o, l, r); lv[k] = db(rmsOf(l, 48000, 96000)); }
      printf("range: in %.1f dB -> out %.1f dB\n", db(amp[0] / amp[1]), lv[0] - lv[1]); CK(lv[0] - lv[1] < 30.f, "OTT narrows the dynamic range"); }
    // 5) полосы независимы: громкий бас + тихие верха -> low режется, high подтягивается
    { FxOtt o; o.p[0] = 1.f; o.p[4] = 1.f; o.p[5] = 1.f; auto l = tone(60.f, 0.5f, 96000), h = tone(6000.f, 0.003f, 96000); for (size_t i = 0; i < l.size(); i++) l[i] += h[i]; auto r = l; run(o, l, r);
      printf("bands: low %+.1f dB, mid %+.1f, high %+.1f\n", o.core.gDb[0], o.core.gDb[1], o.core.gDb[2]); CK(o.core.gDb[0] < -3.f, "low band reduced"); CK(o.core.gDb[2] > 3.f, "high band boosted"); }
    // 6) Multi-FX: Mix = 0 -> вход без изменений; порядок модулей меняет результат; LFO-модуляция; метры
    { FxMulti m; auto l = tone(300.f, 0.4f, 48000), r = l, l0 = l; m.setExt(124, 0.f); m.setExt(1 * 10, 1.f); run(m, l, r); float md = 0; for (size_t i = 0; i < l.size(); i++) md = std::max(md, std::fabs(l[i] - l0[i])); CK(md < 1e-4f, "Mix 0 passes dry"); }
    { auto make = [&](bool swap) { FxMulti m; m.setExt(0, 1.f); m.setExt(1 * 10, 1.f); m.setExt(4 * 10, 1.f);   // Dist + OTT + Reverb
        if (swap) { m.setExt(60 + 4, -1.f); }   // Reverb в начало цепи
        auto l = tone(220.f, 0.4f, 48000), r = l; run(m, l, r); return rmsOf(l, 24000, 48000); };
      float a = make(false), b = make(true); printf("order: %.4f vs %.4f\n", a, b); CK(std::fabs(a - b) > 1e-4f, "module order changes the sound"); }
    { FxMulti m; m.setExt(1 * 10, 1.f); m.setExt(100, 1.f); m.setExt(101, 1.f + 1 * 8 + 0); m.setExt(102, 1.f);   // LFO1 -> параметр 0 (Depth) модуля OTT
      m.setExt(70, 0.8f); auto l = tone(300.f, 0.4f, 96000), r = l; float mn = 9, mx = -9; FxCtx c{120.0, 0.0}; for (size_t i = 0; i + 64 <= l.size(); i += 64) { m.process(l.data() + i, r.data() + i, 64, c); mn = std::min(mn, m.getExt(132)); mx = std::max(mx, m.getExt(132)); }
      printf("LFO1 range %.2f..%.2f\n", mn, mx); CK(mx - mn > 1.5f, "LFO runs"); }
    // 7) CPU: OTT и Multi-FX со всеми модулями (host, доля одного ядра при 48 кГц)
    { FxOtt o; std::vector<float> l = tone(200.f, 0.3f, 48000 * 2), r = l; auto t0 = std::chrono::steady_clock::now(); run(o, l, r); double s = std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count(); printf("OTT: %.1f %% of one core\n", 100.0 * s / 2.0); CK(s / 2.0 < 0.1, "OTT cpu"); }
    { FxMulti m; for (int k = 0; k < 6; k++) m.setExt(k * 10, 1.f); std::vector<float> l = tone(200.f, 0.3f, 48000 * 2), r = l; auto t0 = std::chrono::steady_clock::now(); run(m, l, r); double s = std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count(); printf("Multi-FX all 6 modules: %.1f %% of one core\n", 100.0 * s / 2.0); CK(s / 2.0 < 0.35, "Multi-FX cpu"); }
    printf(fails ? "FAILED %d\n" : "OK\n", fails); return fails ? 1 : 0;
}
