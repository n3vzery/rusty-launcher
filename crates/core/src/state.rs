//! Launcher state model: favorites, dock, tags, hidden apps, custom
//! names, and settings, plus its versioned serialization.
//!
//! The model and the format live in the Rust core. The Kotlin shell
//! only stores the opaque string this module produces (SharedPreferences
//! file IO) and sends operations back through the JNI bridge, so the
//! state logic is unit-tested here and identical on every platform.
//!
//! Format v1, one record per line, tab-separated, fields escaped with
//! backslash for tab, newline and backslash itself:
//!
//! ```text
//! v1
//! fav\t<item-key>
//! dock\t<slot-index>\t<item-key>
//! hidden\t<item-key>
//! name\t<item-key>\t<custom label>
//! tag\t<tag name>
//! assign\t<item-key>\t<tag name>
//! setting\t<key>\t<value>
//! widget\t<app-widget-id>\t<provider component>\t<height dp>
//! ```
//!
//! Item keys are `profile|package|activity` so work-profile copies of
//! the same app stay distinct when profiles land. Unknown lines are
//! ignored on parse, so newer formats degrade instead of crashing.

use std::collections::BTreeMap;

/// Dock slots. Four matches the default grid width; the shell renders
/// empty slots as add targets.
pub const DOCK_SLOTS: usize = 4;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct LauncherState {
    /// Favorite item keys, manual order first as stored.
    pub favorites: Vec<String>,
    /// Dock slots, exactly [`DOCK_SLOTS`] long, empty string for free.
    pub dock: Vec<String>,
    /// Hidden item keys, sorted for stable serialization.
    pub hidden: Vec<String>,
    /// Custom labels by item key.
    pub custom_names: BTreeMap<String, String>,
    /// Tag names in creation order.
    pub tags: Vec<String>,
    /// Item key to its tag names.
    pub assignments: BTreeMap<String, Vec<String>>,
    /// Settings values; defaults come from [`default_settings`].
    pub settings: BTreeMap<String, String>,
    /// Hosted widgets in panel order.
    pub widgets: Vec<WidgetRecord>,
}

/// One hosted app widget: platform id, provider component in
/// `package/class` form, and the panel height the user chose.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct WidgetRecord {
    pub id: i32,
    pub provider: String,
    pub height_dp: i32,
}

impl Default for LauncherState {
    fn default() -> Self {
        Self {
            favorites: Vec::new(),
            dock: vec![String::new(); DOCK_SLOTS],
            hidden: Vec::new(),
            custom_names: BTreeMap::new(),
            tags: Vec::new(),
            assignments: BTreeMap::new(),
            settings: default_settings(),
            widgets: Vec::new(),
        }
    }
}

/// Settings defaults, owned by the core so the shell never hardcodes
/// product decisions. Keys are stable strings.
pub fn default_settings() -> BTreeMap<String, String> {
    let mut settings = BTreeMap::new();
    settings.insert("dock_enabled".to_string(), "1".to_string());
    settings.insert("columns".to_string(), "4".to_string());
    settings.insert("icon_size".to_string(), "56".to_string());
    settings.insert("show_labels".to_string(), "1".to_string());
    settings.insert("scrim".to_string(), "35".to_string());
    settings.insert("favorites_rows".to_string(), "2".to_string());
    settings.insert("icon_pack".to_string(), String::new());
    settings.insert("badges_enabled".to_string(), "0".to_string());
    settings.insert("language".to_string(), "en".to_string());
    settings.insert("clock_seconds".to_string(), "1".to_string());
    settings
}

fn escape(field: &str) -> String {
    field
        .replace('\\', "\\\\")
        .replace('\t', "\\t")
        .replace('\n', "\\n")
}

fn unescape(field: &str) -> String {
    let mut out = String::with_capacity(field.len());
    let mut chars = field.chars();
    while let Some(c) = chars.next() {
        if c == '\\' {
            match chars.next() {
                Some('t') => out.push('\t'),
                Some('n') => out.push('\n'),
                Some(other) => out.push(other),
                None => out.push('\\'),
            }
        } else {
            out.push(c);
        }
    }
    out
}

