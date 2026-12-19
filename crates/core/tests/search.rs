use rusty_launcher_core::normalize::{
    normalize, query_variants, swap_keyboard_layout, transliterate_ru_to_latin,
};
use rusty_launcher_core::score::fuzzy_score;
use rusty_launcher_core::{AppEntry, SearchIndex};

const NOW: u64 = 1_800_000_000; // fixed "now" so ranking is deterministic
const DAY: u64 = 86_400;

fn sample_index() -> SearchIndex {
    SearchIndex::new(vec![
        AppEntry::new("Telegram", "org.telegram.messenger")
            .with_aliases(&["tg", "телега"])
            .with_usage(120, NOW - 3600),
        AppEntry::new("YouTube", "com.google.android.youtube").with_usage(80, NOW - DAY),
        AppEntry::new("Яндекс Музыка", "ru.yandex.music").with_usage(30, NOW - 2 * DAY),
        AppEntry::new("Ёлка", "com.example.elka"),
        AppEntry::new("Settings", "com.android.settings")
            .with_aliases(&["настройки"])
            .with_usage(10, NOW - 30 * DAY),
        AppEntry::new("Tetris Game", "com.example.tetris"),
        AppEntry::new("Привет", "com.example.privet"),
        AppEntry::new("Hello World", "com.example.hello"),
        AppEntry::new("Camera", "com.android.camera").with_usage(50, NOW - 2 * 3600),
        AppEntry::new("Calculator", "com.android.calculator"),
    ])
}

fn top_package(index: &SearchIndex, query: &str) -> String {
    index
        .search(query, NOW, 10)
        .first()
        .map(|hit| hit.entry.package.clone())
        .unwrap_or_default()
}

#[test]
fn normalize_folds_case_yo_and_punctuation() {
    assert_eq!(normalize("  Ёлка!! "), "елка");
    assert_eq!(normalize("YouTube  Music"), "youtube music");
    assert_eq!(normalize("Café"), "cafe");
    assert_eq!(normalize(""), "");
}

#[test]
fn transliteration_maps_russian_to_latin() {
    assert_eq!(transliterate_ru_to_latin("яндекс"), "yandeks");
    assert_eq!(transliterate_ru_to_latin("музыка"), "muzyka");
    assert_eq!(transliterate_ru_to_latin("елка"), "elka");
    assert_eq!(transliterate_ru_to_latin("щетка"), "shchetka");
}

#[test]
fn keyboard_layout_swap_both_directions() {
    // Latin keys pressed while meaning Russian, and the reverse.
    assert_eq!(swap_keyboard_layout("ghbdtn"), "привет");
    assert_eq!(swap_keyboard_layout("руддщ"), "hello");
}

#[test]
fn query_variants_cover_translit_and_layout() {
    let variants = query_variants("яндекс");
    assert!(variants.contains(&"яндекс".to_string()));
    assert!(variants.contains(&"yandeks".to_string()));

    let variants = query_variants("ghbdtn");
    assert!(variants.contains(&"привет".to_string()));
}

#[test]
fn fuzzy_score_prefers_prefix_then_word_start_then_scattered() {
    let q: Vec<char> = "you".chars().collect();
    let prefix: Vec<char> = "youtube".chars().collect();
    let word_start: Vec<char> = "my youtube".chars().collect();
    let scattered: Vec<char> = "my yxxoxxu".chars().collect();

    let prefix_score = fuzzy_score(&q, &prefix).unwrap();
    let word_score = fuzzy_score(&q, &word_start).unwrap();
    let scattered_score = fuzzy_score(&q, &scattered).unwrap();
    assert!(prefix_score > word_score, "{prefix_score} vs {word_score}");
    assert!(
        word_score > scattered_score,
        "{word_score} vs {scattered_score}"
    );
}

#[test]
fn fuzzy_score_rewards_word_initials() {
    let q: Vec<char> = "ym".chars().collect();
    let initials: Vec<char> = "yandex music".chars().collect();
    let buried: Vec<char> = "yandexxmusic".chars().collect();
    assert!(fuzzy_score(&q, &initials).unwrap() > fuzzy_score(&q, &buried).unwrap());
}

#[test]
fn fuzzy_score_rejects_non_subsequence() {
    let q: Vec<char> = "xyz".chars().collect();
    let target: Vec<char> = "youtube".chars().collect();
    assert_eq!(fuzzy_score(&q, &target), None);
}

