package com.minidaw.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    OutlinedTextField(value, onChange, modifier, label = { Text(label, fontSize = 11.sp) }, singleLine = true, textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp))
}

@Composable
fun Dialogs(ui: UiState) {
    ui.message?.let { m -> AlertDialog(onDismissRequest = { ui.message = null }, confirmButton = { TextButton(onClick = { ui.message = null }) { Text("OK") } }, text = { Text(m) }) }
    when (ui.dialog) {
        "bpm" -> {
            var v by remember { mutableStateOf(String.format("%.2f", ui.bpm)) }
            fun apply(x: Float) { ui.setBpm(x); v = String.format("%.2f", ui.bpm) }
            AlertDialog(onDismissRequest = { ui.dialog = null }, title = { Text("Tempo (60–200 BPM)") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Field("BPM", v, { v = it })
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { for (p in intArrayOf(90, 110, 120, 128, 140, 175)) OutlinedButton(onClick = { apply(p.toFloat()) }, contentPadding = PaddingValues(0.dp), modifier = Modifier.weight(1f).height(36.dp)) { Text("$p", fontSize = 12.sp) } }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            for ((label, d) in listOf("−1" to -1f, "−0.1" to -0.1f, "+0.1" to 0.1f, "+1" to 1f))
                                OutlinedButton(onClick = { apply(ui.bpm + d) }, contentPadding = PaddingValues(0.dp), modifier = Modifier.weight(1f).height(36.dp)) { Text(label, fontSize = 12.sp) }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { v.replace(',', '.').toFloatOrNull()?.let { ui.setBpm(it) }; ui.dialog = null }) { Text("Set") } },
                dismissButton = { TextButton(onClick = { ui.dialog = null }) { Text("Close") } })
        }
        "rename" -> {
            val t = ui.selectedTrack
            if (t != null) {
                var v by remember { mutableStateOf(t.name) }
                AlertDialog(onDismissRequest = { ui.dialog = null }, title = { Text("Rename track") }, text = { Field("Name", v, { v = it }) },
                    confirmButton = { TextButton(onClick = { if (v.isNotBlank()) t.name = v.trim(); ui.dialog = null }) { Text("OK") } },
                    dismissButton = { TextButton(onClick = { ui.dialog = null }) { Text("Cancel") } })
            } else ui.dialog = null
        }
        "export" -> ExportDialog(ui, arrangement = false)
        "exportArr" -> ExportDialog(ui, arrangement = true)
        "stemsArr" -> StemsDialog(ui)
        "midiExport" -> MidiExportDialog(ui)
        "midi" -> MidiDialog(ui)
        "perf" -> PerfDialog(ui)
        "clipMove" -> ClipMoveDialog(ui)
        "stemsBundle" -> StemsBundleDialog(ui)
        "harmony" -> HarmonyDialog(ui)
        "course" -> CourseDialog(ui)
    }
}

