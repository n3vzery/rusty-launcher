# Rusty Launcher clean-room specification

## Clean-room statement

This specification was written by a spec team that studied the observable
behavior, public documentation, store descriptions, and screenshots of
Kvaesitso, a search-focused open-source Android launcher. It describes
behavior, features, user flows, settings, and data concepts in the spec
team's own words. It contains no source code, no copied text beyond short
generic user-interface labels, no internal names from the reference project,
and no copied assets.

The implementation team must build only from this specification and from
public Android platform documentation. Implementers must not consult the
Kvaesitso source code, its repository, or derivative write-ups of its
internals while implementing. If this spec is ambiguous, implementers ask
the spec team for a behavioral clarification instead of looking upstream.

Rusty Launcher is an independent implementation and stays under the MIT
license. The project README should credit Kvaesitso as the feature
inspiration for the search-first model, with a link, and state that no code
was taken from it.

## Product idea in one paragraph

A search-first home screen. The home screen itself is nearly empty: a clock,
the date, and one prominent search field over the wallpaper. Typing is the
primary way to reach anything: apps, and later contacts, calendar events,
files, calculations, conversions, and web destinations. Browsing exists as a
secondary path: an app drawer with favorites on top, and a widget area
reached by swiping. There are no folders; instead, items can carry tags, and
a tag acts as an extra search keyword that pulls up a whole group. Favorites
(pinned plus frequently used items) give one-tap access to the things search
would find anyway.

## Where Rusty Launcher deliberately differs

- **Animated wallpapers are the headline feature.** An animated GIF or WebP
  background inside the launcher already ships in v0.1.1 and stays. A system
  live wallpaper variant is planned. The reference launcher treats wallpaper
  as the system's business; we treat it as ours. All home-screen surfaces in
  this spec must remain readable over a moving background: scrims, blur, or
  solid cards behind text are our design problem to solve, not an afterthought.
- **Russian-language search quality is a differentiator.** Transliteration in
  both directions, wrong-keyboard-layout queries, and the letter yo/e
  equivalence already ship in the Rust core and must apply to every searchable
  item type we add, not only apps.
- **Speed is a feature with a budget.** Search answers within one frame on a
  mid-range phone. Anything that cannot meet that (network results, large
  file scans) is visibly asynchronous and never blocks local results.
- **No account, no cloud by default.** Network-backed search sources are
  opt-in per source, off by default, and clearly labeled in settings.

## Feature inventory and priorities

Priority key: P1 is core parity for a search-first launcher and must ship as
one coherent slice (detailed below). P2 is the next slice. P3 is later or
optional. Skip means deliberately not planned, with the reason given.

### Home screen

- **Clock and date header (P1).** Large time, smaller date line, optional
  next-alarm and battery hints. Tap opens the clock app, tap on date opens
  the calendar app. Edge cases: 12/24-hour follows system setting, updates
  on minute tick and on time-zone change, no per-second redraw.
- **Search field as the centerpiece (P1).** Always visible on the home
  screen, tap or swipe down to focus and open the keyboard plus results.
  Clearing the query returns to the clean home screen. Back clears the query
  first, then leaves search. Pressing Home from anywhere returns to the clean
  state with no keyboard.
- **Optional dock (P1).** A row of pinned apps at the bottom, can be hidden.
  Long-press to replace or remove a slot. The dock is a favorites view, not
  a separate data model.
- **Widget area (P2).** Swipe up from home to a scrollable panel of widgets.
  The home screen itself stays widget-free except clock and dock.
- **Multiple widget screens (P3).** Extra widget pages assigned to gestures.
- **At-a-glance style info line (P3).** Weather or calendar summary under
  the clock, fed by the weather/calendar integrations below.

### Search

Search is one field over many sources, with filter chips to narrow by type.
Local sources answer instantly and offline. Online sources are opt-in.

- **Apps (P1, shipped).** Fuzzy matching with prefix, word-start, and
  initials bonuses; ranking by match quality plus launch frequency and
  recency. Matches original label, custom label, tags, and package-derived
  aliases. Transliteration and wrong-layout handling as described above.