impl LauncherState {
    /// Parse a stored state string. Empty or garbage input yields the
    /// default state: a home screen must boot no matter what is on
    /// disk.
    pub fn parse(text: &str) -> Self {
        let mut state = LauncherState::default();
        for line in text.lines() {
            let fields: Vec<String> = line.split('\t').map(unescape).collect();
            match fields.first().map(String::as_str) {
                Some("fav") if fields.len() == 2 => {
                    if !state.favorites.contains(&fields[1]) {
                        state.favorites.push(fields[1].clone());
                    }
                }
                Some("dock") if fields.len() == 3 => {
                    if let Ok(slot) = fields[1].parse::<usize>() {
                        if slot < DOCK_SLOTS {
                            state.dock[slot] = fields[2].clone();
                        }
                    }
                }
                Some("hidden") if fields.len() == 2 => {
                    if !state.hidden.contains(&fields[1]) {
                        state.hidden.push(fields[1].clone());
                    }
                }
                Some("name") if fields.len() == 3 => {
                    state
                        .custom_names
                        .insert(fields[1].clone(), fields[2].clone());
                }
                Some("tag") if fields.len() == 2 => {
                    if !state.tags.contains(&fields[1]) {
                        state.tags.push(fields[1].clone());
                    }
                }
                Some("assign") if fields.len() == 3 => {
                    let entry = state.assignments.entry(fields[1].clone()).or_default();
                    if !entry.contains(&fields[2]) {
                        entry.push(fields[2].clone());
                    }
                    if !state.tags.contains(&fields[2]) {
                        state.tags.push(fields[2].clone());
                    }
                }
                Some("setting") if fields.len() == 3 => {
                    state.settings.insert(fields[1].clone(), fields[2].clone());
                }
                Some("widget") if fields.len() == 4 => {
                    if let Ok(id) = fields[1].parse::<i32>() {
                        if id > 0 && !state.widgets.iter().any(|w| w.id == id) {
                            state.widgets.push(WidgetRecord {
                                id,
                                provider: fields[2].clone(),
                                height_dp: fields[3].parse().unwrap_or(160).clamp(60, 600),
                            });
                        }
                    }
                }
                _ => {}
            }
        }
        state.hidden.sort();
        state
    }

    pub fn serialize(&self) -> String {
        let mut out = String::from("v1\n");
        for key in &self.favorites {
            out.push_str(&format!("fav\t{}\n", escape(key)));
        }
        for (slot, key) in self.dock.iter().enumerate() {
            if !key.is_empty() {
                out.push_str(&format!("dock\t{slot}\t{}\n", escape(key)));
            }
        }
        for key in &self.hidden {
            out.push_str(&format!("hidden\t{}\n", escape(key)));
        }
        for (key, name) in &self.custom_names {
            out.push_str(&format!("name\t{}\t{}\n", escape(key), escape(name)));
        }
        for tag in &self.tags {
            out.push_str(&format!("tag\t{}\n", escape(tag)));
        }
        for (key, tags) in &self.assignments {
            for tag in tags {
                out.push_str(&format!("assign\t{}\t{}\n", escape(key), escape(tag)));
            }
        }
        for (key, value) in &self.settings {
            out.push_str(&format!("setting\t{}\t{}\n", escape(key), escape(value)));
        }
        for widget in &self.widgets {
            out.push_str(&format!(
                "widget\t{}\t{}\t{}\n",
                widget.id,
                escape(&widget.provider),
                widget.height_dp
            ));
        }
        out
    }

    pub fn is_favorite(&self, key: &str) -> bool {
        self.favorites.iter().any(|k| k == key)
    }

    pub fn toggle_favorite(&mut self, key: &str) {
        if let Some(pos) = self.favorites.iter().position(|k| k == key) {
            self.favorites.remove(pos);
        } else {
            self.favorites.push(key.to_string());
        }
    }

    /// Move a favorite one step left (-1) or right (+1), clamped.
    pub fn move_favorite(&mut self, key: &str, direction: i32) {
        if let Some(pos) = self.favorites.iter().position(|k| k == key) {
            let target = pos as i32 + direction.signum();
            if target >= 0 && (target as usize) < self.favorites.len() {
                self.favorites.swap(pos, target as usize);
            }
        }
    }

