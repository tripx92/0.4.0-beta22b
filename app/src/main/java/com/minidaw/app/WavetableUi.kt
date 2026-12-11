package com.minidaw.app

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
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

/** Идентификаторы расширенных параметров Wavetable (зеркало enum WtExt в Wavetable.h). */
object Wt {
    const val N = 640; const val SLOTS = 16; const val MTX2 = 350; const val MSEG = 380; const val FXR = 500; const val MTX_SLOTS = 24; const val BUILTIN = 8
    const val TAB_A = 0; const val TAB_B = 1; const val OCT_A = 2; const val OCT_B = 3; const val SEMI_A = 4; const val SEMI_B = 5; const val LEVEL_A = 6; const val FINE_A = 7
    const val WARP_A = 8; const val WARP_B = 9; const val WARPAMT_B = 10; const val PHASE_A = 11; const val PHASE_B = 12; const val RANDPH = 13
    const val SUB_WAVE = 14; const val SUB_OCT = 15; const val NOISE = 16; const val NOISE_COLOR = 17; const val U_BLEND = 18; const val U_SPREAD = 19
    const val F1_TYPE = 21; const val F1_DRIVE = 22; const val F2_TYPE = 23; const val F2_CUT = 24; const val F2_RES = 25; const val F2_ENV = 26; const val F_ROUTE = 27; const val F_KEY = 28; const val F_VELCUT = 29; const val VEL_AMP = 30
    const val E2_A = 31; const val E3_A = 35; const val LFO0 = 40; const val MODE = 72; const val GLIDE = 73; const val BEND = 74; const val MODW = 75; const val TRANSPOSE = 76; const val MTX = 80; const val LFOSHAPE = 140
    const val TAB_C = 280; const val OCT_C = 281; const val SEMI_C = 282; const val LEVEL_C = 283; const val FINE_C = 284; const val WARP_C = 285; const val WARPAMT_C = 286; const val PHASE_C = 287; const val POS_C = 288
    const val OSCMODE = 290; const val GR = 300; const val G_POS = 0; const val G_SIZE = 1; const val G_DENS = 2; const val G_SPRAY = 3; const val G_JIT = 4; const val G_ROOT = 5; const val G_LOOP = 6; const val G_LS = 7; const val G_LE = 8; const val G_REV = 9; const val G_STRIDE = 10
    const val ATK_LVL = 330; const val ATK_FOLLOW = 331; const val ATK_TUNE = 332; const val ATK_LEN = 333; const val ATK_ROOT = 334; const val NOISE_DEC = 335; const val NOISE_LP = 336
    val builtin = listOf("Basic Shapes", "PWM Sweep", "Digital Sweep", "Vowels", "Metal FM", "Growl", "Glass Bell", "Organ Draw")
    val warp = listOf("Off", "Bend +", "Bend −", "Sync", "Mirror", "Squeeze", "FM ← other", "RM × other")
    val filt = listOf("LP 12", "LP 24", "HP 12", "HP 24", "BP", "Notch", "Peak", "Comb")
    val sub = listOf("Sine", "Triangle", "Square", "Saw")
    val lfoShape = listOf("Sine", "Tri", "Saw ↑", "Saw ↓", "Square", "S&H", "Smooth", "Custom", "MSEG")
    fun mtx(s: Int) = if (s < 16) MTX + s * 3 else MTX2 + (s - 16) * 3
    val lfoDiv = listOf("1/16", "1/8", "1/8.", "1/4", "1/4.", "1/2", "1 bar", "2 bars", "4 bars")
    val src = listOf("Off", "LFO 1", "LFO 2", "LFO 3", "LFO 4", "Env 2", "Env 3", "Velocity", "Key", "Mod Wheel", "Random")
    val dst = listOf("Off", "Pos A", "Pos B", "Pitch", "Pitch A", "Pitch B", "Level A", "Level B", "Sub", "Cutoff 1", "Reso 1", "Cutoff 2", "Reso 2", "Warp A", "Warp B", "Unison Detune", "Volume", "Pan", "Noise", "Drive", "Pos C", "Pitch C", "Level C", "Grain Size", "Grain Density", "Attack")
}

private fun f2(v: Float) = String.format(java.util.Locale.US, "%.2f", v)
private fun timeOf(v: Float) = 0.001f * 8000f.pow(v.coerceIn(0f, 1f))
private fun timeTxt(v: Float): String { val s = timeOf(v); return if (s < 1f) String.format(java.util.Locale.US, "%.0f ms", s * 1000f) else String.format(java.util.Locale.US, "%.2f s", s) }
private fun cutHz(v: Float) = 20f * 1000f.pow(v.coerceIn(0f, 1f))
private fun hzTxt(h: Float) = if (h >= 1000f) String.format(java.util.Locale.US, "%.2f kHz", h / 1000f) else String.format(java.util.Locale.US, "%.0f Hz", h)

