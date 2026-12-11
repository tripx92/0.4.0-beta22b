// Хост-тест Wavetable: таблицы, бэндлимит, высота, морфинг, фильтры, матрица/LFO, огибающие, unison, моно-глайд, импорт WAV, интеграция с движком, нагрузка.
#include "Engine.h"
#include <chrono>
#include <cstdio>
using namespace mdaw;
static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
static std::vector<float> fftMag(const std::vector<float>& x, int n) {
    std::vector<float> re(n), im(n, 0.f); for (int i = 0; i < n; i++) re[i] = x[i] * (0.5f - 0.5f * std::cos(TWO_PI_F * i / n)); wtFft(re.data(), im.data(), n, false);
    std::vector<float> m(n / 2); for (int i = 0; i < n / 2; i++) m[i] = std::sqrt(re[i] * re[i] + im[i] * im[i]); return m;
}
static void run(WavetableSynth& s, std::vector<float>& l, std::vector<float>& r, int n, int off = 0) { s.render(l.data() + off, r.data() + off, n, 120.0); }
static float hiRms(const std::vector<float>& v, int a, int b) { double e = 0; for (int i = a + 1; i < b; i++) { float d = v[i] - v[i - 1]; e += d * d; } return (float)std::sqrt(e / std::max(1, b - a)); }
static float rms(const std::vector<float>& v, int a, int b) { double e = 0; for (int i = a; i < b; i++) e += v[i] * v[i]; return (float)std::sqrt(e / std::max(1, b - a)); }
static float peakHz(const std::vector<float>& l, int n, int from) { std::vector<float> w(l.begin() + from, l.begin() + from + n); auto m = fftMag(w, n); int k = 1; for (int i = 2; i < n / 2; i++) if (m[i] > m[k]) k = i; return (float)k * 48000.f / n; }

