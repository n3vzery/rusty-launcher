//! Quick-action detection from the query shape.
//!
//! The shell fires intents; deciding what the typed text *is* (phone
//! number, email, URL, time, duration, plain text) is computation and
//! lives here, unit-tested, with Russian and English phrasing.

use crate::calc::ComputedRow;

fn row(kind: &'static str, title: String, subtitle: &str, payload: String) -> ComputedRow {
    ComputedRow {
        kind,
        title,
        subtitle: subtitle.to_string(),
        payload,
    }
}

/// Detect quick actions for a query, in display order. A web search row
/// is always offered for plain text so anything typed can leave the
/// launcher in one tap.
pub fn quick_actions(raw: &str) -> Vec<ComputedRow> {
    quick_actions_lang(raw, "en")
}

/// [`quick_actions`] with titles and subtitles in `lang` ("ru" for
/// Russian, anything else English). Detection accepts both languages
/// regardless of the UI language.
pub fn quick_actions_lang(raw: &str, lang: &str) -> Vec<ComputedRow> {
    let ru = lang == "ru";
    let query = raw.trim();
    let mut rows = Vec::new();
    if query.is_empty() {
        return rows;
    }

    if let Some(phone) = as_phone(query) {
        rows.push(row(
            "call",
            if ru {
                format!("Позвонить {phone}")
            } else {
                format!("Call {phone}")
            },
            if ru { "Телефон" } else { "Phone" },
            phone.clone(),
        ));
        rows.push(row(
            "sms",
            if ru {
                format!("Написать {phone}")
            } else {
                format!("Message {phone}")
            },
            if ru { "Сообщение" } else { "Message" },
            phone,
        ));
        return rows;
    }
    if is_email(query) {
        rows.push(row(
            "email",
            if ru {
                format!("Письмо на {query}")
            } else {
                format!("Email {query}")
            },
            if ru { "Почта" } else { "Email" },
            query.to_string(),
        ));
        return rows;
    }
    if let Some(url) = as_url(query) {
        rows.push(row(
            "url",
            if ru {
                format!("Открыть {url}")
            } else {
                format!("Open {url}")
            },
            if ru { "Ссылка" } else { "Link" },
            url,
        ));
        return rows;
    }
    if let Some((hour, minute)) = as_time(query) {
        rows.push(row(
            "alarm",
            if ru {
                format!("Будильник на {hour:02}:{minute:02}")
            } else {
                format!("Alarm at {hour:02}:{minute:02}")
            },
            if ru { "Часы" } else { "Clock" },
            format!("{hour}:{minute}"),
        ));
        return rows;
    }
    if let Some(seconds) = as_duration(query) {
        rows.push(row(
            "timer",
            if ru {
                format!("Таймер на {}", human_duration(seconds, true))
            } else {
                format!("Timer for {}", human_duration(seconds, false))
            },
            if ru { "Часы" } else { "Clock" },
            seconds.to_string(),
        ));
        return rows;
    }
    // Plain text: web search, unless it is clearly a calculation or a
    // conversion, which already produced their own rows upstream.
    let looks_computed = crate::calc::evaluate_expression(query).is_some()
        || !crate::calc::convert_units(query).is_empty();
    if !looks_computed && query.chars().count() >= 2 {
        rows.push(row(
            "web",
            if ru {
                format!("Найти в вебе: {query}")
            } else {
                format!("Search the web: {query}")
            },
            if ru {
                "Веб-поиск"
            } else {
                "Web search"
            },
            query.to_string(),
        ));
    }
    rows
}

/// A phone number: optional plus, digits with spaces, dashes and
/// parentheses, 7 to 15 digits total. Returns the cleaned number.
fn as_phone(query: &str) -> Option<String> {
    let mut digits = String::new();
    for (i, c) in query.chars().enumerate() {
        match c {
            '0'..='9' => digits.push(c),
            '+' if i == 0 => digits.push(c),
            ' ' | '-' | '(' | ')' => {}
            _ => return None,
        }
    }
    let count = digits.chars().filter(|c| c.is_ascii_digit()).count();
    if (7..=15).contains(&count) {
        Some(digits)
    } else {
        None
    }
}

fn is_email(query: &str) -> bool {
    if query.contains(char::is_whitespace) {
        return false;
    }
    let mut parts = query.split('@');
    let (local, domain) = match (parts.next(), parts.next(), parts.next()) {
        (Some(l), Some(d), None) => (l, d),
        _ => return false,
    };
    !local.is_empty()
        && domain.contains('.')
        && !domain.starts_with('.')
        && !domain.ends_with('.')
        && domain
            .chars()
            .all(|c| c.is_alphanumeric() || c == '.' || c == '-')
}

/// A URL with scheme, or a bare domain like example.com or
/// sub.example.ru/path. Bare domains must end in a plausible TLD so
/// app names with dots do not become links.
fn as_url(query: &str) -> Option<String> {
    if query.contains(char::is_whitespace) {
        return None;
    }
    if query.starts_with("http://") || query.starts_with("https://") {
        return Some(query.to_string());
    }
    let host = query.split('/').next()?;
    let labels: Vec<&str> = host.split('.').collect();
    if labels.len() < 2 {
        return None;
    }
    let tld = labels[labels.len() - 1];
    let plausible = tld.len() >= 2
        && tld.len() <= 12
        && tld.chars().all(|c| c.is_alphabetic())
        && labels
            .iter()
            .all(|l| !l.is_empty() && l.chars().all(|c| c.is_alphanumeric() || c == '-'));
    if plausible {
        Some(format!("https://{query}"))
    } else {
        None
    }
}

