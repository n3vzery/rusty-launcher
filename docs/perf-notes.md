# Performance notes (internal, 2026-12-20)

- v0.1.1 APK verified from inside: arm64 and x86_64 librusty_launcher_jni.so present (arm64 462,344 bytes), JNI symbols nativeSearch and nativeVersion match NativeCore, file size 1,774,835 bytes as in the release. If the status line shows fallback on device, it is a device issue, not packaging.
- Audit findings to fold into the next implementation phase: app icons load synchronously on the main thread at startup; animated wallpaper decodes at full resolution with no downscale to screen size; status line and wallpaper button on the home screen make it feel like an app instead of a shell. Fix candidates: background icon loading with cache, wallpaper downscale, clean home screen with settings moved off it.
