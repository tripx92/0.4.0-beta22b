# -*- coding: utf-8 -*-
# Генератор справочника Strudel (RU/EN) для TreeDAW: одинаковая структура и примеры в обоих языках.
import html, sys, os
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import presets
OUT = sys.argv[1]

CSS = """
:root{--bg:#1E1E1E;--p:#262626;--p2:#333333;--ln:#454545;--tx:#E6E6E6;--dim:#9A9A9A;--or:#FF764D;--gr:#7CD992;--cy:#5CC8E8;--ye:#F2D04B}
*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
html,body{margin:0;background:var(--bg);color:var(--tx);font-family:Roboto,Arial,sans-serif;font-size:15px;line-height:1.5}
body{padding:12px 14px 60px;max-width:900px;margin:0 auto}
h1{font-size:21px;margin:6px 0 2px;color:var(--or)} h2{font-size:17px;margin:26px 0 8px;color:var(--or);border-bottom:1px solid var(--ln);padding-bottom:4px}
h3{font-size:14px;margin:16px 0 4px;color:var(--cy)}
p{margin:6px 0} .dim{color:var(--dim)}
nav{display:flex;flex-wrap:wrap;gap:6px;margin:10px 0}
nav a{color:var(--tx);background:var(--p2);border-radius:4px;padding:6px 10px;text-decoration:none;font-size:13px}
code,.ex{font-family:"Roboto Mono",monospace,Consolas}
code{background:var(--p2);padding:1px 5px;border-radius:3px;color:var(--ye);font-size:13px}
.card{background:var(--p);border:1px solid var(--ln);border-radius:6px;padding:8px 10px;margin:8px 0}
.try{display:flex;align-items:center;gap:8px;background:#0B1218;border:1px solid var(--ln);border-radius:5px;padding:6px 8px;margin:6px 0}
.try .ex{flex:1;color:var(--gr);font-size:13px;word-break:break-all;white-space:pre-wrap}
.try button{flex:none;min-width:84px;min-height:36px;background:var(--or);color:#111;border:0;border-radius:4px;font-weight:bold;font-size:13px}
.try button:active{filter:brightness(1.25)}
table{width:100%;border-collapse:collapse;margin:8px 0;font-size:13.5px}
th,td{border:1px solid var(--ln);padding:6px 8px;text-align:left;vertical-align:top} th{background:var(--p2);color:var(--or)}
tr:nth-child(even) td{background:#222}
.tag{display:inline-block;background:var(--p2);color:var(--cy);border-radius:3px;padding:1px 6px;margin:2px 3px 2px 0;font-family:monospace;font-size:13px}
.grid{display:flex;flex-wrap:wrap;gap:4px}
.beats{display:flex;gap:2px;margin:6px 0}.beats div{flex:1;background:var(--p2);text-align:center;padding:4px 0;border-radius:3px;font-size:12px}
.beats div.on{background:var(--or);color:#111}
"""

# (code, ru caption, en caption)
def ex(code): return code

T = {
 'ru': {
  'lang':'ru','title':'Strudel — справочник','h1':'Strudel · live-coding в TreeDAW',
  'intro':'Код пишется на английском (<code>s()</code>, <code>note()</code>, <code>.fast()</code> …) — так же, как в оригинальном Strudel/TidalCycles. Нажмите <b>Попробовать</b> рядом с любым примером: код попадёт в редактор, справка закроется и клип начнёт играть.',
  'try':'Попробовать',
  'nav':[('logic','Логика'),('mini','Мини-нотация'),('funcs','Функции'),('drums','Барабаны'),('synth','Тембры'),('genres','Жанры'),('tips','Советы')],
 },
 'en': {
  'lang':'en','title':'Strudel guide','h1':'Strudel · live-coding in TreeDAW',
  'intro':'Code is written in English (<code>s()</code>, <code>note()</code>, <code>.fast()</code> …), just like in the original Strudel/TidalCycles. Press <b>Try</b> next to any example: the code goes into the editor, this guide closes and the clip starts playing.',
  'try':'Try',
  'nav':[('logic','Logic'),('mini','Mini-notation'),('funcs','Functions'),('drums','Drums'),('synth','Sounds'),('genres','Genres'),('tips','Tips')],
 }}