/// A time of day "7:30", "07.30", optionally prefixed with alarm words
/// in Russian or English: "будильник 7:30", "alarm 7:30".
fn as_time(query: &str) -> Option<(u32, u32)> {
    let lower = query.to_lowercase();
    let text = lower
        .strip_prefix("будильник")
        .or_else(|| lower.strip_prefix("alarm"))
        .map(|s| s.trim_start_matches([' ', ':', 'в']))
        .unwrap_or(lower.as_str())
        .trim();
    let (h, m) = text.split_once(':').or_else(|| text.split_once('.'))?;
    if h.len() > 2 || m.len() != 2 {
        return None;
    }
    let hour: u32 = h.parse().ok()?;
    let minute: u32 = m.parse().ok()?;
    if hour < 24 && minute < 60 {
        Some((hour, minute))
    } else {
        None
    }
}

/// A duration: "10 min", "таймер 5 минут", "timer 90s", "1 h 30 min"
/// is out of scope, one number plus one unit, optionally prefixed.
fn as_duration(query: &str) -> Option<u64> {
    let lower = query.to_lowercase();
    let (text, prefixed) = match lower
        .strip_prefix("таймер")
        .or_else(|| lower.strip_prefix("timer"))
    {
        Some(rest) => (rest.trim().to_string(), true),
        None => (lower.clone(), false),
    };
    let mut split = 0;
    for (i, c) in text.char_indices() {
        if c.is_ascii_digit() {
            split = i + 1;
        } else {
            break;
        }
    }
    if split == 0 {
        return None;
    }
    let value: u64 = text[..split].parse().ok()?;
    let unit = text[split..].trim();
    let multiplier = match unit {
        "s" | "sec" | "сек" | "секунд" | "секунды" | "секунду" => 1,
        "m" | "min" | "мин" | "минут" | "минуты" | "минуту" => 60,
        "h" | "hour" | "hours" | "ч" | "час" | "часов" | "часа" => 3600,
        // A bare number after the timer prefix means minutes.
        "" if prefixed => 60,
        _ => return None,
    };
    let seconds = value.checked_mul(multiplier)?;
    if seconds > 0 && seconds <= 24 * 3600 {
        Some(seconds)
    } else {
        None
    }
}

fn human_duration(seconds: u64, ru: bool) -> String {
    if seconds.is_multiple_of(3600) {
        if ru {
            format!("{} ч", seconds / 3600)
        } else {
            format!("{} h", seconds / 3600)
        }
    } else if seconds.is_multiple_of(60) {
        if ru {
            format!("{} мин", seconds / 60)
        } else {
            format!("{} min", seconds / 60)
        }
    } else if ru {
        format!("{seconds} сек")
    } else {
        format!("{seconds} s")
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn kinds(query: &str) -> Vec<&'static str> {
        quick_actions(query).iter().map(|r| r.kind).collect()
    }

    #[test]
    fn phone_number_offers_call_and_sms() {
        assert_eq!(kinds("+7 999 123-45-67"), vec!["call", "sms"]);
        assert_eq!(quick_actions("+7 999 123-45-67")[0].payload, "+79991234567");
    }

    #[test]
    fn email_and_url() {
        assert_eq!(kinds("user@example.com"), vec!["email"]);
        assert_eq!(kinds("example.com"), vec!["url"]);
        assert_eq!(
            quick_actions("example.com")[0].payload,
            "https://example.com"
        );
        assert_eq!(kinds("https://example.com/path"), vec!["url"]);
    }

    #[test]
    fn alarm_and_timer() {
        assert_eq!(kinds("7:30"), vec!["alarm"]);
        assert_eq!(quick_actions("будильник 7:30")[0].payload, "7:30");
        assert_eq!(kinds("таймер 5 минут"), vec!["timer"]);
        assert_eq!(quick_actions("таймер 5 минут")[0].payload, "300");
        assert_eq!(quick_actions("timer 90s")[0].payload, "90");
    }

    #[test]
    fn plain_text_web_search() {
        assert_eq!(kinds("погода завтра"), vec!["web"]);
        // Calculations and conversions do not get a web row.
        assert!(kinds("2+2*3").is_empty());
        assert!(kinds("5 km").is_empty());
    }

    #[test]
    fn titles_follow_ui_language() {
        assert_eq!(
            quick_actions_lang("example.com", "en")[0].title,
            "Open https://example.com"
        );
        assert_eq!(
            quick_actions_lang("example.com", "ru")[0].subtitle,
            "Ссылка"
        );
        assert_eq!(
            quick_actions_lang("timer 90s", "en")[0].title,
            "Timer for 90 s"
        );
        assert_eq!(
            quick_actions_lang("таймер 5 минут", "ru")[0].title,
            "Таймер на 5 мин"
        );
    }

    #[test]
    fn rejects_lookalikes() {
        assert_eq!(kinds("25:99"), vec!["web"]);
        assert_eq!(kinds("123"), vec!["web"]);
        assert!(kinds("").is_empty());
    }
}
