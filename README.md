# Rusty Launcher

[![License](https://img.shields.io/github/license/n3vzery/rusty-launcher?style=flat)](LICENSE) [![CI](https://img.shields.io/github/actions/workflow/status/n3vzery/rusty-launcher/android.yml?style=flat&label=CI)](https://github.com/n3vzery/rusty-launcher/actions/workflows/android.yml)

An Android home-screen launcher with a Rust core and a native Android
Views shell, the same split Discord Phoenix uses on Android: shared
Rust logic underneath, OS-native views on top. No React Native, no
WebView, no Compose, no androidx dependencies.

<p>
  <img src="docs/screenshots/home.jpg" alt="Home screen on a POCO M7" width="270">
  <img src="docs/screenshots/drawer.jpg" alt="App drawer on a POCO M7" width="270">
</p>

Home and drawer on a POCO M7, v0.3.0. The v0.4.0 fixes from that
device test (fixed grid rows, Dock above the navigation bar, clock
seconds, English first) are listed under Features.

## Install

Requires Android 8.0 (API 26) or newer.

1. Download the APK from the
   [latest release](https://github.com/n3vzery/rusty-launcher/releases/latest),
   for example
   [rusty-launcher-v0.4.0.apk](https://github.com/n3vzery/rusty-launcher/releases/download/v0.4.0/rusty-launcher-v0.4.0.apk).
2. Open it on the phone and allow installs from unknown sources when
   Android asks. The APK is debug-signed; release signing is on the
   roadmap.
3. Open Rusty Launcher and tap the banner to make it the default home
   app. On Xiaomi HyperOS the manual path is Settings, Apps, Default
   apps, Home screen.

Status: v0.4.0, the feedback-fix release of the full-clone plan in
[docs/roadmap.md](docs/roadmap.md). It is built clean-room per
[docs/clean-room-spec.md](docs/clean-room-spec.md) and
[docs/decisions.md](docs/decisions.md): a best-of hybrid taking the
home feel of the Lawnchair/Pixel class, the search surface of the
Kvaesitso class, and favorites minimalism, implemented from a
behavior specification without upstream code. CI builds a debug APK
on every push to `main`.

## Features

- Search: the Rust core (`crates/core`) fuzzy-matches every keystroke
  against the whole app list, with prefix, word-start and initials
  bonuses, frequency and recency ranking, Russian and Latin
  transliteration both ways, and wrong-keyboard-layout queries
  (`ghbdtn` finds the app you meant). On the development VM a search
  over 1204 synthetic apps averaged 265 microseconds; a real phone
  has a few hundred apps, so search costs a small fraction of one
  frame.
- Home screen: clock with seconds and date, one search field,
  Favorites with frequent-app fill, and a Dock, over the animated
  wallpaper with an adjustable readability scrim. Swipe up for the
  drawer, swipe down in the drawer to come back, swipe left for
  widgets, long-press empty space (800 ms) for settings. Surfaces
  slide and fade, icons scale on press and lift on long-press, with
  no square highlight.
- Drag to arrange: long-press a Favorites or Dock icon to pick it up
  and drag, to reorder inside Favorites, swap Dock slots, or move
  between Favorites and Dock. The drawer keeps its context menu.
  Grid cells have fixed height, so two-line names never break the
  row rhythm, and the Dock sits above the navigation bar.
- Language: English by default, Russian second. An in-app setting
  switches between System, English and Russian, and computed search
  rows follow the chosen language.
- Search computes: the same field answers arithmetic (`2+2*3`), unit
  conversion (`5 km`, `2 кг в lb`, `100 c to f`), and quick actions
  detected from the input shape: call or message a phone number,
  email an address, open a URL, set an alarm or timer, web-search
  plain text. All of it is parsed and evaluated in the Rust core.
- Favorites, tags, hidden, custom names: long-press any app in the
  drawer to pin it, tag it (tags replace folders, one app can carry
  many), rename it, hide it, or put it in the Dock. Filter chips
  narrow the drawer by favorites, tag, or hidden. The whole state
  model and its serialization live in the Rust core; the shell stores
  one opaque string.
- Animated wallpaper: pick a GIF, animated WebP, PNG or JPEG in
  settings. On Android 9+ (API 28) it plays through
  `AnimatedImageDrawable`, downscaled to the screen, decoded off the
  main thread, and paused when the home screen is not visible.
- App shortcuts: static and dynamic shortcuts published by apps
  appear in the long-press menu and as searchable results, ranked by
  the Rust core with the same Russian and wrong-layout matching as
  apps. Loading is cached and respects the home-role permission.
- Icon packs: installed packs are discovered through their theme
  intent filters and picked in settings. The component to drawable
  mapping is parsed in the Rust core; unmapped apps keep their
  system icons.
- Widgets panel: swipe left on the home screen for a panel of real
  app widgets hosted through AppWidgetHost: system picker, bind
  permission flow, configuration activities, adjustable heights,
  long-press to resize, configure or remove. Widget ids and heights
  persist in the Rust state model.
- Notification badges: opt-in dot counts on icons through a
  notification listener the user grants in system settings. Only
  counts per package are computed, in the Rust core; notification
  content is never read, stored, or sent anywhere.
- Fallback: if the Rust library ever fails to load, the shell falls
  back to a plain Kotlin search instead of crashing the home screen.

Icons load asynchronously into a bounded cache and the app list scans
in the background while the home screen already shows. Every
computable thing (search, ranking, calculator, conversion, quick
actions, state) is Rust; Kotlin keeps only Android platform calls
and Views.

## Architecture

```
crates/core    Rust core: search, calculator, conversion, quick
               actions, state model; zero dependencies, unit-tested
crates/jni     JNI bridge, coarse whole-input calls, cdylib
android/       Kotlin shell, framework Views only, no androidx
docs/          Clean-room spec, decisions, roadmap, original design (Russian)
```

The shell passes labels, packages, aliases and usage stats plus the
query to Rust on every keystroke and gets back ranked indices. The
index rebuild per call is deliberate: a few hundred apps index in
well under a millisecond, and a stateless bridge cannot drift out of
sync with the shell.

Why not GPUI, the framework Discord Phoenix uses on desktop? On
Android, Phoenix itself does not use GPUI: mobile Phoenix is a Rust
core driving native views. Community GPUI-on-Android ports exist but
are experimental, and a launcher needs widgets, shortcuts, IME and
gestures that native views give for free. The full reasoning is in
[docs/spec.ru.md](docs/spec.ru.md).

## Build from source

Requirements: JDK 17, Gradle 8.9, Android SDK platform 35, NDK r27,
Rust stable with the Android targets, and cargo-ndk. There is no
Gradle wrapper jar in the repo; CI installs Gradle 8.9, locally use
your own Gradle 8.9.

```sh
# Rust core tests
cargo test --workspace

# Native library into the Android project
rustup target add aarch64-linux-android x86_64-linux-android
cargo install cargo-ndk --locked --version 4.1.2
cargo ndk -t arm64-v8a -t x86_64 --platform 26 \
  -o android/app/src/main/jniLibs build --release -p rusty-launcher-jni

# APK
gradle -p android assembleDebug
# android/app/build/outputs/apk/debug/app-debug.apk
```

Pinned versions: Android Gradle Plugin 8.7.3, Kotlin 2.0.21,
compileSdk/targetSdk 35, minSdk 26 (Android 8.0+),
applicationId `dev.n3vzery.rustylauncher`. These match
[.github/workflows/android.yml](.github/workflows/android.yml) and
[.github/workflows/release.yml](.github/workflows/release.yml),
which build the same APK and publish it as
`rusty-launcher-<tag>.apk` on `v*` tags.

## Roadmap

Full-clone parity checklist and phase order:
[docs/roadmap.md](docs/roadmap.md). Next: free home placement and
folders, contacts/calendar/settings/files search, icon masking and
themed icons, widgets on home, backup/restore, gesture
customization, system live wallpaper, work profiles, on-device
performance pass, release signing.

## Support

If Rusty Launcher is useful to you, donations are welcome:

- Solana: `E61oCnHN6LX6C8sperR9qwTnfV4LNVAikeUDgduo5fTz`
- Ethereum: `0xE842619E0AfF13F6440d6a2813a36273265fd7C8`
- Bitcoin: `bc1qajqs67eut9zjm2s07rpxkp0xqynchmhuu4vprs`
- TON: `UQBj3WVzC-SpWNS1vVeEk8HTo9m_ZpgQ0aVdHB5CQLRtjYLr`
- USDT (TRC20): `TBDtLigEyPxVyRsbPvbS3Wpq33ZQ3ErrcQ`

## Credits

Inspired by the best launchers of their class, Lawnchair, Kvaesitso
and Niagara, and implemented clean-room from a behavior
specification: no upstream code, assets, or strings were taken.

## License

MIT, see [LICENSE](LICENSE).