#[test]
fn exact_and_prefix_queries_find_the_app() {
    let index = sample_index();
    assert_eq!(top_package(&index, "telegram"), "org.telegram.messenger");
    assert_eq!(top_package(&index, "tele"), "org.telegram.messenger");
    assert_eq!(top_package(&index, "you"), "com.google.android.youtube");
}

#[test]
fn abbreviation_and_alias_queries_find_the_app() {
    let index = sample_index();
    assert_eq!(top_package(&index, "tg"), "org.telegram.messenger");
    assert_eq!(top_package(&index, "телега"), "org.telegram.messenger");
    assert_eq!(top_package(&index, "настройки"), "com.android.settings");
}

#[test]
fn latin_query_matches_cyrillic_label_via_transliteration() {
    let index = sample_index();
    assert_eq!(top_package(&index, "yandeks"), "ru.yandex.music");
    assert_eq!(top_package(&index, "muzyka"), "ru.yandex.music");
    assert_eq!(top_package(&index, "elka"), "com.example.elka");
}

#[test]
fn cyrillic_query_matches_cyrillic_label() {
    let index = sample_index();
    assert_eq!(top_package(&index, "яндекс"), "ru.yandex.music");
    assert_eq!(top_package(&index, "ёлка"), "com.example.elka");
}

#[test]
fn wrong_layout_query_still_finds_the_app() {
    let index = sample_index();
    // "привет" typed on a Latin layout, "hello" typed on a Russian one.
    assert_eq!(top_package(&index, "ghbdtn"), "com.example.privet");
    assert_eq!(top_package(&index, "руддщ"), "com.example.hello");
}

#[test]
fn package_tail_is_searchable() {
    let index = sample_index();
    assert_eq!(top_package(&index, "messenger"), "org.telegram.messenger");
}

#[test]
fn no_match_returns_empty() {
    let index = sample_index();
    assert!(index.search("qqqqzz", NOW, 10).is_empty());
}

#[test]
fn empty_query_orders_by_frequency_and_recency() {
    let index = sample_index();
    let hits = index.search("", NOW, 3);
    assert_eq!(hits.len(), 3);
    // Telegram: most launches and launched an hour ago.
    assert_eq!(hits[0].entry.package, "org.telegram.messenger");
}

#[test]
fn frequency_breaks_a_match_tie() {
    let index = SearchIndex::new(vec![
        AppEntry::new("Notes", "com.example.notes.plain"),
        AppEntry::new("Notes", "com.example.notes.used").with_usage(40, NOW - DAY),
    ]);
    assert_eq!(top_package(&index, "notes"), "com.example.notes.used");
}

#[test]
fn recency_breaks_a_match_tie() {
    let index = SearchIndex::new(vec![
        AppEntry::new("Notes", "com.example.notes.old").with_usage(5, NOW - 60 * DAY),
        AppEntry::new("Notes", "com.example.notes.fresh").with_usage(5, NOW - 3600),
    ]);
    assert_eq!(top_package(&index, "notes"), "com.example.notes.fresh");
}

#[test]
fn exact_match_beats_a_heavily_used_fuzzy_match() {
    let index = SearchIndex::new(vec![
        AppEntry::new("Camera", "com.example.camera"),
        AppEntry::new("Cam Scanner Pro Max", "com.example.camscanner").with_usage(500, NOW - 60),
    ]);
    assert_eq!(top_package(&index, "camera"), "com.example.camera");
}

#[test]
fn record_launch_updates_ranking() {
    let mut index = SearchIndex::new(vec![
        AppEntry::new("Notes", "com.example.notes.a"),
        AppEntry::new("Notes", "com.example.notes.b"),
    ]);
    assert!(index.record_launch("com.example.notes.b", NOW));
    assert!(!index.record_launch("com.example.missing", NOW));
    assert_eq!(top_package(&index, "notes"), "com.example.notes.b");
}

#[test]
fn limit_is_respected() {
    let index = sample_index();
    assert_eq!(index.search("a", NOW, 2).len(), 2);
    assert!(index.search("a", NOW, 0).is_empty());
}

#[test]
fn search_over_500_apps_stays_correct() {
    let mut entries: Vec<AppEntry> = (0..600)
        .map(|i| AppEntry::new(format!("Filler App {i}"), format!("com.example.filler{i}")))
        .collect();
    entries.push(AppEntry::new("Telegram", "org.telegram.messenger"));
    let index = SearchIndex::new(entries);
    assert_eq!(index.len(), 601);
    assert_eq!(top_package(&index, "telegram"), "org.telegram.messenger");
    assert_eq!(top_package(&index, "tg"), "org.telegram.messenger");
}
