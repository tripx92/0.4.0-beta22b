package com.minidaw.app

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

// ===================================================================== Arrangement (состояние UI)
class Place(track: Int, scene: Int, start: Float, len: Float) {
    var track by mutableIntStateOf(track)
    var scene by mutableIntStateOf(scene)
    var start by mutableFloatStateOf(start)
    var len by mutableFloatStateOf(len)
}
class AutoPt(val beat: Float, val v: Float)
class Lane(val track: Int, val param: Int) { val pts = mutableStateListOf<AutoPt>() }   // param: 0 vol, 1 pan, 2 sendA, 3 sendB, 4 cutoff

class ArrState {
    val places = mutableStateListOf<Place>()
    val lanes = mutableStateListOf<Lane>()
    var zoom by mutableFloatStateOf(22f)            // dp на долю
    var on by mutableStateOf(false)                  // воспроизведение с таймлайна
    var recording by mutableStateOf(false)           // Global Record
    var selStart by mutableFloatStateOf(0f); var selEnd by mutableFloatStateOf(16f)   // диапазон экспорта (доли)
    var laneParam by mutableIntStateOf(0)
    var selPlace by mutableStateOf<Place?>(null)     // выбранный блок (кнопки точного сдвига)
    var dropTrack by mutableIntStateOf(-1)           // подсветка дорожки-цели при вертикальном перетаскивании
    var snap by mutableFloatStateOf(1f)              // шаг привязки (доли)
    val open = HashMap<Int, Pair<Int, Float>>()      // трек -> (сцена, начало) для записи
    fun lane(track: Int, param: Int): Lane = lanes.firstOrNull { it.track == track && it.param == param } ?: Lane(track, param).also { lanes.add(it) }
    fun end(): Float = max(32f, (places.maxOfOrNull { it.start + it.len } ?: 0f) + 16f)
}

fun UiState.arrPush() {
    val p = FloatArray(arr.places.size * 4)
    arr.places.forEachIndexed { i, q -> p[i * 4] = q.track.toFloat(); p[i * 4 + 1] = q.scene.toFloat(); p[i * 4 + 2] = q.start; p[i * 4 + 3] = q.len }
    val l = ArrayList<Float>()
    for (ln in arr.lanes) { if (ln.pts.isEmpty()) continue; l.add(ln.track.toFloat()); l.add(ln.param.toFloat()); l.add(ln.pts.size.toFloat()); for (pt in ln.pts.sortedBy { it.beat }.take(64)) { l.add(pt.beat); l.add(pt.v) } }
    Native.arrPut(p, arr.places.size, l.toFloatArray(), l.size)
}
fun UiState.arrSetOn(v: Boolean) { arr.on = v; if (v) { tree.on = false; arr.recording = false; Native.c(Native.OP_ARR_REC, 0); arrPush() }; Native.c(Native.OP_ARR_ON, if (v) 1 else 0) }
fun UiState.arrSetRecord(v: Boolean) {
    if (v) { arr.on = false; Native.c(Native.OP_ARR_ON, 0); arr.recording = true; Native.c(Native.OP_ARR_REC, 1); if (!playing) Native.c(Native.OP_PLAY) }
    else { arr.recording = false; Native.c(Native.OP_ARR_REC, 0); arrCloseAll(snap[0]); arrPush() }
}
private fun UiState.arrCloseAll(beat: Float) {
    for ((t, o) in arr.open.toList()) if (beat - o.second > 0.05f) arr.places.add(Place(t, o.first, o.second, beat - o.second))
    arr.open.clear()
}
/** Вызывается из цикла опроса: забирает события Global Record из движка (метки времени ставит аудио-поток). */
fun UiState.arrPollEvents() {
    if (!arr.recording) return
    val ev = FloatArray(96); val n = Native.arrPoll(ev)
    for (i in 0 until n) {
        val t = ev[i * 3].toInt(); val sl = ev[i * 3 + 1].toInt(); val b = ev[i * 3 + 2]
        arr.open.remove(t)?.let { if (b - it.second > 0.05f) arr.places.add(Place(t, it.first, it.second, b - it.second)) }
        if (sl >= 0) arr.open[t] = sl to b
    }
}
fun UiState.arrRecordAuto(trackId: Int, param: Int, v: Float) {
    if (!arr.recording || !playing || param > 3) return
    val ln = arr.lane(trackId, param); val b = snap[0]
    val last = ln.pts.lastOrNull(); if (last != null && abs(last.beat - b) < 0.12f) ln.pts[ln.pts.size - 1] = AutoPt(b, v) else if (ln.pts.size < 64) ln.pts.add(AutoPt(b, v))
}
fun UiState.arrAddClip(t: TrackUi, scene: Int, at: Float) {
    val len = t.clips[scene].lenBeats; if (len <= 0f) return
    arr.places.add(Place(t.id, scene, at, len)); arrPush()
}
fun UiState.arrSeek(beat: Float) { Native.c(Native.OP_SEEK, 0, 0, 0, max(0f, beat)); if (arr.on) arrPush() }

