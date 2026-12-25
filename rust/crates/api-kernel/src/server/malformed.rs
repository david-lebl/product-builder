//! zio-http's own 400 bodies (not the `ApiError` envelope):
//! `{"name":"MalformedBody"|"MalformedPath","message":…}`, and the jsoniter-scala decode error texts
//! (`"<reason>, offset: 0x0000001c, buf:\n<hex dump>"`) the `MalformedBody` message embeds.

use axum::response::{IntoResponse, Response};
use http::{HeaderValue, StatusCode, header};
use serde::Serialize;
use serde_json::error::Category;

#[derive(Serialize)]
struct ZioHttpError<'a> {
    name: &'a str,
    message: &'a str,
}

fn zio_http_error(name: &str, message: &str) -> Response {
    let body = serde_json::to_vec(&ZioHttpError { name, message }).expect("serializable");
    (
        StatusCode::BAD_REQUEST,
        [(
            header::CONTENT_TYPE,
            HeaderValue::from_static("application/json"),
        )],
        body,
    )
        .into_response()
}

/// 400 `{"name":"MalformedBody","message":"Malformed request body failed to decode: <detail>"}`.
pub fn malformed_body(detail: &str) -> Response {
    zio_http_error(
        "MalformedBody",
        &format!("Malformed request body failed to decode: {detail}"),
    )
}

/// 400 `MalformedBody` for a JSON body serde could not decode as the expected type, with the jsoniter-scala
/// message the Scala server sends (see [`jsoniter_message`]).
pub fn malformed_json_body(error: &serde_json::Error, body: &[u8]) -> Response {
    malformed_body(&jsoniter_message(error, body))
}

/// 400 `MalformedBody` for a request whose `Content-Type` is not JSON (zio-http prints its `MediaType`).
pub fn malformed_content_type(content_type: &str) -> Response {
    malformed_body(&format!(
        "MediaType: Some({})",
        zio_media_type_string(content_type)
    ))
}

/// 400 `{"name":"MalformedPath","message":"Malformed path <path> failed to decode using <template>: <detail>"}` —
/// a typed path segment of an **endpoint** route failed to decode (`path` percent-decoded, `template` with
/// `{name}` placeholders).
pub fn malformed_path(path: &str, template: &str, detail: &str) -> Response {
    zio_http_error(
        "MalformedPath",
        &format!("Malformed path {path} failed to decode using {template}: {detail}"),
    )
}

/// 400 `{"name":"MalformedPath","message":"Malformed path segment '<raw>': <detail>"}` — a path segment of a
/// **plain** (download) route failed to decode (Scala `ApiServer.pathSegment`).
pub fn malformed_path_segment(raw: &str, detail: &str) -> Response {
    zio_http_error(
        "MalformedPath",
        &format!("Malformed path segment '{raw}': {detail}"),
    )
}

/// The Scala `toString` of a zio-http `MediaType` for a content type the JSON routes refuse. The known types carry
/// zio-http's registry data; others get the generic shape (not compressible, not binary, no extensions).
fn zio_media_type_string(content_type: &str) -> String {
    let mut parts = content_type.split(';');
    let essence = parts.next().unwrap_or("").trim().to_ascii_lowercase();
    let params: Vec<String> = parts
        .filter_map(|p| {
            let (k, v) = p.split_once('=')?;
            Some(format!(
                "{} -> {}",
                k.trim().to_ascii_lowercase(),
                v.trim().trim_matches('"')
            ))
        })
        .collect();
    let params = format!("Map({})", params.join(", "));
    let (main, sub) = essence.split_once('/').unwrap_or((essence.as_str(), ""));
    let (compressible, binary, extensions) = match essence.as_str() {
        "text/plain" => (true, false, "txt, text, conf, def, list, log, in, ini"),
        "text/html" => (true, false, "html, htm, shtml"),
        "text/csv" => (true, false, "csv"),
        "application/xml" => (true, false, "xml, xsl, xsd, rng"),
        "application/x-www-form-urlencoded" => (true, false, ""),
        "multipart/form-data" => (false, false, ""),
        "application/octet-stream" => (false, true, ""),
        _ => (false, false, ""),
    };
    format!("MediaType({main},{sub},{compressible},{binary},List({extensions}),Map(),{params})")
}

// ── jsoniter-scala decode error texts ───────────────────────────────────────