- **App shortcuts in results (P1).** Static and dynamic shortcuts published
  by apps appear as their own results and in the long-press menu of an app.
  Needs the launcher-apps platform API. Edge cases: shortcuts of uninstalled
  or disabled apps disappear, rate limits on shortcut queries are respected
  by caching.
- **Favorites as a source (P1).** Pinned and frequent items surface first for
  empty and short queries, and can be filtered to on their own.
- **Calculator (P1).** Typing an arithmetic expression shows the result as a
  result row; tap copies it. Supports basic operators, parentheses, percent,
  and common functions. Invalid expressions show nothing, never an error row.
  Pure computation, belongs in the Rust core with unit tests.
- **Unit converter (P1).** Typing a number with a unit shows conversions to
  sibling units (length, mass, temperature, time, area, volume, speed, data
  size). Accepts English and Russian unit names and abbreviations. Currency
  conversion is P3 and opt-in because it needs exchange-rate data from the
  network.
- **Quick actions (P1 basic set).** Rows under the results that hand the
  typed text to another app: call or message a typed phone number, email a
  typed address, add a typed number or address to contacts, set an alarm
  from a typed time, start a timer from a typed duration, open a typed URL,
  and web-search the query. Each action appears only when the input shape
  matches. Custom quick actions (user-defined web search URLs and intents)
  are P2.
- **Filter chips (P1).** A row of toggle chips (apps, favorites, shortcuts,
  calculator, and later contacts, calendar, files, online) that restrict
  result types. Filters reset when the query is cleared. Default filter set
  is configurable in P2.
- **Contacts (P2).** Search people by name and number; tap calls or opens
  the contact, actions for message and email. Needs contacts permission,
  requested only when the source is enabled. Results must respect the
  system's contact visibility.
- **Calendar events (P2).** Search upcoming events by title; tap opens the
  event in the calendar app. Needs calendar permission, opt-in.
- **Local files (P2).** Search documents and media by name through the system
  media store; tap opens with a viewer. No broad storage permission; use the
  media store and document providers only.
- **System settings entries (P2).** Searchable settings destinations (Wi-Fi,
  Bluetooth, display, and similar) that deep-link into system settings.
- **Wikipedia and web suggestions (P3, opt-in).** Online results in a
  separate, labeled section, debounced, only when the user enabled online
  search. Never blocks or reorders local results.
- **Places and maps search (Skip for now).** Needs a places provider and API
  keys; revisit only with a free, keyless provider.
- **Nextcloud and other cloud file search (Skip for now).** Needs account
  sign-in flows and server APIs; out of scope until local search is complete.
  The plugin idea below is the long-term answer for such sources.
- **Search plugins from other apps (P3).** A public, documented interface
  that lets installed apps provide search results and weather data. Design
  our own simple contract; do not copy any existing plugin protocol.

### Favorites, tags, and item management

- **Pin to favorites (P1).** Long-press any app or result to pin or unpin.
  Favorites show above the drawer grid and optionally in the dock and under
  the clock. Order: manually arranged pins first, then auto-sorted pins by
  usage, then frequent items filling remaining space.
- **Edit favorites (P1).** A dedicated screen to reorder pins by dragging,
  remove pins, and add shortcuts. Changes persist immediately.
- **Tags (P1).** Create, rename, delete tags; assign any number of tags to an
  app or result from its long-press menu. Searching a tag name lists its
  items. Tags replace folders entirely; there is no folder feature.
- **Hide items (P1).** Long-press to hide an app from drawer and search. A
  filter or settings entry reveals hidden items so hiding is reversible.
  Hidden state survives app updates, and is cleaned up on uninstall.
- **Custom labels (P1).** Rename any item; search matches both the custom and
  the original label. Clearing the field restores the original.
- **Per-item custom icon (P2).** Pick a replacement icon for one item from
  installed icon packs or an image file.
