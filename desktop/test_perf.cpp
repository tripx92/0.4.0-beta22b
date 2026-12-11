// Хост-тест профайлера: счётчики cpuPeak/slowCalls/lastFrames и распределение времени блоков 192 кадра
// при тяжёлой нагрузке (демо-сет + 4 аудио-дорожки Complex/Beats/Tones с растяжением + анализаторы).
#include "Engine.h"
#include <algorithm>
#include <chrono>
#include <cstdio>
#include <cmath>
#include <memory>
#include <vector>
using namespace mdaw;
static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
struct PF { float v[4]; float operator[](int i) const { return v[i]; } };
static PF pf(Engine* e) { PF p; float cp = 0; e->perfStats(p.v); (void)cp; return p; }
int main() {
    auto e = std::make_unique<Engine>(); e->buildDemo(); std::vector<float> o(4096 * 2);
    e->process(o.data(), 512, nullptr, 0);
    CK(pf(e.get())[3] == 512, "lastFrames");
    std::vector<float> clip(96000 * 2); unsigned r = 5;
    for (size_t i = 0; i < 96000; i++) { r = r * 1664525u + 1013904223u; float nz = ((r >> 9) & 0xffff) / 32768.f - 1.f; float env = std::exp(-(float)(i % 24000) / 3000.f);
        clip[2 * i] = clip[2 * i + 1] = 0.6f * env * std::sin(2 * 3.14159f * 90.f * (i % 24000) / 48000.f) + 0.1f * nz * (i % 12000 < 2000); }
    int modes[4] = {5, 2, 3, 4};
    for (int k = 0; k < 4; k++) { int T = 10 + k; e->cmd(OP_TRK_CREATE, T, TT_AUDIO, -1, 0, 0); e->process(o.data(), 256, nullptr, 0);
        e->setClipAudio(T, 0, clip.data(), 96000, 2, 48000, 2.f); e->process(o.data(), 256, nullptr, 0);
        e->cmd(OP_CLIP_SET, T, 0, 4, (float)modes[k], 0); e->cmd(OP_LAUNCH, T, 0, 0, 0, 0); }
    e->cmd(OP_BPM, 0, 0, 0, 93.f, 0); e->cmd(OP_PLAY, 0, 0, 0, 0, 0); e->analyzerOn.store(true);
    e->perfReset();
    std::vector<double> ms; const int FR = 192; int blocks = 48000 * 12 / FR;
    for (int b = 0; b < blocks; b++) { auto t0 = std::chrono::steady_clock::now(); e->process(o.data(), FR, nullptr, 0);
        ms.push_back(std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t0).count()); }
    PF f = pf(e.get()); std::sort(ms.begin(), ms.end()); double budget = FR * 1000.0 / 48000.0;
    double mean = 0; for (double x : ms) mean += x; mean /= ms.size();
    printf("blocks=%zu budget=%.2f ms mean=%.3f p99=%.3f max=%.3f  cpuPeak=%.1f%% slow=%d\n", ms.size(), budget, mean, ms[ms.size() * 99 / 100], ms.back(), f[1] * 100, (int)f[2]);
    CK(f[3] == FR, "lastFrames 192"); CK(f[1] > 0.f, "cpuPeak measured"); CK(f[0] > 0.f, "cpu avg measured");
    
    size_t over = 0; for (double x : ms) if (x > budget * 0.5) over++;
    CK(ms[ms.size() * 99 / 100] < budget * 0.25, "p99 block under 25% of budget (host, -O1)");
    CK(over * 200 <= ms.size(), "at most 0.5% of blocks over 50% of budget (host scheduler noise allowed)");
    
    printf(fails ? "FAILED\n" : "ALL OK\n"); return fails ? 1 : 0;
}
