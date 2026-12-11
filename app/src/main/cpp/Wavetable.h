// Wavetable.h - полнофункциональный wavetable-синтезатор TreeDAW (оригинальная реализация, без заимствований).
// Возможности: 2 осциллятора по таблицам (позиция-морфинг по кадрам, 8 режимов Warp), Sub, Noise, Unison до 16 голосов (Detune/Blend/Spread),
// 2 фильтра (LP12/LP24/HP12/HP24/BP/Notch/Peak/Comb, Drive, серия/параллель), 3 огибающие, 4 LFO (в т.ч. рисуемая форма и синхронизация с темпом),
// матрица модуляции 16 слотов (источник -> цель -> глубина), Mono/Glide. Таблицы: 8 встроенных + 8 пользовательских (импорт WAV: покадрово или спектрально).
// Антиалиасинг: каждый кадр хранится в 8 бэндлимитированных уровнях (mip по октавам гармоник). В render() нет аллокаций и блокировок.
#pragma once
#include <cstdio>
#include <cstring>
#include "Instruments.h"
#include "MultiFx.h"
#include "PureSub.h"

namespace mdaw {

// ---------------------------------------------------------------- FFT (radix-2, на месте)
inline void wtFft(float* re, float* im, int n, bool inverse) {
    for (int i = 1, j = 0; i < n; i++) {
        int bit = n >> 1; for (; j & bit; bit >>= 1) j ^= bit; j ^= bit;
        if (i < j) { std::swap(re[i], re[j]); std::swap(im[i], im[j]); }
    }
    for (int len = 2; len <= n; len <<= 1) {
        float ang = (inverse ? 1.f : -1.f) * TWO_PI_F / (float)len, wr = std::cos(ang), wi = std::sin(ang);
        for (int i = 0; i < n; i += len) {
            float cr = 1.f, ci = 0.f;
            for (int k = 0; k < len / 2; k++) {
                int a = i + k, b = i + k + len / 2;
                float tr = re[b] * cr - im[b] * ci, ti = re[b] * ci + im[b] * cr;
                re[b] = re[a] - tr; im[b] = im[a] - ti; re[a] += tr; im[a] += ti;
                float nr = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = nr;
            }
        }
    }
}

// ---------------------------------------------------------------- таблица волн
constexpr int WT_LEVELS = 8, WT_N = 2048, WT_MAX_FRAMES = 256, WT_SLOTS = 16, WT_BUILTIN = 8;

struct WTable {
    int frames = 0; float* lv[WT_LEVELS] = {}; std::atomic<int> refs{1}; char name[32] = {};
    static int levelN(int k) { return WT_N >> k; }
    explicit WTable(int nFrames) : frames(std::max(1, std::min(WT_MAX_FRAMES, nFrames))) { for (int k = 0; k < WT_LEVELS; k++) lv[k] = new float[(size_t)frames * levelN(k)](); }
    ~WTable() { for (int k = 0; k < WT_LEVELS; k++) delete[] lv[k]; }
    /** c[h] (h=0..1024): комплексные коэффициенты, x[n] = sum_h c[h]*e^{+2*pi*i*h*n/N} + сопряжённые. Строит все mip-уровни кадра f, нормирует пик кадра. */
    void buildFrame(int f, const float* cre, const float* cim) {
        std::vector<float> re(WT_N), im(WT_N); float gain = 1.f;
        for (int k = 0; k < WT_LEVELS; k++) {
            int N = levelN(k), H = N / 2;
            std::fill(re.begin(), re.begin() + N, 0.f); std::fill(im.begin(), im.begin() + N, 0.f);
            for (int h = 1; h < H; h++) {
                float tp = 1.f; int hs = (int)(0.88f * H); if (h > hs) { float x = (float)(h - hs) / (float)(H - hs); tp = 0.5f + 0.5f * std::cos(3.14159265f * x); }
                re[h] = cre[h] * tp; im[h] = cim[h] * tp; re[N - h] = re[h]; im[N - h] = -im[h];
            }
            wtFft(re.data(), im.data(), N, true);
            if (k == 0) { float pk = 1e-9f; for (int i = 0; i < N; i++) pk = std::max(pk, std::fabs(re[i])); gain = 0.95f / pk; }
            float* o = lv[k] + (size_t)f * N; for (int i = 0; i < N; i++) o[i] = re[i] * gain;
        }
    }
    /** Выбор уровня по частоте ноты: допустимое число гармоник = SR/2/f. */
    static int levelFor(float hz) { float allowed = 0.5f * SR / std::max(hz, 1.f); if (allowed >= 1024.f) return 0; int k = (int)std::ceil(std::log2(1024.f / allowed)); return k < 0 ? 0 : (k >= WT_LEVELS ? WT_LEVELS - 1 : k); }
    inline float read(int k, float pos, float ph) const {
        int N = levelN(k), mask = N - 1; float fp = pos * (float)(frames - 1); int i0 = (int)fp; float fr = fp - (float)i0; int i1 = std::min(i0 + 1, frames - 1);
        float x = ph * (float)N; int j = (int)x; float t = x - (float)j; int a = j & mask, b = (j + 1) & mask;
        const float* f0 = lv[k] + (size_t)i0 * N; const float* f1 = lv[k] + (size_t)i1 * N;
        float v0 = f0[a] + (f0[b] - f0[a]) * t, v1 = f1[a] + (f1[b] - f1[a]) * t; return v0 + (v1 - v0) * fr;
    }
};
/** Копия таблицы (все уровни) - для редактирования «копировать при записи». */
inline WTable* wtClone(const WTable* o) {
    WTable* t = new WTable(o->frames);
    for (int k = 0; k < WT_LEVELS; k++) std::copy(o->lv[k], o->lv[k] + (size_t)o->frames * WTable::levelN(k), t->lv[k]);
    std::memcpy(t->name, o->name, sizeof t->name); return t;
}
/** Пересобирает кадр f из формы волны (2048 точек): прямой FFT -> гармоники -> все mip-уровни (с нормировкой пика кадра). */
inline void wtSetFrameFromWave(WTable* t, int f, const float* wave) {
    std::vector<float> re(WT_N), im(WT_N, 0.f), cr(1025), ci(1025);
    for (int i = 0; i < WT_N; i++) re[i] = wave[i];
    wtFft(re.data(), im.data(), WT_N, false);
    cr[0] = ci[0] = 0.f; for (int h = 1; h <= 1024; h++) { cr[h] = re[h] / (float)WT_N; ci[h] = im[h] / (float)WT_N; }
    t->buildFrame(f, cr.data(), ci.data());
}
inline void wtRelease(WTable* t) { if (t && t->refs.fetch_sub(1) == 1) delete t; }

// ---- генерация встроенных таблиц (спектрально, детерминированно) ----
namespace wtgen {
inline void spec(int table, int f, int F, float* ar, float* ph) {   // амплитуды и фазы гармоник h=1..1024 для кадра f из F
    float x = F > 1 ? (float)f / (float)(F - 1) : 0.f;
    for (int h = 0; h <= 1024; h++) { ar[h] = 0.f; ph[h] = 0.f; }
    for (int h = 1; h <= 1024; h++) {
        float fh = (float)h, a = 0.f, p = 0.f;
        switch (table) {
            case 0: {   // Basic: sine -> triangle -> saw -> square -> pulse
                float sn = h == 1 ? 1.f : 0.f, tr = (h & 1) ? 1.f / (fh * fh) * ((h % 4) == 1 ? 1.f : -1.f) : 0.f, sw = 1.f / fh * ((h & 1) ? 1.f : -1.f), sq = (h & 1) ? 1.f / fh : 0.f, pl = (1.f / fh) * std::sin(3.14159265f * fh * 0.15f) * 2.f;
                float seg = x * 4.f; int s = (int)seg; if (s > 3) s = 3; float t = seg - (float)s;
                float v0 = s == 0 ? sn : s == 1 ? tr * 8.f : s == 2 ? sw : sq, v1 = s == 0 ? tr * 8.f : s == 1 ? sw : s == 2 ? sq : pl;
                float v = v0 + (v1 - v0) * t; a = std::fabs(v); p = v < 0.f ? 3.14159265f : 0.f; break; }
            case 1: { float w = 0.5f - 0.45f * x; a = std::fabs(std::sin(3.14159265f * fh * w)) / fh; p = 1.5707963f - 3.14159265f * fh * w; break; }   // PWM-пульс 50% -> 5%
            case 2: { float c = 1.f + x * 60.f; a = std::exp(-fh / c) * (1.f / std::sqrt(fh)) * (1.f + 0.6f * std::sin(fh * 0.7f + x * 6.f)); p = (h & 1) ? 0.f : 1.5707963f; break; }   // "цифровая" гармоническая развёртка
            case 3: {   // Гласные: форманты a-e-i-o-u
                static const float F1[5] = {700, 450, 300, 450, 320}, F2[5] = {1200, 1900, 2300, 900, 800};
                float seg = x * 4.f; int s = std::min(3, (int)seg); float t = seg - (float)s; float f1 = F1[s] + (F1[s + 1] - F1[s]) * t, f2 = F2[s] + (F2[s + 1] - F2[s]) * t, f0 = 110.f, fr = fh * f0;
                a = (std::exp(-(fr - f1) * (fr - f1) / (2.f * 140.f * 140.f)) + 0.6f * std::exp(-(fr - f2) * (fr - f2) / (2.f * 220.f * 220.f)) + 0.12f * std::exp(-fr / 3500.f)) / std::sqrt(fh) * 3.f; p = 0.f; break; }
            case 4: { float idx = x * 6.f; float j = std::fabs(std::sin(fh * 0.5f * (0.2f + idx))) / (1.f + 0.06f * fh * (1.f - 0.5f * x)); a = j * (h == 1 ? 1.f : 0.6f); p = fh * idx * 0.9f; break; }   // металл / FM-подобная
            case 5: { float comb = 0.55f + 0.45f * std::cos(fh * (0.5f + 4.f * x)); a = comb / std::pow(fh, 0.75f); p = std::sin(fh * 1.3f + x * 5.f) * 1.4f; break; }   // рычащий (reese-подобный)
            case 6: { a = std::exp(-fh * (0.07f - 0.05f * x)) * ((h & 1) ? 1.f : 0.45f + 0.5f * x) + 0.3f * std::exp(-(fh - 5.f - 20.f * x) * (fh - 5.f - 20.f * x) / 6.f); p = 0.f; break; }   // стекло/колокол
            case 7: { static const int hb[9] = {1, 2, 3, 4, 5, 6, 8, 10, 12}; float amp = 0.f; for (int d = 0; d < 9; d++) if (h == hb[d]) { float ph9 = x * 8.f - (float)d * 0.9f; amp = std::max(0.f, 1.f - std::fabs(ph9 - 0.f) * 0.35f) * (0.3f + 0.7f * (1.f - (float)d / 9.f)); } a = amp; p = 0.f; break; }   // органные "регистры"
        }
        ar[h] = a; ph[h] = p;
    }
}
inline const char* name(int table) { static const char* n[WT_BUILTIN] = {"Basic Shapes", "PWM Sweep", "Digital Sweep", "Vowels", "Metal FM", "Growl", "Glass Bell", "Organ Draw"}; return n[table & 7]; }
}  // namespace wtgen

inline WTable* wtBuiltin(int table) {
    int F = 32; WTable* t = new WTable(F); std::snprintf(t->name, sizeof t->name, "%s", wtgen::name(table));
    std::vector<float> a(1025), p(1025), cr(1025), ci(1025);
    for (int f = 0; f < F; f++) {
        wtgen::spec(table, f, F, a.data(), p.data());
        for (int h = 0; h <= 1024; h++) { cr[h] = 0.5f * a[h] * std::cos(p[h]); ci[h] = 0.5f * a[h] * std::sin(p[h]); }
        t->buildFrame(f, cr.data(), ci.data());
    }
    return t;
}

/** Импорт: data - моно PCM. mode 0 - покадрово (frameSize 0 = автоопределение из 2048/1024/512/256 с делимой длиной), mode 1 - спектральная ресинтеза
 *  (окна Ханна по записи -> амплитудный спектр с нулевой фазой, до 64 кадров). Возвращает nullptr при слишком коротких данных. */
inline WTable* wtFromAudio(const float* data, int len, int frameSize, int mode, const char* nm) {
    if (!data || len < 64) return nullptr;
    WTable* t = nullptr; std::vector<float> re(WT_N), im(WT_N), cr(1025), ci(1025);
    if (mode == 1) {
        int F = 64; if (len < WT_N) { F = 1; }
        t = new WTable(F);
        for (int f = 0; f < t->frames; f++) {
            int st = t->frames > 1 ? (int)((long long)(len - WT_N) * f / (t->frames - 1)) : 0;
            for (int i = 0; i < WT_N; i++) { int j = st + i; float w = 0.5f - 0.5f * std::cos(TWO_PI_F * (float)i / (float)WT_N); re[i] = (j < len ? data[j] : 0.f) * w; im[i] = 0.f; }
            wtFft(re.data(), im.data(), WT_N, false);
            for (int h = 0; h <= 1024; h++) { float mg = std::sqrt(re[h] * re[h] + im[h] * im[h]) / (float)WT_N; cr[h] = mg; ci[h] = 0.f; }   // нулевая фаза: cos-сумма
            cr[0] = 0.f; t->buildFrame(f, cr.data(), ci.data());
        }
    } else {
        int fs = frameSize;
        if (fs <= 0) { static const int cand[4] = {2048, 1024, 512, 256}; fs = 2048; for (int c : cand) if (len % c == 0 && len / c <= WT_MAX_FRAMES && len / c >= 1) { fs = c; break; } }
        fs = std::max(32, std::min(fs, 8192));
        int F = std::max(1, std::min(WT_MAX_FRAMES, len / fs)); if (len < fs) F = 1;
        t = new WTable(F);
        for (int f = 0; f < t->frames; f++) {
            for (int i = 0; i < WT_N; i++) {   // ресэмплинг кадра к 2048 (кубическая интерполяция, цикл замкнут)
                float pos = (float)i * (float)fs / (float)WT_N; int j = (int)pos; float fr = pos - (float)j; int base = f * fs;
                auto g = [&](int k) { int idx = base + ((k % fs) + fs) % fs; return idx < len ? data[idx] : 0.f; };
                re[i] = hermite(g(j - 1), g(j), g(j + 1), g(j + 2), fr); im[i] = 0.f;
            }
            wtFft(re.data(), im.data(), WT_N, false);
            cr[0] = 0.f; ci[0] = 0.f; for (int h = 1; h <= 1024; h++) { cr[h] = re[h] / (float)WT_N; ci[h] = im[h] / (float)WT_N; }   // c = X/N: x = 2*Re(sum c e^{+i..})
            t->buildFrame(f, cr.data(), ci.data());
        }
    }
    if (nm) std::snprintf(t->name, sizeof t->name, "%s", nm);
    return t;
}

// ---------------------------------------------------------------- параметры (расширенные: id 0..WTX_N-1, приходят как OP_INST_SET b = 16 + id)
enum WtExt {
    X_TAB_A = 0, X_TAB_B, X_OCT_A, X_OCT_B, X_SEMI_A, X_SEMI_B, X_LEVEL_A, X_FINE_A, X_WARP_A, X_WARP_B, X_WARPAMT_B, X_PHASE_A, X_PHASE_B, X_RANDPH,
    X_SUB_WAVE, X_SUB_OCT, X_NOISE, X_NOISE_COLOR, X_U_BLEND, X_U_SPREAD,
    X_F1_TYPE = 21, X_F1_DRIVE, X_F2_TYPE, X_F2_CUT, X_F2_RES, X_F2_ENV, X_F_ROUTE, X_F_KEY, X_F_VELCUT, X_VEL_AMP,
    X_E2_A = 31, X_E2_D, X_E2_S, X_E2_R, X_E3_A, X_E3_D, X_E3_S, X_E3_R,
    X_LFO0 = 40,   // 4 LFO по 8 параметров: rate(Гц), shape, sync, div, retrig, fade, phase, bipolar
    X_MODE = 72, X_GLIDE, X_BEND_RANGE, X_MOD_WHEEL, X_TRANSPOSE,
    X_MTX = 80,    // 16 слотов x 3: src, dst, amount(-1..1)
    X_LFOSHAPE = 140,   // 4 x 32 точки пользовательской формы LFO
    // ---- Wavetable Pro (beta20): OSC C, режимы осцилляторов, гранулятор/сэмплер, слой Attack
    X_TAB_C = 280, X_OCT_C, X_SEMI_C, X_LEVEL_C, X_FINE_C, X_WARP_C, X_WARPAMT_C, X_PHASE_C, X_POS_C,   // 280..288 (OSC C; уровень по умолчанию 0)
    X_OSCMODE = 290,    // 290..292: режим осциллятора A/B/C: 0 Wavetable, 1 Granular, 2 Sampler
    X_GR = 300,         // 300..329: по 10 параметров на осциллятор A/B/C (см. WtGr)
    X_ATK_LVL = 330, X_ATK_FOLLOW, X_ATK_TUNE, X_ATK_LEN, X_ATK_ROOT,   // слой Attack: однократный сэмпл на старте ноты
    X_NOISE_DEC = 335,  // затухание шума: 0 = постоянный, иначе 0..1 -> 10 мс .. 2 с
    X_NOISE_LP = 336,   // срез шума (0..1; 1 = открыт)
    // ---- Итерация D: матрица 24 слотов (слоты 16..23 здесь), MSEG-кривые LFO, встроенная FX-стойка
    X_MTX2 = 350,       // 8 слотов x 3 (слоты 16..23)
    X_MSEG = 380,       // 4 LFO x 25: [0] число точек (2..8), далее (x, y -1..1, tension -1..1) x 8
    X_FXR = 500,        // 136 значений ядра MultiFxCore (см. MultiFx.h); 628..635 - только чтение (метры)
    WTX_N = 640
};
constexpr int WT_MSEG_PTS = 8, WT_MTX_SLOTS = 24;
// Смещения внутри блока гранулятора/сэмплера одного осциллятора (X_GR + osc*10 + ...)
enum WtGr { G_POS = 0, G_SIZE, G_DENS, G_SPRAY, G_JIT, G_ROOT, G_LOOP, G_LS, G_LE, G_REV, G_STRIDE = 10 };
constexpr int WT_SMP_SLOTS = 4;   // 0..2 = осцилляторы A/B/C, 3 = слой Attack
enum WtSrc { S_NONE = 0, S_LFO1, S_LFO2, S_LFO3, S_LFO4, S_ENV2, S_ENV3, S_VEL, S_KEY, S_MODW, S_RAND, S_COUNT };
enum WtDst { D_NONE = 0, D_POS_A, D_POS_B, D_PITCH, D_PITCH_A, D_PITCH_B, D_LEVEL_A, D_LEVEL_B, D_SUB, D_CUT1, D_RES1, D_CUT2, D_RES2, D_WARP_A, D_WARP_B, D_UDET, D_VOL, D_PAN, D_NOISE, D_DRIVE, D_POS_C, D_PITCH_C, D_LEVEL_C, D_GSIZE, D_GDENS, D_ATK, D_COUNT };

class WavetableSynth : public Instrument {
public:
    static constexpr int NV = 8, NU = 16, CR = 16;
    float x[WTX_N];
    WavetableSynth() {
        type = 7; for (int i = 0; i < WTX_N; i++) x[i] = 0.f;
        p[0] = 0.f; p[1] = 0.5f; p[2] = 0.f; p[3] = 0.5f; p[4] = 0.f; p[5] = 0.f; p[6] = 0.3f; p[7] = 0.85f; p[8] = 0.1f; p[9] = 0.4f; p[10] = 0.02f; p[11] = 0.45f; p[12] = 0.6f; p[13] = 0.3f; p[14] = 0.f; p[15] = 0.7f;
        x[X_TAB_A] = 0; x[X_TAB_B] = 1; x[X_LEVEL_A] = 1.f; x[X_SUB_OCT] = -1; x[X_U_BLEND] = 0.7f; x[X_U_SPREAD] = 0.6f; x[X_F1_TYPE] = 1; x[X_F_KEY] = 0.f; x[X_VEL_AMP] = 0.6f;
        x[X_E2_A] = 0.02f; x[X_E2_D] = 0.45f; x[X_E2_S] = 0.f; x[X_E2_R] = 0.3f; x[X_E3_A] = 0.02f; x[X_E3_D] = 0.45f; x[X_E3_S] = 0.f; x[X_E3_R] = 0.3f;
        for (int k = 0; k < 4; k++) { float* l = x + X_LFO0 + k * 8; l[0] = 2.f * (float)(k + 1); l[3] = 3; l[4] = 0.f; l[7] = 1.f; for (int i = 0; i < 32; i++) x[X_LFOSHAPE + k * 32 + i] = std::sin(TWO_PI_F * (float)i / 32.f); }
        x[X_BEND_RANGE] = 2.f; x[X_F2_CUT] = 0.6f; x[X_F2_RES] = 0.1f;
        x[X_TAB_C] = 2; x[X_LEVEL_C] = 0.f; x[X_POS_C] = 0.5f; x[X_NOISE_LP] = 1.f; x[X_ATK_ROOT] = 60; x[X_ATK_LVL] = 0.8f; x[X_ATK_FOLLOW] = 0.f;
        for (int o = 0; o < 3; o++) { float* g = x + X_GR + o * G_STRIDE; g[G_POS] = 0.f; g[G_SIZE] = 0.45f; g[G_DENS] = 0.4f; g[G_SPRAY] = 0.1f; g[G_ROOT] = 60; g[G_LOOP] = 1; g[G_LS] = 0.f; g[G_LE] = 1.f; }
        for (int k = 0; k < 4; k++) { float* m = x + X_MSEG + k * 25; m[0] = 4; const float d[12] = {0, 0, 0, 0.25f, 1, 0, 0.75f, -1, 0, 1, 0, 0}; for (int i = 0; i < 12; i++) m[1 + i] = d[i]; }
        for (int i = 0; i < 1024; i++) hann[i] = 0.5f - 0.5f * std::cos(TWO_PI_F * (float)i / 1024.f);
        for (int i = 0; i < WT_SMP_SLOTS; i++) smp[i] = nullptr;
        for (int i = 0; i < WT_SLOTS; i++) tab[i] = nullptr;
        for (int i = 0; i < WT_BUILTIN; i++) tab[i] = wtBuiltin(i);
        for (int i = 0; i < NV; i++) voice[i] = Voice();
        rng.seed(777);
    }
    ~WavetableSynth() override { for (int i = 0; i < WT_SLOTS; i++) wtRelease(tab[i]); for (int i = 0; i < WT_SMP_SLOTS; i++) sampleRelease(smp[i]); }
    /** root = нота + 128*(слот+1): слот 0..2 - осцилляторы A/B/C, 3 - Attack; без кодирования слота -> осциллятор A. Возвращает прежний буфер (для retire). */
    SampleData* swapSample(SampleData* s, int root) override {
        int slot = root >= 128 ? (root >> 7) - 1 : 0; if (slot < 0 || slot >= WT_SMP_SLOTS) return s;
        for (auto& vv : voice) { for (auto& go : vv.go) for (auto& g : go.g) g.on = false; if (slot == 3) vv.atkOn = false; }
        SampleData* o = smp[slot]; smp[slot] = s; return o;
    }
    void setExt(int id, float v) override {
        if (id < 0 || id >= WTX_N) return;
        if (id >= X_FXR) { fxr.setExt(id - X_FXR, v); return; }
        x[id] = v;
    }
    float getExt(int id) const override { return id >= X_FXR && id < WTX_N ? fxr.getExt(id - X_FXR) : id >= 0 && id < X_FXR ? x[id] : 0.f; }
    void* swapTable(int slot, void* t) override { if (slot < 0 || slot >= WT_SLOTS) return t; WTable* o = tab[slot]; tab[slot] = (WTable*)t; return o; }
    WTable* table(int s) const { return tab[s < 0 ? 0 : (s >= WT_SLOTS ? WT_SLOTS - 1 : s)]; }

