// snapshot: SNAP_TRK == 9 и счётчик проходов петли (loops) доходит до UI
#include "Engine.h"
#include <cstdio>
#include <memory>
#include <vector>
using namespace mdaw;
int main() {
    int fails = 0;
    if (SNAP_TRK != 9) { printf("FAIL SNAP_TRK=%d\n", SNAP_TRK); fails++; }
    auto e = std::make_unique<Engine>(); std::vector<float> o(2048), in(2 * 48000, 0.2f); int T = 10, s = 0;
    e->cmd(OP_TRK_CREATE, T, TT_AUDIO, -1, 0, 0); e->process(o.data(), 256, nullptr, 0);
    e->setClipAudio(T, s, in.data(), 48000, 2, 48000, 1.f); e->process(o.data(), 256, nullptr, 0);   // 1 такт = 4 доли = 2 с при 120 BPM
    e->cmd(OP_CLIP_SET, T, s, 2, 1.f, 0); e->cmd(OP_BPM, 0, 0, 0, 120.f, 0); e->cmd(OP_PLAY, 0, 0, 0, 0, 0); e->cmd(OP_LAUNCH, T, s, 0, 0, 0);
    std::vector<float> snap(SNAP_SIZE);
    for (int done = 0; done < 48000 * 7; done += 192) e->process(o.data(), 192, nullptr, 0);   // ~3.5 прохода
    e->snapshot(snap.data()); float loops = snap[SNAP_HDR + T * SNAP_TRK + 8], prog = snap[SNAP_HDR + T * SNAP_TRK + 4];
    printf("loops=%.0f progress=%.2f\n", loops, prog);
    if (loops < 2.f || loops > 4.f) { printf("FAIL loops count\n"); fails++; }
    if (prog < 0.f || prog > 1.f) { printf("FAIL progress\n"); fails++; }
    printf(fails ? "FAILED\n" : "ALL OK\n"); return fails ? 1 : 0;
}