// ===================================================================== Strudel
class StrudelResult(val error: String, val lenBeats: Float, val notes: FloatArray, val count: Int, val spans: IntArray, val hdr: FloatArray)

fun strudelCompile(code: String): StrudelResult {
    val out = FloatArray(16 + 2048 + 1024)
    val err = Native.strudelCompile(code, out)
    val cnt = out[11].toInt().coerceIn(0, 512)
    val spans = IntArray(cnt * 2) { out[16 + 2048 + it].toInt() }
    return StrudelResult(err, out[1], out.copyOfRange(16, 16 + cnt * 4), cnt, spans, out.copyOfRange(0, 16))
}
private fun cutNorm(hz: Float) = (ln(hz.coerceIn(20f, 20000f) / 20f) / ln(1000f)).coerceIn(0f, 1f)

/** Компилирует Strudel-код и кладёт результат в слот как MIDI-клип. Возвращает текст ошибки или "". */
fun UiState.runStrudel(t: TrackUi, s: Int, code: String): String {
    if (!t.isInst) return "Strudel works on MIDI tracks (use +MIDI)"
    val r = strudelCompile(code); if (r.error.isNotEmpty()) return r.error
    val voice = r.hdr[2].toInt()
    if (voice >= 0 && t.instType != voice) setInstType(t, voice)
    else if (voice < 0 && t.instType < 0) setInstType(t, 0)
    hist.purge("c:${t.id}:$s:"); Native.setClipNotes(t.id, s, r.notes, r.count, r.lenBeats)
    val c = t.clips[s]
    // Strudel-паттерн привязан к глобальной фазе такта: новый код-клип стартует в режиме Synced, чтобы перезапуск не сбивал сетку других дорожек
    if (c.code.isEmpty()) setClip(t, s, Native.C_LEGATO, 2f)
    c.code = code; if (c.name.isEmpty() || c.name.startsWith("MIDI") || c.name.startsWith("Strudel")) c.name = "Strudel ${s + 1}"
    scope.launch { delay(80); val a = FloatArray(32); if (Native.getClipInfo(t.id, s, a)) c.info = a }
    val lpf = r.hdr[4]; val hpf = r.hdr[5]
    if (r.hdr[6] > 0.5f) {   // lpf(sine.range(a,b)) -> LFO (слот 0) на срез канального фильтра
        val lo = r.hdr[7].coerceAtLeast(20f); val hi = r.hdr[8].coerceAtLeast(lo + 1f)
        setTrack(t, Native.T_STRIP, 1f); setTrack(t, Native.T_CUT, cutNorm(Math.sqrt((lo * hi).toDouble()).toFloat()))
        val beats = (r.hdr[9] * 4f).coerceIn(0.125f, 16f); val tbl = floatArrayOf(16f, 8f, 4f, 2f, 1f, 0.5f, 0.25f, 0.125f)
        var bi = 0; for (i in tbl.indices) if (abs(tbl[i] - beats) < abs(tbl[bi] - beats)) bi = i
        setMod(t, 0, 0, 1f); setMod(t, 0, 1, bi / 7f); setMod(t, 0, 2, r.hdr[10]); setMod(t, 0, 3, 1f)
        setRoute(t, 0, 0, 5, 0, 0, ((cutNorm(hi) - cutNorm(lo)) / 2f).coerceIn(0f, 1f))
    } else if (lpf > 0f) { clearRoute(t, 0); setTrack(t, Native.T_STRIP, 1f); setTrack(t, Native.T_CUT, cutNorm(lpf)) }
    else if (hpf > 0f) { clearRoute(t, 0); setTrack(t, Native.T_STRIP, 2f); setTrack(t, Native.T_CUT, cutNorm(hpf)) }
    return ""
}

// ===================================================================== Split Stems
fun UiState.splitStems(src: TrackUi, scene: Int) {
    val clip = src.clips[scene]; if (clip.type != 1) { message = "Select an audio clip first"; return }
    val names = listOf("Drums", "Bass", "Vocals", "Other"); val dst = ArrayList<TrackUi>()
    for (n in names) { val t = addTrack(0, src.parent) ?: return; t.name = "${src.name} $n"; t.color = src.color + dst.size + 1; dst.add(t) }
    val info = clip.info.copyOf(); busy = true
    scope.launch {
        delay(250)
        hist.clear(); val ok = withContext(Dispatchers.Default) { Native.splitStems(src.id, scene, IntArray(4) { dst[it].id }) }
        if (!ok) message = "Split failed" else {
            delay(250)
            for (t in dst) {   // тот же Warp / темп / длина, что у исходника
                for (p in intArrayOf(Native.C_WARP, Native.C_BPM, Native.C_LEN, Native.C_LOOP)) { val i = CLIP_IDX[p] ?: continue; setClip(t, scene, p, info[i]) }
                t.clips[scene].name = t.name
            }
        }
        busy = false
    }
}

