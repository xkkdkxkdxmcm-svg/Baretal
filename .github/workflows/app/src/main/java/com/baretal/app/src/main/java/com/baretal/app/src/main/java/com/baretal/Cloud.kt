package com.baretal

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject

object Cloud {
    class Clip(val data: ByteArray, val kind: String, val rate: Int = 24000, val ch: Int = 1)

    private const val STYLE = "Türkçe konuş. Sıcak, samimi, rahat ve tamamen doğal bir insan gibi; " +
        "robot veya spiker gibi değil. Cümle sonlarında kısa, doğal duraklamalar yap."

    private var gemModel = ""
    private var gemLegacy = false
    private var gemWant = ""

    // ---------- Gemini ----------
    fun gemini(cfg: JSONObject, v: JSONObject, text: String): Clip {
        val key = Api.cleanKey(cfg.optJSONObject("providers")?.optJSONObject("gemini")?.optString("key"))
        if (key.isEmpty()) throw Exception("Gemini anahtarı yok (Model sekmesinde Gemini'ye yaz)")
        val voice = v.optString("gemVoice").trim().ifEmpty { "Kore" }
        val want = v.optString("gemModel").trim()
        if (want != gemWant) {
            gemWant = want
            gemModel = ""
        }
        val models = if (gemModel.isNotEmpty()) listOf(gemModel) else
            (listOf(want) + listOf("gemini-3.8-flash-tts", "gemini-3.1-flash-tts-preview",
                "gemini-2.5-flash-preview-tts")).filter { it.isNotEmpty() }.distinct()
        var last = ""
        for (m in models) {
            val shapes = if (gemModel.isNotEmpty()) listOf(gemLegacy) else listOf(false, true)
            for (legacy in shapes) {
                val h = mapOf("x-goog-api-key" to key, "Content-Type" to "application/json")
                val url = "https://generativelanguage.googleapis.com/v1beta/models/$m:generateContent"
                val r = Api.http("POST", url, h, gemBody(text, voice, legacy).toString(), 60000)
                if (r.code < 300) {
                    val clip = gemClip(r.text)
                    if (clip != null) {
                        gemModel = m
                        gemLegacy = legacy
                        return clip
                    }
                    last = "$m boş ses döndü"
                    continue
                }
                last = "$m ${r.code}: ${Api.errMsg(r.text)}"
                if (r.code == 401 || r.code == 403 || r.code == 429) {
                    gemModel = ""
                    throw Exception("Gemini ses: $last")
                }
            }
        }
        gemModel = ""
        throw Exception("Gemini ses: $last")
    }

