# Проверка курса Learn TreeDAW: 11 уроков, по SVG на урок, RU/EN симметричны, цели кнопок допустимы.   python3 desktop/test_course.py [assets_dir]
import re, sys, os
d = sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app", "src", "main", "assets")
OK = {'session', 'arrange', 'clip', 'mixer', 'code', 'tree', 'harmony', 'strudel'}; res = {}; bad = 0
for L in ('ru', 'en'):
    h = open(os.path.join(d, 'learn_treedaw_%s.html' % L), encoding='utf-8').read()
    n = len(re.findall(r'<details class="lesson"', h)); tg = re.findall(r"go\('(\w+)'\)", h); res[L] = (n, tg)
    if n != 11 or not set(tg) <= OK or h.count('<svg') != n: print("FAIL", L); bad += 1
if res['ru'] != res['en']: print("FAIL: RU/EN differ"); bad += 1
print("FAILED" if bad else "ALL OK"); sys.exit(bad)
