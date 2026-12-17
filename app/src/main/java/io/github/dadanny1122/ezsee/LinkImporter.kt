package io.github.dadanny1122.ezsee

import android.content.Context
import android.net.Uri
import android.util.JsonReader
import android.util.JsonToken
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.StringReader
import java.time.OffsetDateTime
import java.util.zip.ZipInputStream

/**
 * 從使用者自己選的檔案匯入對話清單（全部在手機上處理，不上傳任何地方）：
 * - claude.ai「設定 → 隱私 → 匯出資料」寄來的 zip（或裡面的 conversations.json / projects.json）
 * - 本小工具「匯出清單」的備份檔（widget-links-v1）
 * - 其他任何文字／HTML／JSON 檔（例如 Google Takeout、書籤、筆記）：
 *   掃出裡面的 claude.ai/chat、claude.ai/project、gemini.google.com/app 網址
 */
object LinkImporter {

    private const val MAX_TEXT = 20 * 1024 * 1024 // 一般文字檔最多讀 20 MB

    data class Result(val links: List<ClaudePin>, val source: String)

    fun import(context: Context, uri: Uri): Result {
        val input = context.contentResolver.openInputStream(uri) ?: error("打不開這個檔案")
        BufferedInputStream(input).use { stream ->
            stream.mark(4)
            val head = ByteArray(2)
            val n = stream.read(head)
            stream.reset()
            return if (n == 2 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) {
                fromZip(stream)
            } else {
                fromText(readText(stream), "檔案")
            }
        }
    }

    private fun fromZip(stream: InputStream): Result {
        val out = LinkedHashMap<String, ClaudePin>()
        var source = "zip"
        ZipInputStream(stream).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                val name = e.name.substringAfterLast('/').lowercase()
                when {
                    e.isDirectory -> {}
                    name == "conversations.json" -> {
                        source = "Claude 匯出資料"
                        claudeArray(InputStreamReader(zip, Charsets.UTF_8), "chat").forEach { out.putIfAbsent(it.url, it) }
                    }
                    name == "projects.json" -> {
                        claudeArray(InputStreamReader(zip, Charsets.UTF_8), "project").forEach { out.putIfAbsent(it.url, it) }
                    }
                    name.endsWith(".json") || name.endsWith(".html") || name.endsWith(".htm") || name.endsWith(".txt") ->
                        fromText(readText(zip), source).links.forEach { out.putIfAbsent(it.url, it) }
                }
            }
        }
        return Result(out.values.toList(), source)
    }

    private fun fromText(text: String, fallbackSource: String): Result {
        val trimmed = text.trimStart()
        // 1) 本小工具匯出的備份
        if (trimmed.startsWith("{") && text.contains("widget-links-v1")) {
            val arr = JSONObject(text).getJSONArray("links")
            val list = List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                ClaudePin(o.getString("title"), o.getString("url"), o.optBoolean("pinned"), o.optLong("lastOpened"))
            }.filter { OfficialApps.linkKind(it.url) != null }
            return Result(list, "清單備份")
        }
        // 2) 單獨的 Claude conversations.json / projects.json
        if (trimmed.startsWith("[") && text.contains("\"uuid\"")) {
            val type = if (text.contains("\"chat_messages\"")) "chat" else "project"
            val list = runCatching { claudeArray(StringReader(text), type) }.getOrDefault(emptyList())
            if (list.isNotEmpty()) return Result(list, "Claude 匯出資料")
        }
        // 3) 其他：直接掃網址（Takeout 的 JSON 有 "title" + "titleUrl" 時順便取標題）
        return Result(scanLinks(text), fallbackSource)
    }

    /** 用串流讀 Claude 匯出的陣列，只取 uuid／name／updated_at，跳過龐大的訊息內容。 */
    private fun claudeArray(reader: java.io.Reader, type: String): List<ClaudePin> {
        val out = mutableListOf<ClaudePin>()
        val r = JsonReader(reader)
        r.beginArray()
        while (r.hasNext()) {
            var uuid: String? = null
            var name = ""
            var time = 0L
            r.beginObject()
            while (r.hasNext()) {
                when (r.nextName()) {
                    "uuid" -> uuid = r.nextString()
                    "name" -> name = if (r.peek() == JsonToken.NULL) { r.nextNull(); "" } else r.nextString()
                    "updated_at" -> time = maxOf(time, parseTime(r))
                    "created_at" -> time = maxOf(time, parseTime(r))
                    else -> r.skipValue()
                }
            }
            r.endObject()
            if (uuid != null) {
                val title = name.trim().ifEmpty { if (type == "project") "未命名專案" else "未命名對話" }
                out += ClaudePin(title, "https://claude.ai/$type/$uuid", false, time)
            }
        }
        r.endArray()
        return out
    }

    private fun parseTime(r: JsonReader): Long {
        if (r.peek() == JsonToken.NULL) { r.nextNull(); return 0L }
        val s = r.nextString()
        return runCatching { OffsetDateTime.parse(s).toInstant().toEpochMilli() }.getOrDefault(0L)
    }

    private val LINK = Regex("""https://(?:claude\.ai/(?:chat|project)/[A-Za-z0-9-]+|gemini\.google\.com/(?:u/\d+/)?app/[A-Za-z0-9]+)""")
    private val TITLED = Regex(""""title"\s*:\s*"((?:[^"\\]|\\.)*)"\s*,\s*"titleUrl"\s*:\s*"([^"]+)"""")

    private fun scanLinks(text: String): List<ClaudePin> {
        val titles = HashMap<String, String>()
        TITLED.findAll(text).forEach { m ->
            LINK.find(m.groupValues[2])?.let { titles.putIfAbsent(it.value, m.groupValues[1].replace("\\\"", "\"")) }
        }
        val out = LinkedHashMap<String, ClaudePin>()
        LINK.findAll(text).forEach { m ->
            val url = m.value
            if (url in out) return@forEach
            val id = url.substringAfterLast('/').take(8)
            val title = titles[url] ?: when (OfficialApps.linkKind(url)) {
                OfficialApps.LinkKind.GEMINI -> "Gemini 對話 $id"
                else -> if (url.contains("/project/")) "Claude 專案 $id" else "Claude 對話 $id"
            }
            // 越前面出現的排越上面
            out[url] = ClaudePin(title, url, false, 0L)
        }
        val n = out.size
        return out.values.mapIndexed { i, p -> p.copy(lastOpened = (n - i).toLong()) }
    }

    private fun readText(stream: InputStream): String {
        val buf = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(64 * 1024)
        while (buf.size() < MAX_TEXT) {
            val n = stream.read(chunk)
            if (n < 0) break
            buf.write(chunk, 0, n)
        }
        return buf.toString(Charsets.UTF_8.name())
    }

    /** 把目前清單存成備份檔內容（可以傳給朋友當範例，或換手機時再匯入）。 */
    fun exportJson(pins: List<ClaudePin>): String {
        val arr = org.json.JSONArray()
        pins.forEach {
            arr.put(JSONObject().put("title", it.title).put("url", it.url)
                .put("pinned", it.pinned).put("lastOpened", it.lastOpened))
        }
        return JSONObject().put("format", "widget-links-v1").put("links", arr).toString(1)
    }
}