    private fun gemBody(text: String, voice: String, legacy: Boolean): JSONObject {
        val part = JSONObject()
        val vc = JSONObject()
        if (legacy) {
            part.put("text", "Doğal, sıcak ve samimi bir insan gibi, rahatça söyle: $text")
            vc.put("prebuiltVoiceConfig", JSONObject().put("voiceName", voice))
        } else {
            part.put("text", text)
            part.put("speech_metadata", JSONObject().put("style", STYLE))
            vc.put("voice", voice)
        }
        return JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(part))))
            .put("generationConfig", JSONObject()
                .put("responseModalities", JSONArray().put("AUDIO"))
                .put("speechConfig", JSONObject().put("voiceConfig", vc)))
    }

    private fun gemClip(body: String): Clip? {
        val parts = JSONObject(body).optJSONArray("candidates")?.optJSONObject(0)
            ?.optJSONObject("content")?.optJSONArray("parts") ?: return null
        for (i in 0 until parts.length()) {
            val p = parts.optJSONObject(i) ?: continue
            val d = p.optJSONObject("inlineData") ?: p.optJSONObject("inline_data") ?: continue
            val bytes = Base64.decode(d.optString("data"), Base64.DEFAULT)
            if (bytes.isEmpty()) continue
            val mime = d.optString("mimeType", d.optString("mime_type"))
            val rate = Regex("rate=(\\d+)").find(mime)?.groupValues?.get(1)?.toIntOrNull() ?: 24000
            return if (isWav(bytes)) wav(bytes) else Clip(bytes, "pcm", rate)
        }
        return null
    }

    // ---------- OpenAI ----------
    fun openai(cfg: JSONObject, v: JSONObject, text: String): Clip {
        val key = Api.cleanKey(cfg.optJSONObject("providers")?.optJSONObject("openai")?.optString("key"))
        if (key.isEmpty()) throw Exception("OpenAI anahtarı yok (Model sekmesinde OpenAI'ye yaz)")
        val model = v.optString("oaiModel").trim().ifEmpty { "gpt-4o-mini-tts" }
        var last = ""
        for (voice in listOf(v.optString("oaiVoice").trim().ifEmpty { "marin" }, "coral").distinct()) {
            val body = JSONObject().put("model", model).put("input", text)
                .put("voice", voice).put("response_format", "wav")
            if (model.startsWith("gpt-")) body.put("instructions", STYLE)
            val h = mapOf("Authorization" to "Bearer $key", "Content-Type" to "application/json")
            val r = Api.http("POST", "https://api.openai.com/v1/audio/speech", h, body.toString(), 60000)
            if (r.code < 300 && isWav(r.bytes)) return wav(r.bytes)
            last = "${r.code}: ${Api.errMsg(r.text)}"
            if (r.code != 400) break
        }
        throw Exception("OpenAI ses: $last")
    }

    // ---------- ElevenLabs ----------
    fun eleven(v: JSONObject, text: String): Clip {
        val key = Api.cleanKey(v.optString("elKey"))
        if (key.isEmpty()) throw Exception("ElevenLabs anahtarı yok")
        val voice = v.optString("elVoice").replace(Regex("[^A-Za-z0-9]"), "").ifEmpty { "21m00Tcm4TlvDq8ikWAM" }
        val model = v.optString("elModel").trim().ifEmpty { "eleven_multilingual_v2" }
        val body = JSONObject().put("text", text).put("model_id", model)
        val h = mapOf("xi-api-key" to key, "Content-Type" to "application/json", "Accept" to "audio/mpeg")
        val url = "https://api.elevenlabs.io/v1/text-to-speech/$voice?output_format=mp3_44100_128"
        val r = Api.http("POST", url, h, body.toString(), 60000)
        if (r.code >= 300 || r.bytes.isEmpty()) throw Exception("ElevenLabs ${r.code}: ${Api.errMsg(r.text)}")
        return Clip(r.bytes, "mp3")
    }

    // ---------- WAV ----------
    private fun isWav(b: ByteArray): Boolean = b.size > 44 && String(b, 0, 4, Charsets.US_ASCII) == "RIFF" &&
        String(b, 8, 4, Charsets.US_ASCII) == "WAVE"

    private fun le16(b: ByteArray, p: Int): Int = (b[p].toInt() and 255) or ((b[p + 1].toInt() and 255) shl 8)

    private fun le32(b: ByteArray, p: Int): Int = le16(b, p) or (le16(b, p + 2) shl 16)

    private fun wav(b: ByteArray): Clip {
        var ch = 1
        var rate = 24000
        var pos = 12
        while (pos + 8 <= b.size) {
            val id = String(b, pos, 4, Charsets.US_ASCII)
            var len = le32(b, pos + 4)
            if (id == "fmt " && pos + 24 <= b.size) {
                ch = le16(b, pos + 10)
                rate = le32(b, pos + 12)
            }
            if (id == "data") {
                val st = pos + 8
                if (len < 0 || st + len > b.size) len = b.size - st
                return Clip(b.copyOfRange(st, st + len), "pcm", rate, ch.coerceIn(1, 2))
            }
            if (len < 0) break
            pos += 8 + len + (len and 1)
        }
        return Clip(b.copyOfRange(44, b.size), "pcm", rate, ch.coerceIn(1, 2))
    }
}
// BARETAL_SON
