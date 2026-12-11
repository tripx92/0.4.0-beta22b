# -*- coding: utf-8 -*-
# Генератор интерактивного курса «Learn TreeDAW» (RU/EN): уроки с SVG-схемами, кнопками перехода во вкладки DAW и сохранением прогресса (localStorage).
import html, sys, os
OUT = sys.argv[1]
CSS = """
:root{--bg:#1E1E1E;--p:#262626;--p2:#333;--ln:#454545;--tx:#E6E6E6;--dim:#9A9A9A;--or:#FF764D;--gr:#7CD992;--cy:#5CC8E8;--ye:#F2D04B}
*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
html,body{margin:0;background:var(--bg);color:var(--tx);font-family:Roboto,Arial,sans-serif;font-size:15px;line-height:1.5}
body{padding:12px 14px 70px;max-width:860px;margin:0 auto}
h1{font-size:21px;color:var(--or);margin:6px 0 2px} h2{font-size:17px;margin:0 0 6px;color:var(--or)}
.dim{color:var(--dim)} .bar{height:8px;background:var(--p2);border-radius:4px;margin:8px 0 12px;overflow:hidden}.bar div{height:100%;background:var(--gr);width:0}
.lesson{background:var(--p);border:1px solid var(--ln);border-radius:8px;padding:10px 12px;margin:10px 0}
.lesson.done{border-color:var(--gr)} .lesson summary{cursor:pointer;font-size:16px;color:var(--tx);list-style:none} .lesson summary::before{content:"▸ ";color:var(--or)} .lesson[open] summary::before{content:"▾ "}
ol{padding-left:20px;margin:6px 0} li{margin:3px 0}
svg{width:100%;max-width:560px;height:auto;display:block;margin:8px auto;background:#161616;border:1px solid var(--ln);border-radius:6px}
.btns{display:flex;flex-wrap:wrap;gap:6px;margin:8px 0}
button{min-height:38px;border:0;border-radius:5px;padding:0 12px;font-size:13px;font-weight:bold;color:#111;background:var(--or)}
button.sec{background:var(--p2);color:var(--tx)} button.ok{background:var(--gr)} button:active{filter:brightness(1.25)}
code{background:var(--p2);padding:1px 5px;border-radius:3px;color:var(--ye);font-size:13px;font-family:monospace}
.tip{border-left:3px solid var(--cy);padding:2px 8px;margin:6px 0;color:#cfe}
"""
def svg_grid():
    o=['<svg viewBox="0 0 560 200">']
    cols=['#FF764D','#7CD992','#5CC8E8','#F2D04B']
    for c in range(4):
        for r in range(4):
            x=20+c*100; y=20+r*40; on = (c,r) in [(0,0),(1,1),(2,0)]
            o.append('<rect x="%d" y="%d" width="92" height="32" rx="3" fill="%s" opacity="%s"/>'%(x,y,cols[c],'1' if on else '.35'))
            if on: o.append('<path d="M%d %dl12 7-12 7z" fill="#000"/>'%(x+8,y+9))
    o.append('<text x="430" y="40" fill="#9A9A9A" font-size="13">tracks →</text><text x="430" y="62" fill="#9A9A9A" font-size="13">scenes ↓</text><rect x="500" y="20" width="40" height="150" rx="3" fill="#333"/><text x="506" y="100" fill="#E6E6E6" font-size="12">Scene</text></svg>')
    return ''.join(o)
def svg_flow(labels, accent='#FF764D'):
    n=len(labels); w=560/n; o=['<svg viewBox="0 0 560 110">']
    for i,l in enumerate(labels):
        x=i*w+6; o.append('<rect x="%.0f" y="30" width="%.0f" height="50" rx="5" fill="#262626" stroke="%s"/>'%(x,w-24,accent))
        o.append('<text x="%.0f" y="60" fill="#E6E6E6" font-size="12" text-anchor="middle">%s</text>'%(x+(w-24)/2,html.escape(l)))
        if i<n-1: o.append('<path d="M%.0f 55h14" stroke="#9A9A9A" stroke-width="2"/><path d="M%.0f 50l8 5-8 5" fill="none" stroke="#9A9A9A" stroke-width="2"/>'%(x+w-22,x+w-16))
    o.append('</svg>'); return ''.join(o)
