//! Text normalization, Russian-to-Latin transliteration and
//! keyboard-layout variants.
//!
//! Everything search compares goes through [`normalize`] first, both the
//! indexed app labels and the user query, so case, punctuation and the
//! letter yo never affect matching.

/// Normalize a string for search comparison.
///
/// Lowercases (Unicode aware), folds yo to ye, strips common Latin
/// diacritics, replaces every non-alphanumeric character with a space and
/// collapses runs of spaces. The result contains only lowercase letters,
/// digits and single spaces, with no leading or trailing space.
pub fn normalize(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    let mut last_was_space = true; // also trims the leading edge
    for ch in input.chars() {
        for lower in ch.to_lowercase() {
            let folded = fold_char(lower);
            if folded.is_alphanumeric() {
                out.push(folded);
                last_was_space = false;
            } else if !last_was_space {
                out.push(' ');
                last_was_space = true;
            }
        }
    }
    if out.ends_with(' ') {
        out.pop();
    }
    out
}

/// Fold a single already-lowercased character: yo to ye and the common
/// Latin-1 accented letters to their base letter.
fn fold_char(ch: char) -> char {
    match ch {
        'ё' => 'е',
        'à' | 'á' | 'â' | 'ã' | 'ä' | 'å' => 'a',
        'è' | 'é' | 'ê' | 'ë' => 'e',
        'ì' | 'í' | 'î' | 'ï' => 'i',
        'ò' | 'ó' | 'ô' | 'õ' | 'ö' | 'ø' => 'o',
        'ù' | 'ú' | 'û' | 'ü' => 'u',
        'ý' | 'ÿ' => 'y',
        'ñ' => 'n',
        'ç' => 'c',
        'ß' => 's',
        other => other,
    }
}

/// Transliterate Russian Cyrillic to Latin, letter by letter.
///
/// The input is expected to be normalized already. Non-Cyrillic characters
/// pass through unchanged. The mapping is the simple search-friendly one:
/// a user typing "elka" finds the app whose label starts with yo, and
/// "shch" style digraphs are used where a single Latin letter would lose
/// the sound (zh, ch, sh, yu, ya).
pub fn transliterate_ru_to_latin(input: &str) -> String {
    let mut out = String::with_capacity(input.len() * 2);
    for ch in input.chars() {
        match ch {
            'а' => out.push('a'),
            'б' => out.push('b'),
            'в' => out.push('v'),
            'г' => out.push('g'),
            'д' => out.push('d'),
            'е' | 'ё' | 'э' => out.push('e'),
            'ж' => out.push_str("zh"),
            'з' => out.push('z'),
            'и' => out.push('i'),
            'й' => out.push('y'),
            'к' => out.push('k'),
            'л' => out.push('l'),
            'м' => out.push('m'),
            'н' => out.push('n'),
            'о' => out.push('o'),
            'п' => out.push('p'),
            'р' => out.push('r'),
            'с' => out.push('s'),
            'т' => out.push('t'),
            'у' => out.push('u'),
            'ф' => out.push('f'),
            'х' => out.push('h'),
            'ц' => out.push('c'),
            'ч' => out.push_str("ch"),
            'ш' => out.push_str("sh"),
            'щ' => out.push_str("shch"),
            'ъ' | 'ь' => {}
            'ы' => out.push('y'),
            'ю' => out.push_str("yu"),
            'я' => out.push_str("ya"),
            other => out.push(other),
        }
    }
    out
}

/// True when the string contains at least one Cyrillic letter.
pub fn has_cyrillic(input: &str) -> bool {
    input
        .chars()
        .any(|c| ('\u{0400}'..='\u{04FF}').contains(&c))
}

/// True when the string contains at least one Latin letter.
pub fn has_latin(input: &str) -> bool {
    input.chars().any(|c| c.is_ascii_alphabetic())
}

/// Swap a query typed in the wrong keyboard layout.
///
/// Covers both directions of the QWERTY / JCUKEN pair: Latin typed while
/// meaning Russian ("ghbdtn" becomes the Russian word for hello) and
/// Russian typed while meaning Latin (the reverse). Characters that have
/// no counterpart on the other layout pass through unchanged. The input
/// is expected to be normalized, except that layout punctuation such as
/// brackets is already gone at that point, which is fine: those keys map
/// to the hard and soft signs that search rarely needs.
pub fn swap_keyboard_layout(input: &str) -> String {
    input.chars().map(swap_layout_char).collect()
}

fn swap_layout_char(ch: char) -> char {
    match ch {
        // Latin key pressed, Russian letter meant.
        'q' => 'й',
        'w' => 'ц',
        'e' => 'у',
        'r' => 'к',
        't' => 'е',
        'y' => 'н',
        'u' => 'г',
        'i' => 'ш',
        'o' => 'щ',
        'p' => 'з',
        'a' => 'ф',
        's' => 'ы',
        'd' => 'в',
        'f' => 'а',
        'g' => 'п',
        'h' => 'р',
        'j' => 'о',
        'k' => 'л',
        'l' => 'д',
        'z' => 'я',
        'x' => 'ч',
        'c' => 'с',
        'v' => 'м',
        'b' => 'и',
        'n' => 'т',
        'm' => 'ь',
        // Russian key pressed, Latin letter meant.
        'й' => 'q',
        'ц' => 'w',
        'у' => 'e',
        'к' => 'r',
        'е' => 't',
        'н' => 'y',
        'г' => 'u',
        'ш' => 'i',
        'щ' => 'o',
        'з' => 'p',
        'ф' => 'a',
        'ы' => 's',
        'в' => 'd',
        'а' => 'f',
        'п' => 'g',
        'р' => 'h',
        'о' => 'j',
        'л' => 'k',
        'д' => 'l',
        'я' => 'z',
        'ч' => 'x',
        'с' => 'c',
        'м' => 'v',
        'и' => 'b',
        'т' => 'n',
        'ь' => 'm',
        'х' => '[',
        'ъ' => ']',
        'ж' => ';',
        'э' => '\'',
        'б' => ',',
        'ю' => '.',
        'ё' => '`',
        other => other,
    }
}

/// All query variants worth matching against the index.
///
/// Always contains the normalized query itself. Adds the transliteration
/// when the query is Cyrillic, and the keyboard-layout swap whenever it
/// differs. Duplicates and empties are removed, order is stable so the
/// exact user input is always tried first.
pub fn query_variants(raw_query: &str) -> Vec<String> {
    let normalized = normalize(raw_query);
    let mut variants: Vec<String> = Vec::with_capacity(3);
    let mut push_unique = |candidate: String| {
        if !candidate.is_empty() && !variants.contains(&candidate) {
            variants.push(candidate);
        }
    };

    push_unique(normalized.clone());
    if has_cyrillic(&normalized) {
        push_unique(transliterate_ru_to_latin(&normalized));
    }
    // The layout swap only makes sense for a single-script query: a mixed
    // query was almost certainly typed deliberately.
    if has_cyrillic(&normalized) != has_latin(&normalized) {
        let swapped = swap_keyboard_layout(&normalized);
        push_unique(normalize(&swapped));
    }
    variants
}
