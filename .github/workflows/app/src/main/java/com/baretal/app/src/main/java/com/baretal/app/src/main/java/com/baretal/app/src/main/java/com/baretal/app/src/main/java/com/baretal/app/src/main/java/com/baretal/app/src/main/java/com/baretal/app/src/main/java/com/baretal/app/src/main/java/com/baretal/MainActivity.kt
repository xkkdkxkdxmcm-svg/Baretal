package com.baretal

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : Activity() {
    private var web: WebView? = null
    private var micMode = "task"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Speaker.init(this)
        window.statusBarColor = 0xFF070A14.toInt()
        window.navigationBarColor = 0xFF070A14.toInt()
        val w = WebView(this)
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        w.setBackgroundColor(0xFF070A14.toInt())
        w.webChromeClient = WebChromeClient()
        w.addJavascriptInterface(Bridge(), "Android")
        w.loadUrl("file:///android_asset/index.html")
        web = w
        setContentView(w)
    }

    private fun js(code: String) {
        runOnUiThread {
            if (!isFinishing) web?.evaluateJavascript(code, null)
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 77) return
        val text = if (resultCode == RESULT_OK)
            data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: "" else ""
        js("window.onVoice(" + JSONObject.quote(text) + "," + JSONObject.quote(micMode) + ")")
    }

    inner class Bridge {
        private val prefs get() = getSharedPreferences("cfg", Context.MODE_PRIVATE)

        @JavascriptInterface
        fun load(): String = prefs.getString("cfg", "{}") ?: "{}"

        @JavascriptInterface
        fun save(json: String) {
            prefs.edit().putString("cfg", json).apply()
        }

        @JavascriptInterface
        fun memory(): String = prefs.getString("memory", "") ?: ""

        @JavascriptInterface
        fun setMemory(text: String) {
            prefs.edit().putString("memory", text).apply()
        }

        @JavascriptInterface
        fun start(json: String): String {
            save(json)
            val cfg = try {
                JSONObject(json)
            } catch (e: Exception) {
                return "Ayarlar okunamadı."
            }
            val bad = Api.check(cfg)
            if (bad.isNotEmpty()) return bad
            val s = AgentService.instance ?: return "Önce ekran iznini aç (Ayar sekmesi)."
            s.startTask(cfg)
            return ""
        }

        @JavascriptInterface
        fun pause() {
            AgentService.instance?.togglePause()
        }

        @JavascriptInterface
        fun stop() {
            AgentService.instance?.stopTask()
            Speaker.stop()
        }

        @JavascriptInterface
        fun hush() {
            Speaker.stop()
        }

        @JavascriptInterface
        fun reply(text: String) {
            Store.reply = text
        }

        @JavascriptInterface
        fun test(json: String) {
            Thread {
                val out = try {
                    val cfg = JSONObject(json)
                    val r = Api.chat(cfg, "Kısa cevap ver.", "Merhaba de.", null).replace('\n', ' ').take(80)
                    "window.onTest(true," + JSONObject.quote("Model cevap verdi: $r") + ")"
                } catch (e: Exception) {
                    "window.onTest(false," + JSONObject.quote(e.message ?: "bilinmeyen hata") + ")"
                }
                js(out)
            }.start()
        }

        @JavascriptInterface
        fun models(json: String, name: String) {
            Thread {
                val out = try {
                    val list = Api.models(JSONObject(json), name)
                    "window.onModels(" + JSONObject.quote(name) + "," + JSONArray(list) + ",'')"
                } catch (e: Exception) {
                    "window.onModels(" + JSONObject.quote(name) + ",[]," +
                        JSONObject.quote(e.message ?: "hata") + ")"
                }
                js(out)
            }.start()
        }

        @JavascriptInterface
        fun voiceTest(json: String) {
            save(json)
            Speaker.error = ""
            Speaker.say("Merhaba, ben Baretal. Sesim böyle duyuluyor. Nasıl, doğal mı?", true)
        }

        @JavascriptInterface
        fun voices() {
            Thread {
                val list = try { Speaker.voiceNames() } catch (e: Exception) { emptyList<String>() }
                js("window.onVoices(" + JSONArray(list) + ")")
            }.start()
        }

        @JavascriptInterface
        fun listen(mode: String) {
            Speaker.stop()
            micMode = mode
            runOnUiThread {
                try {
                    val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
                    i.putExtra(RecognizerIntent.EXTRA_PROMPT, "Görevi söyle…")
                    i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    @Suppress("DEPRECATION")
                    startActivityForResult(i, 77)
                } catch (e: Exception) {
                    js("window.onVoice(''," + JSONObject.quote(mode) + ",'Bu telefonda ses tanıma servisi yok')")
                }
            }
        }

        @JavascriptInterface
        fun state(): String = JSONObject()
            .put("ready", AgentService.instance != null)
            .put("running", Store.running)
            .put("paused", Store.paused)
            .put("question", Store.question)
            .put("step", Store.step)
            .put("max", Store.maxSteps)
            .put("speaking", Speaker.speaking)
            .put("voiceErr", Speaker.error)
            .put("log", Store.logText())
            .toString()

        @JavascriptInterface
        fun openAccess() {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        @JavascriptInterface
        fun copy(text: String) {
            runOnUiThread {
                val c = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                c.setPrimaryClip(ClipData.newPlainText("log", text))
            }
        }
    }
}
// BARETAL_SON
