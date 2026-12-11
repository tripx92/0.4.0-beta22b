#include "Engine.h"
#include <cstdio>
#include <memory>
#include <cmath>
using namespace mdaw;
int main() {
    auto e = std::make_unique<Engine>(); e->buildDemo();
    std::vector<float> o(1024); e->process(o.data(), 512, nullptr, 0);
    for (int src : {0, 1, 2}) {
        RenderJob j; j.source = 1; j.srcTrack = src; j.startScene = 2; j.beats = 16; j.tailSec = 0; j.preFader = true; j.bits = 24; j.normalize = false;
        int dst = 8;
        e->cmd(OP_TRK_CREATE, dst, TT_AUDIO, -1, 0, 0); e->process(o.data(), 512, nullptr, 0);
        int r = e->bounceToClip(j, dst, 2);
        e->process(o.data(), 512, nullptr, 0);
        float c[32]; bool ok = e->getClipInfo(dst, 2, c);
        printf("src %d ret %d info ok %d type %.0f len %.2f frames %.0f\n", src, r, ok, c[0], c[1], c[3]);
        e->cmd(OP_STOP_ALL,0,0,0,0,0); e->cmd(OP_TRK_SET, 0, 6, 0, 0, 0);
        e->cmd(OP_PLAY,0,0,0,0,0); e->cmd(OP_LAUNCH, dst, 2, 0, 0, 0);
        double ss = 0; float pk = 0; for (int b = 0; b < 400; b++) { e->process(o.data(), 512, nullptr, 0); for (int i = 0; i < 1024; i++) { ss += o[i]*o[i]; pk = std::max(pk, std::fabs(o[i])); } }
        printf("   playback rms %.4f peak %.3f\n", std::sqrt(ss / (400 * 1024)), pk);
        e->cmd(OP_TRK_DELETE, dst, 0, 0, 0, 0); e->process(o.data(), 512, nullptr, 0);
    }
}
