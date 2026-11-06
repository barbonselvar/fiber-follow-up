package com.gamelingo.ai.ocr

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.tasks.await
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** One line of recognised text, in frame (capture image) coordinates. */
data class OcrLine(val text: String, val box: Rect, val confidence: Float)

/** A group of lines that belong together (a dialogue box, a menu label…). */
data class TextRegion(
    val lines: List<OcrLine>,
    val box: Rect,
    val text: String,
    val confidence: Float,
) {
    val lineHeight: Int get() = if (lines.isEmpty()) box.height() else lines.map { it.box.height() }.sorted()[lines.size / 2]

    /** Stable identity used to avoid re-rendering the same text in the same place. */
    fun key(): String {
        val q = max(8, lineHeight)
        return "${normalize(text)}@${box.centerX() / q},${box.centerY() / q}"
    }

    companion object {
        fun normalize(s: String) = s.lowercase().replace(Regex("\\s+"), " ").trim()
    }
}

class OcrEngine {
    private val latin: TextRecognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val chinese: TextRecognizer by lazy { TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build()) }
    private val japanese: TextRecognizer by lazy { TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build()) }
    private val korean: TextRecognizer by lazy { TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build()) }

    private fun recognizerFor(lang: String): TextRecognizer = when (lang.substringBefore('-')) {
        "zh" -> chinese
        "ja" -> japanese
        "ko" -> korean
        else -> latin
    }

    fun isCjk(lang: String) = lang.substringBefore('-') in setOf("zh", "ja", "ko")

    suspend fun recognize(bitmap: Bitmap, sourceLang: String): Text =
        recognizerFor(sourceLang).process(InputImage.fromBitmap(bitmap, 0)).await()

    /**
     * Runs OCR and groups lines into regions.
     * @param offset added to every box (used when OCR ran on a cropped region of interest).
     */
    suspend fun detect(
        bitmap: Bitmap,
        sourceLang: String,
        offsetX: Int = 0,
        offsetY: Int = 0,
        minConfidence: Float = 0f,
    ): List<TextRegion> {
        val result = recognize(bitmap, sourceLang)
        val cjk = isCjk(sourceLang)
        val regions = ArrayList<TextRegion>()
        for (block in result.textBlocks) {
            val lines = block.lines.mapNotNull { line ->
                val b = line.boundingBox ?: return@mapNotNull null
                val conf = line.confidence.takeIf { it > 0f } ?: 0.8f
                OcrLine(line.text.trim(), Rect(b).apply { offset(offsetX, offsetY) }, conf)
            }.filter { it.text.isNotEmpty() && it.confidence >= minConfidence }
            if (lines.isEmpty()) continue
            regions += build(lines, cjk)
        }
        return mergeAdjacent(regions, cjk)
    }

    private fun build(lines: List<OcrLine>, cjk: Boolean): TextRegion {
        val sorted = lines.sortedWith(compareBy({ it.box.top }, { it.box.left }))
        val box = Rect(sorted.first().box)
        sorted.forEach { box.union(it.box) }
        val sep = if (cjk) "" else " "
        val raw = sorted.joinToString(sep) { it.text }
        val text = if (cjk) raw else stripIconGlyphs(raw)
        return TextRegion(sorted, box, text, sorted.map { it.confidence }.average().toFloat())
    }

    /**
     * Button icons next to short labels are often read as a stray character ("| Skip", "O Auto", "2 Hide").
     * For short labels only, drop a leading/trailing token that is a single character (except the words
     * "I"/"a") or contains no letters at all.
     */
    private fun stripIconGlyphs(text: String): String {
        val tokens = text.trim().split(Regex("\\s+")).toMutableList()
        if (tokens.size !in 2..4) return text
        fun junk(t: String) = t.none(Char::isLetter) || (t.length == 1 && t !in setOf("I", "A", "a"))
        if (tokens.size > 1 && junk(tokens.first()) && tokens.drop(1).any { it.count(Char::isLetter) >= 2 }) tokens.removeAt(0)
        if (tokens.size > 1 && junk(tokens.last()) && tokens.dropLast(1).any { it.count(Char::isLetter) >= 2 }) tokens.removeAt(tokens.size - 1)
        return tokens.joinToString(" ")
    }

    /** Dialogue that wraps over several lines is sometimes split into separate blocks; join them back. */
    private fun mergeAdjacent(input: List<TextRegion>, cjk: Boolean): List<TextRegion> {
        val list = input.sortedBy { it.box.top }.toMutableList()
        var merged = true
        while (merged) {
            merged = false
            loop@ for (i in list.indices) for (j in i + 1 until list.size) {
                val a = list[i]; val b = list[j]
                val lh = (a.lineHeight + b.lineHeight) / 2f
                val gap = b.box.top - a.box.bottom
                val overlapX = min(a.box.right, b.box.right) - max(a.box.left, b.box.left)
                val similarHeight = abs(a.lineHeight - b.lineHeight) < lh * 0.35f
                val horizontallyRelated = overlapX > 0.5f * min(a.box.width(), b.box.width())
                if (gap in -2..(lh * 0.75f).toInt() && similarHeight && horizontallyRelated) {
                    list[i] = build(a.lines + b.lines, cjk)
                    list.removeAt(j)
                    merged = true
                    break@loop
                }
            }
        }
        return list
    }
}
