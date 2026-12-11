package com.minidaw.app

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Кнопка с повтором: короткое нажатие - onTap, удержание (после 0.35 с) - onHold каждые 70 мс. */
@Composable
fun HoldBtn(label: String, modifier: Modifier = Modifier, onTap: () -> Unit, onHold: () -> Unit) {
    val scope = rememberCoroutineScope(); var down by remember { mutableStateOf(false) }
    Box(modifier.background(if (down) Pal.orange else Pal.btn, RoundedCornerShape(2.dp))
        .pointerInput(Unit) {
            detectTapGestures(onPress = {
                down = true; var fired = false
                val job: Job = scope.launch { delay(350); fired = true; while (true) { onHold(); delay(70) } }
                val released = tryAwaitRelease(); job.cancel(); down = false
                if (released && !fired) onTap()
            })
        }, contentAlignment = Alignment.Center) { Text(label, color = if (down) Color.Black else Pal.text, fontSize = 15.sp) }
}

/** Поле темпа верхней панели: тап по числу открывает ввод (без конфликта со свайпом), рядом - и + (тап 1.0 BPM, удержание плавно по 0.1). */
@Composable
fun BpmControl(ui: UiState) {
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
        UndoRedoButtons(ui); Spacer(Modifier.width(4.dp))
        HoldBtn("−", Modifier.width(26.dp).height(26.dp), { ui.setBpm(ui.bpm - 1f) }, { ui.setBpm(ui.bpm - 0.1f) })
        Box(Modifier.width(60.dp).height(26.dp).background(Pal.field, RoundedCornerShape(2.dp))
            .pointerInput(Unit) { detectTapGestures(onTap = { ui.dialog = "bpm" }) }, contentAlignment = Alignment.Center) { Text(String.format("%.2f", ui.bpm), color = Pal.text, fontSize = 14.sp) }
        HoldBtn("+", Modifier.width(26.dp).height(26.dp), { ui.setBpm(ui.bpm + 1f) }, { ui.setBpm(ui.bpm + 0.1f) })
    }
}
