// MultiFx.h - 3-полосный OTT-компрессор, стойка из 6 модулей (Distortion, OTT, Chorus/Flanger/Phaser, Delay, Reverb, EQ) и фабрика эффектов.
// Один и тот же MultiFxCore используется как встроенная FX-стойка синтезатора Wavetable и как эффект дорожки «Multi-FX / OTT».
#pragma once
#include "Effects.h"

namespace mdaw {

// ---------------------------------------------------------------- OTT: 3 полосы, восходящая и нисходящая компрессия
struct OttParams {
    float depth = 0.7f, time = 0.5f, inDb = 0.f, outDb = 0.f, up = 0.6f, down = 0.5f, gLowDb = 0.f, gMidDb = 0.f, gHighDb = 0.f, xLo = 88.f, xHi = 2500.f, dry = 0.f;
};

struct OttCore {
    static constexpr int CTL = 16;          // блок управления: расчёт усиления раз в 16 сэмплов, между ними линейная интерполяция
    Biquad hpH[2][2], lpH[2][2], lpL[2][2], hpL[2][2], ap[2];
    float env[3] = {0, 0, 0}, gLin[3] = {1, 1, 1}, gDb[3] = {0, 0, 0}, curXLo = -1.f, curXHi = -1.f;
    int ctl = 0; float gTarget[3] = {1, 1, 1}, gStep[3] = {0, 0, 0};
    void reset() {
        for (int c = 0; c < 2; c++) { for (int k = 0; k < 2; k++) { hpH[c][k].z1 = hpH[c][k].z2 = lpH[c][k].z1 = lpH[c][k].z2 = lpL[c][k].z1 = lpL[c][k].z2 = hpL[c][k].z1 = hpL[c][k].z2 = 0.f; } ap[c].z1 = ap[c].z2 = 0.f; }
        for (int b = 0; b < 3; b++) { env[b] = 0.f; gLin[b] = 1.f; gDb[b] = 0.f; gTarget[b] = 1.f; gStep[b] = 0.f; }
    }
    void design(float xLo, float xHi) {
        if (xLo == curXLo && xHi == curXHi) return; curXLo = xLo; curXHi = xHi;
        const float q = 0.70710678f;
        for (int k = 0; k < 2; k++) {
            hpH[0][k].set(BQ_HP, xHi, q); lpH[0][k].set(BQ_LP, xHi, q); lpL[0][k].set(BQ_LP, xLo, q); hpL[0][k].set(BQ_HP, xLo, q);
            hpH[1][k].b0 = hpH[0][k].b0; hpH[1][k].b1 = hpH[0][k].b1; hpH[1][k].b2 = hpH[0][k].b2; hpH[1][k].a1 = hpH[0][k].a1; hpH[1][k].a2 = hpH[0][k].a2;
            lpH[1][k].b0 = lpH[0][k].b0; lpH[1][k].b1 = lpH[0][k].b1; lpH[1][k].b2 = lpH[0][k].b2; lpH[1][k].a1 = lpH[0][k].a1; lpH[1][k].a2 = lpH[0][k].a2;
            lpL[1][k].b0 = lpL[0][k].b0; lpL[1][k].b1 = lpL[0][k].b1; lpL[1][k].b2 = lpL[0][k].b2; lpL[1][k].a1 = lpL[0][k].a1; lpL[1][k].a2 = lpL[0][k].a2;
            hpL[1][k].b0 = hpL[0][k].b0; hpL[1][k].b1 = hpL[0][k].b1; hpL[1][k].b2 = hpL[0][k].b2; hpL[1][k].a1 = hpL[0][k].a1; hpL[1][k].a2 = hpL[0][k].a2;
        }
        ap[0].set(BQ_AP, xLo, q);   // выравнивание фазы верхней полосы относительно двух расщеплений нижних
        ap[1].b0 = ap[0].b0; ap[1].b1 = ap[0].b1; ap[1].b2 = ap[0].b2; ap[1].a1 = ap[0].a1; ap[1].a2 = ap[0].a2;
    }
    void process(float* l, float* r, int n, const OttParams& P) {
        design(P.xLo, P.xHi);
        const float inG = dbToLin(P.inDb), outG = dbToLin(P.outDb), bg[3] = {dbToLin(P.gLowDb), dbToLin(P.gMidDb), dbToLin(P.gHighDb)};
        const float tA = 0.0003f + P.time * 0.0147f, tR = 0.015f + P.time * 0.285f, bs[3] = {1.8f, 1.f, 0.6f};
        float aA[3], aR[3]; for (int b = 0; b < 3; b++) { aA[b] = 1.f - std::exp(-1.f / (tA * bs[b] * SR)); aR[b] = 1.f - std::exp(-1.f / (tR * bs[b] * SR)); }
        const float Th = -20.f, Tl = -34.f, Rd = 1.f + P.down * 9.f, Ru = 1.f + P.up * 9.f, maxBoost = 6.f + P.up * 24.f, wet = 1.f - P.dry;
        for (int i = 0; i < n; i++) {
            float x[2] = {l[i] * inG, r[i] * inG}, band[3][2];
            for (int c = 0; c < 2; c++) {
                float hi = hpH[c][1].proc(hpH[c][0].proc(x[c])), rest = lpH[c][1].proc(lpH[c][0].proc(x[c]));
                band[0][c] = lpL[c][1].proc(lpL[c][0].proc(rest)); band[1][c] = hpL[c][1].proc(hpL[c][0].proc(rest)); band[2][c] = ap[c].proc(hi);
            }
            if (ctl == 0) {
                for (int b = 0; b < 3; b++) {
                    float lvDb = 20.f * std::log10(env[b] + 1e-9f), g = 0.f;
                    if (lvDb > Th) g -= (lvDb - Th) * (1.f - 1.f / Rd) * P.depth;
                    if (lvDb < Tl) { float w = clampf((lvDb + 80.f) / 20.f, 0.f, 1.f); g += std::min(maxBoost, (Tl - lvDb) * (1.f - 1.f / Ru)) * w * P.depth; }
                    gTarget[b] = dbToLin(g); gStep[b] = (gTarget[b] - gLin[b]) / (float)CTL; gDb[b] += (g - gDb[b]) * 0.25f;
                }
            }
            ctl = (ctl + 1) % CTL;
            float oL = 0.f, oR = 0.f;
            for (int b = 0; b < 3; b++) {
                float lv = std::max(std::fabs(band[b][0]), std::fabs(band[b][1]));
                env[b] += (lv - env[b]) * (lv > env[b] ? aA[b] : aR[b]);
                gLin[b] += gStep[b]; oL += band[b][0] * gLin[b] * bg[b]; oR += band[b][1] * gLin[b] * bg[b];
            }
            l[i] = (l[i] * P.dry + oL * wet) * outG; r[i] = (r[i] * P.dry + oR * wet) * outG;
        }
    }
};

// 17 OTT (эффект дорожки): depth, time, in, out, upward, downward, low gain, high gain; ext: 0 mid gain, 1 xover low, 2 xover high, 3 dry
struct FxOtt : Effect {
    OttCore core;
    FxOtt() { p[0] = 0.7f; p[1] = 0.5f; p[2] = 0.5f; p[3] = 0.5f; p[4] = 0.6f; p[5] = 0.5f; p[6] = 0.5f; p[7] = 0.5f; }
    void reset() override { core.reset(); }
    static OttParams map(const Effect& e) {
        OttParams P; P.depth = e.v(0); P.time = e.v(1); P.inDb = (e.v(2) - 0.5f) * 24.f; P.outDb = (e.v(3) - 0.5f) * 24.f; P.up = e.v(4); P.down = e.v(5);
        P.gLowDb = (e.v(6) - 0.5f) * 24.f; P.gHighDb = (e.v(7) - 0.5f) * 24.f; P.gMidDb = clampf(e.x[0], -1.f, 1.f) * 12.f;
        P.xLo = 88.f * std::pow(3.f, clampf(e.x[1], -1.f, 1.f)); P.xHi = 2500.f * std::pow(3.f, clampf(e.x[2], -1.f, 1.f)); P.dry = clampf(e.x[3], 0.f, 1.f); return P;
    }
    void process(float* l, float* r, int n, const FxCtx&) override {
        core.process(l, r, n, map(*this)); float mn = 0.f; for (int b = 0; b < 3; b++) mn = std::min(mn, core.gDb[b]); meter = -mn;
    }
    float getExt(int i) const override { if (i >= 100 && i < 103) return core.gDb[i - 100]; return Effect::getExt(i); }   // 100..102: усиление полос в дБ (для индикаторов)
};

// ---------------------------------------------------------------- модули стойки
// Distortion: drive, type (Tube / Tape / Fold / Bitcrush), tone, output, mix
struct ModDist : Effect {
    FxSat sat; FxCrush cr;
    ModDist() { p[0] = 0.35f; p[1] = 0.1f; p[2] = 0.6f; p[3] = 0.5f; p[4] = 1.f; }
    void reset() override { sat.reset(); cr.reset(); }
    void process(float* l, float* r, int n, const FxCtx& c) override {
        int ty = pick(v(1), 4);
        if (ty == 3) { cr.p[0] = v(0); cr.p[1] = v(2) * 0.6f; cr.p[2] = v(4); for (int i = 0; i < 8; i++) cr.m[i] = 0.f; cr.process(l, r, n, c); return; }
        static const float tp[3] = {0.8f, 0.05f, 0.6f};   // Tube = type 3, Tape = soft tanh (0), Fold = type 2
        sat.p[0] = v(0); sat.p[1] = tp[ty]; sat.p[2] = v(2); sat.p[3] = v(3); sat.p[4] = v(4); for (int i = 0; i < 8; i++) sat.m[i] = 0.f; sat.process(l, r, n, c);
    }
};
// Modulation: mode (Chorus / Flanger / Phaser), rate, depth, feedback-or-delay, center (phaser), mix
struct ModMod : Effect {
    FxChorus ch{false}, fl{true}; FxPhaser ph;
    ModMod() { p[0] = 0.f; p[1] = 0.3f; p[2] = 0.5f; p[3] = 0.4f; p[4] = 0.5f; p[5] = 0.5f; }
    void reset() override { ch.reset(); fl.reset(); ph.reset(); }
    void process(float* l, float* r, int n, const FxCtx& c) override {
        int md = pick(v(0), 3);
        if (md == 2) { ph.p[0] = v(1); ph.p[1] = v(2); ph.p[2] = v(3); ph.p[3] = v(4); ph.p[4] = v(5); for (int i = 0; i < 8; i++) ph.m[i] = 0.f; ph.process(l, r, n, c); return; }
        FxChorus& e = md == 0 ? ch : fl; e.p[0] = v(1); e.p[1] = v(2); e.p[2] = v(3); e.p[3] = v(5); for (int i = 0; i < 8; i++) e.m[i] = 0.f; e.process(l, r, n, c);
    }
};

// ---------------------------------------------------------------- стойка из 6 модулей с порядком, 2 LFO и Env Follower
// Ext-раскладка (индексы для setExt/getExt):
//   0..59   модули m*10: [0] on, [1..8] параметры p0..p7
//   60..65  позиция модуля в цепи (сортировка по значению; меняя местами значения, меняем порядок)
//   70..81  LFO k (2): rate, shape (Sine, Tri, Saw, Square, S&H), sync, div, -, -
//   90..92  Env Follower: attack, release, gain
//   100..123 матрица (8 строк: источник 0 нет / 1 LFO1 / 2 LFO2 / 3 Env, приёмник 0 нет или 1 + модуль*8 + параметр, глубина -1..1)
//   124 общий Mix, 125 Out (дБ: 0..1 -> -12..+12)
//   128..130 усиление полос OTT (дБ), 131 Env Follower, 132/133 LFO1/2 (только чтение)
struct MultiFxCore {
    static constexpr int NM = 6, EXT_N = 136, WRITABLE = 126;
    Effect* mod[NM]; bool on[NM]; float pos[NM]; int order[NM]; float e[EXT_N];
    float lfoPh[2] = {0.f, 0.f}, lfoVal[2] = {0.f, 0.f}, lfoSh[2] = {0.f, 0.f}, envF = 0.f, mixV = 1.f, outDb = 0.f;
    bool anyOnFlag = false;
    MultiFxCore(bool ottOn) {
        mod[0] = new ModDist(); mod[1] = new FxOtt(); mod[2] = new ModMod(); mod[3] = new FxDelay(); mod[4] = new FxReverb(); mod[5] = new FxEq();
        for (int i = 0; i < EXT_N; i++) e[i] = 0.f;
        static const float defPos[NM] = {0, 1, 2, 4, 5, 3};
        for (int m = 0; m < NM; m++) { on[m] = (m == 1 && ottOn); e[m * 10] = on[m] ? 1.f : 0.f; for (int i = 0; i < 8; i++) e[m * 10 + 1 + i] = mod[m]->p[i]; pos[m] = defPos[m]; e[60 + m] = defPos[m]; }
        for (int k = 0; k < 2; k++) { e[70 + k * 6] = 0.4f; e[71 + k * 6] = 0.f; e[72 + k * 6] = 0.f; e[73 + k * 6] = 3.f; }
        e[90] = 0.2f; e[91] = 0.4f; e[92] = 0.5f; e[124] = 1.f; e[125] = 0.5f; sortOrder();
    }
    ~MultiFxCore() { for (auto* m : mod) delete m; }
    void reset() { for (auto* m : mod) m->reset(); envF = 0.f; }
    bool anyOn() const { return anyOnFlag; }
    void sortOrder() { for (int i = 0; i < NM; i++) order[i] = i; for (int i = 1; i < NM; i++) { int k = order[i], j = i - 1; while (j >= 0 && pos[order[j]] > pos[k]) { order[j + 1] = order[j]; j--; } order[j + 1] = k; } }   // вставками: без аллокаций в аудиопотоке
    void setExt(int i, float v) {
        if (i < 0 || i >= WRITABLE) return; e[i] = v;
        if (i < 60) { int m = i / 10, k = i % 10; if (k == 0) { on[m] = v > 0.5f; anyOnFlag = false; for (int q = 0; q < NM; q++) anyOnFlag = anyOnFlag || on[q]; } else if (k <= 8) mod[m]->p[k - 1] = v; }
        else if (i < 66) { pos[i - 60] = v; sortOrder(); }
        else if (i == 124) mixV = clampf(v, 0.f, 1.f); else if (i == 125) outDb = (clampf(v, 0.f, 1.f) - 0.5f) * 24.f;
    }
    float getExt(int i) const {
        if (i < 0 || i >= EXT_N) return 0.f;
        if (i >= 128 && i < 131) return mod[1]->getExt(100 + i - 128); if (i == 131) return envF; if (i == 132) return lfoVal[0]; if (i == 133) return lfoVal[1];
        return e[i];
    }
    void process(float* l, float* r, int n, const FxCtx& c) {
        // источники модуляции (на блок)
        static const float divs[9] = {0.25f, 0.5f, 1.f, 2.f, 4.f, 8.f, 16.f, 32.f, 64.f};
        for (int k = 0; k < 2; k++) {
            const float* q = e + 70 + k * 6; float hz = q[2] > 0.5f ? (float)(c.bpm / 60.0) / divs[(int)clampf(q[3], 0.f, 8.f)] : expMap(q[0], 0.05f, 20.f);
            float old = lfoPh[k]; lfoPh[k] += hz * (float)n / (float)SR; bool wrap = lfoPh[k] >= 1.f; if (wrap) lfoPh[k] -= std::floor(lfoPh[k]);
            if (wrap) lfoSh[k] = (float)((rngState = rngState * 1664525u + 1013904223u) >> 8) / 8388608.f - 1.f;
            float ph = lfoPh[k]; int sh = (int)q[1]; (void)old;
            lfoVal[k] = sh == 0 ? std::sin(TWO_PI_F * ph) : sh == 1 ? 1.f - 4.f * std::fabs(ph - 0.5f) : sh == 2 ? 2.f * ph - 1.f : sh == 3 ? (ph < 0.5f ? 1.f : -1.f) : lfoSh[k];
        }
        { float pk = 0.f; for (int i = 0; i < n; i++) pk = std::max(pk, std::max(std::fabs(l[i]), std::fabs(r[i])));
          float at = 1.f - std::exp(-(float)n / (expMap(e[90], 1.f, 200.f) * 0.001f * SR)), rl = 1.f - std::exp(-(float)n / (expMap(e[91], 20.f, 1500.f) * 0.001f * SR));
          envF += (pk - envF) * (pk > envF ? at : rl); }
        const float envOut = clampf(envF * (1.f + e[92] * 8.f), 0.f, 1.f);
        for (int m = 0; m < NM; m++) for (int i = 0; i < 8; i++) mod[m]->m[i] = 0.f;
        for (int s = 0; s < 8; s++) {
            int src = (int)e[100 + s * 3], dst = (int)e[101 + s * 3]; float amt = e[102 + s * 3]; if (src <= 0 || dst <= 0 || amt == 0.f) continue;
            int m = (dst - 1) / 8, pi = (dst - 1) % 8; if (m >= NM) continue;
            float sv = src == 1 ? lfoVal[0] : src == 2 ? lfoVal[1] : envOut; mod[m]->m[pi] += sv * amt;
        }
        // цепь по блокам не длиннее CHUNK (на стеке сухой сигнал для Mix)
        for (int off = 0; off < n; off += 64) {
            int cnt = std::min(64, n - off); float dl[64], dr[64];
            if (mixV < 0.999f) { std::memcpy(dl, l + off, sizeof(float) * cnt); std::memcpy(dr, r + off, sizeof(float) * cnt); }
            for (int oi = 0; oi < NM; oi++) { int m = order[oi]; if (on[m]) mod[m]->process(l + off, r + off, cnt, c); }
            float og = dbToLin(outDb);
            for (int i = 0; i < cnt; i++) {
                if (mixV < 0.999f) { l[off + i] = dl[i] + (l[off + i] - dl[i]) * mixV; r[off + i] = dr[i] + (r[off + i] - dr[i]) * mixV; }
                l[off + i] *= og; r[off + i] *= og;
            }
        }
    }
    unsigned rngState = 12345u;
};

// 18 Multi-FX / OTT: эффект дорожки; p0 = Mix (не используется ядром, оставлен для привязки), всё остальное через ext (setExt/getExt до 136)
struct FxMulti : Effect {
    MultiFxCore core{true};
    FxMulti() { p[0] = 1.f; }
    void reset() override { core.reset(); }
    void process(float* l, float* r, int n, const FxCtx& c) override { core.mixV = clampf(core.e[124] * v(0), 0.f, 1.f); core.process(l, r, n, c); meter = 0.f; }
    void setExt(int i, float val) override { core.setExt(i, val); }
    float getExt(int i) const override { return core.getExt(i); }
};

inline Effect* makeEffect(int type) {
    Effect* e = nullptr;
    switch (type) {
        case 0: e = new FxFilter(); break;     case 1: e = new FxComp(); break;
        case 2: e = new FxEq(); break;         case 3: e = new FxSat(); break;
        case 4: e = new FxCrush(); break;      case 5: e = new FxChorus(false); break;
        case 6: e = new FxPhaser(); break;     case 7: e = new FxChorus(true); break;
        case 8: e = new FxDelay(); break;      case 9: e = new FxReverb(); break;
        case 10: e = new FxTrem(); break;      case 11: e = new FxGate(); break;
        case 12: e = new FxPump(); break;      case 13: e = new FxUtil(); break;
        case 14: e = new FxStutter(); break;   case 15: e = new FxRing(); break;
        case 16: e = new FxLimiter(); break;
        case 17: e = new FxOtt(); break;       case 18: e = new FxMulti(); break;
        default: return nullptr;
    }
    e->type = type;
    return e;
}

}  // namespace mdaw