// ===================================================================== JSON-сессия
private val voiceNames = Names.inst
fun UiState.sessionToJson(): String {
    val root = JSONObject(); root.put("format", "treedaw-1"); root.put("bpm", bpm.toDouble()); root.put("quant", project[1].toInt()); root.put("scenes", sceneCount); root.put("keyRoot", keyRoot); root.put("keyScale", keyScale); root.put("scaleLock", scaleLock)
    root.put("master", JSONObject().put("vol", project[10].toDouble()).put("lim", project[14] > 0.5f).put("ceil", project[13].toDouble()).put("clip", project[19] > 0.5f).put("drive", project[52].toDouble()))
    val tr = JSONArray()
    for (t in tracks) {
        val o = JSONObject(); val c = t.cfg
        o.put("id", t.id); o.put("name", t.name); o.put("kind", when (t.type) { 2 -> "group"; 1 -> "midi"; else -> "audio" }); o.put("parent", t.parent)
        o.put("voice", if (t.isInst) voiceNames.getOrElse(t.instType) { "Analog Poly" } else "")
        if (t.isInst) { val ip = JSONArray(); for (q in 0 until 16) ip.put(c[25 + q].toDouble()); o.put("instP", ip) }
        if (t.isInst && t.instType == 7) {
            val wa = JSONArray(); for (q in 0 until Wt.N) wa.put(t.wtX[q].toDouble()); o.put("wtExt", wa)
            val wt = JSONArray(); for (q in Wt.BUILTIN until Wt.SLOTS) { val all = wtReadAll(t, q) ?: continue; wt.put(JSONObject().put("slot", q).put("name", t.wtName[q]).put("raw", wtToB64(all))) }
            o.put("wtTabs", wt)
            o.put("wtSmp", JSONArray().apply { for (q in 0 until 4) if (t.wtSmp[q].isNotEmpty()) put(JSONObject().put("slot", q).put("src", t.wtSmp[q])) })
        }
        if (t.isInst && t.instType == 8) { val pa = JSONArray(); for (q in 0 until PS_N) pa.put(t.wtX[q].toDouble()); o.put("psExt", pa) }
        t.samplerFrom?.let { sf -> o.put("sampler", JSONArray().apply { sf.forEach { put(it) } }) }
        if (t.sampleSrc.isNotEmpty()) { o.put("sampleSrc", t.sampleSrc); o.put("sampleRoot", t.sampleRoot) }
        o.put("gain", c[3].toDouble()); o.put("pan", c[4].toDouble()); o.put("mute", c[7] < 0.5f); o.put("solo", c[8] > 0.5f)
        if (t.frozen) o.put("frozen", true); if (t.frozenBy >= 0) o.put("frozenBy", t.frozenBy); if (t.frozenOf >= 0) o.put("frozenOf", t.frozenOf)
        o.put("send", c[5].toDouble()); o.put("sendB", c[6].toDouble()); o.put("xf", c[9].toInt()); o.put("color", t.color)
        // эффекты FX1..4 (тип, bypass, параметры, расширенные параметры сайдчейна), канальная полоса, модуляторы и маршруты
        val fxa = JSONArray()
        for (s in 0 until 4) {
            val ty = c[17 + s].toInt(); if (ty < 0) { fxa.put(JSONObject.NULL); continue }
            fxa.put(JSONObject().put("t", ty).put("on", c[21 + s] > 0.5f).put("p", JSONArray().apply { for (q in 0 until 8) put(c[41 + s * 8 + q].toDouble()) }).put("x", JSONArray().apply { for (q in 0 until 8) put(c[176 + s * 8 + q].toDouble()) }).also { jo -> if (ty == 18) { val b = FloatArray(136); Native.fxExt(t.id, s, b); jo.put("xm", JSONArray().apply { for (q in 0 until 126) put(b[q].toDouble()) }) } })
        }
        o.put("fx", fxa); o.put("strip", JSONArray().apply { for (q in 12..15) put(c[q].toDouble()) })
        o.put("mods", JSONArray().apply { for (s in 0 until 4) put(JSONArray().apply { for (q in 0 until 13) put(c[80 + s * 13 + q].toDouble()) }) })
        o.put("routes", JSONArray().apply { for (r in 0 until 8) put(JSONArray().apply { for (q in 0 until 5) put(c[132 + r * 5 + q].toDouble()) }) })
        val clips = JSONArray()
        for (s in 0 until sceneCount) {
            val k = t.clips[s]; if (k.empty) continue; val i = k.info
            val co = JSONObject(); co.put("scene", s); co.put("name", k.name); co.put("len", i[1].toDouble())
            co.put("type", if (k.code.isNotEmpty()) "strudel" else if (k.type == 2) "midi" else "audio")
            co.put("gain", i[6].toDouble()); co.put("transpose", i[7].toDouble()); co.put("warp", i[8].toInt()); co.put("launch", i[9].toInt())
            co.put("action", i[12].toInt()); co.put("actionB", i[13].toInt()); co.put("chance", i[14].toInt()); co.put("repeats", i[15].toInt())
            co.put("legato", i[10].toInt()); co.put("launchQ", i[11].toInt()); co.put("release", i[16].toInt()); co.put("loop", i[17].toInt()); co.put("reverse", i[18].toInt())
            co.put("detune", i[19].toDouble()); co.put("start", i[4].toDouble()); co.put("env", i[20].toInt()); co.put("envDepth", i[21].toDouble())
            co.put("loopStart", i[22].toDouble()); co.put("fade", i[23].toDouble()); co.put("fadeIn", i[24].toDouble())
            if (k.code.isNotEmpty()) co.put("code", k.code)
            if (k.type == 1) {
                co.put("src", k.src); co.put("srcBpm", i[2].toDouble())
                if (k.src.isEmpty()) {   // клип без исходного файла: сохраняем буфер в WAV внутри папки проекта
                    if (k.wav.isEmpty() || k.wavFrames != k.frames) {
                        val a = Native.clipAudio(t.id, s, k.frames)
                        if (a != null) { val name = "clip_" + t.id + "_" + s + "_" + System.currentTimeMillis() + ".wav"; ProjectSamples.writeWav(java.io.File(ProjectSamples.dir(this), name), a, a.size / 2, 48000); k.wav = name; k.wavFrames = k.frames }
                    }
                    if (k.wav.isNotEmpty()) co.put("wav", k.wav)
                }
            }
            if (k.type == 2 && k.code.isEmpty()) {
                val buf = FloatArray(512 * 4); val n = Native.getNotes(t.id, s, buf); val na = JSONArray()
                for (j in 0 until n) na.put(JSONArray().put(buf[j * 4].toDouble()).put(buf[j * 4 + 1].toDouble()).put(buf[j * 4 + 2].toInt()).put(buf[j * 4 + 3].toInt()))
                co.put("notes", na)
            }
            clips.put(co)
        }
        o.put("clips", clips); tr.put(o)
    }
    root.put("tracks", tr)
    val ar = JSONArray(); for (p in arr.places) ar.put(JSONArray().put(p.track).put(p.scene).put(p.start.toDouble()).put(p.len.toDouble()))
    root.put("arrangement", ar); root.put("tree", treeToJson()); root.put("treeOn", tree.on); root.put("midiMap", midiMapToJson())
    return root.toString(1)
}

