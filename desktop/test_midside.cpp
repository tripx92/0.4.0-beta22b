// Mid/Side: спектр M+S одновременно и Side-колонки waveform.
#include "Meters.h"
#include <cstdio>
using namespace mdaw; using namespace mdaw::meters;
static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
static int bandOf(float hz) { return (int)(std::log(hz / 20.f) / std::log(1000.f) * NB); }
int main() {
    const int N = 48000 * 3; std::vector<float> l(N), r(N);
    // 440 Гц одинаково в обоих каналах (Mid) + 3 кГц с противофазой (Side)
    for (int i = 0; i < N; i++) { float m = 0.4f * std::sin(2 * PI * 440.0 * i / 48000.0), s = 0.3f * std::sin(2 * PI * 3000.0 * i / 48000.0); l[i] = m + s; r[i] = m - s; }
    Analyzer an; for (int o = 0; o < N; o += 480) an.push(&l[o], &r[o], 480);
    float a[FFT_N], b[FFT_N]; an.copy(a, b, FFT_N);
    Spectrum sp; sp.slopeDb = 0.f; sp.attack = 1.f; sp.release = 1.f; sp.channel = 5; for (int k = 0; k < 3; k++) sp.process(a, b);
    int b440 = bandOf(440.f), b3k = bandOf(3000.f);
    CK(sp.cur[b440] > -12.f && sp.cur[b3k] < -40.f, "M curve holds 440 Hz, not 3 kHz");
    CK(sp.curS[b3k] > -14.f && sp.curS[b440] < -40.f, "S curve holds 3 kHz, not 440 Hz");
    printf("M@440 %.1f  M@3k %.1f  S@3k %.1f  S@440 %.1f dB\n", sp.cur[b440], sp.cur[b3k], sp.curS[b3k], sp.curS[b440]);
    // режимы 3 (M) и 4 (S) совпадают с соответствующими кривыми режима 5
    Spectrum m3; m3.slopeDb = 0.f; m3.attack = 1.f; m3.release = 1.f; m3.channel = 3; m3.process(a, b); Spectrum s4; s4.slopeDb = 0.f; s4.attack = 1.f; s4.release = 1.f; s4.channel = 4; s4.process(a, b);
    double dm = 0, ds = 0; for (int i = 0; i < NB; i++) { dm = std::max(dm, (double)std::fabs(m3.cur[i] - sp.cur[i])); ds = std::max(ds, (double)std::fabs(s4.cur[i] - sp.curS[i])); }
    CK(dm < 1e-3 && ds < 1e-3, "M+S curves equal single M and S modes");
    // вне режима 5 Side не считается, но состояние не ломается
    CK(m3.curS[b3k] < -100.f, "S curve idle outside M+S mode");
    // колонки waveform: Mid и Side по отдельности
    auto c = an.cols[(an.wcol.load() - 1) & (Analyzer::WCOLS - 1)];
    CK(c.mx > 0.3f && c.mn < -0.3f, "mid column has the 440 Hz swing"); CK(c.smx > 0.2f && c.smn < -0.2f && c.smx < 0.36f, "side column has the 3 kHz swing (0.3)");
    // чистый Mid: Side-колонки около нуля; чистый Side: Mid около нуля
    std::vector<float> mo(N), so(N), sl(N), sr(N); for (int i = 0; i < N; i++) { mo[i] = 0.5f * std::sin(2 * PI * 200.0 * i / 48000.0); sl[i] = mo[i]; sr[i] = -mo[i]; }
    Analyzer am; for (int o = 0; o < N; o += 480) am.push(&mo[o], &mo[o], 480); auto cm = am.cols[(am.wcol.load() - 1) & (Analyzer::WCOLS - 1)];
    CK(cm.mx > 0.4f && std::fabs(cm.smx) < 1e-4f && std::fabs(cm.smn) < 1e-4f, "mono signal: no side");
    Analyzer as; for (int o = 0; o < N; o += 480) as.push(&sl[o], &sr[o], 480); auto cs = as.cols[(as.wcol.load() - 1) & (Analyzer::WCOLS - 1)];
    CK(std::fabs(cs.mx) < 1e-4f && std::fabs(cs.mn) < 1e-4f && cs.smx > 0.4f && cs.smn < -0.4f, "anti-phase signal: all side");
    printf(fails ? "FAILED\n" : "ALL OK\n"); return fails;
}
