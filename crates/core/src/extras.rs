//! Phase 2 data shaping: app shortcuts, icon pack mappings, and
//! notification badge counts.
//!
//! The Kotlin shell only talks to Android (LauncherApps, package
//! resources, the notification listener) and hands whole text blocks
//! to this module through coarse JNI calls. Matching, parsing,
//! deduplication and counting live here so they are unit-tested and
//! cost no per-item JNI traffic.

use std::collections::BTreeMap;

use crate::normalize::{has_cyrillic, has_latin, normalize, query_variants};
use crate::score::fuzzy_score;

/// One app shortcut as the shell enumerates it. `key` is opaque to
/// the core: the shell encodes package and shortcut id there and maps
/// ranked keys back to platform objects.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ShortcutEntry {
    pub key: String,
    pub label: String,
    pub long_label: String,
    pub app_label: String,
    /// Platform rank: lower is more important to the publishing app.
    pub rank: i32,
}

/// Parse the shell shortcut block: one shortcut per line,
/// tab-separated `key, label, long label, app label, rank`.
/// Malformed lines are skipped, never fatal.
pub fn parse_shortcuts(text: &str) -> Vec<ShortcutEntry> {
    text.lines()
        .filter_map(|line| {
            let fields: Vec<&str> = line.split('\t').collect();
            if fields.len() < 5 || fields[0].is_empty() || fields[1].is_empty() {
                return None;
            }
            Some(ShortcutEntry {
                key: fields[0].to_string(),
                label: fields[1].to_string(),
                long_label: fields[2].to_string(),
                app_label: fields[3].to_string(),
                rank: fields[4].trim().parse().unwrap_or(0),
            })
        })
        .collect()
}

/// Rank shortcuts for a query with the same fuzzy matching and
/// Russian/Latin variants as app search. Returns keys, best first.
/// An empty query returns nothing: shortcuts surface on intent, not
/// as drawer filler. Ties break by platform rank, then label.
pub fn search_shortcuts(query: &str, entries: &[ShortcutEntry], limit: usize) -> Vec<String> {
    if limit == 0 || query.trim().is_empty() {
        return Vec::new();
    }
    let variants: Vec<(Vec<char>, bool, bool)> = query_variants(query)
        .iter()
        .map(|v| (v.chars().collect(), has_cyrillic(v), has_latin(v)))
        .collect();
    if variants.is_empty() {
        return Vec::new();
    }

    let mut scored: Vec<(i32, i32, &str, &str)> = Vec::new();
    for entry in entries {
        let mut best: Option<i32> = None;
        for field_text in [&entry.label, &entry.long_label, &entry.app_label] {
            let normalized = normalize(field_text);
            if normalized.is_empty() {
                continue;
            }
            let field: Vec<char> = normalized.chars().collect();
            let field_cyrillic = has_cyrillic(&normalized);
            let field_latin = has_latin(&normalized);
            for (variant, variant_cyrillic, variant_latin) in &variants {
                if (*variant_cyrillic && !field_cyrillic) || (*variant_latin && !field_latin) {
                    continue;
                }
                if let Some(score) = fuzzy_score(variant, &field) {
                    // The app label alone is weaker evidence than the
                    // shortcut's own label, so it cannot outrank a
                    // direct shortcut match for the same query.
                    let weighted = if field_text == &entry.app_label {
                        score - 120
                    } else {
                        score
                    };
                    best = Some(best.map_or(weighted, |b: i32| b.max(weighted)));
                }
            }
        }
        if let Some(score) = best {
            scored.push((score, entry.rank, entry.label.as_str(), entry.key.as_str()));
        }
    }
    scored.sort_by(|a, b| {
        b.0.cmp(&a.0)
            .then_with(|| a.1.cmp(&b.1))
            .then_with(|| a.2.cmp(b.2))
    });
    scored.truncate(limit);
    scored
        .into_iter()
        .map(|(_, _, _, key)| key.to_string())
        .collect()
}