/** Параметр p[0..15] инструмента с натуральным отображением и ручным вводом. kind: 0 доли, 1 время, 2 частота среза, 3 unison-голоса, 4 detune (cents), 5 проценты. */
@Composable
private fun PRow(ui: UiState, t: TrackUi, i: Int, name: String, kind: Int = 5, color: Color = Pal.orange) {
    val v = t.cfg[25 + i]
    val set = { x: Float -> ui.setInst(t, i, x.coerceIn(0f, 1f)) }
    when (kind) {
        1 -> ParamRow(name, v, timeTxt(v), { set(it) }, color, null, false, NumEdit(timeOf(v), 0.001f, 8f, "s", 3, 0.1f, 0.01f) { s -> set(ln(s / 0.001f) / ln(8000f)) })
        2 -> ParamRow(name, v, hzTxt(cutHz(v)), { set(it) }, color, null, false, NumEdit(cutHz(v), 20f, 20000f, "Hz", 0, 100f, 10f) { h -> set(ln(h / 20f) / ln(1000f)) })
        3 -> { val n = 1 + (v * 15f).roundToInt(); ParamRow(name, v, "$n", { set(it) }, color, 0f, false, NumEdit(n.toFloat(), 1f, 16f, "", 0, 1f, 1f) { x -> set((x - 1f) / 15f) }) }
        4 -> { val c = v * v * 100f; ParamRow(name, v, String.format(java.util.Locale.US, "%.0f ct", c), { set(it) }, color, null, false, NumEdit(c, 0f, 100f, "cents", 0, 5f, 1f) { x -> set(sqrt(x / 100f)) }) }
        else -> ParamRow(name, v, String.format(java.util.Locale.US, "%.0f%%", v * 100f), { set(it) }, color, null, false, NumEdit(v * 100f, 0f, 100f, "%", 0, 5f, 1f) { x -> set(x / 100f) })
    }
}

/** Расширенный параметр: диапазон lo..hi в натуральных единицах; bip - от центра. */
@Composable
private fun XRow(ui: UiState, t: TrackUi, id: Int, name: String, lo: Float, hi: Float, unit: String = "", dec: Int = 2, step: Float = (hi - lo) / 20f, color: Color = Pal.orange, bip: Boolean = false, def: Float? = null) {
    val v = t.wtX[id]
    ParamRow(name, ((v - lo) / (hi - lo)).coerceIn(0f, 1f), String.format(java.util.Locale.US, "%.${dec}f", v) + (if (unit.isEmpty()) "" else " $unit"), { ui.setExt(t, id, lo + (hi - lo) * it) }, color,
        def?.let { (it - lo) / (hi - lo) }, bip, NumEdit(v, lo, hi, unit, dec, step, step / 10f) { ui.setExt(t, id, it) })
}
@Composable
private fun XTime(ui: UiState, t: TrackUi, id: Int, name: String, color: Color = Pal.orange) {
    val v = t.wtX[id]
    ParamRow(name, v, timeTxt(v), { ui.setExt(t, id, it) }, color, null, false, NumEdit(timeOf(v), 0.001f, 8f, "s", 3, 0.1f, 0.01f) { s -> ui.setExt(t, id, ln(s / 0.001f) / ln(8000f)) })
}
@Composable
private fun XPick(ui: UiState, t: TrackUi, id: Int, label: String, options: List<String>, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, fontSize = 10.sp, color = Pal.dim, modifier = Modifier.width(64.dp))
        Chooser(options, t.wtX[id].roundToInt(), { ui.setExt(t, id, it.toFloat()) }, Modifier.weight(1f))
    }
}
@Composable
private fun XToggle(ui: UiState, t: TrackUi, id: Int, label: String, modifier: Modifier = Modifier) {
    Btn(label, t.wtX[id] > 0.5f, modifier.height(24.dp)) { ui.setExt(t, id, if (t.wtX[id] > 0.5f) 0f else 1f) }
}

@Composable
private fun Card(title: String, color: Color = Pal.orange, content: @Composable () -> Unit) {
    FlowColumn(Modifier.fillMaxWidth().background(Pal.panel2, androidx.compose.foundation.shape.RoundedCornerShape(3.dp)).padding(5.dp), gap = 2.dp) {
        Text(title, fontSize = 10.sp, color = color); content()
    }
}

private fun slotNames(t: TrackUi): List<String> = t.wtRev.let { Wt.builtin } + (0 until 8).map { k -> val n = t.wtName[8 + k]; if (n.isEmpty()) "User ${k + 1} (empty)" else "User ${k + 1}: $n" }

/** График кадра (форма волны) или спектра выбранной таблицы; касание переключает вид. */
@Composable
private fun TableScope(t: TrackUi, slot: Int, pos: Float, modifier: Modifier, onPos: ((Float) -> Unit)? = null) {
    var spec by remember { mutableStateOf(false) }
    val curPos by rememberUpdatedState(pos); val cb by rememberUpdatedState(onPos)
    val q = (pos * 200f).roundToInt()
    val wave = remember(t.id, slot, q, t.wtRev, spec) {
        if (spec) { val a = FloatArray(128); if (Native.tableSpectrum(t.id, slot, q / 200f, a)) a else null }
        else { val a = FloatArray(2048); if (Native.tableFrame(t.id, slot, q / 200f, a)) a else null }
    }
    Canvas(modifier.background(Pal.bg, androidx.compose.foundation.shape.RoundedCornerShape(2.dp)).pointerInput(Unit) { detectTapGestures { spec = !spec } }
        .pointerInput(Unit) { var cur = 0f; detectVerticalDragGestures(onDragStart = { cur = curPos }) { ch, dy -> ch.consume(); cur = (cur - dy / 180.dp.toPx()).coerceIn(0f, 1f); cb?.invoke(cur) } }) {
        val w = size.width; val h = size.height
        drawLine(Pal.panel2, Offset(0f, h / 2), Offset(w, h / 2), 1f)
        if (wave == null) return@Canvas
        if (spec) { val bw = w / 128f; for (i in 0 until 128) { val bh = wave[i] * (h - 4f); drawRect(Pal.orange, Offset(i * bw, h - bh), androidx.compose.ui.geometry.Size(max(1f, bw - 1f), bh)) } }
        else {
            val p = Path(); val n = 256
            for (i in 0..n) { val v = wave[(i * 2047 / n).coerceIn(0, 2047)]; val x = w * i / n; val y = h / 2 - v * (h / 2 - 3f); if (i == 0) p.moveTo(x, y) else p.lineTo(x, y) }
            drawPath(p, Pal.orange, style = Stroke(2f))
        }
    }
}