/** Применяет сохранённые параметры клипа (после того, как клип точно лежит в движке). */
private fun UiState.applyClipJson(t: TrackUi, s: Int, co: JSONObject) {
    if (co.optString("type") == "audio" && co.has("len")) hist.silently { setClip(t, s, Native.C_LEN, co.optDouble("len").toFloat()) }
    for ((p, key) in listOf(Native.C_GAIN to "gain", Native.C_TRANSPOSE to "transpose", Native.C_WARP to "warp", Native.C_LMODE to "launch", Native.C_ACTA to "action", Native.C_ACTB to "actionB", Native.C_CHANCE to "chance", Native.C_REPEATS to "repeats",
        Native.C_LEGATO to "legato", Native.C_LQ to "launchQ", Native.C_RELEASE to "release", Native.C_LOOP to "loop", Native.C_REVERSE to "reverse",
        Native.C_DETUNE to "detune", Native.C_START to "start", Native.C_ENV to "env", Native.C_ENVD to "envDepth",
        Native.C_LSTART to "loopStart", Native.C_FADE to "fade", Native.C_FADEIN to "fadeIn"))
        if (co.has(key)) hist.silently { setClip(t, s, p, co.optDouble(key).toFloat()) }
    if (co.optString("type") == "audio" && co.has("srcBpm") && co.optString("src").isNotEmpty()) hist.silently { setClip(t, s, Native.C_BPM, co.optDouble("srcBpm").toFloat()) }
    t.clips[s].name = co.optString("name", t.clips[s].name)
}

/** Применяет сохранённый эффект слота (тип, параметры, ext, bypass). setType = false: только параметры (повторный проход). */
private fun UiState.applyFxJson(t: TrackUi, sl: Int, fo: JSONObject, pendingSc: MutableList<Triple<TrackUi, Int, Int>>, setType: Boolean) {
    val ty = fo.optInt("t", 0)
    if (setType) Native.setEffect(t.id, sl, ty)
    val pa = fo.optJSONArray("p"); val xa = fo.optJSONArray("x")
    if (pa != null) for (q in 0 until minOf(8, pa.length())) setFx(t, sl, q, pa.optDouble(q).toFloat())
    if (xa != null) for (q in 0 until minOf(8, xa.length())) {
        val v = xa.optDouble(q).toFloat()
        if (q == 0 && ty == 1 && v >= 1f) { if (setType) pendingSc.add(Triple(t, sl, v.toInt() - 1)) } else setFxExt(t, sl, q, v)
    }
    fo.optJSONArray("xm")?.let { xm -> for (q in 0 until minOf(126, xm.length())) setFxExt(t, sl, q, xm.optDouble(q).toFloat()) }
    bypassFx(t, sl, fo.optBoolean("on", true))
}

