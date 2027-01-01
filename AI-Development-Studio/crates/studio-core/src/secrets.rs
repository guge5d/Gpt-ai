//! 敏感信息保护：敏感文件不可读写，其余内容外发前脱敏。
use regex::Regex;
use std::{ops::Range, sync::LazyLock};

pub const REDACTED: &str = "[REDACTED-BY-STUDIO]";

/// `rel` 使用 `/` 分隔。比较一律小写，兼容大小写不敏感的文件系统。
pub fn is_sensitive(rel: &str) -> bool {
    let lower = rel.to_lowercase();
    let parts: Vec<&str> = lower.split('/').collect();
    let name = *parts.last().unwrap_or(&"");
    if parts.iter().any(|p| matches!(*p, ".ssh" | ".aws" | ".gnupg" | ".kube")) {
        return true;
    }
    if (name == ".env" || name.starts_with(".env.") || name.ends_with(".env"))
        && !matches!(name, ".env.example" | ".env.sample" | ".env.template")
    {
        return true;
    }
    const EXT: [&str; 7] = [".pem", ".key", ".p12", ".pfx", ".jks", ".keystore", ".tfstate"];
    const NAMES: [&str; 12] = [
        "id_rsa", "id_dsa", "id_ecdsa", "id_ed25519", ".npmrc", ".pypirc", ".netrc",
        ".git-credentials", "credentials", "credentials.json", "secrets.json", "local.properties",
    ];
    EXT.iter().any(|e| name.ends_with(e))
        || NAMES.contains(&name)
        || matches!(name, "secrets.yml" | "secrets.yaml" | "secrets.toml")
        || (name.starts_with("service-account") && name.ends_with(".json"))
}

/// 每个模式里名为 `s` 的分组（没有则整个匹配）是需要隐藏的部分。
static PATTERNS: LazyLock<Vec<Regex>> = LazyLock::new(|| {
    [
        r"(?s)-----BEGIN [A-Z ]*PRIVATE KEY-----.*?(-----END [A-Z ]*PRIVATE KEY-----|\z)",
        r"\bsk-[A-Za-z0-9_\-]{20,}",
        r"\bgh[pousr]_[A-Za-z0-9]{30,}",
        r"\bgithub_pat_[A-Za-z0-9_]{30,}",
        r"\bAKIA[0-9A-Z]{16}\b",
        r"\bAIza[0-9A-Za-z_\-]{30,}",
        // 仅匹配带引号的字面量赋值，避免误伤 `let token = next_token();`
        r#"(?i)(?:password|passwd|secret|api[_-]?key|access[_-]?token|auth[_-]?token)["']?\s*[:=]\s*["'](?<s>[^"'\r\n]{8,})["']"#,
        r"[a-z][a-z0-9+.\-]*://[^/\s:@]+:(?<s>[^/\s@]+)@",
    ]
    .iter()
    .map(|p| Regex::new(p).unwrap())
    .collect()
});

/// 敏感片段的字节区间，已排序合并。
pub fn spans(text: &str) -> Vec<Range<usize>> {
    let mut found: Vec<Range<usize>> = PATTERNS
        .iter()
        .flat_map(|re| re.captures_iter(text))
        .map(|c| c.name("s").unwrap_or_else(|| c.get(0).unwrap()).range())
        .collect();
    found.sort_by_key(|r| r.start);
    let mut merged: Vec<Range<usize>> = Vec::new();
    for r in found {
        match merged.last_mut() {
            Some(last) if r.start <= last.end => last.end = last.end.max(r.end),
            _ => merged.push(r),
        }
    }
    merged
}

/// 尽力而为的模式匹配，不能保证识别所有密钥。
pub fn redact(text: &str) -> String {
    let mut out = text.to_string();
    for r in spans(text).into_iter().rev() {
        out.replace_range(r, REDACTED);
    }
    out
}

/// 在脱敏视图中精确替换一处。匹配结果只取决于 AI 看得到的内容，
/// 因此无法用成败来试探密钥；改动也不能让原有密钥失去脱敏保护。
pub fn edit(text: &str, old: &str, new: &str) -> Result<String, &'static str> {
    const NOT_FOUND: &str = "edits.old 必须在（脱敏后的）文件内容中恰好出现一次";
    let view = redact(text);
    if old.is_empty() || view.matches(old).count() != 1 {
        return Err(NOT_FOUND);
    }
    let start = view.find(old).ok_or(NOT_FOUND)?;
    let end = start + old.len();
    let secrets = spans(text);
    // 把脱敏视图中的偏移换算回原文
    let (mut raw, mut shown) = (0usize, 0usize);
    for r in &secrets {
        let hidden_from = shown + (r.start - raw);
        let hidden_to = hidden_from + REDACTED.len();
        if end <= hidden_from {
            break;
        }
        if start < hidden_to {
            return Err(NOT_FOUND);
        }
        (raw, shown) = (r.end, hidden_to);
    }
    let at = raw + (start - shown);
    let mut result = text.to_string();
    result.replace_range(at..at + old.len(), new);
    let after = spans(&result);
    for r in &secrets {
        let moved = if r.end <= at { r.clone() } else { r.start - old.len() + new.len()..r.end - old.len() + new.len() };
        if !after.iter().any(|a| a.start <= moved.start && moved.end <= a.end) {
            return Err("该修改会使敏感内容失去脱敏保护，已拒绝");
        }
    }
    Ok(result)
}