@Composable
private fun ExportDialog(ui: UiState, arrangement: Boolean) {
    var name by remember { mutableStateOf(if (arrangement) "TreeDAW arrangement" else "TreeDAW mix") }
    var bits by remember { mutableIntStateOf(24) }
    var source by remember { mutableIntStateOf(0) }            // 0 master, 1 selected track / group
    // длина по умолчанию: самый длинный клип выбранной сцены (для длинных треков не обрезается до 16 долей)
    val sceneBeats = if (arrangement || ui.selScene < 0) 0f else ui.tracks.maxOfOrNull { tr -> tr.clips.getOrNull(ui.selScene)?.takeIf { !it.empty }?.lenBeats ?: 0f } ?: 0f
    var beatsTxt by remember { mutableStateOf(if (arrangement) String.format(java.util.Locale.US, "%.1f", (ui.arr.selEnd - ui.arr.selStart).coerceAtLeast(4f)) else if (sceneBeats > 0f) fmtBeats(sceneBeats) else "16") }
    var tail by remember { mutableStateOf("2") }
    var dither by remember { mutableStateOf(true) }; var norm by remember { mutableStateOf(false) }; var pre by remember { mutableStateOf(false) }
    val sel = ui.selectedTrack
    AlertDialog(onDismissRequest = { ui.dialog = null }, title = { Text(if (arrangement) "Export Arrangement range → WAV" else "Export Session → WAV (48 kHz)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Field("File name", name, { name = it }, Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { for (b in intArrayOf(16, 24, 32)) FilterChip(bits == b, { bits = b }, { Text(if (b == 32) "32f" else "$b-bit") }) }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(source == 0, { source = 0 }, { Text("Master") })
                    FilterChip(source == 1, { source = 1 }, { Text(if (sel != null) (if (sel.isGroup) "Group Bounce: ${sel.name}" else "Track: ${sel.name}") else "Track (select one)") }, enabled = sel != null)
                }
                if (source == 1) Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(pre, { pre = it }); Text("pre-fader", fontSize = 12.sp) }
                if (arrangement) Text("From beat ${"%.1f".format(ui.arr.selStart)}", fontSize = 11.sp)
                else Text("Starts from scene ${ui.selScene + 1}", fontSize = 11.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Field("Length (beats)", beatsTxt, { beatsTxt = it }, Modifier.weight(1f)); Field("Tail (s)", tail, { tail = it }, Modifier.weight(1f)) }
                val secs = (beatsTxt.replace(',', '.').toDoubleOrNull() ?: 0.0) * 60.0 / ui.bpm.coerceAtLeast(1f)
                Text("≈ " + (if (secs >= 3600) String.format("%d:%02d:%02d", (secs / 3600).toInt(), ((secs % 3600) / 60).toInt(), (secs % 60).toInt()) else String.format("%02d:%02d", (secs / 60).toInt(), (secs % 60).toInt())) + "  @ ${ui.bpm.toInt()} BPM", fontSize = 11.sp, color = Pal.dim)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (!arrangement) FilterChip(false, { if (sceneBeats > 0f) beatsTxt = fmtBeats(sceneBeats) }, { Text("Scene") }, enabled = sceneBeats > 0f)
                    for (bars in intArrayOf(4, 8, 16)) FilterChip(false, { beatsTxt = (bars * 4).toString() }, { Text("$bars bars") })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(dither, { dither = it }, enabled = bits == 16); Text("Dither (16-bit)", fontSize = 12.sp); Spacer(Modifier.width(8.dp))
                    Checkbox(norm, { norm = it }); Text("Normalize", fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val beats = beatsTxt.replace(',', '.').toDoubleOrNull() ?: 16.0; val tl = tail.replace(',', '.').toDoubleOrNull() ?: 0.0
                ui.dialog = null; ui.busy = true
                ui.scope.launch {
                    if (arrangement) { ui.arrPush(); Native.setArrExportStart(ui.arr.selStart.toDouble()) }
                    val r = ui.exportFile(name, bits, source, sel?.id ?: 0, if (arrangement) -2 else ui.selScene.coerceAtLeast(-1), beats, tl, pre, source == 1, dither, norm)
                    ui.busy = false; ui.message = if (r < 0) "Export failed or cancelled" else "Saved to Music/MiniDAW/${name}.wav"
                }
            }) { Text("Export") }
        },
        dismissButton = { TextButton(onClick = { ui.dialog = null }) { Text("Cancel") } })
}

/** Стэмы: каждая дорожка выбранного диапазона Arrangement рендерится в отдельный WAV (с эффектами и фейдером). */
@Composable
private fun StemsDialog(ui: UiState) {
    var bits by remember { mutableIntStateOf(24) }
    val tracks = ui.tracks.filter { !it.isGroup && ui.arr.places.any { p -> p.track == it.id } }
    AlertDialog(onDismissRequest = { ui.dialog = null }, title = { Text("Export stems (range ${"%.1f".format(ui.arr.selStart)}–${"%.1f".format(ui.arr.selEnd)})") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${tracks.size} track(s) with clips on the timeline", fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { for (b in intArrayOf(16, 24, 32)) FilterChip(bits == b, { bits = b }, { Text(if (b == 32) "32f" else "$b-bit") }) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                ui.dialog = null; ui.busy = true
                ui.scope.launch {
                    ui.arrPush(); val beats = (ui.arr.selEnd - ui.arr.selStart).toDouble().coerceAtLeast(1.0); var ok = 0
                    for (t in tracks) {
                        Native.setArrExportStart(ui.arr.selStart.toDouble())
                        if (ui.exportFile("stem_${t.id + 1}_${t.name}", bits, 1, t.id, -2, beats, 2.0, false, true, true, false) >= 0) ok++
                    }
                    ui.busy = false; ui.message = "$ok stem(s) saved to Music/MiniDAW"
                }
            }, enabled = tracks.isNotEmpty()) { Text("Export") }
        },
        dismissButton = { TextButton(onClick = { ui.dialog = null }) { Text("Cancel") } })
}

private fun fmtBeats(b: Float): String = if (b == b.toInt().toFloat()) b.toInt().toString() else String.format(java.util.Locale.US, "%.2f", b)
