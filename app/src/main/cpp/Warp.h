// Warp.h - WSOLA (Waveform Similarity Overlap-Add) растяжение времени для аудио-клипов. Собственная реализация.
// Без выделения памяти: все состояния фиксированного размера, поиск стыка идёт по кросс-корреляции в окрестности цели.
//   Голос (Voice) читает исходник с шагом pitch; его окно = подъём R + плато flat + спад F.
//   Следующий голос стартует в момент начала спада предыдущего, и его подъём равен этому спаду, поэтому сумма окон строго 1.
//   Стык выбирается так, чтобы начало нового голоса максимально походило на естественное продолжение предыдущего (максимум нормированной корреляции).
#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>

namespace mdaw { namespace warp {

enum { M_OFF = 0, M_REPITCH = 1, M_BEATS = 2, M_TONES = 3, M_TEXTURE = 4, M_COMPLEX = 5 };

struct Src { const float* l; const float* r; int frames; bool mono; double rs, rl; };   // rs, rl: петля клипа в кадрах исходника

struct Voice { double p = 0; int age = 0, R = 0, flat = 0, F = 1, rel = 0, relN = 1; bool on = false; };
struct State {
    Voice v[4]; int timer = 0, prevFall = 0, prevInterval = 0; double prevP = 0; bool havePrev = false;
    double lastIdeal = 0; bool haveIdeal = false; int trIdx = 0; float tonesT = 0.f; struct Rand { uint32_t s = 22222u; float uni() { s = s * 1664525u + 1013904223u; return (s >> 8) / 16777216.f; } } rnd;
};

// таблица подъёма 0.5 - 0.5 cos(pi x), x in [0,1]
struct Tab { float t[1025]; Tab() { for (int i = 0; i <= 1024; i++) t[i] = 0.5f - 0.5f * (float)std::cos(3.14159265358979 * i / 1024.0); } };
inline const Tab& tab() { static const Tab T; return T; }   // инициализируется до аудио-потока: initTables() из конструктора движка
inline void initTables() { (void)tab(); }
inline float rise(float x) { x = std::max(0.f, std::min(1.f, x)); float f = x * 1024.f; int i = (int)f; if (i >= 1024) return 1.f; return tab().t[i] + (tab().t[i + 1] - tab().t[i]) * (f - i); }

inline int wrapIdx(const Src& S, int k) { double a = S.rs; int rs = (int)a, rl = std::max(1, (int)S.rl); int m = (k - rs) % rl; if (m < 0) m += rl; return rs + m; }
inline float at(const float* d, const Src& S, int k) { k = wrapIdx(S, k); return (k < 0 || k >= S.frames) ? 0.f : d[k]; }
inline float hermiteAt(const float* d, const Src& S, double pos) {
    int i = (int)std::floor(pos); float t = (float)(pos - i);
    float y0 = at(d, S, i - 1), y1 = at(d, S, i), y2 = at(d, S, i + 1), y3 = at(d, S, i + 2);
    float c0 = y1, c1 = 0.5f * (y2 - y0), c2 = y0 - 2.5f * y1 + 2.f * y2 - 0.5f * y3, c3 = 0.5f * (y3 - y0) + 1.5f * (y1 - y2);
    return ((c3 * t + c2) * t + c1) * t + c0;
}
inline float midAt(const Src& S, double pos) {      // линейная интерполяция моно-суммы (для корреляции)
    int i = (int)std::floor(pos); float t = (float)(pos - i);
    float a = at(S.l, S, i), b = at(S.l, S, i + 1);
    if (!S.mono) { a = 0.5f * (a + at(S.r, S, i)); b = 0.5f * (b + at(S.r, S, i + 1)); }
    return a + (b - a) * t;
}

/** Поиск лучшего начала нового голоса: ищет в [target-S, target+S] максимум нормированной корреляции с ожидаемым продолжением ref (L точек с шагом step). */
inline double findBest(const Src& S, double target, double refPos, double step, int L, int range) {
    // Поиск максимума нормированной кросс-корреляции. Все отсчёты источника читаются ОДИН раз в плоские массивы
    // (сетка кандидатов с шагом DEC*step), дальше работает чистая арифметика по float: на порядок дешевле прямого перебора
    // через интерполяцию, поэтому нет пиков нагрузки в блоке, где стартует новое окно.
    constexpr int DEC = 4, MAXR = 1024, MAXM = 256;
    int nr = std::min(MAXR, std::max(8, L / DEC));
    int M = std::min(MAXM, std::max(1, range / DEC));
    const double g = step * (double)DEC;
    float ref[MAXR], xs[2 * MAXM + MAXR + 2];
    for (int k = 0; k < nr; k++) ref[k] = midAt(S, refPos + g * (double)k);
    const int nx = 2 * M + nr;
    for (int j = 0; j < nx; j++) xs[j] = midAt(S, target + g * (double)(j - M));
    double e = 1e-9; for (int k = 0; k < nr; k++) e += (double)xs[k] * xs[k];
    double best = -1e30; int bm = 0;
    for (int m = 0; m <= 2 * M; m++) {
        float c = 0.f; const float* x = xs + m;
        for (int k = 0; k < nr; k++) c += ref[k] * x[k];
        double sc = (double)c / std::sqrt(e);
        if (sc > best) { best = sc; bm = m - M; }
        if (m < 2 * M) e += (double)xs[m + nr] * xs[m + nr] - (double)xs[m] * xs[m];   // скользящая энергия окна
        if (e < 1e-9) e = 1e-9;
    }
    const double bp = target + g * (double)bm;
    // уточнение на полной частоте дискретизации вокруг найденного максимума (кандидаты с шагом 1 кадр)
    const int nr2 = std::min(L, 1024), n2 = std::max(1, nr2 / 2);
    float y2[512]; for (int i = 0; i < n2; i++) y2[i] = midAt(S, refPos + step * (double)(2 * i));
    double b2 = -1e30, p2 = bp;
    if (std::fabs(step - 1.0) < 1e-9) {
        float seg[1024 + 2 * DEC + 4]; const int ns = 2 * n2 + 2 * DEC + 1;
        for (int j = 0; j < ns; j++) seg[j] = midAt(S, bp - DEC + (double)j);
        for (int d = -DEC; d <= DEC; d++) {
            const float* x = seg + (d + DEC); float c = 0.f, en = 1e-9f;
            for (int i = 0; i < n2; i++) { float v = x[2 * i]; c += y2[i] * v; en += v * v; }
            double sc = (double)c / std::sqrt((double)en);
            if (sc > b2) { b2 = sc; p2 = bp + d; }
        }
    } else {
        for (int d = -DEC; d <= DEC; d++) {
            double p = bp + d, c = 0, en = 1e-9;
            for (int i = 0; i < n2; i++) { float x = midAt(S, p + step * (double)(2 * i)); c += (double)y2[i] * x; en += (double)x * x; }
            double sc = c / std::sqrt(en);
            if (sc > b2) { b2 = sc; p2 = p; }
        }
    }
    return p2;
}

/** Период основного тона около pos (кадры). Возвращает 0 при слабой периодичности. Автокорреляция с прореживанием 8, затем уточнение. */
inline float estimatePeriod(const Src& S, double pos) {
    constexpr int DEC = 8, W = 256, LMIN = 6, LMAX = 125; float x[W + LMAX + 1];
    for (int i = 0; i < W + LMAX + 1; i++) x[i] = midAt(S, pos + (double)(i * DEC));
    double e0 = 1e-9; for (int i = 0; i < W; i++) e0 += (double)x[i] * x[i];
    double sc[LMAX + 1]; double bestAll = 0;
    for (int lag = LMIN; lag <= LMAX; lag++) {
        double c = 0, e = 1e-9; for (int i = 0; i < W; i++) { c += (double)x[i] * x[i + lag]; e += (double)x[i + lag] * x[i + lag]; }
        sc[lag] = c / std::sqrt(e0 * e); bestAll = std::max(bestAll, sc[lag]);
    }
    if (bestAll < 0.55) return 0.f;
    int bl = 0; for (int lag = LMIN + 1; lag < LMAX; lag++) if (sc[lag] >= 0.93 * bestAll && sc[lag] >= sc[lag - 1] && sc[lag] >= sc[lag + 1]) { bl = lag; break; }   // первый заметный пик: без ошибки на октаву
    if (!bl) return 0.f;
    double bp = bl * DEC, bsc = -1e30;
    {   // уточнение: сегмент читается один раз (смещения целые), дальше арифметика по float
        constexpr int NS = 1024 + 2 * DEC + 4; float seg[NS], a[512];
        for (int i = 0; i < 512; i++) a[i] = midAt(S, pos + 2.0 * i);
        for (int j = 0; j < 1024 + 2 * DEC + 1; j++) seg[j] = midAt(S, pos + (double)(bl * DEC - DEC + j));
        for (int d = -DEC; d <= DEC; d++) {
            const float* b = seg + (d + DEC); float c = 0.f, en = 1e-9f;
            for (int i = 0; i < 512; i++) { float v = b[2 * i]; c += a[i] * v; en += v * v; }
            double s2 = (double)c / std::sqrt((double)en); if (s2 > bsc) { bsc = s2; bp = bl * DEC + d; }
        }
    }
    return (float)bp;
}

inline Voice* freeVoice(State& st) {
    for (auto& v : st.v) if (!v.on) return &v;
    Voice* o = &st.v[0]; for (auto& v : st.v) if (v.age > o->age) o = &v; return o;
}

/** Запуск голоса. attack: жёсткое начало на транзиенте (быстрый подъём 1 мс, остальные голоса гасятся комплементарно). first: начало петли/клипа без подъёма. */
inline void launch(State& st, const Src& S, int mode, double ideal, double step, bool attack, bool first) {
    int F = 512, range = 256; double p = ideal; bool corr = true;
    switch (mode) {
        case M_BEATS: F = 512; range = 256; break;
        case M_COMPLEX: F = 1536; range = 384; break;
        case M_TEXTURE: F = 1024; corr = false; break;
        case M_TONES: {
            float T = estimatePeriod(S, ideal); if (T > 0.f) st.tonesT = T; else T = st.tonesT;   // нет тона: держим последний найденный период
            if (T > 0.f) { int k = std::max(1, (int)std::lround(1024.0 / T)); F = (int)std::lround(k * (double)T); F = std::max(256, std::min(2048, F)); range = (int)std::max(96.0, std::min(448.0, (double)T * 1.0)); }
            else { F = 1024; range = 320; }
        } break;
        default: break;
    }
    int R, flat; bool silent = false;
    if (attack && st.havePrev) {   // что звучит сейчас: тишина под атакой - начинаем жёстко (без подъёма), иначе подъём 1 мс и доводка фазы
        double rp = st.prevP + step * (double)std::max(0, st.prevInterval - st.timer), e = 0;
        for (int k = 0; k < 48; k++) { float x = midAt(S, rp + step * k); e += (double)x * x; }
        silent = e / 48.0 < 1e-3;
        if (!silent) p = findBest(S, ideal - 12.0, rp, step, 48, 12);   // фаза в пределах 0.5 мс до атаки: без щелчка на тональном материале
    }
    if (first || attack) { R = (first || silent) ? 0 : 48; flat = std::max(0, F - R); }
    else R = st.prevFall, flat = 0;
    if (!(first || attack)) {
        if (mode == M_TEXTURE) p = ideal + (st.rnd.uni() - 0.5) * 0.5 * (double)F;
        else if (st.havePrev && corr) p = findBest(S, ideal, st.prevP + step * (double)st.prevInterval, step, std::max(R, 64), range);
    }
    if (attack) for (auto& v : st.v) if (v.on) { if (R == 0) v.on = false; else { v.rel = R; v.relN = R; } }   // старые голоса гаснут комплементарно подъёму нового (сумма = 1)
    Voice* v = freeVoice(st); *v = Voice(); v->on = true; v->p = p; v->R = R; v->flat = flat; v->F = F;
    st.prevP = p; st.prevFall = F; st.prevInterval = R + flat; st.havePrev = true; st.timer = R + flat;
}

/** Один выходной кадр из активных голосов. */
inline void render(State& st, const Src& S, double step, float& oL, float& oR) {
    oL = oR = 0.f;
    for (auto& v : st.v) {
        if (!v.on) continue;
        float w;
        if (v.age < v.R) w = rise((float)v.age / (float)v.R);
        else if (v.age < v.R + v.flat) w = 1.f;
        else w = 1.f - rise((float)(v.age - v.R - v.flat) / (float)v.F);
        if (v.rel > 0) { w *= rise((float)v.rel / (float)v.relN); if (--v.rel == 0) { v.on = false; continue; } }
        oL += w * hermiteAt(S.l, S, v.p); oR += w * (S.mono ? 0.f : hermiteAt(S.r, S, v.p));
        v.p += step; if (++v.age >= v.R + v.flat + v.F) v.on = false;
    }
    if (S.mono) oR = oL;
}

}}  // namespace mdaw::warp