@Composable
fun WavetablePanel(ui: UiState, t: TrackUi, full: Boolean = false) {
    var tab by remember(t.id) { mutableIntStateOf(0) }
    LaunchedEffect(t.id, t.instType) { ui.refreshExt(t) }
    WtKnobPage(ui, t)
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.fillMaxWidth()) {
        for ((i, n) in listOf("OSC", "FILTER", "MOD", "MATRIX", "FX", "GLOBAL").withIndex()) Btn(n, tab == i, Modifier.weight(1f).height(24.dp), Pal.orange) { tab = i }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when (tab) {
            0 -> OscTab(ui, t)
            1 -> FilterTab(ui, t)
            2 -> ModTab(ui, t)
            3 -> MatrixTab(ui, t)
            4 -> WtFxTab(ui, t)
            else -> GlobalTab(ui, t)
        }
    }
}

@Composable
private fun OscCard(ui: UiState, t: TrackUi, osc: Int) {
    val a = osc == 0
    val tabId = if (a) Wt.TAB_A else Wt.TAB_B; val slot = t.wtX[tabId].roundToInt().coerceIn(0, Wt.SLOTS - 1)
    val posI = if (a) 0 else 1; val pos = t.cfg[25 + posI]
    var editing by remember(t.id, osc) { mutableStateOf(false) }
    var impMode by remember { mutableIntStateOf(0) }; var impFs by remember { mutableIntStateOf(0) }; var impSlot by remember { mutableIntStateOf(8) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u: Uri? ->
        if (u != null) {
            try { ui.ctx.contentResolver.takePersistableUriPermission(u, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Throwable) {}
            ui.importTable(t, impSlot, u, impMode, intArrayOf(0, 2048, 1024, 512, 256)[impFs]); ui.setExt(t, tabId, impSlot.toFloat())
        }
    }
    Card(if (a) "OSC A" else "OSC B", if (a) Pal.orange else Pal.blue) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Chooser(slotNames(t), slot, { ui.setExt(t, tabId, it.toFloat()) }, Modifier.fillMaxWidth())
                PRow(ui, t, posI, "Position", 5, if (a) Pal.orange else Pal.blue)
            }
            TableScope(t, slot, pos, Modifier.width(130.dp).height(62.dp)) { ui.setInst(t, posI, it) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Chooser(listOf("Frames", "Spectral"), impMode, { impMode = it }, Modifier.width(80.dp))
            Chooser(listOf("Auto", "2048", "1024", "512", "256"), impFs, { impFs = it }, Modifier.width(64.dp))
            Btn(L("Импорт WAV → таблица", "Import WAV → table"), false, Modifier.weight(1f).height(24.dp), Pal.green) {
                impSlot = if (slot >= Wt.BUILTIN) slot else (Wt.BUILTIN until Wt.SLOTS).firstOrNull { t.wtSrc[it].isEmpty() } ?: Wt.BUILTIN; pick.launch(arrayOf("audio/*"))
            }
        }
        Btn(if (editing) L("Закрыть редактор таблиц", "Close table editor") else L("Редактор таблицы…", "Edit table…"), editing, Modifier.fillMaxWidth().height(24.dp), Pal.green) { editing = !editing }
        if (editing) TableEditor(ui, t, slot, tabId)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Column(Modifier.weight(1f)) { XPick(ui, t, if (a) Wt.WARP_A else Wt.WARP_B, "Warp", Wt.warp) }
        }
        if (a) PRow(ui, t, 14, "Warp amount", 5, Pal.orange) else XRow(ui, t, Wt.WARPAMT_B, "Warp amount", 0f, 1f, "", 2, 0.05f, Pal.blue)
        XRow(ui, t, if (a) Wt.OCT_A else Wt.OCT_B, "Octave", -3f, 3f, "", 0, 1f, if (a) Pal.orange else Pal.blue, true, 0f)
        XRow(ui, t, if (a) Wt.SEMI_A else Wt.SEMI_B, "Semitones", -12f, 12f, "st", 0, 1f, if (a) Pal.orange else Pal.blue, true, 0f)
        if (a) { XRow(ui, t, Wt.FINE_A, "Fine", -50f, 50f, "ct", 0, 5f, Pal.orange, true, 0f); XRow(ui, t, Wt.LEVEL_A, "Level", 0f, 1f, "", 2, 0.05f) }
        else { PRow(ui, t, 3, "Fine (±0.5 st)", 5, Pal.blue); PRow(ui, t, 2, "Level", 5, Pal.blue) }
        XRow(ui, t, if (a) Wt.PHASE_A else Wt.PHASE_B, "Start phase", 0f, 1f, "", 2, 0.05f, if (a) Pal.orange else Pal.blue)
    }
}

