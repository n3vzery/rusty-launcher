//! Rusty Launcher search core.
//!
//! This crate is the platform-independent heart of the launcher: given the
//! list of installed apps it answers "what did the user mean by this
//! query" fast enough to run on every keystroke. It has no Android, UI or
//! I/O code: the native Android Views shell reaches it through the JNI
//! bridge crate, the same split Discord Phoenix uses on Android (shared
//! Rust core, OS-native views).
//!
//! Ranking combines three signals:
//!
//! - match quality: fuzzy subsequence score with prefix, word-start and
//!   consecutive bonuses (see [`score`]),
//! - frequency: apps launched often float up, with logarithmic weight so
//!   a heavily used app cannot bury an exact name match forever,
//! - recency: apps launched recently float up, decaying over about a
//!   week.
//!
//! Queries are understood in Russian and Latin, transliterated both ways
//! in effect (a Latin query matches a Cyrillic label and vice versa), and
//! a query typed in the wrong keyboard layout still finds its app.

pub mod calc;
pub mod extras;
pub mod normalize;
pub mod quick;
pub mod score;
pub mod state;

use normalize::{has_cyrillic, has_latin, normalize, query_variants, transliterate_ru_to_latin};
use score::fuzzy_score;

/// One installed app as the launcher knows it.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AppEntry {
    /// Display name, for example "Telegram" or a Russian label.
    pub label: String,
    /// Android package name, for example "org.telegram.messenger".
    pub package: String,
    /// Extra search terms: nicknames, abbreviations, former names.
    pub aliases: Vec<String>,
    /// How many times the user launched this app from the launcher.
    pub launch_count: u32,
    /// Unix seconds of the last launch, 0 when never launched.
    pub last_launched: u64,
}

impl AppEntry {
    pub fn new(label: impl Into<String>, package: impl Into<String>) -> Self {
        Self {
            label: label.into(),
            package: package.into(),
            aliases: Vec::new(),
            launch_count: 0,
            last_launched: 0,
        }
    }

    pub fn with_aliases(mut self, aliases: &[&str]) -> Self {
        self.aliases = aliases.iter().map(|a| a.to_string()).collect();
        self
    }

    pub fn with_usage(mut self, launch_count: u32, last_launched: u64) -> Self {
        self.launch_count = launch_count;
        self.last_launched = last_launched;
        self
    }
}

/// One search result: the app, its total ranking score and the raw match
/// score before frequency and recency were added.
#[derive(Debug, Clone, Copy)]
pub struct SearchHit<'a> {
    pub entry: &'a AppEntry,
    pub score: f64,
    pub match_score: i32,
}

/// One normalized searchable field plus its scripts, so a Cyrillic query
/// variant never scans Latin-only fields and vice versa.
struct Field {
    chars: Vec<char>,
    has_cyrillic: bool,
    has_latin: bool,
}

impl Field {
    fn new(chars: Vec<char>) -> Self {
        let text: String = chars.iter().collect();
        Self {
            has_cyrillic: has_cyrillic(&text),
            has_latin: has_latin(&text),
            chars,
        }
    }

    /// A variant can only match when every script it uses is present.
    fn can_match(&self, variant_cyrillic: bool, variant_latin: bool) -> bool {
        (!variant_cyrillic || self.has_cyrillic) && (!variant_latin || self.has_latin)
    }
}

/// Precomputed searchable form of one entry: normalized fields as char
/// vectors, so a keystroke never re-normalizes or re-allocates labels.
struct IndexedEntry {
    entry: AppEntry,
    fields: Vec<Field>,
}

/// The search index over all installed apps.
///
/// Build it once when the app list loads (and rebuild or patch it when
/// packages change), then call [`SearchIndex::search`] per keystroke.
pub struct SearchIndex {
    entries: Vec<IndexedEntry>,
}

impl SearchIndex {
    pub fn new(entries: Vec<AppEntry>) -> Self {
        let entries = entries
            .into_iter()
            .map(|entry| {
                let fields = searchable_fields(&entry);
                IndexedEntry { entry, fields }
            })
            .collect();
        Self { entries }
    }

    pub fn len(&self) -> usize {
        self.entries.len()
    }

    pub fn is_empty(&self) -> bool {
        self.entries.is_empty()
    }

    /// Record a launch so frequency and recency ranking stay current.
    /// Returns false when the package is not in the index.
    pub fn record_launch(&mut self, package: &str, now_unix: u64) -> bool {
        match self.entries.iter_mut().find(|e| e.entry.package == package) {
            Some(indexed) => {
                indexed.entry.launch_count = indexed.entry.launch_count.saturating_add(1);
                indexed.entry.last_launched = now_unix;
                true
            }
            None => false,
        }
    }

