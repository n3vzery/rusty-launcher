//! Calculator and unit conversion for the search surface.
//!
//! Pure computation with no platform calls, so it lives in the Rust
//! core and is unit-tested here. The shell sends the raw query and
//! renders whatever rows come back.

/// One computed row for the search surface: a calculator result, a unit
/// conversion, or a quick action detected from the query shape.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ComputedRow {
    /// Row kind: "calc", "conv", "call", "sms", "email", "url", "web",
    /// "alarm" or "timer". The shell maps kinds to intents.
    pub kind: &'static str,
    /// Main text, for example "= 8" or "5 km = 3.11 mi".
    pub title: String,
    /// Secondary text, for example the expression or the action hint.
    pub subtitle: String,
    /// Machine payload for the shell: number to copy, phone number,
    /// address, URL, "hour:minute" for alarms, seconds for timers.
    pub payload: String,
}

/// Evaluate everything computable about a query: calculator result,
/// unit conversions, and quick actions, in display order.
pub fn compute_query(raw: &str) -> Vec<ComputedRow> {
    compute_query_lang(raw, "en")
}

/// Same as [`compute_query`], with UI strings in `lang` ("ru" for
/// Russian, anything else English). The shell passes its effective
/// language over JNI so computed rows match the rest of the UI.
pub fn compute_query_lang(raw: &str, lang: &str) -> Vec<ComputedRow> {
    let query = raw.trim();
    if query.is_empty() {
        return Vec::new();
    }
    let mut rows = Vec::new();
    if let Some(value) = evaluate_expression(query) {
        rows.push(ComputedRow {
            kind: "calc",
            title: format!("= {}", format_number(value)),
            subtitle: query.to_string(),
            payload: format_number(value),
        });
    }
    rows.extend(convert_units_lang(query, lang));
    rows.extend(crate::quick::quick_actions_lang(query, lang));
    rows
}

/// Format a number for display: integers without a fraction, otherwise
/// up to six decimal places with trailing zeros trimmed.
pub fn format_number(value: f64) -> String {
    if !value.is_finite() {
        return value.to_string();
    }
    if value == value.trunc() && value.abs() < 1e15 {
        return format!("{}", value as i64);
    }
    let mut text = format!("{value:.6}");
    while text.contains('.') && text.ends_with('0') {
        text.pop();
    }
    if text.ends_with('.') {
        text.pop();
    }
    text
}

// -- Calculator -------------------------------------------------------

#[derive(Debug, Clone, PartialEq)]
enum Token {
    Number(f64),
    Plus,
    Minus,
    Star,
    Slash,
    Percent,
    Caret,
    Open,
    Close,
    Ident(String),
}

fn tokenize(input: &str) -> Option<Vec<Token>> {
    let chars: Vec<char> = input.chars().collect();
    let mut tokens = Vec::new();
    let mut i = 0;
    while i < chars.len() {
        let c = chars[i];
        match c {
            ' ' | '\t' => i += 1,
            '+' => {
                tokens.push(Token::Plus);
                i += 1;
            }
            '-' | '−' => {
                tokens.push(Token::Minus);
                i += 1;
            }
            '*' | '×' | 'x'
                if c != 'x' || !matches!(chars.get(i + 1), Some(ch) if ch.is_alphabetic()) =>
            {
                // A bare x between numbers is multiplication; inside a
                // word it is part of an identifier, handled below.
                if c == 'x' && matches!(tokens.last(), None | Some(Token::Open)) {
                    return None;
                }
                tokens.push(Token::Star);
                i += 1;
            }
            '/' | '÷' => {
                tokens.push(Token::Slash);
                i += 1;
            }
            '%' => {
                tokens.push(Token::Percent);
                i += 1;
            }
            '^' => {
                tokens.push(Token::Caret);
                i += 1;
            }
            '(' => {
                tokens.push(Token::Open);
                i += 1;
            }
            ')' => {
                tokens.push(Token::Close);
                i += 1;
            }
            '0'..='9' | '.' | ',' => {
                let start = i;
                let mut seen_dot = false;
                while i < chars.len() {
                    match chars[i] {
                        '0'..='9' => i += 1,
                        '.' | ',' if !seen_dot => {
                            seen_dot = true;
                            i += 1;
                        }
                        _ => break,
                    }
                }
                let text: String = chars[start..i].iter().collect::<String>().replace(',', ".");
                tokens.push(Token::Number(text.parse().ok()?));
            }
            _ if c.is_alphabetic() => {
                let start = i;
                while i < chars.len() && chars[i].is_alphabetic() {
                    i += 1;
                }
                let word: String = chars[start..i].iter().collect::<String>().to_lowercase();
                tokens.push(Token::Ident(word));
            }
            _ => return None,
        }
    }
    Some(tokens)
}