@Composable
private fun OscTab(ui: UiState, t: TrackUi) {
    OscCard(ui, t, 0); OscCard(ui, t, 1); OscCCard(ui, t)
    SourceCard(ui, t); AttackCard(ui, t)
    Card("SUB / NOISE", Pal.green) {
        PRow(ui, t, 4, "Sub level", 5, Pal.green); XPick(ui, t, Wt.SUB_WAVE, "Sub wave", Wt.sub)
        XRow(ui, t, Wt.SUB_OCT, "Sub octave", -2f, -1f, "", 0, 1f, Pal.green)
        XRow(ui, t, Wt.NOISE, "Noise", 0f, 1f, "", 2, 0.05f, Pal.green); XRow(ui, t, Wt.NOISE_COLOR, "Noise colour", 0f, 1f, "", 2, 0.05f, Pal.green)
        val nd = t.wtX[Wt.NOISE_DEC]; ParamRow(L("Затухание шума", "Noise decay"), nd, if (nd < 0.01f) L("постоянный", "sustained") else timeTxt2(0.01f * 200f.pow(nd)), { ui.setExt(t, Wt.NOISE_DEC, it) }, Pal.green, 0f, false,
            NumEdit(0.01f * 200f.pow(nd), 0.01f, 2f, "s", 2, 0.1f, 0.01f) { sec -> ui.setExt(t, Wt.NOISE_DEC, (ln(sec / 0.01f) / ln(200f)).coerceIn(0f, 1f)) })
        XRow(ui, t, Wt.NOISE_LP, L("Срез шума", "Noise LP"), 0f, 1f, "", 2, 0.05f, Pal.green)
    }
    Card("UNISON") {
        PRow(ui, t, 5, "Voices", 3); PRow(ui, t, 6, "Detune", 4); XRow(ui, t, Wt.U_BLEND, "Blend (random)", 0f, 1f, "", 2, 0.05f); XRow(ui, t, Wt.U_SPREAD, "Stereo spread", 0f, 1f, "", 2, 0.05f)
        XToggle(ui, t, Wt.RANDPH, "Random phase on note", Modifier.fillMaxWidth())
    }
}

@Composable
private fun FilterTab(ui: UiState, t: TrackUi) {
    Card("FILTER 1") {
        XPick(ui, t, Wt.F1_TYPE, "Type", Wt.filt); PRow(ui, t, 7, "Cutoff", 2); PRow(ui, t, 8, "Resonance", 5); XRow(ui, t, Wt.F1_DRIVE, "Drive", 0f, 1f, "", 2, 0.05f)
        val e = t.cfg[25 + 9]; ParamRow("Env 2 → cutoff", e, String.format(java.util.Locale.US, "%+.0f%%", (e - 0.5f) * 160f), { ui.setInst(t, 9, it) }, Pal.orange, 0.5f, true, NumEdit((e - 0.5f) * 160f, -80f, 80f, "%", 0, 5f, 1f) { x -> ui.setInst(t, 9, x / 160f + 0.5f) })
    }
    Card("FILTER 2", Pal.blue) {
        XPick(ui, t, Wt.F2_TYPE, "Type", listOf("Off") + Wt.filt)
        XRow(ui, t, Wt.F2_CUT, "Cutoff", 0f, 1f, "", 2, 0.05f, Pal.blue); XRow(ui, t, Wt.F2_RES, "Resonance", 0f, 1f, "", 2, 0.05f, Pal.blue); XRow(ui, t, Wt.F2_ENV, "Env 2 → cutoff", -1f, 1f, "", 2, 0.05f, Pal.blue, true, 0f)
        XPick(ui, t, Wt.F_ROUTE, "Routing", listOf("Serial 1 → 2", "Parallel"))
    }
    Card("TRACKING") { XRow(ui, t, Wt.F_KEY, "Key tracking", 0f, 1f, "", 2, 0.05f); XRow(ui, t, Wt.F_VELCUT, "Velocity → cutoff", 0f, 1f, "", 2, 0.05f) }
}

@Composable
private fun EnvCard(ui: UiState, t: TrackUi, title: String, base: Int, amp: Boolean) {
    Card(title, if (amp) Pal.orange else Pal.blue) {
        if (amp) { PRow(ui, t, 10, "Attack", 1); PRow(ui, t, 11, "Decay", 1); PRow(ui, t, 12, "Sustain", 5); PRow(ui, t, 13, "Release", 1) }
        else { XTime(ui, t, base, "Attack", Pal.blue); XTime(ui, t, base + 1, "Decay", Pal.blue); XRow(ui, t, base + 2, "Sustain", 0f, 1f, "", 2, 0.05f, Pal.blue); XTime(ui, t, base + 3, "Release", Pal.blue) }
    }
}

@Composable
private fun LfoCard(ui: UiState, t: TrackUi, k: Int) {
    val b = Wt.LFO0 + k * 8; val shape = t.wtX[b + 1].roundToInt(); val sync = t.wtX[b + 2] > 0.5f
    Card("LFO ${k + 1}", Pal.green) {
        XPick(ui, t, b + 1, "Shape", Wt.lfoShape)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            XToggle(ui, t, b + 2, "Tempo sync", Modifier.weight(1f)); XToggle(ui, t, b + 4, "Retrigger", Modifier.weight(1f)); XToggle(ui, t, b + 7, "Bipolar", Modifier.weight(1f))
        }
        if (sync) XPick(ui, t, b + 3, "Rate", Wt.lfoDiv) else XRow(ui, t, b, "Rate", 0.05f, 30f, "Hz", 2, 0.5f, Pal.green)
        XRow(ui, t, b + 5, "Fade in", 0f, 1f, "", 2, 0.05f, Pal.green); XRow(ui, t, b + 6, "Start phase", 0f, 1f, "", 2, 0.05f, Pal.green)
        if (shape == 7) LfoDraw(ui, t, k)
        if (shape == 8) MsegEditor(ui, t, k)
    }
}

