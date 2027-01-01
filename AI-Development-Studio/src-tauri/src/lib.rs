use serde::Serialize;
use std::{
    fs,
    path::{Component, Path, PathBuf},
    sync::Mutex,
};
use tauri::State;

const MAX_FILE_BYTES: u64 = 2 * 1024 * 1024;
const MAX_TREE_ENTRIES: usize = 5_000;
const MAX_TREE_DEPTH: usize = 12;

#[derive(Default)]
struct WorkspaceState {
    root: Mutex<Option<PathBuf>>,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct HostStatus {
    host: &'static str,
    version: &'static str,
    project_attached: bool,
    filesystem_ready: bool,
    execution_ready: bool,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct ProjectSummary {
    name: String,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct ProjectEntry {
    path: String,
    name: String,
    kind: &'static str,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct ProjectTree {
    entries: Vec<ProjectEntry>,
    truncated: bool,
}

fn current_root(state: &WorkspaceState) -> Result<PathBuf, String> {
    state.root.lock().map_err(|_| "工作区状态锁不可用".to_string())?
        .clone().ok_or_else(|| "尚未打开项目".to_string())
}

fn is_protected(path: &Path) -> bool {
    path.components().filter_map(|component| match component {
        Component::Normal(value) => value.to_str(),
        _ => None,
    }).any(|part| {
        let lower = part.to_ascii_lowercase();
        lower == ".git" || lower == "node_modules" || lower == ".ssh" ||
        lower == ".aws" || lower == ".config" || lower == ".kube" || lower == ".docker" ||
        lower == ".azure" || lower == ".npmrc" || lower == ".pypirc" || lower == ".netrc" ||
        lower == ".git-credentials" || lower == "credentials" || lower == "secret" ||
        lower == "secrets" || lower == ".env" || lower.starts_with(".env.") ||
        lower == "id_rsa" || lower == "id_ecdsa" || lower == "id_ed25519" ||
        lower.ends_with(".pem") || lower.ends_with(".key") || lower.ends_with(".p12") ||
        lower.ends_with(".pfx") || lower.ends_with(".keystore")
    })
}

fn safe_relative_path(raw: &str) -> Result<PathBuf, String> {
    if raw.trim().is_empty() || raw.contains(char::from(92)) ||
        raw.starts_with('/') || raw.starts_with('~') || raw.contains(':') {
        return Err("只允许项目内相对路径".into());
    }
    let mut clean = PathBuf::new();
    for part in raw.split('/') {
        match part {
            "" | "." => continue,
            ".." => return Err("检测到路径穿越".into()),
            value => clean.push(value),
        }
    }
    if clean.as_os_str().is_empty() || is_protected(&clean) {
        return Err("目标路径为空或属于受保护范围".into());
    }
    Ok(clean)
}

#[tauri::command]
fn get_host_status(state: State<'_, WorkspaceState>) -> HostStatus {
    let attached = state.root.lock().map(|guard| guard.is_some()).unwrap_or(false);
    HostStatus {
        host: "tauri",
        version: env!("CARGO_PKG_VERSION"),
        project_attached: attached,
        filesystem_ready: attached,
        execution_ready: false,
    }
}

#[tauri::command]
fn select_project_root(state: State<'_, WorkspaceState>) -> Result<Option<ProjectSummary>, String> {
    let Some(selected) = rfd::FileDialog::new().set_title("选择项目文件夹").pick_folder() else {
        return Ok(None);
    };
    let canonical = selected.canonicalize().map_err(|e| format!("无法解析项目目录：{e}"))?;
    if !canonical.is_dir() {
        return Err("所选路径不是文件夹".into());
    }
    if is_protected(&canonical) {
        return Err("不能将系统敏感目录或依赖目录作为项目根目录".into());
    }
    let name = canonical.file_name().and_then(|v| v.to_str()).unwrap_or("Project").to_string();
    *state.root.lock().map_err(|_| "工作区状态锁不可用".to_string())? = Some(canonical);
    Ok(Some(ProjectSummary { name }))
}

fn collect_tree(
    root: &Path,
    current: &Path,
    depth: usize,
    output: &mut Vec<ProjectEntry>,
    truncated: &mut bool,
) -> Result<(), String> {
    if depth > MAX_TREE_DEPTH || output.len() >= MAX_TREE_ENTRIES {
        *truncated = true;
        return Ok(());
    }
    let entries = fs::read_dir(current).map_err(|e| format!("无法读取目录：{e}"))?;
    for item in entries {
        if output.len() >= MAX_TREE_ENTRIES {
            *truncated = true;
            break;
        }
        let entry = item.map_err(|e| format!("读取目录项失败：{e}"))?;
        let kind = entry.file_type().map_err(|e| format!("读取文件类型失败：{e}"))?;
        if kind.is_symlink() || (!kind.is_dir() && !kind.is_file()) {
            continue;
        }
        let path = entry.path();
        let canonical = match path.canonicalize() {
            Ok(value) => value,
            Err(_) => continue,
        };
        if canonical != path || !canonical.starts_with(root) {
            continue;
        }
        let relative = path.strip_prefix(root).map_err(|_| "目录项越过项目根目录".to_string())?;
        if is_protected(relative) {
            continue;
        }
        let name = entry.file_name().to_string_lossy().into_owned();
        let rel = relative.to_string_lossy().replace(char::from(92), "/");
        let is_dir = kind.is_dir();
        output.push(ProjectEntry { path: rel, name, kind: if is_dir { "directory" } else { "file" } });
        if is_dir {
            collect_tree(root, &path, depth + 1, output, truncated)?;
        }
    }
    Ok(())
}

#[tauri::command]
fn list_project_files(state: State<'_, WorkspaceState>) -> Result<ProjectTree, String> {
    let root = current_root(&state)?.canonicalize().map_err(|e| format!("项目根目录不可用：{e}"))?;
    let mut entries = Vec::new();
    let mut truncated = false;
    collect_tree(&root, &root, 0, &mut entries, &mut truncated)?;
    entries.sort_by(|a, b| a.path.to_lowercase().cmp(&b.path.to_lowercase()));
    Ok(ProjectTree { entries, truncated })
}

#[tauri::command]
fn read_project_file(relative_path: String, state: State<'_, WorkspaceState>) -> Result<String, String> {
    let root = current_root(&state)?.canonicalize().map_err(|e| format!("项目根目录不可用：{e}"))?;
    let relative = safe_relative_path(&relative_path)?;
    let target = root.join(relative).canonicalize().map_err(|e| format!("无法打开文件：{e}"))?;
    if !target.starts_with(&root) || is_protected(target.strip_prefix(&root).unwrap_or(Path::new(""))) {
        return Err("文件解析结果越过项目范围或属于受保护路径".into());
    }
    let metadata = fs::metadata(&target).map_err(|e| format!("无法读取文件信息：{e}"))?;
    if !metadata.is_file() {
        return Err("目标不是普通文件".into());
    }
    if metadata.len() > MAX_FILE_BYTES {
        return Err("文件超过 2 MB 读取限制".into());
    }
    fs::read_to_string(&target).map_err(|e| format!("文件不是可读取的 UTF-8 文本：{e}"))
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    tauri::Builder::default()
        .manage(WorkspaceState::default())
        .invoke_handler(tauri::generate_handler![
            get_host_status,
            select_project_root,
            list_project_files,
            read_project_file
        ])
        .run(tauri::generate_context!())
        .expect("failed to run AI Development Studio");
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rejects_parent_and_absolute_paths() {
        assert!(safe_relative_path("../outside").is_err());
        assert!(safe_relative_path("/etc/passwd").is_err());
        assert!(safe_relative_path("C:/Windows/file").is_err());
        assert!(safe_relative_path(r"src\secret").is_err());
    }

    #[test]
    fn rejects_protected_paths() {
        assert!(safe_relative_path(".env.local").is_err());
        assert!(safe_relative_path(".ssh/key").is_err());
        assert!(safe_relative_path("certs/private.pem").is_err());
        assert!(safe_relative_path("node_modules/pkg/index.js").is_err());
    }

    #[test]
    fn accepts_project_relative_file() {
        assert_eq!(safe_relative_path("./src/main.rs").unwrap(), PathBuf::from("src/main.rs"));
    }
}