    void noteOn(int note, float vel) override {
        int vi = -1; held[note & 127] = true;
        if (x[X_MODE] > 0.5f) {   // моно: один голос, legato с глайдом, если предыдущая нота ещё держится
            Voice& m = voice[0]; bool legato = m.on && m.gate;
            m.target = midiHz(note); if (!legato) m.freq = m.target; m.note = note; m.vel = vel; m.gate = true;
            if (!legato) start(m, note, vel, true);
            m.on = true; m.age = ++clock; return;
        }
        uint32_t oldest = 0xffffffffu;
        for (int i = 0; i < NV; i++) if (!voice[i].on) { vi = i; break; }
        if (vi < 0) for (int i = 0; i < NV; i++) if (voice[i].age < oldest) { oldest = voice[i].age; vi = i; }
        Voice& v = voice[vi]; v.target = v.freq = midiHz(note); start(v, note, vel, false); v.on = true; v.gate = true; v.age = ++clock; v.note = note; v.vel = vel;
    }
    void noteOff(int note) override {
        held[note & 127] = false;
        if (x[X_MODE] > 0.5f) {
            Voice& m = voice[0]; if (!m.on) return; int alt = -1; for (int n = 127; n >= 0; n--) if (held[n]) { alt = n; break; }
            if (alt >= 0) { if (m.note == note) { m.target = midiHz(alt); m.note = alt; } } else m.gate = false;
            return;
        }
        for (int i = 0; i < NV; i++) if (voice[i].on && voice[i].gate && voice[i].note == note) voice[i].gate = false;
    }
    void allOff() override { for (int i = 0; i < NV; i++) { voice[i].on = false; voice[i].gate = false; } for (bool& h : held) h = false; }

