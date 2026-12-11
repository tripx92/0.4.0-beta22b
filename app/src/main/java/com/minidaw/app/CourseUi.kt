package com.minidaw.app

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private class CourseBridge(val onGo: (String) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    @JavascriptInterface fun goTab(name: String?) { if (!name.isNullOrBlank()) main.post { onGo(name) } }
}

/** Интерактивный курс «Learn TreeDAW»: HTML из assets (RU/EN) с SVG-схемами; кнопки уроков переключают вкладки приложения, прогресс хранится в localStorage WebView. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun CourseDialog(ui: UiState) {
    val url = if (Lang.ru) "file:///android_asset/learn_treedaw_ru.html" else "file:///android_asset/learn_treedaw_en.html"
    val onGo = { name: String ->
        when (name) {
            "session" -> ui.tab = 0; "arrange" -> ui.tab = 1; "clip" -> ui.tab = 2; "mixer" -> ui.tab = 3
            "code", "strudel" -> ui.tab = 4; "tree" -> ui.tab = 5
        }
        ui.dialog = if (name == "harmony") "harmony" else null
    }
    val latest by rememberUpdatedState(onGo)
    Dialog(onDismissRequest = { ui.dialog = null }, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        Column(Modifier.fillMaxSize(0.96f).background(Color(0xFF1E1E1E)).border(1.dp, Color(0xFF454545))) {
            Row(Modifier.fillMaxWidth().background(Color(0xFF262626)).padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Learn TreeDAW", color = Color(0xFFFF764D), fontSize = 13.sp, modifier = Modifier.weight(1f))
                Btn(L("Закрыть", "Close"), false, Modifier.width(80.dp).height(30.dp)) { ui.dialog = null }
            }
            AndroidView(modifier = Modifier.fillMaxWidth().weight(1f), factory = { ctx ->
                WebView(ctx).apply {
                    setBackgroundColor(0xFF1E1E1E.toInt())
                    settings.javaScriptEnabled = true; settings.domStorageEnabled = true
                    settings.allowFileAccess = false; settings.allowContentAccess = false
                    webViewClient = WebViewClient()
                    addJavascriptInterface(CourseBridge { latest(it) }, "Android")
                    loadUrl(url)
                }
            }, onRelease = { it.removeJavascriptInterface("Android"); it.destroy() })
        }
    }
}
