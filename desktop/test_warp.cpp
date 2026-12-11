// Хост-тест Warp: синус и ударные импульсы при растяжении 0.75x и 1.35x, Re-Pitch = Off при совпадении темпов.
#include "Engine.h"
#include <chrono>
#include <cstdio>
#include <cmath>
#include <memory>
#include <vector>
using namespace mdaw;
static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
static const double PI = 3.14159265358979;
enum { OFF = 0, REPITCH = 1, BEATS = 2, TONES = 3, TEXTURE = 4, COMPLEX = 5 };

// Рендер: клип (stereo interleaved, 2 с = 4 доли при 120 BPM), режим warp, темп bpm; возвращает левый канал, длиной sec секунд.
static std::vector<float> render(const std::vector<float>& clip, int mode, double bpm, double sec, double bars = 1.0) {
    auto e = std::make_unique<Engine>(); e->buildDemo(); int T = 10, S = 0;
    e->cmd(OP_TRK_CREATE, T, TT_AUDIO, -1, 0, 0); std::vector<float> o(512 * 2); e->process(o.data(), 512, nullptr, 0);
    e->setClipAudio(T, S, clip.data(), (int)clip.size() / 2, 2, 48000, (float)bars); e->process(o.data(), 512, nullptr, 0);
    e->cmd(OP_CLIP_SET, T, S, 4, (float)mode, 0); e->cmd(OP_BPM, 0, 0, 0, (float)bpm, 0);
    e->cmd(OP_TRK_SET, T, 0, 0, 1.0f, 0);   // громкость 1
    e->cmd(OP_PLAY, 0, 0, 0, 0, 0); e->cmd(OP_LAUNCH, T, S, 0, 0, 0);
    int n = (int)(sec * 48000); std::vector<float> out; out.reserve(n);
    for (int b = 0; b < n / 512; b++) { e->process(o.data(), 512, nullptr, 0); for (int i = 0; i < 512; i++) out.push_back(o[i * 2]); }
    return out;
}
static double rms(const std::vector<float>& v, size_t a, size_t b) { double s = 0; for (size_t i = a; i < b && i < v.size(); i++) s += (double)v[i] * v[i]; return std::sqrt(s / std::max<size_t>(1, b - a)); }
static std::vector<float> sineClip(double f, double sec, double amp) { size_t n = (size_t)(sec * 48000); std::vector<float> c(n * 2); for (size_t i = 0; i < n; i++) c[2 * i] = c[2 * i + 1] = (float)(amp * std::sin(2 * PI * f * i / 48000.0)); return c; }
static std::vector<float> drumClip(double sec, double bpm) {   // 4 удара на долях: гладкий бочечный "бум" + хэт-шум на 8-х
    size_t n = (size_t)(sec * 48000); std::vector<float> c(n * 2, 0.f); unsigned r = 7;
    for (int b = 0; b < 4; b++) {
        size_t s0 = (size_t)(b * 60.0 / bpm * 48000); double ph = 0;
        for (size_t i = 0; i < 12000 && s0 + i < n; i++) { double t = i / 48000.0; double f = 50 + 110 * std::exp(-t * 40); ph += 2 * PI * f / 48000.0; float v = (float)(0.9 * std::sin(ph) * std::exp(-t * 12.0)); c[2 * (s0 + i)] += v; c[2 * (s0 + i) + 1] += v; }
    }
    (void)r; return c;
}
// Позиции атак: первый отсчёт, где огибающая превышает порог, с мёртвой зоной 80 мс
static std::vector<double> onsets(const std::vector<float>& v, double thr, double dead = 0.0) {   // фронт огибающей через порог; перевооружение после спада ниже 30% порога
    std::vector<double> o; double env = 0; bool armed = true;
    for (size_t i = 0; i < v.size(); i++) { double a = std::fabs(v[i]); env = std::max(a, env * 0.998);
        if (armed && a > thr) { o.push_back(i / 48000.0); armed = false; } else if (!armed && env < thr * 0.3) armed = true; }
    return o;
}
static double maxJump(const std::vector<float>& v, size_t a, size_t b) { double m = 0; for (size_t i = a + 1; i < b && i < v.size(); i++) m = std::max(m, (double)std::fabs(v[i] - v[i - 1])); return m; }
static double zeroCrossFreq(const std::vector<float>& v, size_t a, size_t b) { int z = 0; for (size_t i = a + 1; i < b; i++) if (v[i - 1] < 0 && v[i] >= 0) z++; return z / ((b - a) / 48000.0); }

