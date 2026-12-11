package com.minidaw.app

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.*

/** Расширенные параметры Pure Sub (id для Native.c(OP_INST_SET, b = 16 + id); зеркало в TrackUi.wtX). Зеркало enum PsExt в PureSub.h. */
const val PS_RESET = 0; const val PS_PHASE = 1; const val PS_MONO = 2; const val PS_GLIDE = 3; const val PS_DUCKRATE = 4
const val PS_LAYER_LVL = 5; const val PS_LAYER_PITCH = 6; const val PS_LAYER_LEN = 7; const val PS_LAYER_FOLLOW = 8; const val PS_VELAMT = 9; const val PS_N = 10

private fun us(f: String, vararg a: Any) = String.format(Locale.US, f, *a)
private fun expv(v: Float, lo: Float, hi: Float) = lo * (hi / lo).pow(v.coerceIn(0f, 1f))

/** Значение основного параметра Pure Sub в реальных единицах. */
fun psText(i: Int, v: Float): String = when (i) {
    0 -> listOf("Sine", "Triangle", "Soft Sq", "Sat Sine")[min(3, (v * 3f + 0.5f).toInt())].let { if (abs(v * 3f - round(v * 3f)) > 0.15f) "morph" else it }
    1 -> { val o = (v * 3f).roundToInt() - 2; if (o > 0) "+$o oct" else "$o oct" }
    5 -> us("+%.0f st", v * 36f)
    6 -> us("%.0f ms", expv(v, 5f, 300f))
    8 -> expv(v, 30f, 20000f).let { if (it >= 1000f) us("%.1f kHz", it / 1000f) else us("%.0f Hz", it) }
    9 -> us("%.1f ms", expv(v, 0.6f, 80f)); 10 -> us("%.0f ms", expv(v, 20f, 2500f)); 12 -> us("%.0f ms", expv(v, 10f, 1500f)); 14 -> us("%.0f ms", expv(v, 30f, 400f))
    else -> us("%.0f%%", v * 100f)
}
fun psEdit(i: Int, v: Float, set: (Float) -> Unit): NumEdit? = when (i) {
    5 -> NumEdit(v * 36f, 0f, 36f, "st", 1, 2f, 0.5f) { x -> set(x / 36f) }
    6 -> NumEdit(expv(v, 5f, 300f), 5f, 300f, "ms", 0, 20f, 1f) { x -> set(ln(x / 5f) / ln(60f)) }
    8 -> NumEdit(expv(v, 30f, 20000f), 30f, 20000f, "Hz", 0, 50f, 5f) { x -> set(ln(x / 30f) / ln(20000f / 30f)) }
    9 -> NumEdit(expv(v, 0.6f, 80f), 0.6f, 80f, "ms", 1, 5f, 0.5f) { x -> set(ln(x / 0.6f) / ln(80f / 0.6f)) }
    10 -> NumEdit(expv(v, 20f, 2500f), 20f, 2500f, "ms", 0, 100f, 10f) { x -> set(ln(x / 20f) / ln(125f)) }
    12 -> NumEdit(expv(v, 10f, 1500f), 10f, 1500f, "ms", 0, 50f, 5f) { x -> set(ln(x / 10f) / ln(150f)) }
    14 -> NumEdit(expv(v, 30f, 400f), 30f, 400f, "ms", 0, 20f, 5f) { x -> set(ln(x / 30f) / ln(400f / 30f)) }
    1, 0 -> null
    else -> NumEdit(v * 100f, 0f, 100f, "%", 0, 5f, 1f) { x -> set(x / 100f) }
}

/** Вторая карточка Pure Sub: фазовый сброс, моно/глайд, Duck, слой атаки (сэмпл). */
@Composable
fun PureSubExtCard(ui: UiState, t: TrackUi, bindCol: androidx.compose.ui.graphics.Color?) {
    val x = t.wtX
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u: Uri? ->
        if (u != null) { try { ui.ctx.contentResolver.takePersistableUriPermission(u, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Throwable) {}; ui.loadSubLayer(t.id, u) }
    }
    @Composable fun K(id: Int, name: String, text: String, default: Float, edit: NumEdit? = null) {
        Knob(name, x[id], text, Pal.green, { ui.setExt(t, id, it) }, default = default, edit = edit)
    }
    DeviceCardPublic("SUB · PHASE / DUCK / ATTACK", Pal.green, Modifier.width(60.dp * 4 + 24.dp * 4)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Btn("Phase Reset", x[PS_RESET] > 0.5f, Modifier.width(96.dp).height(26.dp), Pal.green) { ui.setExt(t, PS_RESET, if (x[PS_RESET] > 0.5f) 0f else 1f) }
            Btn("Mono", x[PS_MONO] > 0.5f, Modifier.width(54.dp).height(26.dp), Pal.green) { ui.setExt(t, PS_MONO, if (x[PS_MONO] > 0.5f) 0f else 1f) }
            Btn(if (x[PS_DUCKRATE] < 0.5f) "Duck 1/4" else "Duck 1/8", false, Modifier.width(78.dp).height(26.dp), Pal.yellow) { ui.setExt(t, PS_DUCKRATE, if (x[PS_DUCKRATE] < 0.5f) 1f else 0f) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            K(PS_PHASE, "Phase", us("%.0f°", x[PS_PHASE] * 360f), 0f, NumEdit(x[PS_PHASE] * 360f, 0f, 360f, "°", 0, 45f, 5f) { v -> ui.setExt(t, PS_PHASE, v / 360f) })
            K(PS_GLIDE, "Glide", if (x[PS_GLIDE] < 0.01f) "off" else us("%.0f ms", expv(x[PS_GLIDE], 4f, 500f)), 0.3f)
            K(PS_VELAMT, "Vel>Amp", us("%.0f%%", x[PS_VELAMT] * 100f), 0.6f)
        }
        Text(L("Слой атаки (кик / щелчок) поверх саба", "Attack layer (kick / click) over the sub"), fontSize = 9.sp, color = Pal.dim)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Btn(L("Загрузить…", "Load…"), false, Modifier.width(86.dp).height(26.dp), Pal.orange) { pick.launch(arrayOf("audio/*", "application/ogg")) }
            Btn(L("Убрать", "Clear"), false, Modifier.width(60.dp).height(26.dp)) { ui.setExt(t, PS_LAYER_LVL, 0f) }
            Btn("Follow", x[PS_LAYER_FOLLOW] > 0.5f, Modifier.width(58.dp).height(26.dp), Pal.green) { ui.setExt(t, PS_LAYER_FOLLOW, if (x[PS_LAYER_FOLLOW] > 0.5f) 0f else 1f) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            K(PS_LAYER_LVL, "Layer", us("%.0f%%", x[PS_LAYER_LVL] * 100f), 0.6f)
            K(PS_LAYER_PITCH, "L.Pitch", us("%+.0f st", (x[PS_LAYER_PITCH] - 0.5f) * 48f), 0.5f, NumEdit((x[PS_LAYER_PITCH] - 0.5f) * 48f, -24f, 24f, "st", 0, 12f, 1f) { v -> ui.setExt(t, PS_LAYER_PITCH, v / 48f + 0.5f) })
            K(PS_LAYER_LEN, "L.Length", us("%.0f ms", expv(x[PS_LAYER_LEN], 10f, 500f)), 0.45f, NumEdit(expv(x[PS_LAYER_LEN], 10f, 500f), 10f, 500f, "ms", 0, 50f, 5f) { v -> ui.setExt(t, PS_LAYER_LEN, ln(v / 10f) / ln(50f)) })
        }
    }
}
