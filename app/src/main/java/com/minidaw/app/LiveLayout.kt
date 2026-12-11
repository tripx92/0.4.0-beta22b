package com.minidaw.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.sin

/** Флаги компоновки в стиле Live (панели сворачиваются, чтобы на экране 21:9 оставалось место под сетку клипов). */
object LiveUi {
    var ioOpen by mutableStateOf(false)      // секция I/O под сеткой (Monitor, Audio To)
    var devOpen by mutableStateOf(false)     // нижняя панель Info / Device
    var detailMode by mutableIntStateOf(0)   // Detail View: 0 Clip View, 1 Device View
    var detailFrac by mutableFloatStateOf(0.46f) // высота нижней панели в долях экрана
    var backTab by mutableIntStateOf(-1)     // вкладка, из которой Detail View развёрнут на весь экран (-1 - не развёрнут)
    fun openDetail(mode: Int) { detailMode = mode; devOpen = true }
    var focus by mutableStateOf(false)       // режим FOCUS: скрыты все нижние панели, максимум строк сцен
    private var saved = BooleanArray(7)
    /** Включает / выключает FOCUS: запоминает состояние панелей и возвращает его при выходе. */
    fun toggleFocus(ui: UiState) {
        if (!focus) {
            saved = booleanArrayOf(ui.showMixer, ui.showSends, ui.showXf, ui.hudOpen, ui.showPads, ioOpen, devOpen)
            ui.showMixer = false; ui.showSends = false; ui.showXf = false; ui.hudOpen = false; ui.showPads = false; ioOpen = false; devOpen = false
        } else {
            ui.showMixer = saved[0]; ui.showSends = saved[1]; ui.showXf = saved[2]; ui.hudOpen = saved[3]; ui.showPads = saved[4]; ioOpen = saved[5]; devOpen = saved[6]
        }
        focus = !focus
    }
}

val IO_H = 62.dp

/** Шкала дБ рядом с фейдером (0, 12, 24, 36, 48, 60 - как на референсе). */
@Composable
fun DbScale(modifier: Modifier = Modifier) {
    val paint = remember { android.graphics.Paint().apply { color = 0xFF6C8794.toInt(); textSize = 26f; isAntiAlias = true; textAlign = android.graphics.Paint.Align.RIGHT } }
    Canvas(modifier) {
        val h = size.height
        for (db in intArrayOf(0, 12, 24, 36, 48, 60)) {
            val y = h * (1f - (60f - db + 0f) / 66f).coerceIn(0f, 1f)
            drawLine(Pal.dim, Offset(size.width - 3f, y), Offset(size.width, y), 1f)
            drawContext.canvas.nativeCanvas.drawText(if (db == 0) "0" else "$db", size.width - 6f, (y + 7f).coerceIn(14f, h), paint)
        }
    }
}

// ------------------------------------------------------------------ Правая рейка навигации (вместо ряда вкладок)
@Composable
fun ViewRail(ui: UiState) {
    val views = listOf("SES", "ARR", "CLP", "MIX", "COD", "TRE")
    Column(Modifier.width(32.dp).fillMaxHeight().background(Pal.panel).verticalScroll(rememberScrollState()).padding(horizontal = 2.dp, vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        views.forEachIndexed { i, n -> Btn(n, ui.tab == i, Modifier.fillMaxWidth().height(26.dp), Pal.orange) { ui.tab = i } }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Pal.line))
        Btn("BRW", ui.showBrowser, Modifier.fillMaxWidth().height(24.dp), Pal.blue) { ui.showBrowser = !ui.showBrowser }
        Btn("DEV", LiveUi.devOpen, Modifier.fillMaxWidth().height(24.dp), Pal.blue) { LiveUi.devOpen = !LiveUi.devOpen }
        Btn("I/O", LiveUi.ioOpen, Modifier.fillMaxWidth().height(24.dp), Pal.blue) { LiveUi.ioOpen = !LiveUi.ioOpen }
        Btn("SND", ui.showSends, Modifier.fillMaxWidth().height(24.dp), Pal.blue) { ui.showSends = !ui.showSends }
        Btn("XF", ui.showXf, Modifier.fillMaxWidth().height(24.dp), Pal.blue) { ui.showXf = !ui.showXf }
        Btn("VOL", ui.showMixer, Modifier.fillMaxWidth().height(24.dp), Pal.blue) { ui.showMixer = !ui.showMixer }
        Btn("PAD", ui.showPads, Modifier.fillMaxWidth().height(24.dp), Pal.green) { ui.showPads = !ui.showPads }
        Btn("FOC", LiveUi.focus, Modifier.fillMaxWidth().height(24.dp), Pal.orange) { LiveUi.toggleFocus(ui) }
        Btn("TEL", ui.hudOpen, Modifier.fillMaxWidth().height(24.dp), Pal.green) { ui.hudOpen = !ui.hudOpen }
    }
}

