package com.minidaw.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.*

private const val WN = 2048
private const val HARM = 64
private val CS = FloatArray(WN) { cos(2.0 * PI * it / WN).toFloat() }
private val SN = FloatArray(WN) { sin(2.0 * PI * it / WN).toFloat() }

/** Все кадры таблицы слота одним массивом (кадры подряд по 2048 точек) или null, если слот пуст. */
fun wtReadAll(t: TrackUi, slot: Int): FloatArray? {
    val n = Native.tableFrames(t.id, slot); if (n <= 0) return null
    val out = FloatArray(n * WN); val f = FloatArray(WN)
    for (k in 0 until n) { if (!Native.tableFrame(t.id, slot, if (n > 1) k / (n - 1f) else 0f, f)) return null; System.arraycopy(f, 0, out, k * WN, WN) }
    return out
}
/** Загружает кадры (по 2048 точек) в пользовательский слот. Возвращает число кадров. */
fun wtWriteAll(ui: UiState, t: TrackUi, slot: Int, flat: FloatArray, name: String): Int {
    val n = Native.instTable(t.id, slot, flat, flat.size, WN, 0, name)
    if (n > 0) { t.wtName[slot] = name; t.wtRev++ }
    return n
}
fun wtToB64(flat: FloatArray): String {
    val b = ByteArray(flat.size * 2)
    for (i in flat.indices) { val v = (flat[i].coerceIn(-1f, 1f) * 32767f).roundToInt(); b[i * 2] = (v and 255).toByte(); b[i * 2 + 1] = ((v shr 8) and 255).toByte() }
    return android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP)
}
fun wtFromB64(s: String): FloatArray {
    val b = android.util.Base64.decode(s, android.util.Base64.DEFAULT); val n = b.size / 2
    return FloatArray(n) { i -> ((b[i * 2].toInt() and 255) or (b[i * 2 + 1].toInt() shl 8)).toShort() / 32767f }
}

/** Состояние редактора: правится один кадр выбранной пользовательской таблицы. Кадр хранится в Kotlin, в движок уходит копия (copy-on-write). */
private class TEd(val ui: UiState, val t: TrackUi) {
    var slot = 8; var fr by mutableIntStateOf(0); var nF by mutableIntStateOf(0); var tick by mutableIntStateOf(0)
    val wave = FloatArray(WN); val undo = ArrayList<Pair<Int, FloatArray>>(); var undoN by mutableIntStateOf(0)
    var lastSend = 0L
    fun pos() = if (nF > 1) fr / (nF - 1f) else 0f
    fun load() {
        nF = Native.tableFrames(t.id, slot)
        if (nF > 0) { fr = fr.coerceIn(0, nF - 1); Native.tableFrame(t.id, slot, pos(), wave) } else java.util.Arrays.fill(wave, 0f)
        tick++
    }
    fun send(force: Boolean = false) {
        val now = android.os.SystemClock.uptimeMillis(); if (!force && now - lastSend < 30) return
        lastSend = now; if (nF > 0) Native.tableEditFrame(t.id, slot, fr, wave)
    }
    fun snapshot() { undo.add(fr to wave.copyOf()); if (undo.size > 40) undo.removeAt(0); undoN = undo.size }
    fun undoOne() {
        val u = undo.removeLastOrNull() ?: return; undoN = undo.size
        fr = u.first.coerceIn(0, max(0, nF - 1)); System.arraycopy(u.second, 0, wave, 0, WN); send(true); tick++
    }
    /** Завершение жеста: движок нормирует кадр по пику - перечитываем, чтобы график совпадал со звуком. */
    fun finish() { send(true); if (nF > 0) { Native.tableFrame(t.id, slot, pos(), wave); tick++ } }
    fun apply(fn: (FloatArray) -> Unit) { snapshot(); fn(wave); send(true); finish() }
    fun harmonics(ha: FloatArray, hb: FloatArray) {
        for (h in 1..HARM) { var a = 0f; var b = 0f; for (n in 0 until WN) { val k = (h * n) and (WN - 1); a += wave[n] * CS[k]; b += wave[n] * SN[k] }; ha[h] = a * 2f / WN; hb[h] = b * 2f / WN }
    }
    fun setHarm(h: Int, mag: Float, ha: FloatArray, hb: FloatArray) {
        val cur = hypot(ha[h], hb[h]); val na: Float; val nb: Float
        if (cur < 1e-6f) { na = mag; nb = 0f } else { val s = mag / cur; na = ha[h] * s; nb = hb[h] * s }
        val da = na - ha[h]; val db = nb - hb[h]; ha[h] = na; hb[h] = nb
        if (da != 0f || db != 0f) for (n in 0 until WN) { val k = (h * n) and (WN - 1); wave[n] += da * CS[k] + db * SN[k] }
    }
    fun frames(): Array<FloatArray>? { val all = wtReadAll(t, slot) ?: return null; return Array(nF) { k -> all.copyOfRange(k * WN, (k + 1) * WN) } }
    fun commitFrames(a: List<FloatArray>, newFr: Int) {
        val flat = FloatArray(a.size * WN); for ((k, f) in a.withIndex()) System.arraycopy(f, 0, flat, k * WN, WN)
        val nm = t.wtName[slot].ifEmpty { "Table" }; wtWriteAll(ui, t, slot, flat, nm); fr = newFr; undo.clear(); undoN = 0; load()
    }
}