struct Parser {
    tokens: Vec<Token>,
    pos: usize,
}

impl Parser {
    fn peek(&self) -> Option<&Token> {
        self.tokens.get(self.pos)
    }

    fn eat(&mut self, token: &Token) -> bool {
        if self.peek() == Some(token) {
            self.pos += 1;
            true
        } else {
            false
        }
    }

    fn expr(&mut self) -> Option<f64> {
        let mut value = self.term()?;
        loop {
            if self.eat(&Token::Plus) {
                value += self.term()?;
            } else if self.eat(&Token::Minus) {
                value -= self.term()?;
            } else {
                return Some(value);
            }
        }
    }

    fn term(&mut self) -> Option<f64> {
        let mut value = self.factor()?;
        loop {
            if self.eat(&Token::Star) {
                value *= self.factor()?;
            } else if self.eat(&Token::Slash) {
                let divisor = self.factor()?;
                if divisor == 0.0 {
                    return None;
                }
                value /= divisor;
            } else if matches!(self.peek(), Some(Token::Open) | Some(Token::Ident(_))) {
                // Implicit multiplication: 2(3+1), 2pi, 3sqrt(4).
                value *= self.factor()?;
            } else {
                return Some(value);
            }
        }
    }

    fn factor(&mut self) -> Option<f64> {
        let base = self.unary()?;
        if self.eat(&Token::Caret) {
            let exponent = self.factor()?;
            Some(base.powf(exponent))
        } else {
            Some(base)
        }
    }

    fn unary(&mut self) -> Option<f64> {
        if self.eat(&Token::Minus) {
            Some(-self.unary()?)
        } else if self.eat(&Token::Plus) {
            self.unary()
        } else {
            self.postfix()
        }
    }

    fn postfix(&mut self) -> Option<f64> {
        let mut value = self.atom()?;
        while self.eat(&Token::Percent) {
            value /= 100.0;
        }
        Some(value)
    }

    fn atom(&mut self) -> Option<f64> {
        match self.peek()?.clone() {
            Token::Number(n) => {
                self.pos += 1;
                Some(n)
            }
            Token::Open => {
                self.pos += 1;
                let value = self.expr()?;
                if self.eat(&Token::Close) {
                    Some(value)
                } else {
                    None
                }
            }
            Token::Ident(name) => {
                self.pos += 1;
                match name.as_str() {
                    "pi" | "пи" => Some(std::f64::consts::PI),
                    "e" => Some(std::f64::consts::E),
                    _ => {
                        if !self.eat(&Token::Open) {
                            return None;
                        }
                        let arg = self.expr()?;
                        if !self.eat(&Token::Close) {
                            return None;
                        }
                        match name.as_str() {
                            "sqrt" => Some(arg.sqrt()),
                            "abs" => Some(arg.abs()),
                            "sin" => Some(arg.sin()),
                            "cos" => Some(arg.cos()),
                            "tan" => Some(arg.tan()),
                            "ln" => Some(arg.ln()),
                            "log" => Some(arg.log10()),
                            _ => None,
                        }
                    }
                }
            }
            _ => None,
        }
    }
}

/// Evaluate an arithmetic expression, or None when the query is not a
/// complete valid expression. A plain number is not a calculation and
/// returns None, so app search is never shadowed by a trivial row.
pub fn evaluate_expression(raw: &str) -> Option<f64> {
    let tokens = tokenize(raw.trim())?;
    let has_operator = tokens.iter().any(|t| {
        matches!(
            t,
            Token::Plus
                | Token::Minus
                | Token::Star
                | Token::Slash
                | Token::Caret
                | Token::Percent
                | Token::Ident(_)
        )
    });
    if !has_operator || tokens.len() < 2 {
        return None;
    }
    let mut parser = Parser { tokens, pos: 0 };
    let value = parser.expr()?;
    if parser.pos != parser.tokens.len() || !value.is_finite() {
        return None;
    }
    Some(value)
}

