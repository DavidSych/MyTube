package dev.mytube

import android.app.Application
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager
import dev.mytube.data.DownloaderImpl
import dev.mytube.data.Library
import dev.mytube.data.YouTubeAccount
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import java.util.Locale

class MyTubeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Library.init(this)
        val locale = Locale.getDefault()
        NewPipe.init(
            DownloaderImpl.instance,
            Localization.fromLocale(locale),
            ContentCountry(locale.country.ifEmpty { "US" }),
        )
        YouTubeAccount.init(this)
        warmUpPlayerScript()
    }

    /**
     * Every YouTube video link carries a scrambled parameter that has to be unscrambled with code
     * from YouTube's player script (~1 MB download, then a slow first run). The library does that
     * lazily on the first video you open; doing it here, while you look at the feed, means the
     * first video starts as quickly as the rest. Results stay in memory until the app closes.
     */
    private fun warmUpPlayerScript() {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            delay(1500) // let the home feed's requests go first
            runCatching {
                YoutubeJavaScriptPlayerManager.getSignatureTimestamp(WARM_UP_VIDEO)
                // A dummy link with a scrambled parameter: runs the unscrambling code once
                YoutubeJavaScriptPlayerManager.getUrlWithThrottlingParameterDeobfuscated(
                    WARM_UP_VIDEO,
                    "https://rr1---sn-warmup.googlevideo.com/videoplayback?n=Qm3xW9aZkTr2pLs",
                )
            }.onFailure { Log.w("MyTubeApp", "Player script warm-up failed (will happen on first video)", it) }
        }
    }

    private companion object {
        const val WARM_UP_VIDEO = "dQw4w9WgXcQ"
    }
}
