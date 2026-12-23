package com.cliproid.app.export

import android.content.Context
import com.cliproid.app.data.ClipCategory
import com.cliproid.app.data.ClipDatabase
import com.cliproid.app.data.ClipItem
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ClipExporter {

    enum class Format(val ext: String, val mime: String, val label: String) {
        TXT("txt", "text/plain", "ملف نصي (TXT)"),
        CSV("csv", "text/csv", "جدول إكسيل (CSV)"),
        JSON("json", "application/json", "نسخة احتياطية كاملة (JSON)")
    }

    private fun dateFormatter() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
    private fun fileDateFormatter() = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US)

    fun suggestedFileName(category: ClipCategory, format: Format): String {
        val catPart = if (category == ClipCategory.ALL) "all" else category.id.lowercase(Locale.ROOT)
        return "cliproid_${catPart}_${fileDateFormatter().format(Date())}.${format.ext}"
    }

    fun exportToCacheFile(
        context: Context,
        db: ClipDatabase,
        category: ClipCategory,
        format: Format
    ): Pair<File, Int> {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        // Clean old temporary export files to keep storage tidy
        dir.listFiles()?.forEach { it.delete() }

        val outFile = File(dir, suggestedFileName(category, format))
        val count = FileOutputStream(outFile).use { os ->
            exportToStream(db, category, format, os)
        }
        return outFile to count
    }

    fun exportToStream(
        db: ClipDatabase,
        category: ClipCategory,
        format: Format,
        outputStream: OutputStream
    ): Int {
        val writer = BufferedWriter(OutputStreamWriter(outputStream, Charsets.UTF_8), 16 * 1024)
        val df = dateFormatter()
        var count = 0

        when (format) {
            Format.TXT -> {
                writer.write("Cliproid Export (${category.label}) - ${df.format(Date())}\n")
                writer.write("========================================\n\n")
                count = db.forEachClip(category) { item ->
                    val pinMark = if (item.pinned) " [مثبت]" else ""
                    writer.write("[${item.category.label}]$pinMark | ${df.format(Date(item.updatedAt))}\n")
                    writer.write(item.content)
                    writer.write("\n----------------------------------------\n")
                }
            }

            Format.CSV -> {
                // UTF-8 BOM so Microsoft Excel renders Arabic properly
                writer.write("\uFEFF")
                writer.write("id,category,pinned,created_at,updated_at,content\n")
                count = db.forEachClip(category) { item ->
                    writer.write(item.id.toString())
                    writer.write(",")
                    writer.write(csvEscape(item.category.label))
                    writer.write(",")
                    writer.write(if (item.pinned) "1" else "0")
                    writer.write(",")
                    writer.write(csvEscape(df.format(Date(item.createdAt))))
                    writer.write(",")
                    writer.write(csvEscape(df.format(Date(item.updatedAt))))
                    writer.write(",")
                    writer.write(csvEscape(item.content))
                    writer.write("\n")
                }
            }

            Format.JSON -> {
                writer.write("{\n  \"app\": \"Cliproid\",\n  \"exportedAt\": ${System.currentTimeMillis()},\n  \"category\": \"${category.id}\",\n  \"items\": [\n")
                var first = true
                count = db.forEachClip(category) { item ->
                    if (!first) writer.write(",\n")
                    first = false
                    val obj = JSONObject().apply {
                        put("id", item.id)
                        put("category", item.category.id)
                        put("pinned", item.pinned)
                        put("createdAt", item.createdAt)
                        put("updatedAt", item.updatedAt)
                        put("content", item.content)
                    }
                    writer.write("    ")
                    writer.write(obj.toString())
                }
                writer.write("\n  ]\n}\n")
            }
        }

        writer.flush()
        return count
    }

    fun parseJsonBackup(inputStream: InputStream): List<ClipItem> {
        val raw = inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val array = if (raw.trimStart().startsWith("[")) {
            JSONArray(raw)
        } else {
            JSONObject(raw).getJSONArray("items")
        }

        val now = System.currentTimeMillis()
        val items = ArrayList<ClipItem>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val content = obj.optString("content", "").trim()
            if (content.isEmpty()) continue
            val created = obj.optLong("createdAt", now)
            val updated = obj.optLong("updatedAt", created)
            val pinned = obj.optBoolean("pinned", false)
            val cat = ClipCategory.fromId(obj.optString("category", ""))
            items.add(
                ClipItem(
                    id = 0L,
                    content = content,
                    category = cat,
                    pinned = pinned,
                    createdAt = created,
                    updatedAt = updated
                )
            )
        }
        return items
    }

    private fun csvEscape(value: String): String {
        val escaped = value.replace("\"", "\"\"")
        return "\"$escaped\""
    }
}