/// The jsoniter-scala error text for a body serde failed to decode: `"<reason>, offset: 0x%08x, buf:\n<dump>"`.
///
/// serde's error is translated to the reason jsoniter reports for the same input (`unexpected end of input`,
/// `missing required field "x"`, `illegal discriminator`, `expected '"'`, `expected '{'`, …; validation messages
/// of opaque types pass through unchanged) and the offset of the byte jsoniter points at, then the hex dump is
/// rendered exactly like jsoniter's `appendHexDump` (16 bytes per row, 2 rows before / 2 after the offset row).
/// Exact for every malformed-body transcript recorded from the Scala server; other inputs get the closest reason.
pub fn jsoniter_message(error: &serde_json::Error, body: &[u8]) -> String {
    let (reason, offset) = jsoniter_reason(error, body);
    format!(
        "{reason}, offset: 0x{offset:08x}, buf:\n{}",
        hex_dump(body, offset)
    )
}

fn jsoniter_reason(error: &serde_json::Error, body: &[u8]) -> (String, usize) {
    if error.classify() == Category::Eof {
        return ("unexpected end of input".to_string(), body.len());
    }
    let idx = byte_index(body, error.line(), error.column());
    let full = error.to_string();
    let suffix = format!(" at line {} column {}", error.line(), error.column());
    let msg = full.strip_suffix(&suffix).unwrap_or(&full);

    match error.classify() {
        Category::Syntax => (syntax_reason(msg), idx),
        Category::Data => data_reason(msg, body, idx),
        Category::Io | Category::Eof => (msg.to_string(), idx),
    }
}

fn syntax_reason(msg: &str) -> String {
    match msg {
        "trailing characters" => "expected end of input".to_string(),
        "expected `,` or `}`" => "expected '}' or ','".to_string(),
        "expected `,` or `]`" => "expected ']' or ','".to_string(),
        "key must be a string" => "expected '\"'".to_string(),
        "invalid number" | "number out of range" => "illegal number".to_string(),
        "invalid escape" => "illegal escape sequence".to_string(),
        m if m.starts_with("control character") => "unescaped control character".to_string(),
        m => m.replace('`', "'"),
    }
}

fn data_reason(msg: &str, body: &[u8], idx: usize) -> (String, usize) {
    if let Some(field) = between(msg, "missing field `", "`") {
        return (format!("missing required field \"{field}\""), idx);
    }
    if let Some(field) = between(msg, "duplicate field `", "`") {
        return (format!("duplicated field \"{field}\""), idx);
    }
    if msg.starts_with("unknown variant `") || is_unknown_named_value(msg) {
        // jsoniter reports a wrapped-sum key at the ':' after it.
        let mut offset = idx;
        if let Some(next) = next_non_ws(body, idx + 1)
            && body[next] == b':'
        {
            offset = next;
        }
        return ("illegal discriminator".to_string(), offset);
    }
    if let Some(rest) = msg.strip_prefix("invalid type: ")
        && let Some((_, expected)) = rest.rsplit_once(", expected ")
    {
        return (expected_token(expected), token_start(body, idx));
    }
    (msg.to_string(), idx)
}

/// `Invalid CustomerTier: unknown value 'Diamond'` (`mp_shared::named_enum!` decode error).
fn is_unknown_named_value(msg: &str) -> bool {
    msg.starts_with("Invalid ") && msg.contains(": unknown value '")
}

fn expected_token(expected: &str) -> String {
    let e = expected;
    let reason = if e.contains("string") || e.contains("Decimal") || e.contains("decimal") {
        "expected '\"'"
    } else if e.ends_with("variant") || e.starts_with("enum") || e == "variant identifier" {
        "expected '\"' or '{'"
    } else if e.starts_with("struct ") || e.starts_with("a struct") {
        "expected '{'"
    } else if e.contains("map") {
        "expected '{' or null"
    } else if e.contains("sequence") || e.contains("tuple") || e.contains("array") {
        "expected '[' or null"
    } else if e.contains("bool") {
        "illegal boolean"
    } else if is_number_type(e) {
        "illegal number"
    } else {
        return format!("expected {e}");
    };
    reason.to_string()
}

fn is_number_type(e: &str) -> bool {
    matches!(
        e,
        "i8" | "i16"
            | "i32"
            | "i64"
            | "i128"
            | "u8"
            | "u16"
            | "u32"
            | "u64"
            | "u128"
            | "f32"
            | "f64"
            | "isize"
            | "usize"
    ) || e.contains("number")
        || e.contains("integer")
}

fn between<'a>(msg: &'a str, prefix: &str, end: &str) -> Option<&'a str> {
    let rest = msg.strip_prefix(prefix)?;
    rest.find(end).map(|i| &rest[..i])
}

