# MyTube

A private YouTube-style Android app with no ads. Built with Kotlin, Jetpack Compose,
Media3 (ExoPlayer) and [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor).

Ads never appear because the app fetches only the video and audio streams, never YouTube's ad
system.

> MyTube is a hobby project, not affiliated with or endorsed by YouTube or Google. Using
> third-party clients may be against YouTube's Terms of Service.

## First build (about 15 minutes, mostly downloads)

1. Install **Android Studio** (current stable version) from developer.android.com/studio.
   On Linux: unpack it and run `bin/studio.sh`.
2. **File → Open…** and pick this `MyTube` folder. Let Gradle sync finish (bottom status bar).
   If Studio offers to install a missing SDK platform (Android API 37), accept.
3. On your Pixel 10, enable developer mode: **Settings → About phone →** tap
   **Build number** 7 times. Then **Settings → System → Developer options →**
   turn on **USB debugging** (or **Wireless debugging**).
4. Plug the phone in, accept the "Allow USB debugging?" prompt, pick the phone in Studio's
   device dropdown and press the green **Run ▶** button.

The app stays installed after you unplug the phone.

## What works in v0.1

- Home feed with topic chips (trending music, gaming, live, podcasts, trailers, plus
  search-based topics), with infinite scroll and loading placeholders
- Search with live suggestions
- Watch page: up to 1080p video, title, channel, likes, expandable description,
  "up next" list, Share
- YouTube-style player: tap to show controls, double-tap a side to skip 10 s, red seek bar,
  rotate (or tap ⛶) for fullscreen
- Share a YouTube link from any app to MyTube to open it

## Mini-player and picture-in-picture (v0.4)

- Swipe a playing video down: it shrinks into a small floating video and keeps playing while
  you browse. Drag it anywhere (it snaps to the nearer side), tap it to open the full page,
  or drag it onto the ✕ that appears at the bottom to close it. Back on the watch page also
  shrinks it.
- Press Home while a video plays: it continues in Android's picture-in-picture window over
  other apps, with a play/pause button.
- Close that window, or lock the phone, and the sound keeps playing in the background, with a
  media notification (play/pause, skip). Pause, then swipe the notification away to stop the
  video and close MyTube. In the background only the sound is streamed, to save data.

Background playback is `player/PlaybackService.kt` (a Media3 MediaSessionService); the player
is shared through `player/PlayerHolder.kt`.

The one player lives in `ui/PlayerController.kt`; the watch page / floating video is
`WatchPanel` in `ui/WatchScreen.kt`; picture-in-picture is set up in `MainActivity.kt`.

## Shorts (v0.5)

Shorts are kept out of Home, Subscriptions, search and up next, and get their own tab: a
full-screen feed you swipe up through, one looping Short at a time. It shows the newest Shorts
from your channels mixed with popular ones (`Recommender.shorts()`, `ui/ShortsScreen.kt`).
A video counts as a Short when YouTube flags it, or when a channel feed links it as
`youtube.com/shorts/…`.

## Signing in to YouTube (v0.7)

You tab → "Sign in to YouTube" opens Google's own sign-in page. Once signed in:

- Home "For you" is your real YouTube home feed, and the Subscriptions tab is YouTube's
  subscriptions feed (ads and Shorts left out).
- Videos you watch in MyTube are added to your YouTube watch history, so YouTube's
  recommendations keep learning.
- Subscribe / Unsubscribe in MyTube also changes your YouTube subscriptions; your subscription
  list is copied from YouTube when you sign in and each time the app starts.
- The You tab shows your YouTube watch history.

Signed out, Home shows trending and topic feeds, Shorts shows popular Shorts, and anything
personal (Subscriptions, Subscribe buttons) asks you to sign in. Signing out also clears the
copied subscriptions from the phone.

MyTube keeps the YouTube cookies from that page (on the phone only) and signs its requests to
YouTube's web API with them, as a browser does (`data/YouTubeAccount.kt`). Using an account in an unofficial app is
against YouTube's terms, so there is some risk to the account.

## Faster taps

Loading starts as soon as a finger rests on a video (`prefetchOnPress` in `ui/Components.kt`);
the fetch is shared and kept for 5 minutes (`Repository.streamInfo`), so opening the video reuses
it. YouTube's player script is prepared at app start, and playback starts after 1 s of buffer.
The player uses OkHttp (shared with MyTube's other requests, `player/YouTubeDataSource.kt`), so
video and audio share one connection to YouTube's video server.

## Project layout

```
app/src/main/java/dev/mytube/
  MyTubeApp.kt           starts NewPipeExtractor
  MainActivity.kt        navigation + bottom bar
  data/                  YouTube fetching (search, trending, video info)
    Library.kt           copy of your subscriptions, what you watched here, channel pictures
    Recommender.kt       picks for the Shorts tab
    YouTubeAccount.kt    YouTube sign-in: home feed, subscriptions, history
  player/                turns YouTube streams into something ExoPlayer can play
  ui/                    screens and components (theme colours live in Theme.kt)
```

## When videos stop playing

YouTube changes things every few weeks. Most fixes are a version bump:

1. Check the latest tag at https://github.com/TeamNewPipe/NewPipeExtractor/releases
2. Change `NewPipeExtractor:v0.26.5` in `app/build.gradle.kts` to that tag, sync, run.

If that's not enough, see how the NewPipe app handles it
(`player/datasource/YoutubeHttpDataSource.java` and `util/potoken/` in
github.com/TeamNewPipe/NewPipe). `player/YouTubeDataSource.kt` here is a slim port of the first one.

## Ideas for next versions

- Quality picker, playback speed, captions
- "Continue watching" with resume positions
- "Not interested" / hide channel to tune the feed
- SponsorBlock (skips in-video sponsor segments)
- Comments

## License

GPL-3.0 (see `LICENSE`). MyTube uses [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor)
and adapts playback code from the [NewPipe](https://github.com/TeamNewPipe/NewPipe) app, both GPL-3.0.
