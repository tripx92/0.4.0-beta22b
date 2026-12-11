package com.minidaw.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.*
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Состояние экрана Harmony (живёт, пока открыто приложение). Теория считается в C++ (Theory.h), здесь только интерфейс. */
object Harm {
    var prog by mutableStateOf("i VI III VII")
    var ext by mutableIntStateOf(0)        // 0 трезвучия, 1 септаккорды, 2 ноны, 3 ундецимы, 4 терцдецимы
    var voicing by mutableIntStateOf(1)
    var rhythm by mutableIntStateOf(0)
    var arp by mutableIntStateOf(0)
    var step by mutableIntStateOf(1)
    var bass by mutableIntStateOf(1)
    var beats by mutableIntStateOf(2)
    var summary by mutableStateOf("")
    var report by mutableStateOf("")
    var job: Job? = null
    val extNames = listOf("Triads", "7th chords", "9th chords", "11th chords", "13th chords")
    val voicingNames = listOf("Root position", "Smooth voice leading", "Open (drop 2)", "Wide")
    val rhythmNames = listOf("Hold", "Quarters", "Offbeat stabs", "Charleston", "8ths")
    val arpNames = listOf("Off (chords)", "Up", "Down", "Up-Down", "Alberti", "Random", "Thirds")
    val stepNames = listOf("1/16", "1/8", "1/4"); val stepValues = floatArrayOf(0.25f, 0.5f, 1f)
    val bassNames = listOf("No bass", "Root", "Root + octave")
    val beatNames = listOf("1 beat", "2 beats", "1 bar", "2 bars"); val beatValues = floatArrayOf(1f, 2f, 4f, 8f)
    val presetNames = listOf(
        "Epic minor: i VI III VII", "Dark: i VII VI VII", "Sad: i iv VII III", "Cadence: i iv V i", "Andalusian: i VII VI V",
        "Minor ii-V-i: iiø7 V7 i", "Secondary dominant: i V7/iv iv V7 i", "Tritone sub: iiø7 bII7 i", "Neapolitan: i bII V i",
        "Pop major: I V vi IV", "Classic major: I vi IV V", "Jazz major: ii7 V7 Imaj7", "Borrowed chords: I iv bVII bVI", "Added 9ths: Iadd9 Vsus4 vi7 IVmaj7")
    val presetProgs = listOf("i VI III VII", "i VII VI VII", "i iv VII III", "i iv V i", "i VII VI V", "iiø7 V7 i", "i V7/iv iv V7 i", "iiø7 bII7 i", "i bII V i",
        "I V vi IV", "I vi IV V", "ii7 V7 Imaj7", "I iv bVII bVI", "Iadd9 Vsus4 vi7 IVmaj7")
}

private val NOTES = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

/** Дорожка для прослушивания: выбранная MIDI-дорожка с синтезатором, иначе первая такая (ударные не подходят для аккордов). */
private fun harmonyTrack(ui: UiState): TrackUi? {
    val sel = ui.selectedTrack
    if (sel != null && sel.isInst && sel.instType != 4) return sel
    return ui.tracks.firstOrNull { it.isInst && !it.isGroup && it.instType != 4 }
}

private fun auditionChord(ui: UiState, pitches: List<Int>) {
    val t = harmonyTrack(ui) ?: run { ui.message = "Add a +MIDI track with a synth to hear chords"; return }
    Harm.job?.cancel()
    Harm.job = ui.scope.launch {
        for (p in pitches) Native.c(Native.OP_NOTE_ON, t.id, p, 100)
        try { delay(750) } finally { for (p in pitches) Native.c(Native.OP_NOTE_OFF, t.id, p, 0) }
    }
}

private fun buildSpec(ui: UiState): String =
    "root=${ui.keyRoot}\nscale=${ui.keyScale}\nprog=${Harm.prog}\nbeats=${Harm.beatValues[Harm.beats]}\nvoicing=${Harm.voicing}\noctave=4\n" +
        "bass=${Harm.bass}\narp=${Harm.arp}\nstep=${Harm.stepValues[Harm.step]}\nrhythm=${Harm.rhythm}\nvel=96\nseed=1"

