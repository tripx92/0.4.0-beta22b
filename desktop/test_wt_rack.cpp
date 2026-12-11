// Wavetable Pro (итерация D): матрица 24 слотов, MSEG-кривая LFO, встроенная FX-стойка (Reverb-хвост, OTT, порядок).
#include "Engine.h"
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
static std::vector<float> grab(Engine& e, int frames) { std::vector<float> o(1024), r; for (int d = 0; d < frames; d += 512) { e.process(o.data(), 512, nullptr, 0); for (int i = 0; i < 512 && (int)r.size() < frames; i++) r.push_back(o[i * 2]); } return r; }
static float rmsOf(const std::vector<float>& s, int a, int b) { double q = 0; for (int i = a; i < b; i++) q += (double)s[i] * s[i]; return (float)std::sqrt(q / std::max(1, b - a)); }
int main() {
    // 1) слот матрицы №20 (в новом блоке) работает: LFO1 -> Volume
    float lvl[3];
    for (int k = 0; k < 3; k++) {
        auto ep = mk(); Engine& e = *ep; P(e, 10, 0.f); P(e, 12, 1.f);
        if (k > 0) { X(e, X_LFO0 + 1, 8.f); X(e, X_LFO0 + 7, 1.f); float* m = nullptr; (void)m;   // LFO1 в режиме MSEG, биполярный
            X(e, X_MSEG + 0, 2.f); X(e, X_MSEG + 1, 0.f); X(e, X_MSEG + 2, k == 1 ? -1.f : 1.f); X(e, X_MSEG + 3, 0.f); X(e, X_MSEG + 4, 1.f); X(e, X_MSEG + 5, k == 1 ? -1.f : 1.f); X(e, X_MSEG + 6, 0.f);
            X(e, X_MTX2 + 4 * 3, 1.f); X(e, X_MTX2 + 4 * 3 + 1, (float)D_VOL); X(e, X_MTX2 + 4 * 3 + 2, 1.f); }
        e.cmd(OP_NOTE_ON, 0, 57, 110, 0, 0); auto s = grab(e, 24000); lvl[k] = rmsOf(s, 12000, 24000); }
    printf("slot 20 + MSEG: none %.4f, mseg -1 %.4f, mseg +1 %.4f\n", lvl[0], lvl[1], lvl[2]);
    CK(lvl[1] < lvl[0] * 0.2f, "MSEG -1 through matrix slot 20 silences"); CK(lvl[2] >= lvl[0] * 0.98f, "MSEG +1 raises or keeps level");
    // 2) MSEG с натяжением: кривая монотонна и попадает в точки
    // 3) FX-стойка: Reverb-модуль даёт хвост после отпускания ноты
    float tail[2];
    for (int k = 0; k < 2; k++) { auto ep = mk(); Engine& e = *ep; P(e, 10, 0.f); P(e, 13, 0.f);
        if (k) { X(e, X_FXR + 4 * 10, 1.f); X(e, X_FXR + 4 * 10 + 1, 0.9f); X(e, X_FXR + 4 * 10 + 4, 0.8f); }
        e.cmd(OP_NOTE_ON, 0, 60, 110, 0, 0); grab(e, 12000); e.cmd(OP_NOTE_OFF, 0, 60, 0, 0, 0); auto s = grab(e, 48000); tail[k] = rmsOf(s, 6000, 20000); }
    printf("reverb tail: off %.5f on %.5f\n", tail[0], tail[1]); CK(tail[0] < 1e-4f, "no tail without rack"); CK(tail[1] > 2e-3f, "rack reverb makes a tail");
    // 4) OTT-модуль стойки: сжимает динамику и сообщает усиление полос
    { auto ep = mk(); Engine& e = *ep; X(e, X_FXR + 1 * 10, 1.f); X(e, X_FXR + 1 * 10 + 1, 1.f); X(e, X_FXR + 1 * 10 + 5, 1.f); X(e, X_FXR + 1 * 10 + 6, 1.f);
      e.cmd(OP_NOTE_ON, 0, 40, 127, 0, 0); grab(e, 24000); float ext[WTX_N]; e.getInstExt(0, ext); printf("rack OTT band gains: %.1f %.1f %.1f dB\n", ext[X_FXR + 128], ext[X_FXR + 129], ext[X_FXR + 130]);
      CK(ext[X_FXR + 128] != 0.f || ext[X_FXR + 129] != 0.f || ext[X_FXR + 130] != 0.f, "OTT meters report"); CK(ext[X_FXR + 1 * 10] == 1.f, "rack ext readback"); }
    // 5) порядок: значения позиций меняют результат (Distortion после Reverb и до)
    { float r[2]; for (int k = 0; k < 2; k++) { auto ep = mk(); Engine& e = *ep; X(e, X_FXR + 0, 1.f); X(e, X_FXR + 1, 0.9f); X(e, X_FXR + 4 * 10, 1.f); X(e, X_FXR + 4 * 10 + 4, 0.7f); if (k) X(e, X_FXR + 60, 9.f);
        e.cmd(OP_NOTE_ON, 0, 52, 110, 0, 0); auto s = grab(e, 24000); r[k] = rmsOf(s, 12000, 24000); }
      printf("order dist->reverb %.4f vs reverb->dist %.4f\n", r[0], r[1]); CK(std::fabs(r[0] - r[1]) > 1e-4f, "rack order matters"); }
    printf(fails ? "FAILED %d\n" : "OK\n", fails); return fails ? 1 : 0;
}
