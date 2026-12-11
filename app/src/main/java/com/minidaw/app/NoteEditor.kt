package com.minidaw.app

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.*

private const val LOW = 24      // C1
private const val HIGH = 96     // C7
private val BLACK = setOf(1, 3, 6, 8, 10)
private val NOTE_NAMES = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

/** Вид пианоролла: масштаб (px на долю / px на строку), прокрутка и данные, нужные жестам (обновляются при каждой перекомпоновке). */
private class RollView {
    var rev by mutableIntStateOf(0)          // любое изменение вида увеличивает rev: перерисовываются только холсты, перекомпоновки нет
    var bw: Float = 0f; set(x) { if (x != field) { field = x; rev++ } }
    var rh: Float = 0f; set(x) { if (x != field) { field = x; rev++ } }
    var sx: Float = 0f; set(x) { if (x != field) { field = x; rev++ } }
    var sy: Float = 0f; set(x) { if (x != field) { field = x; rev++ } }
    var w: Float = 1f; set(x) { if (x != field) { field = x; rev++ } }
    var h: Float = 1f; set(x) { if (x != field) { field = x; rev++ } }
    var ps: Float = -1f; set(x) { if (x != field) { field = x; rev++ } }   // предпросмотр Start/End/Loop при перетаскивании флажков
    var pe: Float = -1f; set(x) { if (x != field) { field = x; rev++ } }
    var pl: Float = -1f; set(x) { if (x != field) { field = x; rev++ } }
    var lasso: Rect? = null; set(r) { field = r; rev++ }
    var span = 8f; var len = 4f; var startB = 0f; var grid = 0.25f; var mask = 0xFFF; var fold = false; var mode = 0; var dens = 1f
    var rows = IntArray(HIGH - LOW) { HIGH - 1 - it }; var rowOf = IntArray(128) { if (it in LOW until HIGH) HIGH - 1 - it else -1 }
    fun clamp() { sx = sx.coerceIn(0f, max(0f, span * bw - w)); sy = sy.coerceIn(0f, max(0f, rows.size * rh - h)) }
    fun rowAt(y: Float): Int = floor((y + sy) / rh).toInt().coerceIn(0, rows.size - 1)
    fun beatAt(x: Float): Float = (x + sx) / bw
    fun snap(b: Float): Float = Math.round(b / grid) * grid
    fun floorSnap(b: Float): Float = floor(b / grid + 1e-4f) * grid
    fun inKey(p: Int): Boolean = ((mask shr (((p % 12) + 12) % 12)) and 1) == 1
}

/** Один палец ведёт жест: возвращает 0, когда палец отпущен, 1 - когда пришёл второй палец (жест становится масштабированием). */
private suspend fun AwaitPointerEventScope.track(id: PointerId, onMove: (Offset) -> Unit): Int {
    while (true) {
        val e = awaitPointerEvent()
        if (e.changes.count { it.pressed } >= 2) return 1
        val c = e.changes.firstOrNull { it.id == id } ?: return 0
        if (c.changedToUp() || !c.pressed) return 0
        c.consume(); onMove(c.position)
    }
}

/** Ожидание намерения: 0 - долгое нажатие, 1 - тап (палец отпущен), 2 - начало перетаскивания, 3 - пришёл второй палец. */
private suspend fun AwaitPointerEventScope.intent(down: PointerInputChange, slop: Float, longMs: Long, allowLong: Boolean): Int {
    val r = withTimeoutOrNull(if (allowLong) longMs else 1_000_000L) {
        var res = -1
        while (res < 0) {
            val e = awaitPointerEvent()
            if (e.changes.count { it.pressed } >= 2) { res = 3; break }
            val c = e.changes.firstOrNull { it.id == down.id }
            if (c == null || c.changedToUp() || !c.pressed) { res = 1; break }
            if ((c.position - down.position).getDistance() > slop) res = 2
        }
        res
    }
    return r ?: 0
}