/// Clean one appfilter component value into `package/activity` form.
/// Packs write it as `ComponentInfo{package/activity}`, sometimes
/// with a leading dot on the activity, sometimes as a bare package.
fn clean_component(raw: &str) -> Option<String> {
    let mut value = raw.trim();
    if let Some(inner) = value
        .strip_prefix("ComponentInfo{")
        .and_then(|v| v.strip_suffix('}'))
    {
        value = inner.trim();
    }
    if value.is_empty() {
        return None;
    }
    if let Some((package, activity)) = value.split_once('/') {
        let package = package.trim();
        let activity = activity.trim();
        if package.is_empty() || activity.is_empty() {
            return None;
        }
        let activity = if let Some(short) = activity.strip_prefix('.') {
            format!("{package}.{short}")
        } else {
            activity.to_string()
        };
        Some(format!("{package}/{activity}"))
    } else {
        // Bare package mapping: keep it as a package-level fallback.
        Some(value.to_string())
    }
}

fn unescape_xml(value: &str) -> String {
    value
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&amp;", "&")
}

/// Extract one attribute value from a tag body, either quote style.
fn attribute(tag: &str, name: &str) -> Option<String> {
    for quote in ['"', '\''] {
        let needle = format!("{name}={quote}");
        if let Some(start) = tag.find(&needle) {
            let rest = &tag[start + needle.len()..];
            if let Some(end) = rest.find(quote) {
                return Some(unescape_xml(&rest[..end]));
            }
        }
    }
    None
}

/// Parse an icon pack mapping into component to drawable name.
///
/// Accepts both forms the shell can produce: raw mapping XML text
/// (from a pack asset) with `item` elements carrying `component` and
/// `drawable` attributes, and plain tab-separated pairs (from a
/// compiled XML resource the shell walked with the platform parser).
/// First mapping for a component wins, matching pack expectations.
pub fn parse_appfilter(text: &str) -> BTreeMap<String, String> {
    let mut map: BTreeMap<String, String> = BTreeMap::new();
    let mut insert = |component: &str, drawable: &str| {
        if let Some(clean) = clean_component(component) {
            let drawable = drawable.trim();
            if !drawable.is_empty() {
                map.entry(clean).or_insert_with(|| drawable.to_string());
            }
        }
    };
    if text.contains('<') {
        // Small hand parser: mapping files are flat item lists, a
        // full XML parser dependency would outweigh the feature.
        let mut rest = text;
        while let Some(start) = rest.find("<item") {
            rest = &rest[start..];
            let Some(end) = rest.find('>') else { break };
            let tag = &rest[..end];
            if let (Some(component), Some(drawable)) =
                (attribute(tag, "component"), attribute(tag, "drawable"))
            {
                insert(&component, &drawable);
            }
            rest = &rest[end..];
        }
    } else {
        for line in text.lines() {
            if let Some((component, drawable)) = line.split_once('\t') {
                insert(component, drawable);
            }
        }
    }
    map
}

/// Serialize a parsed mapping as tab-separated lines for the shell.
pub fn appfilter_to_text(map: &BTreeMap<String, String>) -> String {
    let mut out = String::new();
    for (component, drawable) in map {
        out.push_str(&format!("{component}\t{drawable}\n"));
    }
    out
}

/// Reduce active notifications to badge counts per package.
///
/// Input lines are `package, is-group-summary` tab-separated, as the
/// listener shell enumerates them. Group summaries are excluded so a
/// bundled conversation counts its messages, not itself plus them.
/// The launcher's own package never badges itself.
pub fn badge_counts(text: &str, own_package: &str) -> BTreeMap<String, u32> {
    let mut counts: BTreeMap<String, u32> = BTreeMap::new();
    for line in text.lines() {
        let mut fields = line.split('\t');
        let Some(package) = fields.next() else {
            continue;
        };
        let package = package.trim();
        if package.is_empty() || package == own_package {
            continue;
        }
        let is_summary = fields.next().map(str::trim) == Some("1");
        if is_summary {
            continue;
        }
        *counts.entry(package.to_string()).or_insert(0) += 1;
    }
    counts
}

