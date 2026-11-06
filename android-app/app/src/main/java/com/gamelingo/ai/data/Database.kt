package com.gamelingo.ai.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.RectF
import org.json.JSONObject

/** Per-game translation profile. Regions are stored normalised (0..1) per orientation. */
data class GameProfile(
    val packageName: String,
    val sourceLang: String,
    val targetLang: String,
    val mode: TranslationMode,
    val behavior: Behavior,
    val dialogueRegionLandscape: RectF? = null,
    val dialogueRegionPortrait: RectF? = null,
    val lastUsed: Long = 0L,
) {
    fun toJson(): String = JSONObject().apply {
        put("src", sourceLang); put("tgt", targetLang); put("mode", mode.name); put("behavior", behavior.name)
        put("last", lastUsed)
        dialogueRegionLandscape?.let { put("rl", rectToStr(it)) }
        dialogueRegionPortrait?.let { put("rp", rectToStr(it)) }
    }.toString()

    companion object {
        fun fromJson(pkg: String, json: String): GameProfile? = runCatching {
            val o = JSONObject(json)
            GameProfile(
                packageName = pkg,
                sourceLang = o.optString("src", "auto"),
                targetLang = o.optString("tgt", "ar"),
                mode = runCatching { TranslationMode.valueOf(o.optString("mode")) }.getOrDefault(TranslationMode.OCR_BLACK),
                behavior = runCatching { Behavior.valueOf(o.optString("behavior")) }.getOrDefault(Behavior.MANUAL),
                dialogueRegionLandscape = o.optString("rl", "").takeIf { it.isNotEmpty() }?.let(::strToRect),
                dialogueRegionPortrait = o.optString("rp", "").takeIf { it.isNotEmpty() }?.let(::strToRect),
                lastUsed = o.optLong("last", 0L),
            )
        }.getOrNull()

        private fun rectToStr(r: RectF) = "${r.left},${r.top},${r.right},${r.bottom}"
        private fun strToRect(s: String): RectF? {
            val p = s.split(",").mapNotNull { it.toFloatOrNull() }
            return if (p.size == 4) RectF(p[0], p[1], p[2], p[3]) else null
        }
    }
}

data class GlossaryEntry(val id: Long, val packageName: String, val term: String, val translation: String)

class GameLingoDb(context: Context) : SQLiteOpenHelper(context, "gamelingo.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE tcache(src TEXT NOT NULL, tgt TEXT NOT NULL, engine TEXT NOT NULL, source TEXT NOT NULL, " +
                "result TEXT NOT NULL, ts INTEGER NOT NULL, PRIMARY KEY(src, tgt, engine, source))"
        )
        db.execSQL("CREATE TABLE glossary(id INTEGER PRIMARY KEY AUTOINCREMENT, pkg TEXT NOT NULL, term TEXT NOT NULL, translation TEXT NOT NULL)")
        db.execSQL("CREATE TABLE profiles(pkg TEXT PRIMARY KEY, json TEXT NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    // ---- translation cache ----
    fun cacheGet(src: String, tgt: String, engine: String, source: String): String? =
        readableDatabase.rawQuery(
            "SELECT result FROM tcache WHERE src=? AND tgt=? AND engine=? AND source=?",
            arrayOf(src, tgt, engine, source)
        ).use { c -> if (c.moveToFirst()) c.getString(0) else null }

    fun cachePut(src: String, tgt: String, engine: String, source: String, result: String) {
        writableDatabase.insertWithOnConflict("tcache", null, ContentValues().apply {
            put("src", src); put("tgt", tgt); put("engine", engine); put("source", source)
            put("result", result); put("ts", System.currentTimeMillis())
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun cacheCount(): Int = readableDatabase.rawQuery("SELECT COUNT(*) FROM tcache", null).use { c ->
        if (c.moveToFirst()) c.getInt(0) else 0
    }

    fun cacheClear() { writableDatabase.delete("tcache", null, null) }

    // ---- glossary ----
    fun glossary(pkg: String?): List<GlossaryEntry> {
        val sql = if (pkg == null) "SELECT id,pkg,term,translation FROM glossary ORDER BY term"
        else "SELECT id,pkg,term,translation FROM glossary WHERE pkg='' OR pkg=? ORDER BY length(term) DESC"
        val args = if (pkg == null) null else arrayOf(pkg)
        return readableDatabase.rawQuery(sql, args).use { c ->
            buildList { while (c.moveToNext()) add(GlossaryEntry(c.getLong(0), c.getString(1), c.getString(2), c.getString(3))) }
        }
    }

    fun glossaryAdd(pkg: String, term: String, translation: String) {
        writableDatabase.insert("glossary", null, ContentValues().apply {
            put("pkg", pkg); put("term", term.trim()); put("translation", translation.trim())
        })
    }

    fun glossaryDelete(id: Long) { writableDatabase.delete("glossary", "id=?", arrayOf(id.toString())) }

    // ---- profiles ----
    fun profile(pkg: String): GameProfile? = readableDatabase.rawQuery(
        "SELECT json FROM profiles WHERE pkg=?", arrayOf(pkg)
    ).use { c -> if (c.moveToFirst()) GameProfile.fromJson(pkg, c.getString(0)) else null }

    fun profiles(): Map<String, GameProfile> = readableDatabase.rawQuery("SELECT pkg,json FROM profiles", null).use { c ->
        buildMap { while (c.moveToNext()) GameProfile.fromJson(c.getString(0), c.getString(1))?.let { put(it.packageName, it) } }
    }

    fun saveProfile(p: GameProfile) {
        writableDatabase.insertWithOnConflict("profiles", null, ContentValues().apply {
            put("pkg", p.packageName); put("json", p.toJson())
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }
}
