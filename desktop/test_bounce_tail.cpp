// Bounce с хвостом: wrapTail накладывает хвост на начало петли (длина клипа не растёт), без wrapTail хвост входит в длину клипа.
#include "Engine.h"
#include <cstdio>
#include <memory>
using namespace mdaw;
static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
static std::unique_ptr<Engine> mk() {
    auto ep = std::make_unique<Engine>(); Engine& e = *ep; std::vector<float> o(1024);
    e.cmd(OP_TRK_CREATE, 0, TT_INST, -1, 0, 0); e.cmd(OP_TRK_CREATE, 1, TT_AUDIO, -1, 0, 0); e.process(o.data(), 512, nullptr, 0); e.setInstrument(0, 0); e.process(o.data(), 512, nullptr, 0);
    e.setEffect(0, 0, 9); e.process(o.data(), 512, nullptr, 0);
    float nt[4] = {0, 1, 60, 127}; e.setClipNotes(0, 0, nt, 1, 4.f); e.process(o.data(), 512, nullptr, 0);
    return ep;
}
int main() {
    std::vector<float> o(1024); float inf[32];
    {   auto ep = mk(); Engine& e = *ep; RenderJob j; j.source = 1; j.srcTrack = 0; j.startScene = 0; j.beats = 4; j.tailSec = 2.0; j.preFader = true; j.ignoreMute = true; j.wrapTail = true;
        int r = e.bounceToClip(j, 1, 0); e.process(o.data(), 512, nullptr, 0); e.process(o.data(), 512, nullptr, 0); e.getClipInfo(1, 0, inf);
        printf("wrap: r=%d len=%.3f frames=%.0f bpm=%.2f\n", r, inf[1], inf[3], inf[2]);
        CK(r > 0 && std::fabs(inf[1] - 4.f) < 1e-3f, "wrap keeps clip length"); CK(std::fabs(inf[3] - 96000.f) < 8.f, "wrap frames == 4 beats @120"); }
    {   auto ep = mk(); Engine& e = *ep; RenderJob j; j.source = 1; j.srcTrack = 0; j.startScene = 0; j.beats = 4; j.tailSec = 2.0; j.preFader = true; j.ignoreMute = true; j.wrapTail = false;
        int r = e.bounceToClip(j, 1, 0); e.process(o.data(), 512, nullptr, 0); e.process(o.data(), 512, nullptr, 0); e.getClipInfo(1, 0, inf);
        printf("nowrap: r=%d len=%.3f frames=%.0f bpm=%.2f\n", r, inf[1], inf[3], inf[2]);
        CK(r > 0 && std::fabs(inf[1] - 8.f) < 1e-3f, "no-wrap clip includes tail (4+4 beats)"); CK(std::fabs(inf[3] - 192000.f) < 8.f, "no-wrap frames = 8 beats"); CK(std::fabs(inf[2] - 120.f) < 0.1f, "srcBpm stays 120"); }
    printf(fails ? "FAILED\n" : "ALL OK\n"); return fails;
}