    void render(float* l, float* r, int n, double bpm) override {
        if (n <= 0) return;
        beatsPerSec = (float)(bpm / 60.0);
        for (int off = 0; off < n; off += 64) {   // глобальные LFO продвигаются по мелким блокам, чтобы свободно бегущая фаза была плавной при любом размере вызова
            int c = std::min(64, n - off);
            if (fxr.anyOn()) {   // FX-стойка синтезатора: голоса -> временный буфер -> стойка -> выход
                float tl[64] = {}, tr[64] = {};
                for (int i = 0; i < NV; i++) if (voice[i].on) renderVoice(voice[i], tl, tr, c);
                FxCtx fc{bpm, beat < 0.0 ? 0.0 : beat}; fxr.process(tl, tr, c, fc);
                for (int i = 0; i < c; i++) { l[off + i] += tl[i]; r[off + i] += tr[i]; }
            } else
            for (int i = 0; i < NV; i++) if (voice[i].on) renderVoice(voice[i], l + off, r + off, c);
            for (int k = 0; k < 4; k++) gLfoPh[k] = std::fmod(gLfoPh[k] + lfoInc(k) * (float)c, 1.f);
        }
    }

private:
    struct Env { float v = 0.f; int stage = 0; /*0 idle 1 att 2 dec 3 sus 4 rel*/ };
    struct Svf { float s1 = 0.f, s2 = 0.f; };
    static constexpr int GR = 16;
    struct Grain { bool on = false; float pos = 0.f, inc = 1.f, age = 0.f, len = 1.f, gl = 1.f, gr = 1.f; };
    struct GOsc { Grain g[GR]; float timer = 1.f, spos = 0.f; int dir = 1; };
    struct Voice {
        GOsc go[3]; float phC[NU] = {}, atkPos = 0.f, noiseEnv = 1.f, nlpL = 0.f, nlpR = 0.f; bool atkOn = false; float lastC = 0.f;
        bool on = false, gate = false; int note = 60; float vel = 1.f, freq = 261.f, target = 261.f; uint32_t age = 0; int heldCount = 0;
        float phA[NU] = {}, phB[NU] = {}, phSub = 0.f, uOff[NU] = {}, uPan[NU] = {}, rnd = 0.f, lastA = 0.f, lastB = 0.f;
        Env amp, e2, e3; Svf f1[2][2], f2[2][2]; float cutS1 = 0.f, cutS2 = 0.f, vp[4] = {}, vsh[4] = {}, vsm[4] = {}, vlast[4] = {}, age_t = 0.f, pinkL = 0.f, pinkR = 0.f;
        float comb[4][2048] = {}; int cpos = 0; float ampPrev = 0.f;
    };
    MultiFxCore fxr{false}; Voice voice[NV]; WTable* tab[WT_SLOTS]; SampleData* smp[WT_SMP_SLOTS]; float hann[1024]; uint32_t clock = 0; Rng rng; float gLfoPh[4] = {}; float beatsPerSec = 2.f; bool held[128] = {};
    float gsh[4] = {}, gsm[4] = {}, glast[4] = {};

