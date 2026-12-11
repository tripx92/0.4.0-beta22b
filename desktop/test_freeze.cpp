// Freeze: замороженная MIDI-дорожка молчит и не нагружает процессор; после разморозки звук возвращается; флаг виден в getTrackCfg.
#include "Engine.h"
#include <cstdio>
#include <memory>
using namespace mdaw;
static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
static float peakOf(Engine& e, int blocks) { std::vector<float> o(1024); float pk = 0; for (int b = 0; b < blocks; b++) { e.process(o.data(), 512, nullptr, 0); for (float x : o) pk = std::max(pk, std::fabs(x)); } return pk; }
int main() {
    auto ep = std::make_unique<Engine>(); Engine& e = *ep; std::vector<float> o(1024);
    e.cmd(OP_TRK_CREATE, 0, TT_INST, -1, 0, 0); e.process(o.data(), 512, nullptr, 0); e.setInstrument(0, 0); e.process(o.data(), 512, nullptr, 0);
    float nt[8] = {0, 4, 48, 127, 0, 4, 55, 127}; e.setClipNotes(0, 0, nt, 2, 4.f); e.process(o.data(), 512, nullptr, 0);
    e.cmd(OP_LAUNCH, 0, 0, 0, 0, 0); e.cmd(OP_PLAY, 0, 0, 0, 0, 0);
    CK(peakOf(e, 60) > 0.01f, "audible before freeze");
    e.cmd(OP_TRK_SET, 0, 15, 0, 1.f, 0); e.process(o.data(), 512, nullptr, 0);
    float c[208]; e.getTrackCfg(0, c); CK(c[172] > 0.5f, "frozen flag in cfg");
    for (int i = 0; i < 30; i++) e.process(o.data(), 512, nullptr, 0);   // отпустить хвосты лимитера
    CK(peakOf(e, 60) < 1e-4f, "silent while frozen");
    e.cmd(OP_TRK_SET, 0, 15, 0, 0.f, 0); e.process(o.data(), 512, nullptr, 0); e.getTrackCfg(0, c); CK(c[172] < 0.5f, "unfrozen flag");
    float pk2 = peakOf(e, 400); printf("after %.4f\n", pk2); CK(pk2 > 0.01f, "audible after unfreeze");
    printf(fails ? "FAILED\n" : "ALL OK\n"); return fails;
}