    /// Search apps by a raw user query.
    ///
    /// `now_unix` is the current time in Unix seconds, passed in so the
    /// core stays deterministic and testable. An empty query returns the
    /// most relevant apps by frequency and recency alone, which is what
    /// an app drawer wants to show before the user types anything.
    /// Results are sorted best first and truncated to `limit`.
    pub fn search(&self, raw_query: &str, now_unix: u64, limit: usize) -> Vec<SearchHit<'_>> {
        if limit == 0 {
            return Vec::new();
        }
        // Each variant with its scripts, for the field pre-filter.
        let variants: Vec<(Vec<char>, bool, bool)> = query_variants(raw_query)
            .iter()
            .map(|v| (v.chars().collect(), has_cyrillic(v), has_latin(v)))
            .collect();

        let mut hits: Vec<SearchHit<'_>> = Vec::new();
        for indexed in &self.entries {
            let usage = usage_bonus(&indexed.entry, now_unix);
            if variants.is_empty() {
                hits.push(SearchHit {
                    entry: &indexed.entry,
                    score: usage,
                    match_score: 0,
                });
                continue;
            }
            // Best score over every query variant and every field. The
            // label is field zero; aliases and the package tail can only
            // help an app be found, never hurt it.
            let mut best: Option<i32> = None;
            for (variant, variant_cyrillic, variant_latin) in &variants {
                for field in &indexed.fields {
                    if !field.can_match(*variant_cyrillic, *variant_latin) {
                        continue;
                    }
                    if let Some(score) = fuzzy_score(variant, &field.chars) {
                        best = Some(best.map_or(score, |b: i32| b.max(score)));
                    }
                }
            }
            if let Some(match_score) = best {
                hits.push(SearchHit {
                    entry: &indexed.entry,
                    score: match_score as f64 + usage,
                    match_score,
                });
            }
        }

        let by_rank = |a: &SearchHit<'_>, b: &SearchHit<'_>| {
            b.score
                .partial_cmp(&a.score)
                .unwrap_or(std::cmp::Ordering::Equal)
                .then_with(|| a.entry.label.cmp(&b.entry.label))
                .then_with(|| a.entry.package.cmp(&b.entry.package))
        };
        if hits.len() > limit {
            // Keep only the top `limit` before sorting: a one-letter query
            // can match most of the drawer, and the UI shows a page of it.
            hits.select_nth_unstable_by(limit - 1, by_rank);
            hits.truncate(limit);
        }
        hits.sort_by(by_rank);
        hits
    }
}

/// Normalized searchable fields for one entry: the label, its Latin
/// transliteration when Cyrillic, every alias (plus transliteration), and
/// the last package segment ("messenger" for org.telegram.messenger).
fn searchable_fields(entry: &AppEntry) -> Vec<Field> {
    let mut fields: Vec<Field> = Vec::new();
    let mut push_field = |text: &str| {
        let normalized = normalize(text);
        if normalized.is_empty() {
            return;
        }
        let chars: Vec<char> = normalized.chars().collect();
        if !fields.iter().any(|f| f.chars == chars) {
            fields.push(Field::new(chars));
        }
        if has_cyrillic(&normalized) {
            let latin: Vec<char> = transliterate_ru_to_latin(&normalized).chars().collect();
            if !fields.iter().any(|f| f.chars == latin) {
                fields.push(Field::new(latin));
            }
        }
    };

    push_field(&entry.label);
    for alias in &entry.aliases {
        push_field(alias);
    }
    if let Some(tail) = entry.package.rsplit('.').next() {
        push_field(tail);
    }
    fields
}

/// Frequency plus recency bonus, in the same units as the match score.
///
/// Frequency is logarithmic: the jump from 0 to 10 launches matters far
/// more than from 100 to 110. Recency decays exponentially with a
/// half-life of about five days and is capped, so a just-launched app
/// gets a noticeable but not overwhelming push.
fn usage_bonus(entry: &AppEntry, now_unix: u64) -> f64 {
    let frequency = (1.0 + entry.launch_count as f64).ln() * 8.0;
    let recency = if entry.last_launched == 0 || now_unix <= entry.last_launched {
        // Never launched, or a clock that moved backwards: no bonus, but
        // a future timestamp still counts as "just now" when it is close.
        if entry.last_launched != 0 && entry.last_launched - now_unix < 3600 {
            20.0
        } else {
            0.0
        }
    } else {
        let age_days = (now_unix - entry.last_launched) as f64 / 86_400.0;
        20.0 * (-age_days / 7.0).exp()
    };
    frequency + recency
}
