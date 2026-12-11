package com.minidaw.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.*

/** Цвета слотов модуляторов M1..M4: дуга вокруг ручки и подсветка привязки. */
val MOD_COLORS = listOf(Color(0xFFFFB000), Color(0xFFFF4FD8), Color(0xFF7CFF4F), Color(0xFFB38CFF))
/** Источники матрицы Wavetable 1..6 (LFO1-4, Env2, Env3) - те же цвета для LFO, отдельные для огибающих. */
val WT_SRC_COLORS = listOf(Color.Gray, MOD_COLORS[0], MOD_COLORS[1], MOD_COLORS[2], MOD_COLORS[3], Color(0xFF4FC3FF), Color(0xFFFF6B6B))
private val WT_SRC_NAMES = listOf("", "LFO 1", "LFO 2", "LFO 3", "LFO 4", "ENV 2", "ENV 3")

// ------------------------------------------------------------------ маршруты модуляции (общие 4 модулятора дорожки -> параметр)
/** Индекс маршрута (0..7) для источника src и цели (tgt 6 = параметр FX slot/param, 7 = параметр инструмента, 1..5 = Volume/Pan/SendA/SendB/StripCut) или -1. */
fun UiState.routeOf(t: TrackUi, src: Int, tgt: Int, slot: Int, param: Int): Int {
    val c = t.cfg
    for (r in 0 until 8) {
        val q = 132 + r * 5
        if (c[q + 1].toInt() == tgt && c[q].toInt() == src && (tgt < 6 || (c[q + 3].toInt() == param && (tgt != 6 || c[q + 2].toInt() == slot)))) return r
    }
    return -1
}
fun UiState.routeDepth(t: TrackUi, src: Int, tgt: Int, slot: Int, param: Int): Float { val r = routeOf(t, src, tgt, slot, param); return if (r < 0) 0f else t.cfg[132 + r * 5 + 4] }
/** Все модуляторы, действующие на параметр: пары (цвет, глубина) для дуг вокруг ручки. */
fun UiState.modsOn(t: TrackUi, tgt: Int, slot: Int, param: Int, scale: Float = 1f): List<Pair<Color, Float>> {
    val c = t.cfg; val out = ArrayList<Pair<Color, Float>>()
    for (r in 0 until 8) {
        val q = 132 + r * 5
        if (c[q + 1].toInt() == tgt && (tgt < 6 || (c[q + 3].toInt() == param && (tgt != 6 || c[q + 2].toInt() == slot)))) out.add(MOD_COLORS[c[q].toInt() and 3] to c[q + 4] * scale)
    }
    return out
}
/** Задаёт глубину модуляции; |depth| < 1 % убирает маршрут. */
fun UiState.bindRoute(t: TrackUi, src: Int, tgt: Int, slot: Int, param: Int, depth: Float) {
    var r = routeOf(t, src, tgt, slot, param)
    if (abs(depth) < 0.01f) { if (r >= 0) clearRoute(t, r); return }
    if (r < 0) r = (0 until 8).firstOrNull { t.cfg[132 + it * 5 + 1].toInt() == 0 } ?: run { message = L("Все 8 маршрутов заняты", "All 8 routes are used"); return }
    setRoute(t, r, src, tgt, if (tgt == 6) slot else 0, param, depth.coerceIn(-1f, 1f))
}

// ------------------------------------------------------------------ ручка
/** Поворотная ручка: тяните вверх/вниз, двойной тап - значение по умолчанию, долгое нажатие или тап по числу - ввод цифрами.
 *  mods - дуги модуляции (цвет, глубина) вокруг ручки; bindColor != null включает режим привязки: касание и протяжка вверх/вниз задают глубину, тап - ±50 % или убрать. */
