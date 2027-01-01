//! 项目路径边界。任何来自外部的路径都要先通过 `resolve`。
use crate::{Result, bail, secrets};
use std::path::{Path, PathBuf};

const MAX_PATH: usize = 400;

/// 校验相对路径并返回磁盘路径。拒绝越界、符号链接、版本库内部与敏感文件。
pub fn resolve(root: &Path, rel: &str) -> Result<PathBuf> {
    if rel.is_empty() || rel.len() > MAX_PATH {
        bail!("路径为空或过长");
    }
    let mut out = root.to_path_buf();
    for part in rel.split('/') {
        check_component(part, rel)?;
        out.push(part);
        match std::fs::symlink_metadata(&out) {
            Ok(m) if m.file_type().is_symlink() => bail!("路径包含符号链接: {rel}"),
            // Windows junction 不一定报告为 symlink，用规范化结果复核
            Ok(_) if !out.canonicalize()?.starts_with(root) => bail!("路径越出项目目录: {rel}"),
            _ => {}
        }
    }
    if secrets::is_sensitive(rel) {
        bail!("敏感文件，禁止访问: {rel}");
    }
    Ok(out)
}

fn check_component(part: &str, rel: &str) -> Result<()> {
    let bad_char = |c: char| {
        c.is_control() || matches!(c, '\\' | ':' | '*' | '?' | '"' | '<' | '>' | '|')
            // 零宽与双向控制字符：部分文件系统会忽略它们
            || matches!(c, '\u{200b}'..='\u{200f}' | '\u{202a}'..='\u{202e}' | '\u{2060}'..='\u{206f}' | '\u{feff}')
    };
    if part.is_empty() || part == "." || part == ".." || part.chars().any(bad_char) {
        bail!("非法路径: {rel}");
    }
    if part.ends_with('.') || part.ends_with(' ') {
        bail!("路径段不能以点或空格结尾: {rel}");
    }
    // Windows 8.3 短文件名（如 GIT~1）可绕过名称检查
    let b = part.as_bytes();
    if b.windows(2).any(|w| w[0] == b'~' && w[1].is_ascii_digit()) {
        bail!("不允许短文件名形式: {rel}");
    }
    if part.eq_ignore_ascii_case(".git") {
        bail!("禁止访问版本库内部目录: {rel}");
    }
    Ok(())
}
