package com.minidaw.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.*

private val US = java.util.Locale.US
private val MOD_NAMES = listOf("Dist", "OTT", "Mod", "Delay", "Reverb", "EQ")
private val MOD_TYPE = intArrayOf(3, 17, -1, 8, 9, 2)      // тип обычного эффекта, чьи названия/форматы используются для ручек
private val MOD_PARAMS = intArrayOf(5, 8, 6, 5, 4, 6)
private val MOD_PNAMES = listOf(
    listOf("Drive", "Type", "Tone", "Output", "Mix"), listOf("Depth", "Time", "In", "Out", "Upward", "Downward", "Low gain", "High gain"),
    listOf("Mode", "Rate", "Depth", "Feedback", "Center", "Mix"), listOf("Time", "Feedback", "Tone", "PingPong", "Mix"),
    listOf("Size", "Damp", "Width", "Mix"), listOf("Low", "Mid", "Mid Freq", "Mid Q", "High", "Low Cut"))
private val DIST_TYPES = listOf("Tube", "Tape", "Fold", "Crush")
private val MOD_MODES = listOf("Chorus", "Flanger", "Phaser")
private val FX_LFO_SHAPES = listOf("Sine", "Tri", "Saw", "Square", "S&H")
private val FX_LFO_DIV = listOf("1/16", "1/8", "1/4", "1/2", "1 bar", "2 bars", "4 bars", "8 bars", "16 bars")
private val FX_SRC = listOf("Off", "LFO 1", "LFO 2", "Env")
private val FX_SRC_COL = listOf(Color.Gray, MOD_COLORS[0], MOD_COLORS[1], MOD_COLORS[2])
private val MOD_ACC = listOf(Color(0xFFFF8A4D), Color(0xFFFFD84D), Color(0xFF7CD8FF), Color(0xFF9CFF7C), Color(0xFFB38CFF), Color(0xFFFF6BC5))

/** Цель матрицы: код = 1 + модуль*8 + параметр. */
private val DST_CODES: List<Int> = listOf(0) + (0 until 6).flatMap { m -> (0 until MOD_PARAMS[m]).map { 1 + m * 8 + it } }
private val DST_NAMES: List<String> = listOf("Off") + (0 until 6).flatMap { m -> (0 until MOD_PARAMS[m]).map { "${MOD_NAMES[m]}: ${MOD_PNAMES[m][it]}" } }

private fun pctTxt(v: Float) = String.format(US, "%.0f%%", v * 100f)
private fun pctEdit(v: Float, set: (Float) -> Unit) = NumEdit(v * 100f, 0f, 100f, "%", 0, 5f, 1f) { x -> set(x / 100f) }
private fun lfoHz(v: Float) = 0.05f * 400f.pow(v.coerceIn(0f, 1f))
private fun envAtkMs(v: Float) = 1f * 200f.pow(v.coerceIn(0f, 1f))
private fun envRelMs(v: Float) = 20f * 75f.pow(v.coerceIn(0f, 1f))

/**
 * Стойка из 6 модулей (Dist, OTT, Mod, Delay, Reverb, EQ) с изменяемым порядком, двумя LFO, Env Follower и матрицей на 8 строк.
 * [e] - копия ext-массива (136 значений), [set] пишет значение по ext-индексу. Одна и та же стойка используется в эффекте дорожки Multi-FX и во вкладке FX синтезатора Wavetable.
 */