@Composable
fun Knob(label: String, value: Float, text: String, color: Color, onChange: (Float) -> Unit, modifier: Modifier = Modifier,
         default: Float? = null, bipolar: Boolean = false, edit: NumEdit? = null, mods: List<Pair<Color, Float>> = emptyList(),
         bindColor: Color? = null, bindDepth: Float = 0f, onBind: ((Float) -> Unit)? = null, knob: Dp = 50.dp) {
    var open by remember { mutableStateOf(false) }
    val ed = edit ?: NumEdit(value * 100f, 0f, 100f, "%", 0, 5f, 1f) { x -> onChange(x / 100f) }   // у каждой ручки есть ручной ввод (запасной - в процентах шкалы)
    if (open) NumEditDialog(label, ed) { open = false }
    val v by rememberUpdatedState(value); val chg by rememberUpdatedState(onChange); val bnd by rememberUpdatedState(onBind); val bd by rememberUpdatedState(bindDepth)
    val binding = bindColor != null
    Column(modifier.width(knob + 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.size(knob)
            .pointerInput(binding) {
                detectTapGestures(
                    onDoubleTap = { if (!binding && default != null) chg(default) },
                    onLongPress = { if (!binding) open = true },
                    onTap = { if (binding) bnd?.invoke(if (abs(bd) < 0.01f) 0.5f else 0f) })
            }
            .pointerInput(binding) {
                var cur = 0f
                detectVerticalDragGestures(onDragStart = { cur = if (binding) bd else v }) { ch, dy ->
                    ch.consume()
                    cur = (cur - dy / 150.dp.toPx()).coerceIn(if (binding) -1f else 0f, 1f)
                    if (binding) bnd?.invoke(cur) else chg(cur)
                }
            }) {
            val s = size.minDimension; val sw = 3.5f.dp.toPx(); val r = s / 2f - 6.dp.toPx(); val c = Offset(s / 2f, s / 2f)
            val tl = Offset(c.x - r, c.y - r); val sz = Size(2f * r, 2f * r); val vv = value.coerceIn(0f, 1f)
            // чёрный корпус с тенью и ободком
            drawCircle(Color(0x66000000), r - sw * 0.2f, Offset(c.x, c.y + 1.5f.dp.toPx()))
            drawCircle(Color(0xFF16181D), r - sw * 0.9f, c)
            drawCircle(Color(0xFF2B2F38), r - sw * 0.9f, c, style = Stroke(1.dp.toPx()))
            // серая подложка 270° и яркая шкала значения
            drawArc(Color(0xFF5C6370), 135f, 270f, false, tl, sz, style = Stroke(sw, cap = StrokeCap.Round))
            if (bipolar) drawArc(color, 270f, 270f * (vv - 0.5f), false, tl, sz, style = Stroke(sw, cap = StrokeCap.Round))
            else if (vv > 0.004f) drawArc(color, 135f, 270f * vv, false, tl, sz, style = Stroke(sw, cap = StrokeCap.Round))
            for ((mc, d) in mods) {
                val lo = (vv - abs(d)).coerceIn(0f, 1f); val hi = (vv + abs(d)).coerceIn(0f, 1f); val rr = r + 4.dp.toPx()
                drawArc(mc, 135f + 270f * lo, max(2f, 270f * (hi - lo)), false, Offset(c.x - rr, c.y - rr), Size(2f * rr, 2f * rr), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
            }
            if (bindColor != null) drawCircle(bindColor.copy(alpha = 0.9f), r + 6.dp.toPx(), c, style = Stroke(1.5f.dp.toPx()))
            val a = Math.toRadians((135f + 270f * vv).toDouble())
            drawLine(color, Offset(c.x + (cos(a) * r * 0.30f).toFloat(), c.y + (sin(a) * r * 0.30f).toFloat()), Offset(c.x + (cos(a) * r * 0.78f).toFloat(), c.y + (sin(a) * r * 0.78f).toFloat()), 2.dp.toPx(), cap = StrokeCap.Round)
        }
        Box(Modifier.padding(top = 1.dp).background(Color(0xFF0E1014), RoundedCornerShape(3.dp)).border(1.dp, Color(0xFF2B2F38), RoundedCornerShape(3.dp)).clickable { open = true }.padding(horizontal = 3.dp, vertical = 1.dp), contentAlignment = Alignment.Center) {
            Text(text, fontSize = 9.sp, color = Color(0xFFE6E6E6), maxLines = 1)
        }
        Text(label, fontSize = 8.sp, color = Pal.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun KnobRows(n: Int, cols: Int, knob: @Composable (Int) -> Unit) {
    for (r in 0 until (n + cols - 1) / cols) Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) { for (k in 0 until cols) { val i = r * cols + k; if (i < n) knob(i) } }
}

@Composable
fun DeviceCardPublic(title: String, accent: Color, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = DeviceCard(title, accent, modifier, content = content)

@Composable
private fun DeviceCard(title: String, accent: Color, modifier: Modifier = Modifier, header: @Composable RowScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.background(Pal.panel, RoundedCornerShape(3.dp)).border(1.dp, Pal.line, RoundedCornerShape(3.dp)).padding(5.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(Modifier.width(3.dp).height(14.dp).background(accent))
            Text(title, color = accent, fontSize = 11.sp, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
            header()
        }
        content()
    }
}

// ------------------------------------------------------------------ форматирование параметров эффектов
private class PMap(val lo: Float, val hi: Float, val unit: String, val dec: Int, val exp: Boolean = false)
private fun pmap(type: Int, i: Int): PMap? = when (type) {
    0 -> if (i == 0) PMap(25f, 18000f, "Hz", 0, true) else null
    1 -> when (i) { 0 -> PMap(-60f, 0f, "dB", 1); 2 -> PMap(0.1f, 100f, "ms", 1, true); 3 -> PMap(10f, 1000f, "ms", 0, true); 4 -> PMap(0f, 24f, "dB", 1); else -> null }
    2 -> when (i) { 0, 1, 4 -> PMap(-15f, 15f, "dB", 1); 2 -> PMap(200f, 8000f, "Hz", 0, true); 5 -> PMap(20f, 500f, "Hz", 0, true); else -> null }
    17 -> when (i) { 2, 3, 6, 7 -> PMap(-12f, 12f, "dB", 1); else -> null }
    else -> null
}
private fun pmapVal(m: PMap, v: Float) = if (m.exp) m.lo * (m.hi / m.lo).pow(v.coerceIn(0f, 1f)) else m.lo + (m.hi - m.lo) * v
private fun pmapInv(m: PMap, x: Float) = (if (m.exp) ln(x.coerceIn(m.lo, m.hi) / m.lo) / ln(m.hi / m.lo) else (x - m.lo) / (m.hi - m.lo)).coerceIn(0f, 1f)
private val FILTER_MODES = listOf("LP", "HP", "BP", "Notch")
private val DELAY_DIVS = listOf("1/16", "1/8", "1/8.", "1/4", "1/4.", "1/2", "1 bar")

internal fun fxText(type: Int, i: Int, v: Float): String {
    val us = java.util.Locale.US
    if (type == 0 && i == 2) return FILTER_MODES[min(3, (v * 4f).toInt())]
    if (type == 1 && i == 1) return String.format(us, "%.1f:1", 1f + v * v * 19f)
    if (type == 8 && i == 0) return DELAY_DIVS[min(6, (v * 7f).toInt())]
    val m = pmap(type, i)
    if (m != null) { val x = pmapVal(m, v); return if (m.unit == "Hz" && x >= 1000f) String.format(us, "%.2fk", x / 1000f) else String.format(us, "%.${m.dec}f", x) + (if (m.unit == "Hz") "" else " ${m.unit}") }
    return String.format(us, "%.0f%%", v * 100f)
}
internal fun fxEdit(type: Int, i: Int, v: Float, set: (Float) -> Unit): NumEdit {
    if (type == 1 && i == 1) { val r = 1f + v * v * 19f; return NumEdit(r, 1f, 20f, ":1", 1, 1f, 0.1f) { x -> set(sqrt(((x - 1f) / 19f).coerceIn(0f, 1f))) } }
    val m = pmap(type, i)
    if (m != null) return NumEdit(pmapVal(m, v), m.lo, m.hi, m.unit, m.dec, (m.hi - m.lo) / 20f, (m.hi - m.lo) / 200f) { x -> set(pmapInv(m, x)) }
    return NumEdit(v * 100f, 0f, 100f, "%", 0, 5f, 1f) { x -> set(x / 100f) }
}

// ------------------------------------------------------------------ интерактивные графики
private fun dbY(db: Float, lo: Float, hi: Float, h: Float) = h * (1f - (db - lo) / (hi - lo))

/** Частотная кривая Filter: тяните точку - X это Cutoff, Y это Resonance. */
@Composable
private fun FilterGraph(ui: UiState, t: TrackUi, slot: Int, p: FloatArray) {
    val cur by rememberUpdatedState(ui); val tt by rememberUpdatedState(t)
    Canvas(Modifier.fillMaxWidth().height(90.dp).background(Pal.bg, RoundedCornerShape(2.dp)).pointerInput(slot) {
        fun set(o: Offset) { cur.setFx(tt, slot, 0, (o.x / size.width).coerceIn(0f, 1f)); cur.setFx(tt, slot, 1, (1f - o.y / size.height).coerceIn(0f, 1f)) }
        detectDragGestures(onDragStart = { set(it) }) { ch, _ -> ch.consume(); set(ch.position) }
    }) {
        val w = size.width; val h = size.height
        val cut = 25f * 720f.pow(p[0].coerceIn(0f, 1f)); val q = 0.6f + p[1] * p[1] * 14f; val mode = min(3, (p[2] * 4f).toInt())
        drawLine(Pal.panel2, Offset(0f, dbY(0f, -30f, 24f, h)), Offset(w, dbY(0f, -30f, 24f, h)), 1f)
        val path = Path(); val n = 120
        for (i in 0..n) {
            val x01 = i / n.toFloat(); val f = 25f * 720f.pow(x01); val x = f / cut; val re = 1f - x * x; val im = x / q; val den = sqrt(re * re + im * im).coerceAtLeast(1e-4f)
            val mag = when (mode) { 0 -> 1f / den; 1 -> x * x / den; 2 -> (x / q) / den; else -> abs(re) / den }
            val db = (20f * log10(mag.coerceAtLeast(1e-4f))).coerceIn(-30f, 24f); val y = dbY(db, -30f, 24f, h)
            if (i == 0) path.moveTo(0f, y) else path.lineTo(w * x01, y)
        }
        drawPath(path, Pal.yellow, style = Stroke(2.dp.toPx()))
        drawCircle(Pal.text, 6.dp.toPx(), Offset(w * p[0].coerceIn(0f, 1f), h * (1f - p[1].coerceIn(0f, 1f))), style = Stroke(2.dp.toPx()))
    }
}

/** Кривая EQ (приближённая): три точки - Low shelf, Mid peak (X это частота), High shelf; Y это усиление +-15 dB. */
@Composable
private fun EqGraph(ui: UiState, t: TrackUi, slot: Int, p: FloatArray) {
    val cur by rememberUpdatedState(ui); val tt by rememberUpdatedState(t); val pp by rememberUpdatedState(p)
    fun fx01(f: Float) = (ln(f / 20f) / ln(1000f)).coerceIn(0f, 1f)
    Canvas(Modifier.fillMaxWidth().height(90.dp).background(Pal.bg, RoundedCornerShape(2.dp)).pointerInput(slot) {
        var which = 0
        fun set(o: Offset) {
            val g = (1f - o.y / size.height).coerceIn(0f, 1f)
            when (which) { 0 -> cur.setFx(tt, slot, 0, g); 2 -> cur.setFx(tt, slot, 4, g)
                else -> { cur.setFx(tt, slot, 1, g); val f = 20f * 1000f.pow((o.x / size.width).coerceIn(0f, 1f)); cur.setFx(tt, slot, 2, (ln(f.coerceIn(200f, 8000f) / 200f) / ln(40f)).coerceIn(0f, 1f)) } }
        }
        detectDragGestures(onDragStart = { o ->
            val xs = floatArrayOf(fx01(120f) * size.width, fx01(200f * 40f.pow(pp[2])) * size.width, fx01(6000f) * size.width)
            which = xs.indices.minByOrNull { abs(xs[it] - o.x) } ?: 1; set(o)
        }) { ch, _ -> ch.consume(); set(ch.position) }
    }) {
        val w = size.width; val h = size.height
        val gl = (p[0] - 0.5f) * 30f; val gm = (p[1] - 0.5f) * 30f; val gh = (p[4] - 0.5f) * 30f; val fm = 200f * 40f.pow(p[2]); val qm = 0.3f + p[3] * 4f
        drawLine(Pal.panel2, Offset(0f, h / 2f), Offset(w, h / 2f), 1f)
        val path = Path(); val n = 120
        for (i in 0..n) {
            val x01 = i / n.toFloat(); val f = 20f * 1000f.pow(x01)
            val lo = gl / (1f + (f / 120f) * (f / 120f)); val hi = gh * ((f / 6000f) * (f / 6000f)) / (1f + (f / 6000f) * (f / 6000f))
            val sg = 0.7f / qm; val z = ln(f / fm) / ln(2f); val mid = gm * exp(-0.5f * (z / sg) * (z / sg))
            val y = dbY((lo + mid + hi).coerceIn(-15f, 15f), -15f, 15f, h); if (i == 0) path.moveTo(0f, y) else path.lineTo(w * x01, y)
        }
        drawPath(path, Pal.yellow, style = Stroke(2.dp.toPx()))
        val pts = listOf(Offset(w * fx01(120f), dbY(gl.coerceIn(-15f, 15f), -15f, 15f, h)), Offset(w * fx01(fm), dbY(gm.coerceIn(-15f, 15f), -15f, 15f, h)), Offset(w * fx01(6000f), dbY(gh.coerceIn(-15f, 15f), -15f, 15f, h)))
        for (o in pts) drawCircle(Pal.text, 6.dp.toPx(), o, style = Stroke(2.dp.toPx()))
    }
}

/** Компрессор: слева передаточная кривая (тяните: X = Threshold, Y = Ratio), справа бегущая кривая Gain Reduction во времени и столбик GR. */
@Composable
private fun CompGraph(ui: UiState, t: TrackUi, slot: Int, p: FloatArray, isComp: Boolean) {
    val cur by rememberUpdatedState(ui); val tt by rememberUpdatedState(t)
    val hist = remember(t.id, slot) { FloatArray(200) }; val hp = remember(t.id, slot) { IntArray(1) }   // не State: запись в draw-фазе не должна инвалидировать кадр
    Canvas(Modifier.fillMaxWidth().height(96.dp).background(Pal.bg, RoundedCornerShape(2.dp)).pointerInput(slot) {
        val tw = (size.width - 16.dp.toPx()) * 0.4f
        fun set(o: Offset) { if (!isComp || o.x > tw) return; cur.setFx(tt, slot, 0, (o.x / tw).coerceIn(0f, 1f)); cur.setFx(tt, slot, 1, (1f - o.y / size.height).coerceIn(0f, 1f)) }
        detectDragGestures(onDragStart = { set(it) }) { ch, _ -> ch.consume(); set(ch.position) }
    }) {
        ui.tick
        val full = size.width - 16.dp.toPx(); val tw = full * 0.4f; val h = size.height
        val grNow = ui.fxm[slot]
        hp[0] = (hp[0] + 1) % hist.size; hist[hp[0]] = grNow; val head = hp[0]
        if (isComp) {
            val th = -60f + p[0] * 60f; val ratio = 1f + p[1] * p[1] * 19f
            drawLine(Pal.panel2, Offset(0f, h), Offset(tw, 0f), 1f)
            val path = Path(); val n = 40
            for (i in 0..n) {
                val din = -60f + 60f * i / n; val over = din - th
                val gr = if (over > 3f) over * (1f - 1f / ratio) else if (over > -3f) { val k = over + 3f; k * k / 12f * (1f - 1f / ratio) } else 0f
                val y = h * (1f - (din - gr + 60f) / 60f).coerceIn(0f, 1f); val x = tw * i / n
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, Pal.yellow, style = Stroke(2.dp.toPx()))
            drawLine(Pal.red.copy(alpha = 0.6f), Offset(tw * (th + 60f) / 60f, 0f), Offset(tw * (th + 60f) / 60f, h), 1f)
        }
        // бегущая кривая GR: самое свежее справа, шкала 0..24 дБ вниз
        val x0 = tw + 8.dp.toPx(); val gw = full - tw - 8.dp.toPx(); val n = hist.size
        drawLine(Pal.panel2, Offset(x0, 0f), Offset(x0 + gw, 0f), 1f)
        for (k in 1..3) drawLine(Pal.panel2.copy(alpha = 0.5f), Offset(x0, h * k / 4f), Offset(x0 + gw, h * k / 4f), 1f)
        val fill = Path(); fill.moveTo(x0, 0f); val line = Path()
        for (i in 0 until n) {
            val v = hist[(head + 1 + i) % n]; val y = h * (v / 24f).coerceIn(0f, 1f); val x = x0 + gw * i / (n - 1f)
            fill.lineTo(x, y); if (i == 0) line.moveTo(x, y) else line.lineTo(x, y)
        }
        fill.lineTo(x0 + gw, 0f); fill.close()
        drawPath(fill, Pal.red.copy(alpha = 0.25f)); drawPath(line, Pal.red, style = Stroke(1.6.dp.toPx()))
        val gr = (grNow / 24f).coerceIn(0f, 1f)
        drawRect(Pal.panel2, Offset(full + 4.dp.toPx(), 0f), Size(10.dp.toPx(), h)); drawRect(Pal.red, Offset(full + 4.dp.toPx(), 0f), Size(10.dp.toPx(), h * gr))
    }
}

/** OTT: индикаторы усиления трёх полос (вниз - сжатие, вверх - подъём) и ext-ручки: Mid gain, кроссоверы, Dry. */
@Composable
private fun OttPanel(ui: UiState, t: TrackUi, slot: Int) {
    val buf = remember(t.id, slot) { FloatArray(136) }
    Canvas(Modifier.fillMaxWidth().height(64.dp).background(Pal.bg, RoundedCornerShape(2.dp))) {
        ui.tick; Native.fxExt(t.id, slot, buf)
        val w = size.width; val h = size.height; val bw = w / 3f; val mid = h / 2f
        drawLine(Pal.panel2, Offset(0f, mid), Offset(w, mid), 1f)
        for (b in 0 until 3) {
            val g = buf[100 + b].coerceIn(-24f, 24f); val x = bw * b + 8.dp.toPx(); val ww = bw - 16.dp.toPx(); val len = h / 2f * abs(g) / 24f
            drawRect(if (g < 0f) Pal.red else Pal.green, Offset(x, if (g < 0f) mid else mid - len), androidx.compose.ui.geometry.Size(ww, len))
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) { for (n in listOf("LOW", "MID", "HIGH")) Text(n, color = Pal.dim, fontSize = 9.sp) }
    val x = FloatArray(8) { t.cfg[176 + slot * 8 + it] }
    val set = { i: Int, v: Float -> ui.setFxExt(t, slot, i, v) }
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Knob("Mid gain", x[0] * 0.5f + 0.5f, String.format(java.util.Locale.US, "%+.1f dB", x[0] * 12f), Pal.yellow, { set(0, it * 2f - 1f) }, default = 0.5f, bipolar = true, edit = NumEdit(x[0] * 12f, -12f, 12f, "dB", 1, 1f, 0.1f) { v -> set(0, v / 12f) })
        Knob("X-over L", x[1] * 0.5f + 0.5f, String.format(java.util.Locale.US, "%.0f Hz", 88f * 3f.pow(x[1])), Pal.yellow, { set(1, it * 2f - 1f) }, default = 0.5f, bipolar = true, edit = NumEdit(88f * 3f.pow(x[1]), 30f, 260f, "Hz", 0, 10f, 1f) { v -> set(1, (ln(v / 88f) / ln(3f)).coerceIn(-1f, 1f)) })
        Knob("X-over H", x[2] * 0.5f + 0.5f, String.format(java.util.Locale.US, "%.0f Hz", 2500f * 3f.pow(x[2])), Pal.yellow, { set(2, it * 2f - 1f) }, default = 0.5f, bipolar = true, edit = NumEdit(2500f * 3f.pow(x[2]), 830f, 7500f, "Hz", 0, 100f, 10f) { v -> set(2, (ln(v / 2500f) / ln(3f)).coerceIn(-1f, 1f)) })
        Knob("Dry", x[3], String.format(java.util.Locale.US, "%.0f%%", x[3] * 100f), Pal.yellow, { set(3, it) }, default = 0f, edit = NumEdit(x[3] * 100f, 0f, 100f, "%", 0, 5f, 1f) { v -> set(3, v / 100f) })
    }
}

/** Внешний сайдчейн компрессора (ext-параметры FX): источник, Pre/Post, фильтр детектора, Listen, режим детектора. */
@Composable
private fun SidechainPanel(ui: UiState, t: TrackUi, slot: Int) {
    val x = FloatArray(8) { t.cfg[176 + slot * 8 + it] }
    val others = ui.tracks.filter { it.id != t.id }
    val srcIdx = if (x[0] < 1f) 0 else others.indexOfFirst { it.id == x[0].toInt() - 1 } + 1
    val names = listOf(L("Выкл (внутренний)", "Off (internal)")) + others.map { it.name }
    val set = { i: Int, v: Float -> ui.setFxExt(t, slot, i, v) }
    val fHz = 20f * 500f.pow(x[3].coerceIn(0f, 1f)); val q = 0.5f + x[4].coerceIn(0f, 1f) * 7.5f
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("SC", color = Pal.dim, fontSize = 10.sp)
            Chooser(names, srcIdx, { i -> set(0, if (i == 0) 0f else (others[i - 1].id + 1).toFloat()) }, Modifier.weight(1f))
            if (srcIdx > 0) Btn(if (x[1] > 0.5f) "Post" else "Pre", x[1] > 0.5f, Modifier.width(44.dp).height(26.dp), Pal.green) { set(1, if (x[1] > 0.5f) 0f else 1f) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
            Chooser(listOf("SC Off", "LP", "BP", "HP"), x[2].toInt().coerceIn(0, 3), { set(2, it.toFloat()) }, Modifier.width(74.dp))
            Chooser(listOf("Peak", "RMS", "Lookahead"), x[6].toInt().coerceIn(0, 2), { set(6, it.toFloat()) }, Modifier.weight(1f))
            Btn("Listen 🎧", x[5] > 0.5f, Modifier.width(80.dp).height(26.dp), Pal.orange) { set(5, if (x[5] > 0.5f) 0f else 1f) }
        }
        if (x[2] >= 1f) Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            Knob("SC Freq", x[3], hzTextRack(fHz), Pal.yellow, { set(3, it) }, default = 0.5f, edit = NumEdit(fHz, 20f, 10000f, "Hz", 0, 100f, 10f) { h -> set(3, (ln(h / 20f) / ln(500f)).coerceIn(0f, 1f)) })
            Knob("SC Q", x[4], String.format(java.util.Locale.US, "%.1f", q), Pal.yellow, { set(4, it) }, default = 0.1f, edit = NumEdit(q, 0.5f, 8f, "", 1, 0.5f, 0.1f) { v -> set(4, ((v - 0.5f) / 7.5f).coerceIn(0f, 1f)) })
        }
    }
}
private fun hzTextRack(h: Float) = if (h >= 1000f) String.format(java.util.Locale.US, "%.2f kHz", h / 1000f) else String.format(java.util.Locale.US, "%.0f Hz", h)

/** Повторы Delay: амплитуды эхо с учётом Feedback и ping-pong. */
@Composable
private fun DelayGraph(p: FloatArray) {
    Canvas(Modifier.fillMaxWidth().height(60.dp).background(Pal.bg, RoundedCornerShape(2.dp))) {
        val w = size.width; val h = size.height; val fb = p[1] * 0.92f; val pp = p[3] > 0.5f
        for (i in 0 until 8) { val a = fb.pow(i.toFloat()); val x = w * (0.04f + 0.115f * i); val bh = (h - 8f) * 0.5f * a + 2f; val up = !pp || i % 2 == 0
            drawRect(if (up) Pal.yellow else Pal.green, Offset(x, if (up) h / 2f - bh else h / 2f), Size(8.dp.toPx(), bh)) }
        drawLine(Pal.panel2, Offset(0f, h / 2f), Offset(w, h / 2f), 1f)
    }
}

/** Хвост Reverb: длина от Size, срез верха от Damp. */
@Composable
private fun ReverbGraph(p: FloatArray) {
    Canvas(Modifier.fillMaxWidth().height(60.dp).background(Pal.bg, RoundedCornerShape(2.dp))) {
        val w = size.width; val h = size.height; val len = 0.25f + p[0] * 0.75f; val damp = p[1]
        val n = 48
        for (i in 0 until n) { val x01 = i / n.toFloat(); if (x01 > len) break
            val env = exp(-3.2f * x01 / len); val jitter = 0.55f + 0.45f * abs(sin(i * 12.9898f)); val bh = (h - 6f) * env * jitter * (1f - damp * 0.5f * x01)
            drawRect(Pal.green.copy(alpha = 0.85f), Offset(w * x01, h - bh), Size(max(1.5f, w / n - 1f), bh)) }
    }
}

// ------------------------------------------------------------------ карточки устройств
@Composable
private fun FxCard(ui: UiState, t: TrackUi, slot: Int) {
    val c = t.cfg; val type = c[17 + slot].toInt(); val on = c[21 + slot] > 0.5f
    val bindCol = if (ui.modBind >= 0) MOD_COLORS[ui.modBind] else null
    val p = FloatArray(8) { c[41 + slot * 8 + it] }
    DeviceCard(if (type < 0) "FX ${slot + 1}" else Names.fx[type], if (type >= 0 && on) Pal.yellow else Pal.dim, Modifier.width(262.dp), header = {
        Chooser(listOf("— empty —") + Names.fx, type + 1, { ui.setFxType(t, slot, it - 1) }, Modifier.width(104.dp))
        if (type >= 0) Btn("●", on, Modifier.width(30.dp).height(26.dp), Pal.green) { ui.bypassFx(t, slot, !on) }
    }) {
        if (type < 0) { Text(L("Пустой слот: выберите эффект", "Empty slot: pick an effect"), color = Pal.dim, fontSize = 10.sp); return@DeviceCard }
        when (type) { 0 -> FilterGraph(ui, t, slot, p); 2 -> EqGraph(ui, t, slot, p); 1 -> CompGraph(ui, t, slot, p, true); 11 -> CompGraph(ui, t, slot, p, false); 8 -> DelayGraph(p); 9 -> ReverbGraph(p) }
        if (type == 1) SidechainPanel(ui, t, slot)
        if (type == 17) OttPanel(ui, t, slot)
        if (type == 18) MultiFxPanel(ui, t, slot)
        val names = Names.fxParams.getOrNull(type) ?: emptyList()
        KnobRows(names.size, 4) { i ->
            val v = p[i]; val set = { x: Float -> ui.setFx(t, slot, i, x) }
            Knob(names[i], v, fxText(type, i, v), Pal.yellow, set, default = if (type == 2 && i in intArrayOf(0, 1, 4)) 0.5f else null, edit = fxEdit(type, i, v, set),
                mods = ui.modsOn(t, 6, slot, i), bindColor = bindCol, bindDepth = if (ui.modBind >= 0) ui.routeDepth(t, ui.modBind, 6, slot, i) else 0f,
                onBind = { d -> ui.bindRoute(t, ui.modBind, 6, slot, i, d) })
        }
    }
}

@Composable
private fun InstCard(ui: UiState, t: TrackUi) {
    val c = t.cfg; val names = Names.instParams.getOrNull(t.instType) ?: emptyList()
    val bindCol = if (ui.modBind >= 0) MOD_COLORS[ui.modBind] else null
    var full by remember { mutableStateOf(false) }
    if (full) WavetableFull(ui, t) { full = false }
    LaunchedEffect(t.id, t.instType) { if (t.instType == 8) ui.refreshExt(t) }
    val cols = min(8, max(4, (names.size + 1) / 2))
    DeviceCard(Names.inst.getOrElse(t.instType) { "Instrument" }, Pal.orange, Modifier.width((cols * 62 + 14).dp), header = {
        Chooser(Names.inst, t.instType, { ui.setInstType(t, it) }, Modifier.width(112.dp))
        if (t.instType == 7) Btn("Expand ⤢", false, Modifier.width(78.dp).height(26.dp), Pal.green) { full = true }
    }) {
        KnobRows(names.size, cols) { i ->
            val v = c[25 + i]; val set = { x: Float -> ui.setInst(t, i, x) }
            val ps = t.instType == 8
            Knob(names[i], v, if (ps) psText(i, v) else String.format(java.util.Locale.US, "%.2f", v), Pal.orange, set, default = if (ps && i == 1) 0.667f else null,
                edit = if (ps) psEdit(i, v, set) else NumEdit(v * 100f, 0f, 100f, "%", 0, 5f, 1f) { x -> set(x / 100f) },
                mods = ui.modsOn(t, 7, 0, i), bindColor = bindCol, bindDepth = if (ui.modBind >= 0) ui.routeDepth(t, ui.modBind, 7, 0, i) else 0f,
                onBind = { d -> ui.bindRoute(t, ui.modBind, 7, 0, i, d) })
        }
    }
}

/** Громкость, панорама и посылы дорожки - тоже можно модулировать (тремоло, автопан, пампинг посыла). */
@Composable
private fun TrackCard(ui: UiState, t: TrackUi) {
    val c = t.cfg; val bindCol = if (ui.modBind >= 0) MOD_COLORS[ui.modBind] else null
    DeviceCard("TRACK", Pal.green, Modifier.width(262.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            Knob("Volume", c[3], faderDb(c[3]) + " dB", Pal.green, { ui.setTrack(t, Native.T_VOL, it) }, default = 0.85f, edit = volEdit(c[3]) { ui.setTrack(t, Native.T_VOL, it) },
                mods = ui.modsOn(t, 1, 0, 0), bindColor = bindCol, bindDepth = if (ui.modBind >= 0) ui.routeDepth(t, ui.modBind, 1, 0, 0) else 0f, onBind = { d -> ui.bindRoute(t, ui.modBind, 1, 0, 0, d) })
            Knob("Pan", (c[4] + 1f) / 2f, String.format(java.util.Locale.US, "%+.0f", c[4] * 50f), Pal.green, { ui.setTrack(t, Native.T_PAN, it * 2f - 1f) }, default = 0.5f, bipolar = true,
                mods = ui.modsOn(t, 2, 0, 0, 0.5f), bindColor = bindCol, bindDepth = if (ui.modBind >= 0) ui.routeDepth(t, ui.modBind, 2, 0, 0) else 0f, onBind = { d -> ui.bindRoute(t, ui.modBind, 2, 0, 0, d) })
            Knob("Send A", c[5], "${(c[5] * 100f).roundToInt()}%", Pal.green, { ui.setTrack(t, Native.T_SENDA, it) }, default = 0f,
                mods = ui.modsOn(t, 3, 0, 0), bindColor = bindCol, bindDepth = if (ui.modBind >= 0) ui.routeDepth(t, ui.modBind, 3, 0, 0) else 0f, onBind = { d -> ui.bindRoute(t, ui.modBind, 3, 0, 0, d) })
            Knob("Send B", c[6], "${(c[6] * 100f).roundToInt()}%", Pal.green, { ui.setTrack(t, Native.T_SENDB, it) }, default = 0f,
                mods = ui.modsOn(t, 4, 0, 0), bindColor = bindCol, bindDepth = if (ui.modBind >= 0) ui.routeDepth(t, ui.modBind, 4, 0, 0) else 0f, onBind = { d -> ui.bindRoute(t, ui.modBind, 4, 0, 0, d) })
        }
    }
}

// ------------------------------------------------------------------ модуляторы
@Composable
private fun ModCard(ui: UiState, t: TrackUi, slot: Int) {
    val c = t.cfg; val b = 80 + slot * 13; val type = c[b].toInt(); val col = MOD_COLORS[slot]; val binding = ui.modBind == slot
    val cur by rememberUpdatedState(ui); val tt by rememberUpdatedState(t)
    Column(Modifier.width(184.dp).background(Pal.panel, RoundedCornerShape(3.dp)).border(1.dp, if (binding) col else Pal.line, RoundedCornerShape(3.dp)).padding(5.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("M${slot + 1}", color = col, fontSize = 10.sp, modifier = Modifier.width(20.dp))
            Chooser(if (type == 0) listOf("+ Mod") + Names.modType.drop(1) else Names.modType, type, { ui.setMod(t, slot, 0, it.toFloat()) }, Modifier.weight(1f), if (type == 0) Pal.panel else Pal.panel2)
            Btn("→", binding, Modifier.width(34.dp).height(26.dp), col) { if (type == 0) ui.setMod(t, slot, 0, 1f); ui.modBind = if (binding) -1 else slot }
        }
        if (type == 1 || type == 3 || type == 4) Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (type == 1) {
                Canvas(Modifier.weight(1f).height(48.dp).background(Pal.bg, RoundedCornerShape(2.dp))) {
                    ui.tick
                    val w = size.width; val h = size.height; val shape = c[b + 2].toInt(); val path = Path(); val n = 80
                    for (i in 0..n) { val ph = (i / n.toFloat() * 2f) % 1f
                        val y = when (shape) { 0 -> sin(2f * PI.toFloat() * ph); 1 -> 1f - 4f * abs(ph - 0.5f); 2 -> 2f * ph - 1f; 3 -> if (ph < 0.5f) 1f else -1f; 4 -> if ((i / 10) % 2 == 0) 0.6f else -0.3f; else -> sin(2f * PI.toFloat() * ph) * 0.6f }
                        val yy = h / 2f - y * (h / 2f - 3f); if (i == 0) path.moveTo(0f, yy) else path.lineTo(w * i / n, yy) }
                    drawPath(path, col, style = Stroke(1.5f.dp.toPx()))
                    val ly = h / 2f - ui.fxm[4 + slot].coerceIn(-1f, 1f) * (h / 2f - 3f); drawLine(Color.White, Offset(0f, ly), Offset(w, ly), 1f)
                }
            }
            if (type == 1) Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val sync = c[b + 3] > 0.5f; val rate = c[b + 1]
                Knob(if (sync) "Div" else "Rate", rate, if (sync) Names.div[min(7, (rate * 8f).toInt())] else String.format(java.util.Locale.US, "%.2f Hz", 0.05f * 400f.pow(rate)), col, { ui.setMod(t, slot, 1, it) }, knob = 40.dp)
            }
            if (type == 3) Knob("Gain", c[b + 1], String.format(java.util.Locale.US, "%.2f", c[b + 1]), col, { ui.setMod(t, slot, 1, it) }, knob = 40.dp)
            if (type == 4) Knob("Macro", c[b + 4], String.format(java.util.Locale.US, "%.2f", c[b + 4]), col, { ui.setMod(t, slot, 4, it) }, knob = 44.dp, default = 0f)
        }
        if (type == 1) Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Chooser(Names.lfoShape, c[b + 2].toInt(), { ui.setMod(t, slot, 2, it.toFloat()) }, Modifier.weight(1f))
            Btn("Sync", c[b + 3] > 0.5f, Modifier.width(48.dp).height(26.dp), Pal.green) { ui.setMod(t, slot, 3, if (c[b + 3] > 0.5f) 0f else 1f) }
        }
        if (type == 2) Canvas(Modifier.fillMaxWidth().height(48.dp).background(Pal.bg, RoundedCornerShape(2.dp)).pointerInput(slot) {
            fun set(o: Offset) { val k = (o.x / size.width * 8f).toInt().coerceIn(0, 7); cur.setMod(tt, slot, 10 + k, (1f - o.y / size.height).coerceIn(0f, 1f)) }
            detectDragGestures(onDragStart = { set(it) }) { ch, _ -> ch.consume(); set(ch.position) }
        }) {
            val w = size.width; val h = size.height; val bw = w / 8f
            for (k in 0 until 8) { val v = c[b + 5 + k].coerceIn(0.02f, 1f); drawRect(col, Offset(k * bw + 1.5f, h * (1f - v)), Size(bw - 3f, h * v)) }
        }
        if (type != 0) Canvas(Modifier.fillMaxWidth().height(6.dp).background(Pal.bg)) {
            ui.tick
            val w = size.width; val o = ui.fxm[4 + slot].coerceIn(-1f, 1f); val mid = w / 2f
            drawRect(col, Offset(min(mid, mid + o * mid), 0f), Size(abs(o) * mid, size.height))
        }
        if (type == 5 || type == 6) Text(if (type == 5) L("Сила нажатия ноты", "Note velocity") else L("Позиция в клипе 0..1", "Position in clip 0..1"), color = Pal.dim, fontSize = 9.sp)
    }
}

