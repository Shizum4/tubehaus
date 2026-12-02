# Cohesion release checklist

- [ ] Verify the eight language choices on Hikari web and Android, Music desktop and Android, and Shiori dub, subtitles and bookshelf.
- [ ] Verify settings, motion and profile actions across keyboard and touch. Check resume from each library.
- [ ] Verify Music recommendations with history and a clean profile, and exercise direct download, cancel, and retry with the VPN active.
- [ ] Verify Quest app entry, focus/pointing, back and playback on the Quest 3.
- [ ] Verify Hikari YouTube sign-in/out and Hikari Connect playback, seek, queue and device transfer between Android and desktop.
- [ ] Verify bidirectional music likes and playlists including removals, mixed playlist filtering, and account isolation.
- [ ] Verify Shiori playback options only appear with both apps installed. Test soundtrack and tag results, assignments, pause, replace, autoplay and repeat.
- [ ] Run project checks and install signed Android builds and PC candidates. Push source branches and verify the public updates and asset hashes after all features pass.

## Local verification

- Hikari web passed Chromium checks for profile editing, motion settings, and resuming a video at its stored position. The Python suite covers Connect and signed-in music filtering.
- Hikari Music desktop passed its i18n and state suites and the views type check. Android debug and signed release candidates built. The direct download still needs a live VPN test.
- Shiori passed Svelte checks and the source tests. Chromium covered profile, dub/subtitle choices, motion, soundtrack visibility, assignment, and repeat using fixture data.
- Hikari's Android settings start the same Google sign-in flow as Hikari Music. Android tests cover music video filtering and playlist link validation. Server fixtures cover track additions and removals in both directions. Live sign-in and sync still need verification. Shiori's reading music integration targets Android.
- The Quest 3 is connected to ADB and reports asleep. A physical focus and playback check is still open.
