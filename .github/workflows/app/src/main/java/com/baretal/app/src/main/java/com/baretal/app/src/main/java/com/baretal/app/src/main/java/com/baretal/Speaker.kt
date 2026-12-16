package com.baretal

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

object Speaker {
    private var app: Context? = null
    private var tts: TextToSpeech? = null
    private var worker: Thread? = null
    private val q = LinkedBlockingQueue<String>()
    @Volatile private var gen = 0
    @Volatile private var cur: CountDownLatch? = null
    @Volatile private var player: MediaPlayer? = null
    @Volatile private var track: AudioTrack? = null
    private var focusReq: AudioFocusRequest? = null
    @Volatile var speaking = false
    @Volatile var error = ""

    @Synchronized fun init(ctx: Context) {
        if (app == null) app = ctx.applicationContext
        if (worker == null) {
            val w = Thread { loop() }
            w.isDaemon = true
            w.start()
            worker = w
        }
    }

    private fun cfg(): JSONObject = try {
        JSONObject(app?.getSharedPreferences("cfg", Context.MODE_PRIVATE)?.getString("cfg", "{}") ?: "{}")
    } catch (e: Exception) {
        JSONObject()
    }

    private fun clean(s: String): String = s
        .replace(Regex("https?://\\S+"), " ")
        .replace(Regex("[\\p{So}\\p{Cn}\\u200d\\ufe0f*_#`~<>\\[\\]{}|]"), " ")
        .replace(Regex("\\s+"), " ").trim().take(300)

    fun say(raw: String, flush: Boolean = false) {
        if (app == null) return
        val t = clean(raw)
        if (t.isEmpty()) return
        val engine = (cfg().optJSONObject("voice") ?: JSONObject()).optString("engine", "system")
        if (engine == "off") return
        if (flush) q.clear()
        while (q.size >= 2) q.poll()
        q.offer(t)
    }

    fun stop() {
        gen++
        q.clear()
        try { tts?.stop() } catch (e: Exception) { }
        try { player?.stop() } catch (e: Exception) { }
        try { track?.stop() } catch (e: Exception) { }
        cur?.countDown()
    }

    private fun loop() {
        while (true) {
            val text = try { q.take() } catch (e: InterruptedException) { return }
            val my = gen
            speaking = true
            try {
                speak(text, my)
            } catch (e: Exception) {
                error = (e.message ?: "ses hatası").take(160)
            }
            speaking = false
        }
    }

    private fun speak(text: String, my: Int) {
        val c = cfg()
        val v = c.optJSONObject("voice") ?: JSONObject()
        val engine = v.optString("engine", "system")
        if (engine == "off") return
        var clip: Cloud.Clip? = null
        if (engine != "system") {
            try {
                clip = when (engine) {
                    "gemini" -> Cloud.gemini(c, v, text)
                    "openai" -> Cloud.openai(c, v, text)
                    "eleven" -> Cloud.eleven(v, text)
                    else -> null
                }
                error = ""
            } catch (e: Exception) {
                error = (e.message ?: "bulut ses hatası").take(160)
                Store.log("🔇 Ses motoru: $error → sistem sesi")
            }
        }
        if (my != gen) return
        if (clip != null) {
            try {
                play(clip, my)
            } catch (e: Exception) {
                error = (e.message ?: "ses çalınamadı").take(160)
                clip = null
            }
        }
        if (clip == null && my == gen) system(text, v, my)
    }

    // ---------- Playback ----------
    private fun attrs(): AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()

    private fun focus(on: Boolean) {
        val am = app?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        try {
            if (on) {
                val r = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(attrs()).build()
                focusReq = r
                am.requestAudioFocus(r)
            } else {
                focusReq?.let { am.abandonAudioFocusRequest(it) }
                focusReq = null
            }
        } catch (e: Exception) {
        }
    }

    private fun play(c: Cloud.Clip, my: Int) {
        focus(true)
        try {
            if (c.kind == "mp3") playMp3(c.data, my) else playPcm(c, my)
        } finally {
            focus(false)
        }
    }