/** Рисуемая форма LFO: 32 точки, перетаскивание пальцем по графику. */
@Composable
private fun LfoDraw(ui: UiState, t: TrackUi, k: Int) {
    val base = Wt.LFOSHAPE + k * 32; val x = t.wtX
    val cur by rememberUpdatedState(t); val u by rememberUpdatedState(ui)
    Canvas(Modifier.fillMaxWidth().height(60.dp).background(Pal.bg).pointerInput(k) {
        fun set(p: Offset) { val i = (p.x / size.width * 32f).toInt().coerceIn(0, 31); u.setExt(cur, base + i, (1f - 2f * (p.y / size.height)).coerceIn(-1f, 1f)) }
        detectDragGestures(onDragStart = { set(it) }) { ch, _ -> ch.consume(); set(ch.position) }
    }) {
        val w = size.width; val h = size.height; drawLine(Pal.panel2, Offset(0f, h / 2), Offset(w, h / 2), 1f)
        val bw = w / 32f
        for (i in 0 until 32) { val v = x[base + i]; val y = h / 2 - v * (h / 2 - 2f); drawRect(Pal.green, Offset(i * bw + 1f, min(y, h / 2)), androidx.compose.ui.geometry.Size(bw - 2f, abs(y - h / 2).coerceAtLeast(1f))) }
    }
}

@Composable
private fun ModTab(ui: UiState, t: TrackUi) {
    EnvCard(ui, t, "ENV 1 · AMP", 0, true); EnvCard(ui, t, "ENV 2", Wt.E2_A, false); EnvCard(ui, t, "ENV 3", Wt.E3_A, false)
    for (k in 0 until 4) LfoCard(ui, t, k)
}

@Composable
private fun MatrixTab(ui: UiState, t: TrackUi) {
    Text(L("Матрица: источник → цель, глубина ±100 % (долгое нажатие на ползунок = 0)", "Matrix: source → destination, depth ±100% (long-press slider = 0)"), fontSize = 9.sp, color = Pal.dim)
    for (s in 0 until Wt.MTX_SLOTS) {
        val b = Wt.mtx(s); val amt = t.wtX[b + 2]; val srcI = t.wtX[b].roundToInt()
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${s + 1}", fontSize = 9.sp, color = Pal.dim, modifier = Modifier.width(14.dp))
            Box(Modifier.size(7.dp).background(if (srcI in 1..6) WT_SRC_COLORS[srcI] else Pal.panel2, androidx.compose.foundation.shape.CircleShape))
            Chooser(Wt.src, t.wtX[b].roundToInt(), { ui.setExt(t, b, it.toFloat()) }, Modifier.weight(1f))
            Chooser(Wt.dst, t.wtX[b + 1].roundToInt(), { ui.setExt(t, b + 1, it.toFloat()) }, Modifier.weight(1.2f))
            HSlider((amt + 1f) / 2f, { ui.setExt(t, b + 2, ((it * 2f - 1f) * 100f).roundToInt() / 100f) }, Modifier.weight(1.1f).height(22.dp), Pal.orange, true, 0.5f)
            Text(String.format(java.util.Locale.US, "%+.0f", amt * 100f), fontSize = 9.sp, color = Pal.text, modifier = Modifier.width(26.dp))
        }
    }
}