    pub fn is_hidden(&self, key: &str) -> bool {
        self.hidden.iter().any(|k| k == key)
    }

    pub fn toggle_hidden(&mut self, key: &str) {
        if let Some(pos) = self.hidden.iter().position(|k| k == key) {
            self.hidden.remove(pos);
        } else {
            self.hidden.push(key.to_string());
            self.hidden.sort();
        }
    }

    /// Set or clear (empty name) a custom label.
    pub fn rename(&mut self, key: &str, name: &str) {
        let name = name.trim();
        if name.is_empty() {
            self.custom_names.remove(key);
        } else {
            self.custom_names.insert(key.to_string(), name.to_string());
        }
    }

    pub fn create_tag(&mut self, tag: &str) {
        let tag = tag.trim();
        if !tag.is_empty() && !self.tags.iter().any(|t| t == tag) {
            self.tags.push(tag.to_string());
        }
    }

    pub fn delete_tag(&mut self, tag: &str) {
        self.tags.retain(|t| t != tag);
        for tags in self.assignments.values_mut() {
            tags.retain(|t| t != tag);
        }
        self.assignments.retain(|_, tags| !tags.is_empty());
    }

    pub fn rename_tag(&mut self, old: &str, new: &str) {
        let new = new.trim();
        if new.is_empty() || old == new {
            return;
        }
        for tag in self.tags.iter_mut() {
            if tag == old {
                *tag = new.to_string();
            }
        }
        self.tags.dedup();
        for tags in self.assignments.values_mut() {
            for tag in tags.iter_mut() {
                if tag == old {
                    *tag = new.to_string();
                }
            }
            tags.dedup();
        }
    }

    pub fn toggle_tag(&mut self, key: &str, tag: &str) {
        self.create_tag(tag);
        let entry = self.assignments.entry(key.to_string()).or_default();
        if let Some(pos) = entry.iter().position(|t| t == tag) {
            entry.remove(pos);
        } else {
            entry.push(tag.to_string());
        }
        if entry.is_empty() {
            self.assignments.remove(key);
        }
    }

    pub fn tags_of(&self, key: &str) -> Vec<String> {
        self.assignments.get(key).cloned().unwrap_or_default()
    }

    /// Put an item into a dock slot, removing it from any other slot
    /// so an app never appears twice in the dock. Empty key clears.
    pub fn set_dock(&mut self, slot: usize, key: &str) {
        if slot >= DOCK_SLOTS {
            return;
        }
        for existing in self.dock.iter_mut() {
            if existing == key && !key.is_empty() {
                existing.clear();
            }
        }
        self.dock[slot] = key.to_string();
    }

    /// Drop an item onto the favorites list at `index`: reorder when it
    /// is already a favorite, insert when it comes from the dock (its
    /// dock slot clears) or from anywhere else. Index clamps to the
    /// end, so dropping past the last icon appends.
    pub fn drop_on_favorites(&mut self, key: &str, index: usize) {
        if key.is_empty() {
            return;
        }
        for slot in self.dock.iter_mut() {
            if slot == key {
                slot.clear();
            }
        }
        if let Some(pos) = self.favorites.iter().position(|k| k == key) {
            self.favorites.remove(pos);
        }
        let target = index.min(self.favorites.len());
        self.favorites.insert(target, key.to_string());
    }

    /// Drop an item onto a dock slot. A displaced occupant moves to
    /// favorites so a drop never silently unpins an app; dropping a
    /// dock app onto another slot swaps the two.
    pub fn drop_on_dock(&mut self, key: &str, slot: usize) {
        if key.is_empty() || slot >= DOCK_SLOTS {
            return;
        }
        if let Some(from) = self.dock.iter().position(|k| k == key) {
            self.dock.swap(from, slot);
            return;
        }
        let displaced = self.dock[slot].clone();
        self.favorites.retain(|k| k != key);
        self.dock[slot] = key.to_string();
        if !displaced.is_empty() && !self.favorites.contains(&displaced) {
            self.favorites.push(displaced);
        }
    }

    pub fn set_setting(&mut self, key: &str, value: &str) {
        self.settings.insert(key.to_string(), value.to_string());
    }

