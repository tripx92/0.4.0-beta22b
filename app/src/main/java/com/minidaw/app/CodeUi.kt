package com.minidaw.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlin.math.roundToInt

private val examples = listOf(
    "s(\"bd*2 [~ sn] bd [sn cp]\")",
    "s(\"bd(3,8) hh*8, ~ cp ~ <cp rm>\").fast(1)",
    "note(\"c2 [~ c3] eb2 <g1 f1>\").s(\"sawtooth\").lpf(sine.range(300, 2400))",
    "n(\"0 3 7 10 12 10 7 3\").add(12).s(\"fm\")",
    "note(\"<c3 e3 g3 b3>*4\").s(\"pluck\").rev()",
    "s(\"hh*16?\").gain(0.6)")
private val basicNames = listOf("Basic: Drums", "Basic: Euclid + Clap", "Basic: Acid Bass", "Basic: FM Arp", "Basic: Pluck Rev", "Basic: Hats")
private val presetNames = listOf("Presets ▾") + basicNames + StrudelPresets.names
private val presetCodes = listOf("") + examples + StrudelPresets.codes

/** Подсветка синтаксиса + подсветка шагов, играющих прямо сейчас. */
private class StrudelHighlight(val active: List<IntArray>) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val s = text.text
        val str = buildAnnotatedString {
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '"' || c == '\'') {
                    val e = s.indexOf(c, i + 1).let { if (it < 0) s.length - 1 else it }
                    withStyle(SpanStyle(color = Pal.green)) { append(s.substring(i, e + 1)) }; i = e + 1
                } else if (c == '.' && i + 1 < s.length && s[i + 1].isLetter()) {
                    var j = i + 1; while (j < s.length && (s[j].isLetterOrDigit() || s[j] == '_')) j++
                    withStyle(SpanStyle(color = Pal.yellow)) { append(s.substring(i, j)) }; i = j
                } else if (c.isLetter()) {
                    var j = i; while (j < s.length && (s[j].isLetterOrDigit() || s[j] == '_')) j++
                    withStyle(SpanStyle(color = Pal.orange)) { append(s.substring(i, j)) }; i = j
                } else if (c.isDigit()) { withStyle(SpanStyle(color = Color(0xFFB6A7FF))) { append(c) }; i++ }
                else { append(c); i++ }
            }
        }
        val b = AnnotatedString.Builder(str)
        for (a in active) if (a[0] in 0 until s.length && a[1] <= s.length && a[1] > a[0]) b.addStyle(SpanStyle(background = Pal.orange.copy(alpha = 0.55f), color = Color.Black), a[0], a[1])
        return TransformedText(b.toAnnotatedString(), OffsetMapping.Identity)
    }
}

