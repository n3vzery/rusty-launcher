//! Search benchmark over a synthetic app set.
//!
//! Run with: cargo run --release --example bench_search
//!
//! Builds 1200 synthetic apps (English and Russian labels, aliases,
//! usage history), then times realistic queries: exact names, prefixes,
//! abbreviations, transliteration and wrong-keyboard-layout input. The
//! point is the per-keystroke cost, so each query is run many times and
//! reported as average microseconds.

use std::hint::black_box;
use std::time::Instant;

use rusty_launcher_core::{AppEntry, SearchIndex};

const NOW: u64 = 1_800_000_000;
const APP_COUNT: usize = 1200;
const ROUNDS: usize = 200;

/// Tiny deterministic PRNG (xorshift64) so the synthetic set is identical
/// on every run and numbers are comparable between runs.
struct Rng(u64);

impl Rng {
    fn next(&mut self) -> u64 {
        let mut x = self.0;
        x ^= x << 13;
        x ^= x >> 7;
        x ^= x << 17;
        self.0 = x;
        x
    }

    fn pick<'a>(&mut self, items: &[&'a str]) -> &'a str {
        items[(self.next() % items.len() as u64) as usize]
    }
}

fn synthetic_apps() -> Vec<AppEntry> {
    let first_en = [
        "Super", "Mega", "Quick", "Smart", "Pro", "Ultra", "Turbo", "Happy", "Blue", "Red",
        "Golden", "Silent", "Rapid", "Crystal", "Pixel", "Nova", "Echo", "Orbit", "Vertex",
        "Lunar",
    ];
    let second_en = [
        "Chat", "Music", "Photo", "Video", "Notes", "Files", "Browser", "Mail", "Maps", "Weather",
        "Clock", "Camera", "Gallery", "Player", "Reader", "Wallet", "Health", "Fitness", "News",
        "Games",
    ];
    let first_ru = [
        "Быстрый",
        "Умный",
        "Новый",
        "Добрый",
        "Яркий",
        "Тихий",
        "Верный",
        "Северный",
        "Южный",
        "Восточный",
    ];
    let second_ru = [
        "Чат",
        "Музыка",
        "Фото",
        "Видео",
        "Заметки",
        "Файлы",
        "Почта",
        "Карты",
        "Погода",
        "Камера",
    ];

    let mut rng = Rng(0x9E37_79B9_7F4A_7C15);
    let mut apps = Vec::with_capacity(APP_COUNT + 4);
    for i in 0..APP_COUNT {
        let label = if i % 3 == 0 {
            format!("{} {}", rng.pick(&first_ru), rng.pick(&second_ru))
        } else {
            format!("{} {}", rng.pick(&first_en), rng.pick(&second_en))
        };
        let launch_count = (rng.next() % 200) as u32;
        let last_launched = NOW - (rng.next() % (30 * 86_400));
        apps.push(
            AppEntry::new(label, format!("com.example.app{i}"))
                .with_usage(launch_count, last_launched),
        );
    }
    // A few recognizable apps so the printed top hits are readable.
    apps.push(
        AppEntry::new("Telegram", "org.telegram.messenger")
            .with_aliases(&["tg", "телега"])
            .with_usage(300, NOW - 600),
    );
    apps.push(AppEntry::new("YouTube", "com.google.android.youtube").with_usage(250, NOW - 3600));
    apps.push(AppEntry::new("Яндекс Музыка", "ru.yandex.music").with_usage(90, NOW - 7200));
    apps.push(AppEntry::new("Привет", "com.example.privet"));
    apps
}

fn main() {
    let build_start = Instant::now();
    let index = SearchIndex::new(synthetic_apps());
    let build_time = build_start.elapsed();
    println!(
        "index: {} apps built in {:.2} ms",
        index.len(),
        build_time.as_secs_f64() * 1000.0
    );

    let queries = [
        "telegram",
        "tele",
        "tg",
        "you",
        "yandeks",
        "яндекс",
        "музыка",
        "ghbdtn", // "привет" typed on a Latin layout
        "music",
        "чат",
        "sm",
        "a",
        "qqqqzz", // no match at all, worst case scan
        "",       // empty query: frequency and recency order
    ];

    let mut total_us = 0.0_f64;
    for query in queries {
        // Warm up once, then time ROUNDS identical searches.
        black_box(index.search(query, NOW, 20));
        let start = Instant::now();
        let mut hit_count = 0_usize;
        for _ in 0..ROUNDS {
            let hits = index.search(black_box(query), NOW, 20);
            hit_count = hits.len();
            black_box(&hits);
        }
        let per_query_us = start.elapsed().as_secs_f64() * 1_000_000.0 / ROUNDS as f64;
        total_us += per_query_us;

        let top: Vec<String> = index
            .search(query, NOW, 3)
            .iter()
            .map(|hit| hit.entry.label.clone())
            .collect();
        println!(
            "query {query:?}: {per_query_us:.1} us/search, {hit_count} hits (limit 20), top: {}",
            top.join(", ")
        );
    }
    println!(
        "average: {:.1} us/search over {} queries x {ROUNDS} rounds, {} apps",
        total_us / queries.len() as f64,
        queries.len(),
        index.len()
    );
}
