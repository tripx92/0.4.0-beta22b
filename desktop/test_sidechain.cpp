// Compressor: внешний сайдчейн (кик на дорожке 0 просаживает бас на дорожке 1), SC-фильтр, Listen, Pre/Post, детекторы Peak/RMS/Lookahead, отсутствие щелчков.
#include "Engine.h"
#include "Effects.h"
#include <cmath>
#include <cstdio>
#include <memory>
using namespace mdaw;
static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
static float rmsOf(const std::vector<float>& s, int a, int b) { double q = 0; for (int i = a; i < b; i++) q += s[i] * s[i]; return (float)std::sqrt(q / std::max(1, b - a)); }
static float maxStep(const std::vector<float>& s, int a, int b) { float m = 0; for (int i = a + 1; i < b; i++) m = std::max(m, std::fabs(s[i] - s[i - 1])); return m; }

struct Setup { std::unique_ptr<Engine> ep; };
// дорожка 0: Drum Kit (кик по нотам 36 каждые 0.5 с; приглушена, чтобы слышать только эффект); дорожка 1: бас (Wavetable, долгая нота)
static std::unique_ptr<Engine> mk() {
    auto ep = std::make_unique<Engine>(); Engine& e = *ep; std::vector<float> o(1024);
    e.cmd(OP_TRK_CREATE, 0, TT_INST, -1, 0, 0); e.cmd(OP_TRK_CREATE, 1, TT_INST, -1, 0, 0); e.process(o.data(), 512, nullptr, 0);
    e.setInstrument(0, 4); e.setInstrument(1, 0); e.process(o.data(), 512, nullptr, 0);
    e.cmd(OP_INST_SET, 0, 1, 0, 0.f, 0); e.cmd(OP_INST_SET, 0, 8, 0, 1.f, 0); e.process(o.data(), 512, nullptr, 0);   // короткий кик
    e.cmd(OP_TRK_SET, 0, 4, 0, 0.f, 0);   // дорожка 0 приглушена (active = 0): в мастер не идёт, но её pre-fader сигнал доступен сайдчейну
    return ep;
}
static void fx(Engine& e, int i, float v) { e.cmd(OP_FX_SET, 1, 0, i, v, 0); }
static void fxx(Engine& e, int i, float v) { e.cmd(OP_FX_EXT, 1, 0, i, v, 0); }
static std::vector<float> run(Engine& e, double secs, bool kicks) {
    std::vector<float> o(1024), r; int total = (int)(secs * 48000);
    for (int done = 0, nextKick = 0; done < total; done += 512) {
        if (kicks && done >= nextKick) { e.cmd(OP_NOTE_ON, 0, 36, 127, 0, 0); nextKick += 24000; }
        e.process(o.data(), 512, nullptr, 0); for (int i = 0; i < 512; i++) r.push_back(o[i * 2]);
    }
    return r;
}
static void setupComp(Engine& e, bool sc) {
    e.setEffect(1, 0, 1); std::vector<float> o(1024); e.process(o.data(), 512, nullptr, 0);
    fx(e, 0, 0.7f); fx(e, 1, 1.f); fx(e, 2, 0.15f); fx(e, 3, 0.25f); fx(e, 4, 0.f); fx(e, 5, 1.f);
    if (sc) { fxx(e, 0, 1.f); fxx(e, 1, 0.f); }
}
// средний уровень в окне после удара и перед следующим
static void dips(const std::vector<float>& s, float& after, float& before) { after = 0; before = 0; int n = 0; for (int k = 2; k < 6; k++) { int h = k * 24000; after += rmsOf(s, h + 100, h + 1500); before += rmsOf(s, h + 20000, h + 23000); n++; } after /= n; before /= n; }
int main() {
    float aN, bN;
    // 0) базовый уровень баса без компрессора
    { auto ep = mk(); Engine& e = *ep; e.cmd(OP_NOTE_ON, 1, 41, 110, 0, 0); auto s = run(e, 4.0, true); dips(s, aN, bN); printf("no comp: %.4f / %.4f\n", aN, bN); CK(bN > 0.02f, "bass audible"); }
    // 1) внешний сайдчейн: бас проседает на ударе кика
    std::vector<float> base, sc;
    { auto ep = mk(); Engine& e = *ep; setupComp(e, false); e.cmd(OP_NOTE_ON, 1, 41, 110, 0, 0); base = run(e, 4.0, true); }
    { auto ep = mk(); Engine& e = *ep; setupComp(e, true); e.cmd(OP_NOTE_ON, 1, 41, 110, 0, 0); sc = run(e, 4.0, true); float a, b; dips(sc, a, b);
      float dB = 20.f * std::log10(std::max(a, 1e-6f) / std::max(b, 1e-6f)); printf("sidechain: after hit %.4f, recovered %.4f -> dip %.1f dB\n", a, b, dB);
      CK(dB < -6.f, "kick ducks the bass by > 6 dB"); CK(b > bN * 0.7f, "bass recovers between kicks"); }
    // 2) без щелчков: максимальный межсэмпловый шаг сравним с шагом самого баса
    { auto ep = mk(); Engine& e = *ep; e.cmd(OP_NOTE_ON, 1, 41, 110, 0, 0); auto clean = run(e, 4.0, true);
      float m0 = maxStep(clean, 48000, 4 * 48000 - 1), m1 = maxStep(sc, 48000, 4 * 48000 - 1); printf("max step: clean %.5f ducked %.5f\n", m0, m1); CK(m1 < m0 * 2.0f, "no clicks in the duck"); }
    // 3) SC-фильтр: LP 200 Гц сохраняет кик (яма), HP 8 кГц почти вырезает его
    for (int k = 0; k < 2; k++) {
        auto ep = mk(); Engine& e = *ep; setupComp(e, true); fxx(e, 2, k ? 3.f : 1.f); fxx(e, 3, k ? std::log(8000.f / 20.f) / std::log(500.f) : std::log(200.f / 20.f) / std::log(500.f));
        e.cmd(OP_NOTE_ON, 1, 41, 110, 0, 0); auto s = run(e, 4.0, true); float a, b; dips(s, a, b); (k ? aN : bN) = a / std::max(b, 1e-6f); }
    printf("filter: LP200 ratio %.3f, HP8k ratio %.3f\n", bN, aN); CK(bN < 0.7f, "LP200 keeps the kick"); CK(aN > bN * 1.5f, "HP8k removes most of the kick from the detector");
    // 4) Listen: на выходе только сайдчейн (между ударами тишина, хотя бас играет)
    { auto ep = mk(); Engine& e = *ep; setupComp(e, true); fxx(e, 5, 1.f); e.cmd(OP_NOTE_ON, 1, 41, 110, 0, 0); auto s = run(e, 4.0, true); float a, b; dips(s, a, b); printf("listen: after %.4f between %.5f\n", a, b); CK(a > 0.02f, "listen passes the sidechain"); CK(b < 0.03f, "listen mutes the track audio (bass 0.067)"); }
    // 5) Post-fader источник: приглушённая дорожка 0 даёт нулевой post-сигнал -> нет просадки
    { auto ep = mk(); Engine& e = *ep; setupComp(e, true); fxx(e, 1, 1.f); e.cmd(OP_NOTE_ON, 1, 41, 110, 0, 0); auto s = run(e, 4.0, true); float a, b; dips(s, a, b); printf("post-fader of a muted source: %.4f / %.4f\n", a, b); CK(std::fabs(a - b) < 0.2f * b, "post-fader from muted track does not trigger"); }
    // 6) детекторы на отдельном эффекте: Peak быстрее RMS на коротком всплеске; Lookahead пропускает меньше пика
    {
        auto burst = [&](int mode) {
            FxComp c; c.p[0] = 0.4f; c.p[1] = 1.f; c.p[2] = 0.1f; c.p[3] = 0.3f; c.p[4] = 0.f; c.p[5] = 1.f; c.x[6] = (float)mode; FxCtx fc{120.0, 0.0};
            std::vector<float> l(4000, 0.f), r(4000, 0.f); for (int i = 1000; i < 1100; i++) l[i] = r[i] = 0.9f;   // 2 мс импульс
            float pk = 0; for (int b = 0; b < 4000; b += 100) { c.process(l.data() + b, r.data() + b, 100, fc); } for (int i = 0; i < 4000; i++) pk = std::max(pk, std::fabs(l[i])); return std::make_pair(pk, c.meter); };
        auto pkM = burst(0), rmsM = burst(1), laM = burst(2); printf("burst peak out: peak %.3f rms %.3f lookahead %.3f\n", pkM.first, rmsM.first, laM.first);
        CK(rmsM.first > pkM.first * 1.05f, "RMS detector reacts slower than Peak"); CK(laM.first < pkM.first * 0.85f, "Lookahead catches the transient before it passes"); }
    printf(fails ? "FAILED %d\n" : "OK\n", fails); return fails ? 1 : 0;
}