@Composable
private fun ModStrip(ui: UiState, t: TrackUi) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("MODULATORS", color = Pal.green, fontSize = 10.sp)
            if (ui.modBind >= 0) Text(L("Привязка M${ui.modBind + 1}: тяните любую ручку вверх/вниз - глубина; тап по ручке: ±50 % или убрать. →  выход.", "Bind M${ui.modBind + 1}: drag any knob up/down for depth; tap a knob: ±50% or remove. → exits."), color = MOD_COLORS[ui.modBind], fontSize = 9.sp)
            else Text(L("нажмите → у модулятора, затем тяните ручку", "press → on a modulator, then drag a knob"), color = Pal.dim, fontSize = 9.sp)
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { for (slot in 0 until 4) ModCard(ui, t, slot) }
    }
}

/** Горизонтальная стойка: [Инструмент] -> [Track] -> [FX 1] -> [FX 2] -> [FX 3] -> [FX 4], сверху модуляторы. Ручки с цветными дугами модуляции. */
@Composable
fun DeviceRack(ui: UiState, t: TrackUi) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ModStrip(ui, t)
        Text("DEVICE RACK", color = Pal.orange, fontSize = 10.sp)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Top) {
            if (t.isInst) {
                InstCard(ui, t)
                if (t.instType == 8) { Text("+", color = Pal.dim, fontSize = 14.sp, modifier = Modifier.align(Alignment.CenterVertically)); PureSubExtCard(ui, t, null) }
                Text("→", color = Pal.dim, fontSize = 16.sp, modifier = Modifier.align(Alignment.CenterVertically))
            }
            for (slot in 0 until 4) { FxCard(ui, t, slot); Text("→", color = Pal.dim, fontSize = 16.sp, modifier = Modifier.align(Alignment.CenterVertically)) }
            TrackCard(ui, t)
        }
    }
}

