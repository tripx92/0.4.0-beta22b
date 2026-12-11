package com.minidaw.app

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Те же правила отображения, что и в движке (warpSrcBeat): клип-доля -> доля исходника. */
fun warpMap(markers: List<Pair<Float, Float>>, start: Float, cb: Float): Float {
    var pa = 0f; var pb = start
    for (m in markers.sortedBy { it.first }) {
        if (cb < m.first) { val d = m.first - pa; return if (d > 1e-6f) pb + (m.second - pb) * (cb - pa) / d else m.second }
        pa = m.first; pb = m.second
    }
    return pb + (cb - pa)
}

@Composable
fun ClipWarpView(ui: UiState) {
    val t = ui.selectedTrack; val s = ui.selScene
    var inspector by remember { mutableStateOf(true) }
    Column(Modifier.fillMaxSize().background(Pal.bg).padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (t == null || s < 0 || s >= ui.sceneCount) { Text("Select a clip in SESSION", color = Pal.dim, fontSize = 12.sp); return@Column }
        val clip = t.clips[s]; val loopOn = clip.info[17] > 0.5f
        // ---- шапка: имя, Undo/Redo, Loop, Crop, ×2 Loop, инспектор, действия
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${t.name}  ›  ${if (clip.empty) "empty" else clip.name}", color = Pal.orange, fontSize = 13.sp, modifier = Modifier.widthIn(min = 90.dp, max = 220.dp))
            if (!clip.empty) {
                UndoRedoButtons(ui, 28)
                Btn("Loop", loopOn, Modifier.width(48.dp).height(28.dp), Pal.green) { ui.setClip(t, s, Native.C_LOOP, if (loopOn) 0f else 1f) }
                Btn("Crop", false, Modifier.width(48.dp).height(28.dp), Pal.orange) { ui.cropClip(t, s) }
                Btn("×2 Loop", false, Modifier.width(62.dp).height(28.dp), Pal.orange) { ui.duplicateLoop(t, s) }
                Btn(if (inspector) "◀ Inspector" else "Inspector ▶", inspector, Modifier.width(92.dp).height(28.dp), Pal.blue) { inspector = !inspector }
                if (clip.type == 1) Btn("SPLIT STEMS", false, Modifier.width(92.dp).height(28.dp), Pal.orange) { ui.splitStems(t, s) }
                if (clip.type == 2 && clip.code.isNotEmpty()) Btn(L("Код ↗", "Code ↗"), false, Modifier.width(60.dp).height(28.dp), Pal.blue) { ui.tab = 4 }
                Btn("Bounce", false, Modifier.width(56.dp).height(28.dp)) { ui.freezeDlg = intArrayOf(t.id, s) }
                Btn("Dup", false, Modifier.width(38.dp).height(28.dp)) { ui.duplicateClip(t, s) }
                Btn("Delete", false, Modifier.width(52.dp).height(28.dp), Pal.red) { ui.deleteClip(t, s) }
            } else {
                Btn("Load audio…", false, Modifier.width(96.dp).height(28.dp)) { ui.requestLoad(t, s) }
                if (t.isInst) Btn("New MIDI clip", false, Modifier.width(100.dp).height(28.dp), Pal.green) { ui.newMidiClip(t, s) }
            }
        }
        if (clip.empty) { SceneParams(ui, s); return@Column }
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (inspector) Column(Modifier.width(236.dp).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ClipParams(ui, t, s, clip); SceneParams(ui, s)
            }
            if (clip.type == 2) PianoRoll(ui, t, s, clip.code.isNotEmpty(), Modifier.weight(1f).fillMaxHeight())
            else Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (clip.type == 1) WaveEditor(ui, t, s, clip)
            }
        }
    }
}

/** Обратное отображение: доля исходника -> доля клипа (по тем же Warp-маркерам). */
fun warpInv(markers: List<Pair<Float, Float>>, start: Float, sb: Float): Float {
    var pa = 0f; var pb = start
    for (m in markers.sortedBy { it.first }) {
        if (sb < m.second) { val d = m.second - pb; return if (abs(d) > 1e-6f) pa + (sb - pb) * (m.first - pa) / d else m.first }
        pa = m.first; pb = m.second
    }
    return pa + (sb - pb)
}

private val GREY = Color(0xFF9A9A9A)

/** warpMap без повторной сортировки: маркеры уже отсортированы (вызывается для каждого пикселя волны). */
private fun wmS(sorted: List<Pair<Float, Float>>, start: Float, cb: Float): Float {
    var pa = 0f; var pb = start
    for (m in sorted) {
        if (cb < m.first) { val d = m.first - pa; return if (d > 1e-6f) pb + (m.second - pb) * (cb - pa) / d else m.second }
        pa = m.first; pb = m.second
    }
    return pb + (cb - pa)
}

/** Шаг линий сетки (доли): самый мелкий, при котором линии не ближе 18 px - по этой же сетке привязываются маркеры и курсор. */
private fun gridStep(ppb: Float): Float {
    for (st in floatArrayOf(1f / 256, 1f / 128, 1f / 64, 1f / 32, 1f / 16, 1f / 8, 0.25f, 0.5f, 1f, 2f, 4f, 8f, 16f)) if (st * ppb >= 18f) return st
    return 32f
}
private fun fmtBeat(b: Float): String {
    val r = Math.round(b * 256f) / 256f
    if (r == r.toInt().toFloat()) { val i = r.toInt(); return if (i % 4 == 0) "${i / 4 + 1}" else "${i / 4 + 1}.${i % 4 + 1}" }
    return String.format(java.util.Locale.US, "%.3f", r).trimEnd('0').trimEnd('.')
}
private val labelPaint = android.graphics.Paint().apply { isAntiAlias = true; textSize = 22f }

