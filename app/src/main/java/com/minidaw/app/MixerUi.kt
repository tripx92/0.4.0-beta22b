package com.minidaw.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.ln
import kotlin.math.pow

/** Вкладка MIXER: полноразмерные каналы (с группами), Send A/B, кроссфейдер A|B, возвраты и мастер. */
@Composable
fun MixerView(ui: UiState) {
    Row(Modifier.fillMaxSize().background(Pal.bg)) {
        Row(Modifier.weight(1f).fillMaxHeight().horizontalScroll(rememberScrollState())) {
            val vis = ui.visible()
            vis.forEachIndexed { i, t -> key(t.id) { Strip(ui, t, i + 1) } }
            ReturnStrip(ui, 0); ReturnStrip(ui, 1)
        }
        MasterStrip(ui)
    }
}

@Composable
private fun StripFrame(title: String, color: Color, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.width(86.dp).fillMaxHeight().padding(end = 1.dp).background(Pal.panel)) {
        Box(Modifier.fillMaxWidth().height(24.dp).background(color), contentAlignment = Alignment.Center) { Text(title, fontSize = 10.sp, color = Color.Black, maxLines = 1) }
        Column(Modifier.weight(1f).fillMaxWidth().padding(3.dp), verticalArrangement = Arrangement.spacedBy(3.dp), content = content)
    }
}

@Composable
private fun Strip(ui: UiState, t: TrackUi, number: Int) {
    val c = t.cfg
    StripFrame((if (t.parent >= 0) "↳ " else "") + t.name, t.colorC) {
        if (!t.isGroup) Chooser(listOf("No filter", "Low-pass", "High-pass"), c[12].toInt(), { ui.setTrack(t, Native.T_STRIP, it.toFloat()) }, Modifier.fillMaxWidth())
        if (!t.isGroup && c[12] > 0.5f) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            val hz = 20f * 1000f.pow(c[13]); val q = 0.6f + c[14] * c[14] * 10f
            Knob("Freq", c[13], if (hz >= 1000f) String.format(java.util.Locale.US, "%.2f kHz", hz / 1000f) else String.format(java.util.Locale.US, "%.0f Hz", hz), Pal.orange, { ui.setTrack(t, Native.T_CUT, it) }, default = 0.6f,
                edit = NumEdit(hz, 20f, 20000f, "Hz", 0, 100f, 1f) { v -> ui.setTrack(t, Native.T_CUT, (ln(v / 20f) / ln(1000f)).coerceIn(0f, 1f)) }, knob = 28.dp)
            Knob("Res", c[14], String.format(java.util.Locale.US, "Q %.1f", q), Pal.orange, { ui.setTrack(t, Native.T_RES, it) }, default = 0.2f,
                edit = NumEdit(q, 0.6f, 10.6f, "Q", 1, 0.5f, 0.1f) { v -> ui.setTrack(t, Native.T_RES, kotlin.math.sqrt(((v - 0.6f) / 10f).coerceAtLeast(0f)).coerceIn(0f, 1f)) }, knob = 28.dp)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            if (!t.isGroup) PctKnob("Drive", c[15], Pal.yellow, 0f) { ui.setTrack(t, Native.T_DRIVE, it) }
            PanKnob(c[4], { ui.setTrack(t, Native.T_PAN, it) })
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            SendKnobU("Send A", c[5]) { ui.setTrack(t, Native.T_SENDA, it) }
            SendKnobU("Send B", c[6]) { ui.setTrack(t, Native.T_SENDB, it) }
        }
        Row(Modifier.fillMaxWidth().height(22.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            Btn("$number", c[7] > 0.5f, Modifier.weight(1f).fillMaxHeight(), Pal.yellow) { ui.setTrack(t, Native.T_ACTIVE, if (c[7] > 0.5f) 0f else 1f) }
            Btn("S", c[8] > 0.5f, Modifier.weight(1f).fillMaxHeight(), Pal.blue) { ui.setTrack(t, Native.T_SOLO, if (c[8] > 0.5f) 0f else 1f) }
            if (!t.isGroup) Btn("●", t.armed, Modifier.weight(1f).fillMaxHeight(), Pal.red) { ui.setTrack(t, Native.T_ARM, if (t.armed) 0f else 1f) }
        }
        Row(Modifier.fillMaxWidth().height(18.dp), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
            val x = c[9].toInt()
            Btn("A", x == 0, Modifier.weight(1f).fillMaxHeight(), Pal.orange) { ui.setTrack(t, Native.T_XF, 0f) }
            Btn("–", x == 1, Modifier.weight(1f).fillMaxHeight(), Pal.dim) { ui.setTrack(t, Native.T_XF, 1f) }
            Btn("B", x == 2, Modifier.weight(1f).fillMaxHeight(), Pal.orange) { ui.setTrack(t, Native.T_XF, 2f) }
        }
        VFader(c[3], { ui.setTrack(t, Native.T_VOL, it) }, ui, t.id * 2, Modifier.weight(1f).fillMaxWidth())
        VolPlate(c[3], "Volume", { ui.setTrack(t, Native.T_VOL, it) }, Modifier.fillMaxWidth().height(20.dp))
    }
}

