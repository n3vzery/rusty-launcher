//! JNI bridge between the Kotlin shell and the Rust search core.
//!
//! The Kotlin side is `dev.n3vzery.rustylauncher.NativeCore`. It passes the
//! whole app list (labels, packages, aliases, usage) plus the query on
//! every keystroke and gets back indices into that list, best match first.
//! Rebuilding the index per call is deliberate for v0.1: a few hundred
//! apps index in well under a millisecond, and a stateless bridge cannot
//! drift out of sync with the shell. If profiling on a real phone ever
//! shows this call, the index can move behind a handle without changing
//! the Kotlin API shape much.
//!
//! Every entry point is wrapped in `catch_unwind` and returns null on any
//! failure, so the shell can fall back to its Kotlin search instead of
//! crashing the home screen.

use std::collections::{HashMap, VecDeque};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::time::{SystemTime, UNIX_EPOCH};

use jni::objects::{JClass, JIntArray, JLongArray, JObjectArray, JString};
use jni::sys::{jintArray, jstring};
use jni::JNIEnv;

use rusty_launcher_core::{AppEntry, SearchIndex};

/// Version string shown in the shell status line, so a running launcher
/// can prove the Rust core loaded and which build it is.
#[no_mangle]
pub extern "system" fn Java_dev_n3vzery_rustylauncher_NativeCore_nativeVersion(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    let result = catch_unwind(AssertUnwindSafe(|| {
        env.new_string(format!("rusty-launcher-core {}", env!("CARGO_PKG_VERSION")))
            .map(|s| s.into_raw())
            .unwrap_or(std::ptr::null_mut())
    }));
    result.unwrap_or(std::ptr::null_mut())
}

/// Search the app list and return matching indices, best first.
///
/// `aliases[i]` holds newline-separated extra search terms for app `i`
/// (empty string for none). `launch_counts` and `last_launched` (Unix
/// seconds) feed the frequency and recency ranking. An empty query
/// returns every app ranked by usage alone.
#[no_mangle]
pub extern "system" fn Java_dev_n3vzery_rustylauncher_NativeCore_nativeSearch(
    mut env: JNIEnv,
    _class: JClass,
    query: JString,
    labels: JObjectArray,
    packages: JObjectArray,
    aliases: JObjectArray,
    launch_counts: JIntArray,
    last_launched: JLongArray,
) -> jintArray {
    let result = catch_unwind(AssertUnwindSafe(|| {
        search(
            &mut env,
            &query,
            &labels,
            &packages,
            &aliases,
            &launch_counts,
            &last_launched,
        )
        .unwrap_or(std::ptr::null_mut())
    }));
    result.unwrap_or(std::ptr::null_mut())
}

fn search(
    env: &mut JNIEnv,
    query: &JString,
    labels: &JObjectArray,
    packages: &JObjectArray,
    aliases: &JObjectArray,
    launch_counts: &JIntArray,
    last_launched: &JLongArray,
) -> Option<jintArray> {
    let query: String = env.get_string(query).ok()?.into();
    let labels = read_string_array(env, labels)?;
    let packages = read_string_array(env, packages)?;
    let aliases = read_string_array(env, aliases).unwrap_or_default();
    let counts = read_int_array(env, launch_counts, labels.len());
    let launched = read_long_array(env, last_launched, labels.len());

    let count = labels.len().min(packages.len());
    let mut entries: Vec<AppEntry> = Vec::with_capacity(count);
    // Package names can repeat (one package, several launch activities),
    // so map each package to a queue of its indices and hand them out in
    // order as hits come back.
    let mut indices_by_package: HashMap<String, VecDeque<usize>> = HashMap::new();
    for i in 0..count {
        indices_by_package
            .entry(packages[i].clone())
            .or_default()
            .push_back(i);
        let alias_list: Vec<&str> = aliases
            .get(i)
            .map(|a| a.split('\n').filter(|s| !s.is_empty()).collect())
            .unwrap_or_default();
        entries.push(
            AppEntry::new(labels[i].clone(), packages[i].clone())
                .with_aliases(&alias_list)
                .with_usage(
                    counts.get(i).copied().unwrap_or(0).max(0) as u32,
                    launched.get(i).copied().unwrap_or(0).max(0) as u64,
                ),
        );
    }

    let now = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0);
    let index = SearchIndex::new(entries);
    let hits = index.search(&query, now, count);

    let mut result: Vec<i32> = Vec::with_capacity(hits.len());
    for hit in hits {
        if let Some(queue) = indices_by_package.get_mut(&hit.entry.package) {
            if let Some(i) = queue.pop_front() {
                result.push(i as i32);
            }
        }
    }

    let array = env.new_int_array(result.len() as i32).ok()?;
    env.set_int_array_region(&array, 0, &result).ok()?;
    Some(array.into_raw())
}

