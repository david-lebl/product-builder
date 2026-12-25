//! Duration parsing like ZIO `Config.Duration`: `java.time.Duration.parse` (ISO-8601) first, then
//! `scala.concurrent.duration.Duration(text)`. Negative durations are rejected (`std::time::Duration`).

use std::time::Duration;

pub(crate) fn parse(raw: &str) -> Option<Duration> {
    iso(raw).or_else(|| scala(raw))
}

/// `PnDTnHnMn.nS` (case-insensitive, at least one component, fraction only on seconds).
fn iso(raw: &str) -> Option<Duration> {
    let upper = raw.to_ascii_uppercase();
    let rest = upper
        .strip_prefix('+')
        .unwrap_or(&upper)
        .strip_prefix('P')?;
    let (date, time) = match rest.split_once('T') {
        Some((d, t)) if !t.is_empty() => (d, Some(t)),
        Some(_) => return None,
        None => (rest, None),
    };
    let mut nanos: u128 = 0;
    let mut any = false;
    if !date.is_empty() {
        let days = date.strip_suffix('D')?;
        nanos += whole(days)? * 86_400 * 1_000_000_000;
        any = true;
    }
    if let Some(mut t) = time {
        for (unit, factor) in [('H', 3_600u128), ('M', 60)] {
            if let Some(idx) = t.find(unit) {
                nanos += whole(&t[..idx])? * factor * 1_000_000_000;
                t = &t[idx + 1..];
                any = true;
            }
        }
        if !t.is_empty() {
            let secs = t.strip_suffix('S')?;
            nanos += fraction(secs, 1_000_000_000)?;
            any = true;
        }
    }
    if !any {
        return None;
    }
    to_duration(nanos)
}

fn whole(s: &str) -> Option<u128> {
    if s.is_empty() || !s.chars().all(|c| c.is_ascii_digit()) {
        return None;
    }
    s.parse().ok()
}

/// `12`, `12.5`, `.5` → value × `unit_nanos`, truncated to whole nanoseconds.
fn fraction(s: &str, unit_nanos: u128) -> Option<u128> {
    let s = s.strip_prefix('+').unwrap_or(s);
    let (int, frac) = s.split_once('.').unwrap_or((s, ""));
    if int.is_empty() && frac.is_empty() {
        return None;
    }
    if !int.chars().chain(frac.chars()).all(|c| c.is_ascii_digit()) {
        return None;
    }
    let int: u128 = if int.is_empty() { 0 } else { int.parse().ok()? };
    let mut total = int.checked_mul(unit_nanos)?;
    let mut scale = unit_nanos;
    for digit in frac.chars().take(30) {
        scale /= 10;
        total += u128::from(digit.to_digit(10)?) * scale;
    }
    Some(total)
}

fn to_duration(nanos: u128) -> Option<Duration> {
    let secs = u64::try_from(nanos / 1_000_000_000).ok()?;
    Some(Duration::new(secs, (nanos % 1_000_000_000) as u32))
}

/// `scala.concurrent.duration.Duration(text)`: whitespace removed, `<number><unit>`.
fn scala(raw: &str) -> Option<Duration> {
    let compact: String = raw.chars().filter(|c| !c.is_whitespace()).collect();
    let unit_start = compact
        .char_indices()
        .rev()
        .take_while(|(_, c)| c.is_alphabetic())
        .last()
        .map(|(i, _)| i)?;
    let (value, unit) = compact.split_at(unit_start);
    let unit_nanos: u128 = match unit {
        "d" | "day" | "days" => 86_400_000_000_000,
        "h" | "hr" | "hrs" | "hour" | "hours" => 3_600_000_000_000,
        "m" | "min" | "mins" | "minute" | "minutes" => 60_000_000_000,
        "s" | "sec" | "secs" | "second" | "seconds" => 1_000_000_000,
        "ms" | "milli" | "millis" | "millisecond" | "milliseconds" => 1_000_000,
        "µs" | "micro" | "micros" | "microsecond" | "microseconds" => 1_000,
        "ns" | "nano" | "nanos" | "nanosecond" | "nanoseconds" => 1,
        _ => return None,
    };
    to_duration(fraction(value, unit_nanos)?)
}