@Composable
private fun ReturnStrip(ui: UiState, r: Int) {
    val pc = ui.project
    StripFrame(if (r == 0) "A · Reverb" else "B · Delay", Pal.panel2) {
        if (r == 0) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) { PctKnob("Size", pc[4], Pal.blue, 0.5f) { ui.setRet(0, 1, it) }; PctKnob("Damp", pc[5], Pal.blue, 0.5f) { ui.setRet(0, 2, it) } }
        else {
            Chooser(listOf("1/16", "1/8", "1/8D", "1/4", "1/4D", "1/2", "1 Bar"), (pc[7] * 6.99f).toInt(), { ui.setRet(1, 1, (it + 0.5f) / 7f) }, Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) { PctKnob("Fdbk", pc[8], Pal.blue, 0.4f) { ui.setRet(1, 2, it) }; PctKnob("Tone", pc[9], Pal.blue, 0.5f) { ui.setRet(1, 3, it) } }
        }
        VFader(pc[2 + r], { ui.setRet(r, 0, it) }, ui, Native.MAX_TRACKS * 2 + 2 + r * 2, Modifier.weight(1f).fillMaxWidth())
        VolPlate(pc[2 + r], if (r == 0) "Return A" else "Return B", { ui.setRet(r, 0, it) }, Modifier.fillMaxWidth().height(20.dp))
    }
}

@Composable
private fun MasterStrip(ui: UiState) {
    val pc = ui.project
    StripFrame("MASTER", Pal.orange) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            Knob("X-fade", pc[11], when { pc[11] < 0.495f -> "A ${Math.round((0.5f - pc[11]) * 200f)}%"; pc[11] > 0.505f -> "B ${Math.round((pc[11] - 0.5f) * 200f)}%"; else -> "C" }, Pal.orange, { ui.setMaster(1, it) }, default = 0.5f, bipolar = true,
                edit = NumEdit((pc[11] - 0.5f) * 200f, -100f, 100f, "% (A−/B+)", 0, 10f, 1f, listOf("Center" to { 0f })) { v -> ui.setMaster(1, v / 200f + 0.5f) }, knob = 28.dp)
            PctKnob("Cue", pc[12], Pal.blue, 0.5f) { ui.setMaster(4, it) }
        }
        Btn("LIMITER", pc[14] > 0.5f, Modifier.fillMaxWidth().height(22.dp), Pal.green) { ui.setMaster(3, if (pc[14] > 0.5f) 0f else 1f) }
        Btn("CLIPPER", pc[19] > 0.5f, Modifier.fillMaxWidth().height(22.dp), Pal.orange) { ui.setMaster(7, if (pc[19] > 0.5f) 0f else 1f) }
        if (pc[19] > 0.5f) Knob("Drive", pc[52] / 18f, String.format(java.util.Locale.US, "%.1f dB", pc[52]), Pal.orange, { ui.setMaster(8, Math.round(it * 180f) / 10f) }, default = 0f,
            edit = NumEdit(pc[52], 0f, 18f, "dB", 1, 1f, 0.1f, listOf("0 dB" to { 0f }, "6 dB" to { 6f }, "12 dB" to { 12f })) { v -> ui.setMaster(8, v.coerceIn(0f, 18f)) }, knob = 28.dp)
        VFader(pc[10], { ui.setMaster(0, it) }, ui, Native.MAX_TRACKS * 2, Modifier.weight(1f).fillMaxWidth())
        VolPlate(pc[10], "Master", { ui.setMaster(0, it) }, Modifier.fillMaxWidth().height(20.dp))
        Btn("Stop All", false, Modifier.fillMaxWidth().height(22.dp)) { ui.stopAll() }
    }
}
