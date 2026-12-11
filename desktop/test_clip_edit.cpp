#include "Engine.h"
#include <cstdio>
#include <cmath>
#include <memory>
#include <vector>
using namespace mdaw;
static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
static void tick(Engine& e) { std::vector<float> o(1024); e.process(o.data(), 512, nullptr, 0); }
int main() {
    auto ep = std::make_unique<Engine>(); Engine& e = *ep; e.buildDemo(); e.cmd(OP_TRK_CREATE, 10, TT_AUDIO, -1, 0, 0); tick(e);
    std::vector<float> clip(96000 * 2); for (int i = 0; i < 96000; i++) clip[2 * i] = clip[2 * i + 1] = (float)i / 96000.f;   // линейная рампа 0..1 за 4 доли при 120 BPM
    e.setClipAudio(10, 0, clip.data(), 96000, 2, 48000, 1.f); tick(e); float info[32]; e.getClipInfo(10, 0, info);
    CK(info[0] == 1 && std::fabs(info[1] - 4.f) < 1e-3f, "clip 4 beats");
    // Crop: Start = 1 доля, Length = 2 доли -> данные 1..3 доли
    e.cmd(OP_CLIP_SET, 10, 0, 14, 1.f, 0); e.cmd(OP_CLIP_SET, 10, 0, 5, 2.f, 0); tick(e);
    CK(e.cropClip(10, 0), "crop ok"); tick(e); e.getClipInfo(10, 0, info);
    CK(std::fabs(info[1] - 2.f) < 1e-3f && std::fabs(info[4]) < 1e-3f, "crop: length 2, start 0");
    std::vector<float> a(96000 * 2); int n = e.copyClipAudio(10, 0, a.data(), 96000);
    CK(n == 48000, "crop: 2 beats = 48000 frames"); CK(std::fabs(a[0] - 0.25f) < 1e-3f && std::fabs(a[2 * 47999] - 0.7499f) < 2e-3f, "crop: content is the source region 1..3 beats");
    // Duplicate Loop: длина x2, содержимое повторено
    CK(e.duplicateLoop(10, 0), "dup ok"); tick(e); e.getClipInfo(10, 0, info); CK(std::fabs(info[1] - 4.f) < 1e-3f, "dup: length 4");
    n = e.copyClipAudio(10, 0, a.data(), 96000); CK(n == 96000, "dup: frames doubled");
    CK(std::fabs(a[2 * 48000] - a[0]) < 1e-5f && std::fabs(a[2 * 60000] - a[2 * 12000]) < 1e-5f, "dup: second half equals first");
    // повтор до предела 4096 долей отклоняется
    e.cmd(OP_CLIP_SET, 10, 0, 5, 3000.f, 0); tick(e); CK(!e.duplicateLoop(10, 0), "dup beyond 4096 beats rejected");
    // MIDI: ноты дублируются
    float nt[8] = {0, 1, 60, 100, 2.5f, 0.5f, 64, 90}; e.cmd(OP_TRK_CREATE, 11, TT_INST, -1, 0, 0); tick(e);
    e.setClipNotes(11, 0, nt, 2, 4.f); tick(e); CK(e.duplicateLoop(11, 0), "midi dup ok"); tick(e);
    float out[64]; int cnt = e.getNotes(11, 0, out, 64); e.getClipInfo(11, 0, info);
    CK(cnt == 4 && std::fabs(info[1] - 8.f) < 1e-3f, "midi: 4 notes, length 8");
    CK(std::fabs(out[4 * 2] - 4.f) < 1e-4f && std::fabs(out[4 * 3] - 6.5f) < 1e-4f && out[4 * 3 + 2] == 64.f, "midi: copies shifted by 4 beats");
    // Транзиенты: атаки в клипе, найденные при загрузке
    { std::vector<float> d(96000 * 2, 0.f); for (int b = 0; b < 4; b++) for (int i = 0; i < 6000; i++) { float v = 0.8f * std::sin(i * 0.12f) * std::exp(-i / 1500.f); d[2 * (b * 24000 + i)] = d[2 * (b * 24000 + i) + 1] = v; }
      e.setClipAudio(10, 1, d.data(), 96000, 2, 48000, 1.f); tick(e); float tr[64]; int k = e.getTransients(10, 1, tr, 64);
      CK(k == 4 || k == 5, "4 hits -> 4 transients"); bool ok = k >= 4; for (int b = 0; b < 4 && ok; b++) { bool f = false; for (int j = 0; j < k; j++) if (std::fabs(tr[j] - b * 24000) < 100) f = true; ok = ok && f; } CK(ok, "transient positions within 2 ms of the hits"); }
    // swapClips: два аудио-слота меняются местами, пустой слот принимает клип
    { std::vector<float> A(48000 * 2, 0.25f), B(48000 * 2, -0.5f); e.setClipAudio(10, 2, A.data(), 48000, 2, 48000, 0.5f); e.setClipAudio(10, 3, B.data(), 48000, 2, 48000, 0.5f); tick(e);
      CK(e.swapClips(10, 2, 10, 3), "swap ok"); tick(e); std::vector<float> a(4000 * 2); e.copyClipAudio(10, 2, a.data(), 4000); CK(std::fabs(a[0] + 0.5f) < 1e-4f, "slot 2 now holds B");
      e.copyClipAudio(10, 3, a.data(), 4000); CK(std::fabs(a[0] - 0.25f) < 1e-4f, "slot 3 now holds A");
      CK(e.swapClips(10, 3, 10, 6), "swap into empty slot"); tick(e); float inf[32]; e.getClipInfo(10, 3, inf); CK(inf[0] == 0.f, "source slot is empty"); e.getClipInfo(10, 6, inf); CK(inf[0] == 1.f, "target slot is filled");
      CK(!e.swapClips(10, 6, 10, 6), "same slot rejected"); }
    printf(fails ? "FAILED\n" : "ALL OK\n"); return fails;
}
