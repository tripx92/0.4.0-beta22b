package com.minidaw.app

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Декодированный PCM (float, interleaved). */
class Decoded(val data: FloatArray, val frames: Int, val channels: Int, val rate: Int, val name: String)

/** Результат потокового декодирования: планарные float32-файлы (48 кГц) и карта пиков волны (2048 бинов, значения 0..1). */
class StreamDecoded(val name: String, val frames: Int, val channels: Int, val pathL: String, val pathR: String?, val peaks: FloatArray)

/** Фоновый декодер WAV / MP3 / OGG / FLAC через MediaExtractor + MediaCodec -> PCM float. */
object AudioDecoder {
    /** Файлы длиннее этого порога не загружаются в ОЗУ целиком, а декодируются в дисковый кэш (Disk Streaming). */
    const val STREAM_AFTER_SEC = 45

    fun displayName(ctx: Context, uri: Uri): String {
        runCatching {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) return it.getString(0).substringBeforeLast('.')
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.') ?: "Clip"
    }

    /** Длительность файла в секундах по заголовку (или -1). */
    fun probeSeconds(ctx: Context, uri: Uri): Double {
        val ex = MediaExtractor()
        return try {
            ctx.contentResolver.openFileDescriptor(uri, "r")?.use { ex.setDataSource(it.fileDescriptor) } ?: return -1.0
            for (i in 0 until ex.trackCount) { val f = ex.getTrackFormat(i); if ((f.getString(MediaFormat.KEY_MIME) ?: "").startsWith("audio/")) return if (f.containsKey(MediaFormat.KEY_DURATION)) f.getLong(MediaFormat.KEY_DURATION) / 1e6 else -1.0 }
            -1.0
        } catch (e: Exception) { -1.0 } finally { runCatching { ex.release() } }
    }