fun UiState.loadSessionJson(text: String) {
    val root = try { JSONObject(text) } catch (e: Exception) { message = "Bad session file"; return }
    projectGen++; sessionLoading = true
    hist.clear()
    Native.c(Native.OP_STOP, 1)
    for (t in tracks.toList()) Native.c(Native.OP_TRK_DELETE, t.id)
    tracks.clear(); arr.places.clear(); arr.lanes.clear(); tree.nodes.clear(); tree.on = false; selTrack = -1
    scope.launch {
      try {
        delay(120)
        setBpm(root.optDouble("bpm", 120.0).toFloat()); setQuant(root.optInt("quant", 5)); sceneCount = max(5, root.optInt("scenes", 8)).coerceAtMost(Native.MAX_SCENES)
        root.optJSONObject("master")?.let { m -> setMaster(0, m.optDouble("vol", 0.85).toFloat()); setMaster(3, if (m.optBoolean("lim", true)) 1f else 0f); setMaster(2, m.optDouble("ceil", -0.2).toFloat()); setMaster(8, m.optDouble("drive", 0.0).toFloat()); setMaster(7, if (m.optBoolean("clip", false)) 1f else 0f) }
        keyRoot = root.optInt("keyRoot", 5).coerceIn(0, 11); keyScale = root.optInt("keyScale", 1).coerceIn(0, 12); scaleLock = root.optBoolean("scaleLock", true)
        val ta = root.optJSONArray("tracks") ?: JSONArray()
        val list = (0 until ta.length()).map { ta.getJSONObject(it) }.sortedBy { if (it.optString("kind") == "group") 0 else 1 }
        val idMap = HashMap<Int, Int>()
        val samplerJobs = ArrayList<Triple<Int, TrackUi, IntArray>>()
        val pendingSc = ArrayList<Triple<TrackUi, Int, Int>>()   // сайдчейн-источники: id дорожек известны только после создания всех
        for (o in list) {
            val kind = o.optString("kind", "audio"); val type = when (kind) { "group" -> 2; "midi" -> 1; else -> 0 }
            val par = idMap[o.optInt("parent", -1)] ?: -1
            val t = addTrack(type, par) ?: break; idMap[o.optInt("id", t.id)] = t.id
            t.name = o.optString("name", t.name); t.color = o.optInt("color", t.color)
            if (type == 1) { val v = o.opt("voice"); val vi = if (v is Number) v.toInt() else voiceNames.indexOf(v?.toString() ?: ""); setInstType(t, if (vi >= 0) vi else 0) }
            setTrack(t, Native.T_VOL, o.optDouble("gain", 0.85).toFloat()); setTrack(t, Native.T_PAN, o.optDouble("pan", 0.0).toFloat())
            setTrack(t, Native.T_ACTIVE, if (o.optBoolean("mute", false)) 0f else 1f); setTrack(t, Native.T_SOLO, if (o.optBoolean("solo", false)) 1f else 0f)
            setTrack(t, Native.T_SENDA, o.optDouble("send", 0.0).toFloat()); setTrack(t, Native.T_SENDB, o.optDouble("sendB", 0.0).toFloat()); setTrack(t, Native.T_XF, o.optInt("xf", 1).toFloat())
            delay(60)
            o.optJSONArray("fx")?.let { fa -> for (sl in 0 until minOf(4, fa.length())) { val fo = fa.optJSONObject(sl) ?: continue; applyFxJson(t, sl, fo, pendingSc, true) } }
            o.optJSONArray("strip")?.let { sa -> if (sa.length() >= 4) { setTrack(t, Native.T_STRIP, sa.optDouble(0).toFloat()); setTrack(t, Native.T_CUT, sa.optDouble(1).toFloat()); setTrack(t, Native.T_RES, sa.optDouble(2).toFloat()); setTrack(t, Native.T_DRIVE, sa.optDouble(3).toFloat()) } }
            o.optJSONArray("mods")?.let { ma -> for (sl in 0 until minOf(4, ma.length())) { val m = ma.optJSONArray(sl) ?: continue; if (m.length() < 13) continue
                for (q in 0 until 5) setMod(t, sl, q, m.optDouble(q).toFloat()); for (q in 5 until 13) setMod(t, sl, 10 + (q - 5), m.optDouble(q).toFloat()) } }
            o.optJSONArray("routes")?.let { ra -> for (r in 0 until minOf(8, ra.length())) { val q = ra.optJSONArray(r) ?: continue; if (q.length() >= 5 && q.optDouble(1) > 0.5) setRoute(t, r, q.optInt(0), q.optInt(1), q.optInt(2), q.optInt(3), q.optDouble(4).toFloat()) } }
            val ipArr = o.optJSONArray("instP")
            if (ipArr != null && type == 1) { for (q in 0 until minOf(16, ipArr.length())) setInst(t, q, ipArr.optDouble(q).toFloat()) }
            o.optJSONArray("wtExt")?.takeIf { type == 1 && t.instType == 7 }?.let { wa ->
                val tabs = o.optJSONArray("wtTabs") ?: JSONArray()
                for (j in 0 until tabs.length()) {
                    val tj = tabs.getJSONObject(j); val sl = tj.optInt("slot", 8)
                    try {
                        if (tj.has("raw")) wtWriteAll(this@loadSessionJson, t, sl, wtFromB64(tj.optString("raw")), tj.optString("name", "Table"))
                        else importTable(t, sl, android.net.Uri.parse(tj.optString("src")), tj.optInt("mode", 0))
                    } catch (_: Throwable) {}
                }
                for (q in 0 until minOf(Wt.N, wa.length())) if (q != Wt.TAB_A && q != Wt.TAB_B) setExt(t, q, wa.optDouble(q).toFloat())
                if (tabs.length() > 0) delay(300)
                o.optJSONArray("wtSmp")?.let { sm -> for (j in 0 until sm.length()) { val so = sm.optJSONObject(j) ?: continue; val src = so.optString("src"); if (src.isNotEmpty()) loadWtSample(t.id, so.optInt("slot", 0), android.net.Uri.parse(src), fromSession = true) } }
                setExt(t, Wt.TAB_A, wa.optDouble(Wt.TAB_A).toFloat()); setExt(t, Wt.TAB_B, wa.optDouble(Wt.TAB_B, 1.0).toFloat())
            }
            o.optJSONArray("psExt")?.takeIf { type == 1 && t.instType == 8 }?.let { pa -> delay(60); for (q in 0 until minOf(PS_N, pa.length())) setExt(t, q, pa.optDouble(q).toFloat()) }
            o.optString("sampleSrc").takeIf { it.isNotEmpty() }?.let { loadInstSample(t.id, android.net.Uri.parse(it), o.optInt("sampleRoot", 60)) }
            o.optJSONArray("sampler")?.let { sa -> samplerJobs.add(Triple(o.optInt("id", t.id), t, IntArray(sa.length()) { sa.getInt(it) })) }
            val ca = o.optJSONArray("clips") ?: JSONArray()
            for (j in 0 until ca.length()) {
                val co = ca.getJSONObject(j); val s = co.optInt("scene", -1); if (s < 0 || s >= Native.MAX_SCENES) continue
                when (co.optString("type")) {
                    "strudel" -> runStrudel(t, s, co.optString("code"))
                    "midi" -> {
                        val na = co.optJSONArray("notes") ?: JSONArray(); val d = FloatArray(na.length() * 4)
                        for (k in 0 until na.length()) { val n = na.getJSONArray(k); for (q in 0..3) d[k * 4 + q] = n.getDouble(q).toFloat() }
                        Native.setClipNotes(t.id, s, d, na.length(), co.optDouble("len", 4.0).toFloat()); t.clips[s].name = co.optString("name", "MIDI")
                    }
                    "audio" -> {
                        val u = co.optString("src"); val w = co.optString("wav")
                        if (u.isNotEmpty()) { loadAudio(t.id, s, android.net.Uri.parse(u)) { applyClipJson(t, s, co) }; continue }
                        else if (w.isNotEmpty()) {
                            val r = withContext(Dispatchers.IO) { ProjectSamples.readWav(java.io.File(ProjectSamples.dir(this@loadSessionJson), w)) }
                            if (r == null) message = "Sample file missing: $w"
                            else { Native.setClipAudio(t.id, s, r.first, r.second, 2, r.third, (co.optDouble("len", 4.0) / 4.0).toFloat()); t.clips[s].name = co.optString("name", "Audio"); t.clips[s].wav = w }
                        }
                    }
                }
                delay(40)
                applyClipJson(t, s, co)
            }
        }
        val ar = root.optJSONArray("arrangement")
        if (ar != null) for (i in 0 until ar.length()) { val p = ar.getJSONArray(i); val tid = idMap[p.getInt(0)] ?: continue; arr.places.add(Place(tid, p.getInt(1), p.getDouble(2).toFloat(), p.getDouble(3).toFloat())) }
        // сэмплер-дорожки пересобираются из своих исходных клипов (слайсы и режимы вычисляются заново), затем возвращаются параметры инструмента
        var guard = 0; while (busy && guard++ < 200) delay(50)
        for ((_, nt, sf) in samplerJobs) {
            if (sf.size < 7) continue
            val src = idMap[sf[0]] ?: continue
            Native.clipToSampler(src, sf[1], nt.id, sf[2], sf[3], sf[4], sf[5], sf[6] / 1000f); nt.samplerFrom = intArrayOf(src, sf[1], sf[2], sf[3], sf[4], sf[5], sf[6])
            val ipj = list.firstOrNull { idMap[it.optInt("id", -1)] == nt.id }?.optJSONArray("instP")
            if (ipj != null) for (q in 0 until minOf(16, ipj.length())) setInst(nt, q, ipj.optDouble(q).toFloat())
        }
        for (o in list) {   // Freeze: восстановить связи заморозки и флаги пропуска обработки
            val me = tracks.firstOrNull { it.id == idMap[o.optInt("id", -1)] } ?: continue
            if (o.has("frozenBy")) me.frozenBy = idMap[o.optInt("frozenBy")] ?: -1
            if (o.has("frozenOf")) me.frozenOf = idMap[o.optInt("frozenOf")] ?: -1
            if (o.optBoolean("frozen", false)) setTrack(me, Native.T_FROZEN, 1f)
        }
        for ((t, sl, oldId) in pendingSc) { val nid = idMap[oldId]; setFxExt(t, sl, 0, if (nid != null) (nid + 1).toFloat() else 0f) }
        treeFromJson(root.optJSONArray("tree"), idMap)
        midiMapFromJson(root.optJSONArray("midiMap"), idMap)
        delay(200); syncAll(false)
        // проверочный проход: команды в кольцо могли потеряться (перегрузка при загрузке) - сверяем с движком и досылаем
        val wantBpm = root.optDouble("bpm", 120.0).toFloat().coerceIn(60f, 200f)
        for (attempt in 0 until 6) {   // сверяем реальный BPM ядра, а не Kotlin-переменную
            val pc = FloatArray(64); Native.projectCfg(pc)
            if (abs(pc[0] - wantBpm) <= 0.01f) break
            Native.c(Native.OP_BPM, f1 = wantBpm); delay(80)
        }
        syncAll(false)
        for (o in list) {
            val t = tracks.firstOrNull { it.id == idMap[o.optInt("id", -1)] } ?: continue
            val fa = o.optJSONArray("fx") ?: continue
            refreshTrack(t)
            for (sl in 0 until minOf(4, fa.length())) {
                val fo = fa.optJSONObject(sl) ?: continue
                val want = fo.optInt("t", 0); var redo = t.cfg[17 + sl].toInt() != want
                if (redo) { Native.setEffect(t.id, sl, want); delay(60) }
                refreshTrack(t)
                var diff = redo; val pa = fo.optJSONArray("p")
                if (pa != null) for (q in 0 until minOf(8, pa.length())) if (abs(t.cfg[41 + sl * 8 + q] - pa.optDouble(q).toFloat()) > 0.001f) diff = true
                if (diff) { applyFxJson(t, sl, fo, pendingSc, false); delay(30) }
            }
        }
        for ((t, sl, oldId) in pendingSc) { val nid = idMap[oldId]; setFxExt(t, sl, 0, if (nid != null) (nid + 1).toFloat() else 0f) }
        arrPush()
      } finally { sessionLoading = false }
    }
}


