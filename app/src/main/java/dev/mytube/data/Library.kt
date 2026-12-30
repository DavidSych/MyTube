package dev.mytube.data

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class Subscription(val channelUrl: String, val name: String)

data class WatchEntry(
    val videoUrl: String,
    val title: String,
    val channelUrl: String?,
    val channelName: String,
    val watchedAt: Long,
)

/** Turns the many shapes of YouTube links into one canonical form, so things match up. */
object Ids {
    private val CHANNEL_ID = Regex("UC[\\w-]{22}")
    private val VIDEO_ID = Regex("(?:[?&]v=|youtu\\.be/|/shorts/|/live/|/embed/)([\\w-]{11})")

    fun isChannelId(s: String) = CHANNEL_ID.matches(s)

    fun channelUrl(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        CHANNEL_ID.find(raw)?.let { return "https://www.youtube.com/channel/${it.value}" }
        return raw.trim().replace("http://", "https://")
    }

    fun videoId(raw: String?): String? = raw?.let { VIDEO_ID.find(it)?.groupValues?.get(1) }

    fun videoUrl(raw: String?): String? = videoId(raw)?.let { "https://www.youtube.com/watch?v=$it" }

    fun thumbnail(videoUrl: String?): String? =
        videoId(videoUrl)?.let { "https://i.ytimg.com/vi/$it/mqdefault.jpg" }
}

/**
 * Kept on the phone: a copy of your YouTube subscriptions (for Subscribe buttons, the channel row
 * and Shorts picks), what you've watched in MyTube (so Shorts skip it), and channel pictures.
 * Compose state, so screens update by themselves. Cleared when you sign out.
 */
object Library {
    private const val TAG = "Library"
    private const val MAX_HISTORY = 3000

    private lateinit var file: File
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val disk = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private var saveJob: Job? = null

    var subscriptions by mutableStateOf<List<Subscription>>(emptyList()); private set
    /** Newest first. */
    var history by mutableStateOf<List<WatchEntry>>(emptyList()); private set
    private val avatars = mutableStateMapOf<String, String>()

    /** Goes up when the subscription list is replaced or cleared. */
    var version by mutableIntStateOf(0); private set

    fun init(context: Context) {
        file = File(context.filesDir, "library.json")
        load()
    }

    // ---- subscriptions ----

    fun isSubscribed(channelUrl: String?): Boolean {
        val key = Ids.channelUrl(channelUrl) ?: return false
        return subscriptions.any { it.channelUrl == key }
    }

    fun toggleSubscription(channelUrl: String?, name: String) {
        // Subscriptions live in your YouTube account: signed out, offer to sign in instead
        if (!YouTubeAccount.signedIn) {
            YouTubeAccount.requestSignIn()
            return
        }
        val key = Ids.channelUrl(channelUrl) ?: return
        val subscribe = !isSubscribed(key)
        subscriptions = if (subscribe) {
            listOf(Subscription(key, name)) + subscriptions
        } else {
            subscriptions.filterNot { it.channelUrl == key }
        }
        save()
        YouTubeAccount.setSubscribed(key, subscribe) // also on YouTube, when signed in
    }

    // ---- history ----

    fun recordWatch(videoUrl: String, title: String, channelUrl: String?, channelName: String) {
        val url = Ids.videoUrl(videoUrl) ?: return
        val entry = WatchEntry(url, title, Ids.channelUrl(channelUrl), channelName, System.currentTimeMillis())
        history = (listOf(entry) + history.filterNot { it.videoUrl == url }).take(MAX_HISTORY)
        save()
    }

    private var watchedCache: Pair<List<WatchEntry>, Set<String>>? = null

    /** Video ids you've watched, to keep them out of recommendations. */
    fun watchedIds(): Set<String> {
        val h = history
        watchedCache?.let { (list, ids) -> if (list === h) return ids }
        val ids = h.mapNotNull { Ids.videoId(it.videoUrl) }.toHashSet()
        watchedCache = h to ids
        return ids
    }

    // ---- channel pictures ----

    fun avatar(channelUrl: String?): String? = Ids.channelUrl(channelUrl)?.let { avatars[it] }

    /** Safe to call from any thread. */
    fun rememberAvatar(channelUrl: String?, avatar: String?) {
        val key = Ids.channelUrl(channelUrl) ?: return
        if (avatar.isNullOrBlank()) return
        main.launch {
            if (avatars[key] != avatar) {
                avatars[key] = avatar
                save()
            }
        }
    }

    // ---- syncing with YouTube ----

    /** Replaces the subscription list with the one from your YouTube account. */
    fun replaceSubscriptions(subs: List<Subscription>) {
        subscriptions = subs.distinctBy { it.channelUrl }
        version++
        save(immediately = true)
    }

    /** On sign-out: forget everything that belonged to the account. */
    fun clearAll() {
        subscriptions = emptyList()
        history = emptyList()
        version++
        save(immediately = true)
    }

    // ---- storage ----

    private fun save(immediately: Boolean = false) {
        saveJob?.cancel()
        saveJob = disk.launch {
            if (!immediately) delay(500) // group bursts of small changes into one write
            writeNow()
        }
    }

    private fun writeNow() {
        val json = JSONObject()
        json.put("subscriptions", JSONArray().apply {
            subscriptions.forEach { put(JSONObject().put("u", it.channelUrl).put("n", it.name)) }
        })
        json.put("history", JSONArray().apply {
            history.forEach {
                put(
                    JSONObject()
                        .put("u", it.videoUrl)
                        .put("t", it.title)
                        .put("c", it.channelUrl ?: "")
                        .put("cn", it.channelName)
                        .put("at", it.watchedAt),
                )
            }
        })
        json.put("avatars", JSONObject(avatars.toMap()))
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(json.toString())
        tmp.renameTo(file)
    }

    private fun load() {
        if (!file.exists()) return
        try {
            val json = JSONObject(file.readText())
            val subs = json.optJSONArray("subscriptions") ?: JSONArray()
            subscriptions = (0 until subs.length()).map {
                val o = subs.getJSONObject(it)
                Subscription(o.getString("u"), o.optString("n"))
            }
            val hist = json.optJSONArray("history") ?: JSONArray()
            history = (0 until hist.length()).map {
                val o = hist.getJSONObject(it)
                WatchEntry(
                    videoUrl = o.getString("u"),
                    title = o.optString("t"),
                    channelUrl = o.optString("c").ifEmpty { null },
                    channelName = o.optString("cn"),
                    watchedAt = o.optLong("at"),
                )
            }
            json.optJSONObject("avatars")?.let { a ->
                a.keys().forEach { k -> avatars[k] = a.getString(k) }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Couldn't read saved library", e)
        }
    }
}