    pub fn setting(&self, key: &str) -> String {
        self.settings
            .get(key)
            .cloned()
            .or_else(|| default_settings().get(key).cloned())
            .unwrap_or_default()
    }

    /// Drop every reference to items that no longer exist, called
    /// after the app list loads so uninstalls leave no dangling pins,
    /// tags, hidden entries, names, or dock slots.
    pub fn prune(&mut self, existing_keys: &[String]) {
        let exists = |key: &str| existing_keys.iter().any(|k| k == key);
        self.favorites.retain(|k| exists(k));
        for slot in self.dock.iter_mut() {
            if !slot.is_empty() && !exists(slot) {
                slot.clear();
            }
        }
        self.hidden.retain(|k| exists(k));
        self.custom_names.retain(|k, _| exists(k));
        self.assignments.retain(|k, _| exists(k));
    }

    /// Add or replace a hosted widget, keeping panel order stable.
    pub fn add_widget(&mut self, id: i32, provider: &str, height_dp: i32) {
        if id <= 0 || provider.trim().is_empty() {
            return;
        }
        let record = WidgetRecord {
            id,
            provider: provider.trim().to_string(),
            height_dp: height_dp.clamp(60, 600),
        };
        if let Some(existing) = self.widgets.iter_mut().find(|w| w.id == id) {
            *existing = record;
        } else {
            self.widgets.push(record);
        }
    }

    pub fn remove_widget(&mut self, id: i32) {
        self.widgets.retain(|w| w.id != id);
    }

    pub fn set_widget_height(&mut self, id: i32, height_dp: i32) {
        if let Some(widget) = self.widgets.iter_mut().find(|w| w.id == id) {
            widget.height_dp = height_dp.clamp(60, 600);
        }
    }

    pub fn reset_widgets(&mut self) {
        self.widgets.clear();
    }

    pub fn reset_favorites(&mut self) {
        self.favorites.clear();
        self.dock = vec![String::new(); DOCK_SLOTS];
    }

    pub fn reset_tags(&mut self) {
        self.tags.clear();
        self.assignments.clear();
    }

    pub fn reset_hidden(&mut self) {
        self.hidden.clear();
    }

    pub fn reset_all(&mut self) {
        *self = LauncherState::default();
    }

    /// Apply a named operation from the shell and return the new
    /// serialized state. This is the coarse JNI surface: whole state
    /// in, whole state out, no per-item calls. Unknown operations
    /// return the state unchanged.
    pub fn apply_op(&mut self, op: &str, arg1: &str, arg2: &str) {
        match op {
            "toggle_fav" => self.toggle_favorite(arg1),
            "move_fav" => self.move_favorite(arg1, arg2.parse().unwrap_or(0)),
            "toggle_hidden" => self.toggle_hidden(arg1),
            "rename" => self.rename(arg1, arg2),
            "create_tag" => self.create_tag(arg1),
            "delete_tag" => self.delete_tag(arg1),
            "rename_tag" => self.rename_tag(arg1, arg2),
            "toggle_tag" => self.toggle_tag(arg1, arg2),
            "set_dock" => self.set_dock(arg1.parse().unwrap_or(usize::MAX), arg2),
            "drop_fav" => self.drop_on_favorites(arg1, arg2.parse().unwrap_or(usize::MAX)),
            "drop_dock" => self.drop_on_dock(arg1, arg2.parse().unwrap_or(usize::MAX)),
            "set_setting" => self.set_setting(arg1, arg2),
            "reset_favorites" => self.reset_favorites(),
            "reset_tags" => self.reset_tags(),
            "reset_hidden" => self.reset_hidden(),
            "reset_all" => self.reset_all(),
            "add_widget" => {
                // arg1: id, arg2: provider and height joined by a
                // newline, provider components never contain one.
                let mut parts = arg2.splitn(2, '\n');
                let provider = parts.next().unwrap_or("");
                let height = parts.next().and_then(|h| h.parse().ok()).unwrap_or(160);
                self.add_widget(arg1.parse().unwrap_or(0), provider, height);
            }
            "remove_widget" => self.remove_widget(arg1.parse().unwrap_or(0)),
            "set_widget_height" => {
                self.set_widget_height(arg1.parse().unwrap_or(0), arg2.parse().unwrap_or(160))
            }
            "reset_widgets" => self.reset_widgets(),
            "prune" => {
                let keys: Vec<String> = arg1
                    .lines()
                    .filter(|l| !l.is_empty())
                    .map(String::from)
                    .collect();
                self.prune(&keys);
            }
            _ => {}
        }
    }