// ------------------------------------------------------------------ История версий: автосохранение сессии (идея "version history" из списка возможностей Nota; код собственный)
private const val HISTORY_KEEP = 10
private fun historyDir(ui: UiState) = java.io.File(ui.ctx.filesDir, "history").apply { mkdirs() }

/** Сохраняет снимок сессии (только параметры, без аудио) и оставляет последние [HISTORY_KEEP]. Вызывается при уходе приложения в фон. */
fun UiState.autosave() {
    runCatching {
        val d = historyDir(this); val json = sessionToJson()
        val name = "session_" + java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date()) + ".json"
        writeAtomic(java.io.File(d, name), json)
        d.listFiles { f -> f.name.startsWith("session_") }?.sortedByDescending { it.name }?.drop(HISTORY_KEEP)?.forEach { it.delete() }
        writeAtomic(java.io.File(d, AUTO_FILE), json)
    }
}

private var autoJob: Job? = null
/** Запускает фоновое автосохранение. Прежний «последний автосейв» предыдущего запуска сначала копируется в историю, чтобы новый пустой проект его не затёр. */
fun UiState.startAutosave() {
    if (autoJob?.isActive == true) return
    runCatching {
        val a = java.io.File(historyDir(this), AUTO_FILE)
        if (a.exists()) { val nm = "session_" + java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date(a.lastModified())) + ".json"; val dst = java.io.File(historyDir(this), nm); if (!dst.exists()) { a.copyTo(dst); historyDir(this).listFiles { f -> f.name.startsWith("session_") }?.sortedByDescending { it.name }?.drop(HISTORY_KEEP)?.forEach { it.delete() } } }
    }
    autoJob = scope.launch { while (true) { delay(25_000); if (!busy) autosaveLatest() } }
}

