package com.gamelingo.ai.translate

import android.util.LruCache
import com.gamelingo.ai.data.AppSettings
import com.gamelingo.ai.data.GameLingoDb
import com.gamelingo.ai.data.OnlineEngine
import com.gamelingo.ai.data.SecretStore
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

data class TranslationResult(val source: String, val translated: String, val engine: String, val sourceLang: String)

class TranslationEngine(
    private val db: GameLingoDb,
    private val secrets: SecretStore,
) {
    private val translators = HashMap<String, Translator>()
    private val memory = LruCache<String, String>(512)
    private val langId by lazy { LanguageIdentification.getClient() }
    private val modelManager by lazy { RemoteModelManager.getInstance() }

    /** Recent source lines; sent as context to the online engine so pronouns/tone stay consistent. */
    private val history = ArrayDeque<String>()

    @Volatile var lastError: String? = null
        private set

    fun normalizeLang(tag: String): String? = TranslateLanguage.fromLanguageTag(tag)

    suspend fun identify(text: String): String? = runCatching {
        val tag = langId.identifyLanguage(text).await()
        if (tag == "und") null else normalizeLang(tag)
    }.getOrNull()

    suspend fun downloadedModels(): Set<String> = runCatching {
        modelManager.getDownloadedModels(TranslateRemoteModel::class.java).await().map { it.language }.toSet()
    }.getOrDefault(emptySet())

    suspend fun downloadModel(lang: String, wifiOnly: Boolean) {
        val cond = DownloadConditions.Builder().apply { if (wifiOnly) requireWifi() }.build()
        modelManager.download(TranslateRemoteModel.Builder(lang).build(), cond).await()
    }

    suspend fun deleteModel(lang: String) {
        modelManager.deleteDownloadedModel(TranslateRemoteModel.Builder(lang).build()).await()
    }

    private fun translator(src: String, tgt: String): Translator = synchronized(translators) {
        translators.getOrPut("$src>$tgt") {
            Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(src).setTargetLanguage(tgt).build())
        }
    }

    suspend fun ensureOfflineModels(src: String, tgt: String, wifiOnly: Boolean) {
        val cond = DownloadConditions.Builder().apply { if (wifiOnly) requireWifi() }.build()
        translator(src, tgt).downloadModelIfNeeded(cond).await()
    }

    /**
     * Translates a batch of strings. Order of the result matches the input.
     * Online engines are only used when the user selected one, gave explicit consent and stored a key;
     * any online failure silently falls back to the offline ML Kit engine.
     */
    suspend fun translate(
        texts: List<String>,
        sourceSetting: String,
        target: String,
        settings: AppSettings,
        packageName: String?,
    ): List<TranslationResult> = withContext(Dispatchers.IO) {
        if (texts.isEmpty()) return@withContext emptyList()
        lastError = null
        val glossary = db.glossary(packageName ?: "")
        val out = arrayOfNulls<TranslationResult>(texts.size)

        // 1. Resolve source language per string.
        val langs = texts.map { t ->
            if (sourceSetting != "auto") sourceSetting else identify(t) ?: "en"
        }

        val online = settings.onlineEngine != OnlineEngine.NONE && settings.onlineConsent
        val onlineKey = when (settings.onlineEngine) {
            OnlineEngine.CLAUDE -> secrets.get(SecretStore.CLAUDE_KEY)
            OnlineEngine.DEEPL -> secrets.get(SecretStore.DEEPL_KEY)
            OnlineEngine.NONE -> null
        }
        val engineName = if (online && onlineKey != null) settings.onlineEngine.name else "MLKIT"

        // 2. Built-in game UI labels, then cache lookup.
        val pending = ArrayList<Int>()
        texts.forEachIndexed { i, t ->
            val src = langs[i]
            if (src == target) {
                out[i] = TranslationResult(t, t, "SAME", src); return@forEachIndexed
            }
            UiLabels.lookup(t, target)?.let { out[i] = TranslationResult(t, it, "UI", src); return@forEachIndexed }
            val ck = "$src|$target|$engineName|$t"
            val hit = memory.get(ck) ?: db.cacheGet(src, target, engineName, t)
            if (hit != null) { memory.put(ck, hit); out[i] = TranslationResult(t, hit, "CACHE", src) } else pending += i
        }

        // 3. Online (optional).
        if (pending.isNotEmpty() && online && onlineKey != null) {
            val byLang = pending.groupBy { langs[it] }
            for ((src, idx) in byLang) {
                val res = runCatching {
                    withTimeout(8000) {
                        when (settings.onlineEngine) {
                            OnlineEngine.CLAUDE -> OnlineTranslators.claude(
                                onlineKey, settings.claudeModel, idx.map { texts[it] }, src, target, glossary, history.toList()
                            )
                            OnlineEngine.DEEPL -> OnlineTranslators.deepl(
                                onlineKey, settings.deeplFreeApi, idx.map { texts[it] }, src, target, history.toList()
                            )
                            OnlineEngine.NONE -> null
                        }
                    }
                }.onFailure { lastError = "Online: ${it.message}" }.getOrNull()
                if (res != null && res.size == idx.size) {
                    idx.forEachIndexed { k, i ->
                        val tr = res[k]
                        out[i] = TranslationResult(texts[i], tr, engineName, src)
                        remember(src, target, engineName, texts[i], tr)
                    }
                }
            }
        }

        // 4. Offline ML Kit for everything still missing.
        for (i in out.indices) {
            if (out[i] != null) continue
            val src = langs[i]
            val t = texts[i]
            val tr = runCatching {
                val (prepared, tokens) = applyGlossaryPre(t, glossary)
                val raw = translator(src, target).translate(prepared).await()
                restoreTokens(raw, tokens)
            }.onFailure { lastError = "Offline ($src→$target): ${it.message}" }.getOrNull()
            if (tr != null) {
                out[i] = TranslationResult(t, tr, "MLKIT", src)
                remember(src, target, "MLKIT", t, tr)
            } else {
                out[i] = TranslationResult(t, "", "FAILED", src)
            }
        }

        texts.forEach { pushHistory(it) }
        out.map { it!! }
    }

    private fun remember(src: String, tgt: String, engine: String, source: String, result: String) {
        memory.put("$src|$tgt|$engine|$source", result)
        runCatching { db.cachePut(src, tgt, engine, source, result) }
    }

    private fun pushHistory(s: String) {
        if (history.lastOrNull() == s) return
        history.addLast(s)
        while (history.size > 6) history.removeFirst()
    }

    // ---- Glossary handling for the offline engine ----
    // Terms are replaced by neutral placeholder tokens that NMT models copy verbatim,
    // then the user's preferred translation is put back.
    private fun applyGlossaryPre(text: String, glossary: List<com.gamelingo.ai.data.GlossaryEntry>): Pair<String, Map<String, String>> {
        if (glossary.isEmpty()) return text to emptyMap()
        var s = text
        val tokens = LinkedHashMap<String, String>()
        glossary.forEachIndexed { i, g ->
            if (g.term.isBlank()) return@forEachIndexed
            val re = Regex("(?i)(?<![\\p{L}\\p{N}])" + Regex.escape(g.term) + "(?![\\p{L}\\p{N}])")
            if (re.containsMatchIn(s)) {
                val token = "QX${i}Z"
                s = re.replace(s, token)
                tokens[token] = g.translation
            }
        }
        return s to tokens
    }

    private fun restoreTokens(text: String, tokens: Map<String, String>): String {
        var s = text
        tokens.forEach { (k, v) -> s = s.replace(Regex("(?i)" + Regex.escape(k)), v) }
        return s
    }

    fun close() {
        synchronized(translators) { translators.values.forEach { it.close() }; translators.clear() }
    }
}