// -- Unit conversion --------------------------------------------------

struct Unit {
    /// Canonical short name shown in results.
    name: &'static str,
    /// Category key; only same-category units convert.
    category: &'static str,
    /// Multiplier to the category base unit. Temperature is special
    /// cased through Celsius and ignores this.
    to_base: f64,
    /// Accepted spellings, English and Russian, lowercase.
    aliases: &'static [&'static str],
}

const UNITS: &[Unit] = &[
    // Length, base meter.
    Unit {
        name: "mm",
        category: "length",
        to_base: 0.001,
        aliases: &[
            "mm",
            "мм",
            "millimeter",
            "millimeters",
            "миллиметр",
            "миллиметров",
        ],
    },
    Unit {
        name: "cm",
        category: "length",
        to_base: 0.01,
        aliases: &[
            "cm",
            "см",
            "centimeter",
            "centimeters",
            "сантиметр",
            "сантиметров",
        ],
    },
    Unit {
        name: "m",
        category: "length",
        to_base: 1.0,
        aliases: &["m", "м", "meter", "meters", "метр", "метров", "метра"],
    },
    Unit {
        name: "km",
        category: "length",
        to_base: 1000.0,
        aliases: &[
            "km",
            "км",
            "kilometer",
            "kilometers",
            "километр",
            "километров",
            "километра",
        ],
    },
    Unit {
        name: "in",
        category: "length",
        to_base: 0.0254,
        aliases: &["in", "inch", "inches", "дюйм", "дюймов", "дюйма"],
    },
    Unit {
        name: "ft",
        category: "length",
        to_base: 0.3048,
        aliases: &["ft", "foot", "feet", "фут", "футов", "фута"],
    },
    Unit {
        name: "mi",
        category: "length",
        to_base: 1609.344,
        aliases: &["mi", "mile", "miles", "миля", "миль", "мили"],
    },
    // Mass, base kilogram.
    Unit {
        name: "g",
        category: "mass",
        to_base: 0.001,
        aliases: &["g", "г", "gram", "grams", "грамм", "граммов", "грамма"],
    },
    Unit {
        name: "kg",
        category: "mass",
        to_base: 1.0,
        aliases: &[
            "kg",
            "кг",
            "kilogram",
            "kilograms",
            "килограмм",
            "килограммов",
        ],
    },
    Unit {
        name: "t",
        category: "mass",
        to_base: 1000.0,
        aliases: &["t", "т", "ton", "tons", "tonne", "тонна", "тонн", "тонны"],
    },
    Unit {
        name: "lb",
        category: "mass",
        to_base: 0.45359237,
        aliases: &["lb", "lbs", "pound", "pounds", "фунт", "фунтов"],
    },
    Unit {
        name: "oz",
        category: "mass",
        to_base: 0.028349523125,
        aliases: &["oz", "ounce", "ounces", "унция", "унций"],
    },
    // Temperature, special cased.
    Unit {
        name: "°C",
        category: "temperature",
        to_base: 1.0,
        aliases: &["c", "°c", "celsius", "цельсий", "цельсия"],
    },
    Unit {
        name: "°F",
        category: "temperature",
        to_base: 1.0,
        aliases: &["f", "°f", "fahrenheit", "фаренгейт", "фаренгейта"],
    },
    Unit {
        name: "K",
        category: "temperature",
        to_base: 1.0,
        aliases: &["k", "kelvin", "кельвин", "кельвина"],
    },
    // Data, base byte, binary multiples as users expect from storage.
    Unit {
        name: "B",
        category: "data",
        to_base: 1.0,
        aliases: &["b", "byte", "bytes", "байт", "байтов", "байта"],
    },
    Unit {
        name: "KB",
        category: "data",
        to_base: 1024.0,
        aliases: &["kb", "кб", "килобайт", "килобайтов"],
    },
    Unit {
        name: "MB",
        category: "data",
        to_base: 1024.0 * 1024.0,
        aliases: &["mb", "мб", "мегабайт", "мегабайтов"],
    },
    Unit {
        name: "GB",
        category: "data",
        to_base: 1024.0 * 1024.0 * 1024.0,
        aliases: &["gb", "гб", "гигабайт", "гигабайтов"],
    },
    Unit {
        name: "TB",
        category: "data",
        to_base: 1024.0 * 1024.0 * 1024.0 * 1024.0,
        aliases: &["tb", "тб", "терабайт", "терабайтов"],
    },
    // Time, base second.
    Unit {
        name: "s",
        category: "time",
        to_base: 1.0,
        aliases: &[
            "s",
            "sec",
            "second",
            "seconds",
            "с",
            "сек",
            "секунда",
            "секунд",
        ],
    },
    Unit {
        name: "min",
        category: "time",
        to_base: 60.0,
        aliases: &[
            "min",
            "minute",
            "minutes",
            "мин",
            "минута",
            "минут",
            "минуты",
        ],
    },
    Unit {
        name: "h",
        category: "time",
        to_base: 3600.0,
        aliases: &["h", "hour", "hours", "ч", "час", "часов", "часа"],
    },
    Unit {
        name: "day",
        category: "time",
        to_base: 86400.0,
        aliases: &["day", "days", "день", "дней", "дня", "сутки"],
    },
    // Speed, base meter per second.
    Unit {
        name: "m/s",
        category: "speed",
        to_base: 1.0,
        aliases: &["m/s", "м/с"],
    },
    Unit {
        name: "km/h",
        category: "speed",
        to_base: 1000.0 / 3600.0,
        aliases: &["km/h", "км/ч", "kmh"],
    },
    Unit {
        name: "mph",
        category: "speed",
        to_base: 1609.344 / 3600.0,
        aliases: &["mph"],
    },
    // Area, base square meter.
    Unit {
        name: "m²",
        category: "area",
        to_base: 1.0,
        aliases: &["m2", "m²", "м2", "м²", "sqm"],
    },
    Unit {
        name: "ha",
        category: "area",
        to_base: 10000.0,
        aliases: &["ha", "га", "hectare", "гектар", "гектаров"],
    },
    Unit {
        name: "km²",
        category: "area",
        to_base: 1_000_000.0,
        aliases: &["km2", "km²", "км2", "км²"],
    },
    // Volume, base liter.
    Unit {
        name: "ml",
        category: "volume",
        to_base: 0.001,
        aliases: &["ml", "мл", "milliliter", "миллилитр", "миллилитров"],
    },
    Unit {
        name: "l",
        category: "volume",
        to_base: 1.0,
        aliases: &["l", "л", "liter", "liters", "литр", "литров", "литра"],
    },
    Unit {
        name: "gal",
        category: "volume",
        to_base: 3.785411784,
        aliases: &["gal", "gallon", "gallons", "галлон", "галлонов"],
    },
];

