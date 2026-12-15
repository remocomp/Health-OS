package os.health.app.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

object WhisperNative {
    val loaded: Boolean = try { System.loadLibrary("hoswhisper"); true } catch (e: Throwable) { false }
    external fun init(path: String): Long
    external fun free(ctx: Long)
    external fun transcribe(ctx: Long, audio: FloatArray, language: String, prompt: String, threads: Int): String
}

data class SpeechModel(val id: String, val label: String, val labelHe: String, val file: String, val bytes: Long, val sha256: String)

/**
 * Whisper models are downloaded once, after consent, from one pinned Hugging Face revision, and
 * verified by SHA-256 before use. Network access is used for nothing else.
 */
object SpeechModels {
    private const val REVISION = "5359861c739e955e79d9a303bcbc70fb988958b1" // ggerganov/whisper.cpp, MIT
    val catalog = listOf(
        SpeechModel("small.en-q5_1", "English, accurate (190 MB)", "אנגלית, מדויק (190MB)", "ggml-small.en-q5_1.bin", 190_098_681,
            "bfdff4894dcb76bbf647d56263ea2a96645423f1669176f4844a1bf8e478ad30"),
        SpeechModel("base.en-q5_1", "English, fast (60 MB)", "אנגלית, מהיר (60MB)", "ggml-base.en-q5_1.bin", 59_721_011,
            "4baf70dd0d7c4247ba2b81fafd9c01005ac77c2f9ef064e00dcf195d0e2fdd2f"),
    )
    private val allowedHosts = listOf("huggingface.co", ".hf.co", ".huggingface.co", ".xethub.hf.co")

    fun dir(ctx: Context) = File(ctx.noBackupFilesDir, "models").apply { mkdirs() }
    fun fileFor(ctx: Context, m: SpeechModel) = File(dir(ctx), m.file)
    fun installed(ctx: Context): SpeechModel? = catalog.firstOrNull { fileFor(ctx, it).let { f -> f.exists() && f.length() == it.bytes } }
    fun delete(ctx: Context) = catalog.forEach { fileFor(ctx, it).delete() }

    private fun hostAllowed(host: String) = allowedHosts.any { h -> if (h.startsWith(".")) host.endsWith(h) else host == h }

    /** Streams to a temporary file, checks size and hash, then renames. Throws on any mismatch. */
    suspend fun download(ctx: Context, m: SpeechModel, progress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        var url = URL("https://huggingface.co/ggerganov/whisper.cpp/resolve/$REVISION/${m.file}")
        var conn: HttpURLConnection
        var hops = 0
        while (true) {
            require(url.protocol == "https" && hostAllowed(url.host)) { "Refused download host" }
            conn = (url.openConnection() as HttpURLConnection).apply { instanceFollowRedirects = false; connectTimeout = 15000; readTimeout = 30000 }
            val code = conn.responseCode
            if (code in 300..399) { url = URL(url, conn.getHeaderField("Location")); conn.disconnect(); require(++hops < 6) { "Too many redirects" }; continue }
            require(code == 200) { "Download failed ($code)" }
            break
        }
        val part = File(dir(ctx), m.file + ".part")
        val digest = MessageDigest.getInstance("SHA-256")
        var read = 0L
        conn.inputStream.use { input ->
            part.outputStream().use { out ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    out.write(buf, 0, n); digest.update(buf, 0, n); read += n
                    require(read <= m.bytes) { "File larger than expected" }
                    progress(read.toFloat() / m.bytes)
                }
            }
        }
        val hex = digest.digest().joinToString("") { "%02x".format(it) }
        if (read != m.bytes || hex != m.sha256) { part.delete(); error("Checksum mismatch, download discarded") }
        check(part.renameTo(fileFor(ctx, m)))
    }
}

/** Records 16 kHz mono audio into memory only (audio mode A). Nothing is written to disk. */
class MemoryRecorder {
    private val running = AtomicBoolean(false)
    private var thread: Thread? = null
    private var samples = FloatArray(16000 * 10)
    private var count = 0
    val maxSeconds = 120

    @SuppressLint("MissingPermission") // checked by the caller before start()
    fun start(): Boolean {
        val min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 32000))
        } catch (e: Exception) { return false }
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); return false }
        count = 0
        try { rec.startRecording() } catch (e: Throwable) { rec.release(); return false }
        running.set(true)
        thread = Thread {
          try {
            val buf = ShortArray(1600)
            while (running.get() && count < 16000 * maxSeconds) {
                val n = rec.read(buf, 0, buf.size)
                if (n <= 0) continue
                if (count + n > samples.size) samples = samples.copyOf(minOf(16000 * maxSeconds, samples.size * 2).coerceAtLeast(count + n))
                for (i in 0 until n) samples[count + i] = buf[i] / 32768f
                count += n
            }
          } catch (_: Throwable) {
          } finally {
            running.set(false)
            try { rec.stop() } catch (_: Throwable) {}
            rec.release()
          }
        }.also { it.start() }
        return true
    }

    fun seconds() = count / 16000f

    /** Stops and hands over the audio. The recorder keeps no copy. */
    fun stop(): FloatArray {
        running.set(false); thread?.join(2000); thread = null
        val out = samples.copyOf(count)
        samples.fill(0f); count = 0
        return out
    }

    fun cancel() { stop().fill(0f) }

    companion object { const val PERMISSION = Manifest.permission.RECORD_AUDIO }
}

class WhisperEngine(private val ctx: Context) {
    private var handle = 0L
    private var loadedModel: String? = null

    val model get() = SpeechModels.installed(ctx)
    fun available() = WhisperNative.loaded && model != null
    val name get() = "whisper.cpp ${model?.id ?: "none"}"

    private val prompt = "Health log. Coffee, espresso, magnesium glycinate, vitamin D3, omega-3, creatine, zinc, melatonin, " +
        "ashwagandha, squat, deadlift, bench press, kg, mg, IU, reps, sets, hygienist, dermatologist."

    /** Returns text and milliseconds spent. Runs on a background thread. */
    suspend fun transcribe(audio: FloatArray): Pair<String, Long> = withContext(Dispatchers.Default) {
        val m = model ?: error("No speech model")
        if (handle == 0L || loadedModel != m.id) {
            if (handle != 0L) WhisperNative.free(handle)
            handle = WhisperNative.init(SpeechModels.fileFor(ctx, m).absolutePath)
            loadedModel = m.id
            check(handle != 0L) { "Could not load the speech model" }
        }
        val t0 = System.nanoTime()
        val threads = (Runtime.getRuntime().availableProcessors() - 2).coerceIn(2, 6)
        val text = WhisperNative.transcribe(handle, audio, "en", prompt, threads).trim()
        audio.fill(0f)
        text to (System.nanoTime() - t0) / 1_000_000
    }

    fun release() { if (handle != 0L) WhisperNative.free(handle); handle = 0L; loadedModel = null }
}
