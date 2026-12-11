package com.minidaw.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Freeze / Flatten / Bounce in Place. Freeze: рендер в аудио-дорожку «❄», исходная дорожка не обрабатывается (экономия CPU) и возвращается кнопкой Unfreeze.
 *  Flatten: рендер заменяет исходные клипы (MIDI-дорожка становится аудио, инструмент больше не работает), без возврата. */
private val TAIL_SECS = doubleArrayOf(0.0, 1.0, 2.0, 4.0, 8.0, -1.0)
private fun tailLabels() = listOf(L("Нет", "None"), "1 s", "2 s", "4 s", "8 s", L("Авто", "Auto"))

fun UiState.descendants(t: TrackUi): List<TrackUi> = children(t.id).flatMap { listOf(it) + descendants(it) }

/** Авто-хвост: по эффектам дорожки (Reverb 4 с, Delay 3 с, остальные 1 с) и инструменту (+0.5 с release). */
private fun UiState.autoTail(leaves: List<TrackUi>): Double {
    var tail = 0.3
    for (tr in leaves) {
        if (tr.isInst) tail = maxOf(tail, 1.0)
        for (sl in 0 until 4) { val ty = tr.cfg[17 + sl].toInt(); if (ty < 0 || tr.cfg[21 + sl] < 0.5f) continue
            tail = maxOf(tail, when (ty) { 9 -> 4.0; 8 -> 3.0; 4, 5, 6, 7, 14 -> 0.5; else -> 0.8 }) }
    }
    return tail
}