private const val AUTO_FILE = "autosave_latest.json"
private fun writeAtomic(f: java.io.File, text: String) { val tmp = java.io.File(f.parentFile, f.name + ".tmp"); tmp.writeText(text); if (!tmp.renameTo(f)) { f.writeText(text); tmp.delete() } }
private var lastAutoHash = 0

/** Фоновое автосохранение «последнего состояния» (каждые ~25 с, если сессия изменилась): переживает убийство процесса из-за нехватки памяти. JSON собирается на главном потоке, запись на диск - в фоне. */
fun UiState.autosaveLatest() {
    if (sessionLoading) return   // не затираем автосейв полузагруженным проектом
    runCatching {
        val json = sessionToJson(); val h = json.hashCode(); if (h == lastAutoHash) return; lastAutoHash = h
        val f = java.io.File(historyDir(this), AUTO_FILE); scope.launch(Dispatchers.IO) { runCatching { writeAtomic(f, json) } }
    }
}

/** Последние версии, новые первыми: пара (подпись "dd.MM HH:mm", файл). */
fun UiState.historyList(): List<Pair<String, java.io.File>> = runCatching {
    val auto = java.io.File(historyDir(this), AUTO_FILE)
    val head = if (auto.exists()) listOf(("auto " + java.text.SimpleDateFormat("dd.MM HH:mm", java.util.Locale.US).format(java.util.Date(auto.lastModified()))) to auto) else emptyList()
    head + (historyDir(this).listFiles { f -> f.name.startsWith("session_") }?.sortedByDescending { it.name }?.take(HISTORY_KEEP)?.map { f ->
        val n = f.name.removePrefix("session_").removeSuffix(".json")   // yyyyMMdd_HHmmss
        (n.substring(6, 8) + "." + n.substring(4, 6) + " " + n.substring(9, 11) + ":" + n.substring(11, 13)) to f
    } ?: emptyList())
}.getOrDefault(emptyList())