// ------------------------------------------------------------------ Wavetable: полноэкранный режим и привязка внутренних модуляторов
@Composable
fun WavetableFull(ui: UiState, t: TrackUi, onClose: () -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        Column(Modifier.fillMaxSize().background(Pal.bg).padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("WAVETABLE", color = Pal.orange, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Btn(L("Закрыть", "Close"), false, Modifier.width(90.dp).height(30.dp)) { ui.wtBind = 0; onClose() }
            }
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) { WavetablePanel(ui, t, full = true) }
        }
    }
}
private fun wtSlotOf(t: TrackUi, src: Int, dst: Int): Int { for (s in 0 until Wt.MTX_SLOTS) { val b = Wt.mtx(s); if (t.wtX[b].roundToInt() == src && t.wtX[b + 1].roundToInt() == dst) return s }; return -1 }
fun wtBindSet(ui: UiState, t: TrackUi, src: Int, dst: Int, depth: Float) {
    var s = wtSlotOf(t, src, dst)
    if (abs(depth) < 0.01f) { if (s >= 0) { val b = Wt.mtx(s); ui.setExt(t, b, 0f); ui.setExt(t, b + 1, 0f); ui.setExt(t, b + 2, 0f) }; return }
    if (s < 0) s = (0 until Wt.MTX_SLOTS).firstOrNull { t.wtX[Wt.mtx(it)].roundToInt() == 0 } ?: run { ui.message = L("Все 24 слота матрицы заняты", "All 24 matrix slots are used"); return }
    val b = Wt.mtx(s); ui.setExt(t, b, src.toFloat()); ui.setExt(t, b + 1, dst.toFloat()); ui.setExt(t, b + 2, depth.coerceIn(-1f, 1f))
}
private fun wtModsOn(t: TrackUi, dst: Int): List<Pair<Color, Float>> {
    val out = ArrayList<Pair<Color, Float>>()
    for (s in 0 until Wt.MTX_SLOTS) { val b = Wt.mtx(s); val src = t.wtX[b].roundToInt(); if (src in 1..6 && t.wtX[b + 1].roundToInt() == dst) out.add(WT_SRC_COLORS[src] to t.wtX[b + 2]) }
    return out
}