fn find_unit(word: &str) -> Option<&'static Unit> {
    let word = word.to_lowercase();
    UNITS.iter().find(|u| u.aliases.contains(&word.as_str()))
}

fn to_celsius(value: f64, unit: &Unit) -> f64 {
    match unit.name {
        "°F" => (value - 32.0) * 5.0 / 9.0,
        "K" => value - 273.15,
        _ => value,
    }
}

fn from_celsius(value: f64, unit: &Unit) -> f64 {
    match unit.name {
        "°F" => value * 9.0 / 5.0 + 32.0,
        "K" => value + 273.15,
        _ => value,
    }
}

fn convert_value(value: f64, from: &Unit, to: &Unit) -> f64 {
    if from.category == "temperature" {
        from_celsius(to_celsius(value, from), to)
    } else {
        value * from.to_base / to.to_base
    }
}

/// Parse "5 km", "5km", "100 f to c", "2 кг в фунты" style queries and
/// produce conversion rows. Without an explicit target, sibling units
/// in the same category are listed, most useful first by table order.
pub fn convert_units(raw: &str) -> Vec<ComputedRow> {
    convert_units_lang(raw, "en")
}

/// [`convert_units`] with a localized copy hint.
pub fn convert_units_lang(raw: &str, lang: &str) -> Vec<ComputedRow> {
    let query = raw.trim().to_lowercase();
    // Split a leading number from the rest, allowing "5km" and "5 km".
    let mut split = 0;
    for (i, c) in query.char_indices() {
        if c.is_ascii_digit() || c == '.' || c == ',' || (i == 0 && (c == '-' || c == '+')) {
            split = i + c.len_utf8();
        } else {
            break;
        }
    }
    if split == 0 {
        return Vec::new();
    }
    let value: f64 = match query[..split].replace(',', ".").parse() {
        Ok(v) => v,
        Err(_) => return Vec::new(),
    };
    let rest = query[split..].trim();
    if rest.is_empty() {
        return Vec::new();
    }
    // Optional target after to / in / в / -> / =
    let (from_word, target_word) = match rest
        .split_once(" to ")
        .or_else(|| rest.split_once(" in "))
        .or_else(|| rest.split_once(" в "))
        .or_else(|| rest.split_once("->"))
        .or_else(|| rest.split_once('='))
    {
        Some((a, b)) => (a.trim(), Some(b.trim())),
        None => (rest, None),
    };
    let from = match find_unit(from_word) {
        Some(u) => u,
        None => return Vec::new(),
    };
    let targets: Vec<&Unit> = match target_word {
        Some(word) => match find_unit(word) {
            Some(u) if u.category == from.category && u.name != from.name => vec![u],
            _ => return Vec::new(),
        },
        None => UNITS
            .iter()
            .filter(|u| u.category == from.category && u.name != from.name)
            .collect(),
    };
    // Most readable first: converted values near human scale (1 to
    // 1000) beat millions of millimeters.
    let mut targets = targets;
    targets.sort_by(|a, b| {
        let score = |u: &Unit| convert_value(value, from, u).abs().log10().abs();
        score(a)
            .partial_cmp(&score(b))
            .unwrap_or(std::cmp::Ordering::Equal)
    });
    targets
        .into_iter()
        .take(4)
        .map(|to| {
            let converted = convert_value(value, from, to);
            ComputedRow {
                kind: "conv",
                title: format!(
                    "{} {} = {} {}",
                    format_number(value),
                    from.name,
                    format_number(converted),
                    to.name
                ),
                subtitle: if lang == "ru" {
                    "Нажмите, чтобы скопировать".to_string()
                } else {
                    "Tap to copy".to_string()
                },
                payload: format_number(converted),
            }
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn calculator_acceptance_query() {
        assert_eq!(evaluate_expression("2+2*3"), Some(8.0));
    }

    #[test]
    fn calculator_parentheses_and_percent() {
        assert_eq!(evaluate_expression("(2+3)*4"), Some(20.0));
        assert_eq!(evaluate_expression("50%"), Some(0.5));
        assert_eq!(evaluate_expression("200*10%"), Some(20.0));
    }

    #[test]
    fn calculator_functions_and_constants() {
        assert_eq!(evaluate_expression("sqrt(16)"), Some(4.0));
        let pi = evaluate_expression("2pi").unwrap();
        assert!((pi - std::f64::consts::TAU).abs() < 1e-9);
    }

    #[test]
    fn calculator_rejects_non_expressions() {
        assert_eq!(evaluate_expression("telegram"), None);
        assert_eq!(evaluate_expression("42"), None);
        assert_eq!(evaluate_expression("2+"), None);
        assert_eq!(evaluate_expression("1/0"), None);
        assert_eq!(evaluate_expression(""), None);
    }

    #[test]
    fn conversion_acceptance_query() {
        let rows = convert_units("5 km");
        assert!(!rows.is_empty());
        assert!(rows.iter().any(|r| r.title.contains("mi")), "{rows:?}");
        let miles = convert_units("5 km to mi");
        assert_eq!(miles.len(), 1);
        assert!(
            miles[0].title.starts_with("5 km = 3.106856 mi"),
            "{}",
            miles[0].title
        );
    }

    #[test]
    fn conversion_russian_units() {
        let rows = convert_units("2 кг в lb");
        assert_eq!(rows.len(), 1);
        assert!(rows[0].title.contains("4.409245"), "{}", rows[0].title);
        assert!(!convert_units("10 км").is_empty());
        assert!(!convert_units("512 мб").is_empty());
    }

    #[test]
    fn conversion_temperature_and_data() {
        let rows = convert_units("100 c to f");
        assert_eq!(rows[0].payload, "212");
        let rows = convert_units("1 gb to mb");
        assert_eq!(rows[0].payload, "1024");
    }

    #[test]
    fn conversion_rejects_plain_text() {
        assert!(convert_units("hello").is_empty());
        assert!(convert_units("5").is_empty());
        assert!(convert_units("5 parsecs").is_empty());
    }
}