/** Контекст жестов: значения, меняющиеся при перерисовке, читаются через rememberUpdatedState, чтобы жест не прерывался. */
private class WaveCtx(val len: Float, val start: Float, val srcBeats: Float, val trBeats: List<Float>, val hitPx: Float, val rulerPx: Float, val loopSt: Float = -1f)

@Composable
private fun WaveEditor(ui: UiState, t: TrackUi, s: Int, clip: ClipUi) {
    val dens = LocalDensity.current
    var zoom by remember(t.id, s) { mutableFloatStateOf(1f) }          // 1..128
    var vs by remember(t.id, s) { mutableFloatStateOf(0f) }            // доля клипа у левого края окна
    var sel by remember(t.id, s) { mutableIntStateOf(-1) }
    var cursor by remember(t.id, s) { mutableFloatStateOf(-1f) }       // курсор правки (доли клипа), -1 = нет
    val len = max(0.25f, clip.lenBeats); val start = clip.info[4]; val srcBpm = max(20f, clip.info[2]); val frames = max(1, clip.frames)
    val srcFpb = 60f * 48000f / srcBpm
    val srcBeats = frames / srcFpb
    val loopOn = clip.info[17] > 0.5f; val loopSt = if (clip.type == 1 && loopOn && clip.info[17] > 0.5f) clip.info[22].coerceIn(0f, max(0f, len - 0.25f)) else -1f
    val trBeats = remember(t.id, s, clip.info[3], clip.info[2], ui.tick / 30) { val buf = FloatArray(64); val n = Native.getTransients(t.id, s, buf); List(n) { buf[it] / srcFpb } }
    val hitPx = with(dens) { 28.dp.toPx() }; val rulerPx = with(dens) { 28.dp.toPx() }
    val ctx by rememberUpdatedState(WaveCtx(len, start, srcBeats, trBeats, hitPx, rulerPx, loopSt))
    val tapT = remember { LongArray(1) { Long.MIN_VALUE / 2 } }; val tapX = remember { FloatArray(1) }   // время и x прошлого тапа (двойной тап)
    fun clampView() { vs = vs.coerceIn(0f, max(0f, len - len / zoom)) }
    LaunchedEffect(len, zoom) { vs = vs.coerceIn(0f, max(0f, len - len / zoom)) }
    fun nudge(d: Float) {
        val i = sel; if (i !in clip.markers.indices) return
        val prev = clip.markers.getOrNull(i - 1)?.first ?: 0f; val next = clip.markers.getOrNull(i + 1)?.first ?: len
        val m = clip.markers[i]; clip.markers[i] = (m.first + d).coerceIn(prev + 0.015625f, next - 0.015625f) to m.second; ui.pushMarkers(t, s)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("WAVEFORM", color = Pal.dim, fontSize = 10.sp)
        UndoRedoButtons(ui, 24)
        Btn("−", false, Modifier.width(30.dp).height(24.dp)) { val c = vs + len / zoom / 2; zoom = max(1f, zoom / 1.6f); vs = c - len / zoom / 2; clampView() }
        Btn("+", false, Modifier.width(30.dp).height(24.dp)) { val c = vs + len / zoom / 2; zoom = min(128f, zoom * 1.6f); vs = c - len / zoom / 2; clampView() }
        Btn("Fit", false, Modifier.width(36.dp).height(24.dp)) { zoom = 1f; vs = 0f }
        Text("×${if (zoom < 10f) String.format(java.util.Locale.US, "%.1f", zoom) else zoom.roundToInt().toString()}", color = Pal.text, fontSize = 10.sp, modifier = Modifier.width(36.dp))
        Text(L("щипок двумя пальцами — масштаб • тянуть по волне — прокрутка • тап — курсор / маркер", "pinch = zoom • drag = scroll • tap = cursor / marker"), color = Pal.dim, fontSize = 9.sp, modifier = Modifier.weight(1f))
    }
    BoxWithConstraints(Modifier.fillMaxWidth().height(190.dp).background(Pal.panel)) {
        Canvas(Modifier.fillMaxSize().pointerInput(t.id, s) {
            val slop = viewConfiguration.touchSlop; val longMs = viewConfiguration.longPressTimeoutMillis
            awaitEachGesture {
                val c0 = ctx
                val down = awaitFirstDown(requireUnconsumed = false)
                val W = size.width.toFloat()
                fun ppbNow(): Float = W / (ctx.len / zoom)
                fun xOf(b: Float): Float = (b - vs) * ppbNow()
                fun bOf(x: Float): Float = vs + x / ppbNow()
                fun snapB(b: Float): Float { val st = min(gridStep(ppbNow()), 0.25f); return (Math.round(b / st) * st) }
                val ms0 = clip.markers.toList()
                fun nearMarker(x: Float): Int? { val i = ms0.indices.minByOrNull { abs(xOf(ms0[it].first) - x) } ?: return null; return if (abs(xOf(ms0[i].first) - x) < c0.hitPx / 2) i else null }
                val mi = nearMarker(down.position.x)
                val inRuler = down.position.y < c0.rulerPx
                val lsHit = c0.loopSt >= 0f && down.position.y > c0.rulerPx * 0.45f && inRuler && abs(xOf(c0.loopSt) - down.position.x) < c0.hitPx * 0.7f
                val mode = when {
                    mi != null -> 1
                    lsHit -> 4
                    inRuler && down.position.x in (xOf(0f) - c0.hitPx * 0.3f)..(xOf(0f) + c0.hitPx * 0.9f) -> 2
                    inRuler && down.position.x in (xOf(c0.len) - c0.hitPx * 0.9f)..(xOf(c0.len) + c0.hitPx * 0.3f) -> 3
                    else -> 0
                }
                if (mi != null) sel = mi
                val ppbDown = ppbNow(); val baseStart = c0.start; val baseLen = c0.len; val baseLs = max(0f, c0.loopSt)
                var moved = false; var pinch = false; var longFired = false
                var lastT = down.uptimeMillis
                while (true) {
                    val left = longMs - (lastT - down.uptimeMillis)
                    val ev = if (!moved && !pinch && !longFired && (mode == 0 || mode == 1)) {
                        if (left <= 0L) null else withTimeoutOrNull(left) { awaitPointerEvent() }
                    } else awaitPointerEvent()
                    if (ev == null) {            // долгое нажатие: удалить ближайший маркер
                        longFired = true
                        val cb = bOf(down.position.x); val i = clip.markers.indices.minByOrNull { abs(clip.markers[it].first - cb) }
                        if (i != null && abs(xOf(clip.markers[i].first) - down.position.x) < c0.hitPx / 2) { clip.markers.removeAt(i); sel = -1; ui.pushMarkers(t, s) }
                        continue
                    }
                    lastT = ev.changes.first().uptimeMillis
                    val pressed = ev.changes.count { it.pressed }
                    if (pressed == 0) {
                        if (!moved && !pinch && !longFired) {
                            val pos = down.position; val now = lastT; val cc = ctx
                            val dbl = now - tapT[0] < 320L && abs(pos.x - tapX[0]) < slop * 4f
                            tapT[0] = now; tapX[0] = pos.x
                            val ms = clip.markers.toList(); val ppb = ppbNow()
                            if (mi != null) { sel = mi }
                            else if (dbl) {
                                val cb = snapB(bOf(pos.x))
                                if (clip.markers.size < 16 && cb > 0.01f && cb < cc.len - 0.01f && ms.none { abs(xOf(it.first) - pos.x) < cc.hitPx / 2 }) {
                                    clip.markers.add(cb to wmS(ms.sortedBy { it.first }, cc.start, cb)); clip.markers.sortBy { it.first }
                                    sel = clip.markers.indexOfFirst { it.first == cb }; ui.pushMarkers(t, s); tapT[0] = Long.MIN_VALUE / 2
                                }
                            } else {
                                val sm = ms.sortedBy { it.first }
                                val cand = cc.trBeats.map { it to warpInv(sm, cc.start, it) }.filter { it.second > 0.01f && it.second < cc.len - 0.01f }
                                val tb = cand.minByOrNull { abs(xOf(it.second) - pos.x) }?.takeIf { abs(xOf(it.second) - pos.x) < cc.hitPx / 2 }
                                if (tb != null && clip.markers.size < 16) {
                                    clip.markers.add(tb.second to tb.first); clip.markers.sortBy { it.first }
                                    sel = clip.markers.indexOfFirst { it.first == tb.second }; ui.pushMarkers(t, s)
                                } else { sel = -1; cursor = snapB(bOf(pos.x)).coerceIn(0f, cc.len) }
                            }
                        }
                        if (mode == 1 && moved) ui.pushMarkers(t, s)
                        ev.changes.forEach { it.consume() }
                        break
                    }
                    if (pressed >= 2) {          // щипок: масштаб вокруг центра пальцев + прокрутка
                        pinch = true
                        val zf = ev.calculateZoom(); val cen = ev.calculateCentroid(useCurrent = true); val prevCen = ev.calculateCentroid(useCurrent = false)
                        if (cen.isSpecified && prevCen.isSpecified) {
                            val old = ppbNow(); val anchor = vs + prevCen.x / old
                            if (zf != 1f) zoom = (zoom * zf).coerceIn(1f, 128f)
                            vs = anchor - cen.x / ppbNow(); clampView()
                        }
                        ev.changes.forEach { it.consume() }
                        continue
                    }
                    val ch = ev.changes.firstOrNull { it.pressed } ?: continue
                    if (!moved && (ch.position - down.position).getDistance() > slop) moved = true
                    if (moved || pinch) {
                        when {
                            pinch -> { vs -= ch.positionChange().x / ppbNow(); clampView() }
                            mode == 1 && mi != null && mi in clip.markers.indices -> {
                                val prev = clip.markers.getOrNull(mi - 1)?.first ?: 0f; val next = clip.markers.getOrNull(mi + 1)?.first ?: ctx.len
                                val cb = snapB(bOf(ch.position.x))
                                clip.markers[mi] = cb.coerceIn(prev + 0.015625f, next - 0.015625f) to clip.markers[mi].second
                            }
                            mode == 2 -> { val dx = (ch.position.x - down.position.x) / ppbDown; val v = Math.round((baseStart + dx) * 16f) / 16f; ui.setClip(t, s, Native.C_START, v.coerceIn(0f, max(0f, ctx.srcBeats - 0.25f))) }
                            mode == 4 -> { val dx = (ch.position.x - down.position.x) / ppbDown; val v = Math.round((baseLs + dx) * 16f) / 16f; ui.setClip(t, s, Native.C_LSTART, v.coerceIn(0f, max(0f, ctx.len - 0.25f))) }
                            mode == 3 -> { val dx = (ch.position.x - down.position.x) / ppbDown; ui.setClipLen(t, s, Math.round((baseLen + dx) * 16f) / 16f) }
                            else -> { vs -= ch.positionChange().x / ppbNow(); clampView() }
                        }
                        ch.consume()
                    }
                }
            }
        }) {
            ui.tick
            val W = size.width; val H = size.height; val top = rulerPx; val body = H - top - 6f; val mid = top + body / 2
            val vl = len / zoom; val ppb = W / vl
            val ms = clip.markers.toList().sortedBy { it.first }
            fun xOf(b: Float) = (b - vs) * ppb
            // детализация волны: берём диапазон кадров, видимый в окне (с учётом Warp-маркеров)
            val fa = (min(wmS(ms, start, vs), wmS(ms, start, vs + vl)) * srcFpb).toInt().coerceIn(0, frames - 1)
            val fb = (max(wmS(ms, start, vs), wmS(ms, start, vs + vl)) * srcFpb).toInt().coerceIn(fa + 1, frames)
            val nb = min(4096, fb - fa).coerceAtLeast(1)
            val wave = FloatArray(nb * 2).also { Native.waveformRange(t.id, s, fa, fb, nb, it) }
            drawRect(Pal.panel2.copy(alpha = 0.55f), Offset(0f, 0f), androidx.compose.ui.geometry.Size(W, top))
            drawRect((if (loopOn) Pal.green else Pal.dim).copy(alpha = 0.35f), Offset(0f, top - 5f), androidx.compose.ui.geometry.Size(W, 5f))
            // сетка и подписи (адаптивно к масштабу)
            val gs = gridStep(ppb); val labelEvery = max(1, Math.ceil((54f / ppb / gs).toDouble()).toInt())
            var gi = Math.floor((vs / gs).toDouble()).toInt()
            while (gi * gs <= vs + vl + gs) {
                val b = gi * gs; val x = xOf(b)
                if (b >= -1e-4f && b <= len + 1e-4f) {
                    val bar = abs(b % 4f) < 1e-4f; val beat = abs(b - Math.round(b)) < 1e-4f
                    drawLine(if (bar) Pal.orange.copy(alpha = 0.6f) else if (beat) Pal.line.copy(alpha = 0.6f) else Pal.line.copy(alpha = 0.3f), Offset(x, top), Offset(x, H - 6f), 1f)
                    if (gi % labelEvery == 0) { labelPaint.color = android.graphics.Color.argb(200, 230, 230, 230); drawContext.canvas.nativeCanvas.drawText(fmtBeat(b), x + 3f, top - 8f, labelPaint) }
                }
                gi++
            }
            // светлая подложка активной области клипа 0..len и чёрная волна
            drawRect(Color(0xFFE4E4E4), Offset(max(0f, (0f - vs) * ppb), top), androidx.compose.ui.geometry.Size((min(W, (len - vs) * ppb) - max(0f, (0f - vs) * ppb)).coerceAtLeast(0f), H - 6f - top))
            // форма волны через Warp-маркеры
            var px = 0
            while (px < W.toInt()) {
                val s0 = wmS(ms, start, vs + px / ppb) * srcFpb; val s1 = wmS(ms, start, vs + (px + 1) / ppb) * srcFpb
                val b0 = (((min(s0, s1) - fa) / (fb - fa).toFloat()) * nb).toInt().coerceIn(0, nb - 1); val b1 = (((max(s0, s1) - fa) / (fb - fa).toFloat()) * nb).toInt().coerceIn(b0, nb - 1)
                val beatHere = vs + px / ppb
                if (beatHere >= 0f && beatHere <= len) {
                    var mn = 1f; var mx = -1f; for (b in b0..min(b1, b0 + 24)) { mn = min(mn, wave[b * 2]); mx = max(mx, wave[b * 2 + 1]) }
                    if (mx >= mn) drawLine(Color.Black, Offset(px.toFloat(), mid - mx * body / 2 * 0.95f), Offset(px.toFloat(), mid - mn * body / 2 * 0.95f - 1f), 1f)
                }
                px++
            }
            // серые метки транзиентов
            for (tb in trBeats) {
                val cb = warpInv(ms, start, tb); if (cb < 0.001f || cb > len - 0.001f) continue
                if (ms.any { abs(it.first - cb) < 0.02f }) continue
                val xx = xOf(cb); if (xx < -8f || xx > W + 8f) continue
                drawLine(GREY.copy(alpha = 0.55f), Offset(xx, top + 2f), Offset(xx, H - 6f), 1.5f)
                val tri = androidx.compose.ui.graphics.Path().apply { moveTo(xx - 6f, top - 7f); lineTo(xx + 6f, top - 7f); lineTo(xx, top + 3f); close() }; drawPath(tri, GREY.copy(alpha = 0.7f))
            }
            // жёлтые флажки Warp-маркеров
            for ((i, m) in clip.markers.toList().withIndex()) {
                val xx = xOf(m.first); if (xx < -hitPx || xx > W + hitPx) continue
                drawLine(Pal.yellow, Offset(xx, top - 2f), Offset(xx, H - 6f), if (i == sel) 3f else 2f)
                drawRect(Pal.yellow, Offset(xx, 2f), androidx.compose.ui.geometry.Size(hitPx * 0.55f, top - 10f))
                if (i == sel) drawRect(Color.White, Offset(xx, 2f), androidx.compose.ui.geometry.Size(hitPx * 0.55f, top - 10f), style = androidx.compose.ui.graphics.drawscope.Stroke(3f))
            }
            // Loop Start: затемняем вступление до начала петли и рисуем голубой флажок
            if (loopSt >= 0f) {
                val lx = xOf(loopSt)
                if (loopSt > 0.001f) drawRect(Color.Black.copy(alpha = 0.28f), Offset(max(0f, xOf(0f)), top), androidx.compose.ui.geometry.Size((min(lx, W) - max(0f, xOf(0f))).coerceAtLeast(0f), body + 6f))
                if (lx > -hitPx && lx < W + hitPx) { drawRect(Pal.blue, Offset(lx, top * 0.5f), androidx.compose.ui.geometry.Size(hitPx * 0.55f, top * 0.5f - 2f)); drawLine(Pal.blue, Offset(lx, top * 0.5f), Offset(lx, H - 6f), 2f) }
            }
            // курсор правки
            if (cursor >= 0f) { val cx = xOf(cursor); if (cx in 0f..W) { drawLine(Color.White.copy(alpha = 0.9f), Offset(cx, 0f), Offset(cx, H - 6f), 2f); drawCircle(Color.White, 6f, Offset(cx, top + 8f)) } }
            // флажки Start (слева) и End (справа), только если попадают в окно
            val sx = xOf(0f); if (sx > -hitPx) { drawRect(Pal.green, Offset(sx, 2f), androidx.compose.ui.geometry.Size(hitPx * 0.7f, top - 10f)); drawLine(Pal.green, Offset(sx, 2f), Offset(sx, H - 6f), 3f) }
            val ex = xOf(len); if (ex < W + hitPx) { drawRect(Pal.red, Offset(ex - hitPx * 0.7f, 2f), androidx.compose.ui.geometry.Size(hitPx * 0.7f, top - 10f)); drawLine(Pal.red, Offset(ex - 1.5f, 2f), Offset(ex - 1.5f, H - 6f), 3f) }
            val pr = if (t.playing == s) ui.snap[Native.SNAP_HDR + t.id * Native.SNAP_TRK + 4] else -1f
            if (pr >= 0f) { val x = xOf(pr * len); if (x in 0f..W) drawLine(Pal.red, Offset(x, top), Offset(x, H - 6f), 2f) }
            // мини-карта: какая часть клипа сейчас в окне
            drawRect(Pal.dim.copy(alpha = 0.25f), Offset(0f, H - 5f), androidx.compose.ui.geometry.Size(W, 5f))
            drawRect(Pal.orange.copy(alpha = 0.8f), Offset(vs / len * W, H - 5f), androidx.compose.ui.geometry.Size(W / zoom, 5f))
        }
    }
    // панель точной подстройки выбранного маркера
    val hasSel = sel in clip.markers.indices
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (hasSel) L("Маркер ${sel + 1}", "Marker ${sel + 1}") else L("маркер не выбран", "no marker selected"), color = if (hasSel) Pal.yellow else Pal.dim, fontSize = 10.sp, modifier = Modifier.width(78.dp))
        Btn("−1/16", false, Modifier.weight(1f).height(28.dp)) { nudge(-0.0625f) }
        Btn("+1/16", false, Modifier.weight(1f).height(28.dp)) { nudge(0.0625f) }
        Btn("Snap to Transient", false, Modifier.weight(2.2f).height(28.dp), Pal.yellow) {
            val i = sel; if (i in clip.markers.indices && trBeats.isNotEmpty()) { val m = clip.markers[i]; val tb = trBeats.minByOrNull { abs(it - m.second) }!!; clip.markers[i] = m.first to tb; ui.pushMarkers(t, s) }
        }
        Btn("Delete Marker", false, Modifier.weight(2f).height(28.dp), Pal.red) { val i = sel; if (i in clip.markers.indices) { clip.markers.removeAt(i); sel = -1; ui.pushMarkers(t, s) } }
        Btn("Reset Warping", false, Modifier.weight(2f).height(28.dp), Pal.red) { clip.markers.clear(); sel = -1; ui.pushMarkers(t, s) }
    }
    // обрезка: курсор ставится тапом по волне
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (cursor >= 0f) L("Курсор ${fmtBeat(cursor)}", "Cursor ${fmtBeat(cursor)}") else L("тап по волне — курсор", "tap wave = cursor"), color = if (cursor >= 0f) Color.White else Pal.dim, fontSize = 10.sp, modifier = Modifier.width(78.dp))
        Btn(L("◀ Начало тут", "◀ Start here"), false, Modifier.weight(2f).height(28.dp), Pal.green) { if (cursor >= 0f) { ui.trimStartAt(t, s, cursor); cursor = -1f } else ui.message = L("Сначала тапните по волне, чтобы поставить курсор", "Tap the waveform first to place the cursor") }
        Btn(L("Конец тут ▶", "End here ▶"), false, Modifier.weight(2f).height(28.dp), Pal.red) { if (cursor >= 0f) { ui.trimEndAt(t, s, cursor); cursor = -1f } else ui.message = L("Сначала тапните по волне, чтобы поставить курсор", "Tap the waveform first to place the cursor") }
        if (clip.type == 1) Btn(L("Петля тут", "Loop here"), loopSt >= 0f && loopSt > 0.001f, Modifier.weight(2f).height(28.dp), Pal.blue) {
            if (cursor >= 0f && cursor <= len - 0.25f) { ui.setClip(t, s, Native.C_LSTART, cursor); cursor = -1f } else if (cursor < 0f) ui.setClip(t, s, Native.C_LSTART, 0f) else ui.message = L("Курсор слишком близко к концу", "Cursor too close to the end")
        }
        Btn("÷2", false, Modifier.weight(1f).height(28.dp), Pal.orange) { ui.scaleClipLen(t, s, 0.5f) }
        Btn("×2", false, Modifier.weight(1f).height(28.dp), Pal.orange) { ui.scaleClipLen(t, s, 2f) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        Btn("Loop", loopOn, Modifier.weight(1f).height(28.dp), Pal.green) { ui.setClip(t, s, Native.C_LOOP, if (loopOn) 0f else 1f) }
        Btn("Crop", false, Modifier.weight(1f).height(28.dp), Pal.orange) { ui.cropClip(t, s) }
        Btn("Duplicate Loop", false, Modifier.weight(2f).height(28.dp), Pal.orange) { ui.duplicateLoop(t, s) }
        Btn("Re-detect", false, Modifier.weight(1.4f).height(28.dp)) { Native.detectTransients(t.id, s, 0.5f); ui.message = L("Транзиенты пересчитаны", "Transients re-detected") }
    }
    Text("${clip.markers.size} warp marker(s) • ${trBeats.size} transient(s) • ${L("длина", "length")} ${String.format(java.util.Locale.US, "%.2f", len)} ${L("долей", "beats")}", color = Pal.dim, fontSize = 9.sp)
}