fn read_string_array(env: &mut JNIEnv, array: &JObjectArray) -> Option<Vec<String>> {
    let len = env.get_array_length(array).ok()?;
    let mut out: Vec<String> = Vec::with_capacity(len.max(0) as usize);
    for i in 0..len {
        let element = env.get_object_array_element(array, i).ok()?;
        let text: String = env
            .get_string(&JString::from(element))
            .map(|s| s.into())
            .unwrap_or_default();
        out.push(text);
    }
    Some(out)
}

fn read_int_array(env: &mut JNIEnv, array: &JIntArray, len: usize) -> Vec<i32> {
    let mut buf = vec![0i32; len];
    if len > 0 {
        let _ = env.get_int_array_region(array, 0, &mut buf);
    }
    buf
}

fn read_long_array(env: &mut JNIEnv, array: &JLongArray, len: usize) -> Vec<i64> {
    let mut buf = vec![0i64; len];
    if len > 0 {
        let _ = env.get_long_array_region(array, 0, &mut buf);
    }
    buf
}

/// Compute calculator, conversion and quick-action rows for a query.
/// Returns tab-separated lines "kind\ttitle\tsubtitle\tpayload", or
/// null on failure. One coarse call per keystroke, no per-row JNI.
#[no_mangle]
pub extern "system" fn Java_dev_n3vzery_rustylauncher_NativeCore_nativeCompute(
    mut env: JNIEnv,
    _class: JClass,
    query: JString,
    language: JString,
) -> jstring {
    let result = catch_unwind(AssertUnwindSafe(|| {
        let query: String = match env.get_string(&query) {
            Ok(s) => s.into(),
            Err(_) => return std::ptr::null_mut(),
        };
        let language: String = env
            .get_string(&language)
            .map(|s| s.into())
            .unwrap_or_else(|_| "en".to_string());
        let mut out = String::new();
        for row in rusty_launcher_core::calc::compute_query_lang(&query, &language) {
            out.push_str(&format!(
                "{}\t{}\t{}\t{}\n",
                row.kind,
                row.title.replace(['\t', '\n'], " "),
                row.subtitle.replace(['\t', '\n'], " "),
                row.payload.replace(['\t', '\n'], " ")
            ));
        }
        env.new_string(out)
            .map(|s| s.into_raw())
            .unwrap_or(std::ptr::null_mut())
    }));
    result.unwrap_or(std::ptr::null_mut())
}

/// Apply one state operation to the serialized launcher state and
/// return the new serialized state. The shell stores the string
/// opaquely; the model, defaults and format live in the Rust core.
#[no_mangle]
pub extern "system" fn Java_dev_n3vzery_rustylauncher_NativeCore_nativeStateOp(
    mut env: JNIEnv,
    _class: JClass,
    state: JString,
    op: JString,
    arg1: JString,
    arg2: JString,
) -> jstring {
    let result = catch_unwind(AssertUnwindSafe(|| {
        let read = |env: &mut JNIEnv, s: &JString| -> String {
            env.get_string(s).map(|v| v.into()).unwrap_or_default()
        };
        let mut parsed = rusty_launcher_core::state::LauncherState::parse(&read(&mut env, &state));
        let op = read(&mut env, &op);
        let arg1 = read(&mut env, &arg1);
        let arg2 = read(&mut env, &arg2);
        parsed.apply_op(&op, &arg1, &arg2);
        env.new_string(parsed.serialize())
            .map(|s| s.into_raw())
            .unwrap_or(std::ptr::null_mut())
    }));
    result.unwrap_or(std::ptr::null_mut())
}