private fun shape(kind: Int, out: FloatArray) {
    for (n in 0 until WN) { val p = n / WN.toFloat(); out[n] = when (kind) { 0 -> sin(2f * PI.toFloat() * p); 1 -> if (p < 0.5f) 4f * p - 1f else 3f - 4f * p; 2 -> 2f * p - 1f; else -> if (p < 0.5f) 1f else -1f } }
}

@Composable
fun TableEditor(ui: UiState, t: TrackUi, slot: Int, tabId: Int) {
    val ed = remember(t.id) { TEd(ui, t) }
    LaunchedEffect(slot, t.wtRev) { ed.slot = slot; ed.load() }
    Column(Modifier.fillMaxWidth().background(Pal.bg, androidx.compose.foundation.shape.RoundedCornerShape(3.dp)).padding(5.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(L("РЕДАКТОР ТАБЛИЦ", "TABLE EDITOR"), fontSize = 10.sp, color = Pal.green)
        if (slot < Wt.BUILTIN) {
            Text(L("Встроенные таблицы не меняются: сделайте копию в пользовательский слот и правьте её.", "Built-in tables are read-only: copy it into a user slot and edit the copy."), fontSize = 9.sp, color = Pal.dim)
            Btn(L("Копировать в свободный слот", "Copy to a free user slot"), false, Modifier.fillMaxWidth().height(26.dp), Pal.green) {
                val dst = (Wt.BUILTIN until Wt.SLOTS).firstOrNull { Native.tableFrames(t.id, it) == 0 }
                val all = wtReadAll(t, slot)
                if (dst == null) ui.message = L("Нет свободных слотов (8 пользовательских заняты)", "No free user slots (all 8 are used)")
                else if (all != null && wtWriteAll(ui, t, dst, all, Wt.builtin[slot]) > 0) ui.setExt(t, tabId, dst.toFloat())
            }
            return@Column
        }
        if (ed.nF == 0) {
            Text(L("Слот пуст.", "This slot is empty."), fontSize = 9.sp, color = Pal.dim)
            Btn(L("Новая таблица (синус → пила)", "New table (sine → saw)"), false, Modifier.fillMaxWidth().height(26.dp), Pal.green) {
                val a = FloatArray(WN * 2); val f = FloatArray(WN); shape(0, f); System.arraycopy(f, 0, a, 0, WN); shape(2, f); System.arraycopy(f, 0, a, WN, WN); wtWriteAll(ui, t, slot, a, "New")
            }
            return@Column
        }
        // кадры
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("${L("Кадр", "Frame")} ${ed.fr + 1}/${ed.nF}", fontSize = 10.sp, color = Pal.text, modifier = Modifier.width(70.dp))
            HSlider(if (ed.nF > 1) ed.fr / (ed.nF - 1f) else 0f, { v -> val k = (v * (ed.nF - 1)).roundToInt(); if (k != ed.fr) { ed.fr = k; ed.load() } }, Modifier.weight(1f).height(24.dp), Pal.green)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Btn("◀", false, Modifier.weight(0.6f).height(24.dp)) { if (ed.fr > 0) { ed.fr--; ed.load() } }
            Btn("▶", false, Modifier.weight(0.6f).height(24.dp)) { if (ed.fr < ed.nF - 1) { ed.fr++; ed.load() } }
            Btn("+ ${L("кадр", "frame")}", false, Modifier.weight(1f).height(24.dp)) {
                val a = ed.frames(); if (a != null && a.size < 256) { val l = a.toMutableList(); l.add(ed.fr + 1, a[ed.fr].copyOf()); ed.commitFrames(l, ed.fr + 1) } }
            Btn("− ${L("кадр", "frame")}", false, Modifier.weight(1f).height(24.dp)) {
                val a = ed.frames(); if (a != null && a.size > 1) { val l = a.toMutableList(); l.removeAt(ed.fr); ed.commitFrames(l, min(ed.fr, l.size - 1)) } }
            Btn("Morph", false, Modifier.weight(1f).height(24.dp), Pal.green) {
                val a = ed.frames(); if (a != null && a.size > 2) { val n = a.size; val l = a.toMutableList()
                    for (k in 1 until n - 1) { val x = k / (n - 1f); l[k] = FloatArray(WN) { i -> a[0][i] * (1f - x) + a[n - 1][i] * x } }
                    ed.commitFrames(l, ed.fr) } }
        }
        Text(L("Morph: кадры между первым и последним заменяются плавным переходом", "Morph: frames between the first and the last are replaced by a smooth crossfade"), fontSize = 8.sp, color = Pal.dim)
        // форма волны
        Text(L("Форма волны (рисуйте пальцем)", "Waveform (draw with your finger)"), fontSize = 9.sp, color = Pal.dim)
        val tickW = ed.tick
        Canvas(Modifier.fillMaxWidth().height(110.dp).background(Pal.panel2).pointerInput(slot) {
            var last = -1; var lv = 0f
            fun put(p: Offset) {
                val i = (p.x / size.width * WN).toInt().coerceIn(0, WN - 1); val v = (1f - 2f * p.y / size.height).coerceIn(-1f, 1f)
                if (last < 0) { ed.wave[i] = v } else { val a = min(last, i); val b = max(last, i); for (k in a..b) { val x = if (b == a) 1f else (k - last).toFloat() / (i - last).toFloat(); ed.wave[k] = lv + (v - lv) * x.coerceIn(0f, 1f) } }
                last = i; lv = v; ed.tick++; ed.send()
            }
            detectDragGestures(onDragStart = { ed.snapshot(); last = -1; put(it) }, onDragEnd = { ed.finish() }, onDragCancel = { ed.finish() }) { ch, _ -> ch.consume(); put(ch.position) }
        }) {
            tickW.let { }
            val w = size.width; val h = size.height
            drawLine(Pal.dim, Offset(0f, h / 2), Offset(w, h / 2), 1f)
            val p = Path(); val n = 512
            for (i in 0..n) { val v = ed.wave[(i * (WN - 1) / n)]; val x = w * i / n; val y = h / 2 - v.coerceIn(-1f, 1f) * (h / 2 - 3f); if (i == 0) p.moveTo(x, y) else p.lineTo(x, y) }
            drawPath(p, Pal.orange, style = Stroke(2f))
        }
        // спектр
        Text(L("Гармоники 1–64 (тяните столбцы)", "Harmonics 1–64 (drag the bars)"), fontSize = 9.sp, color = Pal.dim)
        val ha = remember { FloatArray(HARM + 1) }; val hb = remember { FloatArray(HARM + 1) }; var refMag by remember { mutableFloatStateOf(1f) }
        val dispMag = remember(tickW) { val m = FloatArray(HARM + 1); val a = FloatArray(HARM + 1); val b = FloatArray(HARM + 1); ed.harmonics(a, b); for (h in 1..HARM) m[h] = hypot(a[h], b[h]); m }
        Canvas(Modifier.fillMaxWidth().height(80.dp).background(Pal.panel2).pointerInput(slot) {
            var last = -1
            fun put(p: Offset) {
                val h = (p.x / size.width * HARM).toInt().coerceIn(0, HARM - 1) + 1; val y = (1f - p.y / size.height).coerceIn(0f, 1f); val mag = refMag * y * y
                val a = min(last.takeIf { it > 0 } ?: h, h); val b = max(last.takeIf { it > 0 } ?: h, h)
                for (k in a..b) ed.setHarm(k, mag, ha, hb)
                last = h; ed.tick++; ed.send()
            }
            detectDragGestures(onDragStart = { ed.snapshot(); ed.harmonics(ha, hb); var mx = 0.05f; for (h in 1..HARM) mx = max(mx, hypot(ha[h], hb[h])); refMag = mx; last = -1; put(it) }, onDragEnd = { ed.finish() }, onDragCancel = { ed.finish() }) { ch, _ -> ch.consume(); put(ch.position) }
        }) {
            val w = size.width; val h = size.height; var mx = 0.05f; for (k in 1..HARM) mx = max(mx, dispMag[k]); val ref = if (dispMag.isNotEmpty()) mx else 1f
            val bw = w / HARM
            for (k in 1..HARM) { val v = sqrt((dispMag[k] / ref).coerceIn(0f, 1f)) * (h - 3f); drawRect(Pal.green, Offset((k - 1) * bw + 0.5f, h - v), Size(max(1f, bw - 1f), v)) }
        }
        // инструменты
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            for ((i, n) in listOf("Sine", "Tri", "Saw", "Square").withIndex()) Btn(n, false, Modifier.weight(1f).height(24.dp)) { ed.apply { shape(i, it) } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Btn("Smooth", false, Modifier.weight(1f).height(24.dp)) { ed.apply { w -> val c = w.copyOf(); for (i in 0 until WN) w[i] = (c[(i + WN - 1) % WN] + 2f * c[i] + c[(i + 1) % WN]) / 4f } }
            Btn("Invert", false, Modifier.weight(1f).height(24.dp)) { ed.apply { w -> for (i in 0 until WN) w[i] = -w[i] } }
            Btn("Mirror", false, Modifier.weight(1f).height(24.dp)) { ed.apply { w -> w.reverse() } }
            Btn("No DC", false, Modifier.weight(1f).height(24.dp)) { ed.apply { w -> val m = w.average().toFloat(); for (i in 0 until WN) w[i] -= m } }
            Btn("Undo", false, Modifier.weight(1f).height(24.dp), Pal.yellow) { ed.undoOne() }
        }
        Text(L("Правка кадра применяется сразу, звук играет с новой таблицей. Каждый кадр нормируется по пику.", "Edits are applied live. Every frame is peak-normalised."), fontSize = 8.sp, color = Pal.dim)
    }
}