- **Usage-based ranking data (P1, shipped in core).** Launch counts and last
  launch time per item, stored locally, used by ranking and favorites. A
  settings action resets usage data. Nothing leaves the device.

### App drawer

- **Alphabetical grid (P1, shipped).** All launchable apps, favorites block
  on top, fast scroll by dragging or by typing. Work-profile apps are marked
  with the system profile badge (see profiles below).
- **Grid customization (P1 basic).** Column count, icon size, label
  visibility, label size. Applies to drawer, favorites, and dock, with
  separate values allowed later (P2).
- **Hide the grid when the query is empty (P2).** Option for users who want
  search to be the only path.
- **Long-press menu (P1).** Pin/unpin, tags, rename, hide, app info,
  uninstall where the system allows, and the app's shortcuts.

### Widgets

- **Third-party widgets (P2).** Host standard Android widgets in the widget
  area: pick from the system widget list, place, resize within the widget's
  declared bounds, remove. Needs the app-widget host platform API, including
  bind permission flow and configuration activities. This is the single
  largest P2 item; it must not block P1.
- **Built-in clock widget variants (P2).** Several clock styles and layouts
  for the header, chosen in settings.
- **Built-in calendar widget (P2).** Next seven days of events, tap opens
  the event. Shares the calendar permission with calendar search.
- **Built-in favorites widget (P2).** The favorites block as a widget in the
  widget area.
- **Built-in notes widget (P3).** Quick notes with basic markdown, multiple
  notes, export to a file, optional link to a document kept in sync.
- **Built-in music widget (P3).** Controls for active media sessions: play,
  pause, skip, artwork, tap to open the player. Needs notification-listener
  access for session discovery on most devices.
- **Built-in weather widget (P3, opt-in).** Current conditions and forecast
  from a user-chosen provider; location by system location or manual place.
  Network and location permissions, both opt-in.

### Icons and appearance

- **Icon packs (P2).** Apply a third-party icon pack to all apps, with
  per-app fallback to the original icon and masking for unthemed icons.
  Icon packs are discovered through their published intent filters and
  mapping files, a de-facto standard format.
- **Themed monochrome icons (P2).** Where an app or pack provides a
  monochrome layer, tint it with the current color scheme; toggleable.
- **Icon shape and size (P1 basic shape, P2 full).** System adaptive-icon
  shapes plus a few fixed shapes; size slider.
- **Color schemes (P2).** Follow the system dynamic color from the wallpaper
  by default, plus light, dark, true-black, and a small set of fixed accent
  schemes. Text over animated wallpaper keeps a scrim regardless of scheme.
- **Typography (P3).** Font choice from system fonts, size scaling for
  launcher text independent of system font scale.
- **Transparency and card styling (P3).** Opacity of search field, result
  cards, and dock background.

### Gestures and global actions

- **Swipe down on home opens search (P1).** The primary gesture; also tap on
  the search field. Must not fight the system notification shade gesture:
  starting the swipe on the launcher surface opens search, starting at the
  very top edge keeps system behavior.
- **Swipe up opens widget area (P2, with widgets).** Until widgets ship,
  swipe up opens the drawer.
- **Configurable gestures (P2).** Double-tap, swipe left/right, and
  long-press on empty home space, each assignable to: open search, open
  drawer, open settings, lock screen, open notifications, open quick
  settings, launch an app, or do nothing.
- **Double-tap to sleep (P2).** Lock the screen. On modern Android this
  needs either device-admin or accessibility support; offer it only where a
  supported path exists, and explain the permission in plain language.
- **Open notification shade and quick settings (P2).** Same permission caveat
  as above; never require accessibility silently.
- **Edge and system gestures (Skip).** Replacing system recents, the
  assistant gesture, or navigation gestures needs system privileges that a
  normal launcher does not have.

### Notifications and badges

- **Notification dots and counts on icons (P2).** A dot or numeric badge on
  apps with active notifications, cleared when the notification goes away.
  Needs notification-listener access, requested with a clear explanation and
  only when the feature is turned on. Badge content is never stored or sent
  anywhere.
