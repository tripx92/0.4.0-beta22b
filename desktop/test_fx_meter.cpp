// Индикатор GR: компрессор и гейт отдают снижение уровня в дБ.
#include "Engine.h"
#include <cstdio>
#include <memory>
using namespace mdaw;
static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
int main() {
    auto ep = std::make_unique<Engine>(); Engine& e = *ep; std::vector<float> o(1024);
    e.cmd(OP_TRK_CREATE, 0, TT_INST, -1, 0, 0); e.process(o.data(), 512, nullptr, 0); e.setInstrument(0, 0); e.process(o.data(), 512, nullptr, 0);
    CK(e.setEffect(0, 0, 1), "comp on slot 0"); CK(e.setEffect(0, 1, 11), "gate on slot 1"); e.process(o.data(), 512, nullptr, 0);
    e.cmd(OP_FX_SET, 0, 0, 0, 0.1f, 0); e.cmd(OP_FX_SET, 0, 0, 1, 0.9f, 0);   // порог -54 дБ, ratio ~16
    float m[8]; e.getFxMeters(0, m); CK(m[0] == 0.f, "idle: no reduction");
    float nt[8] = {0, 4, 48, 127, 0, 4, 55, 127}; e.setClipNotes(0, 0, nt, 2, 4.f); e.process(o.data(), 512, nullptr, 0);
    e.cmd(OP_LAUNCH, 0, 0, 0, 0, 0); e.cmd(OP_PLAY, 0, 0, 0, 0, 0);
    float mxC = 0, mxG = 0; for (int i = 0; i < 200; i++) { e.process(o.data(), 512, nullptr, 0); e.getFxMeters(0, m); mxC = std::max(mxC, m[0]); mxG = std::max(mxG, m[1]); }
    printf("GR comp %.2f dB, gate %.2f dB\n", mxC, mxG);
    CK(mxC > 1.f, "compressor reports gain reduction on a loud signal"); CK(m[2] == 0.f && m[3] == 0.f, "empty slots read zero");
    printf(fails ? "FAILED\n" : "ALL OK\n"); return fails;
}