/** Масштабирование двумя пальцами по двум осям: ширина долей по горизонтали, высота клавиш по вертикали; центр щипка тянет вид (панорама). */
private suspend fun AwaitPointerEventScope.pinch(v: RollView) {
    var init = false; var bw0 = 0f; var rh0 = 0f; var sx0 = 0f; var sy0 = 0f; var spx0 = 1f; var spy0 = 1f; var ab = 0f; var ar = 0f
    val d = v.dens
    while (true) {
        val e = awaitPointerEvent(); val pr = e.changes.filter { it.pressed }
        if (pr.isEmpty()) return
        pr.forEach { it.consume() }
        if (pr.size < 2) { init = false; continue }
        val a = pr[0].position; val b = pr[1].position
        val cx = (a.x + b.x) / 2f; val cy = (a.y + b.y) / 2f; val spx = abs(a.x - b.x); val spy = abs(a.y - b.y)
        if (!init) { init = true; bw0 = v.bw; rh0 = v.rh; sx0 = v.sx; sy0 = v.sy; spx0 = max(spx, 1f); spy0 = max(spy, 1f); ab = (cx + sx0) / bw0; ar = (cy + sy0) / rh0 }
        val uni = hypot(spx, spy) / max(1f, hypot(spx0, spy0))
        val rx = if (spx0 > 40f * d) spx / spx0 else uni
        val ry = if (spy0 > 40f * d) spy / spy0 else uni
        v.bw = (bw0 * rx).coerceIn(6f * d, 320f * d); v.rh = (rh0 * ry).coerceIn(10f * d, 36f * d)
        v.sx = ab * v.bw - cx; v.sy = ar * v.rh - cy; v.clamp()
    }
}

/** Фолд: только высоты с нотами клипа плюс ноты гаммы вокруг них (или гамма 3 октавы вокруг C4, если нот нет). */
private fun foldRows(notes: List<FloatArray>, inKey: (Int) -> Boolean): IntArray {
    val set = java.util.TreeSet<Int>()
    if (notes.isEmpty()) { for (p in 48..84) if (inKey(p)) set.add(p) }
    else {
        var lo = 127; var hi = 0
        for (n in notes) { val p = n[2].toInt(); set.add(p); lo = min(lo, p); hi = max(hi, p) }
        for (p in max(LOW, lo - 3)..min(HIGH - 1, hi + 3)) if (inKey(p)) set.add(p)
    }
    if (set.isEmpty()) set.add(60)
    return set.descendingSet().toIntArray()
}

/** Пиано-ролл для сенсорного экрана. Draw: тап ставит ноту, протягивание задаёт длину, ручка справа тянет длину, долгое нажатие удаляет. Select: рамка, группа двигается целиком.
 *  Два пальца: масштаб по обеим осям и панорама. Линейка: флажки Start / End / Loop Start, скобка петли, мини-карта внизу. */
