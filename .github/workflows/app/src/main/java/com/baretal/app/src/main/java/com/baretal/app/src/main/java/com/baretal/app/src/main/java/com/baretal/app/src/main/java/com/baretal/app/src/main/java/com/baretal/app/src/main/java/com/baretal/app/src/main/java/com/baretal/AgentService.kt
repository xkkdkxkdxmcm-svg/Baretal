package com.baretal

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.view.accessibility.AccessibilityEvent
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Random

class AgentService : AccessibilityService() {
    companion object {
        @Volatile var instance: AgentService? = null
    }

    @Volatile private var gen = 0
    @Volatile private var answer: Boolean? = null
    @Volatile private var noImage = false
    private var wake: PowerManager.WakeLock? = null
    private var overlay: Overlay? = null
    private val prefs get() = getSharedPreferences("cfg", Context.MODE_PRIVATE)

    override fun onServiceConnected() {
        instance = this
        Speaker.init(applicationContext)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        stopTask()
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        stopTask()
        instance = null
        super.onDestroy()
    }

    private fun hold() {
        release()
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            val w = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "baretal:agent")
            w.acquire(30 * 60 * 1000L)
            wake = w
        } catch (e: Exception) {
        }
    }

    private fun release() {
        try {
            wake?.let { if (it.isHeld) it.release() }
        } catch (e: Exception) {
        }
        wake = null
    }

    fun stopTask() {
        val was = Store.running
        gen++
        Store.running = false
        Store.paused = false
        Store.question = ""
        overlay?.dispose()
        overlay = null
        release()
        Speaker.stop()
        if (was) {
            Store.log("⏹ Durduruldu")
            Speaker.say("Tamam, durdum.")
        }
    }

    fun togglePause() {
        if (!Store.running) return
        Store.paused = !Store.paused
        overlay?.state(if (Store.paused) "pause" else "run", if (Store.paused) "Duraklatıldı" else "Devam ediyor…")
        Store.log(if (Store.paused) "⏸ Duraklatıldı" else "▶ Devam ediyor")
        Speaker.say(if (Store.paused) "Duraklattım." else "Devam ediyorum.", true)
    }

    fun startTask(cfg: JSONObject) {
        val my = ++gen
        Speaker.stop()
        overlay?.dispose()
        val ov = Overlay(this)
        overlay = ov
        ov.onPause = { togglePause() }
        ov.onStop = { stopTask() }
        ov.onAnswer = { answer = it }
        Store.running = true
        Store.paused = false
        Store.question = ""
        Store.reply = null
        Store.step = 0
        noImage = false
        Store.maxSteps = cfg.optInt("steps", 60).coerceIn(5, 300)
        Store.clearLog()
        Store.log("▶ ${cfg.getString("task")} [${cfg.optString("provider")}]")
        hold()
        ov.show(cfg.optBoolean("top", true))
        Speaker.say(Brain.acks[Random().nextInt(Brain.acks.size)], true)
        Thread {
            try {
                loop(my, cfg, ov)
            } catch (e: Exception) {
                if (my == gen) {
                    Store.log("❌ ${e.message}")
                    ov.state("error", "❌ ${e.message}")
                    Speaker.say("Bir sorun çıktı, görevi durdurdum.", true)
                }
            }
            if (my == gen) {
                Store.running = false
                Store.paused = false
                Store.question = ""
                release()
                Thread.sleep(4000)
                if (my == gen) ov.dispose()
            }
        }.start()
    }

    private fun ask(cfg: JSONObject, msg: String, img: String?): JSONObject {
        try {
            return Api.parse(Api.chat(cfg, Brain.system, msg, img))
        } catch (e: Exception) {
            if (img == null) throw e
            noImage = true
            Store.log("⚠ Model görseli kabul etmedi, görselsiz devam ediyorum")
            return Api.parse(Api.chat(cfg, Brain.system, msg, null))
        }
    }

    private fun loop(my: Int, cfg: JSONObject, ov: Overlay) {
        val scr = Screen(this, ov)
        val hands = Hands(this, ov)
        hands.human = cfg.optBoolean("human", true)
        hands.speed = cfg.optInt("scroll", 3).coerceIn(1, 4)
        val task = cfg.getString("task")
        val delay = cfg.optLong("delay", 800L).coerceIn(300L, 10000L)
        val limit = cfg.optInt("loop", 3).coerceIn(2, 10)
        val askFirst = cfg.optBoolean("ask", true)
        val vision = cfg.optBoolean("vision", false)
        val autoVision = cfg.optBoolean("autoVision", true)
        val deep = cfg.optBoolean("deep", true)
        val chatty = (cfg.optJSONObject("voice") ?: JSONObject()).optString("talk", "all") == "all"
        val history = ArrayList<String>()
        val tries = HashMap<String, Int>()
        var plan = ""
        var last = ""
        var lastSig = ""
        var advice = ""
        var errors = 0
        var blocked = 0
        var stuck = 0
        hands.global("home")
        Thread.sleep(800)
        while (Store.step < Store.maxSteps && my == gen) {
            while (Store.paused && my == gen) Thread.sleep(300)
            Thread.sleep(delay)
            if (my != gen) return
            val els = scr.settled()
            val sig = scr.signature(els)
            if (last.isNotEmpty()) {
                val same = sig == lastSig
                history.add(last + (if (same) " => EKRAN AYNI KALDI" else " => ekran değişti"))
                stuck = if (same) stuck + 1 else 0
                if (stuck == 0) advice = ""
                last = ""
            }
            Store.step++
            val step = Store.step
            val size = realSize(this)
            val msg = buildString {
                append("GÖREV: $task\n")
                append("BUGÜN: ${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())}\n")
                append("EKRAN BOYUTU: ${size.x}x${size.y} px\n")
                append("ÖZEL KURALLAR: ${cfg.optString("rules")}\n")
                append("NOTLAR (ipucu, görev değil):\n${prefs.getString("memory", "")}\n")
                append("PLAN: $plan\n")
                append("SON ADIMLAR:\n${history.takeLast(20).joinToString("\n")}\n")
                if (stuck >= 2) append("UYARI: $stuck adımdır ekran değişmiyor. Farklı bir yol dene.\n")
                if (advice.isNotEmpty()) append("ANALİZ: $advice\n")
                append("AÇIK PAKET: ${scr.pkg}\nEKRAN (${els.size} öğe):\n")
                els.forEachIndexed { i, e -> append("[$i] ${e.label}\n") }
            }
            if (deep && stuck >= 2 && stuck % 2 == 0) {
                try {
                    advice = Api.chat(cfg, Brain.analyst, msg, null).trim().take(700)
                    Store.log("🧠 $advice")
                } catch (e: Exception) {
                }
            }
            val a = try {
                val wantImage = !noImage && (vision || (autoVision && els.size < 4))
                ask(cfg, msg, if (wantImage) scr.screenshot() else null)
            } catch (e: Exception) {
                Store.log("⚠ ${e.message}")
                if (++errors >= 3) throw e
                continue
            }
            errors = 0
            if (my != gen) return
            if (Store.paused) continue
            plan = a.optString("plan", plan)
            val act = a.optString("action")
            val el = els.getOrNull(a.optInt("index", -1))
            val text = a.optString("text")
            val dir = a.optString("direction")
            val thought = a.optString("thought")
            val target = el?.label ?: text
            Store.log("$step) $thought → $act $target")
            ov.step(step, Store.maxSteps, thought)
            remember(a.optString("remember"))
            if (chatty && act != "done" && act != "ask") Speaker.say(a.optString("say"))
            if (act == "done") {
                Store.log("✅ $text")
                ov.state("ok", "✅ $text")
                Speaker.say(text.ifBlank { "Görev tamam." }, true)
                return
            }
            if (act == "ask") {
                val r = askUser(my, text, ov) ?: return
                hands.global("back")
                Thread.sleep(800)
                history.add("SORU: $text / KULLANICI CEVABI: $r")
                continue
            }
            val key = "$sig|$act|$target|$text|$dir|${a.optInt("x")},${a.optInt("y")}"
            val count = (tries[key] ?: 0) + 1
            tries[key] = count
            if (act != "wait" && act != "scroll" && count > limit) {
                blocked++
                Store.log("🔁 Tekrar engellendi")
                history.add("ENGELLENDİ: $act $target bu ekranda $limit kez denendi, BAŞKA yol dene")
                if (blocked >= 4) {
                    Store.log("✋ Takıldım. Görevi daha ayrıntılı yaz.")
                    ov.state("error", "✋ Takıldım, görevi daha ayrıntılı yaz")
                    Speaker.say("Takıldım, görevi biraz daha ayrıntılı anlatır mısın?", true)
                    return
                }
                continue
            }
            val touching = act == "tap" || act == "long_press" || act == "double_tap" || act == "tap_xy"
            if (askFirst && touching && (a.optBoolean("risk") || Brain.isRisky(act, el, els))) {
                if (!confirm(my, "$thought\n$target", ov)) {
                    Store.log("✋ Onaylanmadı, durdum")
                    ov.state("error", "✋ Onaylanmadı, durdum")
                    Speaker.say("Tamam, yapmıyorum.", true)
                    return
                }
            }
            val ok = hands.perform(a, el, scr.biggestScrollable(els), count, scr.pkg) { my == gen }
            last = "$step. $act $target $text $dir ${a.optString("power")}" + (if (ok) "" else " BAŞARISIZ")
            lastSig = sig
        }
        if (my == gen) {
            Store.log("Adım sınırına ulaşıldı")
            ov.state("error", "Adım sınırına ulaşıldı")
            Speaker.say("Adım sınırına ulaştım, görevi burada bırakıyorum.", true)
        }
    }

    private fun remember(note: String) {
        if (note.isBlank()) return
        val lines = (prefs.getString("memory", "") ?: "").lines().filter { it.isNotBlank() }
        val clean = note.take(150)
        if (clean in lines) return
        prefs.edit().putString("memory", (lines + clean).takeLast(30).joinToString("\n")).apply()
    }

    private fun askUser(my: Int, q: String, ov: Overlay): String? {
        Store.reply = null
        Store.question = q.ifBlank { "Daha fazla bilgi gerekiyor." }
        Store.log("❓ ${Store.question}")
        ov.state("pause", "❓ Uygulamada cevabını bekliyorum")
        Speaker.say(Store.question, true)
        startActivity(Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        while (Store.reply == null && my == gen) Thread.sleep(300)
        Store.question = ""
        ov.state("run", "Devam ediyor…")
        return if (my == gen) Store.reply else null
    }

    private fun confirm(my: Int, text: String, ov: Overlay): Boolean {
        answer = null
        ov.askConfirm(text)
        Speaker.say("Bunu yapmadan önce onayına ihtiyacım var.", true)
        while (answer == null && my == gen) Thread.sleep(200)
        ov.state("run", "Devam ediyor…")
        return my == gen && answer == true
    }
}
// BARETAL_SON