@Composable
fun FxRack(ui: UiState, e: FloatArray, set: (Int, Float) -> Unit, modifier: Modifier = Modifier) {
    var sel by remember { mutableIntStateOf(1) }
    val order = (0 until 6).sortedBy { e[60 + it] }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // цепочка
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
            for ((oi, m) in order.withIndex()) {
                val on = e[m * 10] > 0.5f; val col = MOD_ACC[m]
                Column(Modifier.weight(1f).background(if (sel == m) Pal.panel2 else Pal.bg, RoundedCornerShape(3.dp)).border(1.dp, if (sel == m) col else Pal.line, RoundedCornerShape(3.dp))
                    .clickable { sel = m }.padding(vertical = 3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(8.dp).background(if (on) col else Pal.dim.copy(alpha = 0.4f), androidx.compose.foundation.shape.CircleShape))
                    Text(MOD_NAMES[m], fontSize = 9.sp, color = if (on) Pal.text else Pal.dim, maxLines = 1)
                }
                if (oi < 5) Text("›", color = Pal.dim, fontSize = 11.sp)
            }
        }
        val oi = order.indexOf(sel); val col = MOD_ACC[sel]
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
            Btn(if (e[sel * 10] > 0.5f) "ON" else "OFF", e[sel * 10] > 0.5f, Modifier.width(48.dp).height(26.dp), col) { set(sel * 10, if (e[sel * 10] > 0.5f) 0f else 1f) }
            Btn("◀", false, Modifier.width(34.dp).height(26.dp)) { if (oi > 0) { val o = order[oi - 1]; val a = e[60 + sel]; set(60 + sel, e[60 + o]); set(60 + o, a) } }
            Btn("▶", false, Modifier.width(34.dp).height(26.dp)) { if (oi < 5) { val o = order[oi + 1]; val a = e[60 + sel]; set(60 + sel, e[60 + o]); set(60 + o, a) } }
            Text(L("позиция ${oi + 1}/6", "position ${oi + 1}/6"), fontSize = 9.sp, color = Pal.dim)
            Spacer(Modifier.weight(1f))
            Knob("Mix", e[124], pctTxt(e[124]), Pal.yellow, { set(124, it) }, default = 1f, edit = pctEdit(e[124]) { set(124, it) }, knob = 40.dp)
            val od = (e[125] - 0.5f) * 24f
            Knob("Out", e[125], String.format(US, "%+.1f dB", od), Pal.yellow, { set(125, it) }, default = 0.5f, bipolar = true, edit = NumEdit(od, -12f, 12f, "dB", 1, 1f, 0.1f) { v -> set(125, v / 24f + 0.5f) }, knob = 40.dp)
        }
        // параметры выбранного модуля
        val n = MOD_PARAMS[sel]; val names = MOD_PNAMES[sel]; val ty = MOD_TYPE[sel]
        if (sel == 1) Canvas(Modifier.fillMaxWidth().height(40.dp).background(Pal.bg, RoundedCornerShape(2.dp))) {
            val w = size.width; val h = size.height; val bw = w / 3f; val mid = h / 2f
            drawLine(Pal.panel2, Offset(0f, mid), Offset(w, mid), 1f)
            for (b in 0 until 3) { val g = e[128 + b].coerceIn(-24f, 24f); val len = h / 2f * abs(g) / 24f
                drawRect(if (g < 0f) Pal.red else Pal.green, Offset(bw * b + 8.dp.toPx(), if (g < 0f) mid else mid - len), androidx.compose.ui.geometry.Size(bw - 16.dp.toPx(), len)) }
        }
        if (sel == 0) Chooser(DIST_TYPES, (e[2].coerceIn(0f, 0.999f) * 4f).toInt(), { set(2, (it + 0.5f) / 4f) }, Modifier.fillMaxWidth())
        if (sel == 2) Chooser(MOD_MODES, (e[21].coerceIn(0f, 0.999f) * 3f).toInt(), { set(21, (it + 0.5f) / 3f) }, Modifier.fillMaxWidth())
        val shown = (0 until n).filter { !(sel == 0 && it == 1) && !(sel == 2 && it == 0) }
        val mods = (0 until 8).map { s -> Triple(e[100 + s * 3].toInt(), e[101 + s * 3].toInt(), e[102 + s * 3]) }
        for (rowIdx in shown.chunked(4)) Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            for (i in rowIdx) {
                val id = sel * 10 + 1 + i; val v = e[id]; val s = { x: Float -> set(id, x) }
                val code = 1 + sel * 8 + i
                val arcs = mods.filter { it.first in 1..3 && it.second == code }.map { FX_SRC_COL[it.first] to it.third }
                val text: String; val edit: NumEdit
                if (ty >= 0) { text = fxText(ty, i, v); edit = fxEdit(ty, i, v, s) } else { text = if (i == 1) String.format(US, "%.2f Hz", lfoHz(v)) else pctTxt(v); edit = pctEdit(v, s) }
                Knob(names[i], v, text, col, s, default = null, edit = edit, mods = arcs)
            }
        }
        // LFO 1/2 и Env Follower
        Text("LFO / ENV", fontSize = 9.sp, color = Pal.dim)
        for (k in 0 until 2) {
            val q = 70 + k * 6; val sync = e[q + 2] > 0.5f; val lv = e[132 + k]
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).background(FX_SRC_COL[k + 1], androidx.compose.foundation.shape.CircleShape))
                Chooser(FX_LFO_SHAPES, e[q + 1].toInt().coerceIn(0, 4), { set(q + 1, it.toFloat()) }, Modifier.width(76.dp))
                Btn("Sync", sync, Modifier.width(48.dp).height(26.dp), Pal.green) { set(q + 2, if (sync) 0f else 1f) }
                if (sync) Chooser(FX_LFO_DIV, e[q + 3].toInt().coerceIn(0, 8), { set(q + 3, it.toFloat()) }, Modifier.weight(1f))
                else Knob("Rate", e[q], String.format(US, "%.2f Hz", lfoHz(e[q])), FX_SRC_COL[k + 1], { set(q, it) }, default = 0.4f,
                    edit = NumEdit(lfoHz(e[q]), 0.05f, 20f, "Hz", 2, 0.5f, 0.05f) { x -> set(q, (ln(x / 0.05f) / ln(400f)).coerceIn(0f, 1f)) }, knob = 36.dp)
                Canvas(Modifier.width(30.dp).height(10.dp).background(Pal.bg)) { val c = (lv.coerceIn(-1f, 1f) * 0.5f + 0.5f) * size.width; drawRect(FX_SRC_COL[k + 1], Offset(c - 2f, 0f), androidx.compose.ui.geometry.Size(4f, size.height)) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(FX_SRC_COL[3], androidx.compose.foundation.shape.CircleShape))
            Knob("Attack", e[90], String.format(US, "%.0f ms", envAtkMs(e[90])), FX_SRC_COL[3], { set(90, it) }, default = 0.2f,
                edit = NumEdit(envAtkMs(e[90]), 1f, 200f, "ms", 0, 10f, 1f) { x -> set(90, (ln(x / 1f) / ln(200f)).coerceIn(0f, 1f)) }, knob = 36.dp)
            Knob("Release", e[91], String.format(US, "%.0f ms", envRelMs(e[91])), FX_SRC_COL[3], { set(91, it) }, default = 0.4f,
                edit = NumEdit(envRelMs(e[91]), 20f, 1500f, "ms", 0, 50f, 5f) { x -> set(91, (ln(x / 20f) / ln(75f)).coerceIn(0f, 1f)) }, knob = 36.dp)
            Knob("Gain", e[92], pctTxt(e[92]), FX_SRC_COL[3], { set(92, it) }, default = 0.5f, edit = pctEdit(e[92]) { set(92, it) }, knob = 36.dp)
            Canvas(Modifier.width(40.dp).height(10.dp).background(Pal.bg)) { drawRect(FX_SRC_COL[3], Offset(0f, 0f), androidx.compose.ui.geometry.Size(size.width * e[131].coerceIn(0f, 1f), size.height)) }
        }
        // матрица
        Text(L("Матрица (8 строк): источник → параметр модуля", "Matrix (8 rows): source → module parameter"), fontSize = 9.sp, color = Pal.dim)
        for (s in 0 until 8) {
            val b = 100 + s * 3; val src = e[b].toInt().coerceIn(0, 3); val dstI = DST_CODES.indexOf(e[b + 1].toInt()).coerceAtLeast(0); val amt = e[b + 2]
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).background(FX_SRC_COL[src], androidx.compose.foundation.shape.CircleShape))
                Chooser(FX_SRC, src, { set(b, it.toFloat()) }, Modifier.width(66.dp))
                Chooser(DST_NAMES, dstI, { set(b + 1, DST_CODES[it].toFloat()) }, Modifier.weight(1f))
                Box(Modifier.width(46.dp).height(26.dp).background(Pal.btn, RoundedCornerShape(3.dp)).clickable { mxEdit = s }, contentAlignment = Alignment.Center) {
                    Text(String.format(US, "%+.0f%%", amt * 100f), fontSize = 10.sp, color = if (amt == 0f) Pal.dim else Pal.text)
                }
            }
        }
        val ms = mxEdit
        if (ms != null) { val b = 100 + ms * 3; NumEditDialog(L("Глубина строки ${ms + 1}", "Row ${ms + 1} depth"), NumEdit(e[b + 2] * 100f, -100f, 100f, "%", 0, 10f, 1f, listOf("0" to { 0f }, "+50" to { 50f }, "−50" to { -50f }, "±100" to { -it })) { v -> set(b + 2, v / 100f) }) { mxEdit = null } }
    }
}
private var mxEdit by mutableStateOf<Int?>(null)