@Composable
fun PianoRoll(ui: UiState, t: TrackUi, s: Int, readOnly: Boolean, modifier: Modifier = Modifier) {
    val clip = t.clips[s]; val len = max(0.25f, clip.lenBeats); val startB = clip.info[4]; val lsB = clip.info[22]; val loopOn = clip.info[17] > 0.5f
    val dens = LocalDensity.current.density
    val notes = remember(t.id, s, clip.info[1], clip.code, ui.noteRev) { mutableStateListOf<FloatArray>().also { l ->
        val buf = FloatArray(512 * 4); val n = Native.getNotes(t.id, s, buf); for (i in 0 until n) l.add(floatArrayOf(buf[i * 4], buf[i * 4 + 1], buf[i * 4 + 2], buf[i * 4 + 3])) } }
    val v = remember(t.id, s) { RollView() }
    val sel = remember(notes) { mutableStateListOf<Int>() }
    var gridIdx by remember { mutableIntStateOf(2) }; val gridSteps = floatArrayOf(1f, 0.5f, 0.25f, 0.125f, 0.0625f); val grid = gridSteps[gridIdx]
    var mode by remember { mutableIntStateOf(0) }
    var fold by remember(t.id) { mutableStateOf(false) }
    var scaleOnly by remember(t.id) { mutableStateOf(false) }
    var velOpen by remember { mutableStateOf(false) }
    var saved by remember(notes) { mutableStateOf(notes.map { it.copyOf() }) }
    var lastLen by remember { mutableFloatStateOf(0.5f) }
    val mask = remember(ui.keyScale, ui.keyRoot) { Native.theoryScaleMask(ui.keyScale, ui.keyRoot) }
    // параметры, которые читают жесты
    v.dens = dens; v.len = len; v.startB = startB; v.grid = grid; v.mask = mask; v.fold = fold; v.mode = mode
    if (v.bw == 0f) { v.bw = 44f * dens; v.rh = 15f * dens }
    var maxEnd = 0f; for (n in notes) maxEnd = max(maxEnd, n[0] + n[1])
    v.span = max(max(startB + len, maxEnd), 4f) + 2f
    val rows = remember(fold, scaleOnly, saved, mask) {
        if (fold) foldRows(saved) { v.inKey(it) }
        else if (scaleOnly) { val used = saved.map { it[2].toInt() }.toSet(); (HIGH - 1 downTo LOW).filter { v.inKey(it) || it in used }.toIntArray() }
        else IntArray(HIGH - LOW) { HIGH - 1 - it } }
    v.rows = rows; val rowOf = remember(rows) { IntArray(128) { -1 }.also { a -> rows.forEachIndexed { i, p -> a[p] = i } } }; v.rowOf = rowOf
    LaunchedEffect(t.id, s) { v.sy = max(0f, rowOf[72].let { if (it < 0) 0 else it } * v.rh - v.h / 2f); v.clamp() }
    LaunchedEffect(fold, scaleOnly) { v.clamp() }
    v.clamp()

    fun snapPitch(p: Int): Int {
        val q = p.coerceIn(LOW, HIGH - 1); if (!ui.scaleLock) return q
        var d = 0; while (d < 7) { if (v.inKey(q + d) && q + d < HIGH) return q + d; if (v.inKey(q - d) && q - d >= LOW) return q - d; d++ }
        return q
    }
    fun push(list: List<FloatArray>) { val f = FloatArray(list.size * 4); list.forEachIndexed { i, n -> for (k in 0..3) f[i * 4 + k] = n[k] }; Native.setClipNotes(t.id, s, f, list.size, len) }
    fun commit() {
        if (readOnly) return
        val after = notes.map { it.copyOf() }; val before = saved
        push(after)
        if (before.map { it.toList() } != after.map { it.toList() }) ui.hist.record("c:${t.id}:$s:notes", "${t.name} ${s + 1}: Notes",
            { push(before); notes.clear(); notes.addAll(before.map { it.copyOf() }); sel.clear() }, { push(after); notes.clear(); notes.addAll(after.map { it.copyOf() }); sel.clear() })
        saved = after
    }
    fun movePitch(p: Int, dRows: Int, single: Boolean): Int {
        if (v.fold) { val ri = v.rowOf[p]; return if (ri < 0) p else v.rows[(ri + dRows).coerceIn(0, v.rows.size - 1)] }
        val q = (p - dRows).coerceIn(LOW, HIGH - 1); return if (single) snapPitch(q) else q
    }
    fun hit(x: Float, y: Float): Int {
        val b = v.beatAt(x); val p = v.rows[v.rowAt(y)]; val tol = 6f * dens / v.bw
        return notes.indices.lastOrNull { val n = notes[it]; n[2].toInt() == p && b >= n[0] - tol * 0.3f && b <= n[0] + n[1] + tol } ?: -1
    }
    fun selOrAll(): List<Int> = if (sel.isNotEmpty()) sel.toList() else notes.indices.toList()
    val ink = remember(dens) { android.graphics.Paint().apply { isAntiAlias = true; textSize = 10f * dens; color = 0xFFCDEBF2.toInt() } }
    val keyLight = remember(dens) { android.graphics.Paint().apply { isAntiAlias = true; textSize = 8f * dens; color = 0xFFCDEBF2.toInt() } }
    val noteLbl = remember(dens) { android.graphics.Paint().apply { isAntiAlias = true; textSize = 9f * dens; color = 0xFF000000.toInt(); typeface = android.graphics.Typeface.DEFAULT_BOLD } }
    val dark = remember(dens) { android.graphics.Paint().apply { isAntiAlias = true; textSize = 8f * dens; color = 0xFF000000.toInt() } }

    Column(modifier.background(Pal.bg)) {
        // ---- панель инструментов (прокручивается по горизонтали)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            if (!readOnly) {
                Btn("DRAW", mode == 0, Modifier.width(52.dp).height(28.dp), Pal.orange) { mode = 0; sel.clear() }
                Btn("SELECT", mode == 1, Modifier.width(60.dp).height(28.dp), Pal.blue) { mode = 1 }
            }
            Btn("FOLD", fold, Modifier.width(46.dp).height(28.dp), Pal.green) { fold = !fold }
            Btn("SCALE", scaleOnly, Modifier.width(54.dp).height(28.dp), Pal.green) { scaleOnly = !scaleOnly }
            Btn("VEL", velOpen, Modifier.width(40.dp).height(28.dp), Pal.yellow) { velOpen = !velOpen }
            Text("Grid", fontSize = 10.sp, color = Pal.dim)
            Chooser(listOf("1/4", "1/8", "1/16", "1/32", "1/64"), gridIdx, { gridIdx = it }, Modifier.width(58.dp))
            Text("Key", fontSize = 10.sp, color = Pal.dim)
            Chooser(NOTE_NAMES.toList(), ui.keyRoot, { ui.keyRoot = it }, Modifier.width(52.dp))
            Chooser(ui.scaleNames, ui.keyScale, { ui.keyScale = it }, Modifier.width(140.dp))
            Btn("LOCK", ui.scaleLock, Modifier.width(44.dp).height(28.dp), Pal.green) { ui.scaleLock = !ui.scaleLock }
            if (!readOnly) {
                Btn("FIT", false, Modifier.width(36.dp).height(28.dp)) { for (i in notes.indices) { val nn = notes[i]; notes[i] = floatArrayOf(nn[0], nn[1], snapPitch(nn[2].toInt()).toFloat(), nn[3]) }; commit() }
                if (mode == 1) {
                    Btn("ALL", false, Modifier.width(36.dp).height(28.dp)) { sel.clear(); sel.addAll(notes.indices.toList()) }
                    if (sel.isNotEmpty()) {
                        Text("${sel.size}", fontSize = 10.sp, color = Pal.text)
                        Btn("−12", false, Modifier.width(40.dp).height(28.dp)) { for (i in sel) { val n = notes[i]; notes[i] = floatArrayOf(n[0], n[1], (n[2] - 12f).coerceAtLeast(LOW.toFloat()), n[3]) }; commit() }
                        Btn("+12", false, Modifier.width(40.dp).height(28.dp)) { for (i in sel) { val n = notes[i]; notes[i] = floatArrayOf(n[0], n[1], (n[2] + 12f).coerceAtMost((HIGH - 1).toFloat()), n[3]) }; commit() }
                        Btn("Legato", false, Modifier.width(54.dp).height(28.dp), Pal.green) {
                            val o = sel.sortedBy { notes[it][0] }
                            for (k in 0 until o.size - 1) { val a = notes[o[k]]; val nx = notes[o[k + 1]][0]; if (nx > a[0] + 1e-4f) notes[o[k]] = floatArrayOf(a[0], max(0.0625f, nx - a[0]), a[2], a[3]) }
                            commit()
                        }
                        Btn("Quantize", false, Modifier.width(64.dp).height(28.dp), Pal.orange) {
                            for (i in sel) { val n = notes[i]; notes[i] = floatArrayOf(max(0f, v.snap(n[0])), max(grid, v.snap(n[1])), n[2], n[3]) }; commit()
                        }
                        Btn("Dup", false, Modifier.width(36.dp).height(28.dp), Pal.green) {
                            val a = sel.toList(); val lo = a.minOf { notes[it][0] }; val hi = a.maxOf { notes[it][0] + notes[it][1] }; val sh = max(grid, ceil((hi - lo) / grid) * grid)
                            if (notes.size + a.size <= 512) { val ns = ArrayList<Int>(); for (i in a) { val n = notes[i]; notes.add(floatArrayOf(n[0] + sh, n[1], n[2], n[3])); ns.add(notes.size - 1) }; sel.clear(); sel.addAll(ns); commit() }
                        }
                        Btn("Del", false, Modifier.width(36.dp).height(28.dp), Pal.red) { for (i in sel.sortedDescending()) notes.removeAt(i); sel.clear(); commit() }
                    }
                }
            }
        }
        // ---- линейка: бары, скобка петли, флажки S / E / L
        Row(Modifier.fillMaxWidth().height(44.dp)) {
            Spacer(Modifier.width(34.dp))
            Canvas(Modifier.weight(1f).fillMaxHeight().background(Pal.panel).pointerInput(notes, readOnly) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false); val d = v.dens
                    val sB = if (v.ps >= 0f) v.ps else v.startB; val eB = if (v.pe >= 0f) v.pe else v.startB + v.len
                    val lB = if (v.pl >= 0f) v.pl else v.startB + t.clips[s].info[22]
                    val px = down.position.x; val py = down.position.y; fun fx(b: Float) = b * v.bw - v.sx
                    var which = 0   // 1 Start, 2 End, 3 Loop
                    if (!readOnly) {
                        if (py < 22f * d) { if (px >= fx(lB) - 8f * d && px <= fx(lB) + 30f * d && t.clips[s].info[17] > 0.5f) which = 3 }
                        else { if (px >= fx(sB) - 8f * d && px <= fx(sB) + 30f * d) which = 1 else if (px >= fx(eB) - 30f * d && px <= fx(eB) + 8f * d) which = 2 }
                    }
                    if (which == 0) { var lx = px; val r = track(down.id) { p -> v.sx -= p.x - lx; lx = p.x; v.clamp() }; if (r == 1) pinch(v); return@awaitEachGesture }
                    down.consume()
                    val off = when (which) { 1 -> fx(sB) - px; 2 -> fx(eB) - px; else -> fx(lB) - px }
                    var cs = sB; var ce = eB; var cl = lB
                    val r = track(down.id) { p ->
                        val b = max(0f, v.snap(v.beatAt(p.x + off)))
                        when (which) {
                            1 -> { cs = b.coerceIn(0f, ce - 0.25f); cl = max(cl, cs) }
                            2 -> { ce = b.coerceIn(cs + 0.25f, 512f); cl = min(cl, ce - 0.25f) }
                            else -> cl = b.coerceIn(cs, ce - 0.25f)
                        }
                        v.ps = cs; v.pe = ce; v.pl = cl
                    }
                    if (r == 0 && (cs != sB || ce != eB || cl != lB)) ui.setMidiRegion(t, s, cs, ce, cl)
                    v.ps = -1f; v.pe = -1f; v.pl = -1f
                    if (r == 1) pinch(v)
                }
            }) {
                v.rev; val d = v.dens; val w = size.width; val h = size.height
                val sB = if (v.ps >= 0f) v.ps else startB; val eB = if (v.pe >= 0f) v.pe else startB + len; val lB = if (v.pl >= 0f) v.pl else startB + lsB
                fun fx(b: Float) = b * v.bw - v.sx
                val barPx = 4f * v.bw; var every = 1; while (barPx * every < 40f * d) every *= 2
                var bar = floor(v.sx / barPx).toInt().coerceAtLeast(0)
                while (bar * barPx - v.sx < w) { if (bar % every == 0) { val x = bar * barPx - v.sx; drawLine(Pal.line, Offset(x, 0f), Offset(x, h), 1f); drawContext.canvas.nativeCanvas.drawText("${bar + 1}", x + 3f * d, 14f * d, ink) }; bar++ }
                // скобка петли
                drawRect(if (loopOn) Pal.orange else Pal.dim, Offset(fx(lB), 22f * d), Size(max(1f, fx(eB) - fx(lB)), 3f * d))
                fun flag(x: Float, y: Float, c: Color, label: String, right: Boolean) {
                    val fw = 26f * d; val fh = 17f * d; val x0 = if (right) x else x - fw
                    drawRect(c, Offset(x0, y), Size(fw, fh)); drawLine(c, Offset(x, y), Offset(x, h), 2f * d)
                    drawContext.canvas.nativeCanvas.drawText(label, x0 + 8f * d, y + 12.5f * d, dark)
                }
                flag(fx(sB), 26f * d, Pal.green, "S", true); flag(fx(eB), 26f * d, Pal.red, "E", false); if (loopOn) flag(fx(lB), 3f * d, Pal.blue, "L", true)
                if (t.playing == s) { val pr = ui.snap[Native.SNAP_HDR + t.id * Native.SNAP_TRK + 4]; ui.tick; val x = fx(startB + pr * len); drawLine(Pal.red, Offset(x, 0f), Offset(x, h), 2f) }
            }
        }
        // ---- клавиши + сетка нот
        Row(Modifier.weight(1f).fillMaxWidth()) {
            Canvas(Modifier.width(34.dp).fillMaxHeight().pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false); var ly = down.position.y
                    val r = track(down.id) { p -> v.sy -= p.y - ly; ly = p.y; v.clamp() }; if (r == 1) pinch(v)
                }
            }) {
                v.rev; val d = v.dens
                for (ri in 0 until v.rows.size) {
                    val y = ri * v.rh - v.sy; if (y > size.height || y + v.rh < 0f) continue
                    val p = v.rows[ri]; val pc = p % 12
                    val black = pc in BLACK
                    drawRect(if (black) Color(0xFF05070B) else Color(0xFFE4EDEF), Offset(0f, y), Size(size.width, v.rh)); drawRect(Pal.line, Offset(0f, y), Size(size.width, v.rh), style = Stroke(1f))
                    if (pc == 0 || pc == ui.keyRoot || v.rh > 22f * d) drawContext.canvas.nativeCanvas.drawText(NOTE_NAMES[pc] + "${p / 12 - 1}", 3f * d, y + v.rh * 0.7f, if (black) keyLight else dark)
                    if (v.inKey(p)) { val tonic = pc == ui.keyRoot; val bw2 = if (tonic) 7f * d else 5f * d
                        drawRect(if (tonic) Pal.orange else Color(0xFF00C8FF), Offset(size.width - bw2, y + 1f), Size(bw2, max(2f, v.rh - 2f))) }
                }
            }
            Canvas(Modifier.weight(1f).fillMaxHeight().onSizeChanged { v.w = it.width.toFloat(); v.h = it.height.toFloat(); v.clamp() }
                .pointerInput(notes, readOnly) {
                    val slop = viewConfiguration.touchSlop; val longMs = viewConfiguration.longPressTimeoutMillis
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false); val id = down.id; val d = v.dens
                        if (readOnly) { var lx = down.position.x; var ly = down.position.y; val r = track(id) { p -> v.sx -= p.x - lx; v.sy -= p.y - ly; lx = p.x; ly = p.y; v.clamp() }; if (r == 1) pinch(v); return@awaitEachGesture }
                        val i = hit(down.position.x, down.position.y)
                        if (i < 0) {
                            if (v.mode == 0) {
                                sel.clear()
                                when (intent(down, slop, longMs, false)) {
                                    1 -> if (notes.size < 512) {
                                        val st = v.floorSnap(v.beatAt(down.position.x)).coerceIn(0f, 511f); val p = snapPitch(v.rows[v.rowAt(down.position.y)])
                                        notes.add(floatArrayOf(st, lastLen, p.toFloat(), 100f)); sel.add(notes.size - 1); commit()
                                    }
                                    2 -> if (notes.size < 512) {
                                        val st = v.floorSnap(v.beatAt(down.position.x)).coerceIn(0f, 511f); val p = snapPitch(v.rows[v.rowAt(down.position.y)])
                                        notes.add(floatArrayOf(st, v.grid, p.toFloat(), 100f)); val ix = notes.size - 1
                                        val r = track(id) { q -> val nl = max(v.grid, v.snap(v.beatAt(q.x)) - st); notes[ix] = floatArrayOf(st, nl, p.toFloat(), 100f); lastLen = nl }
                                        if (r == 1) { notes.removeAt(ix); pinch(v) } else { sel.add(ix); commit() }
                                    }
                                    3 -> pinch(v)
                                }
                            } else {
                                when (intent(down, slop, longMs, false)) {
                                    1 -> sel.clear()
                                    2 -> {
                                        val a = down.position
                                        val r = track(id) { q ->
                                            val rc = Rect(min(a.x, q.x), min(a.y, q.y), max(a.x, q.x), max(a.y, q.y)); v.lasso = rc; sel.clear()
                                            for (k in notes.indices) { val n = notes[k]; val ri = v.rowOf[n[2].toInt()]; if (ri < 0) continue
                                                val x0 = n[0] * v.bw - v.sx; val y0 = ri * v.rh - v.sy
                                                if (x0 + n[1] * v.bw >= rc.left && x0 <= rc.right && y0 + v.rh >= rc.top && y0 <= rc.bottom) sel.add(k) }
                                        }
                                        v.lasso = null; if (r == 1) pinch(v)
                                    }
                                    3 -> pinch(v)
                                }
                            }
                            return@awaitEachGesture
                        }
                        // касание ноты
                        if (v.mode == 0 || i !in sel) { sel.clear(); sel.add(i) }
                        val idxs = if (v.mode == 1 && i in sel) sel.toList() else listOf(i)
                        val origs = idxs.map { notes[it].copyOf() }; val n0 = notes[i].copyOf()
                        val noteEndX = (n0[0] + n0[1]) * v.bw - v.sx
                        val zone = (n0[1] * v.bw * 0.45f).coerceIn(10f * d, 20f * d)
                        val resize = down.position.x > noteEndX - zone
                        when (intent(down, slop, longMs, true)) {
                            0 -> {
                                if (v.mode == 0) { notes.removeAt(i); sel.clear(); commit() } else { if (i in sel) sel.remove(i) else sel.add(i) }
                                while (true) { val e = awaitPointerEvent(); if (e.changes.all { it.changedToUp() || !it.pressed }) break }
                            }
                            2 -> {
                                val r = track(id) { q ->
                                    val dxB = (q.x - down.position.x) / v.bw
                                    if (resize) {
                                        for ((k, ix) in idxs.withIndex()) { val o = origs[k]; notes[ix] = floatArrayOf(o[0], max(v.grid, v.snap(o[1] + dxB)), o[2], o[3]) }
                                        lastLen = notes[i][1]
                                    } else {
                                        var ds = v.snap(n0[0] + dxB) - n0[0]; val minS = origs.minOf { it[0] }; if (minS + ds < 0f) ds = -minS
                                        val dRows = Math.round((q.y - down.position.y) / v.rh)
                                        for ((k, ix) in idxs.withIndex()) { val o = origs[k]; notes[ix] = floatArrayOf(o[0] + ds, o[1], movePitch(o[2].toInt(), dRows, idxs.size == 1).toFloat(), o[3]) }
                                    }
                                }
                                if (r == 1) { for ((k, ix) in idxs.withIndex()) notes[ix] = origs[k]; pinch(v) } else commit()
                            }
                            3 -> pinch(v)
                        }
                    }
                }) {
                v.rev; val d = v.dens; val w = size.width; val h = size.height
                val sB = if (v.ps >= 0f) v.ps else startB; val eB = if (v.pe >= 0f) v.pe else startB + len; val lB = if (v.pl >= 0f) v.pl else startB + lsB
                // строки
                for (ri in 0 until v.rows.size) {
                    val y = ri * v.rh - v.sy; if (y > h || y + v.rh < 0f) continue
                    val p = v.rows[ri]
                    if (p % 12 == ui.keyRoot) drawRect(Pal.orange.copy(alpha = 0.34f), Offset(0f, y), Size(w, v.rh))
                    else if (v.inKey(p)) drawRect(Color(0xFF223245), Offset(0f, y), Size(w, v.rh))
                    else drawRect(Color(0xFF05080C), Offset(0f, y), Size(w, v.rh))
                    if (p % 12 == 0) drawLine(Pal.line, Offset(0f, y + v.rh), Offset(w, y + v.rh), 1f)
                }
                // сетка
                var step = 0.0625f; while (step * v.bw < 16f * d && step < 32f) step *= 2f
                var b = floor(v.sx / v.bw / step) * step
                while (b * v.bw - v.sx < w) {
                    val x = b * v.bw - v.sx; val bar = abs(b / 4f - round(b / 4f)) < 1e-4f; val beat = abs(b - round(b)) < 1e-4f
                    drawLine(if (bar) Pal.line else Pal.line.copy(alpha = if (beat) 0.5f else 0.22f), Offset(x, 0f), Offset(x, h), 1f); b += step
                }
                // затемнение вне региона Start..End и до Loop Start (первый проход)
                val xs = sB * v.bw - v.sx; val xe = eB * v.bw - v.sx; val xl = lB * v.bw - v.sx
                if (xs > 0f) drawRect(Color.Black.copy(alpha = 0.45f), Offset(0f, 0f), Size(min(w, xs), h))
                if (xe < w) drawRect(Color.Black.copy(alpha = 0.45f), Offset(max(0f, xe), 0f), Size(w - max(0f, xe), h))
                if (loopOn && xl > xs) drawRect(Color.White.copy(alpha = 0.06f), Offset(max(0f, xs), 0f), Size(max(0f, min(w, xl) - max(0f, xs)), h))
                drawLine(Pal.green, Offset(xs, 0f), Offset(xs, h), 2f); drawLine(Pal.red, Offset(xe, 0f), Offset(xe, h), 2f)
                if (loopOn && xl > xs + 1f) drawLine(Pal.blue, Offset(xl, 0f), Offset(xl, h), 2f)
                // ноты
                for ((ni, n) in notes.withIndex()) {
                    val ri = v.rowOf[n[2].toInt()]; if (ri < 0) continue
                    val nx = n[0] * v.bw - v.sx; val ny = ri * v.rh - v.sy + 1f; val nw = max(3f, n[1] * v.bw - 1f)
                    if (nx > w || nx + nw < 0f || ny > h || ny + v.rh < 0f) continue
                    val a = (0.45f + n[3] / 127f * 0.55f).coerceIn(0f, 1f)
                    drawRect((if (readOnly) Pal.green else Pal.orange).copy(alpha = a), Offset(nx, ny), Size(nw, v.rh - 2f))
                    if (!readOnly) { val hw = min(6f * d, nw * 0.3f); drawRect(Color.White.copy(alpha = 0.35f), Offset(nx + nw - hw, ny), Size(hw, v.rh - 2f)) }
                    if (v.rh >= 13f * d && nw > 18f * d) { val cv = drawContext.canvas.nativeCanvas; cv.save(); cv.clipRect(nx, ny, nx + nw, ny + v.rh); cv.drawText(NOTE_NAMES[n[2].toInt() % 12] + (n[2].toInt() / 12 - 1), nx + 3f * d, ny + v.rh * 0.68f, noteLbl); cv.restore() }
                    if (ni in sel) drawRect(Color.White, Offset(nx, ny), Size(nw, v.rh - 2f), style = Stroke(2f))
                }
                v.lasso?.let { drawRect(Pal.blue.copy(alpha = 0.2f), it.topLeft, it.size); drawRect(Pal.blue, it.topLeft, it.size, style = Stroke(2f)) }
                if (t.playing == s) { val pr = ui.snap[Native.SNAP_HDR + t.id * Native.SNAP_TRK + 4]; ui.tick; val x = (startB + pr * len) * v.bw - v.sx; drawLine(Pal.red, Offset(x, 0f), Offset(x, h), 2f) }
            }
        }
        // ---- шторка Velocity
        if (velOpen) Row(Modifier.fillMaxWidth().height(76.dp)) {
            Box(Modifier.width(34.dp).fillMaxHeight().background(Pal.panel), contentAlignment = Alignment.Center) { Text("VEL", fontSize = 9.sp, color = Pal.yellow) }
            Canvas(Modifier.weight(1f).fillMaxHeight().background(Pal.panel).pointerInput(notes, readOnly) {
                if (readOnly) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false); val hh = size.height.toFloat(); val rad = 10f * v.dens
                    fun apply(x0: Float, x1: Float, y: Float) {
                        val vel = ((1f - y / hh) * 127f).roundToInt().coerceIn(1, 127).toFloat(); val lo = min(x0, x1) - rad; val hi = max(x0, x1) + rad
                        for (k in notes.indices) { if (sel.isNotEmpty() && k !in sel) continue; val n = notes[k]; val nx = n[0] * v.bw - v.sx; if (nx in lo..hi) notes[k] = floatArrayOf(n[0], n[1], n[2], vel) }
                    }
                    var lx = down.position.x; apply(lx, lx, down.position.y); down.consume()
                    val r = track(down.id) { p -> apply(lx, p.x, p.y); lx = p.x }
                    commit(); if (r == 1) pinch(v)
                }
            }) {
                v.rev; val w = size.width; val h = size.height; val d = v.dens
                drawLine(Pal.line, Offset(0f, h / 2f), Offset(w, h / 2f), 1f)
                for ((ni, n) in notes.withIndex()) {
                    val x = n[0] * v.bw - v.sx; if (x < -4f || x > w + 4f) continue
                    val bh = n[3] / 127f * (h - 4f); val inSel = ni in sel
                    drawRect(if (inSel) Color.White else Pal.yellow, Offset(x, h - bh), Size(max(3f * d, 4f), bh))
                }
            }
        }
        // ---- мини-карта
        Row(Modifier.fillMaxWidth().height(22.dp)) {
            Spacer(Modifier.width(34.dp))
            Canvas(Modifier.weight(1f).fillMaxHeight().background(Pal.panel).pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false); val w = size.width.toFloat()
                    fun go(x: Float) { v.sx = x / w * v.span * v.bw - v.w / 2f; v.clamp() }
                    go(down.position.x); down.consume(); track(down.id) { p -> go(p.x) }
                }
            }) {
                v.rev; val w = size.width; val h = size.height; val sc = w / v.span
                drawRect(Color.Black.copy(alpha = 0.35f), Offset(startB * sc, 0f), Size(len * sc, h))
                val lo = (HIGH - LOW).toFloat()
                for (n in notes) drawRect(Pal.orange, Offset(n[0] * sc, ((HIGH - 1 - n[2]).coerceIn(0f, lo) / lo) * (h - 2f)), Size(max(1.5f, n[1] * sc), 2f))
                drawRect(Color.White.copy(alpha = 0.18f), Offset(v.sx / v.bw * sc, 0f), Size(v.w / v.bw * sc, h)); drawRect(Color.White, Offset(v.sx / v.bw * sc, 0f), Size(v.w / v.bw * sc, h), style = Stroke(1.5f))
            }
        }
    }
}