@Composable
fun SynthCodeView(ui: UiState) {
    val t = ui.selectedTrack; val s = ui.selScene
    Column(Modifier.fillMaxSize().background(Pal.bg).verticalScroll(rememberScrollState()).padding(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (t == null || s < 0) { Text("Select a track in SESSION", color = Pal.dim, fontSize = 12.sp); return@Column }
        if (!t.isInst) { Text(L("${t.name}: аудиодорожка - стойка устройств (Strudel доступен на MIDI-дорожках)", "${t.name}: audio track - device rack (Strudel is available on MIDI tracks)"), color = Pal.dim, fontSize = 12.sp); DeviceRack(ui, t); return@Column }
        val clip = t.clips[s]
        var tv by remember(t.id, s) { mutableStateOf(TextFieldValue(clip.code.ifEmpty { examples[0] })) }
        var err by remember(t.id, s) { mutableStateOf("") }
        val compiled = remember(tv.text) { strudelCompile(tv.text) }
        fun eval() { err = ui.runStrudel(t, s, tv.text); if (err.isEmpty()) { if (!ui.playing) Native.c(Native.OP_PLAY); ui.press(t, s) } }
        var guide by remember { mutableStateOf(false) }
        if (guide) StrudelGuideDialog(onClose = { guide = false }) { code -> tv = TextFieldValue(code); guide = false; eval() }
        // ---- терминал
        Text("STRUDEL  ›  ${t.name}  ›  slot ${s + 1}", color = Pal.orange, fontSize = 11.sp)
        val active by remember(t.id, s) { derivedStateOf {
            ui.tick
            if (t.playing != s || compiled.error.isNotEmpty() || clip.code != tv.text) emptyList<IntArray>() else {
                val pos = ui.snap[Native.SNAP_HDR + t.id * Native.SNAP_TRK + 4] * compiled.lenBeats
                val out = ArrayList<IntArray>()
                for (i in 0 until compiled.count) { val st = compiled.notes[i * 4]; val ln = maxOf(compiled.notes[i * 4 + 1], 0.25f); if (pos >= st && pos < st + ln) out.add(intArrayOf(compiled.spans[i * 2], compiled.spans[i * 2 + 1])) }
                out
            } } }
        Box(Modifier.fillMaxWidth().heightIn(min = 90.dp).background(Brush.verticalGradient(listOf(Color(0xFF06131A), Color(0xFF0A0F16)))).border(1.dp, Pal.line).padding(8.dp)) {
            BasicTextField(tv, { tv = it }, Modifier.fillMaxWidth().onPreviewKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown && e.key == Key.Enter && (e.isCtrlPressed || e.isMetaPressed)) { eval(); true } else false },
                textStyle = TextStyle(color = HPal.text, fontFamily = FontFamily.Monospace, fontSize = 14.sp), cursorBrush = Brush.verticalGradient(listOf(HPal.orange, HPal.orange)),
                visualTransformation = StrudelHighlight(active))
        }
        if (err.isNotEmpty()) Text("⚠ $err", color = Pal.red, fontSize = 11.sp)
        else if (compiled.error.isNotEmpty() && tv.text.isNotBlank()) Text("… ${compiled.error}", color = Pal.dim, fontSize = 10.sp)
        else Text("${compiled.count} events • ${compiled.lenBeats / 4} cycle(s) • Ctrl+Enter = Eval", color = Pal.dim, fontSize = 10.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Btn("EVAL ▶", false, Modifier.width(70.dp).height(28.dp), Pal.orange, Pal.orange) { eval() }
            Btn("Stop", false, Modifier.width(48.dp).height(28.dp)) { ui.stopTrack(t) }
            Btn("Freeze → MIDI", clip.code.isNotEmpty(), Modifier.width(96.dp).height(28.dp)) { clip.code = ""; clip.name = "MIDI ${s + 1}" }
            Chooser(presetNames, 0, { if (it > 0) tv = TextFieldValue(presetCodes[it]) }, Modifier.width(230.dp))
            Btn("Guide / Справка", false, Modifier.width(120.dp).height(28.dp), Pal.blue, Pal.blue) { guide = true }
        }
        // ---- ноты редактируются в CLP
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("NOTES", color = Pal.dim, fontSize = 10.sp)
            if (clip.empty) Btn("New MIDI clip", false, Modifier.width(100.dp).height(26.dp)) { ui.newMidiClip(t, s) }
            else if (clip.type == 2) Btn(L("Открыть ноты в CLP", "Open notes in CLP"), false, Modifier.width(170.dp).height(26.dp), Pal.orange) { ui.tab = 2 }
            if (clip.type == 2 && clip.code.isNotEmpty()) Text(L("ноты Strudel — только просмотр", "Strudel notes are read-only"), color = Pal.dim, fontSize = 9.sp)
        }
        DeviceRack(ui, t)
        if (t.isInst && t.instType == 7) WavetablePanel(ui, t)
    }
}

/** Мост JS → Kotlin: кнопка «Try» в HTML вызывает Android.tryCode(code). Вызывается из потока WebView, поэтому уходим в главный. */
private class GuideBridge(val onTry: (String) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    @JavascriptInterface fun tryCode(code: String?) { if (!code.isNullOrBlank()) main.post { onTry(code) } }
}

/** Справочник Strudel: локальный HTML (RU/EN по Lang.ru) в WebView с тёмным фоном. «Try» вставляет код в редактор и запускает воспроизведение. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun StrudelGuideDialog(onClose: () -> Unit, onTry: (String) -> Unit) {
    val url = if (Lang.ru) "file:///android_asset/strudel_guide_ru.html" else "file:///android_asset/strudel_guide_en.html"
    val latest by rememberUpdatedState(onTry)
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        Column(Modifier.fillMaxSize(0.96f).background(Color(0xFF1E1E1E)).border(1.dp, Color(0xFF454545))) {
            Row(Modifier.fillMaxWidth().background(Color(0xFF262626)).padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (Lang.ru) "Strudel — справочник" else "Strudel guide", color = Color(0xFFFF764D), fontSize = 13.sp, modifier = Modifier.weight(1f))
                Btn(if (Lang.ru) "Закрыть" else "Close", false, Modifier.width(80.dp).height(30.dp)) { onClose() }
            }
            AndroidView(modifier = Modifier.fillMaxWidth().weight(1f), factory = { ctx ->
                WebView(ctx).apply {
                    setBackgroundColor(0xFF1E1E1E.toInt())
                    settings.javaScriptEnabled = true
                    settings.allowFileAccess = false      // только assets через file:///android_asset
                    settings.allowContentAccess = false
                    webViewClient = WebViewClient()
                    addJavascriptInterface(GuideBridge { latest(it) }, "Android")
                    loadUrl(url)
                }
            }, onRelease = { it.removeJavascriptInterface("Android"); it.destroy() })
        }
    }
}