/** Выполняет Freeze / Flatten / Bounce in Place. scene < 0 или scopeTrack - все клипы дорожки; иначе один клип. */
fun UiState.freezeRun(src: TrackUi, scene: Int, scopeTrack: Boolean, flatten: Boolean, tailIdx: Int, dry: Boolean) {
    if (src.frozen) { message = L("Дорожка уже заморожена", "Track is already frozen"); return }
    if (busy) return
    val group = src.isGroup
    val leaves = if (group) descendants(src).filter { !it.isGroup } else listOf(src)
    val scenes = if (scopeTrack) (0 until sceneCount).filter { s -> leaves.any { !it.clips[s].empty } } else listOf(scene)
    if (scenes.isEmpty() || (!scopeTrack && scene < 0)) { message = L("Нечего рендерить: нет клипов", "Nothing to render: no clips"); return }
    val tail = TAIL_SECS[tailIdx].let { if (it < 0) autoTail(leaves) else it }
    val inPlace = flatten && !group && (src.type == 0 || scopeTrack)
    val markFrozen = !flatten && scopeTrack
    val fxOwners = (leaves + (if (group) listOf(src) + descendants(src).filter { it.isGroup } else emptyList())).distinct()
    busy = true
    scope.launch {
        val restore = ArrayList<Pair<TrackUi, Int>>()
        if (dry) for (tr in fxOwners) for (sl in 0 until 4) if (tr.cfg[17 + sl] >= 0f && tr.cfg[21 + sl] > 0.5f) { bypassFx(tr, sl, false); restore.add(tr to sl) }
        delay(80)
        val dst = if (inPlace) src else (addTrack(0, src.parent) ?: run { busy = false; return@launch })
        if (!inPlace) {
            val i = tracks.indexOf(src); tracks.remove(dst); tracks.add(minOf(tracks.size, i + 1), dst)
            dst.name = src.name + (if (markFrozen || flatten) " ❄" else " (bounce)"); dst.color = src.color
            if (!group) for (p in intArrayOf(Native.T_VOL, Native.T_PAN, Native.T_SENDA, Native.T_SENDB)) setTrack(dst, p, src.cfg[intArrayOf(3, 4, 5, 6)[p]])
            delay(150)
        }
        var ok = true
        for (s in scenes) {
            val len = leaves.maxOf { it.clips[s].lenBeats }; if (len <= 0f) continue
            val looped = leaves.any { !it.clips[s].empty && it.clips[s].info[17] > 0.5f }
            val r = try { withContext(Dispatchers.Default) { Native.bounce2(1, src.id, s, len.toDouble(), tail, true, dst.id, s, looped && tail > 0.0) } } catch (e: Throwable) { android.util.Log.e("TreeDAW", "freeze", e); -9 }
            if (r < 0) { message = when (r) { -2 -> L("Отменено", "Cancelled"); else -> L("Freeze не удался (код $r)", "Freeze failed (code $r)") }; ok = false; break }
            delay(120); refreshClips(); repeat(10) { if (dst.clips[s].type != 1) { delay(100); refreshClips() } }
            dst.clips[s].name = leaves.firstOrNull { !it.clips[s].empty }?.clips?.get(s)?.name?.let { "$it ❄" } ?: (src.name + " ❄")
        }
        for ((tr, sl) in restore) bypassFx(tr, sl, true)
        if (ok) {
            if (inPlace) {
                if (src.isInst) setTrack(src, Native.T_TYPE, 0f)                                  // MIDI → аудио: инструмент больше не обрабатывается
                if (!dry) { for (sl in 0 until 4) if (src.cfg[17 + sl] >= 0f) bypassFx(src, sl, false); setTrack(src, Native.T_STRIP, 0f); setTrack(src, Native.T_DRIVE, 0f) }   // эффекты уже «запечены»
                message = L("Flatten готов: клипы заменены аудио" + if (src.isInst) ", инструмент отключён" else "", "Flatten done: clips replaced by audio" + if (src.isInst) ", instrument off" else "")
            } else if (markFrozen) {
                dst.frozenOf = src.id; src.frozenBy = dst.id
                for (tr in fxOwners + src) if (!tr.frozen) setTrack(tr, Native.T_FROZEN, 1f)
                message = L("Дорожка заморожена: инструмент и эффекты не нагружают CPU. «Unfreeze» вернёт её.", "Track frozen: instrument and effects use no CPU. Use Unfreeze to restore it.")
            } else if (flatten && group) {
                for (c in descendants(src).reversed()) deleteTrack(c); deleteTrack(src); dst.name = dst.name.removeSuffix(" ❄")
                message = L("Группа заменена аудио-дорожкой", "Group replaced by an audio track")
            } else message = L("Bounce готов: новая аудио-дорожка", "Bounce done: new audio track")
            selTrack = dst.id; selScene = scenes.first()
        }
        busy = false
    }
}

/** Возвращает замороженную дорожку: размораживает, удаляет аудио-копию. */
fun UiState.unfreeze(src: TrackUi) {
    val group = src.isGroup
    val all = listOf(src) + (if (group) descendants(src) else emptyList())
    for (tr in all) if (tr.frozen) setTrack(tr, Native.T_FROZEN, 0f)
    tracks.firstOrNull { it.id == src.frozenBy }?.let { deleteTrack(it) }
    src.frozenBy = -1; message = L("Дорожка разморожена", "Track unfrozen")
}

/** Flatten замороженной дорожки: исходная дорожка (и вложенные) удаляется, остаётся аудио. Возврата нет. */
fun UiState.flattenFrozen(src: TrackUi) {
    val dst = tracks.firstOrNull { it.id == src.frozenBy } ?: run { unfreeze(src); return }
    dst.name = src.name; dst.frozenOf = -1; dst.color = src.color
    for (c in descendants(src).reversed()) deleteTrack(c)
    deleteTrack(src); selTrack = dst.id; message = L("Flatten: остались только аудио-клипы", "Flatten: only the audio clips remain")
}

