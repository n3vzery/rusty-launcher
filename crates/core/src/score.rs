//! Fuzzy subsequence scoring for one query against one indexed field.
//!
//! The query must appear in the target as a subsequence (same order, gaps
//! allowed), otherwise there is no match. Among all ways to place the
//! query characters, the best-scoring placement wins, found with a small
//! dynamic program: labels are short, so this stays cheap even over
//! thousands of apps.

const BASE_PER_CHAR: i32 = 10;
const PREFIX_BONUS: i32 = 30;
const WORD_START_BONUS: i32 = 20;
/// Smaller word-start bonus for later query characters: initials matching
/// ("ym" for Yandex Music) should help, but never outweigh a consecutive
/// run of the same letters.
const INITIAL_BONUS: i32 = 10;
const CONSECUTIVE_BONUS: i32 = 15;
const EXACT_BONUS: i32 = 80;
const STARTS_WITH_BONUS: i32 = 40;
const GAP_PENALTY: i32 = 1;
const UNREACHABLE: i32 = i32::MIN / 4;

/// Score `query` against `target`, both already normalized.
///
/// Returns `None` when the query is not a subsequence of the target.
/// Higher is better. Bonuses reward matches at the very start of the
/// label, at word starts (after a space) and in consecutive runs, which
/// is what makes "tg" prefer Telegram over a label where t and g are far
/// apart, and "you" prefer YouTube over a scattered match.
pub fn fuzzy_score(query: &[char], target: &[char]) -> Option<i32> {
    if query.is_empty() {
        return Some(0);
    }
    if query.len() > target.len() {
        return None;
    }

    // dp_prev[j]: best score matching query[..i] with query[i - 1] placed
    // exactly at target[j]. Only two rows are kept, on the stack for the
    // usual label lengths so a keystroke allocates nothing here.
    const STACK_ROW: usize = 96;
    if target.len() <= STACK_ROW {
        let mut dp_prev = [UNREACHABLE; STACK_ROW];
        let mut dp_cur = [UNREACHABLE; STACK_ROW];
        return score_with_rows(query, target, &mut dp_prev, &mut dp_cur);
    }
    let mut dp_prev = vec![UNREACHABLE; target.len()];
    let mut dp_cur = vec![UNREACHABLE; target.len()];
    score_with_rows(query, target, &mut dp_prev, &mut dp_cur)
}

fn score_with_rows(
    query: &[char],
    target: &[char],
    dp_prev: &mut [i32],
    dp_cur: &mut [i32],
) -> Option<i32> {
    let mut dp_prev = &mut dp_prev[..target.len()];
    let mut dp_cur = &mut dp_cur[..target.len()];

    for (i, &qch) in query.iter().enumerate() {
        // Running maximum of dp_prev[p] + p * GAP_PENALTY, so the best
        // previous placement with its gap penalty is O(1) per cell:
        // dp_prev[p] - (j - p - 1) * GAP_PENALTY.
        let mut best_prev_plus_p = UNREACHABLE;
        for (j, &tch) in target.iter().enumerate() {
            if i > 0 && j > 0 {
                let candidate = dp_prev[j - 1];
                if candidate != UNREACHABLE {
                    best_prev_plus_p =
                        best_prev_plus_p.max(candidate + (j as i32 - 1) * GAP_PENALTY);
                }
            }
            if qch != tch {
                dp_cur[j] = UNREACHABLE;
                continue;
            }
            let mut placement = BASE_PER_CHAR + position_bonus(i, j, target);
            if i == 0 {
                // Characters skipped before the first match cost a little,
                // so an early match beats a late one.
                placement -= j as i32 * GAP_PENALTY;
            } else {
                if best_prev_plus_p == UNREACHABLE {
                    dp_cur[j] = UNREACHABLE;
                    continue;
                }
                let mut best = best_prev_plus_p - (j as i32 - 1) * GAP_PENALTY;
                // A directly adjacent previous character earns the
                // consecutive bonus on top of its gap-free score.
                if j > 0 && dp_prev[j - 1] != UNREACHABLE {
                    best = best.max(dp_prev[j - 1] + CONSECUTIVE_BONUS);
                }
                placement += best;
            }
            dp_cur[j] = placement;
        }
        std::mem::swap(&mut dp_prev, &mut dp_cur);
    }

    let best = dp_prev.iter().copied().max().unwrap_or(UNREACHABLE);
    if best == UNREACHABLE {
        return None;
    }

    let mut score = best;
    if query == target {
        score += EXACT_BONUS;
    } else if target.starts_with(query) {
        score += STARTS_WITH_BONUS;
    }
    // Mild preference for shorter labels: among equal placements the app
    // whose name is closer to what was typed is usually the intent.
    score -= ((target.len() - query.len()) as i32) / 3;
    Some(score)
}

/// Bonus for placing query character `i` at target position `j`.
fn position_bonus(i: usize, j: usize, target: &[char]) -> i32 {
    let mut bonus = 0;
    if i == 0 && j == 0 {
        bonus += PREFIX_BONUS;
    }
    if j == 0 || target[j - 1] == ' ' {
        bonus += if i == 0 {
            WORD_START_BONUS
        } else {
            INITIAL_BONUS
        };
    }
    bonus
}