fun UiState.restoreVersion(f: java.io.File) { runCatching { loadSessionJson(f.readText()) }.onFailure { message = "Cannot restore: ${it.message}" } }

/** Режим сэмплера: передаёт аудиоклип в Sampler новой MIDI-дорожки. Для Slice дополнительно пишет MIDI-клип: одна нота на слайс (C1 и выше). */
fun UiState.clipToSampler(t: TrackUi, s: Int, playMode: Int, sliceBy: Int, regions: Int, sens: Float) {
    val c = t.clips[s]
    if (c.type != 1) { message = "Select an audio clip"; return }
    val nt = addTrack(1) ?: return
    nt.name = (if (c.name.isEmpty()) "Sample" else c.name) + " Sampler"
    nt.samplerFrom = intArrayOf(t.id, s, 36, playMode, sliceBy, regions, (sens * 1000f).toInt())
    scope.launch {
        delay(150)
        Native.setInstrument(nt.id, 5)
        delay(80)
        val ok = Native.clipToSampler(t.id, s, nt.id, 36, playMode, sliceBy, regions, sens)
        if (!ok) { message = "Could not create the sampler (is the clip loaded?)"; return@launch }
        if (playMode == 2) {
            val pos = IntArray(64)
            val n = Native.sliceClip(t.id, s, sliceBy, regions, sens, pos)
            val frames = c.frames; val len = c.lenBeats
            if (n > 0 && frames > 0 && len > 0f) {
                val data = FloatArray(n * 4)
                for (k in 0 until n) {
                    val st = pos[k].toFloat() / frames * len
                    val en = (if (k + 1 < n) pos[k + 1] else frames).toFloat() / frames * len
                    data[k * 4] = st; data[k * 4 + 1] = (en - st).coerceAtLeast(0.05f); data[k * 4 + 2] = (36 + k).toFloat(); data[k * 4 + 3] = 110f
                }
                hist.purge("c:${nt.id}:$s:"); Native.setClipNotes(nt.id, s, data, n, len)
                nt.clips[s].name = "Slices ${s + 1}"
            }
        }
        delay(150); refreshTrack(nt); refreshClips()
        message = "Sampler track created (" + (if (playMode == 2) "Slice" else if (playMode == 1) "One-Shot" else "Classic") + ")"
    }
}

/** Audio -> MIDI: мелодия (высота тона + атаки) или ударные (Kick 36 / Snare 38 / Hi-Hat 42). Результат - MIDI-клип в той же сцене на новой дорожке. */
fun UiState.audioToMidi(t: TrackUi, s: Int, drums: Boolean, sens: Float, gridIdx: Int, snapToKey: Boolean) {
    val c = t.clips[s]
    if (c.type != 1 || c.frames < 2048) { message = L("Выберите загруженный аудиоклип", "Select a loaded audio clip"); return }
    val grid = floatArrayOf(0f, 0.0625f, 0.125f, 0.25f, 0.5f, 1f)[gridIdx.coerceIn(0, 5)]
    val mask = if (snapToKey && !drums) Native.theoryScaleMask(keyScale, keyRoot) else 0
    scope.launch {
        val out = FloatArray(4 * 512)
        val n = withContext(Dispatchers.Default) { Native.audioToMidi(t.id, s, c.frames, c.lenBeats, if (drums) 1 else 0, sens, grid, mask, out) }
        if (n <= 0) { message = L("Ноты не найдены: попробуйте повысить чувствительность", "No notes found: try a higher sensitivity"); return@launch }
        val nt = addTrack(1) ?: return@launch
        nt.name = (if (c.name.isEmpty()) "Audio" else c.name) + (if (drums) " Drums" else " Melody")
        delay(150); Native.setInstrument(nt.id, if (drums) 4 else 0); delay(80)
        hist.purge("c:${nt.id}:$s:"); Native.setClipNotes(nt.id, s, out, n, c.lenBeats); nt.clips[s].name = nt.name
        delay(120); refreshTrack(nt); refreshClips(); selTrack = nt.id; selScene = s
        message = L("Получено нот: $n", "Notes created: $n")
    }
}