- **Notification preview in long-press menu (P3).** Show the app's current
  notifications with actions, using the same listener access.

### Profiles and shortcuts

- **Work profile support (P2).** Apps from managed profiles appear in drawer
  and search with the profile badge, launch into the correct profile, and
  respect profile lock state. Needs the launcher-apps platform API with
  profile awareness. Private-space style profiles follow the same path where
  the platform exposes them.
- **Pinned shortcuts (P1).** Shortcuts other apps ask to pin to the home
  screen are accepted and land in favorites, labeled and badged with the
  parent app.
- **Shortcut search exclusion (P3).** Per-app toggle to keep an app's
  shortcuts out of results.

### Settings structure

Settings are grouped by topic, searchable later (P3). Target structure:

- **Appearance:** color scheme, dark mode behavior, typography, transparency.
- **Home screen:** clock style and components, dock on/off and size, search
  field position, animated wallpaper pick and playback options (our own
  section, prominent, not buried).
- **Grid and icons:** columns, icon size and shape, labels, icon pack,
  themed icons.
- **Search:** which sources are enabled, default filters, filter chip order,
  favorites behavior, quick actions management, online search opt-ins.
- **Gestures:** assignments per gesture.
- **Integrations:** weather provider and location, media control, calendar
  and contacts permission states, notification access state.
- **Plugins:** installed plugins, enable/disable (P3, with plugin support).
- **Backup and restore:** export, import, reset.
- **Debug:** version, core status, export debug info, crash report view.
- **About:** version, license, inspiration credit, links.

Every permission-backed feature shows its current permission state in
settings and deep-links to the system screen to change it. Turning a source
off stops its queries immediately and drops its cached results.

### Backup and restore

- **Export and import (P2).** One file containing settings, favorites order,
  tags, hidden items, custom labels, dock layout, and wallpaper choice
  (the wallpaper file itself is referenced, and re-picked if missing).
  Versioned format with forward migration; importing an older backup works,
  importing a newer one warns. Usage statistics are excluded by default,
  with an opt-in checkbox.
- **Reset (P1).** Reset settings, reset usage data, and full reset to first
  run, each behind a confirmation that names what is lost.

### Theming summary

Dynamic color from wallpaper by default on Android 12+, fixed schemes as an
alternative, true-black option for OLED, and guaranteed contrast over the
animated wallpaper through scrims. Our animated background is part of the
theme, not a separate hack: picking a GIF also suggests a matching scrim
strength, adjustable by the user.

## Phase 1: the shippable slice

Phase 1 turns v0.1.1 from a grid with search into a search-first launcher.
Everything below is required; nothing below needs network, accounts, or
extra permissions beyond what v0.1.1 already uses.

### Screens and layout

1. **Home screen.** Animated wallpaper full-bleed. Top: clock and date.
   Below: the search field, visually a rounded card with a scrim. Below the
   search field: the favorites block (one or two rows, configurable count),
   then empty space. Bottom: optional dock row. If the launcher is not the
   default home app, the existing prompt banner stays at the very top.
   No app grid on this screen.
2. **Search and drawer surface.** One surface serving both: opened by tapping
   the search field, swiping down on home, or swiping up (until widgets
   exist). It shows the search field focused at top, filter chips under it,
   then results. Empty query shows favorites block plus the full alphabetical
   grid (the drawer). Non-empty query shows ranked results grouped in this
   order: quick actions matching the input shape, calculator or conversion
   result, favorites, apps, app shortcuts. The keyboard is up only while
   this surface is open.
3. **Long-press menu.** A bottom sheet or popup for any app or result: pin or
   unpin, edit tags, rename, hide or unhide, app shortcuts, app info,
   uninstall where allowed.
4. **Edit favorites screen.** Drag to reorder pins, remove pins, add pinned
   shortcuts. Reached from an edit affordance on the favorites block.