@Composable
private fun ClipParams(ui: UiState, t: TrackUi, s: Int, clip: ClipUi) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ClipParamsRow(ui, t, s, clip)
        if (clip.type == 1) SamplerSection(ui, t, s, clip)
        if (clip.type == 1) AudioToMidiSection(ui, t, s)
    }
}

/** Режим сэмплера аудиоклипа (по механике Simpler): Classic / One-Shot / Slice и нарезка по транзиентам, сетке или регионам. */
@Composable
private fun SamplerSection(ui: UiState, t: TrackUi, s: Int, clip: ClipUi) {
    var playMode by remember { mutableIntStateOf(2) }
    var sliceBy by remember { mutableIntStateOf(0) }
    var sens by remember { mutableFloatStateOf(0.5f) }
    var regions by remember { mutableIntStateOf(8) }
    val sliceNames = listOf("Slice by: Transients", "Slice by: 1/4 beat", "Slice by: 1/8 beat", "Slice by: 1/16 beat", "Slice by: Regions")
    Column(Modifier.fillMaxWidth().background(Pal.panel).padding(6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text("SAMPLER MODE", color = Pal.blue, fontSize = 10.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Chooser(listOf("Classic (keys, loop)", "One-Shot", "Slice (keys from C1)"), playMode, { playMode = it }, Modifier.weight(1f))
            if (playMode == 2) Chooser(sliceNames, sliceBy, { sliceBy = it }, Modifier.weight(1f))
        }
        if (playMode == 2 && sliceBy == 0) ParamRow("Sensitivity", sens, "${(sens * 100).toInt()}%", { sens = it }, Pal.blue)
        if (playMode == 2 && sliceBy == 4) ParamRow("Regions", (regions - 2) / 62f, "$regions", { regions = 2 + (it * 62f).roundToInt() }, Pal.blue)
        Btn("\u2192 Sampler track", false, Modifier.fillMaxWidth().height(26.dp), Pal.blue) { ui.clipToSampler(t, s, playMode, sliceBy, regions, sens) }
        Text("Creates a MIDI track with a Sampler that holds this clip. Slice mode also writes a MIDI clip with one note per slice (C1 and up), so the loop plays like the original and the slices can be rearranged.", fontSize = 9.sp, color = Pal.dim)
    }
}

@Composable
private fun ClipParamsRow(ui: UiState, t: TrackUi, s: Int, clip: ClipUi) {
    val i = clip.info
    fun g(p: Int) = i[CLIP_IDX[p] ?: 0]
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowColumn(Modifier.fillMaxWidth(), gap = 3.dp) {
            if (clip.type == 1) {
                Text("WARP", color = Pal.orange, fontSize = 10.sp)
                Chooser(Names.warp.mapIndexed { k, n -> if (k == 2) "Beats (WSOLA)" else if (k == 3) "Tones (WSOLA)" else n }, g(Native.C_WARP).toInt(), { ui.setClip(t, s, Native.C_WARP, it.toFloat()); if (it == 2) Native.detectTransients(t.id, s, 0.5f) })
                val bpmV = g(Native.C_BPM)
                ParamRow("Source BPM", ((bpmV - 20f) / 400f).coerceIn(0f, 1f), String.format(java.util.Locale.US, "%.2f", bpmV), { ui.setClip(t, s, Native.C_BPM, Math.round((20f + it * 400f) * 10f) / 10f) }, Pal.orange, null, false,
                    NumEdit(bpmV, 20f, 420f, "BPM", 2, 1f, 0.1f, listOf("÷2" to { v: Float -> v / 2f }, "×2" to { v: Float -> v * 2f }, "=Project" to { _: Float -> ui.bpm })) { ui.setClip(t, s, Native.C_BPM, it) })
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Btn("BPM ÷2", false, Modifier.weight(1f).height(24.dp)) { ui.setClip(t, s, Native.C_BPM, (bpmV / 2f).coerceIn(20f, 420f)) }
                    Btn("BPM ×2", false, Modifier.weight(1f).height(24.dp)) { ui.setClip(t, s, Native.C_BPM, (bpmV * 2f).coerceIn(20f, 420f)) }
                    Btn("−1", false, Modifier.width(30.dp).height(24.dp)) { ui.setClip(t, s, Native.C_BPM, (bpmV - 1f).coerceIn(20f, 420f)) }
                    Btn("+1", false, Modifier.width(30.dp).height(24.dp)) { ui.setClip(t, s, Native.C_BPM, (bpmV + 1f).coerceIn(20f, 420f)) }
                }
                val stV = g(Native.C_START); val maxSt = max(0.25f, i[3] / (60f * 48000f / max(20f, i[2])))
                ParamRow("Start", (stV / 16f).coerceIn(0f, 1f), String.format(java.util.Locale.US, "%.2f", stV), { ui.setClip(t, s, Native.C_START, (it * 16f * 4).roundToInt() / 4f) }, Pal.orange, null, false,
                    NumEdit(stV, 0f, maxSt, "beats", 3, 0.25f, 0.0625f) { ui.setClip(t, s, Native.C_START, it) })
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Btn("Reverse", g(Native.C_REVERSE) > 0.5f, Modifier.weight(1f).height(24.dp)) { ui.setClip(t, s, Native.C_REVERSE, if (g(Native.C_REVERSE) > 0.5f) 0f else 1f) }
                }
                Text("LENGTH", color = Pal.orange, fontSize = 10.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    for (b in intArrayOf(1, 2, 4, 8, 16)) Btn("$b", abs(g(Native.C_LEN) - b * 4f) < 0.01f, Modifier.weight(1f).height(24.dp)) { ui.setClipLen(t, s, b * 4f) }
                    Btn("÷2", false, Modifier.weight(1f).height(24.dp), Pal.orange) { ui.scaleClipLen(t, s, 0.5f) }
                    Btn("×2", false, Modifier.weight(1f).height(24.dp), Pal.orange) { ui.scaleClipLen(t, s, 2f) }
                }
                val lenV = g(Native.C_LEN)
                val lsV = g(Native.C_LSTART)
                ParamRow("Loop Start", (lsV / max(0.25f, lenV)).coerceIn(0f, 1f), String.format(java.util.Locale.US, "%.2f", lsV), { ui.setClip(t, s, Native.C_LSTART, (Math.round(it * lenV * 16f) / 16f).coerceIn(0f, max(0f, lenV - 0.25f))) }, Pal.blue, null, false,
                    NumEdit(lsV, 0f, max(0f, lenV - 0.25f), "beats", 3, 0.25f, 0.0625f) { ui.setClip(t, s, Native.C_LSTART, it) })
                val fdV = g(Native.C_FADE); val fiV = g(Native.C_FADEIN)
                ParamRow("Fade / Xfade", (fdV / 50f).coerceIn(0f, 1f), String.format(java.util.Locale.US, "%.1f ms", fdV), { ui.setClip(t, s, Native.C_FADE, Math.round(it * 500f) / 10f) }, Pal.blue, null, false,
                    NumEdit(fdV, 0f, 50f, "ms", 1, 1f, 0.1f) { ui.setClip(t, s, Native.C_FADE, it) })
                ParamRow("Fade In", (fiV / 200f).coerceIn(0f, 1f), String.format(java.util.Locale.US, "%.0f ms", fiV), { ui.setClip(t, s, Native.C_FADEIN, Math.round(it * 200f).toFloat()) }, Pal.blue, null, false,
                    NumEdit(fiV, 0f, 200f, "ms", 0, 10f, 1f) { ui.setClip(t, s, Native.C_FADEIN, it) })
                ParamRow(L("Длина, доли", "Length, beats"), (lenV / 64f).coerceIn(0f, 1f), String.format(java.util.Locale.US, "%.2f", lenV), { ui.setClipLen(t, s, Math.round(it * 64f * 4f) / 4f) }, Pal.orange, null, false,
                    NumEdit(lenV, 0.25f, ui.clipMaxLen(t, s), "beats", 2, 4f, 0.25f, listOf("÷2" to { v: Float -> v / 2f }, "×2" to { v: Float -> v * 2f })) { ui.setClipLen(t, s, it) })
            } else {
                Text("CLIP", color = Pal.orange, fontSize = 10.sp)
                val lenV = g(Native.C_LEN); val stV = g(Native.C_START); val lsV = g(Native.C_LSTART)
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    for (b in intArrayOf(1, 2, 4, 8, 16)) Btn("$b", abs(lenV - b * 4f) < 0.01f, Modifier.weight(1f).height(26.dp)) { ui.setClipLen(t, s, b * 4f) }
                    Btn("÷2", false, Modifier.weight(1f).height(26.dp), Pal.orange) { ui.scaleClipLen(t, s, 0.5f) }
                    Btn("×2", false, Modifier.weight(1f).height(26.dp), Pal.orange) { ui.scaleClipLen(t, s, 2f) }
                }
                ParamRow(L("Длина, доли", "Length, beats"), (lenV / 64f).coerceIn(0f, 1f), String.format(java.util.Locale.US, "%.2f", lenV), { ui.setClipLen(t, s, Math.round(it * 64f * 4f) / 4f) }, Pal.orange, null, false,
                    NumEdit(lenV, 0.25f, 128f, "beats", 2, 4f, 0.25f, listOf("÷2" to { v: Float -> v / 2f }, "×2" to { v: Float -> v * 2f })) { ui.setClipLen(t, s, it) })
                ParamRow("Start", (stV / 64f).coerceIn(0f, 1f), String.format(java.util.Locale.US, "%.2f", stV), { ui.setMidiRegion(t, s, Math.round(it * 64f * 4f) / 4f, stV + lenV, stV + lsV) }, Pal.green, null, false,
                    NumEdit(stV, 0f, 127f, "beats", 3, 0.25f, 0.0625f) { ui.setMidiRegion(t, s, it, stV + lenV, stV + lsV) })
                ParamRow("Loop Start", (lsV / max(0.25f, lenV)).coerceIn(0f, 1f), String.format(java.util.Locale.US, "%.2f", lsV), { ui.setClip(t, s, Native.C_LSTART, (Math.round(it * lenV * 16f) / 16f).coerceIn(0f, max(0f, lenV - 0.25f))) }, Pal.blue, null, false,
                    NumEdit(lsV, 0f, max(0f, lenV - 0.25f), "beats", 3, 0.25f, 0.0625f) { ui.setClip(t, s, Native.C_LSTART, it) })
            }
            ParamRow("Transpose", (g(Native.C_TRANSPOSE) + 12f) / 24f, String.format("%+.0f st", g(Native.C_TRANSPOSE)), { ui.setClip(t, s, Native.C_TRANSPOSE, (it * 24f - 12f).roundToInt().toFloat()) }, Pal.orange, 0.5f, true,
                NumEdit(g(Native.C_TRANSPOSE), -12f, 12f, "st", 0, 1f, 1f, listOf("0" to { _: Float -> 0f }, "+12" to { v: Float -> v + 12f }, "−12" to { v: Float -> v - 12f })) { ui.setClip(t, s, Native.C_TRANSPOSE, it.roundToInt().toFloat()) })
            if (clip.type == 1) ParamRow("Detune", (g(Native.C_DETUNE) + 50f) / 100f, String.format("%+.0f ct", g(Native.C_DETUNE)), { ui.setClip(t, s, Native.C_DETUNE, (it * 100f - 50f).roundToInt().toFloat()) }, Pal.orange, 0.5f, true,
                NumEdit(g(Native.C_DETUNE), -50f, 50f, "ct", 0, 5f, 1f, listOf("0" to { _: Float -> 0f })) { ui.setClip(t, s, Native.C_DETUNE, it.roundToInt().toFloat()) })
            if (clip.type == 1) {
                Chooser(Names.clipEnv, g(Native.C_ENV).toInt(), { ui.setClip(t, s, Native.C_ENV, it.toFloat()) })
                if (g(Native.C_ENV) > 0.5f) ParamRow("Env depth", g(Native.C_ENVD), "${(g(Native.C_ENVD) * 100).toInt()}%", { ui.setClip(t, s, Native.C_ENVD, it) }, Pal.orange)
            }
            ParamRow(if (clip.type == 2) "Velocity" else "Gain", ((g(Native.C_GAIN) + 24f) / 36f).coerceIn(0f, 1f), String.format("%+.1f dB", g(Native.C_GAIN)), { ui.setClip(t, s, Native.C_GAIN, it * 36f - 24f) }, Pal.orange, 24f / 36f, false,
                NumEdit(g(Native.C_GAIN), -24f, 12f, "dB", 1, 1f, 0.1f, listOf("0 dB" to { _: Float -> 0f })) { ui.setClip(t, s, Native.C_GAIN, it) })
        }
        FlowColumn(Modifier.fillMaxWidth(), gap = 3.dp) {
            Text("LAUNCH  •  NEXT ACTIONS", color = Pal.green, fontSize = 10.sp)
            Chooser(Names.launchMode, g(Native.C_LMODE).toInt(), { ui.setClip(t, s, Native.C_LMODE, it.toFloat()) })
            Chooser(Names.legato, g(Native.C_LEGATO).toInt(), { ui.setClip(t, s, Native.C_LEGATO, it.toFloat()) })
            Chooser(listOf("Global quant") + Names.quant, if (g(Native.C_LQ) >= 255f) 0 else g(Native.C_LQ).toInt() + 1, { ui.setClip(t, s, Native.C_LQ, if (it == 0) 255f else (it - 1).toFloat()) })
            Chooser(Names.release.map { "Release: $it" }, g(Native.C_RELEASE).toInt(), { ui.setClip(t, s, Native.C_RELEASE, it.toFloat()) })
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Chooser(Names.actions.map { "A: $it" }, g(Native.C_ACTA).toInt(), { ui.setClip(t, s, Native.C_ACTA, it.toFloat()) }, Modifier.weight(1f), Pal.panel2)
                Chooser(Names.actions.map { "B: $it" }, g(Native.C_ACTB).toInt(), { ui.setClip(t, s, Native.C_ACTB, it.toFloat()) }, Modifier.weight(1f), Pal.panel2)
            }
            ParamRow("Chance A", g(Native.C_CHANCE) / 100f, "${g(Native.C_CHANCE).toInt()}%", { ui.setClip(t, s, Native.C_CHANCE, (it * 100f).roundToInt().toFloat()) }, Pal.green)
            ParamRow("Repeats", (g(Native.C_REPEATS) - 1f) / 15f, "${g(Native.C_REPEATS).toInt()}x", { ui.setClip(t, s, Native.C_REPEATS, 1f + (it * 15f).roundToInt()) }, Pal.green)
        }
    }
}

