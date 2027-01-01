//! 项目扫描与语言识别。
use crate::{paths, secrets};
use serde::Serialize;
use std::{collections::BTreeMap, fs, path::Path};

const SKIP_DIRS: [&str; 12] = [
    ".git", "node_modules", "target", "build", "dist", "out", "bin", "obj", "vendor", ".gradle",
    ".idea", "__pycache__",
];
pub const MAX_FILES: usize = 4000;
pub const MAX_FILE_BYTES: u64 = 1024 * 1024;

#[derive(Serialize, Clone)]
pub struct Overview {
    pub name: String,
    pub files: Vec<String>,
    pub truncated: bool,
    pub languages: BTreeMap<&'static str, usize>,
    pub build_systems: Vec<&'static str>,
}

pub fn language_of(path: &str) -> Option<&'static str> {
    let ext = Path::new(path).extension()?.to_str()?.to_ascii_lowercase();
    Some(match ext.as_str() {
        "html" | "htm" => "HTML",
        "css" => "CSS",
        "js" | "mjs" | "cjs" | "jsx" | "ts" | "tsx" => "JavaScript",
        "php" => "PHP",
        "rs" => "Rust",
        "java" => "Java",
        "cpp" | "cc" | "cxx" | "hpp" | "hh" | "h" => "C++",
        "cs" => "C#",
        "lua" => "Lua",
        _ => return None,
    })
}

/// 不跟随符号链接；敏感文件不进入清单。
pub fn scan(root: &Path) -> Overview {
    let mut files = Vec::new();
    let mut truncated = false;
    let mut stack = vec![String::new()];
    while let Some(dir) = stack.pop() {
        let Ok(entries) = fs::read_dir(root.join(&dir)) else { continue };
        let mut entries: Vec<_> = entries.flatten().collect();
        entries.sort_by_key(|e| e.file_name());
        for e in entries {
            let Some(name) = e.file_name().to_str().map(String::from) else { continue };
            let Ok(kind) = e.file_type() else { continue };
            let rel = if dir.is_empty() { name.clone() } else { format!("{dir}/{name}") };
            if kind.is_dir() {
                if !SKIP_DIRS.contains(&name.as_str()) && !secrets::is_sensitive(&rel) {
                    stack.push(rel);
                }
            } else if kind.is_file() && paths::resolve(root, &rel).is_ok() {
                if files.len() >= MAX_FILES {
                    truncated = true;
                } else {
                    files.push(rel);
                }
            }
        }
    }
    files.sort();
    let mut languages = BTreeMap::new();
    for f in &files {
        if let Some(l) = language_of(f) {
            *languages.entry(l).or_insert(0) += 1;
        }
    }
    let has = |n: &str| root.join(n).is_file();
    let mut build_systems = Vec::new();
    for (system, found) in [
        ("cargo", has("Cargo.toml")),
        ("maven", has("pom.xml")),
        ("gradle", has("build.gradle") || has("build.gradle.kts") || has("settings.gradle") || has("settings.gradle.kts")),
        ("npm", has("package.json")),
        ("cmake", has("CMakeLists.txt")),
        ("dotnet", files.iter().any(|f| !f.contains('/') && (f.ends_with(".sln") || f.ends_with(".csproj")))),
        ("composer", has("composer.json")),
    ] {
        if found {
            build_systems.push(system);
        }
    }
    Overview {
        name: root.file_name().and_then(|n| n.to_str()).unwrap_or("project").to_string(),
        files,
        truncated,
        languages,
        build_systems,
    }
}