    static float midiHz(int n) { return 440.f * std::exp2(((float)n - 69.f) / 12.f); }
    float envTime(float v) const { return 0.001f * std::pow(8000.f, clampf(v, 0.f, 1.f)); }
    float lfoInc(int k) const {
        const float* l = x + X_LFO0 + k * 8; static const float divs[9] = {0.25f, 0.5f, 0.75f, 1.f, 1.5f, 2.f, 4.f, 8.f, 16.f};
        float hz = l[2] > 0.5f ? beatsPerSec / divs[(int)clampf(l[3], 0.f, 8.f)] : l[0]; return hz / (float)SR;
    }
    void start(Voice& v, int note, float vel, bool mono) {
        (void)mono; held[note & 127] = true;
        int nu = 1 + (int)std::lround(clampf(p[5], 0.f, 1.f) * 15.f); float blend = x[X_U_BLEND], spread = x[X_U_SPREAD];
        for (int u = 0; u < NU; u++) {
            float o = nu > 1 ? ((float)u / (float)(nu - 1)) * 2.f - 1.f : 0.f; float nz = rng.next() * 0.25f * blend; v.uOff[u] = clampf(o + nz * (u == nu / 2 && (nu & 1) ? 0.f : 1.f), -1.f, 1.f);
            v.uPan[u] = nu > 1 ? o * spread : 0.f;
            float rr = x[X_RANDPH] > 0.5f ? 1.f : 0.f;
            v.phA[u] = x[X_PHASE_A] + rng.uni() * rr; v.phB[u] = x[X_PHASE_B] + rng.uni() * rr;
            v.phA[u] -= std::floor(v.phA[u]); v.phB[u] -= std::floor(v.phB[u]);
            v.phC[u] = x[X_PHASE_C] + rng.uni() * rr; v.phC[u] -= std::floor(v.phC[u]);
        }
        for (int o = 0; o < 3; o++) {
            GOsc& go = v.go[o]; for (auto& g : go.g) g.on = false; go.timer = 1.f; go.dir = 1;
            const SampleData* sd = smp[o]; go.spos = sd ? clampf(x[X_GR + o * G_STRIDE + G_POS], 0.f, 1.f) * (float)sd->frames : 0.f;
        }
        v.atkPos = 0.f; v.atkOn = smp[3] != nullptr && x[X_ATK_LVL] > 0.001f; v.noiseEnv = 1.f; v.nlpL = v.nlpR = 0.f;
        v.phSub = 0.f; v.rnd = rng.next(); v.amp.stage = 1; v.amp.v = 0.f; v.e2.stage = 1; v.e2.v = 0.f; v.e3.stage = 1; v.e3.v = 0.f; v.age_t = 0.f; v.ampPrev = 0.f;
        for (int k = 0; k < 4; k++) { v.vp[k] = x[X_LFO0 + k * 8 + 6]; v.vsh[k] = rng.next(); v.vlast[k] = v.vsh[k]; v.vsm[k] = v.vsh[k]; }
        for (int c = 0; c < 2; c++) for (int s = 0; s < 2; s++) { v.f1[c][s] = Svf(); v.f2[c][s] = Svf(); }
        std::memset(v.comb, 0, sizeof v.comb); v.vel = vel;
    }
    /** MSEG: до 8 точек (x возрастает от 0 до 1, y -1..1), у каждого сегмента своё натяжение (степенная кривая 4^tension). */
    float msegVal(int k, float ph) const {
        const float* m = x + X_MSEG + k * 25; int n = (int)m[0]; if (n < 2) { return std::sin(TWO_PI_F * ph); } n = std::min(n, WT_MSEG_PTS);
        int i = 0; while (i < n - 2 && ph >= m[1 + (i + 1) * 3]) i++;
        float x0 = m[1 + i * 3], y0 = m[2 + i * 3], t0 = m[3 + i * 3], x1 = m[1 + (i + 1) * 3], y1 = m[2 + (i + 1) * 3];
        float u = x1 > x0 ? clampf((ph - x0) / (x1 - x0), 0.f, 1.f) : 0.f; float w = t0 == 0.f ? u : std::pow(u, std::pow(4.f, t0));
        return y0 + (y1 - y0) * w;
    }
    float lfoVal(Voice& v, int k, float fadeG) {
        const float* l = x + X_LFO0 + k * 8; float ph = l[4] > 0.5f ? v.vp[k] : gLfoPh[k]; ph -= std::floor(ph); int sh = (int)l[1]; float y = 0.f;
        switch (sh) {
            case 0: y = std::sin(TWO_PI_F * ph); break;
            case 1: y = ph < 0.5f ? 4.f * ph - 1.f : 3.f - 4.f * ph; break;
            case 2: y = 2.f * ph - 1.f; break;
            case 3: y = 1.f - 2.f * ph; break;
            case 4: y = ph < 0.5f ? 1.f : -1.f; break;
            case 5: y = v.vsh[k]; break;
            case 6: y = v.vsm[k]; break;
            case 8: y = msegVal(k, ph); break;
            default: { float fp = ph * 32.f; int i0 = (int)fp & 31, i1 = (i0 + 1) & 31; float fr = fp - std::floor(fp); const float* c = x + X_LFOSHAPE + k * 32; y = c[i0] + (c[i1] - c[i0]) * fr; }
        }
        if (l[7] < 0.5f) y = 0.5f * (y + 1.f);   // унполярный режим 0..1
        return y * fadeG;
    }
    inline float osc(const WTable* t, int lvl, float pos, float ph, int mode, float amt, float other) const {
        float p2 = ph;
        switch (mode) {
            case 1: p2 = ph + amt * (ph * ph - ph); break;
            case 2: p2 = ph + amt * ((1.f - (1.f - ph) * (1.f - ph)) - ph); break;
            case 3: { float q = ph * (1.f + 7.f * amt); p2 = q - std::floor(q); break; }
            case 4: p2 = ph + amt * ((ph < 0.5f ? 2.f * ph : 2.f - 2.f * ph) - ph); break;
            case 5: p2 = std::min(ph / (1.f - 0.9f * amt), 0.9999f); break;
            case 6: { float q = ph + amt * other * 0.5f; p2 = q - std::floor(q); break; }
            default: break;
        }
        float s = t->read(lvl, pos, p2);
        if (mode == 7) s *= (1.f - amt) + amt * other;
        return s;
    }
    // TPT-SVF; возвращает LP/BP/HP за один проход
    static inline void svf(Svf& st, float in, float g, float k, float& lp, float& bp, float& hp) {
        float hp_ = (in - (k + g) * st.s1 - st.s2) / (1.f + g * (g + k)); float bp_ = g * hp_ + st.s1; st.s1 = g * hp_ + bp_; float lp_ = g * bp_ + st.s2; st.s2 = g * bp_ + lp_;
        lp = lp_; bp = bp_; hp = hp_;
    }
    float filt(Svf (&st)[2], int type, float in, float g, float k, float freq, float* comb, int cpos, int ch) {   // comb: [4][2048]; ch 0..3
        float lp, bp, hp;
        switch (type) {
            case 0: svf(st[0], in, g, k, lp, bp, hp); return lp;
            case 1: svf(st[0], in, g, k, lp, bp, hp); { float o = lp; svf(st[1], o, g, 1.2f, lp, bp, hp); return lp; }
            case 2: svf(st[0], in, g, k, lp, bp, hp); return hp;
            case 3: svf(st[0], in, g, k, lp, bp, hp); { float o = hp; svf(st[1], o, g, 1.2f, lp, bp, hp); return hp; }
            case 4: svf(st[0], in, g, k, lp, bp, hp); return bp * k;
            case 5: svf(st[0], in, g, k, lp, bp, hp); return lp + hp;
            case 6: svf(st[0], in, g, k, lp, bp, hp); return in + bp * (1.f / std::max(k, 0.15f) - 1.f) * 0.5f;
            default: { float d = clampf((float)SR / std::max(freq, 40.f), 4.f, 2040.f); int ip = (int)d; float fr = d - (float)ip; float* c = comb + ch * 2048;
                float d0 = c[(cpos - ip) & 2047], d1 = c[(cpos - ip - 1) & 2047]; float del = d0 + (d1 - d0) * fr; float o = in + del * (1.f - k * 0.45f) * 0.8f; c[cpos & 2047] = o; return o * 0.6f; }
        }
    }
    void stepEnv(Env& e, float a, float d, float s, float rl, int n) {
        float tA = envTime(a), tD = envTime(d), tR = envTime(rl);
        switch (e.stage) {
            case 1: e.v += (float)n / (std::max(tA, 0.0007f) * (float)SR); if (e.v >= 1.f) { e.v = 1.f; e.stage = 2; } break;
            case 2: e.v = s + (e.v - s) * std::exp(-4.6f * (float)n / (tD * (float)SR)); if (std::fabs(e.v - s) < 0.0005f) { e.v = s; e.stage = 3; } break;
            case 3: e.v = s; break;
            case 4: e.v *= std::exp(-4.6f * (float)n / (tR * (float)SR)); if (e.v < 0.0003f) { e.v = 0.f; e.stage = 0; } break;
        }
    }
    // ---------------- гранулятор / сэмплер / слой Attack
    struct GParam { float pos, lenS, rate, spray, jit, inc0, rev, norm, ls, le, loop; };
    static inline float rdLin(const float* b, int n, float pos) { int i = (int)pos; if (pos < 0.f || i >= n - 1) return 0.f; float t = pos - (float)i; return b[i] + (b[i + 1] - b[i]) * t; }
    static inline float rdHerm(const float* b, int n, float pos) {
        if (pos < 0.f) return 0.f; int i = (int)pos; if (i >= n - 1) return 0.f; float t = pos - (float)i;
        return hermite(i > 0 ? b[i - 1] : b[i], b[i], b[i + 1], i + 2 < n ? b[i + 2] : b[i + 1], t);
    }
    GParam grainParams(int o, float freq, float posMod, float sizeMod, float densMod) const {
        const float* g = x + X_GR + o * G_STRIDE; GParam q;
        q.pos = clampf(g[G_POS] + posMod, 0.f, 1.f);
        float size = clampf(g[G_SIZE] + sizeMod, 0.f, 1.f), dens = clampf(g[G_DENS] + densMod, 0.f, 1.f);
        q.lenS = 0.010f * std::pow(25.f, size); float ov = 1.f + dens * 7.f;
        q.rate = ov / (q.lenS * (float)SR); q.norm = 1.f / std::max(1.f, std::sqrt(ov * 0.5f));
        q.spray = clampf(g[G_SPRAY], 0.f, 1.f); q.jit = clampf(g[G_JIT], 0.f, 1.f); q.rev = clampf(g[G_REV], 0.f, 1.f);
        q.inc0 = freq / midiHz((int)clampf(g[G_ROOT], 0.f, 127.f));
        q.ls = clampf(g[G_LS], 0.f, 1.f); q.le = clampf(g[G_LE], 0.f, 1.f); q.loop = g[G_LOOP];
        return q;
    }
    void granularTick(GOsc& go, const SampleData* sd, const GParam& q, float& oL, float& oR) {
        const int n = sd->frames; const bool st = sd->r != sd->l;
        go.timer += q.rate;
        while (go.timer >= 1.f) {
            go.timer -= 1.f; Grain* fg = nullptr; for (auto& g : go.g) if (!g.on) { fg = &g; break; }
            if (!fg) break;
            float sp = clampf(q.pos + q.spray * rng.next() * 0.5f, 0.f, 1.f), start = sp * (float)(n - 1);
            float inc = q.inc0 * std::exp2(q.jit * rng.next() * (200.f / 1200.f)), lenSamp = q.lenS * (float)SR;
            bool rev = q.rev > 0.f && rng.uni() < q.rev;
            fg->pos = rev ? start + inc * lenSamp : start; fg->inc = rev ? -inc : inc; fg->age = 0.f; fg->len = 1.f / lenSamp;
            float pn = rng.next() * x[X_U_SPREAD] * 0.5f; fg->gl = std::sqrt(0.5f * (1.f - pn)) * 1.4142f; fg->gr = std::sqrt(0.5f * (1.f + pn)) * 1.4142f; fg->on = true;
        }
        for (auto& g : go.g) {
            if (!g.on) continue;
            float w = hann[(int)(g.age * 1023.f)]; float sl = rdLin(sd->l, n, g.pos), sr = st ? rdLin(sd->r, n, g.pos) : sl;
            oL += sl * w * g.gl * q.norm; oR += sr * w * g.gr * q.norm; g.pos += g.inc; g.age += g.len; if (g.age >= 1.f) g.on = false;
        }
    }
    void samplerTick(GOsc& go, const SampleData* sd, const GParam& q, float& oL, float& oR) {
        const int n = sd->frames; const bool st = sd->r != sd->l;
        float ls = q.ls * (float)(n - 1), le = q.le * (float)(n - 1); if (le < ls + 32.f) le = std::min((float)(n - 1), ls + 32.f);
        const int loop = (int)q.loop; float pos = go.spos; float xf = std::min(256.f, (le - ls) * 0.25f);
        if (loop == 0 && pos >= (float)(n - 1)) return;
        float sl = rdHerm(sd->l, n, pos), sr = st ? rdHerm(sd->r, n, pos) : sl;
        if (loop == 1 && xf > 1.f && pos > le - xf) {   // кроссфейд конца петли с её началом (без щелчка)
            float t = (pos - (le - xf)) / xf, p2 = ls + (pos - (le - xf)); float l2 = rdHerm(sd->l, n, p2), r2 = st ? rdHerm(sd->r, n, p2) : l2;
            sl += (l2 - sl) * t; sr += (r2 - sr) * t;
        }
        oL += sl; oR += sr; pos += (float)go.dir * q.inc0;
        if (loop == 1) { if (pos >= le) pos -= (le - ls - xf); }
        else if (loop == 2) { if (pos >= le) { pos = 2.f * le - pos; go.dir = -1; } else if (pos <= ls) { pos = 2.f * ls - pos; go.dir = 1; } }
        go.spos = pos;
    }