def svg_circle():
    import math
    maj=["C","G","D","A","E","B","F#","Db","Ab","Eb","Bb","F"]; mi=["Am","Em","Bm","F#m","C#m","G#m","D#m","Bbm","Fm","Cm","Gm","Dm"]
    o=['<svg viewBox="0 0 300 300">']
    for i in range(12):
        a=math.radians(-90+30*i)
        col='#FF764D' if i==0 else ('#5CC8E8' if i==11 else ('#F2D04B' if i==1 else '#333'))
        o.append('<circle cx="%.1f" cy="%.1f" r="21" fill="%s"/><text x="%.1f" y="%.1f" font-size="14" text-anchor="middle" fill="%s">%s</text>'%(150+112*math.cos(a),150+112*math.sin(a),col,150+112*math.cos(a),155+112*math.sin(a),'#000' if col!='#333' else '#E6E6E6',maj[i]))
        o.append('<circle cx="%.1f" cy="%.1f" r="16" fill="%s" opacity=".6"/><text x="%.1f" y="%.1f" font-size="11" text-anchor="middle" fill="%s">%s</text>'%(150+68*math.cos(a),150+68*math.sin(a),col,150+68*math.cos(a),154+68*math.sin(a),'#000' if col!='#333' else '#E6E6E6',mi[i]))
    o.append('<text x="150" y="154" text-anchor="middle" fill="#E6E6E6" font-size="12">C major</text></svg>'); return ''.join(o)
def svg_knob():
    return ('<svg viewBox="0 0 560 130"><rect x="20" y="20" width="160" height="90" rx="5" fill="#262626" stroke="#FF764D"/><text x="100" y="40" fill="#FF764D" font-size="12" text-anchor="middle">LFO  M1  →</text>'
            '<path d="M30 80q15-30 30 0t30 0t30 0t30 0" fill="none" stroke="#FFB000" stroke-width="2"/><circle cx="360" cy="65" r="30" fill="none" stroke="#333" stroke-width="6"/>'
            '<path d="M335 82a30 30 0 0 1-3-30" fill="none" stroke="#FF764D" stroke-width="6"/><path d="M342 38a32 32 0 0 1 50 6" fill="none" stroke="#FFB000" stroke-width="3"/>'
            '<text x="360" y="118" fill="#E6E6E6" font-size="12" text-anchor="middle">Cutoff</text><path d="M185 65h140" stroke="#FFB000" stroke-width="2" stroke-dasharray="5 4"/></svg>')
def svg_mixer():
    o=['<svg viewBox="0 0 560 150">']
    for i in range(4):
        x=30+i*95; o.append('<rect x="%d" y="14" width="30" height="110" rx="3" fill="#333"/><rect x="%d" y="%d" width="30" height="%d" rx="3" fill="#7CD992"/><text x="%d" y="142" fill="#9A9A9A" font-size="11">T%d</text>'%(x,x,124-(50+i*12),50+i*12,x+8,i+1))
        o.append('<circle cx="%d" cy="30" r="6" fill="#5CC8E8"/>'%(x+50))
    o.append('<text x="420" y="30" fill="#5CC8E8" font-size="12">Send A / B → Return</text><text x="420" y="60" fill="#E6E6E6" font-size="12">Crossfader A ⇄ B</text><rect x="420" y="70" width="120" height="8" rx="4" fill="#333"/><circle cx="480" cy="74" r="8" fill="#FF764D"/></svg>')
    return ''.join(o)