private class WtPreset(val name: String, val p: Map<Int, Float>, val x: Map<Int, Float>)
private val presets = listOf(
    WtPreset("Init", mapOf(0 to 0f, 1 to 0.5f, 2 to 0f, 3 to 0.5f, 4 to 0f, 5 to 0f, 6 to 0.3f, 7 to 0.85f, 8 to 0.1f, 9 to 0.5f, 10 to 0.02f, 11 to 0.45f, 12 to 0.6f, 13 to 0.3f, 14 to 0f),
        mapOf(Wt.TAB_A to 0f, Wt.TAB_B to 1f, Wt.WARP_A to 0f, Wt.WARP_B to 0f, Wt.F1_TYPE to 1f, Wt.F2_TYPE to 0f, Wt.LEVEL_A to 1f, Wt.NOISE to 0f)),
    WtPreset("Reese Bass", mapOf(0 to 0.62f, 1 to 0.62f, 2 to 0.8f, 3 to 0.58f, 4 to 0.3f, 5 to 0.2f, 6 to 0.35f, 7 to 0.45f, 8 to 0.25f, 9 to 0.5f, 10 to 0.01f, 11 to 0.5f, 12 to 0.8f, 13 to 0.25f, 14 to 0f),
        mapOf(Wt.TAB_A to 0f, Wt.TAB_B to 1f, Wt.F1_TYPE to 1f, Wt.F1_DRIVE to 0.25f, Wt.WARP_B to 0f, Wt.SUB_OCT to -1f, Wt.MTX + 0 to 1f, Wt.MTX + 1 to 9f, Wt.MTX + 2 to 0.25f, Wt.LFO0 to 0.5f)),
    WtPreset("Growl Bass", mapOf(0 to 0.2f, 1 to 0.6f, 2 to 0.6f, 3 to 0.52f, 4 to 0.4f, 5 to 0.1f, 6 to 0.25f, 7 to 0.5f, 8 to 0.4f, 9 to 0.5f, 10 to 0.01f, 11 to 0.4f, 12 to 0.8f, 13 to 0.2f, 14 to 0.2f),
        mapOf(Wt.TAB_A to 5f, Wt.TAB_B to 5f, Wt.F1_TYPE to 1f, Wt.F1_DRIVE to 0.4f, Wt.WARP_A to 3f, Wt.MTX + 0 to 1f, Wt.MTX + 1 to 1f, Wt.MTX + 2 to 0.6f, Wt.MTX + 3 to 2f, Wt.MTX + 4 to 9f, Wt.MTX + 5 to 0.4f, Wt.LFO0 to 1.5f, Wt.LFO0 + 8 to 3.5f)),
    WtPreset("Vowel Lead", mapOf(0 to 0.1f, 1 to 0.3f, 2 to 0.3f, 3 to 0.55f, 4 to 0.1f, 5 to 0.3f, 6 to 0.3f, 7 to 0.75f, 8 to 0.15f, 9 to 0.5f, 10 to 0.03f, 11 to 0.5f, 12 to 0.6f, 13 to 0.35f, 14 to 0f),
        mapOf(Wt.TAB_A to 3f, Wt.TAB_B to 2f, Wt.F1_TYPE to 0f, Wt.MTX + 0 to 1f, Wt.MTX + 1 to 1f, Wt.MTX + 2 to 0.35f, Wt.LFO0 to 0.3f)),
    WtPreset("Glass Pluck", mapOf(0 to 0.35f, 1 to 0.7f, 2 to 0.4f, 3 to 0.5f, 4 to 0f, 5 to 0f, 6 to 0.2f, 7 to 0.6f, 8 to 0.15f, 9 to 0.7f, 10 to 0f, 11 to 0.38f, 12 to 0f, 13 to 0.4f, 14 to 0f),
        mapOf(Wt.TAB_A to 6f, Wt.TAB_B to 2f, Wt.F1_TYPE to 1f, Wt.E2_A to 0f, Wt.E2_A + 1 to 0.4f, Wt.E2_A + 2 to 0f, Wt.MTX + 0 to 5f, Wt.MTX + 1 to 1f, Wt.MTX + 2 to -0.5f)),
    WtPreset("Warm Pad", mapOf(0 to 0.1f, 1 to 0.4f, 2 to 0.5f, 3 to 0.53f, 4 to 0.15f, 5 to 0.4f, 6 to 0.4f, 7 to 0.55f, 8 to 0.1f, 9 to 0.5f, 10 to 0.6f, 11 to 0.7f, 12 to 0.7f, 13 to 0.75f, 14 to 0f),
        mapOf(Wt.TAB_A to 7f, Wt.TAB_B to 0f, Wt.F1_TYPE to 0f, Wt.U_SPREAD to 0.9f, Wt.MTX + 0 to 2f, Wt.MTX + 1 to 2f, Wt.MTX + 2 to 0.3f, Wt.LFO0 + 8 to 0.2f))
)

@Composable
private fun GlobalTab(ui: UiState, t: TrackUi) {
    Card("PRESETS", Pal.green) {
        Text(L("Пресет заменяет основные параметры синтезатора (таблицы и маршруты матрицы тоже).", "A preset replaces the main synth parameters (including tables and matrix routes)."), fontSize = 9.sp, color = Pal.dim)
        for (row in presets.chunked(3)) Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            for (pr in row) Btn(pr.name, false, Modifier.weight(1f).height(26.dp), Pal.green) {
                for (i in Wt.MTX until Wt.MTX + 48) ui.setExt(t, i, 0f); for (i in Wt.MTX2 until Wt.MTX2 + 24) ui.setExt(t, i, 0f)      // очищаем матрицу
                for ((i, v) in pr.p) ui.setInst(t, i, v); for ((i, v) in pr.x) ui.setExt(t, i, v)
                ui.message = "Preset: ${pr.name}"
            }
            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
    Card("VOICE") {
        XPick(ui, t, Wt.MODE, "Mode", listOf("Poly (8)", "Mono / legato"))
        XRow(ui, t, Wt.GLIDE, "Glide", 0f, 2f, "s", 2, 0.1f)
        XRow(ui, t, Wt.TRANSPOSE, "Transpose", -24f, 24f, "st", 0, 1f, Pal.orange, true, 0f)
        XRow(ui, t, Wt.VEL_AMP, "Velocity → volume", 0f, 1f, "", 2, 0.05f); XRow(ui, t, Wt.MODW, "Mod wheel", 0f, 1f, "", 2, 0.05f)
        PRow(ui, t, 15, "Volume")
    }
}

private fun timeTxt2(sec: Float) = if (sec < 1f) String.format(java.util.Locale.US, "%.0f ms", sec * 1000f) else String.format(java.util.Locale.US, "%.2f s", sec)
private fun noteName(n: Int): String { val nm = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"); return nm[((n % 12) + 12) % 12] + (n / 12 - 1) }

/** OSC C: третий таблично-волновой осциллятор (по умолчанию выключен: уровень 0, чтобы старые пресеты звучали как раньше). */
@Composable
private fun OscCCard(ui: UiState, t: TrackUi) {
    val slot = t.wtX[Wt.TAB_C].roundToInt(); val pos = t.wtX[Wt.POS_C]; val col = Pal.green
    Card("OSC C", col) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Chooser(slotNames(t), slot, { ui.setExt(t, Wt.TAB_C, it.toFloat()) }, Modifier.fillMaxWidth())
                XRow(ui, t, Wt.POS_C, "Position", 0f, 1f, "", 2, 0.05f, col)
            }
            TableScope(t, slot, pos, Modifier.width(110.dp).height(56.dp)) { ui.setExt(t, Wt.POS_C, it) }
        }
        XRow(ui, t, Wt.LEVEL_C, "Level", 0f, 1f, "", 2, 0.05f, col, false, 0f)
        XPick(ui, t, Wt.WARP_C, "Warp", Wt.warp); XRow(ui, t, Wt.WARPAMT_C, "Warp amount", 0f, 1f, "", 2, 0.05f, col)
        XRow(ui, t, Wt.OCT_C, "Octave", -3f, 3f, "", 0, 1f, col, true, 0f); XRow(ui, t, Wt.SEMI_C, "Semitones", -12f, 12f, "st", 0, 1f, col, true, 0f)
        XRow(ui, t, Wt.FINE_C, "Fine", -50f, 50f, "ct", 0, 5f, col, true, 0f); XRow(ui, t, Wt.PHASE_C, "Start phase", 0f, 1f, "", 2, 0.05f, col)
    }
}