/// Serialize badge counts as tab-separated lines for the shell.
pub fn badge_counts_to_text(counts: &BTreeMap<String, u32>) -> String {
    let mut out = String::new();
    for (package, count) in counts {
        out.push_str(&format!("{package}\t{count}\n"));
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn shortcut(key: &str, label: &str, app: &str, rank: i32) -> ShortcutEntry {
        ShortcutEntry {
            key: key.to_string(),
            label: label.to_string(),
            long_label: String::new(),
            app_label: app.to_string(),
            rank,
        }
    }

    #[test]
    fn shortcut_search_matches_russian_and_layout() {
        let entries = vec![
            shortcut("tg|new", "Новое сообщение", "Telegram", 0),
            shortcut("tg|saved", "Избранное", "Telegram", 1),
            shortcut("cam|video", "Видео", "Камера", 0),
        ];
        assert_eq!(search_shortcuts("сообщ", &entries, 5), vec!["tg|new"]);
        // Wrong layout for the Russian word for video.
        assert_eq!(search_shortcuts("dbltj", &entries, 5), vec!["cam|video"]);
        assert!(search_shortcuts("", &entries, 5).is_empty());
        assert!(search_shortcuts("zzzz", &entries, 5).is_empty());
    }

    #[test]
    fn shortcut_label_beats_app_label_and_rank_breaks_ties() {
        let entries = vec![
            shortcut("a|1", "Открыть", "Почта", 5),
            shortcut("a|2", "Почта входящие", "Почта", 9),
            shortcut("b|1", "Почта", "Другое", 0),
        ];
        let hits = search_shortcuts("почта", &entries, 5);
        assert_eq!(hits.first().map(String::as_str), Some("b|1"));
        assert_eq!(hits.last().map(String::as_str), Some("a|1"));
    }

    #[test]
    fn shortcut_block_parsing_skips_garbage() {
        let text =
            "k1\tМетка\tДлинная\tПриложение\t2\nbroken line\n\t\t\t\t\nk2\tВторая\t\tApp\tx\n";
        let parsed = parse_shortcuts(text);
        assert_eq!(parsed.len(), 2);
        assert_eq!(parsed[0].rank, 2);
        assert_eq!(parsed[1].rank, 0);
    }

    #[test]
    fn appfilter_xml_parses_component_forms() {
        let xml = r#"<?xml version="1.0"?>
            <resources>
              <item component="ComponentInfo{org.telegram.messenger/org.telegram.ui.LaunchActivity}" drawable="telegram" />
              <item drawable='camera' component="ComponentInfo{com.android.camera2/.CameraActivity}" />
              <item component="com.example.bare" drawable="bare" />
              <item component="ComponentInfo{org.telegram.messenger/org.telegram.ui.LaunchActivity}" drawable="duplicate" />
              <scale factor="1.0" />
            </resources>"#;
        let map = parse_appfilter(xml);
        assert_eq!(
            map["org.telegram.messenger/org.telegram.ui.LaunchActivity"],
            "telegram"
        );
        assert_eq!(
            map["com.android.camera2/com.android.camera2.CameraActivity"],
            "camera"
        );
        assert_eq!(map["com.example.bare"], "bare");
        assert_eq!(map.len(), 3);
    }

    #[test]
    fn appfilter_pairs_parse_and_serialize() {
        let pairs = "ComponentInfo{a.b/a.b.Main}\tab_main\nc.d\tcd\nbad line\n";
        let map = parse_appfilter(pairs);
        assert_eq!(map["a.b/a.b.Main"], "ab_main");
        let text = appfilter_to_text(&map);
        assert!(text.contains("a.b/a.b.Main\tab_main\n"));
        assert!(text.contains("c.d\tcd\n"));
    }

    #[test]
    fn badges_exclude_summaries_and_self() {
        let text = "org.telegram.messenger\t0\norg.telegram.messenger\t0\n\
                    org.telegram.messenger\t1\ncom.mail\t0\n\
                    dev.n3vzery.rustylauncher\t0\n\n";
        let counts = badge_counts(text, "dev.n3vzery.rustylauncher");
        assert_eq!(counts["org.telegram.messenger"], 2);
        assert_eq!(counts["com.mail"], 1);
        assert_eq!(counts.len(), 2);
        assert!(badge_counts_to_text(&counts).contains("com.mail\t1\n"));
    }
}
