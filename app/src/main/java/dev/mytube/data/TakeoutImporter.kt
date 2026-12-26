package dev.mytube.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.JsonReader
import android.util.JsonToken
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.parser.Parser
import java.io.BufferedInputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.Reader
import java.time.Instant
import java.util.zip.ZipInputStream

/**
 * Reads what Google Takeout exports for YouTube: the whole .zip, or the files inside it.
 * - subscriptions.csv  → your subscriptions
 * - watch-history.json or watch-history.html → what you've watched (ads are skipped)
 * Files are recognised by their contents, so translated file names work too.
 *
 * Everything is read as a stream, a piece at a time: a full watch history can be well over
 * 100 MB unpacked, far more than an app is allowed to hold in memory at once.
 */
object TakeoutImporter {
    private const val TAG = "TakeoutImporter"

    /** History files list newest first; MyTube keeps 3000, so stop reading after this many. */
    private const val MAX_HISTORY = 5000

    class Result(val subscriptions: List<Subscription>, val history: List<WatchEntry>) {
        val isEmpty get() = subscriptions.isEmpty() && history.isEmpty()
    }

    suspend fun import(context: Context, uris: List<Uri>): Result = withContext(Dispatchers.IO) {
        val subs = mutableListOf<Subscription>()
        val hist = mutableListOf<WatchEntry>()
        for (uri in uris) {
            val name = displayName(context, uri).lowercase()
            val input = context.contentResolver.openInputStream(uri) ?: continue
            BufferedInputStream(input, 64 * 1024).use { stream ->
                if (name.endsWith(".zip") || looksLikeZip(stream)) {
                    readZip(stream, subs, hist)
                } else {
                    readFile(name, stream, subs, hist)
                }
            }
        }
        Result(
            subs.distinctBy { it.channelUrl },
            hist.sortedByDescending { it.watchedAt }.distinctBy { it.videoUrl },
        )
    }

    private fun displayName(context: Context, uri: Uri): String =
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull() ?: uri.lastPathSegment.orEmpty()

    private fun looksLikeZip(stream: BufferedInputStream): Boolean {
        stream.mark(4)
        val sig = ByteArray(4)
        val n = stream.read(sig)
        stream.reset()
        return n == 4 && sig[0] == 'P'.code.toByte() && sig[1] == 'K'.code.toByte()
    }

    private fun readZip(input: InputStream, subs: MutableList<Subscription>, hist: MutableList<WatchEntry>) {
        val zip = ZipInputStream(input)
        // Parsers close their readers when done; this keeps them from closing the whole zip
        val entryStream = object : FilterInputStream(zip) {
            override fun close() {}
        }
        while (true) {
            val entry = zip.nextEntry ?: break
            if (!entry.isDirectory) readFile(entry.name.lowercase(), entryStream, subs, hist)
            // nextEntry skips whatever of this file wasn't read
        }
    }

    /** One file: a problem in it is logged and skipped, so the other files still import. */
    private fun readFile(name: String, input: InputStream, subs: MutableList<Subscription>, hist: MutableList<WatchEntry>) {
        try {
            when {
                name.endsWith(".csv") -> subs += parseSubscriptionsCsv(reader(input))
                name.endsWith(".json") -> if (hist.size < MAX_HISTORY) hist += parseHistoryJson(reader(input))
                name.endsWith(".html") -> if (hist.size < MAX_HISTORY) hist += parseHistoryHtml(reader(input))
            }
        } catch (e: Exception) {
            Log.w(TAG, "Skipped $name", e)
        }
    }

    private fun reader(input: InputStream): Reader = InputStreamReader(input, Charsets.UTF_8).buffered(64 * 1024)

    // ---- subscriptions.csv: "Channel Id,Channel Url,Channel Title" ----

    fun parseSubscriptionsCsv(reader: Reader): List<Subscription> {
        val subs = mutableListOf<Subscription>()
        var dataRows = 0
        reader.buffered().useLines { lines ->
            for (line in lines.drop(1)) { // header
                if (line.isBlank()) continue
                dataRows++
                val cols = splitCsvLine(line)
                val id = cols.getOrNull(0)?.trim().orEmpty()
                if (cols.size >= 3 && Ids.isChannelId(id)) {
                    subs += Subscription(Ids.channelUrl(id)!!, cols[2].trim())
                } else if (dataRows >= 5 && subs.size < dataRows / 2) {
                    return emptyList() // some other CSV (playlists, comments): stop reading it
                }
            }
        }
        return if (subs.size >= dataRows * 0.8) subs else emptyList()
    }