@Composable
fun FreezeDialog(ui: UiState) {
    val req = ui.freezeDlg ?: return
    val t = ui.tracks.firstOrNull { it.id == req[0] } ?: run { ui.freezeDlg = null; return }
    val clipScene = req[1]
    var scopeTrack by remember(req.toList()) { mutableStateOf(clipScene < 0) }
    var flatten by remember(req.toList()) { mutableStateOf(false) }
    var tail by remember(req.toList()) { mutableIntStateOf(5) }
    var dry by remember(req.toList()) { mutableStateOf(false) }
    val close = { ui.freezeDlg = null }
    if (t.frozen || t.frozenBy >= 0) {
        AlertDialog(onDismissRequest = { close() }, title = { Text(L("Заморожено: ${t.name}", "Frozen: ${t.name}")) },
            text = { Text(L("Unfreeze возвращает инструмент, эффекты и MIDI. Flatten оставляет только аудио (без возврата).", "Unfreeze restores the instrument, effects and MIDI. Flatten keeps only the audio (no way back).")) },
            confirmButton = { TextButton({ ui.unfreeze(t); close() }) { Text("Unfreeze") } },
            dismissButton = { Row { TextButton({ ui.flattenFrozen(t); close() }) { Text("Flatten") }; TextButton({ close() }) { Text(L("Закрыть", "Close")) } } })
        return
    }
    val inPlaceFlatten = flatten && !t.isGroup && (t.type == 0 || scopeTrack)
    AlertDialog(onDismissRequest = { close() }, title = { Text("Freeze / Flatten / Bounce — ${t.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (clipScene >= 0) { Text(L("Что рендерить", "What to render"), fontSize = 11.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilterChip(!scopeTrack, { scopeTrack = false }, { Text(L("Этот клип", "This clip"), fontSize = 11.sp) })
                        FilterChip(scopeTrack, { scopeTrack = true }, { Text(L("Вся дорожка", "Whole track"), fontSize = 11.sp) }) } }
                Text(L("Результат", "Result"), fontSize = 11.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(!flatten, { flatten = false }, { Text(L("Freeze (обратимо)", "Freeze (reversible)"), fontSize = 11.sp) })
                    FilterChip(flatten, { flatten = true }, { Text(L("Flatten (заменить)", "Flatten (replace)"), fontSize = 11.sp) }) }
                Text(L("Хвост эффектов", "Effect tail"), fontSize = 11.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) { tailLabels().forEachIndexed { i, n -> FilterChip(tail == i, { tail = i }, { Text(n, fontSize = 10.sp) }) } }
                Text(L("Эффекты", "Effects"), fontSize = 11.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(!dry, { dry = false }, { Text(L("Запечь вместе с FX", "Bake with FX"), fontSize = 11.sp) })
                    FilterChip(dry, { dry = true }, { Text(L("Сухой (FX в обход)", "Dry (FX bypassed)"), fontSize = 11.sp) }) }
                Text(when {
                    inPlaceFlatten -> L("Клипы заменятся аудио в этой же дорожке" + (if (t.isInst) "; дорожка станет аудио, инструмент отключится." else "."), "Clips are replaced by audio on this track" + (if (t.isInst) "; the track becomes audio and the instrument is switched off." else "."))
                    flatten -> L("Создаётся аудио-дорожка" + (if (t.isGroup) ", группа заменяется ею." else " (клип MIDI нельзя заменить на месте - исходник остаётся)."), "An audio track is created" + (if (t.isGroup) " and replaces the group." else " (a single MIDI clip cannot be replaced in place - the original stays)."))
                    scopeTrack -> L("Создаётся дорожка «❄», исходная замораживается: инструмент и FX не нагружают CPU.", "A ❄ audio track is created and the source is frozen: instrument and FX use no CPU.")
                    else -> L("Клип рендерится в новую аудио-дорожку, исходная не меняется.", "The clip is rendered to a new audio track; the source is unchanged.")
                }, color = Pal.dim, fontSize = 10.sp)
            }
        },
        confirmButton = { TextButton({ ui.freezeRun(t, clipScene, scopeTrack, flatten, tail, dry); close() }) { Text(L("Рендер", "Render")) } },
        dismissButton = { TextButton({ close() }) { Text(L("Отмена", "Cancel")) } })
}
