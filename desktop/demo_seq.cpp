#include "Engine.h"
#include <cstdio>
#include <memory>
#include <vector>
using namespace mdaw;
int main() {
    auto e = std::make_unique<Engine>(); e->buildDemo();
    std::vector<float> o(1024); e->process(o.data(), 512, nullptr, 0);
    e->cmd(OP_PLAY, 0, 0, 0, 0, 0);
    double bar = 16.0 * 60.0 / 175.0;   // 4 такта клипа, сек
    int plan[][2] = {{0, 1}, {1, 1}, {2, 2}, {3, 1}, {4, 2}, {5, 1}};
    FILE* f = fopen("/tmp/demo_seq.f32", "wb");
    for (auto& p : plan) { e->cmd(OP_LAUNCH_SCENE, p[0], 0, 0, 0, 0); int n = (int)(p[1] * bar * 48000 / 512); for (int b = 0; b < n; b++) { e->process(o.data(), 512, nullptr, 0); fwrite(o.data(), 4, 1024, f); } }
    fclose(f);
}
