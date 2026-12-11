#include "Engine.h"
#include <cstdio>
#include <memory>
#include <vector>
using namespace mdaw;
int main(int argc, char** argv) {
    int s = atoi(argv[1]); int secs = atoi(argv[2]);
    auto e = std::make_unique<Engine>(); e->buildDemo();
    std::vector<float> o(512 * 2); e->process(o.data(), 512, nullptr, 0);
    e->cmd(OP_PLAY, 0, 0, 0, 0, 0); e->cmd(OP_LAUNCH_SCENE, s, 0, 0, 0, 0);
    FILE* f = fopen(argv[3], "wb"); int n = secs * 48000 / 512;
    for (int b = 0; b < n; b++) { e->process(o.data(), 512, nullptr, 0); fwrite(o.data(), 4, 1024, f); }
    fclose(f); return 0;
}
