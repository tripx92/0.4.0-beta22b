// MIDI-клип: Start, Loop Start, Crop, Duplicate Loop, запись с Start.
#include <chrono>
#include <thread>
#include <sstream>
#include <atomic>
#include <mutex>
#include <condition_variable>
#include <sys/mman.h>
#define private public
#include "Engine.h"
#undef private
#include <cstdio>
#include <memory>
#include <vector>
using namespace mdaw;
static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
struct Probe : Instrument {
    std::vector<int> on; std::vector<float> vel; void noteOn(int n, float v) override { on.push_back(n); vel.push_back(v); } void noteOff(int) override {} void allOff() override {}
    void render(float*, float*, int, double) override {}
};
static void run(Engine& e, double beats) { std::vector<float> o(1024); int n = (int)(beats * 60.0 / e.bpm * 48000.0 / 512.0) + 1; for (int i = 0; i < n; i++) e.process(o.data(), 512, nullptr, 0); }
static std::vector<int> play(Engine& e, int T, double beats, Probe*& pr) {
    pr = new Probe(); delete e.trk[T].inst; e.trk[T].inst = pr;
    e.cmd(OP_GLOBALQ, 0, 0, 0, 0, 0); e.cmd(OP_LAUNCH, T, 0, 0, 0, 0); e.cmd(OP_PLAY, 0, 0, 0, 0, 0); run(e, beats); return pr->on;
}
int main() {
    float nt[16] = {0, 1, 60, 100,  1, 1, 61, 100,  2, 1, 62, 100,  3, 1, 63, 100};
    auto mk = [&](Engine& e, int T) { e.cmd(OP_TRK_CREATE, T, TT_INST, -1, 0, 0); run(e, 0.1); e.setClipNotes(T, 0, nt, 4, 4.f); run(e, 0.1); };
    { auto ep = std::make_unique<Engine>(); Engine& e = *ep; e.bpm = 240; mk(e, 0); Probe* p; auto v = play(e, 0, 4.0, p);
      CK(v.size() >= 4 && v[0] == 60 && v[1] == 61 && v[2] == 62 && v[3] == 63, "baseline order 60..63"); }
    { auto ep = std::make_unique<Engine>(); Engine& e = *ep; e.bpm = 240; mk(e, 0);   // Start = 1, Length = 3: 61,62,63 | 61,62,63
      e.cmd(OP_CLIP_SET, 0, 0, 14, 1.f, 0); e.cmd(OP_CLIP_SET, 0, 0, 5, 3.f, 0); run(e, 0.1); Probe* p; auto v = play(e, 0, 9.0, p);
      { printf("start seq:"); for (int x : v) printf(" %d", x); printf("\n"); } CK(v.size() >= 6, "start: enough notes"); if (v.size() >= 6) CK(v[0] == 61 && v[1] == 62 && v[2] == 63 && v[3] == 61 && v[4] == 62 && v[5] == 63, "start=1: 61 62 63 61 62 63");
      bool no60 = true; for (int x : v) if (x == 60) no60 = false; CK(no60, "start=1: note before Start never plays"); }
    { auto ep = std::make_unique<Engine>(); Engine& e = *ep; e.bpm = 240; mk(e, 0);   // Loop Start = 2: 60 61 62 63 | 62 63 | 62 63
      e.cmd(OP_CLIP_SET, 0, 0, 20, 2.f, 0); run(e, 0.1); Probe* p; auto v = play(e, 0, 12.0, p);
      { printf("loop seq:"); for (int x : v) printf(" %d", x); printf("\n"); } CK(v.size() >= 8, "loopStart: enough notes"); if (v.size() >= 8) CK(v[0] == 60 && v[3] == 63 && v[4] == 62 && v[5] == 63 && v[6] == 62 && v[7] == 63, "loopStart=2: second pass returns to beat 2"); }
    { auto ep = std::make_unique<Engine>(); Engine& e = *ep; mk(e, 0);   // Crop: Start 1, Length 2 -> ноты 61@0, 62@1
      e.cmd(OP_CLIP_SET, 0, 0, 14, 1.f, 0); e.cmd(OP_CLIP_SET, 0, 0, 5, 2.f, 0); run(e, 0.1);
      CK(e.cropClip(0, 0), "midi crop ok"); run(e, 0.1); float out[64], info[32]; int cnt = e.getNotes(0, 0, out, 16); e.getClipInfo(0, 0, info);
      CK(cnt == 2 && out[2] == 61 && out[6] == 62 && std::fabs(out[0]) < 1e-4f && std::fabs(out[4] - 1.f) < 1e-4f, "crop: notes 61@0 62@1");
      CK(std::fabs(info[1] - 2.f) < 1e-4f && std::fabs(info[4]) < 1e-4f, "crop: length 2, start 0");
      CK(e.duplicateLoop(0, 0), "dup after crop"); run(e, 0.1); cnt = e.getNotes(0, 0, out, 16); CK(cnt == 4, "dup: 4 notes"); }
    { auto ep = std::make_unique<Engine>(); Engine& e = *ep; mk(e, 0);   // Crop обрезает хвост ноты, выходящей за конец
      float n2[8] = {0, 1, 60, 100, 1.5f, 2.5f, 64, 100}; e.setClipNotes(0, 0, n2, 2, 4.f); run(e, 0.1); e.cmd(OP_CLIP_SET, 0, 0, 5, 2.f, 0); run(e, 0.1);
      CK(e.cropClip(0, 0), "crop tail"); run(e, 0.1); float out[16]; int cnt = e.getNotes(0, 0, out, 16); CK(cnt == 2 && std::fabs(out[4 + 1] - 0.5f) < 1e-4f, "note length clamped to the clip end"); }
    { auto ep = std::make_unique<Engine>(); Engine& e = *ep; e.bpm = 240; mk(e, 0);   // Gain клипа масштабирует velocity: -6 dB -> x0.5
      e.cmd(OP_CLIP_SET, 0, 0, 0, -6.02f, 0); run(e, 0.1); Probe* p; play(e, 0, 4.0, p);
      CK(!p->vel.empty() && std::fabs(p->vel[0] - 100.f / 127.f * 0.5f) < 0.01f, "clip gain scales velocity"); }
    printf(fails ? "FAILED\n" : "ALL OK\n"); return fails;
}
