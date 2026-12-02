# Hikari, Hikari Music, and Shiori cohesion

The apps retain their existing video, music, and reading libraries. Desktop and Android changes follow the same product behavior, with each platform using its existing UI and player.

1. Align language preferences and migrate unsupported saved choices to defaults. Keep original audio available.
2. Reuse Music's settings structure, profile workflow and motion in each app. Adapt Shiori's continue affordances to video and music history.
3. Port Hikari's recommendation signals and download behavior to music. Verify direct connections and durable queues.
4. Extend Quest support, then verify navigation, playback, and focus on the headset.
5. Add YouTube account support and Hikari Connect to Hikari. Use per-account sync for music-only likes and playlists across Hikari and Hikari Music.
6. Integrate Shiori with Hikari Music after the other features are stable. Detect supported installs, allow manual assignments, and rank soundtrack matches before tag-based suggestions.
7. Build, test and publish both platforms for all three apps using their existing release channels.

The Hikari checkout has unrelated local changes and a read-only upstream remote. Use explicit Git paths and verify a writable source destination before pushing. Hikari's desktop app runs as a local web service.