/** Форма волны сэмпла с маркерами позиции и петли; касание/перетаскивание задаёт Position. */
@Composable
private fun SamplePreview(peaks: FloatArray?, pos: Float, ls: Float, le: Float, loop: Boolean, color: Color, modifier: Modifier, onPos: (Float) -> Unit) {
    val cb by rememberUpdatedState(onPos)
    Canvas(modifier.background(Pal.bg, androidx.compose.foundation.shape.RoundedCornerShape(2.dp)).pointerInput(Unit) {
        detectDragGestures(onDragStart = { cb((it.x / size.width).coerceIn(0f, 1f)) }) { ch, _ -> ch.consume(); cb((ch.position.x / size.width).coerceIn(0f, 1f)) }
    }.pointerInput(Unit) { detectTapGestures { cb((it.x / size.width).coerceIn(0f, 1f)) } }) {
        val w = size.width; val h = size.height; val mid = h / 2f
        if (peaks == null) { drawLine(Pal.panel2, Offset(0f, mid), Offset(w, mid), 1f); return@Canvas }
        if (loop) drawRect(color.copy(alpha = 0.12f), Offset(w * ls, 0f), androidx.compose.ui.geometry.Size(w * (le - ls).coerceAtLeast(0f), h))
        for (i in peaks.indices) { val x = w * i / peaks.size; val a = peaks[i].coerceIn(0f, 1f) * (mid - 2f); drawLine(color, Offset(x, mid - a), Offset(x, mid + a), 1.2f) }
        drawLine(Pal.text, Offset(w * pos, 0f), Offset(w * pos, h), 2f)
        if (loop) { drawLine(Pal.green, Offset(w * ls, 0f), Offset(w * ls, h), 1f); drawLine(Pal.red, Offset(w * le, 0f), Offset(w * le, h), 1f) }
    }
}

/** Режим каждого осциллятора: Wavetable / Granular / Sampler. Для двух последних грузится собственный WAV/MP3 (копия в samples/). */
@Composable
private fun SourceCard(ui: UiState, t: TrackUi) {
    var sel by remember { mutableIntStateOf(0) }
    val cols = listOf(Pal.orange, Pal.blue, Pal.green); val col = cols[sel]; val b = Wt.GR + sel * Wt.G_STRIDE
    val mode = t.wtX[Wt.OSCMODE + sel].roundToInt()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u: Uri? ->
        if (u != null) { try { ui.ctx.contentResolver.takePersistableUriPermission(u, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Throwable) {}; ui.loadWtSample(t.id, sel, u) }
    }
    Card(L("ИСТОЧНИК ОСЦИЛЛЯТОРА · Wavetable / Granular / Sampler", "OSCILLATOR SOURCE · Wavetable / Granular / Sampler"), col) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { for (i in 0 until 3) Btn("OSC " + "ABC"[i] + (if (t.wtX[Wt.OSCMODE + i] > 0.5f) " ●" else ""), sel == i, Modifier.weight(1f).height(26.dp), cols[i]) { sel = i } }
        Chooser(listOf("Wavetable", "Granular", "Sampler / Loop"), mode, { ui.setExt(t, Wt.OSCMODE + sel, it.toFloat()) }, Modifier.fillMaxWidth())
        if (mode == 0) { Text(L("Режим Wavetable: таблица и Warp выбираются на карточке осциллятора выше.", "Wavetable mode: table and Warp are set on the oscillator card above."), fontSize = 9.sp, color = Pal.dim); return@Card }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Btn(L("Загрузить WAV / MP3…", "Load WAV / MP3…"), false, Modifier.weight(1f).height(26.dp), Pal.green) { pick.launch(arrayOf("audio/*", "application/ogg")) }
            val nm = t.wtSmp[sel].substringAfterLast('/'); Text(if (nm.isEmpty()) L("нет сэмпла", "no sample") else nm, fontSize = 9.sp, color = Pal.dim, maxLines = 1, modifier = Modifier.weight(1f))
        }
        val loopMode = t.wtX[b + Wt.G_LOOP].roundToInt()
        SamplePreview(t.wtPeaks[sel], t.wtX[b + Wt.G_POS], t.wtX[b + Wt.G_LS], t.wtX[b + Wt.G_LE], mode == 2 && loopMode > 0, col, Modifier.fillMaxWidth().height(60.dp)) { ui.setExt(t, b + Wt.G_POS, it) }
        XRow(ui, t, b + Wt.G_POS, if (mode == 1) "Position" else "Start", 0f, 1f, "", 3, 0.02f, col)
        val rt = t.wtX[b + Wt.G_ROOT]
        ParamRow(L("Корневая нота", "Root note"), rt / 127f, noteName(rt.roundToInt()), { ui.setExt(t, b + Wt.G_ROOT, (it * 127f).roundToInt().toFloat()) }, col, 60f / 127f, false, NumEdit(rt, 0f, 127f, "", 0, 12f, 1f) { ui.setExt(t, b + Wt.G_ROOT, it.roundToInt().toFloat()) })
        if (mode == 1) {
            val sz = t.wtX[b + Wt.G_SIZE]; val ms = 10f * 25f.pow(sz)
            ParamRow("Grain size", sz, String.format(java.util.Locale.US, "%.0f ms", ms), { ui.setExt(t, b + Wt.G_SIZE, it) }, col, 0.45f, false, NumEdit(ms, 10f, 250f, "ms", 0, 10f, 1f) { v -> ui.setExt(t, b + Wt.G_SIZE, (ln(v / 10f) / ln(25f)).coerceIn(0f, 1f)) })
            val dn = t.wtX[b + Wt.G_DENS]; ParamRow("Density", dn, String.format(java.util.Locale.US, "x%.1f", 1f + dn * 7f), { ui.setExt(t, b + Wt.G_DENS, it) }, col, 0.4f, false, NumEdit(1f + dn * 7f, 1f, 8f, "x", 1, 1f, 0.1f) { v -> ui.setExt(t, b + Wt.G_DENS, ((v - 1f) / 7f).coerceIn(0f, 1f)) })
            XRow(ui, t, b + Wt.G_SPRAY, "Spray (random pos)", 0f, 1f, "", 2, 0.05f, col, false, 0.1f)
            XRow(ui, t, b + Wt.G_JIT, "Pitch jitter", 0f, 1f, "", 2, 0.05f, col, false, 0f)
            XRow(ui, t, b + Wt.G_REV, "Reverse grains", 0f, 1f, "", 2, 0.05f, col, false, 0f)
        } else {
            XPick(ui, t, b + Wt.G_LOOP, "Loop", listOf("One-shot", "Forward", "Ping-Pong"))
            if (loopMode > 0) { XRow(ui, t, b + Wt.G_LS, "Loop start", 0f, 1f, "", 3, 0.02f, col); XRow(ui, t, b + Wt.G_LE, "Loop end", 0f, 1f, "", 3, 0.02f, col) }
        }
        Text(L("Положение и размер зерна модулируются матрицей: Pos A/B/C, Grain Size, Grain Density.", "Position and grain size can be modulated in the matrix: Pos A/B/C, Grain Size, Grain Density."), fontSize = 9.sp, color = Pal.dim)
    }
}

