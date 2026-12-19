# Rusty Launcher

An Android home-screen launcher with a Rust core and a native Android
Views shell, the same split Discord Phoenix uses on Android: shared
Rust logic underneath, OS-native views on top. No React Native, no
WebView, no Compose, no androidx dependencies.

Status: v0.1.1, first usable build. On first launch it asks to become
the default home app (system role dialog on Android 10+, home
settings on older versions) and hides that prompt once it is the home
screen. It lists launchable apps, searches them through the Rust
core, and plays an animated wallpaper behind the grid. CI builds a
debug APK on every push to `main` and uploads it as a workflow
artifact.

## Features

- **Mega-fast search.** The Rust core (`crates/core`) fuzzy-matches
  every keystroke against the whole app list: prefix, word-start and
  initials bonuses, frequency and recency ranking, Russian and Latin
  transliteration both ways, and wrong-keyboard-layout queries
  (`ghbdtn` finds the app you meant). On the development VM a search
  over 1204 synthetic apps averaged 265 microseconds; a real phone
  has a few hundred apps, so search costs a small fraction of one
  frame.
- **Animated wallpaper.** Pick a GIF, animated WebP, PNG or JPEG from
  the Wallpaper button. On Android 9+ (API 28) it plays through
  `AnimatedImageDrawable`; it pauses when the home screen is not
  visible, and the picked file permission persists across reboots.
- **Real launcher behavior.** HOME intent plus an in-app prompt to
  take the home role, so after install it becomes the shell instead
  of an app you open. App grid with icons, tap to launch, long press
  for app info, Back clears the search, pressing Home returns to the
  clean screen, newly installed apps appear without a restart.
- **Graceful fallback.** If the Rust library ever fails to load, the
  shell falls back to a plain Kotlin search instead of crashing the
  home screen. The status line under the search field shows which
  core is running.

## Architecture

```
crates/core    Rust search core, zero dependencies, fully unit-tested
crates/jni     JNI bridge, cdylib loaded by the Kotlin shell
android/       Kotlin shell, framework Views only (GridView, EditText)
docs/          Design spec (Russian): docs/spec.ru.md
```

The shell passes labels, packages, aliases and usage stats plus the
query to Rust on every keystroke and gets back ranked indices. The
index rebuild per call is deliberate for v0.1: a few hundred apps
index in well under a millisecond, and a stateless bridge cannot
drift out of sync with the shell.

Why not GPUI, the framework Discord Phoenix uses on desktop? On
Android, Phoenix itself does not use GPUI: mobile Phoenix is a Rust
core driving native views. Community GPUI-on-Android ports exist but
are experimental, and a launcher needs widgets, shortcuts, IME and
gestures that native views give for free. The full reasoning is in
[docs/spec.ru.md](docs/spec.ru.md).

## Build

Requirements: JDK 17, Gradle 8.9, Android SDK platform 35, NDK r27,
Rust stable with the Android targets, and cargo-ndk. There is no
Gradle wrapper jar in the repo; CI installs Gradle 8.9, locally use
your own Gradle 8.9.

```sh
# Rust core tests
cargo test --workspace

# Native library into the Android project
rustup target add aarch64-linux-android x86_64-linux-android
cargo install cargo-ndk
cargo ndk -t arm64-v8a -t x86_64 --platform 26 \
  -o android/app/src/main/jniLibs build --release -p rusty-launcher-jni

# APK
gradle -p android assembleDebug
# android/app/build/outputs/apk/debug/app-debug.apk
```

Pinned versions: Android Gradle Plugin 8.7.3, Kotlin 2.0.21,
compileSdk/targetSdk 35, minSdk 26 (Android 8.0+),
applicationId `dev.n3vzery.rustylauncher`.

## Roadmap

- Home-screen widgets through AppWidgetHost
- System live wallpaper (WallpaperService) in addition to the
  in-launcher animated background
- Icon packs, folders, dock, gestures
- App shortcuts and notification badges
- Signed release builds

## Support

If Rusty Launcher is useful to you, donations are welcome:

- Solana: `E61oCnHN6LX6C8sperR9qwTnfV4LNVAikeUDgduo5fTz`
- Ethereum: `0xE842619E0AfF13F6440d6a2813a36273265fd7C8`
- Bitcoin: `bc1qajqs67eut9zjm2s07rpxkp0xqynchmhuu4vprs`
- TON: `UQBj3WVzC-SpWNS1vVeEk8HTo9m_ZpgQ0aVdHB5CQLRtjYLr`
- USDT (TRC20): `TBDtLigEyPxVyRsbPvbS3Wpq33ZQ3ErrcQ`

## License

MIT, see [LICENSE](LICENSE).