/** Строит прогрессию; возвращает массив [count, len, ноты...] или null (текст ошибки в Harm.summary). */
private fun buildNotes(ui: UiState): FloatArray? {
    val out = FloatArray(2 + 4 * 480)
    val s = Native.theoryBuild(buildSpec(ui), out)
    Harm.summary = if (s.startsWith("ERR")) s.removePrefix("ERR ").let { "Error: $it" } else s
    return if (s.startsWith("ERR") || out[0] < 1f) null else out
}

private fun playBuilt(ui: UiState, built: FloatArray) {
    val t = harmonyTrack(ui) ?: run { ui.message = "Add a +MIDI track with a synth to hear the progression"; return }
    val count = built[0].toInt(); val msPerBeat = 60000.0 / ui.bpm.coerceAtLeast(20f)
    val ev = ArrayList<FloatArray>()   // время (доли), 1 = нота вкл / 0 = выкл, высота, громкость
    for (i in 0 until count) {
        val st = built[2 + i * 4]; val ln = built[3 + i * 4]; val p = built[4 + i * 4]; val v = built[5 + i * 4]
        ev.add(floatArrayOf(st, 1f, p, v)); ev.add(floatArrayOf(st + ln, 0f, p, 0f))
    }
    ev.sortWith(compareBy<FloatArray>({ it[0] }, { it[1] }))   // при равном времени сначала выключение
    Harm.job?.cancel()
    Harm.job = ui.scope.launch {
        val t0 = System.nanoTime()
        try {
            for (e in ev) {
                val wait = (t0 + (e[0] * msPerBeat * 1e6).toLong() - System.nanoTime()) / 1_000_000
                if (wait > 0) delay(wait)
                if (e[1] > 0.5f) Native.c(Native.OP_NOTE_ON, t.id, e[2].toInt(), e[3].toInt()) else Native.c(Native.OP_NOTE_OFF, t.id, e[2].toInt(), 0)
            }
            delay(300)
        } finally { Native.c(Native.OP_ALL_OFF, t.id, 0, 0) }
    }
}

private fun writeToClip(ui: UiState, built: FloatArray) {
    val t = ui.selectedTrack; val s = ui.selScene
    if (t == null || !t.isInst || s < 0) { ui.message = "Select a MIDI track and a slot (scene) first"; return }
    val count = built[0].toInt(); val data = FloatArray(count * 4)
    for (i in 0 until count * 4) data[i] = built[2 + i]
    ui.hist.purge("c:${t.id}:$s:"); Native.setClipNotes(t.id, s, data, count, built[1])
    t.clips[s].name = "Chords ${s + 1}"
    ui.scope.launch { delay(100); ui.refreshClips() }
    ui.message = "Chords written to ${t.name}, scene ${s + 1} (${count} notes, ${(built[1] / 4f).toInt()} bars)"
}

private fun analyzeSelected(ui: UiState) {
    val t = ui.selectedTrack; val s = ui.selScene
    if (t == null || !t.isInst || s < 0 || t.clips[s].type != 2) { Harm.report = "Select a MIDI clip to analyse."; return }
    val buf = FloatArray(512 * 4); val n = Native.getNotes(t.id, s, buf)
    Harm.report = if (n <= 0) "The clip has no notes." else Native.theoryAnalyze(buf, n, t.clips[s].lenBeats, 4f)
}

