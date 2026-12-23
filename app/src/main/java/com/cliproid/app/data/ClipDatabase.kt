package com.cliproid.app.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.security.MessageDigest

class ClipDatabase private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    init {
        setWriteAheadLoggingEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE_CLIPS (
                $COL_ID INTEGER PRIMARY KEY AUTOINCREMENT,
                $COL_CONTENT TEXT NOT NULL,
                $COL_HASH TEXT NOT NULL,
                $COL_CATEGORY TEXT NOT NULL,
                $COL_PINNED INTEGER NOT NULL DEFAULT 0,
                $COL_CREATED_AT INTEGER NOT NULL,
                $COL_UPDATED_AT INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_clips_sort ON $TABLE_CLIPS ($COL_PINNED DESC, $COL_UPDATED_AT DESC)")
        db.execSQL("CREATE INDEX idx_clips_cat_sort ON $TABLE_CLIPS ($COL_CATEGORY, $COL_PINNED DESC, $COL_UPDATED_AT DESC)")
        db.execSQL("CREATE INDEX idx_clips_hash ON $TABLE_CLIPS ($COL_HASH)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Future migrations go here
    }

    @Synchronized
    fun insertOrBump(rawContent: String, deduplicate: Boolean): Boolean {
        val content = rawContent.trim()
        if (content.isEmpty()) return false

        val now = System.currentTimeMillis()
        val hash = sha256(content)
        val category = ClipClassifier.classify(content).id
        val db = writableDatabase

        if (deduplicate) {
            db.query(
                TABLE_CLIPS,
                arrayOf(COL_ID),
                "$COL_HASH = ?",
                arrayOf(hash),
                null,
                null,
                "$COL_UPDATED_AT DESC",
                "1"
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    val existingId = cursor.getLong(0)
                    val values = ContentValues().apply {
                        put(COL_UPDATED_AT, now)
                        put(COL_CATEGORY, category)
                    }
                    db.update(TABLE_CLIPS, values, "$COL_ID = ?", arrayOf(existingId.toString()))
                    return true
                }
            }
        } else {
            // Even when dedup is off, avoid saving back-to-back identical copy within 2 seconds
            db.query(
                TABLE_CLIPS,
                arrayOf(COL_HASH, COL_UPDATED_AT),
                null,
                null,
                null,
                null,
                "$COL_UPDATED_AT DESC",
                "1"
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    val lastHash = cursor.getString(0)
                    val lastTime = cursor.getLong(1)
                    if (lastHash == hash && (now - lastTime) < 2000L) {
                        return false
                    }
                }
            }
        }

