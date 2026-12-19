# Rusty Launcher roadmap: full-clone parity

Goal: a full clone of the best launchers of their class, as one
best-of hybrid: Lawnchair/Pixel-class home, Kvaesitso-class search,
Niagara-class favorites minimalism, plus our own headline features,
animated wallpapers and Russian-language search. Everything that can
be Rust is Rust; Kotlin is Android glue only. Maximally fast, low
consumption.

License rule: MIT or Apache-2.0 sources may be ported directly to
Rust with attribution kept. GPL or closed sources stay clean-room
behavior-only: a spec team describes observable behavior, the
implementation team builds from the spec and never opens their
source. Our code stays MIT, inspirations credited.

Status key: done, partial, next, later, blocked (needs system
privileges or a user decision), device (needs the user's device
test before it can be called done).

## Done

- 0.1 Shell: app grid, Rust fuzzy search with Russian
  transliteration and wrong-layout handling, animated GIF/WebP
  in-launcher wallpaper, default-home prompt, CI APK builds.
- 0.2 Phase 1: clean home (clock, date, search, Favorites, Dock),
  search surface with filter chips, tags instead of folders, hide
  and rename, calculator, unit conversion, quick actions, settings,
  background icon loading, wallpaper downscale.
- 0.3 Phase 2: app shortcuts in long-press menu and search, icon
  packs, widgets panel (AppWidgetHost), notification badges opt-in.
- 0.4 Feedback fixes: English default with Russian second and an
  in-app language setting, animations (surface slide/fade, press
  scale, long-press lift, no square highlight), swipe down closes
  the drawer from the top, swipe down on home removed, fixed-height
  grid cells for two-line labels, clock seconds with toggle,
  800 ms empty-home long-press for settings, long-press drag to
  reorder Favorites and Dock and move between them, Dock naming,
  navigation-bar insets.

## Parity checklist

### Home screen

- done: clock with seconds, date in the chosen language, search
  field, Favorites block, Dock, animated wallpaper with scrim,
  default-home banner and role request.
- next: free home placement grid, drag any app to any home cell,
  multi-page home, page indicator.
- next: folders and tag stacks on home, drag one icon onto another.
- later: at-a-glance style info row, weather slot (opt-in provider),
  calendar next-event line.
- blocked: system recents and Quickstep gesture integration need
  system privileges an ordinary APK does not get.

### Drawer and search

- done: alphabetical drawer, favorites first, filter chips (All,
  Favorites, tags, Hidden), fuzzy search in Rust, transliteration,
  wrong layout, frequency and recency ranking, calculator, unit
  conversion, quick actions (call, message, email, URL, alarm,
  timer, web search), shortcut results.
- next: contacts search with permission flow, calendar events,
  settings search, files search.
- next: search result actions (copy, share, app info) and pinned
  search shortcuts.
- later: web answers and Wikipedia source, opt-in network only,
  Nextcloud and other file providers behind a plugin contract.
- device: search latency and ranking quality on the real app list.

### Icons and appearance

- done: icon packs with Rust-parsed mapping, icon size, columns,
  labels toggle, scrim, fixed grid rhythm.
- next: icon masking for unthemed icons, themed monochrome icons,
  per-app icon override, label font and color options.
- later: light theme, dynamic color from wallpaper, blur behind
  Dock and search.
- device: icon pack coverage on the user's installed packs.

### Widgets

- done: swipe panel, real AppWidgetHost hosting, picker, bind and
  configure flows, height presets, remove, persistence in Rust.
- next: drag resize handles, multi-column widget grid, widgets on
  the home screen itself, widget stacks.
- later: own built-in widgets (clock, calendar, battery) in Rust
  where possible.
- device: bind and configure flows on the real device.

### Gestures and interaction

- done: swipe up drawer, swipe down closes drawer from the top,
  swipe left widgets, swipe right back, Back and Home reset,
  long-press drag reorder, press and lift animations, 800 ms
  empty-home long-press for settings.
- next: configurable gestures (double tap, swipe down actions,
  two-finger swipes), haptic feedback options, animation speed
  setting and reduce-motion respect.
- later: icon drag to uninstall and app-info drop targets, edge
  scrolling while dragging between pages.

### Organization and data

- done: Favorites with manual order, Dock slots, tags with
  multi-assign, hidden apps, custom names, usage statistics,
  prune on uninstall, Rust-owned versioned state format.
- next: backup export and import (file, share sheet), layout
  import from other launchers where formats allow.
- later: work profile apps with separate Favorites and badges,
  private space handling.

### Notifications and badges

- done: opt-in badge counts, Rust reduction, no content read.
- next: badge style options (dot, count, color), notification
  preview in long-press menu.
- device: listener grant flow and count accuracy.

### Wallpaper

- done: animated GIF/WebP and static images inside the launcher,
  downscaled, paused when hidden, scrim.
- next: system live wallpaper through WallpaperService so the
  animation also lives on the lock screen, video wallpaper,
  shader wallpapers, wallpaper dimming per time of day.
- device: battery cost of long-running animated wallpaper.

### Performance and quality

- done: sub-millisecond Rust search, background app scan and icon
  loading, bounded icon cache, coarse JNI calls, no androidx.
- next: on-device profiling pass (cold start, frame times, memory)
  on the user's phone, startup trace, APK size audit.
- next: release signing with a real key, store readiness (listing,
  screenshots, privacy policy), F-Droid metadata.
- later: automated UI tests on an emulator in CI, screenshot tests
  for grid rhythm and insets.

## Phase order

1. 0.4 feedback fixes (this release). Device test next.
2. 0.5 Home placement: free grid, folders/tag stacks, drag between
   pages, uninstall drop target. Device test after.
3. 0.6 Search sources: contacts, calendar, settings, files, with
   permission flows and Rust ranking across sources.
4. 0.7 Appearance: icon masking, themed icons, per-app icon,
   light theme, dynamic color.
5. 0.8 Widgets on home, drag resize, multi-column, own widgets.
6. 0.9 Backup/restore, gesture customization, live wallpaper
   service, work profiles.
7. 1.0 Performance pass on device, release signing, store and
   F-Droid readiness, parity checklist review against this file.

Every phase ships only with green CI and a verified release asset.
Anything marked device stays open until tested on the user's phone;
the next phase does not claim it done.