def svg_freeze():
    return ('<svg viewBox="0 0 560 150"><rect x="20" y="20" width="150" height="40" rx="5" fill="#262626" stroke="#FF764D"/><text x="95" y="45" fill="#E6E6E6" font-size="12" text-anchor="middle">MIDI + Synth + FX</text>'
            '<path d="M170 40h60" stroke="#9A9A9A" stroke-width="2"/><text x="200" y="32" fill="#9A9A9A" font-size="11" text-anchor="middle">render</text>'
            '<rect x="235" y="20" width="150" height="40" rx="5" fill="#262626" stroke="#5CC8E8"/><text x="310" y="45" fill="#E6E6E6" font-size="12" text-anchor="middle">Audio ❄ (+tail)</text>'
            '<text x="95" y="90" fill="#9A9A9A" font-size="11" text-anchor="middle">Freeze: CPU off, Unfreeze restores</text><text x="310" y="90" fill="#9A9A9A" font-size="11" text-anchor="middle">Flatten: only audio remains</text></svg>')
# (id, ru title, en title, svg, [(ru step, en step)...], [(tab, ru label, en label)...], tip ru, tip en)
LESSONS = [
 ('session','Сессия: сетка клипов','Session: the clip grid',svg_grid(),
  [('Каждый столбец - дорожка, каждая строка - сцена. В слот помещается один клип.','Each column is a track, each row a scene. A slot holds one clip.'),
   ('Тап по слоту выбирает клип, кнопка ► запускает его. Дорожка играет один клип за раз.','Tap a slot to select it, ► launches it. A track plays one clip at a time.'),
   ('Кнопка сцены справа запускает целую строку.','The scene button on the right launches the whole row.'),
   ('Долгое нажатие по слоту открывает меню: загрузка, дублирование, перемещение.','Long-press a slot for the menu: load, duplicate, move.')],
  [('session','Открыть SES','Open SES')],'Глобальное квантование (Quant) выравнивает запуск по такту или доле.','Global quantisation (Quant) aligns launches to the bar or beat.'),
 ('record','Запись аудио и MIDI','Recording audio and MIDI',svg_flow(['Arm ●','пустой слот','Запись','Петля']),
  [('Нажмите ● Arm на дорожке, затем на пустой слот - запись начнётся по квантованию.','Press ● Arm on a track, then an empty slot - recording starts on the quantise grid.'),
   ('Повторное нажатие завершает запись, клип сразу зацикливается.','Press again to stop; the clip loops immediately.'),
   ('На MIDI-дорожке ноты можно играть с экранной клавиатуры или внешнего контроллера.','On a MIDI track play from the on-screen keys or an external controller.')],
  [('session','К сессии','To Session')],'Metronome включается кнопкой Click.','Turn the metronome on with Click.'),
 ('clip','Клип: волна, Warp и петля','Clip: waveform, warp and loop',svg_flow(['Start','Loop Start','Loop End','Warp']),
  [('Откройте клип во вкладке CLP или в нижней панели Detail View.','Open a clip in CLP or the Detail View panel below the grid.'),
   ('Флажки S / E / L задают Start, End и Loop Start. Двойной тап по волне ставит Warp-маркер.','Flags S / E / L set Start, End and Loop Start. Double-tap the wave to add a warp marker.'),
   ('Transpose, Gain и режим Warp находятся в инспекторе слева.','Transpose, Gain and Warp mode are in the inspector on the left.')],
  [('clip','Открыть CLP','Open CLP')],'Двойной тап по клипу открывает Detail View внизу экрана.','Double-tap a clip to open Detail View at the bottom.'),
 ('midi','Пианоролл','Piano roll',svg_flow(['DRAW','SELECT','VEL','FOLD / SCALE']),
  [('DRAW: тап ставит ноту, протяжка задаёт длину, долгое нажатие удаляет.','DRAW: tap adds a note, drag sets its length, long-press deletes.'),
   ('SELECT: рамка выделяет группу, её можно двигать, растягивать и квантовать.','SELECT: a lasso selects a group to move, stretch and quantise.'),
   ('Щипок двумя пальцами меняет масштаб по осям. FOLD и SCALE оставляют только нужные строки.','Pinch to zoom each axis. FOLD and SCALE keep only the rows you need.'),
   ('Подсветка показывает тональность: тоника яркая, ноты гаммы светлее.','Highlighting shows the key: bright tonic, lighter scale rows.')],
  [('clip','Ноты в CLP','Notes in CLP')],'Кнопка LOCK прижимает ноты к гамме.','LOCK snaps notes to the scale.'),
 ('mixer','Микшер, посылы и кроссфейдер','Mixer, sends and crossfader',svg_mixer(),
  [('Фейдер - громкость, Pan - панорама, S - соло, кружок номера - выключение дорожки.','Fader is volume, Pan is panning, S is solo, the number toggles the track.'),
   ('Send A уходит на Reverb, Send B - на Ping-Pong Delay в такт темпу.','Send A feeds the Reverb, Send B the tempo-synced Ping-Pong Delay.'),
   ('Crossfader смешивает дорожки A и B по кривой равной мощности.','The crossfader blends A and B tracks with a constant-power curve.')],
  [('mixer','Открыть MIX','Open MIX')],'Мастер-лимитер защищает от клиппинга.','The master limiter protects from clipping.'),
 ('rack','Device Rack и модуляция','Device Rack and modulation',svg_knob(),
  [('Во вкладке COD (или DEVICE в Detail View) инструмент и четыре эффекта стоят в ряд.','In COD (or DEVICE in Detail View) the instrument and four effects sit in a row.'),
   ('Нажмите → у модулятора M1..M4 и протяните любую ручку: появится цветная дуга глубины.','Press → on a modulator M1..M4 and drag any knob: a coloured depth arc appears.'),
   ('Графики Filter, EQ и компрессора управляются пальцем.','Filter, EQ and compressor graphs respond to touch.')],
  [('code','Открыть COD','Open COD')],'Wavetable: Expand открывает полноэкранный режим.','Wavetable: Expand opens full screen.'),
 ('strudel','Strudel-код','Strudel code',svg_flow(['s("bd sn")','мини-нотация','ноты MIDI','клип']),
  [('На MIDI-дорожке пишите паттерны кодом: s() для барабанов, note() и n() для мелодий.','On a MIDI track write patterns as code: s() for drums, note() and n() for melodies.'),
   ('Меню Presets содержит жанровые заготовки с рекомендуемым BPM.','The Presets menu has genre starters with a recommended BPM.'),
   ('Freeze → MIDI превращает код в обычные ноты.','Freeze → MIDI turns the code into regular notes.')],
  [('code','Открыть COD','Open COD'),('strudel','Справочник Strudel','Strudel guide')],'Ctrl+Enter или EVAL перезапускает код без остановки.','Ctrl+Enter or EVAL re-evaluates without stopping.'),
 ('harmony','Гармония и квинтовый круг','Harmony and the circle of fifths',svg_circle(),
  [('Внешнее кольцо - мажорные тональности, внутреннее - параллельные миноры.','The outer ring holds major keys, the inner ring their relative minors.'),
   ('Соседи тоники: слева субдоминанта (S), справа доминанта (D) - так выглядят самые близкие аккорды.','Neighbours of the tonic: subdominant (S) on the left, dominant (D) on the right - the closest chords.'),
   ('Тап по сегменту играет аккорд и добавляет его в прогрессию, долгое нажатие выбирает тональность.','Tap a segment to hear the chord and add it to the progression; long-press sets the key.'),
   ('Кнопка → Clip записывает прогрессию в выбранный MIDI-клип.','The → Clip button writes the progression into the selected MIDI clip.')],
  [('harmony','Открыть Harmony','Open Harmony')],'Выбирайте аккорды соседних сегментов - они звучат связно.','Chords from neighbouring segments sound connected.'),
 ('arr','Arrangement и дерево секций','Arrangement and section tree',svg_flow(['Intro','Verse','Drop','Outro']),
  [('Arrangement записывает ваши запуски клипов на линейную шкалу.','Arrangement records your clip launches on a linear timeline.'),
   ('Дерево секций (TRE) - нелинейная аранжировка: секции, варианты, сбивки и переходы.','The section tree (TRE) is a non-linear arrangement: sections, variants, fills and transitions.')],
  [('arrange','Открыть ARR','Open ARR'),('tree','Открыть TRE','Open TRE')],'Запись в Arrangement включается кнопкой REC.','Arrangement recording is switched on with REC.'),
 ('freeze','Freeze, Flatten и Bounce','Freeze, Flatten and Bounce',svg_freeze(),
  [('Меню дорожки → Freeze / Flatten…: выберите область, хвост эффектов и запечь FX или рендерить сухим.','Track menu → Freeze / Flatten…: choose the scope, effect tail and bake FX or render dry.'),
   ('Freeze обратим: инструмент и эффекты не нагружают CPU. Flatten оставляет только аудио.','Freeze is reversible: the instrument and effects use no CPU. Flatten keeps only audio.')],
  [('session','К сессии','To Session')],'Для долгого реверба выберите хвост 4 или 8 с.','Pick a 4 or 8 s tail for long reverbs.'),
 ('export','Экспорт и проект','Export and project',svg_flow(['Session','Export WAV','16/24/32 bit','Music/MiniDAW']),
  [('Меню проекта сохраняет сессию в JSON вместе с аудио и таблицами Wavetable.','The project menu saves the session as JSON with audio and Wavetable tables.'),
   ('Export рендерит мастер, дорожку или группу в WAV с хвостом, дизерингом и нормализацией.','Export renders master, track or group to WAV with tail, dither and normalisation.')],
  [('session','К сессии','To Session')],'Сохраните проект перед большим экспериментом.','Save the project before a big experiment.'),
]
T = {'ru': dict(lang='ru',title='Learn TreeDAW',h1='Learn TreeDAW · интерактивный курс',intro='Откройте урок, выполните шаги прямо в приложении (кнопки перенесут вас во вкладку) и отметьте «Готово». Прогресс сохраняется.',done='Готово ✓',undo='Отменить отметку',prog='Пройдено'),
     'en': dict(lang='en',title='Learn TreeDAW',h1='Learn TreeDAW · interactive course',intro='Open a lesson, follow the steps in the app (the buttons jump to the right tab) and mark it done. Progress is saved.',done='Done ✓',undo='Undo mark',prog='Completed')}
