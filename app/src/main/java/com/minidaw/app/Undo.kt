package com.minidaw.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Одна правка: undo/redo-замыкания; key объединяет подряд идущие правки одного параметра (перетаскивание ползунка = один шаг). */
class UndoEdit(val label: String, val key: String, var stamp: Long, val undo: () -> Unit, var redo: () -> Unit)

/**
 * История Undo/Redo на уровне интерфейса: параметры клипов, Warp-маркеры, обрезка, микшер, темп.
 * Деструктивные операции над звуком (Crop, Duplicate Loop, удаление / перенос клипа) очищают записи этого клипа через purge().
 */
class UndoHistory {
    val past = mutableStateListOf<UndoEdit>()
    val future = mutableStateListOf<UndoEdit>()
    private var silent = 0
    private var group: MutableList<UndoEdit>? = null
    val canUndo get() = past.isNotEmpty()
    val canRedo get() = future.isNotEmpty()
    var mergeMs = 800L

    fun record(key: String, label: String, undo: () -> Unit, redo: () -> Unit, now: Long = System.currentTimeMillis()) {
        if (silent > 0) return
        val g = group
        if (g != null) { g.add(UndoEdit(label, key, now, undo, redo)); return }
        val top = past.lastOrNull()
        if (top != null && top.key == key && now - top.stamp < mergeMs && future.isEmpty()) { top.redo = redo; top.stamp = now; return }
        past.add(UndoEdit(label, key, now, undo, redo)); future.clear()
        while (past.size > 100) past.removeAt(0)
    }

    /** Все правки внутри block становятся одним шагом (например, Trim = Start + Length + маркеры). */
    fun <T> grouped(label: String, block: () -> T): T {
        if (group != null || silent > 0) return block()
        val g = mutableListOf<UndoEdit>(); group = g
        val r = try { block() } finally { group = null }
        if (g.isNotEmpty()) {
            val items = g.toList()
            record("g:" + items.first().key + ":" + items.size, label, { for (e in items.asReversed()) e.undo() }, { for (e in items) e.redo() })
        }
        return r
    }

    /** Выполнить без записи в историю (загрузка сессии, служебные операции). */
    fun <T> silently(block: () -> T): T { silent++; try { return block() } finally { silent-- } }

    fun purge(prefix: String) { past.removeAll { it.key.startsWith(prefix) || it.key.startsWith("g:$prefix") }; future.removeAll { it.key.startsWith(prefix) || it.key.startsWith("g:$prefix") } }
    fun clear() { past.clear(); future.clear() }

    fun undo(): String? {
        val e = past.removeLastOrNull() ?: return null
        silent++; try { e.undo() } finally { silent-- }
        future.add(e); return e.label
    }
    fun redo(): String? {
        val e = future.removeLastOrNull() ?: return null
        silent++; try { e.redo() } finally { silent-- }
        past.add(e); return e.label
    }
}

val CLIP_LABELS: Map<Int, String> by lazy {
    mapOf(Native.C_GAIN to "Clip Gain", Native.C_TRANSPOSE to "Transpose", Native.C_LOOP to "Loop", Native.C_WARP to "Warp mode", Native.C_LEN to "Length",
        Native.C_LMODE to "Launch mode", Native.C_LEGATO to "Legato", Native.C_LQ to "Launch quantize", Native.C_START to "Start", Native.C_REVERSE to "Reverse",
        Native.C_BPM to "Source BPM", Native.C_DETUNE to "Detune", Native.C_ENV to "Envelope", Native.C_ENVD to "Envelope depth",
        Native.C_LSTART to "Loop Start", Native.C_FADE to "Fade", Native.C_FADEIN to "Fade In")
}

/** Кнопки ↶ / ↷ (неактивные приглушены). */
@Composable
fun UndoRedoButtons(ui: UiState, w: Int = 26) {
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Btn("↶", ui.hist.canUndo, Modifier.width(w.dp).height(26.dp), Pal.orange, Pal.btn) { ui.undo() }
        Btn("↷", ui.hist.canRedo, Modifier.width(w.dp).height(26.dp), Pal.orange, Pal.btn) { ui.redo() }
    }
}