    /**
     * Общий цикл декодирования: отдаёт PCM порциями (interleaved float, каналов <= 2) в [sink]; возвращает false, если sink попросил остановиться.
     * [onFormat] вызывается при первом формате и при его смене.
     */
    private inline fun decodeCore(ctx: Context, uri: Uri, onFormat: (rate: Int, ch: Int) -> Unit, sink: (FloatArray, Int, Int) -> Boolean): Boolean {
        val ex = MediaExtractor(); var codec: MediaCodec? = null
        try {
            ctx.contentResolver.openFileDescriptor(uri, "r")?.use { ex.setDataSource(it.fileDescriptor) } ?: return false
            var track = -1; var fmt: MediaFormat? = null
            for (i in 0 until ex.trackCount) { val f = ex.getTrackFormat(i); if ((f.getString(MediaFormat.KEY_MIME) ?: "").startsWith("audio/")) { track = i; fmt = f; break } }
            if (track < 0 || fmt == null) return false
            ex.selectTrack(track)
            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE); var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(fmt, null, null, 0); codec.start(); onFormat(rate, ch)
            val info = MediaCodec.BufferInfo(); var inputDone = false; var outputDone = false
            var tmp = FloatArray(65536)
            while (!outputDone) {
                if (!inputDone) {
                    val ii = codec.dequeueInputBuffer(5000)
                    if (ii >= 0) {
                        val ib = codec.getInputBuffer(ii)!!; val sz = ex.readSampleData(ib, 0)
                        if (sz < 0) { codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                        else { codec.queueInputBuffer(ii, 0, sz, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val oi = codec.dequeueOutputBuffer(info, 5000)
                when {
                    oi >= 0 -> {
                        val ob = codec.getOutputBuffer(oi)!!; ob.position(info.offset); ob.limit(info.offset + info.size)
                        val enc = runCatching { codec.outputFormat.getInteger(MediaFormat.KEY_PCM_ENCODING) }.getOrDefault(2)
                        val bo = ob.order(ByteOrder.nativeOrder()); var cnt: Int
                        if (enc == 4) { val fb = bo.asFloatBuffer(); cnt = fb.remaining(); if (cnt > tmp.size) tmp = FloatArray(cnt); fb.get(tmp, 0, cnt) }
                        else { val sb = bo.asShortBuffer(); cnt = sb.remaining(); if (cnt > tmp.size) tmp = FloatArray(cnt); for (k in 0 until cnt) tmp[k] = sb.get() / 32768f }
                        codec.releaseOutputBuffer(oi, false)
                        if (cnt > 0 && !sink(tmp, cnt, ch)) return false
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                    oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> { val nf = codec.outputFormat; rate = nf.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = nf.getInteger(MediaFormat.KEY_CHANNEL_COUNT); onFormat(rate, ch) }
                }
            }
            return true
        } catch (e: Exception) { return false } finally { runCatching { codec?.stop() }; runCatching { codec?.release() }; runCatching { ex.release() } }
    }

    /** Блокирующий вызов: запускать только вне главного потока. Для файлов дольше [maxSeconds] читает только начало. */
    fun decode(ctx: Context, uri: Uri, maxSeconds: Int = 600): Decoded? {
        var buf = FloatArray(48000 * 2 * 4); var n = 0; var rate = 44100; var ch = 2; var limit = Long.MAX_VALUE
        val ok = decodeCore(ctx, uri, { r, c -> rate = r; ch = c; limit = maxSeconds.toLong() * r * c }, { data, cnt, c ->
            if (n + cnt > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, n + cnt))
            System.arraycopy(data, 0, buf, n, cnt); n += cnt; ch = c; n < limit
        })
        if (!ok && n == 0) return null
        if (ch < 1 || n < ch * 16) return null
        if (ch > 2) {   // многоканальные -> стерео (первые два канала)
            val fr = n / ch; val o = FloatArray(fr * 2)
            for (i in 0 until fr) { o[i * 2] = buf[i * ch]; o[i * 2 + 1] = buf[i * ch + 1] }
            return Decoded(o, fr, 2, rate, displayName(ctx, uri))
        }
        val fr = n / ch
        return Decoded(if (buf.size == fr * ch) buf else buf.copyOf(fr * ch), fr, ch, rate, displayName(ctx, uri))
    }

    /** Потоковый ресемплер в 48 кГц (кубический Эрмит) без накопления всего файла: хранит несколько кадров из предыдущей порции. */
    private class Resampler(val rateIn: Int) {
        val step = rateIn / 48000.0; var pos = 1.0; var wl = FloatArray(0); var wr = FloatArray(0); var first = true
        fun process(inL: FloatArray, inR: FloatArray, n: Int, outL: FloatArray, outR: FloatArray): Int {
            if (rateIn == 48000) { System.arraycopy(inL, 0, outL, 0, n); System.arraycopy(inR, 0, outR, 0, n); return n }
            val carry = if (first) 1 else wl.size
            val tl = FloatArray(carry + n); val tr = FloatArray(carry + n)
            if (first) { tl[0] = inL[0]; tr[0] = inR[0]; first = false } else { System.arraycopy(wl, 0, tl, 0, carry); System.arraycopy(wr, 0, tr, 0, carry) }
            System.arraycopy(inL, 0, tl, carry, n); System.arraycopy(inR, 0, tr, carry, n)
            var o = 0
            while (pos + 2 < tl.size && o < outL.size) {
                val i0 = pos.toInt(); val t = (pos - i0).toFloat()
                outL[o] = herm(tl[i0 - 1], tl[i0], tl[i0 + 1], tl[i0 + 2], t); outR[o] = herm(tr[i0 - 1], tr[i0], tr[i0 + 1], tr[i0 + 2], t); o++; pos += step
            }
            val drop = (pos.toInt() - 1).coerceAtLeast(0); wl = tl.copyOfRange(drop, tl.size); wr = tr.copyOfRange(drop, tr.size); pos -= drop
            return o
        }
        private fun herm(a: Float, b: Float, c: Float, d: Float, t: Float): Float {
            val c1 = 0.5f * (c - a); val c2 = a - 2.5f * b + 2f * c - 0.5f * d; val c3 = 0.5f * (d - a) + 1.5f * (b - c)
            return ((c3 * t + c2) * t + c1) * t + b
        }
    }

    /**
     * Декодирует длинный файл чанками прямо на диск: два планарных float32-файла (L и R, 48 кГц) в cacheDir/streams/ и карта пиков на 2048 бинов.
     * ОЗУ при этом занимает лишь пара мегабайт, длина файла не ограничена. Повторный вызов для того же файла берёт готовый кэш.
     */
    fun decodeToStream(ctx: Context, uri: Uri, onProgress: (Float) -> Unit = {}): StreamDecoded? {
        val dir = File(ctx.cacheDir, "streams").apply { mkdirs() }
        val dur = probeSeconds(ctx, uri)
        val key = (uri.toString().hashCode().toLong() and 0xffffffffL).toString(16) + "_" + (if (dur > 0) (dur * 1000).toLong() else 0L)
        val fl = File(dir, "$key.l.f32"); val fr = File(dir, "$key.r.f32"); val meta = File(dir, "$key.meta"); val pk = File(dir, "$key.peaks")
        val name = displayName(ctx, uri)
        if (meta.exists() && fl.exists()) runCatching {
            val m = meta.readText().trim().split(' '); val frames = m[0].toInt(); val chs = m[1].toInt()
            if (fl.length() >= frames * 4L && (chs == 1 || (fr.exists() && fr.length() >= frames * 4L))) {
                val bb = ByteBuffer.wrap(pk.readBytes()).order(ByteOrder.nativeOrder()).asFloatBuffer(); val peaks = FloatArray(bb.remaining()); bb.get(peaks)
                return StreamDecoded(name, frames, chs, fl.path, if (chs >= 2) fr.path else null, peaks)
            }
        }
        var rs: Resampler? = null; var ch = 2; var rate = 48000
        val outL = FloatArray(1 shl 17); val outR = FloatArray(1 shl 17); val inL = FloatArray(1 shl 16); val inR = FloatArray(1 shl 16)
        var frames = 0L; var maxCh = 1
        val blocks = ArrayList<Float>(); var blockMax = 0f; var blockCnt = 0
        val fosL = FileOutputStream(fl); val fosR = FileOutputStream(fr)
        val bytesL = ByteBuffer.allocate(outL.size * 4).order(ByteOrder.nativeOrder()); val bytesR = ByteBuffer.allocate(outL.size * 4).order(ByteOrder.nativeOrder())
        fun emit(o: Int) {
            bytesL.clear(); bytesR.clear(); bytesL.asFloatBuffer().put(outL, 0, o); bytesR.asFloatBuffer().put(outR, 0, o)
            fosL.write(bytesL.array(), 0, o * 4); fosR.write(bytesR.array(), 0, o * 4)
            for (i in 0 until o) { val a = maxOf(kotlin.math.abs(outL[i]), kotlin.math.abs(outR[i])); if (a > blockMax) blockMax = a; if (++blockCnt == 1024) { blocks.add(blockMax); blockMax = 0f; blockCnt = 0 } }
            frames += o
        }
        val ok = try {
            decodeCore(ctx, uri, { r, c -> rate = r; ch = c; if (c > maxCh) maxCh = minOf(2, c); if (rs == null || rs!!.rateIn != r) rs = Resampler(r) }) { data, cnt, c ->
                val stride = c; val total = cnt / stride; var off = 0
                while (off < total) {
                    val m = minOf(inL.size, total - off)
                    for (i in 0 until m) { val b = (off + i) * stride; inL[i] = data[b]; inR[i] = if (stride >= 2) data[b + 1] else data[b] }
                    val o = rs!!.process(inL, inR, m, outL, outR); if (o > 0) emit(o); off += m
                }
                if (dur > 0) onProgress((frames / 48000.0 / dur).toFloat().coerceIn(0f, 1f)); true
            }
        } finally { runCatching { fosL.close() }; runCatching { fosR.close() } }
        if (!ok && frames == 0L) { fl.delete(); fr.delete(); return null }
        if (blockCnt > 0) blocks.add(blockMax)
        val peaks = FloatArray(2048); if (blocks.isNotEmpty()) for (b in 0 until 2048) { val a = (b.toLong() * blocks.size / 2048).toInt(); val e = maxOf(a + 1, ((b + 1).toLong() * blocks.size / 2048).toInt()); var mx = 0f; for (i in a until minOf(e, blocks.size)) mx = maxOf(mx, blocks[i]); peaks[b] = mx }
        val pb = ByteBuffer.allocate(peaks.size * 4).order(ByteOrder.nativeOrder()); pb.asFloatBuffer().put(peaks); pk.writeBytes(pb.array())
        val chs = if (maxCh >= 2) 2 else 1
        meta.writeText("$frames $chs")
        if (chs == 1) fr.delete()
        return StreamDecoded(name, frames.toInt(), chs, fl.path, if (chs >= 2) fr.path else null, peaks)
    }
}