int main() {
    // ---------- синус 220 Гц, целое число периодов в петле (2 с = 440 периодов)
    auto sine = sineClip(220.0, 2.0, 0.5); const double inRms = rms(render(sine, OFF, 120.0, 2.0), 14400, 96000), expectJump = maxJump(render(sine, OFF, 120.0, 2.0), 14400, 96000);   // эталон: режим Off на том же тракте
    for (double ratio : {0.75, 1.35}) {
        double bpm = 120.0 * ratio; double loopSec = 2.0 / ratio;
        for (int mode : {COMPLEX, TONES, BEATS}) {
            auto o = render(sine, mode, bpm, loopSec * 4.0);
            size_t a = (size_t)(0.3 * 48000), b = o.size();
            double r = rms(o, a, b), db = 20 * std::log10(r / inRms);
            char m[128];
            snprintf(m, sizeof m, "sine mode %d ratio %.2f: RMS within 1 dB (%.2f dB)", mode, ratio, db); CK(std::fabs(db) < 1.0, m);
            double f = zeroCrossFreq(o, a, b); snprintf(m, sizeof m, "sine mode %d ratio %.2f: pitch preserved (%.1f Hz)", mode, ratio, f); CK(std::fabs(f - 220.0) < 4.0, m);
            double j = maxJump(o, a, b); snprintf(m, sizeof m, "sine mode %d ratio %.2f: no clicks (jump %.4f vs %.4f)", mode, ratio, j, expectJump); CK(j < expectJump * 2.2, m);
        }
    }
    // ---------- ударные: 4 удара на 4 долях
    for (double ratio : {0.75, 1.35}) {
        double bpm = 120.0 * ratio, beat = 60.0 / bpm, loopSec = 4 * beat;
        auto drums = drumClip(2.0, 120.0);
        auto o = render(drums, BEATS, bpm, loopSec * 3.0 + 0.2);
        auto on = onsets(o, 0.25);
        char m[160]; snprintf(m, sizeof m, "beats ratio %.2f: 12 onsets in 3 loops, got %d", ratio, (int)on.size()); CK(on.size() >= 12 && on.size() <= 13, m);
        double worst = 0; for (size_t i = 0; i < on.size() && i < 12; i++) worst = std::max(worst, std::fabs(on[i] - i * beat));
        snprintf(m, sizeof m, "beats ratio %.2f: onsets on the grid (worst %.1f ms)", ratio, worst * 1000); CK(worst < 0.006, m);
        for (size_t i = 1; i < on.size(); i++) if (on[i] - on[i - 1] < beat * 0.8) { CK(false, "beats: doubled attack"); break; }
        // пик каждой атаки сохраняется (острота как у Off): первый удар не слабее 85% исходного пика
        double pk = 0; for (size_t i = 0; i < (size_t)(0.1 * 48000) && i < o.size(); i++) pk = std::max(pk, (double)std::fabs(o[i]));
        snprintf(m, sizeof m, "beats ratio %.2f: attack peak kept (%.2f)", ratio, pk); CK(pk > 0.55, m);
        double j = maxJump(o, 4800, o.size()); snprintf(m, sizeof m, "beats ratio %.2f: no loop clicks (jump %.3f)", ratio, j); CK(j < 0.2, m);
        // потеря RMS: по сравнению с исходником на тех же участках (энергия удара не должна проседать)
        double r0 = rms(drums, 0, 12000), r1 = rms(o, 0, 12000); snprintf(m, sizeof m, "beats ratio %.2f: first hit energy %.2f vs %.2f", ratio, r1, r0); CK(r1 > 0.8 * r0, m);
        // Complex: громкость сохраняется, щелчков нет
        auto oc = render(drums, COMPLEX, bpm, loopSec * 3.0);
        double rc = rms(oc, 48000 / 2, oc.size()), r2 = rms(o, 48000 / 2, o.size()); snprintf(m, sizeof m, "complex ratio %.2f: RMS comparable to beats (%.3f vs %.3f)", ratio, rc, r2); CK(rc > 0.5 * r2 && rc < 2.0 * r2, m);
        CK(maxJump(oc, 4800, oc.size()) < 0.25, "complex drums: no clicks");
    }
    // ---------- Re-Pitch при совпадении темпов = Off (поэлементно)
    { auto clip = sineClip(330.0, 2.0, 0.6); auto a = render(clip, OFF, 120.0, 1.5), b = render(clip, REPITCH, 120.0, 1.5);
      double d = 0; for (size_t i = 2000; i < a.size(); i++) d = std::max(d, (double)std::fabs(a[i] - b[i])); char m[96]; snprintf(m, sizeof m, "Re-Pitch == Off at equal tempo (max diff %.5f)", d); CK(d < 2e-3, m); }
    // Re-Pitch меняет высоту пропорционально темпу
    { auto clip = sineClip(220.0, 2.0, 0.5); auto o = render(clip, REPITCH, 150.0, 2.0); double f = zeroCrossFreq(o, 4800, o.size()); char m[96]; snprintf(m, sizeof m, "Re-Pitch pitch follows tempo (%.1f vs 275)", f); CK(std::fabs(f - 275.0) < 4.0, m); }
    // Beats при равных темпах: почти сквозное воспроизведение (Beats == Off)
    { auto clip = drumClip(2.0, 120.0); auto a = render(clip, OFF, 120.0, 1.8), b = render(clip, BEATS, 120.0, 1.8);
      double d = 0; for (size_t i = 3000; i < a.size(); i++) d = std::max(d, (double)std::fabs(a[i] - b[i])); char m[96]; snprintf(m, sizeof m, "Beats == Off at equal tempo (max diff %.4f)", d); CK(d < 0.08, m); }
    // ---------- все режимы: конечные значения, не тишина; вариации: транспозиция, реверс, короткая петля
    { auto clip = drumClip(2.0, 120.0);
      for (int mode = 0; mode <= 5; mode++) { auto o = render(clip, mode, 133.0, 3.0); bool fin = true; for (float x : o) if (!std::isfinite(x)) fin = false; char m[64]; snprintf(m, sizeof m, "mode %d finite and audible", mode); CK(fin && rms(o, 0, o.size()) > 0.02, m); } }
    { auto e = std::make_unique<Engine>(); e->buildDemo(); int T = 10; e->cmd(OP_TRK_CREATE, T, TT_AUDIO, -1, 0, 0); std::vector<float> o(1024); e->process(o.data(), 512, nullptr, 0);
      auto clip = sineClip(220.0, 2.0, 0.5); e->setClipAudio(T, 0, clip.data(), 96000, 2, 48000, 1.f); e->process(o.data(), 512, nullptr, 0);
      e->cmd(OP_CLIP_SET, T, 0, 4, 3.f, 0); e->cmd(OP_CLIP_SET, T, 0, 1, 7.f, 0); e->cmd(OP_BPM, 0, 0, 0, 100.f, 0); e->cmd(OP_PLAY, 0, 0, 0, 0, 0); e->cmd(OP_LAUNCH, T, 0, 0, 0, 0);
      std::vector<float> out; for (int b = 0; b < 400; b++) { e->process(o.data(), 512, nullptr, 0); for (int i = 0; i < 512; i++) out.push_back(o[2 * i]); }
      double f = zeroCrossFreq(out, 24000, out.size()), want = 220.0 * std::pow(2.0, 7.0 / 12.0); char m[96]; snprintf(m, sizeof m, "Tones + transpose +7: %.1f Hz (want %.1f)", f, want); CK(std::fabs(f - want) < 0.02 * want, m); }
    // Загрузка CPU: 8 секунд звука на режим Complex должны считаться заметно быстрее реального времени
    { auto clip = drumClip(2.0, 120.0); auto t0 = std::chrono::steady_clock::now(); render(clip, COMPLEX, 140.0, 8.0); auto t1 = std::chrono::steady_clock::now();
      double sec = std::chrono::duration<double>(t1 - t0).count(); printf("Complex 8 s of audio rendered in %.3f s (host, -O1)\n", sec); CK(sec < 2.0, "complex warp is far faster than real time"); }
    printf(fails ? "FAILED\n" : "ALL OK\n"); return fails;
}