    private fun splitCsvLine(line: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                quoted && c == '"' && line.getOrNull(i + 1) == '"' -> { cur.append('"'); i++ }
                c == '"' -> quoted = !quoted
                c == ',' && !quoted -> { out += cur.toString(); cur.clear() }
                else -> cur.append(c)
            }
            i++
        }
        out += cur.toString()
        return out
    }

    // ---- watch-history.json ----

    fun parseHistoryJson(reader: Reader): List<WatchEntry> {
        val out = mutableListOf<WatchEntry>()
        val r = JsonReader(reader)
        if (r.peek() != JsonToken.BEGIN_ARRAY) return emptyList()
        r.beginArray()
        while (r.hasNext() && out.size < MAX_HISTORY) {
            if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); continue }
            var title = ""
            var url: String? = null
            var channelName = ""
            var channelUrl: String? = null
            var time = 0L
            var isAd = false
            r.beginObject()
            while (r.hasNext()) {
                when (r.nextName()) {
                    "title" -> title = r.nextString()
                    "titleUrl" -> url = r.nextString()
                    "time" -> time = runCatching { Instant.parse(r.nextString()).toEpochMilli() }.getOrDefault(0L)
                    "subtitles" -> readNamedLinks(r) { n, u -> channelName = n; channelUrl = u }
                    "details" -> readNamedLinks(r) { n, _ -> if (n.contains("Google Ads")) isAd = true }
                    else -> r.skipValue()
                }
            }
            r.endObject()
            val videoUrl = Ids.videoUrl(url) ?: continue // searches, removed videos
            if (isAd) continue
            out += WatchEntry(videoUrl, cleanTitle(title, url), Ids.channelUrl(channelUrl), channelName, time)
        }
        return out // stopping early is fine: the rest of the file is skipped
    }

    /** Reads an array of {"name": ..., "url": ...} objects. */
    private fun readNamedLinks(r: JsonReader, onItem: (String, String?) -> Unit) {
        if (r.peek() != JsonToken.BEGIN_ARRAY) { r.skipValue(); return }
        r.beginArray()
        while (r.hasNext()) {
            if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); continue }
            var name = ""
            var url: String? = null
            r.beginObject()
            while (r.hasNext()) {
                when (r.nextName()) {
                    "name" -> name = r.nextString()
                    "url" -> url = r.nextString()
                    else -> r.skipValue()
                }
            }
            r.endObject()
            onItem(name, url)
        }
        r.endArray()
    }

    // ---- watch-history.html (Takeout's default format) ----

    // One entry: <a href="…watch?v=…">Title</a><br><a href="…/channel/…">Channel</a>
    private val HTML_ENTRY = Regex(
        """<a href="([^"]*watch\?v=[^"]*)">([^<]*)</a>\s*<br\s*/?>\s*<a href="([^"]*(?:/channel/|/@)[^"]*)">([^<]*)</a>""",
    )
    private const val CHUNK = 64 * 1024
    private const val OVERLAP = 16 * 1024 // longer than any single entry

    /**
     * Scans the HTML a chunk at a time with a pattern, instead of building the whole page in
     * memory. Entries without a channel link (most ads) don't match; ones marked
     * "From Google Ads" are skipped too.
     */
    fun parseHistoryHtml(reader: Reader): List<WatchEntry> {
        val out = mutableListOf<WatchEntry>()
        val now = System.currentTimeMillis()
        val buf = StringBuilder()
        val chunk = CharArray(CHUNK)
        var eof = false
        while (!eof && out.size < MAX_HISTORY) {
            val n = reader.read(chunk)
            if (n < 0) eof = true else buf.appendRange(chunk, 0, n)

            var lastEnd = 0
            for (m in HTML_ENTRY.findAll(buf)) {
                val after = m.range.last + 1
                // Wait for more text if the ad marker that may follow could still be unread
                if (!eof && after + 1500 > buf.length) break
                lastEnd = after
                val tail = buf.substring(after, minOf(buf.length, after + 1500))
                val nextEntry = tail.indexOf("watch?v=").let { if (it < 0) tail.length else it }
                if (tail.substring(0, nextEntry).contains("Google Ads")) continue
                val url = Ids.videoUrl(m.groupValues[1]) ?: continue
                out += WatchEntry(
                    videoUrl = url,
                    title = Parser.unescapeEntities(m.groupValues[2], false),
                    channelUrl = Ids.channelUrl(m.groupValues[3]),
                    channelName = Parser.unescapeEntities(m.groupValues[4], false),
                    // The file lists newest first; dates are in your language, so use the order
                    watchedAt = now - out.size * 60_000L,
                )
                if (out.size >= MAX_HISTORY) break
            }
            // Drop what's been handled, keeping enough to finish an entry cut off at the end
            val keepFrom = maxOf(lastEnd, buf.length - OVERLAP).coerceAtLeast(0)
            buf.delete(0, keepFrom)
        }
        return out
    }

    private val TITLE_PREFIXES = listOf(
        "Watched ", "Zhlédnuto ", "Shlédnuto ", "Visto ", "Has visto ", "Regardé ",
        "Vous avez regardé ", "Angesehen: ", "Hai guardato ", "Assistiu a ", "Bekeken: ", "Obejrzano: ",
    )

    private fun cleanTitle(title: String, url: String?): String {
        var t = title
        TITLE_PREFIXES.firstOrNull { t.startsWith(it) }?.let { t = t.removePrefix(it) }
        return if (url != null && t.endsWith(url)) "" else t // removed videos only have the link
    }
}
