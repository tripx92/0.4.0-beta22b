// PureSub.h - специализированный саб-бас TreeDAW (инструмент типа 8): фазово-стабильный sub-осциллятор, обертоны, 808-огибающая питча,
// слой атаки (WAV-сэмпл), мягкий Drive, LPF и темпо-синхронный Duck / Pump. Оригинальная реализация.
#pragma once
#include <cstring>
#include "Instruments.h"

namespace mdaw {

// p[0..15]: 0 Wave (Sine > Triangle > Soft Square > Saturated Sine), 1 Octave (-2..+1), 2 Harm 2 (+1 окт), 3 Harm 3 (+окт и квинта), 4 H.Tone,
//           5 Pitch Amount (0..36 st), 6 Pitch Decay (5..300 мс), 7 Sub Drive, 8 LPF, 9 Attack, 10 Decay, 11 Sustain, 12 Release,
//           13 Duck Amount, 14 Duck Release, 15 Volume
// ext: PSX_*  (OP_INST_SET b = 16 + id)
enum PsExt { PSX_RESET = 0, PSX_PHASE, PSX_MONO, PSX_GLIDE, PSX_DUCKRATE, PSX_LAYER_LVL, PSX_LAYER_PITCH, PSX_LAYER_LEN, PSX_LAYER_FOLLOW, PSX_VELAMT, PSX_N };

class PureSub : public Instrument {
    struct V {
        bool on = false, gate = false; int note = -1; float vel = 0, hz = 55.f, tgtHz = 55.f, penv = 0.f, hl = 0.f; double ph = 0.0; uint32_t age = 0;
        Adsr env; double lpos = 0.0; bool layer = false; float lgain = 1.f;
    };
    static constexpr int NV = 6;
    V vs[NV]; uint32_t clock = 0; float ext[PSX_N]; SampleData* smp = nullptr; Biquad lp; float lpKey = -1.f; int held[16]; int nHeld = 0;
    static inline float tanhf_(float x) { x = clampf(x, -4.f, 4.f); return x * (27.f + x * x) / (27.f + 9.f * x * x); }
    static inline float shape(int k, float s, float ph) {   // ph - фаза 0..1, s = sin(2 pi ph); у всех форм нулевой переход при ph = 0
        switch (k) {
            case 0: return s;
            case 1: { float x = ph + 0.25f; x -= std::floor(x); return 1.f - 4.f * std::fabs(x - 0.5f); }
            case 2: return tanhf_(6.f * s) * 0.97f;
            default: return tanhf_(2.5f * s) * 1.12f;
        }
    }
    float octMul() const { int o = (int)std::lround(v(1) * 3.f) - 2; return std::pow(2.f, (float)o); }
    void start(V& x, int note, float vel, bool legato) {
        x.on = true; x.gate = true; x.note = note; x.vel = vel; x.age = ++clock;
        x.tgtHz = midiToHz((float)note) * octMul();
        if (legato) return;
        x.hz = x.tgtHz; x.penv = 1.f;
        if (ext[PSX_RESET] > 0.5f) x.ph = ext[PSX_PHASE]; else x.ph = std::fmod(x.ph + 0.37, 1.0);   // Phase Reset: каждая нота стартует с одной и той же фазы
        x.env.kill(); x.env.on(); x.hl = 0.f;
        x.layer = smp != nullptr && ext[PSX_LAYER_LVL] > 0.002f; x.lpos = 0.0;
    }
public:
    PureSub() {
        type = 8;
        const float d[16] = {0.f, 0.667f, 0.f, 0.f, 0.5f, 0.f, 0.3f, 0.f, 1.f, 0.f, 0.55f, 0.6f, 0.35f, 0.f, 0.35f, 0.7f};
        for (int i = 0; i < 16; i++) p[i] = d[i];
        const float e[PSX_N] = {1.f, 0.f, 0.f, 0.3f, 0.f, 0.6f, 0.5f, 0.45f, 0.f, 0.6f};
        for (int i = 0; i < PSX_N; i++) ext[i] = e[i];
    }
    ~PureSub() override { sampleRelease(smp); }
    SampleData* swapSample(SampleData* s, int) override { for (auto& x : vs) x.layer = false; SampleData* o = smp; smp = s; return o; }
    void setExt(int id, float val) override { if (id >= 0 && id < PSX_N) ext[id] = val; }
    float getExt(int id) const override { return id >= 0 && id < PSX_N ? ext[id] : 0.f; }
    void noteOn(int note, float vel) override {
        const bool mono = ext[PSX_MONO] > 0.5f;
        if (mono) {
            bool anyGate = false; for (auto& x : vs) if (x.on && x.gate) anyGate = true;
            if (nHeld < 16) held[nHeld++] = note;
            V& x = vs[0]; for (int i = 1; i < NV; i++) { vs[i].env.off(); vs[i].gate = false; }
            start(x, note, vel, anyGate && x.on); return;
        }
        int k = -1; for (int i = 0; i < NV; i++) if (!vs[i].on) { k = i; break; }
        if (k < 0) { uint32_t o = 0; for (int i = 0; i < NV; i++) { uint32_t a = clock - vs[i].age; if (a >= o) { o = a; k = i; } } }
        start(vs[k], note, vel, false);
    }
    void noteOff(int note) override {
        if (ext[PSX_MONO] > 0.5f) {
            int w = 0; for (int i = 0; i < nHeld; i++) if (held[i] != note) held[w++] = held[i]; nHeld = w;
            V& x = vs[0];
            if (x.on && x.note == note) { if (nHeld > 0) { x.note = held[nHeld - 1]; x.tgtHz = midiToHz((float)x.note) * octMul(); } else { x.gate = false; x.env.off(); } }
            return;
        }
        for (auto& x : vs) if (x.on && x.gate && x.note == note) { x.gate = false; x.env.off(); }
    }
    void allOff() override { for (auto& x : vs) { x.on = false; x.gate = false; x.env.kill(); } nHeld = 0; }
    void render(float* l, float* r, int n, double bpm) override {
        bool any = false; for (auto& x : vs) if (x.on) any = true;
        if (!any) { lp.z1 = lp.z2 = 0.f; return; }   // тишина: сбросить фильтр, чтобы следующая нота начиналась чисто
        const float wv = v(0) * 3.f; const int sa = std::min(2, (int)wv); const float sf = wv - (float)sa;
        const float h2 = v(2), h3 = v(3) * 0.8f, tone = v(4);
        const float hCut = expMap(tone, 250.f, 9000.f), hA = 1.f - std::exp(-TWO_PI_F * hCut / SR);
        const float pAmt = v(5) * 36.f, pTau = expMap(v(6), 0.005f, 0.3f) * 0.35f, pDec = std::exp(-1.f / (pTau * SR));
        const float drive = 1.f + v(7) * 7.f, dNorm = 1.f / tanhf_(drive * 0.9f + 0.05f);
        const float cut = expMap(v(8), 30.f, 20000.f);
        if (std::fabs(cut - lpKey) > 0.5f) { lp.set(BQ_LP, cut, 0.707f); lpKey = cut; }
        const float aT = expMap(v(9), 0.0006f, 0.08f), dT = expMap(v(10), 0.02f, 2.5f), sus = v(11), rT = expMap(v(12), 0.01f, 1.5f);
        const float vol = v(15) * v(15) * 1.5f; const float velAmt = ext[PSX_VELAMT];
        const float glideA = ext[PSX_GLIDE] < 0.01f ? 1.f : 1.f - std::exp(-1.f / (expMap(ext[PSX_GLIDE], 0.004f, 0.5f) * SR));
        const float layLvl = ext[PSX_LAYER_LVL], layPitch = (ext[PSX_LAYER_PITCH] - 0.5f) * 48.f, layMaxF = std::floor(expMap(ext[PSX_LAYER_LEN], 0.01f, 0.5f) * SR);
        const bool follow = ext[PSX_LAYER_FOLLOW] > 0.5f;
        const float dAmt = v(13), dRel = expMap(v(14), 0.03f, 0.4f); const double dDiv = ext[PSX_DUCKRATE] < 0.5f ? 1.0 : 0.5;
        const double bps = bpm / 60.0; const bool duckOn = dAmt > 0.01f && beat >= 0.0;
        for (auto& x : vs) if (x.on) x.env.set(aT, dT, sus, rT);
        for (int i = 0; i < n; i++) {
            float mix = 0.f;
            for (auto& x : vs) {
                if (!x.on) continue;
                x.hz += (x.tgtHz - x.hz) * glideA;
                const float ratio = std::exp2(x.penv * pAmt * (1.f / 12.f)); x.penv *= pDec;
                const double inc = (double)(x.hz * ratio) / SR; x.ph += inc; if (x.ph >= 1.0) x.ph -= std::floor(x.ph);
                const float ph = (float)x.ph, s = std::sin(TWO_PI_F * ph), c = std::cos(TWO_PI_F * ph);
                float o = shape(sa, s, ph); if (sf > 0.f) o += (shape(sa + 1, s, ph) - o) * sf;
                const float s2 = 2.f * s * c, s3 = 3.f * s - 4.f * s * s * s;
                float h = s2 * h2 + s3 * h3; x.hl += (h - x.hl) * hA;
                float y = tanhf_((o + x.hl) * drive) * dNorm;
                const float e = x.env.tick();
                float amp = e * (1.f - velAmt + velAmt * x.vel);
                float out = y * amp;
                if (x.layer && smp) {   // слой атаки: сэмпл с начала, фиксированная высота или по ноте
                    const double rate = std::exp2((layPitch + (follow ? (float)(x.note - 60) : 0.f)) / 12.f);
                    const int ip = (int)x.lpos;
                    if (ip + 1 >= smp->frames || x.lpos >= layMaxF) x.layer = false;
                    else {
                        const float fr = (float)(x.lpos - ip); float a = smp->l[ip] + (smp->l[ip + 1] - smp->l[ip]) * fr, b = smp->r[ip] + (smp->r[ip + 1] - smp->r[ip]) * fr;
                        float fade = (float)((layMaxF - x.lpos) / (0.002 * SR)); fade = clampf(fade, 0.f, 1.f);
                        out += 0.5f * (a + b) * layLvl * x.vel * fade; x.lpos += rate;
                    }
                }
                mix += out;
                if (x.env.st == Adsr::IDLE && !x.layer) x.on = false;
            }
            mix = lp.proc(mix);
            float g = vol;
            if (duckOn) {   // темпо-синхронный Duck: на каждой доле 1/4 или 1/8 уровень резко (1.5 мс) падает и возвращается за Duck Release
                const double bp = beat + (double)(i) * bps / SR; double ph = std::fmod(bp / dDiv, 1.0); if (ph < 0) ph += 1.0;
                const float t = (float)(ph * dDiv / bps); g *= 1.f - dAmt * std::min(1.f, t / 0.0015f) * std::exp(-t / dRel);
            }
            mix *= g; l[i] += mix; r[i] += mix;
        }
    }
};

}  // namespace mdaw
