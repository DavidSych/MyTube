package dev.mytube

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Rational
import androidx.activity.compose.LocalActivity
import androidx.activity.viewModels
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.core.content.ContextCompat
import androidx.core.util.Consumer
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import dev.mytube.player.PlaybackService
import dev.mytube.player.PlayerHolder
import kotlinx.coroutines.launch
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Subscriptions
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import dev.mytube.ui.HomeScreen
import dev.mytube.ui.MT
import dev.mytube.ui.MyTubeTheme
import dev.mytube.ui.SearchScreen
import dev.mytube.ui.ShortsScreen
import dev.mytube.ui.SignInScreen
import dev.mytube.ui.SubscriptionsScreen
import dev.mytube.ui.YouScreen
import dev.mytube.ui.PanelState
import dev.mytube.ui.PlayerController
import dev.mytube.ui.WatchPanel
import dev.mytube.data.VideoItem
import dev.mytube.data.YouTubeAccount

class MainActivity : ComponentActivity() {
    /** The app's one player; the same instance the screens get from viewModel(). */
    private val player: PlayerController by viewModels()
    private var mediaController: ListenableFuture<MediaController>? = null

    /** Play/pause button inside the picture-in-picture window. */
    private val pipReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == ACTION_PIP_PLAY_PAUSE) player.togglePlay()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        val shared = if (savedInstanceState == null) sharedYouTubeUrl(intent) else null

        // Connect to the background service that shows the media notification
        mediaController = MediaController.Builder(
            this, SessionToken(this, ComponentName(this, PlaybackService::class.java)),
        ).buildAsync()
        // Removing the notification closes the app
        PlayerHolder.onExitRequested = { finishAndRemoveTask() }

        ContextCompat.registerReceiver(
            this, pipReceiver, IntentFilter(ACTION_PIP_PLAY_PAUSE), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        // Keep Android's picture-in-picture settings in step with the player:
        // leaving the app while a video plays shrinks it into a floating window
        lifecycleScope.launch {
            snapshotFlow { player.isPlaying to (player.panel != PanelState.Hidden) }
                .collect { (playing, open) -> updatePip(playing, open) }
        }

        setContent {
            MyTubeTheme { MyTubeNav(player, startUrl = shared, inPip = rememberIsInPip()) }
        }
    }

    override fun onDestroy() {
        unregisterReceiver(pipReceiver)
        mediaController?.let { MediaController.releaseFuture(it) }
        PlayerHolder.onExitRequested = null
        super.onDestroy()
    }

    /** Tapping the notification or sharing a link brings back this same screen. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        sharedYouTubeUrl(intent)?.let { player.open(it) }
    }

    // Nothing shows the video while the app is in the background (and not picture-in-picture):
    // play just the sound, which saves data and battery. The picture comes back on return.
    override fun onStart() {
        super.onStart()
        setVideoEnabled(true)
    }

    override fun onStop() {
        super.onStop()
        if (!isInPictureInPictureMode) setVideoEnabled(false)
    }

    private fun setVideoEnabled(enabled: Boolean) {
        runCatching {
            val p = player.player
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !enabled)
                .build()
        }
    }

    /** Android 11 and older: switch to picture-in-picture by hand when you press Home. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && canPip() &&
            player.isPlaying && player.panel != PanelState.Hidden
        ) {
            runCatching { enterPictureInPictureMode(pipParams(playing = true, open = true)) }
        }
    }

    private fun canPip() = packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    private fun updatePip(playing: Boolean, open: Boolean) {
        if (!canPip()) return
        runCatching { setPictureInPictureParams(pipParams(playing, open)) }
    }

    private fun pipParams(playing: Boolean, open: Boolean): PictureInPictureParams {
        val label = if (playing) "Pause" else "Play"
        val action = RemoteAction(
            Icon.createWithResource(this, if (playing) R.drawable.ic_pip_pause else R.drawable.ic_pip_play),
            label,
            label,
            PendingIntent.getBroadcast(
                this, 0, Intent(ACTION_PIP_PLAY_PAUSE).setPackage(packageName), PendingIntent.FLAG_IMMUTABLE,
            ),
        )
        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(16, 9))
            .setActions(listOf(action))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(playing && open) // only while a video is playing
            builder.setSeamlessResizeEnabled(true)
        }
        return builder.build()
    }

    /** Pulls a YouTube link out of text shared from another app. */
    private fun sharedYouTubeUrl(intent: Intent?): String? {
        if (intent?.action != Intent.ACTION_SEND) return null
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return null
        return Regex("""https?://\S*youtu\S*""").find(text)?.value
    }

    companion object {
        private const val ACTION_PIP_PLAY_PAUSE = "dev.mytube.PIP_PLAY_PAUSE"
    }
}

