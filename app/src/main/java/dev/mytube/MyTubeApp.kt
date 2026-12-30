package dev.mytube

import android.app.Application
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
    }
}