    private fun playPcm(c: Cloud.Clip, my: Int) {
        val mask = if (c.ch == 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
        val min = AudioTrack.getMinBufferSize(c.rate, mask, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) throw Exception("ses çıkışı açılamadı")
        val t = AudioTrack.Builder()
            .setAudioAttributes(attrs())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(c.rate).setChannelMask(mask)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(maxOf(min, 16384))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track = t
        try {
            t.play()
            var off = 0
            while (off < c.data.size && my == gen) {
                val n = t.write(c.data, off, minOf(8192, c.data.size - off))
                if (n <= 0) break
                off += n
            }
            val frames = c.data.size / (2 * c.ch)
            val end = System.currentTimeMillis() + frames * 1000L / c.rate + 1500L
            while (my == gen && t.playbackHeadPosition < frames && System.currentTimeMillis() < end) {
                Thread.sleep(40)
            }
        } finally {
            try { t.stop() } catch (e: Exception) { }
            t.release()
            track = null
        }
    }

    private fun playMp3(data: ByteArray, my: Int) {
        val ctx = app ?: return
        val f = File(ctx.cacheDir, "baretal_tts.mp3")
        f.writeBytes(data)
        val latch = CountDownLatch(1)
        cur = latch
        val mp = MediaPlayer()
        player = mp
        try {
            mp.setAudioAttributes(attrs())
            mp.setDataSource(f.path)
            mp.setOnCompletionListener { latch.countDown() }
            mp.setOnErrorListener { _, _, _ ->
                latch.countDown()
                true
            }
            mp.prepare()
            if (my != gen) return
            mp.start()
            latch.await(90, TimeUnit.SECONDS)
        } finally {
            try { mp.release() } catch (e: Exception) { }
            player = null
            f.delete()
        }
    }

    // ---------- Sistem sesi ----------
    @Synchronized private fun engine(): TextToSpeech? {
        tts?.let { return it }
        val ctx = app ?: return null
        val latch = CountDownLatch(1)
        var ok = false
        val t = TextToSpeech(ctx) { s ->
            ok = s == TextToSpeech.SUCCESS
            latch.countDown()
        }
        latch.await(6, TimeUnit.SECONDS)
        if (!ok) {
            try { t.shutdown() } catch (e: Exception) { }
            return null
        }
        t.setAudioAttributes(attrs())
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) { cur?.countDown() }
            @Suppress("OVERRIDE_DEPRECATION")
            override fun onError(id: String?) { cur?.countDown() }
            override fun onStop(id: String?, interrupted: Boolean) { cur?.countDown() }
        })
        tts = t
        return t
    }

    private fun pickVoice(t: TextToSpeech, name: String) {
        try {
            val all = t.voices ?: return
            val pick = (if (name.isNotBlank()) all.firstOrNull { it.name == name } else null)
                ?: all.filter { it.locale.language == "tr" && !it.features.contains("notInstalled") }
                    .sortedWith(compareBy<Voice>({ it.isNetworkConnectionRequired }, { -it.quality }, { it.latency }))
                    .firstOrNull()
            if (pick != null) t.setVoice(pick)
        } catch (e: Exception) {
        }
    }

    private fun system(text: String, v: JSONObject, my: Int) {
        val t = engine() ?: throw Exception("Sistem ses motoru açılamadı")
        val loc = Locale.forLanguageTag("tr-TR")
        if (t.isLanguageAvailable(loc) >= TextToSpeech.LANG_AVAILABLE) t.setLanguage(loc)
        pickVoice(t, v.optString("sysVoice").trim())
        t.setSpeechRate(v.optDouble("rate", 1.0).toFloat().coerceIn(0.5f, 2f))
        t.setPitch(1.0f)
        val latch = CountDownLatch(1)
        cur = latch
        if (my != gen) return
        focus(true)
        try {
            t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "b" + System.nanoTime())
            latch.await(text.length * 150L + 5000L, TimeUnit.MILLISECONDS)
        } finally {
            focus(false)
        }
    }

    fun voiceNames(): List<String> {
        val t = engine() ?: return emptyList()
        return try {
            (t.voices ?: emptySet<Voice>()).filter { it.locale.language == "tr" }.map { it.name }.sorted()
        } catch (e: Exception) {
            emptyList()
        }
    }
}
// BARETAL_SON
