// Stream.h - потоковое чтение длинных аудиофайлов с диска (Disk Streaming).
// Декодер Kotlin пишет файл(ы) float32 (планарно, по одному на канал, 48 кГц); здесь они отображаются через mmap, поэтому все читатели сэмплов
// (воспроизведение, варп, волна, рендер) работают без изменений, а в ОЗУ находится только окно вокруг плейхеда.
// Фоновый поток StreamPrefetcher упреждающе подчитывает окно (madvise WILLNEED + касание страниц) вокруг позиции клипа и его начала, поэтому
// аудио-поток не ждёт диск: ни аллокаций, ни блокировок, ни системных вызовов в onAudioReady. Трек на 1-2 часа занимает единицы мегабайт ОЗУ.
#pragma once
#include "Instruments.h"
#include <atomic>
#include <chrono>
#include <condition_variable>
#include <cstdio>
#include <mutex>
#include <thread>
#include <vector>
#include <fcntl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>

namespace mdaw {

inline void* mapFileRO(const char* path, size_t bytes) {
    int fd = open(path, O_RDONLY); if (fd < 0) return nullptr;
    struct stat st{}; if (fstat(fd, &st) != 0 || (size_t)st.st_size < bytes) { close(fd); return nullptr; }
    void* p = mmap(nullptr, bytes, PROT_READ, MAP_SHARED, fd, 0); close(fd);
    return p == MAP_FAILED ? nullptr : p;
}

/** pathR пустой или nullptr - моно. Возвращает nullptr, если файлы не открылись или короче frames. */
inline SampleData* makeMappedSample(const char* pathL, const char* pathR, int frames) {
    if (frames <= 0 || !pathL) return nullptr;
    size_t bytes = (size_t)frames * sizeof(float);
    void* a = mapFileRO(pathL, bytes); if (!a) return nullptr;
    void* b = nullptr; if (pathR && pathR[0]) { b = mapFileRO(pathR, bytes); if (!b) { munmap(a, bytes); return nullptr; } }
    SampleData* s = new SampleData(); s->mapped = true; s->frames = frames; s->cap = frames; s->mapL = a; s->mapLenL = bytes;
    s->l = (float*)a; if (b) { s->mapR = b; s->mapLenR = bytes; s->r = (float*)b; } else { s->mapR = a; s->mapLenR = bytes; s->r = s->l; }
    return s;
}

struct StreamPrefetcher {
    static constexpr long long AHEAD = 262144 * 2, BEHIND = 65536, HEAD = 262144;   // кадров: упреждение ~11 с, позади ~1.4 с, начало файла ~5.5 с
    std::mutex m; std::vector<SampleData*> list; std::thread th; std::atomic<bool> run{false}; std::atomic<unsigned>* tick = nullptr;
    std::condition_variable cv; volatile float sink = 0.f; std::atomic<int> sweeps{0};

    /** Регистрирует потоковый сэмпл (берёт собственную ссылку: объект живёт, пока на него смотрит поток). */
    void add(SampleData* s) {
        if (!s || !s->mapped) return;
        s->refs.fetch_add(1); { std::lock_guard<std::mutex> g(m); list.push_back(s); }
        if (!run.exchange(true)) th = std::thread([this] { loop(); });
        cv.notify_all();
    }
    void touch(SampleData* s, long long a, long long b) {
        if (a < 0) a = 0; if (b > s->frames) b = s->frames; if (b <= a) return;
        for (int pl = 0; pl < 2; pl++) {
            float* base = pl == 0 ? s->l : s->r; if (pl == 1 && s->r == s->l) break;
            const long pg = sysconf(_SC_PAGESIZE); uintptr_t p0 = (uintptr_t)(base + a) & ~(uintptr_t)(pg - 1), p1 = (uintptr_t)(base + b);
            madvise((void*)p0, p1 - p0, MADV_WILLNEED);
            float acc = 0.f; for (long long i = a; i < b; i += 1024) acc += base[i];
            sink = sink + acc;
        }
    }
    void loop() {
        while (run.load()) {
            { std::unique_lock<std::mutex> g(m); cv.wait_for(g, std::chrono::milliseconds(40)); if (!run.load()) break; }
            std::vector<SampleData*> cur; { std::lock_guard<std::mutex> g(m); cur = list; }
            for (SampleData* s : cur) {
                if (s->refs.load() <= 1) { { std::lock_guard<std::mutex> g(m); for (size_t i = 0; i < list.size(); i++) if (list[i] == s) { list.erase(list.begin() + i); break; } } sampleRelease(s); continue; }
                long long pos = s->hintPos.load(std::memory_order_relaxed), st = s->hintStart.load(std::memory_order_relaxed);
                unsigned age = tick ? tick->load(std::memory_order_relaxed) - s->hintTick.load(std::memory_order_relaxed) : 1000000u;
                touch(s, st, st + HEAD);   // начало клипа держим тёплым: запуск и петля без ожидания диска
                if (age < 200) touch(s, pos - BEHIND, pos + AHEAD);
            }
            sweeps.fetch_add(1);
        }
    }
    ~StreamPrefetcher() {
        run.store(false); cv.notify_all(); if (th.joinable()) th.join();
        for (SampleData* s : list) sampleRelease(s); list.clear();
    }
};

}  // namespace mdaw
