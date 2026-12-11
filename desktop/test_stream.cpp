// Хост-тест Disk Streaming: клип из mmap-файлов на диске звучит бит-в-бит как такой же клип в ОЗУ,
// зацикливание и перемотка (startBeat) проходят без щелчков, ОЗУ почти не растёт даже для 10-минутного файла.
#include "Engine.h"
#include <algorithm>
#include <cmath>
#include <cstdio>
#include <memory>
#include <vector>
#include <unistd.h>
using namespace mdaw;
static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
static long rssKb() { long a = 0, r = 0; FILE* f = fopen("/proc/self/statm", "r"); if (f) { if (fscanf(f, "%ld %ld", &a, &r) != 2) r = 0; fclose(f); } return r * (sysconf(_SC_PAGESIZE) / 1024); }
static void writeF32(const char* p, const std::vector<float>& v) { FILE* f = fopen(p, "wb"); fwrite(v.data(), 4, v.size(), f); fclose(f); }
static std::vector<float> render(bool stream, const char* pl, const char* pr, const std::vector<float>& L, const std::vector<float>& R, int frames, int bars, float startBeat, int seconds) {
    auto e = std::make_unique<Engine>(); std::vector<float> o(2048), out; int T = 10, s = 0;
    e->cmd(OP_TRK_CREATE, T, TT_AUDIO, -1, 0, 0); e->process(o.data(), 256, nullptr, 0);
    if (stream) e->setClipStream(T, s, pl, pr, frames, (float)bars);
    else { std::vector<float> in(2 * (size_t)frames); for (int i = 0; i < frames; i++) { in[2 * i] = L[i]; in[2 * i + 1] = R[i]; } e->setClipAudio(T, s, in.data(), frames, 2, 48000, (float)bars); }
    e->process(o.data(), 256, nullptr, 0);
    e->cmd(OP_CLIP_SET, T, s, 4, 0.f, 0); e->cmd(OP_CLIP_SET, T, s, 16, 120.f, 0); e->cmd(OP_CLIP_SET, T, s, 5, (float)(bars * 4), 0); e->cmd(OP_CLIP_SET, T, s, 2, 1.f, 0);
    if (startBeat > 0) e->cmd(OP_CLIP_SET, T, s, 14, startBeat, 0);
    e->cmd(OP_BPM, 0, 0, 0, 120.f, 0); e->cmd(OP_TRK_SET, T, 0, 0, 1.f, 0); e->cmd(OP_PLAY, 0, 0, 0, 0, 0); e->cmd(OP_LAUNCH, T, s, 0, 0, 0);
    for (int done = 0; done < 48000 * seconds; done += 192) { e->process(o.data(), 192, nullptr, 0); for (int i = 0; i < 192; i++) out.push_back(o[2 * i]); }
    return out;
}
int main() {
    const int sec = 20, N = 48000 * sec, bars = 10;   // 20 с = 40 долей при 120 BPM = 10 тактов
    std::vector<float> L(N), R(N);
    for (int i = 0; i < N; i++) { L[i] = 0.3f * std::sin(2.0 * M_PI * 100.0 * i / 48000.0); R[i] = 0.2f * std::sin(2.0 * M_PI * 250.0 * i / 48000.0); }
    writeF32("/tmp/ts_l.f32", L); writeF32("/tmp/ts_r.f32", R);
    // 1. потоковый == в памяти, 26 с: включает переход через конец петли
    { auto a = render(false, 0, 0, L, R, N, bars, 0.f, 26), b = render(true, "/tmp/ts_l.f32", "/tmp/ts_r.f32", L, R, N, bars, 0.f, 26);
      double md = 0, mx = 0; size_t n = std::min(a.size(), b.size()); for (size_t i = 0; i < n; i++) { md = std::max(md, (double)std::fabs(a[i] - b[i])); mx = std::max(mx, (double)std::fabs(a[i])); }
      printf("stream vs memory: max diff %.7f (peak %.3f), %zu samples\n", md, mx, n); CK(mx > 0.2, "signal present"); CK(md < 1e-5, "streamed playback identical to in-RAM"); }
    // 2. перемотка: старт с 20-й доли (середина файла) и затем зацикливание, нет щелчков (синус 100 Гц: макс. шаг ~ 0.3*2π*100/48000 = 0.0039)
    { auto b = render(true, "/tmp/ts_l.f32", "/tmp/ts_r.f32", L, R, N, bars, 20.f, 30); double ms = 0, ref = 0; size_t first = 0; while (first < b.size() && std::fabs(b[first]) < 1e-4) first++;
      for (size_t i = first + 200; i < first + 4000; i++) ref = std::max(ref, (double)std::fabs(b[i + 1] - b[i]));
      for (size_t i = first + 200; i + 1 < b.size(); i++) ms = std::max(ms, (double)std::fabs(b[i + 1] - b[i]));
      printf("seek+loop: max step %.5f (steady %.5f)\n", ms, ref); CK(ms < ref * 1.15 + 1e-4, "no clicks after seek / loop wrap"); }
    // 3. ОЗУ: 10-минутный файл (2 x 115 МБ) проигрывается, прирост RSS остаётся небольшим
    { const int M = 48000 * 600; std::vector<float> big(M); for (int i = 0; i < M; i++) big[i] = 0.25f * std::sin(2.0 * M_PI * 440.0 * i / 48000.0);
      writeF32("/tmp/ts_bl.f32", big); writeF32("/tmp/ts_br.f32", big); big.clear(); big.shrink_to_fit();
      long r0 = rssKb(); auto e = std::make_unique<Engine>(); std::vector<float> o(2048); int T = 10, s = 0;
      e->cmd(OP_TRK_CREATE, T, TT_AUDIO, -1, 0, 0); e->process(o.data(), 256, nullptr, 0);
      CK(e->setClipStream(T, s, "/tmp/ts_bl.f32", "/tmp/ts_br.f32", M, 300.f), "setClipStream ok"); e->process(o.data(), 256, nullptr, 0);
      e->cmd(OP_CLIP_SET, T, s, 4, 0.f, 0); e->cmd(OP_CLIP_SET, T, s, 16, 120.f, 0); e->cmd(OP_CLIP_SET, T, s, 5, 1200.f, 0); e->cmd(OP_CLIP_SET, T, s, 2, 1.f, 0);
      e->cmd(OP_BPM, 0, 0, 0, 120.f, 0); e->cmd(OP_TRK_SET, T, 0, 0, 1.f, 0); e->cmd(OP_PLAY, 0, 0, 0, 0, 0); e->cmd(OP_LAUNCH, T, s, 0, 0, 0);
      double pk = 0; for (int done = 0; done < 48000 * 20; done += 192) { e->process(o.data(), 192, nullptr, 0); for (int i = 0; i < 192; i++) pk = std::max(pk, (double)std::fabs(o[2 * i])); usleep(0); }
      long r1 = rssKb(); printf("10-min file: RSS +%ld KB, peak %.3f\n", r1 - r0, pk); CK(pk > 0.15, "10-min streamed clip audible"); CK(r1 - r0 < 80000, "RSS growth far below file size (230 MB)"); }
    remove("/tmp/ts_l.f32"); remove("/tmp/ts_r.f32"); remove("/tmp/ts_bl.f32"); remove("/tmp/ts_br.f32");
    printf(fails ? "FAILED\n" : "ALL OK\n"); return fails ? 1 : 0;
}