def E(code, L):
    return '<div class="try"><span class="ex">%s</span><button data-code="%s" onclick="tryIt(this)">%s</button></div>' % (
        html.escape(code, quote=False), html.escape(code, quote=True), T[L]['try'])

def body(L):
    ru = L == 'ru'
    def t(a, b): return a if ru else b
    o = []
    o.append('<h2 id="logic">1. %s</h2>' % t('Логика работы', 'How it works'))
    o.append('<p>%s</p>' % t(
        'Паттерн — это <b>один цикл</b>. В TreeDAW <b>1 цикл = 1 такт = 4 доли</b>. Всё, что записано в строке, делится <b>поровну пробелами</b> на шаги этого цикла.',
        'A pattern is <b>one cycle</b>. In TreeDAW <b>1 cycle = 1 bar = 4 beats</b>. Everything in the string is divided <b>equally by spaces</b> into steps of that cycle.'))
    o.append('<div class="card"><b>"bd sn bd sn"</b> → %s<div class="beats"><div class="on">bd · 1</div><div>sn · 2</div><div class="on">bd · 3</div><div>sn · 4</div></div>'
             '<b>"bd sn"</b> → %s</div>' % (t('4 шага, каждый = 1 доля', '4 steps, each = 1 beat'), t('2 шага, каждый = 2 доли', '2 steps, each = 2 beats')))
    o.append(E('s("bd sn bd sn")', L)); o.append(E('s("bd sn")', L))
    o.append('<h3>%s <code>[ ]</code></h3><p>%s</p>' % (t('Группировка', 'Grouping'), t(
        'Скобки вкладывают шаги в один шаг: <code>[hh hh]</code> занимает место одного шага и делится пополам.',
        'Brackets nest steps into a single step: <code>[hh hh]</code> takes the space of one step and is split in two.')))
    o.append(E('s("bd [hh hh] sn [hh hh hh]")', L))
    o.append('<h3>%s <code>,</code></h3><p>%s</p>' % (t('Полифония', 'Polyphony'), t(
        'Запятая накладывает слои друг на друга — они играют одновременно (аккорды, бочка + хэт).',
        'A comma stacks layers on top of each other — they play at the same time (chords, kick + hat).')))
    o.append(E('s("bd ~ bd ~, hh*8")', L)); o.append(E('note("[c3,e3,g3] [d3,f3,a3]")', L))
    o.append('<h3>%s <code>&lt; &gt;</code></h3><p>%s</p>' % (t('Чередование по циклам', 'Alternation per cycle'), t(
        'В угловых скобках играется <b>один</b> вариант за цикл, по очереди: 1-й такт — первый, 2-й — второй и т. д. Длина клипа становится равной числу вариантов.',
        'Inside angle brackets <b>one</b> option plays per cycle, in turn: bar 1 – first, bar 2 – second, etc. The clip length becomes the number of options.')))
    o.append(E('s("bd <sn cp> bd <rm [sn sn]>")', L)); o.append(E('note("<c3 e3 g3 b3>")', L))

    o.append('<h2 id="mini">2. %s</h2>' % t('Таблица мини-нотации', 'Mini-notation table'))
    rows = [
     ('~', t('пауза (тишина на один шаг)', 'rest (silence for one step)'), 's("bd ~ sn ~")'),
     ('*2', t('ускорение: шаг играется 2 раза за своё время', 'speed up: the step plays 2 times in its slot'), 's("bd hh*2 sn hh*3")'),
     ('/2', t('замедление: шаг растягивается на 2 цикла', 'slow down: the step stretches over 2 cycles'), 'note("c3 e3/2")'),
     ('!3', t('повтор: 3 одинаковых шага подряд', 'repeat: 3 identical steps in a row'), 's("bd!3 sn")'),
     ('@3', t('вес: шаг в 3 раза длиннее остальных', 'weight: step is 3 times longer than the others'), 'note("c3@3 e3")'),
     ('?', t('вероятность: шаг случайно выпадает (50 %)', 'probability: the step randomly drops out (50 %)'), 's("hh*8?")'),
     ('(3,8)', t('евклидов ритм: 3 удара равномерно на 8 шагов', 'euclidean rhythm: 3 hits spread evenly over 8 steps'), 's("bd(3,8)")'),
     ('(3,8,2)', t('то же со сдвигом на 2 шага', 'same, rotated by 2 steps'), 's("bd(3,8,2)")'),
     ('[a b]', t('группа внутри шага', 'group inside a step'), 's("bd [sn sn]")'),
     ('a, b', t('слои одновременно', 'layers at the same time'), 's("bd*2, hh*4")'),
     ('&lt;a b&gt;', t('один вариант за цикл', 'one option per cycle'), 's("<bd sn>*2")'),
    ]
    o.append('<table><tr><th>%s</th><th>%s</th><th>%s</th></tr>' % (t('Знак', 'Sign'), t('Что делает', 'What it does'), t('Пример', 'Example')))
    for sign, desc, code in rows:
        o.append('<tr><td><code>%s</code></td><td>%s</td><td>%s</td></tr>' % (sign, desc, E(code, L)))
    o.append('</table>')
    o.append('<p class="dim">%s</p>' % t('Знаки можно комбинировать: <code>bd(3,8)*2</code>, <code>[bd sn]!2</code>, <code>hh*4?</code>.',
                                          'Signs can be combined: <code>bd(3,8)*2</code>, <code>[bd sn]!2</code>, <code>hh*4?</code>.'))
    o.append(E('s("bd(3,8) hh*4?, ~ cp")', L))

    o.append('<h2 id="funcs">3. %s</h2>' % t('Генераторы и методы', 'Generators and methods'))
    o.append('<h3>%s</h3>' % t('Генераторы (с чего начинается код)', 'Generators (how code starts)'))
    o.append('<table><tr><th>%s</th><th>%s</th><th>%s</th></tr>' % (t('Функция', 'Function'), t('Что принимает', 'Takes'), t('Пример', 'Example')))
    for f, d, c in [
        ('s("…") / sound("…")', t('имена барабанов (bd sn hh …)', 'drum names (bd sn hh …)'), 's("bd sn hh oh")'),
        ('note("…")', t('имена нот (c3 eb2 g#4) или номера MIDI', 'note names (c3 eb2 g#4) or MIDI numbers'), 'note("c3 eb3 g3 bb3")'),
        ('n("…")', t('смещения в полутонах от C3 (0 = C3)', 'semitone offsets from C3 (0 = C3)'), 'n("0 3 7 10")')]:
        o.append('<tr><td><code>%s</code></td><td>%s</td><td>%s</td></tr>' % (f, d, E(c, L)))
    o.append('</table>')
    o.append('<h3>%s</h3>' % t('Методы (добавляются через точку)', 'Methods (chained with a dot)'))
    o.append('<table><tr><th>%s</th><th>%s</th><th>%s</th></tr>' % (t('Метод', 'Method'), t('Что делает', 'What it does'), t('Пример', 'Example')))
    for f, d, c in [
        ('.fast(n)', t('в n раз быстрее (паттерн целиком)', 'n times faster (the whole pattern)'), 's("bd sn").fast(2)'),
        ('.slow(n)', t('в n раз медленнее', 'n times slower'), 'note("c3 e3 g3 b3").slow(2)'),
        ('.rev()', t('играть задом наперёд', 'play backwards'), 'n("0 2 4 7").rev()'),
        ('.add(n)', t('сдвиг высоты на n полутонов (не для барабанов)', 'transpose by n semitones (not for drums)'), 'n("0 3 7").add(12)'),
        ('.gain(x)', t('громкость 0…2 (velocity нот)', 'volume 0…2 (note velocity)'), 's("hh*8").gain(0.5)'),
        ('.lpf(hz)', t('фильтр низких частот, 20…20000 Гц', 'low-pass filter, 20…20000 Hz'), 'note("c2 c2 eb2 g2").s("sawtooth").lpf(600)'),
        ('.hpf(hz)', t('фильтр высоких частот', 'high-pass filter'), 'note("c4 e4 g4").s("square").hpf(500)'),
        ('.lpf(sine.range(a,b))', t('плавающая частота среза: LFO sine/tri/saw/square; можно добавить .slow(n) / .fast(n)', 'moving cutoff: LFO sine/tri/saw/square; may add .slow(n) / .fast(n)'),
            'note("c2 [~ c3] eb2 g1").s("sawtooth").lpf(sine.range(300, 2400))'),
        ('.every(n, "rev")', t('каждый n-й цикл применяется "rev" или "fast2"', 'every n-th cycle applies "rev" or "fast2"'), 'note("c3 e3 g3 b3").every(4, "rev")'),
        ('.s("name")', t('выбрать тембр (см. «Тембры»)', 'choose the sound (see “Sounds”)'), 'note("c3 g3").s("pluck")')]:
        o.append('<tr><td><code>%s</code></td><td>%s</td><td>%s</td></tr>' % (html.escape(f, quote=False), d, E(c, L)))
    o.append('</table>')

    o.append('<h2 id="drums">4. %s</h2>' % t('Барабаны (для s и sound)', 'Drums (for s and sound)'))
    o.append('<table><tr><th>%s</th><th>%s</th><th>%s</th></tr>' % (t('Имя', 'Name'), t('Звук', 'Sound'), t('Синонимы', 'Aliases')))
    for n, d, a in [
        ('bd', t('бас-барабан', 'bass drum'), 'kick'), ('sn', t('малый барабан', 'snare'), 'sd, snare'),
        ('hh', t('закрытый хэт', 'closed hi-hat'), 'ch'), ('oh', t('открытый хэт', 'open hi-hat'), '—'),
        ('cp', t('клэп', 'clap'), 'clap'), ('rm', t('римшот', 'rimshot'), 'rim'),
        ('cy', t('тарелка / крэш', 'cymbal / crash'), 'cr, crash'), ('sh', t('шейкер', 'shaker'), 'shaker'),
        ('lt', t('том низкий', 'low tom'), '—'), ('mt', t('том средний', 'mid tom'), '—'), ('ht', t('том высокий', 'high tom'), '—'),
        ('cb', t('коубелл', 'cowbell'), 'cow'), ('fx', t('эффект-удар (зап)', 'fx hit (zap)'), 'zap')]:
        o.append('<tr><td><span class="tag">%s</span></td><td>%s</td><td class="dim">%s</td></tr>' % (n, d, a))
    o.append('</table>')
    o.append(E('s("bd [~ bd] sn [~ bd], hh*8, ~ ~ ~ oh")', L))
    o.append(E('s("bd lt mt ht cy")', L))
    o.append(E('s("[~ rm]*2, sh*8, ~ cp ~ cb").gain(0.8)', L))

    o.append('<h2 id="synth">5. %s</h2>' % t('Тембры (метод .s)', 'Sounds (method .s)'))
    o.append('<p>%s</p>' % t('Для <code>note()</code> и <code>n()</code> тембр выбирается через <code>.s("…")</code>.',
                             'For <code>note()</code> and <code>n()</code> the sound is chosen with <code>.s("…")</code>.'))
    o.append('<table><tr><th>%s</th><th>%s</th></tr>' % (t('Имя', 'Name'), t('Характер', 'Character')))
    for n, d in [
        ('sawtooth', t('(saw) богатый пилообразный — басы и лиды', '(saw) rich sawtooth — basses and leads')),
        ('square', t('полый прямоугольный', 'hollow square wave')),
        ('sine', t('чистый синус — саб-бас', 'pure sine — sub bass')),
        ('triangle', t('(tri) мягкий треугольный', '(tri) soft triangle')),
        ('fm', t('FM: металлические колокольные тембры', 'FM: metallic bell-like tones')),
        ('wavetable', t('(wt) волновые таблицы, живой тембр', '(wt) wavetable, evolving timbre')),
        ('pluck', t('щипок струны (Karplus-Strong)', 'plucked string (Karplus-Strong)')),
        ('drums', t('барабаны General-MIDI-карты: ноты 36–51 → bd…fx', 'drum kit: notes 36–51 → bd…fx'))]:
        o.append('<tr><td><span class="tag">%s</span></td><td>%s</td></tr>' % (n, d))
    o.append('</table>')
    for c in ['note("c2 c2 eb2 g2").s("sawtooth").lpf(500)', 'note("c1 ~ c1 eb1").s("sine")', 'note("c4 e4 g4 e4").s("square").gain(0.6)',
              'n("0 3 7 10 12 10 7 3").add(12).s("fm")', 'note("<c3 e3 g3 b3>*4").s("pluck")', 'note("[c3,e3,g3] [bb2,d3,f3]").s("wavetable").slow(2)']:
        o.append(E(c, L))

    o.append('<h2 id="genres">%s</h2>' % t('Жанры: готовые пресеты', 'Genres: ready-made presets'))
    o.append('<p>%s</p>' % t('Рекомендуемый темп указан в названии - выставьте его в BPM. Один клип играет один тембр, поэтому бас, аккорды и барабаны - отдельные пресеты на разных дорожках.',
                             'The recommended tempo is in the title - set it as BPM. One clip plays one sound, so bass, chords and drums are separate presets on different tracks.'))
    for p in presets.P:
        o.append('<h3>%s</h3><p class="dim">%s</p>' % (html.escape(presets.label(p)), t(p[2], p[3])))
        o.append(E(p[4], L))

    o.append('<h2 id="tips">6. %s</h2>' % t('Советы', 'Tips'))
    for tx in [
        t('<b>Ctrl+Enter</b> (внешняя клавиатура) или кнопка <b>EVAL ▶</b> перезапускает код без остановки транспорта — клип сменится по квантованию запуска.',
          '<b>Ctrl+Enter</b> (external keyboard) or the <b>EVAL ▶</b> button re-evaluates code without stopping the transport — the clip switches on launch quantisation.'),
        t('Подсветка в редакторе показывает шаги, играющие прямо сейчас.', 'The editor highlights the steps that are playing right now.'),
        t('<b>Freeze → MIDI</b> превращает код в обычные ноты, которые можно править в пиано-ролле.', '<b>Freeze → MIDI</b> turns the code into regular notes you can edit in the piano roll.'),
        t('Максимум 512 событий на клип. Комментарии: <code>// текст</code>.', 'At most 512 events per clip. Comments: <code>// text</code>.'),
        t('Ошибка показывается красным под редактором с указанием причины.', 'Errors are shown in red under the editor with the reason.')]:
        o.append('<p>• %s</p>' % tx)
    o.append(E('// bass + drums\ns("bd(3,8), ~ sn ~ <sn cp>, hh*8?").gain(0.9)', L))
    return '\n'.join(o)

for L in ('ru', 'en'):
    d = T[L]
    nav = ''.join('<a href="#%s">%s</a>' % (a, b) for a, b in d['nav'])
    doc = ('<!DOCTYPE html>\n<html lang="%s"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">'
           '<title>%s</title><style>%s</style></head><body>\n<h1>%s</h1><p class="dim">%s</p><nav>%s</nav>\n%s\n'
           '<script>function tryIt(b){var c=b.getAttribute("data-code");'
           'if(window.Android&&window.Android.tryCode){window.Android.tryCode(c);}'
           'else if(navigator.clipboard){navigator.clipboard.writeText(c);}}</script></body></html>\n') % (
        d['lang'], d['title'], CSS, d['h1'], d['intro'], nav, body(L))
    with open(os.path.join(OUT, 'strudel_guide_%s.html' % L), 'w', encoding='utf-8') as f: f.write(doc)
print('ok')