@Composable
private fun SceneParams(ui: UiState, s: Int) {
    if (s >= 32) return
    val v = ui.project[20 + s]
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("SCENE ${s + 1} tempo", color = Pal.dim, fontSize = 10.sp, modifier = Modifier.width(100.dp))
        Btn("Off", v <= 20f, Modifier.width(36.dp).height(22.dp)) { ui.setSceneBpm(s, 0f) }
        HSlider(((if (v > 20f) v else ui.bpm) - 60f) / 140f, { ui.setSceneBpm(s, 60f + it * 140f) }, Modifier.weight(1f).height(14.dp), Pal.yellow)
        Text(if (v > 20f) String.format("%.1f", v) else "—", color = Pal.text, fontSize = 10.sp, modifier = Modifier.width(44.dp))
    }
}

/** Audio -> MIDI: напетую мелодию или битбокс превращает в MIDI-клип на новой дорожке. */
@Composable
private fun AudioToMidiSection(ui: UiState, t: TrackUi, s: Int) {
    var mode by remember { mutableIntStateOf(0) }
    var sens by remember { mutableFloatStateOf(0.5f) }
    var gridIdx by remember { mutableIntStateOf(3) }
    var snap by remember { mutableStateOf(true) }
    Column(Modifier.fillMaxWidth().background(Pal.panel).padding(6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text("AUDIO \u2192 MIDI", color = Pal.green, fontSize = 10.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Chooser(listOf("Melody (pitch)", "Drums (Kick/Snare/Hat)"), mode, { mode = it }, Modifier.weight(1f))
            Chooser(listOf("Off", "1/64", "1/32", "1/16", "1/8", "1/4"), gridIdx, { gridIdx = it }, Modifier.weight(1f))
        }
        ParamRow("Sensitivity", sens, "${(sens * 100).toInt()}%", { sens = it }, Pal.green)
        if (mode == 0) Btn("Snap to project key", snap, Modifier.fillMaxWidth().height(24.dp), Pal.green) { snap = !snap }
        Btn("\u2192 MIDI track", false, Modifier.fillMaxWidth().height(26.dp), Pal.green) { ui.audioToMidi(t, s, mode == 1, sens, gridIdx, snap) }
        Text(L("Мелодия: определяет высоту тона и длительность нот (одна нота за раз), притягивает к тональности проекта. Ударные: Kick 36, Snare 38, Hi-Hat 42 по атакам и спектру.", "Melody: detects pitch and note length (one note at a time) and can snap to the project key. Drums: Kick 36, Snare 38, Hi-Hat 42 from attacks and spectrum."), fontSize = 9.sp, color = Pal.dim)
    }
}