/** Слой Attack: однократный сэмпл на старте ноты (мимо фильтров и огибающей) - клик, удар, щелчок. */
@Composable
private fun AttackCard(ui: UiState, t: TrackUi) {
    val col = Pal.red
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u: Uri? ->
        if (u != null) { try { ui.ctx.contentResolver.takePersistableUriPermission(u, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Throwable) {}; ui.loadWtSample(t.id, 3, u) }
    }
    Card(L("ATTACK · слой сэмпла на старте ноты", "ATTACK · sample layer at note start"), col) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Btn(L("Загрузить…", "Load…"), false, Modifier.width(96.dp).height(26.dp), Pal.green) { pick.launch(arrayOf("audio/*", "application/ogg")) }
            Btn("Follow key", t.wtX[Wt.ATK_FOLLOW] > 0.5f, Modifier.width(90.dp).height(26.dp), Pal.green) { ui.setExt(t, Wt.ATK_FOLLOW, if (t.wtX[Wt.ATK_FOLLOW] > 0.5f) 0f else 1f) }
            val nm = t.wtSmp[3].substringAfterLast('/'); Text(if (nm.isEmpty()) L("нет сэмпла", "no sample") else nm, fontSize = 9.sp, color = Pal.dim, maxLines = 1)
        }
        SamplePreview(t.wtPeaks[3], 0f, 0f, 1f, false, col, Modifier.fillMaxWidth().height(40.dp)) {}
        XRow(ui, t, Wt.ATK_LVL, "Level", 0f, 1.5f, "", 2, 0.05f, col, false, 0.8f)
        XRow(ui, t, Wt.ATK_TUNE, "Tune", -24f, 24f, "st", 0, 1f, col, true, 0f)
        val ln_ = t.wtX[Wt.ATK_LEN]; ParamRow("Length", ln_, if (ln_ < 0.01f) "full" else timeTxt2(0.005f * 200f.pow(ln_)), { ui.setExt(t, Wt.ATK_LEN, it) }, col, 0f, false,
            NumEdit(0.005f * 200f.pow(ln_), 0.005f, 1f, "s", 3, 0.05f, 0.005f) { v -> ui.setExt(t, Wt.ATK_LEN, (ln(v / 0.005f) / ln(200f)).coerceIn(0f, 1f)) })
        if (t.wtX[Wt.ATK_FOLLOW] > 0.5f) { val r = t.wtX[Wt.ATK_ROOT]; ParamRow(L("Корень", "Root"), r / 127f, noteName(r.roundToInt()), { ui.setExt(t, Wt.ATK_ROOT, (it * 127f).roundToInt().toFloat()) }, col, 60f / 127f, false, NumEdit(r, 0f, 127f, "", 0, 12f, 1f) { ui.setExt(t, Wt.ATK_ROOT, it.roundToInt().toFloat()) }) }
    }
}
