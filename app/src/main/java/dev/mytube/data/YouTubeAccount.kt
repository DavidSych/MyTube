package dev.mytube.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamInfoItemExtractor
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamInfoItemLockupExtractor
import org.schabi.newpipe.extractor.stream.StreamInfoItemsCollector
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Optional sign-in to your YouTube account. When signed in:
 * - Home "For you" and the Subscriptions tab come straight from YouTube (ads left out)
 * - videos you watch in MyTube are added to your YouTube history, so its recommendations learn
 * - Subscribe / Unsubscribe in MyTube also changes your YouTube subscriptions
 *
 * The sign-in itself happens on Google's own page in a WebView ([dev.mytube.ui.SignInScreen]);
 * MyTube keeps the resulting YouTube cookies (in the WebView's cookie store, on this phone only)
 * and signs its requests with them, the way youtube.com does in a browser.
 */
object YouTubeAccount {
    private const val TAG = "YouTubeAccount"
    private const val ORIGIN = "https://www.youtube.com"
    private const val API = "https://www.youtube.com/youtubei/v1/"
    private const val CPN_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    /** Google's sign-in page, returning to YouTube afterwards. */
    const val SIGN_IN_URL = "https://accounts.google.com/ServiceLogin?service=youtube&passive=true" +
        "&continue=https%3A%2F%2Fwww.youtube.com%2Fsignin%3Faction_handle_signin%3Dtrue%26app%3Dm" +
        "%26next%3Dhttps%253A%252F%252Fm.youtube.com%252F"

    /** A normal mobile Chrome identity: Google refuses sign-ins from pages that look like an app's WebView. */
    const val SIGN_IN_USER_AGENT = "Mozilla/5.0 (Linux; Android 16; Pixel 10) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/143.0.0.0 Mobile Safari/537.36"

    private lateinit var prefs: SharedPreferences
    private val http = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    var signedIn by mutableStateOf(false); private set
    var accountName by mutableStateOf<String?>(null); private set

    /** Goes up when something needs you signed in (e.g. Subscribe while signed out). */
    var signInRequests by mutableIntStateOf(0); private set

    fun init(context: Context) {
        prefs = context.getSharedPreferences("youtube_account", Context.MODE_PRIVATE)
        accountName = prefs.getString("name", null)
        signedIn = runCatching { hasLoginCookies() }.getOrDefault(false)
        if (signedIn) scope.launch { syncSubscriptions() } // catch up on changes made elsewhere
    }

    fun requestSignIn() { signInRequests++ }

    // ---- sign in / out ----

    private fun cookies(): String = CookieManager.getInstance().getCookie(ORIGIN).orEmpty()

    private fun cookie(name: String): String? = cookies().split(';')
        .map { it.trim() }
        .firstOrNull { it.startsWith("$name=") }
        ?.substringAfter('=')

    /** True once Google has handed YouTube the cookies of a signed-in account. */
    fun hasLoginCookies(): Boolean {
        val c = cookies()
        return c.contains("SAPISID=") || c.contains("__Secure-3PAPISID=")
    }

    /** Called by the sign-in page once it's back on YouTube. */
    fun onSignInFinished() {
        CookieManager.getInstance().flush()
        signedIn = hasLoginCookies()
        if (signedIn) {
            scope.launch { fetchAccountName() }
            scope.launch { syncSubscriptions() }
        }
    }

    fun signOut() {
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
        signedIn = false
        accountName = null
        prefs.edit().remove("name").apply()
        Library.clearAll()
    }

    private suspend fun fetchAccountName() {
        val json = runCatching { post("account/account_menu", JSONObject()) }.getOrNull() ?: return
        val name = findText(json, "accountName") ?: findText(json, "channelHandle")
        withContext(Dispatchers.Main) {
            accountName = name
            prefs.edit().putString("name", name).apply()
        }
    }

    // ---- feeds ----

    /** Your YouTube home page, as YouTube recommends it. */
    suspend fun homeFeed(): FeedPage = browse("FEwhat_to_watch")

    /** Newest uploads from your YouTube subscriptions. */
    suspend fun subscriptionsFeed(): FeedPage = browse("FEsubscriptions")

    /** Your YouTube watch history, newest first (Shorts left out). */
    suspend fun historyFeed(): FeedPage = browse("FEhistory").filterItems { !it.isShort }

    /**
     * Copies your YouTube subscription list into MyTube, from the "Subscriptions" section of
     * youtube.com's side menu (the guide), which lists every subscribed channel.
     */
    private suspend fun syncSubscriptions() {
        val json = runCatching { post("guide", JSONObject()) }
            .onFailure { Log.w(TAG, "Couldn't load YouTube subscriptions", it) }
            .getOrNull() ?: return
        val section = findObject(json, "guideSubscriptionsSectionRenderer") ?: return
        val entries = mutableListOf<JsonObject>()
        collect(section, "guideEntryRenderer", entries)
        val subs = entries.mapNotNull { entry ->
            val id = entry.getObject("navigationEndpoint").getObject("browseEndpoint").getString("browseId")
            if (id == null || !Ids.isChannelId(id)) return@mapNotNull null
            val url = Ids.channelUrl(id)!!
            val name = entry.getObject("formattedTitle").getString("simpleText")
                ?: findText(entry, "formattedTitle") ?: ""
            val picture = runCatching {
                val thumbs = entry.getObject("thumbnail").getArray("thumbnails")
                thumbs.getObject(thumbs.size - 1).getString("url")
            }.getOrNull()?.let { if (it.startsWith("//")) "https:$it" else it }
            Library.rememberAvatar(url, picture)
            Subscription(url, name)
        }
        if (subs.isEmpty()) return // keep what we have rather than wiping it on a parsing hiccup
        withContext(Dispatchers.Main) { Library.replaceSubscriptions(subs) }
    }

    private suspend fun browse(browseId: String): FeedPage = withContext(Dispatchers.IO) {
        page(post("browse", JSONObject().put("browseId", browseId)))
    }

    private fun page(json: JsonObject): FeedPage {
        val found = mutableListOf<Pair<String, JsonObject>>()
        var token: String? = null
        walk(json, found) { token = it }

        val parser = ServiceList.YouTube.getTimeAgoParser(NewPipe.getPreferredLocalization())
        val collector = StreamInfoItemsCollector(ServiceList.YouTube.serviceId)
        for ((kind, obj) in found) {
            runCatching {
                if (kind == "videoRenderer") {
                    collector.commit(YoutubeStreamInfoItemExtractor(obj, parser))
                } else if (obj.getString("contentType") == "LOCKUP_CONTENT_TYPE_VIDEO") {
                    collector.commit(YoutubeStreamInfoItemLockupExtractor(obj, parser))
                }
                Unit
            }
        }
        val items = collector.items.map { it.toVideoItem() }.distinctBy { it.url }

        val nextToken = token
        val next: (suspend () -> FeedPage)? = if (nextToken == null) {
            null
        } else {
            {
                withContext(Dispatchers.IO) {
                    page(post("browse", JSONObject().put("continuation", nextToken)))
                }
            }
        }
        return FeedPage(items, next)
    }

    /** Everything YouTube marks as an ad or promotion: never shown. */
    private val AD_KEYS = setOf(
        "adSlotRenderer", "inFeedAdLayoutRenderer", "adSlotAndLayoutMetadata",
        "promotedSparklesWebRenderer", "promotedVideoRenderer", "compactPromotedVideoRenderer",
        "searchPyvRenderer", "brandVideoSingletonRenderer", "brandVideoShelfRenderer",
        "statementBannerRenderer", "bannerPromoRenderer", "primetimePromoRenderer",
    )

    /** Collects every video entry in YouTube's answer, in order, plus the "load more" token. */
    private fun walk(node: Any?, out: MutableList<Pair<String, JsonObject>>, onToken: (String) -> Unit) {
        when (node) {
            is JsonObject -> for ((key, value) in node) {
                when {
                    key in AD_KEYS -> Unit
                    (key == "videoRenderer" || key == "lockupViewModel") && value is JsonObject ->
                        out += key to value
                    key == "continuationItemRenderer" && value is JsonObject ->
                        value.getObject("continuationEndpoint").getObject("continuationCommand")
                            .getString("token")?.let(onToken)
                    else -> walk(value, out, onToken)
                }
            }
            is JsonArray -> node.forEach { walk(it, out, onToken) }
        }
    }

    private fun findObject(node: Any?, key: String): JsonObject? {
        when (node) {
            is JsonObject -> {
                (node[key] as? JsonObject)?.let { return it }
                for (value in node.values) findObject(value, key)?.let { return it }
            }
            is JsonArray -> for (value in node) findObject(value, key)?.let { return it }
        }
        return null
    }

    private fun collect(node: Any?, key: String, out: MutableList<JsonObject>) {
        when (node) {
            is JsonObject -> for ((k, v) in node) {
                if (k == key && v is JsonObject) out += v else collect(v, key, out)
            }
            is JsonArray -> node.forEach { collect(it, key, out) }
        }
    }

    private fun findText(node: Any?, key: String): String? {
        when (node) {
            is JsonObject -> {
                node.getObject(key).let { o ->
                    o.getString("simpleText")?.let { return it }
                    runCatching { o.getArray("runs").getObject(0).getString("text") }.getOrNull()?.let { return it }
                }
                for (value in node.values) findText(value, key)?.let { return it }
            }
            is JsonArray -> for (value in node) findText(value, key)?.let { return it }
        }
        return null
    }

    // ---- history and subscriptions ----

    /** Adds a video to your YouTube watch history (what youtube.com reports when playback starts). */
    fun markWatched(videoUrl: String) {
        if (!signedIn) return
        val id = Ids.videoId(videoUrl) ?: return
        scope.launch {
            runCatching {
                val player = post("player", JSONObject().put("videoId", id))
                val base = player.getObject("playbackTracking").getObject("videostatsPlaybackUrl")
                    .getString("baseUrl") ?: return@runCatching
                val cpn = (1..16).map { CPN_CHARS.random() }.joinToString("")
                val url = base + (if ('?' in base) "&" else "?") + "ver=2&cpn=$cpn"
                http.newCall(
                    Request.Builder().url(url)
                        .header("User-Agent", DownloaderImpl.USER_AGENT)
                        .header("Cookie", cookies())
                        .build(),
                ).execute().close()
            }.onFailure { Log.w(TAG, "Couldn't add to YouTube history", it) }
        }
    }

    /** Mirrors a Subscribe / Unsubscribe tap to your YouTube account. */
    fun setSubscribed(channelUrl: String, subscribed: Boolean) {
        if (!signedIn) return
        val id = Regex("UC[\\w-]{22}").find(channelUrl)?.value ?: return
        scope.launch {
            runCatching {
                val endpoint = if (subscribed) "subscription/subscribe" else "subscription/unsubscribe"
                post(endpoint, JSONObject().put("channelIds", JSONArray().put(id)))
            }.onFailure { Log.w(TAG, "Couldn't update YouTube subscription", it) }
        }
    }

    // ---- requests ----

    private var clientVersion: String? = null

    private fun clientVersion(): String = clientVersion
        ?: (runCatching { YoutubeParsingHelper.getClientVersion() }.getOrNull() ?: "2.20261215.01.00")
            .also { clientVersion = it }

    /**
     * youtube.com proves a request comes from the signed-in browser with a hash of the time,
     * a session cookie and the site's address ("SAPISIDHASH"). MyTube does the same.
     */
    private fun authorization(): String? {
        val ts = System.currentTimeMillis() / 1000
        fun hash(secret: String) = MessageDigest.getInstance("SHA-1")
            .digest("$ts $secret $ORIGIN".toByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val parts = mutableListOf<String>()
        (cookie("SAPISID") ?: cookie("__Secure-3PAPISID"))?.let { parts += "SAPISIDHASH ${ts}_${hash(it)}" }
        cookie("__Secure-1PAPISID")?.let { parts += "SAPISID1PHASH ${ts}_${hash(it)}" }
        cookie("__Secure-3PAPISID")?.let { parts += "SAPISID3PHASH ${ts}_${hash(it)}" }
        return parts.joinToString(" ").ifEmpty { null }
    }

    /** A signed-in request to YouTube's own web API. Call off the main thread. */
    private fun post(endpoint: String, body: JSONObject): JsonObject {
        val auth = authorization() ?: throw IOException("Not signed in to YouTube")
        val localization = NewPipe.getPreferredLocalization()
        body.put(
            "context",
            JSONObject().put(
                "client",
                JSONObject()
                    .put("clientName", "WEB")
                    .put("clientVersion", clientVersion())
                    .put("hl", localization.languageCode)
                    .put("gl", NewPipe.getPreferredContentCountry().countryCode),
            ),
        )
        val request = Request.Builder()
            .url("$API$endpoint?prettyPrint=false")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .header("User-Agent", DownloaderImpl.USER_AGENT)
            .header("Cookie", cookies())
            .header("Authorization", auth)
            .header("Origin", ORIGIN)
            .header("X-Origin", ORIGIN)
            .header("Referer", "$ORIGIN/")
            .header("X-Goog-AuthUser", "0")
            .header("X-Youtube-Client-Name", "1")
            .header("X-Youtube-Client-Version", clientVersion())
            .build()
        http.newCall(request).execute().use { response ->
            if (response.code == 401 || response.code == 403) {
                throw IOException("Your YouTube sign-in has expired. Sign in again in the You tab.")
            }
            if (!response.isSuccessful) throw IOException("YouTube answered ${response.code}")
            return JsonParser.`object`().from(response.body.string())
        }
    }
}