@Composable
fun HarmonyDialog(ui: UiState) {
    Dialog(onDismissRequest = { Harm.job?.cancel(); ui.dialog = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxWidth(0.96f).fillMaxHeight(0.94f).background(Pal.panel).border(1.dp, Pal.orange).padding(8.dp)) {
            Row(Modifier.fillMaxWidth().height(28.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Harmony", color = Pal.orange, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Text("Key", fontSize = 10.sp, color = Pal.dim)
                Chooser(NOTES.toList(), ui.keyRoot, { ui.keyRoot = it }, Modifier.width(56.dp))
                Chooser(ui.scaleNames, ui.keyScale, { ui.keyScale = it }, Modifier.width(160.dp))
                Btn("Close", false, Modifier.width(54.dp).height(24.dp)) { Harm.job?.cancel(); ui.dialog = null }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CircleOfFifths(ui)
                // ---- палитра аккордов тональности
                val minorOrMajor = Native.theoryDiatonic(ui.keyRoot, ui.keyScale, Harm.ext)
                val lines = if (minorOrMajor.isEmpty()) emptyList() else minorOrMajor.split("\n")
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Chords of the key", fontSize = 11.sp, color = Pal.text)
                    Chooser(Harm.extNames, Harm.ext, { Harm.ext = it }, Modifier.width(110.dp))
                    Text("tap = hear and add to the progression", fontSize = 9.sp, color = Pal.dim)
                }
                if (lines.isEmpty()) Text("This scale has no seven-note chord set. Pick a major/minor scale or a mode.", fontSize = 10.sp, color = Pal.dim)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    for (ln in lines) {
                        val p = ln.split("|"); if (p.size < 4) continue
                        val notesList = p[3].split(",").mapNotNull { it.toIntOrNull() }
                        val fn = p[2]
                        val col = if (fn.startsWith("T")) Pal.green else if (fn.startsWith("S")) Pal.blue else Pal.orange
                        Column(Modifier.weight(1f).height(48.dp).background(col).clickable {
                            if (Help.on) Help.show("${p[0]}: ${p[1]} (${fn}). Tonic = home, Subdominant = departure, Dominant = tension that wants to resolve.")
                            else { auditionChord(ui, notesList); Harm.prog = (Harm.prog.trim() + " " + p[1]).trim() }
                        }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            Text(p[0], fontSize = 11.sp, color = androidx.compose.ui.graphics.Color.Black, maxLines = 1)
                            Text(p[1], fontSize = 9.sp, color = androidx.compose.ui.graphics.Color.Black, maxLines = 1)
                            Text(fn, fontSize = 8.sp, color = androidx.compose.ui.graphics.Color.Black, maxLines = 1)
                        }
                    }
                }
                // ---- прогрессия
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Preset", fontSize = 10.sp, color = Pal.dim)
                    Chooser(Harm.presetNames, -1, { Harm.prog = Harm.presetProgs[it] }, Modifier.weight(1f))
                    Btn("Clear", false, Modifier.width(48.dp).height(22.dp)) { Harm.prog = "" }
                }
                OutlinedTextField(Harm.prog, { Harm.prog = it }, Modifier.fillMaxWidth(), singleLine = false, maxLines = 3,
                    label = { Text("Progression: Roman numerals (ii7 V7 Imaj7, V7/V, bVII, subV7) or chords (Am7 D7 Gmaj7:2)", fontSize = 10.sp) },
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, fontFamily = FontFamily.Monospace))
                // ---- параметры сборки
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Column(Modifier.weight(1f)) { Text("Voicing", fontSize = 9.sp, color = Pal.dim); Chooser(Harm.voicingNames, Harm.voicing, { Harm.voicing = it }) }
                    Column(Modifier.weight(1f)) { Text("Rhythm", fontSize = 9.sp, color = Pal.dim); Chooser(Harm.rhythmNames, Harm.rhythm, { Harm.rhythm = it }) }
                    Column(Modifier.weight(1f)) { Text("Arpeggio", fontSize = 9.sp, color = Pal.dim); Chooser(Harm.arpNames, Harm.arp, { Harm.arp = it }) }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Column(Modifier.weight(1f)) { Text("Arp step", fontSize = 9.sp, color = Pal.dim); Chooser(Harm.stepNames, Harm.step, { Harm.step = it }) }
                    Column(Modifier.weight(1f)) { Text("Bass", fontSize = 9.sp, color = Pal.dim); Chooser(Harm.bassNames, Harm.bass, { Harm.bass = it }) }
                    Column(Modifier.weight(1f)) { Text("Chord length", fontSize = 9.sp, color = Pal.dim); Chooser(Harm.beatNames, Harm.beats, { Harm.beats = it }) }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Btn("Play", false, Modifier.weight(1f).height(28.dp), Pal.green) { val b = buildNotes(ui); if (b != null) playBuilt(ui, b) }
                    Btn("Stop", false, Modifier.width(56.dp).height(28.dp)) { Harm.job?.cancel(); harmonyTrack(ui)?.let { Native.c(Native.OP_ALL_OFF, it.id, 0, 0) } }
                    Btn("→ Clip", false, Modifier.weight(1f).height(28.dp), Pal.orange) { val b = buildNotes(ui); if (b != null) writeToClip(ui, b) }
                    Btn("Analyse clip", false, Modifier.weight(1f).height(28.dp), Pal.blue) { analyzeSelected(ui) }
                }
                if (Harm.summary.isNotEmpty()) Text(Harm.summary, fontSize = 11.sp, color = if (Harm.summary.startsWith("Error")) Pal.red else Pal.text, fontFamily = FontFamily.Monospace)
                if (Harm.report.isNotEmpty()) Text(Harm.report, fontSize = 11.sp, color = Pal.text, fontFamily = FontFamily.Monospace)
                Text("Chords go to the selected MIDI track and scene (the track needs a synth, not the drum kit). Theory topics follow standard tonal harmony: key functions T/S/D, voice leading, 7th and extended chords, secondary dominants, modal interchange.", fontSize = 9.sp, color = Pal.dim)
            }
        }
    }
}

