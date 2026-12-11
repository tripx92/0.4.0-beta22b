// Хост-тест: диапазон Source BPM 20..420 для всех режимов Warp (конечный звук, нет пиков CPU) и waveformRange.
#include "Engine.h"
#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <memory>
#include <vector>
using namespace mdaw;
static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
int main() {
    std::vector<float> clip(96000 * 2);   // 2 с: затухающие синус-удары каждые 0.5 с
    for (size_t i = 0; i < 96000; i++) { size_t k = i % 24000; float v = 0.7f * std::exp(-(float)k / 4000.f) * std::sin(2 * 3.14159f * 110.f * k / 48000.f); clip[2 * i] = clip[2 * i + 1] = v; }
    // waveformRange: импульс в известном кадре
    { auto e = std::make_unique<Engine>(); std::vector<float> o(1024); e->cmd(OP_TRK_CREATE, 10, TT_AUDIO, -1, 0, 0); e->process(o.data(), 256, nullptr, 0);
      std::vector<float> imp(48000 * 2, 0.f); imp[2 * 30000] = imp[2 * 30000 + 1] = 0.9f;
      e->setClipAudio(10, 0, imp.data(), 48000, 2, 48000, 1.f); e->process(o.data(), 256, nullptr, 0);
      std::vector<float> w(64 * 2); int n = e->waveformRange(10, 0, 29000, 31000, 64, w.data()); CK(n == 48000, "frames");
      int hit = -1; for (int b = 0; b < 64; b++) if (w[b * 2 + 1] > 0.5f) hit = b;
      CK(hit >= 30 && hit <= 33, "impulse bin in range (30000 of 29000..31000 is bin 32)");
      std::vector<float> w2(8 * 2); e->waveformRange(10, 0, 0, 1000, 8, w2.data()); float m = 0; for (float x : w2) m = std::max(m, std::fabs(x)); CK(m < 1e-6f, "silence before impulse");
      e->waveformRange(10, 0, 60000, 70000, 8, w2.data()); CK(std::fabs(w2[0]) < 1e-6f, "range past end is silent"); }
    const double srcs[] = {20, 40, 120, 240, 420};
    for (int mode : {0, 1, 2, 3, 4, 5}) for (double sb : srcs) {
        auto e = std::make_unique<Engine>(); std::vector<float> o(1024); int T = 10;
        e->cmd(OP_TRK_CREATE, T, TT_AUDIO, -1, 0, 0); e->process(o.data(), 256, nullptr, 0);
        e->setClipAudio(T, 0, clip.data(), 96000, 2, 48000, 1.f); e->process(o.data(), 256, nullptr, 0);
        e->cmd(OP_CLIP_SET, T, 0, 4, (float)mode, 0); e->cmd(OP_CLIP_SET, T, 0, 16, (float)sb, 0);
        e->cmd(OP_BPM, 0, 0, 0, 120.f, 0); e->cmd(OP_TRK_SET, T, 0, 0, 1.f, 0); e->cmd(OP_PLAY, 0, 0, 0, 0, 0); e->cmd(OP_LAUNCH, T, 0, 0, 0, 0);
        double worst = 0, sum2 = 0; bool fin = true; int blocks = 48000 * 8 / 192, over = 0; double budget = 192 * 1000.0 / 48000;
        for (int b = 0; b < blocks; b++) { auto t0 = std::chrono::steady_clock::now(); e->process(o.data(), 192, nullptr, 0);
            double ms = std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t0).count(); if (ms > budget * 0.5) over++;
            for (int i = 0; i < 384; i++) { if (!std::isfinite(o[i])) fin = false; sum2 += (double)o[i] * o[i]; worst = std::max(worst, (double)std::fabs(o[i])); } }
        char m[96]; snprintf(m, sizeof m, "mode %d srcBpm %.0f finite", mode, sb); CK(fin, m);
        snprintf(m, sizeof m, "mode %d srcBpm %.0f audible", mode, sb); CK(std::sqrt(sum2 / (blocks * 384.0)) > 0.005, m);
        snprintf(m, sizeof m, "mode %d srcBpm %.0f no CPU spikes (%d blocks)", mode, sb, over); CK(over * 100 <= blocks, m);
    }
    printf(fails ? "FAILED\n" : "ALL OK\n"); return fails ? 1 : 0;
}