    void renderVoice(Voice& v, float* outL, float* outR, int n) {
        const float tpose = x[X_TRANSPOSE];
        int done = 0;
        while (done < n) {
            int m = std::min(CR, n - done);
            // ---- огибающие и LFO (блоковый темп)
            if (!v.gate && v.amp.stage != 4 && v.amp.stage != 0) { v.amp.stage = 4; v.e2.stage = v.e2.stage ? 4 : 0; v.e3.stage = v.e3.stage ? 4 : 0; }
            stepEnv(v.amp, this->v(10), this->v(11), this->v(12), this->v(13), m);
            stepEnv(v.e2, x[X_E2_A], x[X_E2_D], x[X_E2_S], x[X_E2_R], m); stepEnv(v.e3, x[X_E3_A], x[X_E3_D], x[X_E3_S], x[X_E3_R], m);
            if (v.amp.stage == 0) { v.on = false; return; }
            v.age_t += (float)m / (float)SR;
            for (int k = 0; k < 4; k++) {
                const float* l = x + X_LFO0 + k * 8; float inc = lfoInc(k) * (float)m; float old = v.vp[k]; v.vp[k] += inc; if (std::floor(v.vp[k]) > std::floor(old)) { v.vsh[k] = rng.next(); v.vlast[k] = v.vsm[k]; }
                if (std::floor(gLfoPh[k] + inc) > std::floor(gLfoPh[k])) {}   // глобальный S&H хранится в voice (достаточно для звучания)
                v.vsm[k] += (v.vsh[k] - v.vsm[k]) * clampf(inc * 4.f, 0.f, 1.f); (void)l;
            }
            float src[S_COUNT] = {0.f};
            for (int k = 0; k < 4; k++) { float fd = x[X_LFO0 + k * 8 + 5]; float fg = fd > 0.001f ? clampf(v.age_t / (fd * 4.f), 0.f, 1.f) : 1.f; src[S_LFO1 + k] = lfoVal(v, k, fg); }
            src[S_ENV2] = v.e2.v; src[S_ENV3] = v.e3.v; src[S_VEL] = v.vel; src[S_KEY] = ((float)v.note - 60.f) / 60.f; src[S_MODW] = x[X_MOD_WHEEL]; src[S_RAND] = v.rnd;
            float dst[D_COUNT] = {0.f};
            for (int s = 0; s < WT_MTX_SLOTS; s++) { const float* mx = s < 16 ? x + X_MTX + s * 3 : x + X_MTX2 + (s - 16) * 3; int sc = (int)mx[0], dc = (int)mx[1]; if (sc > 0 && sc < S_COUNT && dc > 0 && dc < D_COUNT) dst[dc] += src[sc] * mx[2]; }
            // ---- глайд, высота
            if (x[X_MODE] > 0.5f && x[X_GLIDE] > 0.0005f) v.freq += (v.target - v.freq) * clampf((float)m / ((float)SR * std::max(x[X_GLIDE], 0.002f)), 0.f, 1.f); else v.freq = v.target;
            float bendSemi = tpose + dst[D_PITCH] * 12.f;
            float fA = v.freq * std::exp2((bendSemi + x[X_OCT_A] * 12.f + x[X_SEMI_A] + (x[X_FINE_A]) * 0.01f + dst[D_PITCH_A] * 12.f) / 12.f);
            float fB = v.freq * std::exp2((bendSemi + x[X_OCT_B] * 12.f + x[X_SEMI_B] + (this->v(3) - 0.5f) * 1.f + dst[D_PITCH_B] * 12.f) / 12.f);
            float posA = clampf(this->v(0) + dst[D_POS_A], 0.f, 1.f), posB = clampf(this->v(1) + dst[D_POS_B], 0.f, 1.f);
            float lvA = clampf(x[X_LEVEL_A] + dst[D_LEVEL_A], 0.f, 1.f), lvB = clampf(this->v(2) + dst[D_LEVEL_B], 0.f, 1.f), lvSub = clampf(this->v(4) + dst[D_SUB], 0.f, 1.f), lvN = clampf(x[X_NOISE] + dst[D_NOISE], 0.f, 1.f);
            float wA = clampf(this->v(14) + dst[D_WARP_A], 0.f, 1.f), wB = clampf(x[X_WARPAMT_B] + dst[D_WARP_B], 0.f, 1.f);
            float fC = v.freq * std::exp2((bendSemi + x[X_OCT_C] * 12.f + x[X_SEMI_C] + x[X_FINE_C] * 0.01f + dst[D_PITCH_C] * 12.f) / 12.f);
            float posC = clampf(x[X_POS_C] + dst[D_POS_C], 0.f, 1.f), lvC = clampf(x[X_LEVEL_C] + dst[D_LEVEL_C], 0.f, 1.f), wC = clampf(x[X_WARPAMT_C], 0.f, 1.f);
            const int omode[3] = {(int)x[X_OSCMODE], (int)x[X_OSCMODE + 1], (int)x[X_OSCMODE + 2]};
            const float olv[3] = {lvA, lvB, lvC}; const float ofr[3] = {fA, fB, fC};
            const float opmod[3] = {dst[D_POS_A], dst[D_POS_B], dst[D_POS_C]};
            GParam gq[3]; bool gon[3] = {false, false, false};
            for (int o = 0; o < 3; o++) if (omode[o] > 0 && olv[o] > 0.0005f && smp[o]) { gon[o] = true; gq[o] = grainParams(o, ofr[o], opmod[o], dst[D_GSIZE], dst[D_GDENS]); }
            const bool wtOn[3] = {omode[0] == 0 && lvA > 0.f, omode[1] == 0 && lvB > 0.f, omode[2] == 0 && lvC > 0.f};
            int nu = 1 + (int)std::lround(clampf(this->v(5), 0.f, 1.f) * 15.f);
            float detCents = clampf(this->v(6) + dst[D_UDET], 0.f, 1.f); detCents = detCents * detCents * 100.f;
            int modeA = (int)x[X_WARP_A], modeB = (int)x[X_WARP_B];
            const WTable* tA = table((int)x[X_TAB_A]); const WTable* tB = table((int)x[X_TAB_B]); const WTable* tC = table((int)x[X_TAB_C]);
            if (!tA) tA = tab[0]; if (!tB) tB = tab[0]; if (!tC) tC = tab[0];
            const int modeC = (int)x[X_WARP_C];
            float ratioWarp = (modeA == 3 || modeB == 3) ? 2.f : 1.f;
            int lvA_ = tA->levelFor(fA * std::exp2(detCents / 1200.f) * ratioWarp), lvB_ = tB->levelFor(fB * std::exp2(detCents / 1200.f) * ratioWarp);
            if (modeA == 3 && wA > 0.f) lvA_ = std::min(WT_LEVELS - 1, lvA_ + 1);
            if (modeB == 3 && wB > 0.f) lvB_ = std::min(WT_LEVELS - 1, lvB_ + 1);
            int lvC_ = tC->levelFor(fC * std::exp2(detCents / 1200.f) * (modeC == 3 ? 2.f : 1.f)); if (modeC == 3 && wC > 0.f) lvC_ = std::min(WT_LEVELS - 1, lvC_ + 1);
            float incA[NU], incB[NU], incC[NU];
            for (int u = 0; u < nu; u++) { float cr = std::exp2(v.uOff[u] * detCents / 1200.f); incA[u] = fA * cr / (float)SR; incB[u] = fB * cr / (float)SR; incC[u] = fC * cr / (float)SR; }
            // слой Attack и затухание шума
            float atkG = clampf(x[X_ATK_LVL] + dst[D_ATK], 0.f, 1.5f); float atkInc = 1.f, atkEnd = 0.f;
            if (v.atkOn && smp[3]) {
                float tune = std::exp2(x[X_ATK_TUNE] / 12.f);
                atkInc = x[X_ATK_FOLLOW] > 0.5f ? v.freq / midiHz((int)clampf(x[X_ATK_ROOT], 0.f, 127.f)) * tune : tune;
                atkEnd = (float)smp[3]->frames; if (x[X_ATK_LEN] > 0.001f) atkEnd = std::min(atkEnd, 0.005f * std::pow(200.f, x[X_ATK_LEN]) * (float)SR * atkInc);
            }
            float nDecMul = 1.f; if (x[X_NOISE_DEC] > 0.001f) nDecMul = std::exp(-4.6f / (0.01f * std::pow(200.f, clampf(x[X_NOISE_DEC], 0.f, 1.f)) * (float)SR));
            float nlpA = 0.02f + 0.98f * clampf(x[X_NOISE_LP], 0.f, 1.f) * clampf(x[X_NOISE_LP], 0.f, 1.f);
            float unorm = 1.f / std::sqrt((float)nu);
            // ---- фильтры
            float keyOct = (x[X_F_KEY]) * ((float)v.note - 60.f) / 12.f;
            auto cutHz = [&](float c, float envAmt, float velAmt, float modv) { float e = clampf(c + modv + envAmt * v.e2.v + velAmt * (v.vel - 0.7f) + 0.f, 0.f, 1.f); return 20.f * std::pow(1000.f, e) * std::exp2(keyOct); };
            float c1 = cutHz(this->v(7), (this->v(9) - 0.5f) * 1.6f, x[X_F_VELCUT], dst[D_CUT1]);
            float c2 = cutHz(x[X_F2_CUT], x[X_F2_ENV], 0.f, dst[D_CUT2]);
            c1 = clampf(c1, 20.f, 18000.f); c2 = clampf(c2, 20.f, 18000.f);
            float g1 = std::tan(3.14159265f * c1 / (float)SR), g2 = std::tan(3.14159265f * c2 / (float)SR);
            float k1 = 2.f - 1.95f * clampf(this->v(8) + dst[D_RES1], 0.f, 1.f), k2 = 2.f - 1.95f * clampf(x[X_F2_RES] + dst[D_RES2], 0.f, 1.f);
            int ft1 = (int)x[X_F1_TYPE], ft2 = (int)x[X_F2_TYPE] - 1; bool f2on = x[X_F2_TYPE] > 0.5f; bool par = x[X_F_ROUTE] > 0.5f;
            float drive = clampf(x[X_F1_DRIVE] + dst[D_DRIVE], 0.f, 1.f), dg = 1.f + drive * 9.f;
            float volume = this->v(15) * (1.f + dst[D_VOL]); float pan = clampf(dst[D_PAN], -1.f, 1.f);
            float velG = (1.f - x[X_VEL_AMP]) + x[X_VEL_AMP] * v.vel;
            float ampTarget = v.amp.v * v.amp.v * velG * volume * 0.5f;   // квадратичная кривая огибающей
            float ampStep = (ampTarget - v.ampPrev) / (float)m, ampCur = v.ampPrev;
            float subInc = v.freq * std::exp2((bendSemi + x[X_SUB_OCT] * 12.f) / 12.f) / (float)SR; int subWave = (int)x[X_SUB_WAVE]; float colour = x[X_NOISE_COLOR];
            for (int i = 0; i < m; i++) {
                float mixL = 0.f, mixR = 0.f, aS = 0.f, bS = 0.f;
                for (int u = 0; u < nu; u++) {
                    float a = wtOn[0] ? osc(tA, lvA_, posA, v.phA[u], modeA, wA, v.lastB) : 0.f;
                    float b = wtOn[1] ? osc(tB, lvB_, posB, v.phB[u], modeB, modeB == 6 ? wB : wB, v.lastA) : 0.f;
                    float c = wtOn[2] ? osc(tC, lvC_, posC, v.phC[u], modeC, wC, v.lastA) : 0.f;
                    v.phA[u] += incA[u]; if (v.phA[u] >= 1.f) v.phA[u] -= 1.f; v.phB[u] += incB[u]; if (v.phB[u] >= 1.f) v.phB[u] -= 1.f; v.phC[u] += incC[u]; if (v.phC[u] >= 1.f) v.phC[u] -= 1.f;
                    if (u == nu / 2) { v.lastA = a; v.lastB = b; v.lastC = c; }
                    float s = a * lvA + b * lvB + c * lvC; float pn = clampf(v.uPan[u] + pan, -1.f, 1.f); float gl = std::sqrt(0.5f * (1.f - pn)), gr = std::sqrt(0.5f * (1.f + pn));
                    mixL += s * gl * unorm; mixR += s * gr * unorm; (void)aS; (void)bS;
                }
                for (int o = 0; o < 3; o++) if (gon[o]) {
                    float gl = 0.f, gr = 0.f; if (omode[o] == 1) granularTick(v.go[o], smp[o], gq[o], gl, gr); else samplerTick(v.go[o], smp[o], gq[o], gl, gr);
                    mixL += gl * olv[o] * 0.7f; mixR += gr * olv[o] * 0.7f;
                }
                if (lvSub > 0.001f) {
                    float ph = v.phSub; float sb = subWave == 0 ? std::sin(TWO_PI_F * ph) : subWave == 1 ? (ph < 0.5f ? 4.f * ph - 1.f : 3.f - 4.f * ph) : subWave == 2 ? (ph < 0.5f ? 0.6f : -0.6f) : 2.f * ph - 1.f;
                    v.phSub += subInc; if (v.phSub >= 1.f) v.phSub -= 1.f; mixL += sb * lvSub * 0.7f; mixR += sb * lvSub * 0.7f;
                }
                if (lvN > 0.001f) {
                    float w1 = rng.next(), w2 = rng.next(); v.pinkL = v.pinkL * 0.97f + w1 * 0.25f; v.pinkR = v.pinkR * 0.97f + w2 * 0.25f;
                    float nl = (w1 * (1.f - colour) + v.pinkL * 2.2f * colour), nr = (w2 * (1.f - colour) + v.pinkR * 2.2f * colour);
                    if (nlpA < 0.999f) { v.nlpL += nlpA * (nl - v.nlpL); v.nlpR += nlpA * (nr - v.nlpR); nl = v.nlpL; nr = v.nlpR; }
                    mixL += nl * lvN * 0.5f * v.noiseEnv; mixR += nr * lvN * 0.5f * v.noiseEnv; v.noiseEnv *= nDecMul;
                }
                if (drive > 0.001f) { mixL = std::tanh(mixL * dg) / std::tanh(dg * 0.7f) * 0.7f; mixR = std::tanh(mixR * dg) / std::tanh(dg * 0.7f) * 0.7f; }
                float yL, yR;
                if (!f2on) { yL = filt(v.f1[0], ft1, mixL, g1, k1, c1, &v.comb[0][0], v.cpos, 0); yR = filt(v.f1[1], ft1, mixR, g1, k1, c1, &v.comb[0][0], v.cpos, 1); }
                else if (par) {
                    yL = 0.5f * (filt(v.f1[0], ft1, mixL, g1, k1, c1, &v.comb[0][0], v.cpos, 0) + filt(v.f2[0], ft2, mixL, g2, k2, c2, &v.comb[0][0], v.cpos, 2));
                    yR = 0.5f * (filt(v.f1[1], ft1, mixR, g1, k1, c1, &v.comb[0][0], v.cpos, 1) + filt(v.f2[1], ft2, mixR, g2, k2, c2, &v.comb[0][0], v.cpos, 3));
                } else {
                    yL = filt(v.f2[0], ft2, filt(v.f1[0], ft1, mixL, g1, k1, c1, &v.comb[0][0], v.cpos, 0), g2, k2, c2, &v.comb[0][0], v.cpos, 2);
                    yR = filt(v.f2[1], ft2, filt(v.f1[1], ft1, mixR, g1, k1, c1, &v.comb[0][0], v.cpos, 1), g2, k2, c2, &v.comb[0][0], v.cpos, 3);
                }
                v.cpos = (v.cpos + 1) & 2047; ampCur += ampStep;
                outL[done + i] += yL * ampCur; outR[done + i] += yR * ampCur;
                if (v.atkOn) {   // слой Attack идёт мимо фильтров и огибающей: транзиент остаётся чётким
                    const SampleData* sa = smp[3]; float fade = 1.f; float rest = atkEnd - v.atkPos; if (rest < 96.f) fade = std::max(0.f, rest / 96.f);
                    if (v.atkPos >= atkEnd - 1.f || !sa) v.atkOn = false;
                    else {
                        float sl = rdLin(sa->l, sa->frames, v.atkPos), sr = sa->r != sa->l ? rdLin(sa->r, sa->frames, v.atkPos) : sl; float g = atkG * fade * velG * volume * 0.5f * 1.4f;
                        outL[done + i] += sl * g; outR[done + i] += sr * g; v.atkPos += atkInc;
                    }
                }
            }
            v.ampPrev = ampTarget; done += m;
        }
    }
};

inline Instrument* makeInstrument(int type) {
    switch (type) {
        case 0: case 1: case 2: return new SubSynth(type);
        case 3: return new FMSynth();
        case 4: return new DrumKit();
        case 5: return new SamplerInst();
        case 6: return new PluckSynth();
        case 7: return new WavetableSynth();
        case 8: return new PureSub();
        default: return nullptr;
    }
}

}  // namespace mdaw