int main() {
    // 1. встроенные таблицы: конечные значения, пик <= 1, и бэндлимит верхних уровней
    for (int t = 0; t < WT_BUILTIN; t++) {
        WTable* w = wtBuiltin(t); bool ok = true; float pk = 0.f;
        for (int k = 0; k < WT_LEVELS; k++) for (size_t i = 0; i < (size_t)w->frames * WTable::levelN(k); i++) { float v = w->lv[k][i]; if (!std::isfinite(v)) ok = false; pk = std::max(pk, std::fabs(v)); }
        CK(ok, "table finite"); if (!(pk < 1.2f && pk > 0.2f)) printf("table %d peak %.3f\n", t, pk); CK(pk < 1.2f && pk > 0.2f, "table peak"); wtRelease(w);
    }
    auto base = []() { auto s = std::make_unique<WavetableSynth>(); s->p[7] = 1.f; s->p[8] = 0.f; s->p[9] = 0.5f; s->p[10] = 0.f; s->p[12] = 1.f; s->p[13] = 0.05f; s->p[11] = 0.5f; s->p[15] = 1.f; s->setExt(X_F1_TYPE, 0); return s; };
    const int N = 48000; std::vector<float> l(N), r(N);
    // 2. высота ноты (A4 = 440, A2 = 110)
    for (int note : {69, 45, 93}) { auto s = base(); s->noteOn(note, 1.f); std::fill(l.begin(), l.end(), 0.f); std::fill(r.begin(), r.end(), 0.f); run(*s, l, r, N); float hz = peakHz(l, 32768, 8000), want = 440.f * std::exp2((note - 69) / 12.f); printf("note %d: %.1f Hz (want %.1f)\\n", note, hz, want); CK(std::fabs(hz - want) < want * 0.01f + 3.f, "pitch"); }
    // 3. антиалиасинг: saw-подобная таблица (Basic pos ~0.5..0.75) на высокой ноте - энергия вне гармоник мала
    { auto s = base(); s->setExt(X_TAB_A, 0); s->p[0] = 0.62f; s->noteOn(100, 1.f); std::fill(l.begin(), l.end(), 0.f); std::fill(r.begin(), r.end(), 0.f); run(*s, l, r, N);
      float f0 = 440.f * std::exp2((100 - 69) / 12.f); std::vector<float> w(l.begin() + 8000, l.begin() + 8000 + 32768); auto m = fftMag(w, 32768); double harm = 0, other = 0;
      for (int i = 3; i < 16384; i++) { float hz = (float)i * 48000.f / 32768.f; float k = hz / f0; float d = std::fabs(k - std::round(k)); (d < 0.04f * std::max(1.f, k * 0.05f) ? harm : other) += (double)m[i] * m[i]; }
      printf("alias ratio %.5f\\n", other / std::max(1e-12, harm)); CK(other / std::max(1e-12, harm) < 0.002, "aliasing low"); }
    // 4. морфинг: позиции 0 и 1 дают разный спектр, плавность между кадрами (нет скачков при изменении позиции)
    { auto a = base(), b = base(); a->setExt(X_TAB_A, 3); b->setExt(X_TAB_A, 3); a->p[0] = 0.f; b->p[0] = 1.f; a->noteOn(48, 1.f); b->noteOn(48, 1.f);
      std::vector<float> l2(N), r2(N); std::fill(l.begin(), l.end(), 0.f); std::fill(r.begin(), r.end(), 0.f); run(*a, l, r, N); run(*b, l2, r2, N);
      auto ma = fftMag(std::vector<float>(l.begin() + 4000, l.begin() + 4000 + 16384), 16384), mb = fftMag(std::vector<float>(l2.begin() + 4000, l2.begin() + 4000 + 16384), 16384); double d = 0, sa = 0; for (int i = 0; i < 4000; i++) { d += std::fabs(ma[i] - mb[i]); sa += ma[i]; }
      printf("morph spectral difference %.3f\\n", d / sa); CK(d / sa > 0.2, "morph differs");
      auto s = base(); s->setExt(X_TAB_A, 3); s->noteOn(48, 1.f); float prev = 0.f, maxJump = 0.f; for (int blk = 0; blk < 200; blk++) { s->p[0] = blk / 199.f; std::vector<float> x(64), y(64); s->render(x.data(), y.data(), 64, 120.0); for (int i = 0; i < 64; i++) { if (blk > 3) maxJump = std::max(maxJump, std::fabs(x[i] - prev)); prev = x[i]; } }
      printf("max sample jump while morphing %.3f\\n", maxJump); CK(maxJump < 0.5f, "morph smooth"); }
    // 5. фильтры: LP 200 Гц гасит верхи, HP 4 кГц гасит низы; все типы конечны
    for (int ty = 0; ty < 8; ty++) { auto s = base(); s->setExt(X_F1_TYPE, (float)ty); s->p[7] = 0.5f; s->p[8] = 0.5f; s->noteOn(48, 1.f); std::fill(l.begin(), l.end(), 0.f); std::fill(r.begin(), r.end(), 0.f); run(*s, l, r, N); bool ok = true; for (float v : l) if (!std::isfinite(v) || std::fabs(v) > 8.f) ok = false; CK(ok, "filter type finite/stable"); }
    { auto lp = base(), op = base(); lp->setExt(X_TAB_A, 0); op->setExt(X_TAB_A, 0); lp->p[0] = op->p[0] = 0.62f; lp->p[7] = 0.33f; lp->noteOn(48, 1.f); op->noteOn(48, 1.f);
      std::vector<float> a(N), b(N), c(N), d(N); lp->render(a.data(), c.data(), N, 120.0); op->render(b.data(), d.data(), N, 120.0);
      float ra = hiRms(a, 8000, 40000), rb = hiRms(b, 8000, 40000); printf("LP hi %.5f vs open %.5f\\n", ra, rb); CK(ra < rb * 0.55f, "lowpass attenuates"); }
    // 6. матрица: LFO1 -> Cutoff меняет громкость во времени; без маршрута - стабильно
    { auto s = base(); s->setExt(X_TAB_A, 0); s->p[0] = 0.62f; s->p[7] = 0.5f; s->setExt(X_LFO0 + 0, 4.f); s->setExt(X_MTX + 0, S_LFO1); s->setExt(X_MTX + 1, D_CUT1); s->setExt(X_MTX + 2, 0.6f); s->noteOn(48, 1.f);
      std::fill(l.begin(), l.end(), 0.f); std::fill(r.begin(), r.end(), 0.f); run(*s, l, r, N); float mn = 9, mx = 0; for (int w = 4000; w < N - 2400; w += 2400) { float v = hiRms(l, w, w + 2400); mn = std::min(mn, v); mx = std::max(mx, v); }
      printf("LFO->cutoff hi-band range %.5f..%.5f\\n", mn, mx); CK(mx > mn * 1.5f, "LFO modulates cutoff"); }
    // 7. огибающие: release затихает, голос освобождается
    { auto s = base(); s->p[10] = 0.f; s->p[13] = 0.2f; s->noteOn(60, 1.f); std::fill(l.begin(), l.end(), 0.f); std::fill(r.begin(), r.end(), 0.f); run(*s, l, r, 12000); s->noteOff(60); std::vector<float> a(N), b(N); s->render(a.data(), b.data(), N, 120.0);
      float tail = rms(a, N - 4800, N); printf("release tail %.5f\\n", tail); CK(tail < 0.001f, "release silences"); }
    // 8. unison 16: стерео-ширина и стабильность
    { auto s = base(); s->p[5] = 1.f; s->p[6] = 0.6f; s->setExt(X_U_SPREAD, 1.f); s->noteOn(48, 1.f); std::fill(l.begin(), l.end(), 0.f); std::fill(r.begin(), r.end(), 0.f); run(*s, l, r, N);
      double dl = 0; bool fin = true; for (int i = 0; i < N; i++) { dl += std::fabs(l[i] - r[i]); if (!std::isfinite(l[i])) fin = false; } printf("unison L-R diff %.1f\\n", dl); CK(fin, "unison finite"); CK(dl > 50.0, "unison stereo spread"); }
    // 9. моно + глайд: частота плавно переходит
    { auto s = base(); s->setExt(X_MODE, 1); s->setExt(X_GLIDE, 0.3f); s->noteOn(48, 1.f); std::fill(l.begin(), l.end(), 0.f); std::fill(r.begin(), r.end(), 0.f); run(*s, l, r, 12000); s->noteOn(60, 1.f);
      std::vector<float> a(24000), b(24000); s->render(a.data(), b.data(), 24000, 120.0); float h1 = peakHz(a, 4096, 200), h2 = peakHz(a, 4096, 20000); printf("glide: %.1f -> %.1f Hz\\n", h1, h2); CK(h1 < h2 && h2 > 200.f, "glide moves up"); }
    // 10. импорт WAV: покадрово (автоопределение 2048) и спектрально
    { std::vector<float> d(2048 * 8); for (int f = 0; f < 8; f++) for (int i = 0; i < 2048; i++) { float x = TWO_PI_F * i / 2048.f; d[f * 2048 + i] = std::sin(x) + (f / 7.f) * 0.5f * std::sin(3 * x); }
      WTable* w = wtFromAudio(d.data(), (int)d.size(), 0, 0, "test"); CK(w && w->frames == 8, "auto frame size 2048 -> 8 frames"); if (w) { printf("import frames %d\\n", w->frames); wtRelease(w); }
      std::vector<float> n2(48000); Rng rg; rg.seed(5); for (auto& v : n2) v = rg.next() * 0.5f; WTable* sp = wtFromAudio(n2.data(), 48000, 0, 1, "spec"); CK(sp && sp->frames == 64, "spectral 64 frames");
      if (sp) { bool ok = true; for (size_t i = 0; i < (size_t)sp->frames * 2048; i++) if (!std::isfinite(sp->lv[0][i])) ok = false; CK(ok, "spectral finite"); wtRelease(sp); }
      std::vector<float> tiny(40); CK(wtFromAudio(tiny.data(), 40, 0, 0, "x") == nullptr, "too short rejected"); }
    // 11. движок: трек с Wavetable, параметры через OP_INST_SET (16+id), своя таблица через OP_INST_TABLE, MIDI-клип
    { auto e = std::make_unique<Engine>(); std::vector<float> o(1024); int T = 0; e->cmd(OP_TRK_CREATE, T, TT_INST, -1, 0, 0); e->process(o.data(), 512, nullptr, 0); e->setInstrument(T, 7); e->process(o.data(), 512, nullptr, 0);
      std::vector<float> d(2048 * 4); for (int f = 0; f < 4; f++) for (int i = 0; i < 2048; i++) d[f * 2048 + i] = std::sin(TWO_PI_F * i / 2048.f * (1 + f)) * 0.8f;
      int fr = e->setInstrumentTable(T, 8, d.data(), (int)d.size(), 0, 0, "mine"); CK(fr == 4, "engine table frames"); CK(e->tableFrames(T, 8) == 4, "tableFrames");
      e->cmd(OP_INST_SET, T, 16 + X_TAB_A, 0, 8.f, 0); e->cmd(OP_INST_SET, T, 16 + X_F1_TYPE, 0, 1.f, 0); e->cmd(OP_INST_SET, T, 0, 0, 0.5f, 0);
      std::vector<float> fr2(2048); CK(e->tableFrame(T, 8, 0.f, fr2.data()), "tableFrame"); float sp128[128]; CK(e->tableSpectrum(T, 3, 0.5f, sp128), "tableSpectrum builtin");
      e->cmd(OP_NOTE_ON, T, 48, 0, 1.f, 0); double ss = 0; for (int b = 0; b < 200; b++) { e->process(o.data(), 512, nullptr, 0); for (float v : o) ss += v * v; } float rr = (float)std::sqrt(ss / (200 * 1024)); printf("engine wavetable rms %.4f\\n", rr); CK(rr > 0.005f, "engine produces sound");
      e->cmd(OP_ALL_OFF, T, 0, 0, 0, 0); }
    // 12. нагрузка: 8 голосов x unison 16 x 2 осциллятора, два фильтра, 4 LFO в матрице; блок 512
    { auto s = base(); s->p[5] = 1.f; s->p[6] = 0.5f; s->setExt(X_F2_TYPE, 2); s->setExt(X_WARP_A, 6); s->p[14] = 0.5f; s->p[2] = 1.f;
      for (int k = 0; k < 4; k++) { s->setExt(X_MTX + k * 3, S_LFO1 + k); s->setExt(X_MTX + k * 3 + 1, D_POS_A + k); s->setExt(X_MTX + k * 3 + 2, 0.3f); }
      for (int n = 0; n < 8; n++) s->noteOn(36 + n * 5, 1.f); std::vector<float> a(512), b(512); double worst = 0, tot = 0; int blocks = 400;
      for (int i = 0; i < blocks; i++) { std::fill(a.begin(), a.end(), 0.f); std::fill(b.begin(), b.end(), 0.f); auto t0 = std::chrono::steady_clock::now(); s->render(a.data(), b.data(), 512, 120.0); double el = std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count(); worst = std::max(worst, el); tot += el; }
      double budget = 512.0 / 48000.0; printf("worst-case load: avg %.1f%% peak %.1f%% of block budget (host -O1)\\n", 100 * tot / blocks / budget, 100 * worst / budget); CK(tot / blocks / budget < 0.9, "worst-case load under 90% on host"); }
    printf(fails ? "FAILED %d\\n" : "ALL OK\\n", fails); return fails != 0;
}
