// Тест редактирования кадра пользовательской таблицы Wavetable.
#include "Engine.h"
#include <cstdio>
using namespace mdaw;
static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
int main() {
    auto e = std::make_unique<Engine>(); std::vector<float> o(1024); int T = 0;
    e->cmd(OP_TRK_CREATE, T, TT_INST, -1, 0, 0); e->process(o.data(), 512, nullptr, 0); e->setInstrument(T, 7); e->process(o.data(), 512, nullptr, 0);
    std::vector<float> d(4 * 2048); for (int f = 0; f < 4; f++) for (int i = 0; i < 2048; i++) d[f * 2048 + i] = std::sin(6.2831853f * (f + 1) * i / 2048.f);
    CK(e->setInstrumentTable(T, 8, d.data(), (int)d.size(), 2048, 0, "ed") == 4, "import 4");
    std::vector<float> before(2048), after(2048), other(2048), other2(2048);
    e->tableFrame(T, 8, 1.f / 3, before.data()); e->tableFrame(T, 8, 0.f, other.data());
    std::vector<float> w(2048); for (int i = 0; i < 2048; i++) w[i] = i < 1024 ? 1.f : -1.f;
    CK(e->editTableFrame(T, 8, 1, w.data()) == 4, "edit returns frames");
    e->tableFrame(T, 8, 1.f / 3, after.data()); e->tableFrame(T, 8, 0.f, other2.data());
    double dsq = 0, dot = 0; for (int i = 0; i < 2048; i++) { dsq += (after[i] - (w[i] * 0.95f)) * (after[i] - (w[i] * 0.95f)); }
    printf("square err %.3f\n", dsq / 2048);
    CK(dsq / 2048 < 0.05, "frame follows drawn wave (band-limited square)");
    double od = 0; for (int i = 0; i < 2048; i++) od += std::fabs(other[i] - other2[i]); CK(od < 1e-4, "other frames unchanged");
    double bd = 0; for (int i = 0; i < 2048; i++) bd += std::fabs(before[i] - after[i]); CK(bd > 100, "edited frame changed");
    CK(e->editTableFrame(T, 3, 0, w.data()) == 0, "builtin slot refused");
    CK(e->editTableFrame(T, 8, 9, w.data()) == 0, "frame out of range refused");
    CK(e->editTableFrame(T, 9, 0, w.data()) == 0, "empty slot refused");
    for (int k = 0; k < 400; k++) { w[k] = 0.3f; e->editTableFrame(T, 8, k % 4, w.data()); e->process(o.data(), 512, nullptr, 0); }
    printf(fails ? "FAILED\n" : "ALL OK\n"); return fails;
}