/** True while the app is shrunk into Android's picture-in-picture window. */
@Composable
private fun rememberIsInPip(): Boolean {
    val activity = LocalActivity.current as? ComponentActivity ?: return false
    var inPip by remember { mutableStateOf(activity.isInPictureInPictureMode) }
    DisposableEffect(activity) {
        val listener = Consumer<PictureInPictureModeChangedInfo> { inPip = it.isInPictureInPictureMode }
        activity.addOnPictureInPictureModeChangedListener(listener)
        onDispose { activity.removeOnPictureInPictureModeChangedListener(listener) }
    }
    return inPip
}

private object Routes {
    const val HOME = "home"
    const val SEARCH = "search"
    const val SHORTS = "shorts"
    const val SUBSCRIPTIONS = "subscriptions"
    const val YOU = "you"
    const val SIGN_IN = "signin"
    val TABS = setOf(HOME, SHORTS, SUBSCRIPTIONS, YOU)
}

/** Divider + tab row, without the system navigation bar under it. */
private val BottomBarHeight = 52.5.dp

@Composable
private fun MyTubeNav(player: PlayerController, startUrl: String?, inPip: Boolean) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val showTabs = route in Routes.TABS

    val openItem: (VideoItem) -> Unit = { player.open(it.url, it) }
    val openUrl: (String) -> Unit = { player.open(it) }
    val goTab: (String) -> Unit = { target ->
        // Switching to another tab closes the floating mini video, as if dropped on ✕
        if (target != route) player.close()
        nav.navigate(target) {
            popUpTo(Routes.HOME) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    // Google's sign-in page; a playing video shrinks to the mini-player first
    val signIn: () -> Unit = {
        player.minimize()
        if (route != Routes.SIGN_IN) nav.navigate(Routes.SIGN_IN)
    }
    // e.g. tapping Subscribe while signed out
    val signInRequests = YouTubeAccount.signInRequests
    var handledRequests by rememberSaveable { mutableIntStateOf(signInRequests) }
    LaunchedEffect(signInRequests) {
        if (signInRequests > handledRequests) {
            handledRequests = signInRequests
            signIn()
        }
    }

    LaunchedEffect(startUrl) { startUrl?.let(openUrl) }

    Box(Modifier.fillMaxSize().background(MT.Background)) {
        Column(Modifier.fillMaxSize()) {
            NavHost(
                navController = nav,
                startDestination = Routes.HOME,
                modifier = Modifier.weight(1f),
                enterTransition = { fadeIn(tween(150)) },
                exitTransition = { fadeOut(tween(150)) },
            ) {
                composable(Routes.HOME) {
                    HomeScreen(
                        onOpen = openItem,
                        onSearch = { nav.navigate(Routes.SEARCH) },
                        onSignIn = signIn,
                    )
                }
                composable(Routes.SEARCH) {
                    SearchScreen(onOpen = openItem, onBack = { nav.popBackStack() })
                }
                composable(Routes.SHORTS) { ShortsScreen(onEnter = { player.player.pause() }) }
                composable(Routes.SUBSCRIPTIONS) {
                    SubscriptionsScreen(
                        onOpen = openItem,
                        onSearch = { nav.navigate(Routes.SEARCH) },
                        onSignIn = signIn,
                    )
                }
                composable(Routes.YOU) {
                    YouScreen(onOpen = openItem, onSignIn = signIn)
                }
                composable(Routes.SIGN_IN) {
                    SignInScreen(onDone = { nav.popBackStack() }, onCancel = { nav.popBackStack() })
                }
            }
            if (showTabs) BottomBar(route, goTab)
        }
        WatchPanel(
            controller = player,
            bottomBarHeight = if (showTabs) BottomBarHeight else 0.dp,
            inPip = inPip,
            onOpen = openItem,
        )
    }
}

@Composable
private fun BottomBar(route: String?, go: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().background(MT.Background).navigationBarsPadding()) {
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(MT.Divider))
        Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically) {
            val home = route == Routes.HOME
            NavItem(if (home) Icons.Filled.Home else Icons.Outlined.Home, "Home", home) { go(Routes.HOME) }
            NavItem(Icons.Outlined.Bolt, "Shorts", route == Routes.SHORTS) { go(Routes.SHORTS) }
            val subs = route == Routes.SUBSCRIPTIONS
            NavItem(if (subs) Icons.Filled.Subscriptions else Icons.Outlined.Subscriptions, "Subscriptions", subs) {
                go(Routes.SUBSCRIPTIONS)
            }
            val you = route == Routes.YOU
            NavItem(if (you) Icons.Filled.VideoLibrary else Icons.Outlined.VideoLibrary, "You", you) { go(Routes.YOU) }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.NavItem(
    icon: ImageVector,
    label: String,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    Column(
        Modifier.weight(1f).clickable(onClick = onClick).padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, label, tint = MT.Text, modifier = Modifier.size(24.dp))
        Text(label, color = if (selected) MT.Text else MT.Text.copy(alpha = 0.85f), fontSize = 10.sp)
    }
}