private val CIRCLE_MAJ = arrayOf("C", "G", "D", "A", "E", "B", "F#", "Db", "Ab", "Eb", "Bb", "F")
private val CIRCLE_MIN = arrayOf("Am", "Em", "Bm", "F#m", "C#m", "G#m", "D#m", "Bbm", "Fm", "Cm", "Gm", "Dm")
private fun circleSig(i: Int) = when { i == 0 -> "0"; i <= 6 -> "$i\u266F"; else -> "${12 - i}\u266D" }

/** Квинтовый круг: внешнее кольцо - мажорные тональности, внутреннее - параллельные миноры. Подсвечены тоника и соседи (S / D) текущей тональности.
 *  Тап - прослушать аккорд и добавить его в прогрессию (при 7th и выше - септаккорд); долгое нажатие - выбрать тональность. */
@Composable
fun CircleOfFifths(ui: UiState) {
    var last by remember { mutableStateOf<Pair<Int, Int>?>(null) }   // (кольцо 0 мажор / 1 минор, позиция)
    val minorKey = ui.keyScale == 1 || ui.keyScale == 2 || ui.keyScale == 3 || ui.keyScale == 4 || ui.keyScale == 5
    val i0 = (0 until 12).first { i -> if (minorKey) (i * 7 + 9) % 12 == ui.keyRoot else (i * 7) % 12 == ui.keyRoot }
    fun chordOf(ring: Int, i: Int): Pair<String, List<Int>> {
        val root = if (ring == 0) (i * 7) % 12 else (i * 7 + 9) % 12
        val seventh = Harm.ext >= 1
        val third = if (ring == 0) 4 else 3
        val iv = ArrayList<Int>(listOf(0, third, 7)); if (seventh) iv.add(if (ring == 0) 11 else 10)
        val name = (if (ring == 0) CIRCLE_MAJ[i] else CIRCLE_MIN[i].removeSuffix("m")) + (if (ring == 0) (if (seventh) "maj7" else "") else (if (seventh) "m7" else "m"))
        return name to iv.map { 48 + root + it + (if (root > 6) -12 else 0) + 12 }
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(L("Квинтовый круг", "Circle of Fifths") + "  ·  " + L("тап: аккорд в прогрессию, долгое нажатие: тональность", "tap: chord into progression, long-press: set key"), fontSize = 10.sp, color = Pal.dim)
        Canvas(Modifier.size(300.dp).pointerInput(i0) {
            fun hit(o: Offset): Pair<Int, Int>? {
                val c = Offset(size.width / 2f, size.height / 2f); val dx = o.x - c.x; val dy = o.y - c.y; val r = sqrt(dx * dx + dy * dy) / (size.width / 2f)
                if (r < 0.34f || r > 1f) return null
                var a = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())) + 90.0 + 15.0; a = (a % 360.0 + 360.0) % 360.0
                return (if (r > 0.66f) 0 else 1) to (a / 30.0).toInt().coerceIn(0, 11)
            }
            detectTapGestures(
                onTap = { o -> hit(o)?.let { (ring, i) -> last = ring to i; val (name, pitches) = chordOf(ring, i); auditionChord(ui, pitches); Harm.prog = (Harm.prog.trim() + " " + name).trim() } },
                onLongPress = { o -> hit(o)?.let { (ring, i) -> last = ring to i; ui.keyRoot = if (ring == 0) (i * 7) % 12 else (i * 7 + 9) % 12; ui.keyScale = if (ring == 0) 0 else 1 } })
        }) {
            val s = size.minDimension; val c = Offset(s / 2f, s / 2f)
            val outerR = s / 2f; val midR = outerR * 0.66f; val inR = outerR * 0.34f
            val nc = drawContext.canvas.nativeCanvas
            val txt = android.graphics.Paint().apply { isAntiAlias = true; textAlign = android.graphics.Paint.Align.CENTER; color = 0xFFFFFFFF.toInt() }
            for (ring in 0..1) {
                val r1 = if (ring == 0) outerR else midR; val r0 = if (ring == 0) midR else inR; val mid = (r0 + r1) / 2f
                for (i in 0 until 12) {
                    val diff = ((i - i0) % 12 + 12) % 12
                    val inKey = diff == 0 || diff == 1 || diff == 11
                    val col = when {
                        diff == 0 && ((ring == 1) == minorKey) -> Pal.orange                                  // тоника
                        diff == 0 -> Pal.orange.copy(alpha = 0.45f)                                           // параллельная тональность
                        diff == 11 && inKey -> Pal.blue.copy(alpha = if ((ring == 1) == minorKey) 0.9f else 0.5f)   // субдоминантная сторона
                        diff == 1 && inKey -> Pal.yellow.copy(alpha = if ((ring == 1) == minorKey) 0.9f else 0.5f)  // доминантная сторона
                        else -> Pal.panel2
                    }
                    val a0 = -90f + 30f * i - 15f
                    drawArc(col, a0 + 0.8f, 28.4f, false, Offset(c.x - mid, c.y - mid), Size(2f * mid, 2f * mid), style = Stroke(r1 - r0 - 2f))
                    if (last == ring to i) drawArc(Color.White, a0 + 0.8f, 28.4f, false, Offset(c.x - mid, c.y - mid), Size(2f * mid, 2f * mid), style = Stroke(3f))
                    val ang = Math.toRadians((-90.0 + 30.0 * i)); val tx = c.x + (cos(ang) * mid).toFloat(); val ty = c.y + (sin(ang) * mid).toFloat()
                    txt.textSize = if (ring == 0) 17f * density else 13f * density; txt.color = if (inKey) 0xFF000000.toInt() else 0xFFCDEBF2.toInt()
                    nc.drawText(if (ring == 0) CIRCLE_MAJ[i] else CIRCLE_MIN[i], tx, ty + txt.textSize * 0.35f, txt)
                    if (ring == 0) { txt.textSize = 8f * density; txt.color = if (inKey) 0xFF000000.toInt() else 0xFF6C8794.toInt()
                        val rr = r1 - 9f * density; nc.drawText(circleSig(i), c.x + (cos(ang) * rr).toFloat(), c.y + (sin(ang) * rr).toFloat() + 3f * density, txt) }
                }
            }
            txt.color = 0xFFFFFFFF.toInt(); txt.textSize = 18f * density
            nc.drawText(NOTES[ui.keyRoot] + (if (minorKey) " min" else " maj"), c.x, c.y - 2f * density, txt)
            txt.textSize = 10f * density; txt.color = 0xFF9AA8B0.toInt(); nc.drawText(circleSig(i0), c.x, c.y + 14f * density, txt)
        }
        last?.let { (ring, i) -> val (n, _) = chordOf(ring, i); Text(n, fontSize = 12.sp, color = Pal.text) }
    }
}