    /// Answer a named query as tab-separated lines for the shell.
    /// Queries: favorites, dock, hidden, tags (name and item count),
    /// assignments, names, settings, widgets.
    pub fn query(&self, what: &str) -> String {
        let mut out = String::new();
        match what {
            "favorites" => {
                for key in &self.favorites {
                    out.push_str(&format!("{}\n", escape(key)));
                }
            }
            "dock" => {
                for key in &self.dock {
                    out.push_str(&format!("{}\n", escape(key)));
                }
            }
            "hidden" => {
                for key in &self.hidden {
                    out.push_str(&format!("{}\n", escape(key)));
                }
            }
            "tags" => {
                for tag in &self.tags {
                    let count = self
                        .assignments
                        .values()
                        .filter(|tags| tags.contains(tag))
                        .count();
                    out.push_str(&format!("{}\t{count}\n", escape(tag)));
                }
            }
            "assignments" => {
                for (key, tags) in &self.assignments {
                    for tag in tags {
                        out.push_str(&format!("{}\t{}\n", escape(key), escape(tag)));
                    }
                }
            }
            "names" => {
                for (key, name) in &self.custom_names {
                    out.push_str(&format!("{}\t{}\n", escape(key), escape(name)));
                }
            }
            "settings" => {
                for (key, value) in &self.settings {
                    out.push_str(&format!("{}\t{}\n", escape(key), escape(value)));
                }
            }
            "widgets" => {
                for widget in &self.widgets {
                    out.push_str(&format!(
                        "{}\t{}\t{}\n",
                        widget.id,
                        escape(&widget.provider),
                        widget.height_dp
                    ));
                }
            }
            _ => {}
        }
        out
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const KEY: &str = "0|org.telegram.messenger|org.telegram.ui.LaunchActivity";

    #[test]
    fn roundtrip_preserves_everything() {
        let mut state = LauncherState::default();
        state.toggle_favorite(KEY);
        state.set_dock(1, KEY);
        state.toggle_hidden("0|com.example|com.example.Main");
        state.rename(KEY, "Телега");
        state.toggle_tag(KEY, "чат");
        state.toggle_tag(KEY, "важное");
        state.set_setting("columns", "5");
        let parsed = LauncherState::parse(&state.serialize());
        assert_eq!(parsed, state);
    }

    #[test]
    fn garbage_input_boots_to_defaults() {
        let state = LauncherState::parse("not a state\n\x00\x01");
        assert!(state.favorites.is_empty());
        assert_eq!(state.setting("columns"), "4");
        assert_eq!(LauncherState::parse("").setting("dock_enabled"), "1");
    }

    #[test]
    fn favorites_toggle_and_move() {
        let mut state = LauncherState::default();
        state.toggle_favorite("a");
        state.toggle_favorite("b");
        state.move_favorite("b", -1);
        assert_eq!(state.favorites, vec!["b", "a"]);
        state.move_favorite("b", -1);
        assert_eq!(state.favorites, vec!["b", "a"]);
        state.toggle_favorite("b");
        assert_eq!(state.favorites, vec!["a"]);
    }

    #[test]
    fn dock_never_duplicates() {
        let mut state = LauncherState::default();
        state.set_dock(0, KEY);
        state.set_dock(2, KEY);
        assert_eq!(state.dock[0], "");
        assert_eq!(state.dock[2], KEY);
    }

    #[test]
    fn tags_assign_rename_delete() {
        let mut state = LauncherState::default();
        state.toggle_tag(KEY, "чат");
        state.toggle_tag("other", "чат");
        assert_eq!(state.tags_of(KEY), vec!["чат"]);
        state.rename_tag("чат", "мессенджеры");
        assert_eq!(state.tags_of(KEY), vec!["мессенджеры"]);
        state.delete_tag("мессенджеры");
        assert!(state.tags.is_empty());
        assert!(state.assignments.is_empty());
    }

    #[test]
    fn prune_drops_uninstalled() {
        let mut state = LauncherState::default();
        state.toggle_favorite(KEY);
        state.toggle_favorite("gone");
        state.set_dock(0, "gone");
        state.toggle_hidden("gone");
        state.rename("gone", "Ghost");
        state.toggle_tag("gone", "x");
        state.prune(&[KEY.to_string()]);
        assert_eq!(state.favorites, vec![KEY]);
        assert_eq!(state.dock[0], "");
        assert!(state.hidden.is_empty());
        assert!(state.custom_names.is_empty());
        assert!(state.assignments.is_empty());
    }

    #[test]
    fn ops_and_queries_for_the_shell() {
        let mut state = LauncherState::default();
        state.apply_op("toggle_fav", KEY, "");
        state.apply_op("toggle_tag", KEY, "чат");
        state.apply_op("set_setting", "scrim", "50");
        assert!(state.query("favorites").contains(KEY));
        assert!(state.query("tags").contains("чат\t1"));
        assert!(state.query("settings").contains("scrim\t50"));
        state.apply_op("unknown_op", KEY, "");
        assert!(state.is_favorite(KEY));
    }

    #[test]
    fn widgets_roundtrip_and_ops() {
        let mut state = LauncherState::default();
        state.apply_op("add_widget", "7", "com.clock/com.clock.Widget\n180");
        state.apply_op("add_widget", "9", "com.mail/com.mail.Widget\n9999");
        state.apply_op("set_widget_height", "7", "240");
        assert_eq!(state.widgets.len(), 2);
        assert_eq!(state.widgets[0].height_dp, 240);
        assert_eq!(state.widgets[1].height_dp, 600);
        let parsed = LauncherState::parse(&state.serialize());
        assert_eq!(parsed.widgets, state.widgets);
        assert!(parsed
            .query("widgets")
            .contains("7\tcom.clock/com.clock.Widget\t240"));
        let mut parsed = parsed;
        parsed.apply_op("remove_widget", "7", "");
        assert_eq!(parsed.widgets.len(), 1);
        parsed.apply_op("add_widget", "0", "bad\n100");
        assert_eq!(parsed.widgets.len(), 1);
    }

    #[test]
    fn drag_drop_between_favorites_and_dock() {
        let mut state = LauncherState::default();
        for key in ["a", "b", "c"] {
            state.toggle_favorite(key);
        }
        state.set_dock(0, "phone");
        // Reorder inside favorites.
        state.drop_on_favorites("c", 0);
        assert_eq!(state.favorites, vec!["c", "a", "b"]);
        // Favorite onto an occupied dock slot: occupant is preserved
        // in favorites, dropped app leaves favorites.
        state.drop_on_dock("a", 0);
        assert_eq!(state.dock[0], "a");
        assert_eq!(state.favorites, vec!["c", "b", "phone"]);
        // Dock app back to favorites clears its slot.
        state.drop_on_favorites("a", 1);
        assert_eq!(state.dock[0], "");
        assert_eq!(state.favorites, vec!["c", "a", "b", "phone"]);
        // Dock to dock swaps, out-of-range drops are ignored.
        state.set_dock(1, "cam");
        state.set_dock(3, "web");
        state.drop_on_dock("cam", 3);
        assert_eq!(state.dock[1], "web");
        assert_eq!(state.dock[3], "cam");
        state.drop_on_dock("cam", 99);
        assert_eq!(state.dock[3], "cam");
        state.apply_op("drop_fav", "phone", "0");
        assert_eq!(state.favorites[0], "phone");
        assert_eq!(state.setting("language"), "en");
        assert_eq!(state.setting("clock_seconds"), "1");
    }

    #[test]
    fn escaping_survives_tabs_and_newlines() {
        let mut state = LauncherState::default();
        state.rename(KEY, "a\tb\nc\\d");
        let parsed = LauncherState::parse(&state.serialize());
        assert_eq!(parsed.custom_names[KEY], "a\tb\nc\\d");
    }
}