/// Query one slice of the serialized state as tab-separated lines:
/// favorites, dock, hidden, tags, assignments, names, settings.
#[no_mangle]
pub extern "system" fn Java_dev_n3vzery_rustylauncher_NativeCore_nativeStateQuery(
    mut env: JNIEnv,
    _class: JClass,
    state: JString,
    what: JString,
) -> jstring {
    let result = catch_unwind(AssertUnwindSafe(|| {
        let state: String = env.get_string(&state).map(|s| s.into()).unwrap_or_default();
        let what: String = env.get_string(&what).map(|s| s.into()).unwrap_or_default();
        let parsed = rusty_launcher_core::state::LauncherState::parse(&state);
        env.new_string(parsed.query(&what))
            .map(|s| s.into_raw())
            .unwrap_or(std::ptr::null_mut())
    }));
    result.unwrap_or(std::ptr::null_mut())
}

/// Rank app shortcuts for a query. Input is the shell shortcut block
/// (tab-separated lines, see core extras), output is ranked keys,
/// one per line. Matching lives in Rust, LauncherApps in Kotlin.
#[no_mangle]
pub extern "system" fn Java_dev_n3vzery_rustylauncher_NativeCore_nativeShortcutSearch(
    mut env: JNIEnv,
    _class: JClass,
    query: JString,
    block: JString,
) -> jstring {
    let result = catch_unwind(AssertUnwindSafe(|| {
        let read = |env: &mut JNIEnv, s: &JString| -> String {
            env.get_string(s).map(|v| v.into()).unwrap_or_default()
        };
        let query = read(&mut env, &query);
        let block = read(&mut env, &block);
        let entries = rusty_launcher_core::extras::parse_shortcuts(&block);
        let keys = rusty_launcher_core::extras::search_shortcuts(&query, &entries, 8);
        env.new_string(keys.join("\n"))
            .map(|s| s.into_raw())
            .unwrap_or(std::ptr::null_mut())
    }));
    result.unwrap_or(std::ptr::null_mut())
}

/// Parse an icon pack mapping (raw XML text or tab-separated pairs)
/// into component to drawable lines for the shell icon loader.
#[no_mangle]
pub extern "system" fn Java_dev_n3vzery_rustylauncher_NativeCore_nativeAppfilter(
    mut env: JNIEnv,
    _class: JClass,
    text: JString,
) -> jstring {
    let result = catch_unwind(AssertUnwindSafe(|| {
        let text: String = env.get_string(&text).map(|s| s.into()).unwrap_or_default();
        let map = rusty_launcher_core::extras::parse_appfilter(&text);
        env.new_string(rusty_launcher_core::extras::appfilter_to_text(&map))
            .map(|s| s.into_raw())
            .unwrap_or(std::ptr::null_mut())
    }));
    result.unwrap_or(std::ptr::null_mut())
}

/// Reduce active notifications to badge counts per package. Input
/// lines are package and group-summary flag, tab-separated.
#[no_mangle]
pub extern "system" fn Java_dev_n3vzery_rustylauncher_NativeCore_nativeBadgeCounts(
    mut env: JNIEnv,
    _class: JClass,
    text: JString,
    own_package: JString,
) -> jstring {
    let result = catch_unwind(AssertUnwindSafe(|| {
        let read = |env: &mut JNIEnv, s: &JString| -> String {
            env.get_string(s).map(|v| v.into()).unwrap_or_default()
        };
        let text = read(&mut env, &text);
        let own = read(&mut env, &own_package);
        let counts = rusty_launcher_core::extras::badge_counts(&text, &own);
        env.new_string(rusty_launcher_core::extras::badge_counts_to_text(&counts))
            .map(|s| s.into_raw())
            .unwrap_or(std::ptr::null_mut())
    }));
    result.unwrap_or(std::ptr::null_mut())
}
