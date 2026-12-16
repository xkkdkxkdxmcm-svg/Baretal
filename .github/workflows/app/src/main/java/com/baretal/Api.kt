package com.baretal

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object Api {
    class Target(val name: String, val url: String, val key: String, val model: String)

    class Res(val code: Int, val bytes: ByteArray) {
        val text: String get() = String(bytes, Charsets.UTF_8)
    }

    private val urls = mapOf(
        "openrouter" to "https://openrouter.ai/api/v1/chat/completions",
        "gemini" to "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
        "deepseek" to "https://api.deepseek.com/chat/completions",
        "openai" to "https://api.openai.com/v1/chat/completions",
        "groq" to "https://api.groq.com/openai/v1/chat/completions"
    )

    fun cleanKey(s: String?): String = (s ?: "").filter { !it.isWhitespace() }

    fun http(method: String, url: String, headers: Map<String, String>, body: String?, timeout: Int = 120000): Res {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 30000
            c.readTimeout = timeout
            for ((k, v) in headers) c.setRequestProperty(k, v)
            if (body != null) {
                c.doOutput = true
                c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            val stream = if (code < 300) c.inputStream else c.errorStream
            val data = stream?.use { it.readBytes() } ?: ByteArray(0)
            return Res(code, data)
        } finally {
            c.disconnect()
        }
    }

    fun errMsg(text: String): String {
        var m = text
        try {
            val j = JSONObject(text)
            val e = j.opt("error") ?: j.opt("detail") ?: j.opt("message")
            if (e is JSONObject) m = e.optString("message", e.toString())
            else if (e != null) m = e.toString()
        } catch (x: Exception) {
        }
        return m.replace('\n', ' ').trim().take(260)
    }

    fun target(cfg: JSONObject, name: String): Target? {
        if (name.isBlank()) return null
        val p = cfg.optJSONObject("providers")?.optJSONObject(name) ?: return null
        val key = cleanKey(p.optString("key"))
        val model = p.optString("model").trim()
        val url = p.optString("url").trim().ifEmpty { urls[name] ?: "" }
        if (model.isEmpty() || url.isEmpty()) return null
        if (key.isEmpty() && name != "custom") return null
        return Target(name, url, key, model)
    }

    fun check(cfg: JSONObject): String {
        val name = cfg.optString("provider", "openrouter")
        return if (target(cfg, name) == null)
            "Seçili sağlayıcı ($name) için API anahtarı ve model gir (Model sekmesi)." else ""
    }

    private fun headers(t: Target): Map<String, String> {
        val h = HashMap<String, String>()
        h["Content-Type"] = "application/json"
        if (t.key.isNotEmpty()) h["Authorization"] = "Bearer " + t.key
        if (t.name == "openrouter") h["X-Title"] = "Baretal"
        return h
    }

    fun chat(cfg: JSONObject, system: String, user: String, image: String?): String {
        val main = cfg.optString("provider", "openrouter")
        val t = target(cfg, main) ?: throw Exception("$main için API anahtarı veya model eksik")
        try {
            return call(t, cfg, system, user, image)
        } catch (e: Exception) {
            val fb = cfg.optString("fallback")
            val t2 = if (fb.isNotBlank() && fb != main) target(cfg, fb) else null
            if (t2 == null) throw e
            Store.log("↪ ${t.name} hata verdi, yedek sağlayıcı: ${t2.name}")
            return call(t2, cfg, system, user, image)
        }
    }

    private fun call(t: Target, cfg: JSONObject, system: String, user: String, image: String?): String {
        val content: Any = if (image == null) user else JSONArray()
            .put(JSONObject().put("type", "text").put("text", user))
            .put(JSONObject().put("type", "image_url")
                .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$image")))
        val effort = cfg.optString("think", "off")
        val body = JSONObject()
            .put("model", t.model)
            .put("temperature", cfg.optDouble("temp", 0.2))
            .put("max_tokens", if (effort == "off") 1500 else 6000)
            .put("messages", JSONArray()
                .put(JSONObject().put("role", "system").put("content", system))
                .put(JSONObject().put("role", "user").put("content", content)))
        if (effort != "off" && t.name == "openrouter") {
            body.put("reasoning", JSONObject().put("effort", effort))
        }
        val h = headers(t)
        var r = http("POST", t.url, h, body.toString())
        if (r.code == 429 || r.code == 503) {
            Thread.sleep(2500)
            r = http("POST", t.url, h, body.toString())
        }
        if (r.code == 400) {
            val low = r.text.lowercase()
            var changed = false
            if (body.has("max_tokens") && low.contains("max_tokens")) {
                val n = body.getInt("max_tokens")
                body.remove("max_tokens")
                body.put("max_completion_tokens", n)
                changed = true
            }
            if (body.has("temperature") && low.contains("temperature")) {
                body.remove("temperature")
                changed = true
            }
            if (body.has("reasoning") && low.contains("reasoning")) {
                body.remove("reasoning")
                changed = true
            }
            if (changed) r = http("POST", t.url, h, body.toString())
        }
        if (r.code >= 300) {
            val m = errMsg(r.text).let { if (t.key.isNotEmpty()) it.replace(t.key, "***") else it }
            throw Exception("${t.name} ${r.code}: $m")
        }
        val json = JSONObject(r.text)
        val err = json.optJSONObject("error")
        if (err != null) throw Exception("${t.name}: ${err.optString("message", err.toString()).take(260)}")
        val msg = json.getJSONArray("choices").getJSONObject(0).getJSONObject("message")
        val c = if (msg.isNull("content")) null else msg.opt("content")
        val out = if (c is JSONArray) {
            (0 until c.length()).joinToString("") { c.optJSONObject(it)?.optString("text") ?: "" }
        } else c?.toString() ?: ""
        if (out.isBlank()) throw Exception("${t.name}: model boş cevap verdi")
        return out
    }

    fun models(cfg: JSONObject, name: String): List<String> {
        val p = cfg.optJSONObject("providers")?.optJSONObject(name) ?: throw Exception("Sağlayıcı ayarı yok")
        val key = cleanKey(p.optString("key"))
        val url = p.optString("url").trim().ifEmpty { urls[name] ?: "" }
        if (url.isEmpty()) throw Exception("API adresi yok")
        if (key.isEmpty() && name != "custom") throw Exception("Önce API anahtarını yaz")
        val base = if (url.contains("/chat/completions")) url.substringBefore("/chat/completions") else url.trimEnd('/')
        val h = HashMap<String, String>()
        if (key.isNotEmpty()) h["Authorization"] = "Bearer $key"
        val r = http("GET", "$base/models", h, null, 30000)
        if (r.code >= 300) throw Exception("${r.code}: ${errMsg(r.text)}")
        val j = JSONObject(r.text)
        val arr = j.optJSONArray("data") ?: j.optJSONArray("models") ?: throw Exception("Model listesi boş")
        val out = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id").ifEmpty { o.optString("name") }.removePrefix("models/")
            if (id.isNotEmpty()) out.add(id)
        }
        return out.distinct().sorted().take(500)
    }

    fun parse(reply: String): JSONObject {
        val from = reply.indexOf('{')
        val to = reply.lastIndexOf('}')
        if (from < 0 || to < from) throw Exception("Model JSON vermedi: ${reply.take(150)}")
        return JSONObject(reply.substring(from, to + 1))
    }
}
// BARETAL_SON