/** Эффект дорожки 18: Multi-FX / OTT. */
@Composable
fun MultiFxPanel(ui: UiState, t: TrackUi, slot: Int) {
    val buf = remember(t.id, slot) { FloatArray(136) }
    ui.tick; Native.fxExt(t.id, slot, buf)
    FxRack(ui, buf.copyOf(), { i, v -> ui.setFxExt(t, slot, i, v) })
}

/** Вкладка FX синтезатора Wavetable: та же стойка внутри голоса (после сведения голосов, до дорожечных эффектов). */
@Composable
fun WtFxTab(ui: UiState, t: TrackUi) {
    val big = remember(t.id) { FloatArray(Wt.N) }
    ui.tick; Native.instExt(t.id, big)
    val e = FloatArray(136) { big[Wt.FXR + it] }
    FxRack(ui, e, { i, v -> ui.setExt(t, Wt.FXR + i, v) })
}

/** MSEG: до 8 точек, тяните точку (по X и Y), ромбик на сегменте задаёт натяжение; тап по пустому месту добавляет точку, двойной тап по точке удаляет. */
@Composable
fun MsegEditor(ui: UiState, t: TrackUi, k: Int) {
    val base = Wt.MSEG + k * 25
    val cur by rememberUpdatedState(t); val u by rememberUpdatedState(ui)
    fun readPts(tt: TrackUi): MutableList<FloatArray> { val n = tt.wtX[base].toInt().coerceIn(2, 8); return MutableList(n) { i -> floatArrayOf(tt.wtX[base + 1 + i * 3], tt.wtX[base + 2 + i * 3], tt.wtX[base + 3 + i * 3]) } }
    fun writeAll(p: List<FloatArray>) { u.setExt(cur, base, p.size.toFloat()); for (i in p.indices) for (j in 0 until 3) u.setExt(cur, base + 1 + i * 3 + j, p[i][j]) }
    fun curve(p: FloatArray, q: FloatArray, uu: Float): Float { val w = if (p[2] == 0f) uu else uu.pow(4f.pow(p[2])); return p[1] + (q[1] - p[1]) * w }
    var drag by remember(k) { mutableStateOf<Pair<Int, Int>?>(null) }    // (kind 0 точка / 1 натяжение, индекс)
    Canvas(Modifier.fillMaxWidth().height(110.dp).background(Pal.bg, RoundedCornerShape(3.dp))
        .pointerInput(k) {
            detectTapGestures(
                onDoubleTap = { o -> val p = readPts(cur); val w = size.width.toFloat(); val h = size.height.toFloat()
                    val i = p.indices.minByOrNull { hypot(p[it][0] * w - o.x, (0.5f - p[it][1] * 0.5f) * h - o.y) } ?: return@detectTapGestures
                    if (hypot(p[i][0] * w - o.x, (0.5f - p[i][1] * 0.5f) * h - o.y) < 28.dp.toPx() && i in 1 until p.size - 1) { p.removeAt(i); writeAll(p) } },
                onTap = { o -> val p = readPts(cur); val w = size.width.toFloat(); val h = size.height.toFloat()
                    if (p.size < 8 && p.none { hypot(it[0] * w - o.x, (0.5f - it[1] * 0.5f) * h - o.y) < 28.dp.toPx() }) {
                        val x = (o.x / w).coerceIn(0.02f, 0.98f); val y = (1f - 2f * o.y / h).coerceIn(-1f, 1f)
                        p.add(floatArrayOf(x, y, 0f)); p.sortBy { it[0] }; writeAll(p) } })
        }
        .pointerInput(k) {
            detectDragGestures(onDragStart = { o ->
                val p = readPts(cur); val w = size.width.toFloat(); val h = size.height.toFloat(); drag = null
                var best = 28.dp.toPx(); var found: Pair<Int, Int>? = null
                for (i in 0 until p.size - 1) { val hx = (p[i][0] + p[i + 1][0]) * 0.5f * w; val hy = (0.5f - curve(p[i], p[i + 1], 0.5f) * 0.5f) * h; val d = hypot(hx - o.x, hy - o.y); if (d < best * 0.8f) { best = d * 1.25f; found = 1 to i } }
                for (i in p.indices) { val d = hypot(p[i][0] * w - o.x, (0.5f - p[i][1] * 0.5f) * h - o.y); if (d < best) { best = d; found = 0 to i } }
                drag = found
            }, onDragEnd = { drag = null }, onDragCancel = { drag = null }) { ch, _ ->
                ch.consume(); val d = drag ?: return@detectDragGestures; val p = readPts(cur); val w = size.width.toFloat(); val h = size.height.toFloat(); val o = ch.position
                if (d.first == 0) {
                    val i = d.second; val y = (1f - 2f * o.y / h).coerceIn(-1f, 1f)
                    val x = if (i == 0) 0f else if (i == p.size - 1) 1f else (o.x / w).coerceIn(p[i - 1][0] + 0.01f, p[i + 1][0] - 0.01f)
                    u.setExt(cur, base + 1 + i * 3, x); u.setExt(cur, base + 2 + i * 3, y)
                } else {
                    val i = d.second; val a = p[i]; val b = p[i + 1]; val yv = (1f - 2f * o.y / h); val span = b[1] - a[1]
                    if (abs(span) > 0.02f) { val wv = ((yv - a[1]) / span).coerceIn(0.03f, 0.97f); val tn = (ln(ln(wv) / ln(0.5f)) / ln(4f)).coerceIn(-1f, 1f); u.setExt(cur, base + 3 + i * 3, tn) }
                }
            }
        }) {
        val x = t.wtX; val n = x[base].toInt().coerceIn(2, 8); val p = List(n) { i -> floatArrayOf(x[base + 1 + i * 3], x[base + 2 + i * 3], x[base + 3 + i * 3]) }
        val w = size.width; val h = size.height
        drawLine(Pal.panel2, Offset(0f, h / 2), Offset(w, h / 2), 1f)
        val path = Path(); var first = true
        for (i in 0 until n - 1) for (s in 0..24) { val uu = s / 24f; val xx = (p[i][0] + (p[i + 1][0] - p[i][0]) * uu) * w; val yy = (0.5f - curve(p[i], p[i + 1], uu) * 0.5f) * h; if (first) { path.moveTo(xx, yy); first = false } else path.lineTo(xx, yy) }
        drawPath(path, Pal.green, style = Stroke(2.dp.toPx()))
        for (i in 0 until n - 1) { val hx = (p[i][0] + p[i + 1][0]) * 0.5f * w; val hy = (0.5f - curve(p[i], p[i + 1], 0.5f) * 0.5f) * h; val r = 4.dp.toPx()
            val dm = Path().apply { moveTo(hx, hy - r); lineTo(hx + r, hy); lineTo(hx, hy + r); lineTo(hx - r, hy); close() }; drawPath(dm, Pal.orange.copy(alpha = if (drag == (1 to i)) 1f else 0.7f)) }
        for (i in 0 until n) drawCircle(if (drag == (0 to i)) Pal.orange else Pal.text, 5.dp.toPx(), Offset(p[i][0] * w, (0.5f - p[i][1] * 0.5f) * h))
    }
    Text(L("тяните точки; ◆ — натяжение; тап — добавить точку; двойной тап по точке — удалить", "drag points; ◆ = tension; tap = add point; double-tap a point = delete"), fontSize = 8.sp, color = Pal.dim)
}
