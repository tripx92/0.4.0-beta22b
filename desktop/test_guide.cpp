// Проверка справочника Strudel: все примеры из HTML (RU и EN) компилируются, наборы примеров совпадают.
#include "Strudel.h"
#include <cstdio>
#include <fstream>
#include <sstream>
#include <set>
static std::string unesc(std::string s) {
    const char* f[][2] = {{"&lt;", "<"}, {"&gt;", ">"}, {"&quot;", "\""}, {"&#x27;", "'"}, {"&amp;", "&"}};
    for (auto& p : f) { size_t i = 0; std::string a = p[0], b = p[1]; while ((i = s.find(a, i)) != std::string::npos) { s.replace(i, a.size(), b); i += b.size(); } }
    return s;
}
static std::vector<std::string> load(const std::string& path) {
    std::ifstream f(path); std::stringstream ss; ss << f.rdbuf(); std::string h = ss.str(); std::vector<std::string> v; size_t i = 0;
    while ((i = h.find("data-code=\"", i)) != std::string::npos) { i += 11; size_t e = h.find('"', i); v.push_back(unesc(h.substr(i, e - i))); i = e; }
    return v;
}
int main(int argc, char** argv) {
    std::string dir = argc > 1 ? argv[1] : "MiniDAW/app/src/main/assets";
    int bad = 0;
    auto ru = load(dir + "/strudel_guide_ru.html"), en = load(dir + "/strudel_guide_en.html");
    printf("examples ru=%zu en=%zu\n", ru.size(), en.size());
    if (ru.size() < 30 || ru != en) { printf("FAIL: RU/EN example sets differ or too few\n"); bad++; }
    std::set<std::string> uniq(ru.begin(), ru.end());
    for (auto& c : uniq) {
        auto r = strudel::compile(c);
        if (!r.ok || r.notes.empty()) { printf("FAIL: [%s] -> %s\n", c.c_str(), r.error.c_str()); bad++; }
    }
    // обязательное содержимое справочника
    for (const char* lang : {"ru", "en"}) {
        std::ifstream f(dir + "/strudel_guide_" + lang + ".html"); std::stringstream ss; ss << f.rdbuf(); std::string h = ss.str();
        for (const char* k : {"bd", "sn", "hh", "oh", "cp", "rm", "cy", "sh", "lt", "mt", "ht", "cb", "fx", "sawtooth", "square", "sine", "triangle", "fm", "wavetable", "pluck", "drums",
                              ".fast(", ".slow(", ".rev()", ".add(", ".gain(", ".lpf(", ".hpf(", "sine.range(", ".every(", "(3,8)", "@3", "!3", "/2", "*2", "~", "tryIt", "Android.tryCode"})
            if (h.find(k) == std::string::npos) { printf("FAIL: %s guide lacks '%s'\n", lang, k); bad++; }
    }
    printf(bad ? "FAILED\n" : "ALL OK\n"); return bad ? 1 : 0;
}