/** Страница ручек Wavetable с привязкой LFO 1-4 / ENV 2-3 к ручке: выберите источник, затем тяните ручку вверх/вниз - глубина и дуга. */
@Composable
fun WtKnobPage(ui: UiState, t: TrackUi) {
    val items = listOf(Triple("Pos A", 0, 1), Triple("Pos B", 1, 2), Triple("Warp A", 14, 13), Triple("Sub", 4, 8), Triple("Detune", 6, 15), Triple("Cutoff", 7, 9), Triple("Reso", 8, 10), Triple("Volume", 15, 16))
    val bind = ui.wtBind; val bindCol = if (bind in 1..6) WT_SRC_COLORS[bind] else null
    Column(Modifier.fillMaxWidth().background(Pal.panel, RoundedCornerShape(3.dp)).border(1.dp, Pal.line, RoundedCornerShape(3.dp)).padding(5.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(L("МОДУЛЯЦИЯ ОДНИМ ЖЕСТОМ", "ONE-GESTURE MODULATION"), color = Pal.green, fontSize = 10.sp)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            for (src in 1..6) Btn(WT_SRC_NAMES[src] + " →", bind == src, Modifier.width(66.dp).height(28.dp), WT_SRC_COLORS[src]) { ui.wtBind = if (bind == src) 0 else src }
        }
        Text(if (bind in 1..6) L("${WT_SRC_NAMES[bind]}: тяните ручку вверх/вниз - глубина, тап - ±50 % или убрать", "${WT_SRC_NAMES[bind]}: drag a knob up/down for depth, tap = ±50% or remove") else L("Выберите источник, затем тяните ручку. Остальное - во вкладке MATRIX.", "Pick a source, then drag a knob. More in the MATRIX tab."), color = bindCol ?: Pal.dim, fontSize = 9.sp)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            for ((name, pi, dst) in items) {
                val v = t.cfg[25 + pi]; val slot = if (bind in 1..6) wtSlotOf(t, bind, dst) else -1; val depth = if (slot >= 0) t.wtX[Wt.mtx(slot) + 2] else 0f
                Knob(name, v, String.format(java.util.Locale.US, "%.0f%%", v * 100f), Pal.orange, { ui.setInst(t, pi, it) }, edit = NumEdit(v * 100f, 0f, 100f, "%", 0, 5f, 1f) { x -> ui.setInst(t, pi, x / 100f) },
                    mods = wtModsOn(t, dst), bindColor = bindCol, bindDepth = depth, onBind = { d -> wtBindSet(ui, t, bind, dst, d) })
            }
        }
    }
}
