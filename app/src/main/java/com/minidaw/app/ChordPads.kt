package com.minidaw.app

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Дописывает аккорд в выбранный MIDI-клип (пустой слот: новый клип на 4 такта; иначе - в первый свободный такт после последних нот, длина клипа растёт на такты). */
private fun addChordToClip(ui: UiState, pitches: List<Int>, name: String, roman: String) {
    val sel = ui.selectedTrack
    val t = if (sel != null && sel.isInst && !sel.isGroup) sel else padTrack(ui)
    if (t == null) { ui.message = L("Нет MIDI-дорожки: аккорд некуда записать", "No MIDI track to write the chord to"); return }
    val s = if (ui.selScene in 0 until ui.sceneCount) ui.selScene else 0
    val clip = t.clips[s]
    val vel = 100f
    if (clip.empty) {
        val d = FloatArray(pitches.size * 4); for ((i, p) in pitches.withIndex()) { d[i * 4] = 0f; d[i * 4 + 1] = 4f; d[i * 4 + 2] = p.toFloat(); d[i * 4 + 3] = vel }
        ui.hist.purge("c:${t.id}:$s:"); Native.setClipNotes(t.id, s, d, pitches.size, 16f); clip.name = "MIDI ${s + 1}"
    } else if (clip.type == 2 && clip.code.isEmpty()) {
        val buf = FloatArray(512 * 4); val n = Native.getNotes(t.id, s, buf)
        if (n + pitches.size > 512) { ui.message = L("В клипе слишком много нот", "Too many notes in the clip"); return }
        var end = 0f; for (i in 0 until n) end = maxOf(end, buf[i * 4] + buf[i * 4 + 1])
        val start = if (n == 0) 0f else (kotlin.math.ceil(end / 4f) * 4f)
        val len = maxOf(clip.lenBeats, kotlin.math.ceil((start + 4f) / 4f) * 4f)
        val d = FloatArray((n + pitches.size) * 4); System.arraycopy(buf, 0, d, 0, n * 4)
        for ((i, p) in pitches.withIndex()) { val o = (n + i) * 4; d[o] = start; d[o + 1] = 4f; d[o + 2] = p.toFloat(); d[o + 3] = vel }
        ui.hist.purge("c:${t.id}:$s:"); Native.setClipNotes(t.id, s, d, n + pitches.size, len)
    } else { ui.message = L("Выберите пустой слот или MIDI-клип (не Strudel и не аудио)", "Pick an empty slot or a MIDI clip (not Strudel / audio)"); return }
    ui.scope.launch { delay(150); ui.refreshClips(); ui.noteRev++ }
    ui.message = L("Добавлен аккорд $name (ступень $roman) в клип", "Added chord $name (degree $roman) to the clip")
}

/** Живые аккордовые пэды I-VII тональности проекта (ui.keyRoot / ui.keyScale). Нажатие держит аккорд (минимум ~350 мс), отпускание гасит; долгое нажатие записывает аккорд в выбранный MIDI-клип. */
object PadsState {
    var ext by mutableIntStateOf(0)       // 0 трезвучия, 1 септаккорды, 2 нонаккорды (индексы как в Harm.extNames)
    var octave by mutableIntStateOf(0)    // сдвиг в октавах
}

private fun padTrack(ui: UiState): TrackUi? {
    val sel = ui.selectedTrack
    if (sel != null && sel.isInst && sel.instType != 4) return sel
    return ui.tracks.firstOrNull { it.isInst && !it.isGroup && it.instType != 4 }
}

@Composable
fun ChordPadsBar(ui: UiState) {
    if (!ui.showPads) return
    val lines = remember(ui.keyRoot, ui.keyScale, PadsState.ext) { val s = Native.theoryDiatonic(ui.keyRoot, ui.keyScale, PadsState.ext); if (s.isEmpty()) emptyList() else s.split("\n") }
    val haptic = LocalHapticFeedback.current
    var flash by remember { mutableIntStateOf(-1) }
    LaunchedEffect(flash) { if (flash >= 0) { delay(260); flash = -1 } }
    Row(Modifier.fillMaxWidth().height(58.dp).background(Pal.panel).padding(horizontal = 3.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.width(92.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Chooser(listOf("Triad", "7th", "9th"), PadsState.ext, { PadsState.ext = it }, Modifier.fillMaxWidth().height(24.dp))
            Row(Modifier.fillMaxWidth().height(24.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                Btn("Oct −", false, Modifier.weight(1f).fillMaxHeight()) { PadsState.octave = (PadsState.octave - 1).coerceAtLeast(-2) }
                Btn("Oct +", false, Modifier.weight(1f).fillMaxHeight()) { PadsState.octave = (PadsState.octave + 1).coerceAtMost(2) }
            }
        }
        if (lines.isEmpty()) Text("This scale has no 7-note chord set: pick a major/minor scale or a mode in the key bar.", color = Pal.dim, fontSize = 10.sp, modifier = Modifier.weight(1f))
        for ((li, ln) in lines.withIndex()) {
            val p = ln.split("|"); if (p.size < 4) continue
            val pitches = p[3].split(",").mapNotNull { it.toIntOrNull() }.map { it + 12 * PadsState.octave }.filter { it in 0..127 }
            val col = if (p[2].startsWith("T")) Pal.green else if (p[2].startsWith("S")) Pal.blue else Pal.orange
            Column(Modifier.weight(1f).fillMaxHeight().background(if (flash == li) Color.White else col).pointerInput(ln, PadsState.octave) {
                detectTapGestures(onLongPress = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress); flash = li; addChordToClip(ui, pitches, p[1], p[0])
                }, onPress = {
                    val t = padTrack(ui)
                    if (t == null) ui.message = "Add a +MIDI track with a synth to play chords"
                    else {
                        val t0 = System.currentTimeMillis()
                        for (n in pitches) Native.c(Native.OP_NOTE_ON, t.id, n, 100)
                        tryAwaitRelease()
                        val held = System.currentTimeMillis() - t0
                        if (held < 350) delay(350 - held)    // короткий тап: аккорд звучит не меньше ~350 мс
                        for (n in pitches) Native.c(Native.OP_NOTE_OFF, t.id, n, 0)
                    }
                })
            }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text(p[1], fontSize = 13.sp, color = Color.Black, maxLines = 1)
                Text(p[0], fontSize = 10.sp, color = Color.Black, maxLines = 1)
                Text(p[2], fontSize = 8.sp, color = Color.Black, maxLines = 1)
            }
        }
    }
}
