# Decisions

## 2026-12-20: best-of reference set, clean room

The user delegated the choice fully: pick the best launcher as reference, even a closed one via reverse engineering, clean-room method, MIT sources may be rewritten directly, restrictive licenses go through clean room.

Decision: no single clone. Rusty Launcher takes the best set:
- Home screen feel from Lawnchair / Pixel Launcher class: dock, clean home, widgets later.
- Search surface from Kvaesitso class: search-first, favorites, tags instead of folders, calculator and unit conversion in search.
- Favorites and notification-aware minimalism in the spirit of Niagara class.
- Animated wallpapers and Russian-language search quality are our own headline features.

Closed apps are studied only through public behavior, docs, reviews and screenshots. No decompilation of proprietary code, no copied assets, strings, or design files. Open-source references with restrictive licenses (GPL) are handled the same clean-room way: spec team describes behavior, implementation team builds from the spec only and never opens upstream source. Our code stays MIT, inspirations credited in README.

Rationale: Lawnchair alone is about a million lines of Launcher3 with system-privilege features an ordinary APK cannot reproduce. Kvaesitso alone has an intentionally empty home. The hybrid is the best product and is shippable in phases.

## 2026-12-20: Rust maximalism and performance budget

User instruction: everything that can be written in Rust must be in Rust; the launcher must be maximally fast and consume little. Kotlin keeps only direct Android platform glue: Activity, Views, PackageManager, intents, drawable loading, opaque persistence IO, JNI declarations. All logic, state models, serialization, filtering, ranking, calculator, conversion, and quick-action detection live in the Rust core behind coarse JNI calls. Budgets: no icon decode or file IO on the main thread, bounded icon cache, wallpaper downscaled and paused when hidden, sub-millisecond search for hundreds of apps.

## 2026-12-20: full-clone goal and license rule

User instruction: build a full clone of the best-of hybrid, with a roadmap. License rule: MIT or Apache-2.0 sources may be ported directly to Rust with attribution kept; GPL or closed sources stay clean-room behavior-only, spec team describes behavior, implementation team never opens their source. Our code stays MIT. The parity checklist and phase order live in docs/roadmap.md.