        val values = ContentValues().apply {
            put(COL_CONTENT, content)
            put(COL_HASH, hash)
            put(COL_CATEGORY, category)
            put(COL_PINNED, 0)
            put(COL_CREATED_AT, now)
            put(COL_UPDATED_AT, now)
        }
        return db.insert(TABLE_CLIPS, null, values) != -1L
    }

    @Synchronized
    fun importItems(items: List<ClipItem>): Int {
        if (items.isEmpty()) return 0
        val db = writableDatabase
        var inserted = 0
        db.beginTransaction()
        try {
            for (item in items) {
                val content = item.content.trim()
                if (content.isEmpty()) continue
                val hash = sha256(content)

                val exists = db.query(
                    TABLE_CLIPS,
                    arrayOf(COL_ID),
                    "$COL_HASH = ?",
                    arrayOf(hash),
                    null,
                    null,
                    null,
                    "1"
                ).use { it.moveToFirst() }

                if (!exists) {
                    val values = ContentValues().apply {
                        put(COL_CONTENT, content)
                        put(COL_HASH, hash)
                        put(COL_CATEGORY, ClipClassifier.classify(content).id)
                        put(COL_PINNED, if (item.pinned) 1 else 0)
                        put(COL_CREATED_AT, item.createdAt)
                        put(COL_UPDATED_AT, item.updatedAt)
                    }
                    if (db.insert(TABLE_CLIPS, null, values) != -1L) {
                        inserted++
                    }
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return inserted
    }

    fun query(
        category: ClipCategory,
        searchQuery: String,
        limit: Int,
        offset: Int
    ): List<ClipItem> {
        val db = readableDatabase
        val whereParts = mutableListOf<String>()
        val args = mutableListOf<String>()

        if (category != ClipCategory.ALL) {
            whereParts.add("$COL_CATEGORY = ?")
            args.add(category.id)
        }

        val trimmedSearch = searchQuery.trim()
        if (trimmedSearch.isNotEmpty()) {
            whereParts.add("$COL_CONTENT LIKE ? ESCAPE '\\'")
            val escaped = trimmedSearch
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_")
            args.add("%$escaped%")
        }

        val whereClause = if (whereParts.isEmpty()) null else whereParts.joinToString(" AND ")
        val result = ArrayList<ClipItem>(limit)

        db.query(
            TABLE_CLIPS,
            PROJECTION,
            whereClause,
            if (args.isEmpty()) null else args.toTypedArray(),
            null,
            null,
            "$COL_PINNED DESC, $COL_UPDATED_AT DESC",
            "$offset,$limit"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(cursor.toClipItem())
            }
        }
        return result
    }

    fun forEachClip(category: ClipCategory, onItem: (ClipItem) -> Unit): Int {
        val db = readableDatabase
        val where = if (category == ClipCategory.ALL) null else "$COL_CATEGORY = ?"
        val args = if (category == ClipCategory.ALL) null else arrayOf(category.id)
        var count = 0

        db.query(
            TABLE_CLIPS,
            PROJECTION,
            where,
            args,
            null,
            null,
            "$COL_PINNED DESC, $COL_UPDATED_AT DESC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                onItem(cursor.toClipItem())
                count++
            }
        }
        return count
    }

    fun getCategoryCounts(): Map<ClipCategory, Int> {
        val counts = LinkedHashMap<ClipCategory, Int>()
        val db = readableDatabase
        var total = 0
        db.rawQuery(
            "SELECT $COL_CATEGORY, COUNT(*) FROM $TABLE_CLIPS GROUP BY $COL_CATEGORY",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val cat = ClipCategory.fromId(cursor.getString(0))
                val c = cursor.getInt(1)
                counts[cat] = (counts[cat] ?: 0) + c
                total += c
            }
        }
        counts[ClipCategory.ALL] = total
        return counts
    }

    fun getTotalCount(): Int {
        val db = readableDatabase
        db.rawQuery("SELECT COUNT(*) FROM $TABLE_CLIPS", null).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    @Synchronized
    fun togglePin(id: Long): Boolean {
        val db = writableDatabase
        db.execSQL(
            "UPDATE $TABLE_CLIPS SET $COL_PINNED = CASE WHEN $COL_PINNED = 1 THEN 0 ELSE 1 END WHERE $COL_ID = ?",
            arrayOf<Any>(id)
        )
        return true
    }

    @Synchronized
    fun delete(id: Long) {
        writableDatabase.delete(TABLE_CLIPS, "$COL_ID = ?", arrayOf(id.toString()))
    }

    @Synchronized
    fun clearCategory(category: ClipCategory) {
        if (category == ClipCategory.ALL) {
            writableDatabase.delete(TABLE_CLIPS, null, null)
        } else {
            writableDatabase.delete(TABLE_CLIPS, "$COL_CATEGORY = ?", arrayOf(category.id))
        }
    }

    @Synchronized
    fun reclassifyAll(): Int {
        val db = writableDatabase
        var updated = 0
        db.beginTransaction()
        try {
            db.query(TABLE_CLIPS, arrayOf(COL_ID, COL_CONTENT, COL_CATEGORY), null, null, null, null, null)
                .use { cursor ->
                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(0)
                        val content = cursor.getString(1)
                        val oldCat = cursor.getString(2)
                        val newCat = ClipClassifier.classify(content).id
                        if (newCat != oldCat) {
                            val cv = ContentValues().apply { put(COL_CATEGORY, newCat) }
                            db.update(TABLE_CLIPS, cv, "$COL_ID = ?", arrayOf(id.toString()))
                            updated++
                        }
                    }
                }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return updated
    }

    private fun Cursor.toClipItem(): ClipItem = ClipItem(
        id = getLong(0),
        content = getString(1),
        category = ClipCategory.fromId(getString(2)),
        pinned = getInt(3) == 1,
        createdAt = getLong(4),
        updatedAt = getLong(5)
    )

    companion object {
        private const val DB_NAME = "cliproid.db"
        private const val DB_VERSION = 1

        private const val TABLE_CLIPS = "clips"
        private const val COL_ID = "id"
        private const val COL_CONTENT = "content"
        private const val COL_HASH = "content_hash"
        private const val COL_CATEGORY = "category"
        private const val COL_PINNED = "pinned"
        private const val COL_CREATED_AT = "created_at"
        private const val COL_UPDATED_AT = "updated_at"

        private val PROJECTION = arrayOf(
            COL_ID, COL_CONTENT, COL_CATEGORY, COL_PINNED, COL_CREATED_AT, COL_UPDATED_AT
        )

        @Volatile
        private var instance: ClipDatabase? = null

        fun getInstance(context: Context): ClipDatabase {
            return instance ?: synchronized(this) {
                instance ?: ClipDatabase(context).also { instance = it }
            }
        }

        fun sha256(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            val sb = StringBuilder(digest.size * 2)
            for (b in digest) {
                sb.append(Character.forDigit((b.toInt() shr 4) and 0xF, 16))
                sb.append(Character.forDigit(b.toInt() and 0xF, 16))
            }
            return sb.toString()
        }
    }
}