/// serde_json's 1-based line / column (in bytes) → the byte index of the last byte it consumed.
fn byte_index(body: &[u8], line: usize, column: usize) -> usize {
    let mut line_start = 0;
    let mut current = 1;
    if line > 1 {
        for (i, &b) in body.iter().enumerate() {
            if b == b'\n' {
                current += 1;
                if current == line {
                    line_start = i + 1;
                    break;
                }
            }
        }
    }
    (line_start + column.saturating_sub(1)).min(body.len())
}

fn is_ws(b: u8) -> bool {
    matches!(b, b' ' | b'\t' | b'\n' | b'\r')
}

fn next_non_ws(body: &[u8], from: usize) -> Option<usize> {
    (from..body.len()).find(|&i| !is_ws(body[i]))
}

/// The start of the JSON token serde stopped in (serde reports the end of a scalar, the byte before a peeked
/// container, or — for an enum given as a string — the closer after it; jsoniter reports the token's first byte).
fn token_start(body: &[u8], idx: usize) -> usize {
    let spans = token_spans(body);
    let Some(pos) = spans.iter().position(|&(_, end)| end >= idx) else {
        return idx;
    };
    let (start, _) = spans[pos];
    if start > idx {
        return start; // idx was whitespace before this token
    }
    match body[start] {
        b':' | b',' if pos + 1 < spans.len() => spans[pos + 1].0,
        b'}' | b']' if pos > 0 => spans[pos - 1].0,
        _ => start,
    }
}

/// `(first byte, last byte)` of every JSON token (strings, scalars, single structural bytes).
fn token_spans(body: &[u8]) -> Vec<(usize, usize)> {
    let mut spans = Vec::new();
    let mut i = 0;
    while i < body.len() {
        let b = body[i];
        if is_ws(b) {
            i += 1;
            continue;
        }
        let start = i;
        let end = match b {
            b'"' => {
                let mut j = i + 1;
                while j < body.len() && body[j] != b'"' {
                    j += if body[j] == b'\\' { 2 } else { 1 };
                }
                j.min(body.len().saturating_sub(1))
            }
            b'{' | b'}' | b'[' | b']' | b':' | b',' => i,
            _ => {
                let mut j = i;
                while j + 1 < body.len()
                    && !is_ws(body[j + 1])
                    && !matches!(body[j + 1], b'{' | b'}' | b'[' | b']' | b':' | b',' | b'"')
                {
                    j += 1;
                }
                j
            }
        };
        spans.push((start, end));
        i = end + 1;
    }
    spans
}

const DUMP_BORDER: &str =
    "+----------+-------------------------------------------------+------------------+";
const DUMP_HEADER: &str =
    "|          |  0  1  2  3  4  5  6  7  8  9  a  b  c  d  e  f | 0123456789abcdef |";

/// jsoniter-scala's `appendHexDump` with the default `hexDumpSize = 2`.
pub fn hex_dump(buf: &[u8], pos: usize) -> String {
    let start = (pos as i64 - 32).max(0) as usize & !15;
    let end = ((pos + 48) & !15).min(buf.len());
    let mut out = String::new();
    out.push_str(DUMP_BORDER);
    out.push('\n');
    out.push_str(DUMP_HEADER);
    out.push('\n');
    out.push_str(DUMP_BORDER);
    let mut row = start;
    while row < end {
        out.push_str(&format!("\n| {row:08x} | "));
        let mut ascii = String::with_capacity(16);
        let line = &buf[row..end.min(row + 16)];
        for &b in line {
            out.push_str(&format!("{b:02x} "));
            ascii.push(if (32..127).contains(&b) {
                b as char
            } else {
                '.'
            });
        }
        for _ in line.len()..16 {
            out.push_str("   ");
            ascii.push(' ');
        }
        out.push_str("| ");
        out.push_str(&ascii);
        out.push_str(" |");
        row += 16;
    }
    out.push('\n');
    out.push_str(DUMP_BORDER);
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn media_type_of_text_plain_matches_zio_http() {
        assert_eq!(
            zio_media_type_string("text/plain"),
            "MediaType(text,plain,true,false,List(txt, text, conf, def, list, log, in, ini),Map(),Map())"
        );
    }

    #[test]
    fn token_start_cases() {
        let body = br#"{"email": 42, "x": "abc", "y": {"a": 1}}"#;
        assert_eq!(token_start(body, 11), 10); // inside 42
        assert_eq!(token_start(body, 23), 19); // closing quote of "abc"
        assert_eq!(token_start(body, 30), 31); // the space before '{'
        assert_eq!(token_start(body, 29), 31); // the ':' before it
    }
}
