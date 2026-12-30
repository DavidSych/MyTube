package dev.mytube.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import dev.mytube.data.YouTubeAccount

/**
 * Google's own sign-in page. MyTube never sees your password: once Google sends you back to
 * YouTube, MyTube keeps the YouTube cookies the page received.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SignInScreen(onDone: () -> Unit, onCancel: () -> Unit) {
    var loading by remember { mutableStateOf(true) }
    var finished by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(MT.Background).statusBarsPadding().imePadding()) {
        Row(
            Modifier.fillMaxWidth().height(56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TopIcon(Icons.Filled.Close, "Cancel", onCancel)
            Text("Sign in to YouTube", color = MT.Text, fontSize = 18.sp, fontWeight = FontWeight.Medium)
        }
        Box(Modifier.fillMaxWidth().height(2.dp)) {
            if (loading) {
                LinearProgressIndicator(color = MT.Red, trackColor = MT.Surface, modifier = Modifier.fillMaxSize())
            }
        }
        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.userAgentString = YouTubeAccount.SIGN_IN_USER_AGENT
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webViewClient = object : WebViewClient() {
                        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                            loading = true
                        }

                        override fun onPageFinished(view: WebView, url: String?) {
                            loading = false
                            val host = url?.toUri()?.host.orEmpty()
                            // Back on YouTube with a signed-in session: done
                            if (!finished && host.endsWith("youtube.com") && YouTubeAccount.hasLoginCookies()) {
                                finished = true
                                YouTubeAccount.onSignInFinished()
                                onDone()
                            }
                        }
                    }
                    loadUrl(YouTubeAccount.SIGN_IN_URL)
                }
            },
            onRelease = { it.destroy() },
            modifier = Modifier.fillMaxWidth().weight(1f),
        )
    }
}
