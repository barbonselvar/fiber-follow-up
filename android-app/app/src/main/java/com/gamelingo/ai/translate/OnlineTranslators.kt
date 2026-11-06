package com.gamelingo.ai.translate

import com.gamelingo.ai.data.GlossaryEntry
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/**
 * Optional online engines. Only plain text is sent (never screenshots), only when the user picked an
 * engine, accepted the consent dialog and entered their own key. Keys are never embedded in the APK.
 */
object OnlineTranslators {

    private fun langName(code: String) = Locale.forLanguageTag(code).getDisplayLanguage(Locale.ENGLISH).ifBlank { code }

    private fun post(url: String, headers: Map<String, String>, body: String, contentType: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 6000
            readTimeout = 8000
            doOutput = true
            setRequestProperty("Content-Type", contentType)
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
        conn.disconnect()
        if (code !in 200..299) throw IllegalStateException("HTTP $code ${text.take(200)}")
        return text
    }

    fun claude(
        apiKey: String,
        model: String,
        lines: List<String>,
        src: String,
        tgt: String,
        glossary: List<GlossaryEntry>,
        context: List<String>,
    ): List<String> {
        val system = buildString {
            append("You translate video-game text from ${langName(src)} to ${langName(tgt)}. ")
            append("Write natural, fluent, emotionally faithful ${langName(tgt)} that a native player would enjoy reading, ")
            append("not a word-for-word rendering. Keep character names and invented fantasy terms consistent; ")
            append("transliterate names rather than translating their meaning. Keep it short enough to fit the original text box. ")
            append("Reply with ONLY a JSON array of strings, one translation per input line, same order, no commentary.")
            if (glossary.isNotEmpty()) {
                append("\nMandatory glossary (source => translation):\n")
                glossary.take(80).forEach { append("${it.term} => ${it.translation}\n") }
            }
            if (context.isNotEmpty()) {
                append("\nPrevious dialogue lines for context (do not translate these):\n")
                context.takeLast(5).forEach { append("- $it\n") }
            }
        }
        val body = JSONObject()
            .put("model", model)
            .put("max_tokens", 2048)
            .put("system", system)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", JSONArray(lines).toString())))
        val resp = post(
            "https://api.anthropic.com/v1/messages",
            mapOf("x-api-key" to apiKey, "anthropic-version" to "2023-06-01"),
            body.toString(), "application/json"
        )
        val content = JSONObject(resp).getJSONArray("content")
        val text = buildString {
            for (i in 0 until content.length()) {
                val c = content.getJSONObject(i)
                if (c.optString("type") == "text") append(c.optString("text"))
            }
        }
        val start = text.indexOf('['); val end = text.lastIndexOf(']')
        require(start >= 0 && end > start) { "Unexpected response format" }
        val arr = JSONArray(text.substring(start, end + 1))
        return List(arr.length()) { arr.getString(it) }
    }

    fun deepl(apiKey: String, freeApi: Boolean, lines: List<String>, src: String, tgt: String, context: List<String>): List<String> {
        val host = if (freeApi) "https://api-free.deepl.com" else "https://api.deepl.com"
        val form = buildString {
            lines.forEach { append("text=").append(URLEncoder.encode(it, "UTF-8")).append('&') }
            append("target_lang=").append(deeplTarget(tgt))
            append("&source_lang=").append(src.uppercase(Locale.ROOT))
            if (context.isNotEmpty()) append("&context=").append(URLEncoder.encode(context.takeLast(5).joinToString("\n"), "UTF-8"))
        }
        val resp = post(
            "$host/v2/translate",
            mapOf("Authorization" to "DeepL-Auth-Key $apiKey"),
            form, "application/x-www-form-urlencoded"
        )
        val arr = JSONObject(resp).getJSONArray("translations")
        return List(arr.length()) { arr.getJSONObject(it).getString("text") }
    }

    private fun deeplTarget(tgt: String) = when (tgt) {
        "en" -> "EN-US"
        "pt" -> "PT-PT"
        "zh" -> "ZH-HANS"
        else -> tgt.uppercase(Locale.ROOT)
    }
}
