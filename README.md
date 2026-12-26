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

## Personal feed (v0.2)

MyTube never signs in to Google. Instead, import your data once from Google Takeout
(You tab → "How?" shows the steps). It reads:

- `subscriptions.csv`: your subscriptions
- `watch-history.json` or `.html`: what you've watched (ads are skipped)

The "For you" feed then ranks new uploads from channels you subscribe to or watch a lot
(recent watches count more) and mixes in videos related to what you watched lately.
The Subscriptions tab shows the newest uploads from all subscriptions. Subscribe buttons and
your viewing in MyTube keep everything up to date from then on. All of it is stored only on the
phone (`library.json` in app storage); "Clear data" in the You tab removes it.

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

## Project layout

```
app/src/main/java/dev/mytube/
  MyTubeApp.kt           starts NewPipeExtractor
  MainActivity.kt        navigation + bottom bar
  data/                  YouTube fetching (search, trending, video info)
    Library.kt           subscriptions + history stored on the phone
    TakeoutImporter.kt   reads Google Takeout exports
    Recommender.kt       builds the "For you" and Subscriptions feeds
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
- Shorts vertical swipe feed
- SponsorBlock (skips in-video sponsor segments)
- Comments

## License

GPL-3.0 (see `LICENSE`). MyTube uses [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor)
and adapts playback code from the [NewPipe](https://github.com/TeamNewPipe/NewPipe) app, both GPL-3.0.