// ------------------------------------------------------------------ Секция I/O под сеткой: Monitor In / Auto / Off и Audio To
@Composable
fun IoRow(ui: UiState, t: TrackUi) {
    Column(Modifier.fillMaxWidth().height(IO_H).background(Pal.panel).padding(2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(if (t.isGroup) "Group" else if (t.isInst) "MIDI From: All Ins" else "Audio From: Ext. In", fontSize = 8.sp, color = Pal.dim, maxLines = 1)
        if (!t.isGroup) {
            val mon = t.cfg[11].toInt()
            Row(Modifier.fillMaxWidth().height(16.dp), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                Btn("In", mon == 0, Modifier.weight(1f).fillMaxHeight(), Pal.yellow) { ui.setTrack(t, Native.T_MON, 0f) }
                Btn("Auto", mon == 1, Modifier.weight(1.3f).fillMaxHeight(), Pal.yellow) { ui.setTrack(t, Native.T_MON, 1f) }
                Btn("Off", mon == 2, Modifier.weight(1f).fillMaxHeight(), Pal.yellow) { ui.setTrack(t, Native.T_MON, 2f) }
            }
        }
        Text("Audio To", fontSize = 8.sp, color = Pal.dim, maxLines = 1)
        val parent = ui.tracks.firstOrNull { it.id == t.parent }
        Box(Modifier.fillMaxWidth().height(14.dp).background(Pal.bg, RoundedCornerShape(2.dp)).padding(horizontal = 3.dp), contentAlignment = Alignment.CenterStart) {
            Text(parent?.name ?: "Master", fontSize = 9.sp, color = Pal.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

// ------------------------------------------------------------------ Нижняя панель Detail View: Clip View / Device View (как в Ableton Live)
@Composable
fun DetailStrip(ui: UiState) {
    val t = ui.selectedTrack
    val screenH = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp
    val h = (screenH * LiveUi.detailFrac).dp
    Column(Modifier.fillMaxWidth().height(h).background(Pal.panel).border(0.5.dp, Pal.line)) {
        // ручка высоты панели
        Box(Modifier.fillMaxWidth().height(10.dp).background(Pal.panel2).pointerInput(Unit) {
            detectVerticalDragGestures { ch, dy -> ch.consume(); LiveUi.detailFrac = (LiveUi.detailFrac - dy / (screenH * density)).coerceIn(0.22f, 0.8f) }
        }, contentAlignment = Alignment.Center) { Box(Modifier.width(44.dp).height(3.dp).background(Pal.dim, RoundedCornerShape(2.dp))) }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (LiveUi.detailMode == 0) ClipWarpView(ui)
            else if (t == null) Text(L("Выберите дорожку", "Select a track"), color = Pal.dim, fontSize = 12.sp, modifier = Modifier.padding(10.dp))
            else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(6.dp)) { DeviceRack(ui, t) }
        }
        // нижняя строка: Info слева, переключатель Clip / Device и разворот справа
        Row(Modifier.fillMaxWidth().height(34.dp).background(Pal.panel2).padding(horizontal = 6.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            val c = if (t != null && ui.selScene in 0 until Native.MAX_SCENES) t.clips[ui.selScene] else null
            val txt = when {
                t == null -> L("Выберите дорожку или клип", "Select a track or clip")
                c != null && !c.empty -> "${t.name} · ${c.name} · " + (if (c.type == 2) L("MIDI ${c.lenBeats / 4f} т., ${c.notes} нот", "MIDI ${c.lenBeats / 4f} bars, ${c.notes} notes") else String.format(java.util.Locale.US, "%.1f bpm, %.1f " + L("т.", "bars"), c.srcBpm, c.lenBeats / 4f))
                else -> "${t.name} · " + L("сцена", "scene") + " ${ui.selScene + 1}: " + L("пустой слот", "empty slot")
            }
            Text(txt, color = Pal.dim, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Btn("CLIP", LiveUi.detailMode == 0, Modifier.width(60.dp).fillMaxHeight(), Pal.orange) { LiveUi.detailMode = 0 }
            Btn("DEVICE", LiveUi.detailMode == 1, Modifier.width(70.dp).fillMaxHeight(), Pal.orange) { LiveUi.detailMode = 1 }
            Btn("⤢", false, Modifier.width(40.dp).fillMaxHeight(), Pal.blue) { LiveUi.backTab = ui.tab; ui.tab = if (LiveUi.detailMode == 0) 2 else 4 }
            Btn("✕", false, Modifier.width(34.dp).fillMaxHeight()) { LiveUi.devOpen = false }
        }
    }
}

@Composable
private fun DeviceChip(name: String, on: Boolean, color: Color, onClick: () -> Unit) {
    Box(Modifier.width(96.dp).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(Pal.panel2).border(1.dp, if (on) color else Pal.line, RoundedCornerShape(3.dp)).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(name, color = if (on) color else Pal.dim, fontSize = 11.sp, maxLines = 2, textAlign = TextAlign.Center)
    }
}