for L in ('ru','en'):
    ru = L=='ru'; d=T[L]; i=0 if ru else 1
    b=[]
    for n,(lid,rt,et,svg,steps,btns,tr,te) in enumerate(LESSONS):
        steps_h=''.join('<li>%s</li>'%html.escape(s[i]) for s in steps)
        bh=''.join('<button onclick="go(\'%s\')">%s</button>'%(t, html.escape(rl if ru else el)) for t,rl,el in btns)
        b.append('<details class="lesson" id="L-%s"><summary>%d. %s</summary>%s<ol>%s</ol><div class="tip">💡 %s</div><div class="btns">%s<button class="ok" onclick="mark(\'%s\')">%s</button></div></details>'%(lid,n+1,html.escape(rt if ru else et),svg,steps_h,html.escape(tr if ru else te),bh,lid,d['done']))
    ids=','.join("'%s'"%l[0] for l in LESSONS)
    js='''var IDS=[%s];function st(){try{return JSON.parse(localStorage.getItem("treedaw_course")||"{}")}catch(e){return {}}}
function save(s){try{localStorage.setItem("treedaw_course",JSON.stringify(s))}catch(e){}}
function paint(){var s=st(),n=0;IDS.forEach(function(i){var e=document.getElementById("L-"+i);if(s[i]){n++;e.classList.add("done")}else e.classList.remove("done")});
document.getElementById("pb").style.width=(100*n/IDS.length)+"%%";document.getElementById("pt").textContent="%s: "+n+" / "+IDS.length}
function mark(i){var s=st();s[i]=!s[i];save(s);paint()}
function go(t){if(window.Android&&window.Android.goTab)window.Android.goTab(t);}
paint();'''%(ids,d['prog'])
    doc='<!DOCTYPE html>\n<html lang="%s"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>%s</title><style>%s</style></head><body>\n<h1>%s</h1><p class="dim">%s</p><div class="bar"><div id="pb"></div></div><p class="dim" id="pt"></p>\n%s\n<script>%s</script></body></html>\n'%(d['lang'],d['title'],CSS,d['h1'],d['intro'],'\n'.join(b),js)
    open(os.path.join(OUT,'learn_treedaw_%s.html'%L),'w',encoding='utf-8').write(doc)
print('ok')