5. **Tags management.** Create, rename, delete tags; see item count per tag.
   Reached from settings and from the long-press menu's tag editor.
6. **Settings screen.** Sections for phase 1: Home screen (dock toggle,
   favorites rows, wallpaper pick and scrim), Grid and icons (columns, icon
   size, labels on/off), Search (sources toggles for apps, shortcuts,
   calculator, converter, quick actions; reset usage data), Gestures (swipe
   down behavior fixed in phase 1, shown but not configurable), Backup and
   restore (reset actions only in phase 1), About.

### Interactions

- Typing filters instantly; the first result is visually highlighted and
  Enter or the keyboard search action launches it.
- Tap launches, long-press opens the menu, Back clears the query then closes
  the surface, Home returns to the clean home screen from any state.
- Swipe down on home opens search with keyboard; swipe up opens the drawer
  surface without keyboard until the user taps the field.
- Pinning, hiding, renaming, and tagging take effect immediately everywhere
  (home favorites, drawer, search) without restart.
- Newly installed apps appear, removed apps vanish, including their pins,
  tags, and hidden state cleanup.

### Data and persistence

Persist locally, in one versioned store owned by the shell:

- Favorites: ordered list of item references (package plus component, or
  shortcut identity), each marked manual or automatic.
- Tags: tag records plus item-to-tag assignments.
- Hidden items, custom labels, dock layout.
- Usage: launch count and last launch time per item (already collected).
- Settings values for every phase 1 option.
- Animated wallpaper reference and scrim strength (already shipped).

Item identity must survive app updates and distinguish work-profile copies
later, so store package, component, and profile identifier from the start,
even though profiles are phase 2.

### Rust core versus Kotlin shell

Rust core owns everything computable and testable:

- The search index and ranking over all item types, including tags, custom
  labels, and favorites boosts.
- Calculator expression parsing and evaluation.
- Unit conversion tables and parsing of number-plus-unit input, including
  Russian unit names.
- Quick-action input classification: is this a phone number, email, URL,
  time, or duration, and what parameters does the action need.
- Favorites ordering logic: manual pins, auto pins, frequent fill.

Kotlin shell owns everything Android:

- Views, gestures, keyboard and focus handling, animations.
- Package and shortcut enumeration, icon loading and caching.
- Persistence storage and migration.
- Firing intents for launches and quick actions.
- The animated wallpaper rendering and lifecycle.

The bridge passes item data and the query to Rust and receives ranked item
references plus computed rows (calculator, conversion, quick actions) back.
Keep the bridge stateless per call, as in v0.1.1, until profiling says
otherwise; a few hundred items index in well under a millisecond.

### Phase 1 acceptance checks

- Cold start to interactive home screen feels instant; search keystroke to
  results within one frame for a few hundred apps.
- The queries `ghbdtn`, a transliterated Russian app name, a tag name, a
  custom label, `2+2*3`, and `5 km` each produce the expected top result.
- Pin, hide, rename, and tag an app; kill and restart the launcher; all four
  survive. Uninstall the app; no dangling entries remain.
- Animated wallpaper plays on home, pauses when covered, and text stays
  readable with the default scrim.
- With the Rust library artificially unavailable, the shell still launches
  apps and basic search works through the fallback path.

## Phase 2 and 3 summary

Phase 2 adds the widget area with third-party widgets, contacts, calendar,
files, and settings search, icon packs and themed icons, notification
badges, work profiles, configurable gestures, custom quick actions, color
schemes, and backup export/import. Phase 3 adds built-in notes, music, and
weather widgets, online search sources behind opt-ins, currency conversion,
plugins, typography and transparency options, and settings search. Each
phase reuses the phase 1 search surface and data model; new sources plug
into the same ranking and filter system.

## Open questions for the product owner

- Should the favorites block also appear on the home screen by default, or
  only in the drawer, keeping home to clock, search, and dock?
- Is the dock on by default for new installs?
- Which online source, if any, is wanted first in phase 3: Wikipedia, web
  search suggestions, or none?
