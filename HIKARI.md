# Hikari

Hikari is a personal video library with a Kotlin and Compose Android app and a desktop website. The Android app can browse and keep profiles on the phone. The desktop website runs on this PC at http://127.0.0.1:8796.

## Library and recommendations

- Start browsing without signing in. Android profiles keep separate libraries and settings on the phone. Tap your picture in the top bar to change your name or photo. The phone and web pick up library changes about every five seconds while open.
- Import Google Takeout subscriptions, watch history, and playlist files through **Settings → Import** on Android or **Settings → Import / Export** on the web. Extract the Takeout archive first and choose the relevant CSV, JSON, or HTML file.
- Home uses recent subscriptions and viewing history to find related videos. A new library starts with public discovery results.
- To share library data between the phone and the PC, open **Settings → Your data → Connect to your PC** on Android and choose **Use my PC**. This merges the current phone profile’s library into the PC library. This PC accepts sync traffic only from the configured phone over Tailscale, as well as locally.
- Use **Subscriptions** and the notifications bell for new uploads. Their visibility can be configured independently. Hikari filters entries that its source identifies as Shorts.
- Android downloads default to the phone. Channel pages offer **Select videos**, **Save all videos**, and **Save new videos**. The Downloads screen shows queued, running, failed, and finished jobs.
- Open the playback queue from Library, the player, or a video menu. Changes to the playback queue are local to the phone.
- If the desktop stream fails, Hikari can show the official YouTube player and offer a link to the video. The embedded player uses YouTube’s own controls.

## Direct library sync in the native apps

In the native Android or desktop app, open **Settings → Your data → Direct
library sync**. Generate a pairing code and enter it on the intended profile
on each device. If this device is currently connected to the Hikari server,
disconnect from it first.

Paired devices on the same network discover and sync with each other while
the apps are running. They exchange subscriptions, groups, watch history and
positions, watch-later items, likes, dislikes and playlists. Each device keeps
its own downloads. If discovery is unavailable, enter an address the other
device can reach, such as a private mesh address. Direct sync uses TCP and UDP
port 18796. Both devices need to be reachable at the same time.

The desktop website and TV clients still use the Hikari server. The existing
Hikari Connect playback controls use their configured server.

## Running and updating

`systemctl --user status hikari` shows the desktop service state. Data is under `~/.local/state/hikari`. The unit is in `deploy/hikari.service`.

The default source is the fork’s signed-out YouTube provider. To use an Invidious instance for the desktop and for playback through the connected Hikari server, set `HIKARI_INVIDIOUS_URL=https://your-instance.example` in `~/.config/hikari/server.env` and run `systemctl --user restart hikari`. The provider needs to expose the Invidious search, video, and local media endpoints. Remove the setting to use the default provider. Android search in standalone mode uses its built-in source.

Android checks the PC-hosted app-update service for signed Hikari releases and shows available updates at the top of Home. Desktop Settings shows sync status and the Android release available on the PC. The installer verifies the APK SHA-256, and Android requires the installed signing identity. Use the PC signing key under `~/.config/hikari` to build a release and run `scripts/publish-hikari.sh` from the web checkout after increasing the version and version code.

The release includes the signed Android APK and a desktop archive. The desktop archive contains the website and server for self-hosting. Unpack it, follow the configuration in this guide, and run `python3 server/tubehaus_server.py` or point your existing service at the unpacked directory.

## YouTube account and Hikari Connect

On Android, open **Settings → Your data → YouTube account → Sign in**. Google opens its sign-in page inside Hikari. Turn on **Sync music likes and linked playlists** to sync directly with Hikari Music. Choose **Import or link a playlist** in account settings, or **Sync with YouTube Music** on a Hikari playlist.

In PC Settings, **YouTube Music library** can also link a signed-in YouTube Music session. **Sync music likes and linked playlists** turns on background track sync. To link a playlist, choose **Sync with YouTube Music** on a Hikari playlist or import an editable YouTube Music playlist by link. Only verified music tracks are exchanged. Enable full account mode in Hikari Music with the same YouTube account for account changes there.

Enable Hikari Connect on each screen using **Settings → Hikari Connect**. Use play, pause, seek, next, previous, or choose a new video from any participating screen to control the device playing. **Move playback to** sends the initiating device’s queue to the selected screen. **Watch separately** lets each screen keep its own playback. **Reconnect** keeps the other screen’s queue.

## Optional tabs

Under **Settings → Navigation**, reorder tabs and enable **Live**, **Shorts**, or **Community**. Home and Library are always available. On Android, connect to the Hikari PC to use these integrations.

- **Live** saves Twitch streamers in Hikari. Set `HIKARI_TWITCH_CLIENT_ID` and `HIKARI_TWITCH_CLIENT_SECRET` in the server environment to enable discovery and search. Browse live channels or open a category from search. On desktop Hikari uses Twitch’s official player. On Android Hikari plays eligible live streams through the PC’s `yt-dlp` resolver.
- **Shorts** discovers public Instagram videos by hashtag when `HIKARI_INSTAGRAM_ACCOUNT_ID` and `HIKARI_INSTAGRAM_ACCESS_TOKEN` are set on the PC. Use a professional Instagram account and a Meta app approved for public content access. Shorts also plays public reels from links you save, when Instagram makes their media available. The PC needs `yt-dlp`. To add account data, extract your Instagram export and import the JSON files for likes, saved posts or collections in Shorts. They live in the Instagram library on the Hikari server.
- **Community** opens chat for your saved Twitch channels and opens Instagram Direct in Instagram. Twitch supplies its chat interface.

## Source

This checkout tracks the web branch. Upstream notices and compatibility formats are retained with the source. The nested `android/` checkout is a Git worktree of `hikari-android`. To reattach that worktree in a clone which contains both branches, run `git worktree add android hikari-android`.

Run the web and server checks with `node --test tests/test_search_filters.mjs` and `python3 -m unittest discover -s tests`. Build Android from its worktree with `JAVA_HOME=/usr/lib/jvm/java-21-openjdk ./gradlew :android:assembleDebug`.
