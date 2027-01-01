use serde::Serialize;
use sha2::{Digest, Sha256};
use std::{
    collections::HashMap,
    fs,
    io::Write,
    path::{Component, Path, PathBuf},
    sync::{atomic::{AtomicU64, Ordering}, Mutex},
    time::{Duration, SystemTime, UNIX_EPOCH},
};
use tauri::{Manager, State};

const MAX_FILE_BYTES: u64 = 2 * 1024 * 1024;
const MAX_TREE_ENTRIES: usize = 5_000;
const MAX_TREE_DEPTH: usize = 12;
const PROPOSAL_TTL: Duration = Duration::from_secs(10 * 60);
static PROPOSAL_COUNTER: AtomicU64 = AtomicU64::new(1);
static PROJECT_COUNTER: AtomicU64 = AtomicU64::new(1);

#[derive(Default)]
struct WorkspaceState {
    root: Mutex<Option<PathBuf>>,
    project_id: Mutex<Option<String>>,
    revision: std::sync::atomic::AtomicU64,
    proposals: Mutex<HashMap<String, FileProposal>>,
}

#[derive(Clone)]
struct FileProposal {
    project_root: PathBuf,
    project_id: String,
    path: String,
    reason: String,
    original: Option<Vec<u8>>,
    original_permissions: Option<fs::Permissions>,
    proposed: Vec<u8>,
    created_at: SystemTime,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct HostStatus {
    host: &'static str,
    version: &'static str,
    project_attached: bool,
    filesystem_ready: bool,
    file_write_ready: bool,
    process_execution_ready: bool,
    project_id: Option<String>,
    revision: u64,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct ProjectSummary {
    name: String,
    project_id: String,
    revision: u64,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct ProjectFile {
    content: String,
    sha256: String,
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

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct ProposalPreview {
    id: String,
    path: String,
    action: &'static str,
    reason: String,
    diff_preview: String,
    expires_in_seconds: u64,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct ApplyResult {
    path: String,
    snapshot_id: Option<String>,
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
        lower == ".aws" || lower == ".config" || lower == ".kube" ||
        lower == ".docker" || lower == ".azure" || lower == ".npmrc" ||
        lower == ".pypirc" || lower == ".netrc" || lower == ".git-credentials" ||
        lower == "credentials" || lower == "secret" || lower == "secrets" ||
        lower == ".env" || lower.starts_with(".env.") || lower == "id_rsa" ||
        lower == "id_ecdsa" || lower == "id_ed25519" || lower.ends_with(".pem") ||
        lower.ends_with(".key") || lower.ends_with(".p12") || lower.ends_with(".pfx") ||
        lower.ends_with(".keystore")
    })
}

fn sha256_hex(bytes: &[u8]) -> String {
    let digest = Sha256::digest(bytes);
    format!("{digest:x}")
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

fn ensure_parent_inside(root: &Path, target: &Path) -> Result<PathBuf, String> {
    let parent = target.parent().ok_or_else(|| "目标路径没有父目录".to_string())?;
    let canonical_parent = parent.canonicalize().map_err(|e| format!("目标父目录不可用：{e}"))?;
    if !canonical_parent.starts_with(root) || canonical_parent.as_path() != parent {
        return Err("目标父目录包含符号链接或越过项目根目录".into());
    }
    Ok(canonical_parent)
}

fn make_diff_preview(original: Option<&[u8]>, proposed: &[u8]) -> String {
    let before = original.map(|v| String::from_utf8_lossy(v).into_owned()).unwrap_or_default();
    let after = String::from_utf8_lossy(proposed).into_owned();
    if before == after {
        return "内容没有变化。".into();
    }
    let old: Vec<&str> = before.lines().collect();
    let new: Vec<&str> = after.lines().collect();
    let mut prefix = 0;
    while prefix < old.len() && prefix < new.len() && old[prefix] == new[prefix] { prefix += 1; }
    let mut suffix = 0;
    while suffix < old.len().saturating_sub(prefix) && suffix < new.len().saturating_sub(prefix) &&
        old[old.len() - 1 - suffix] == new[new.len() - 1 - suffix] { suffix += 1; }
    let mut lines = vec!["--- 当前文件".to_string(), "+++ 提议内容".to_string()];
    for line in old.iter().take(prefix).skip(prefix.saturating_sub(3)) { lines.push(format!(" {line}")); }
    let old_end = old.len().saturating_sub(suffix);
    let new_end = new.len().saturating_sub(suffix);
    for line in old.iter().skip(prefix).take(old_end.saturating_sub(prefix)).take(120) { lines.push(format!("-{line}")); }
    for line in new.iter().skip(prefix).take(new_end.saturating_sub(prefix)).take(120) { lines.push(format!("+{line}")); }
    if old_end.saturating_sub(prefix) > 120 || new_end.saturating_sub(prefix) > 120 {
        lines.push("… 变更内容过长，预览已截断；完整内容仍会在审批前由编辑器展示。".into());
    }
    for line in old.iter().skip(old_end).take(3) { lines.push(format!(" {line}")); }
    lines.join("\n")
}

#[tauri::command]
fn get_host_status(state: State<'_, WorkspaceState>) -> HostStatus {
    let attached = state.root.lock().map(|guard| guard.is_some()).unwrap_or(false);
    let project_id = state.project_id.lock().ok().and_then(|guard| guard.clone());
    HostStatus {
        host: "tauri",
        version: env!("CARGO_PKG_VERSION"),
        project_attached: attached,
        filesystem_ready: attached,
        file_write_ready: attached,
        process_execution_ready: false,
        project_id,
        revision: state.revision.load(Ordering::Relaxed),
    }
}

#[tauri::command]
fn select_project_root(state: State<'_, WorkspaceState>) -> Result<Option<ProjectSummary>, String> {
    let Some(selected) = rfd::FileDialog::new().set_title("选择项目文件夹").pick_folder() else {
        return Ok(None);
    };
    let canonical = selected.canonicalize().map_err(|e| format!("无法解析项目目录：{e}"))?;
    if !canonical.is_dir() { return Err("所选路径不是文件夹".into()); }
    if is_protected(&canonical) { return Err("不能将系统敏感目录或依赖目录作为项目根目录".into()); }
    let name = canonical.file_name().and_then(|v| v.to_str()).unwrap_or("Project").to_string();
    let sequence = PROJECT_COUNTER.fetch_add(1, Ordering::Relaxed);
    let project_id = format!("project-{}-{}-{sequence}", SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().as_nanos(), std::process::id());
    *state.root.lock().map_err(|_| "工作区状态锁不可用".to_string())? = Some(canonical);
    *state.project_id.lock().map_err(|_| "项目身份锁不可用".to_string())? = Some(project_id.clone());
    state.revision.store(0, Ordering::Relaxed);
    state.proposals.lock().map_err(|_| "提案状态锁不可用".to_string())?.clear();
    Ok(Some(ProjectSummary { name, project_id, revision: 0 }))
}

fn collect_tree(root: &Path, current: &Path, depth: usize, output: &mut Vec<ProjectEntry>, truncated: &mut bool) -> Result<(), String> {
    if depth > MAX_TREE_DEPTH || output.len() >= MAX_TREE_ENTRIES { *truncated = true; return Ok(()); }
    let entries = fs::read_dir(current).map_err(|e| format!("无法读取目录：{e}"))?;
    for item in entries {
        if output.len() >= MAX_TREE_ENTRIES { *truncated = true; break; }
        let entry = item.map_err(|e| format!("读取目录项失败：{e}"))?;
        let kind = entry.file_type().map_err(|e| format!("读取文件类型失败：{e}"))?;
        if kind.is_symlink() || (!kind.is_dir() && !kind.is_file()) { continue; }
        let path = entry.path();
        let canonical = match path.canonicalize() { Ok(value) => value, Err(_) => continue };
        if canonical != path || !canonical.starts_with(root) { continue; }
        let relative = path.strip_prefix(root).map_err(|_| "目录项越过项目根目录".to_string())?;
        if is_protected(relative) { continue; }
        let name = entry.file_name().to_string_lossy().into_owned();
        let rel = relative.to_string_lossy().replace(char::from(92), "/");
        let is_dir = kind.is_dir();
        output.push(ProjectEntry { path: rel, name, kind: if is_dir { "directory" } else { "file" } });
        if is_dir { collect_tree(root, &path, depth + 1, output, truncated)?; }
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
fn read_project_file(relative_path: String, state: State<'_, WorkspaceState>) -> Result<ProjectFile, String> {
    let root = current_root(&state)?.canonicalize().map_err(|e| format!("项目根目录不可用：{e}"))?;
    let relative = safe_relative_path(&relative_path)?;
    let target = root.join(relative).canonicalize().map_err(|e| format!("无法打开文件：{e}"))?;
    if !target.starts_with(&root) || is_protected(target.strip_prefix(&root).unwrap_or(Path::new(""))) {
        return Err("文件解析结果越过项目范围或属于受保护路径".into());
    }
    let metadata = fs::metadata(&target).map_err(|e| format!("无法读取文件信息：{e}"))?;
    if !metadata.is_file() { return Err("目标不是普通文件".into()); }
    if metadata.len() > MAX_FILE_BYTES { return Err("文件超过 2 MB 读取限制".into()); }
    let bytes = fs::read(&target).map_err(|e| format!("无法读取文件：{e}"))?;
    if bytes.len() as u64 > MAX_FILE_BYTES { return Err("文件读取期间超过 2 MB 限制".into()); }
    let content = String::from_utf8(bytes.clone()).map_err(|e| format!("文件不是可读取的 UTF-8 文本：{e}"))?;
    Ok(ProjectFile { content, sha256: sha256_hex(&bytes) })
}

#[tauri::command]
fn propose_file_write(relative_path: String, expected_action: String, expected_hash: Option<String>, expected_project_id: String, expected_revision: u64, content: String, reason: String, state: State<'_, WorkspaceState>) -> Result<ProposalPreview, String> {
    if content.len() as u64 > MAX_FILE_BYTES { return Err("提议内容超过 2 MB 限制".into()); }
    if reason.trim().is_empty() || reason.len() > 500 { return Err("变更原因必须为 1 至 500 个字符".into()); }
    let root = current_root(&state)?.canonicalize().map_err(|e| format!("项目根目录不可用：{e}"))?;
    let active_project_id = state.project_id.lock().map_err(|_| "项目身份锁不可用".to_string())?.clone().ok_or_else(|| "项目身份不可用".to_string())?;
    if active_project_id != expected_project_id || state.revision.load(Ordering::Relaxed) != expected_revision { return Err("项目或项目版本已变化，请重新导出上下文并生成请求".into()); }
    let relative = safe_relative_path(&relative_path)?;
    let target = root.join(&relative);
    ensure_parent_inside(&root, &target)?;
    let mut original_permissions = None;
    let original = match fs::symlink_metadata(&target) {
        Ok(meta) => {
            if meta.file_type().is_symlink() || !meta.is_file() { return Err("目标不是普通文件或是符号链接".into()); }
            let canonical = target.canonicalize().map_err(|e| format!("目标文件不可用：{e}"))?;
            if !canonical.starts_with(&root) || canonical != target { return Err("目标文件包含符号链接或越过项目根目录".into()); }
            if meta.len() > MAX_FILE_BYTES { return Err("原文件超过 2 MB 保护上限".into()); }
            original_permissions = Some(meta.permissions());
            let bytes = fs::read(&target).map_err(|e| format!("无法读取原文件：{e}"))?;
            if bytes.len() as u64 > MAX_FILE_BYTES { return Err("原文件读取期间超过 2 MB 限制".into()); }
            if std::str::from_utf8(&bytes).is_err() { return Err("暂不支持覆盖二进制文件".into()); }
            Some(bytes)
        }
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => None,
        Err(error) => return Err(format!("无法检查目标文件：{error}")),
    };
    let actual_action = if original.is_some() { "update" } else { "create" };
    match (actual_action, expected_hash.as_deref(), original.as_deref()) {
        ("update", Some(expected), Some(bytes)) if expected == sha256_hex(bytes) => {},
        ("update", _, _) => return Err("目标文件版本与 AI 读取时的版本不一致，已阻止生成过期提案；请重新读取文件并生成请求".into()),
        ("create", None, None) => {},
        ("create", _, _) => return Err("新建文件请求不应携带旧文件哈希，或目标文件已存在".into()),
        _ => return Err("文件操作类型无效".into()),
    }
    if expected_action != actual_action { return Err(format!("AI 请求的是 {expected_action}，但文件当前状态要求 {actual_action}；请重新读取项目后生成提案")); }
    let mut proposals = state.proposals.lock().map_err(|_| "提案状态锁不可用".to_string())?;
    proposals.retain(|_, item| item.created_at.elapsed().unwrap_or_default() <= PROPOSAL_TTL);
    if proposals.len() >= 20 { return Err("待审批提案已达到 20 项上限，请先处理现有提案".into()); }
    if proposals.values().any(|item| item.path == relative_path) {
        return Err("该文件已有待审批提案，请先处理旧提案".into());
    }
    let now = SystemTime::now();
    let sequence = PROPOSAL_COUNTER.fetch_add(1, Ordering::Relaxed);
    let id = format!("proposal-{}-{}-{sequence}", now.duration_since(UNIX_EPOCH).unwrap_or_default().as_nanos(), std::process::id());
    let proposed = content.into_bytes();
    let preview = ProposalPreview {
        id: id.clone(),
        path: relative_path.clone(),
        action: if original.is_some() { "update" } else { "create" },
        reason: reason.clone(),
        diff_preview: make_diff_preview(original.as_deref(), &proposed),
        expires_in_seconds: PROPOSAL_TTL.as_secs(),
    };
    proposals.insert(id, FileProposal { project_root: root.clone(), project_id: active_project_id, path: relative_path, reason, original, original_permissions, proposed, created_at: now });
    Ok(preview)
}

#[tauri::command]
fn apply_file_proposal(proposal_id: String, app: tauri::AppHandle, state: State<'_, WorkspaceState>) -> Result<ApplyResult, String> {
    let proposal = {
        let proposals = state.proposals.lock().map_err(|_| "提案状态锁不可用".to_string())?;
        proposals.get(&proposal_id).cloned().ok_or_else(|| "提案不存在或已处理".to_string())?
    };
    if proposal.created_at.elapsed().unwrap_or(PROPOSAL_TTL) > PROPOSAL_TTL {
        state.proposals.lock().map_err(|_| "提案状态锁不可用".to_string())?.remove(&proposal_id);
        return Err("提案已过期，请重新生成".into());
    }
    let root = current_root(&state)?.canonicalize().map_err(|e| format!("项目根目录不可用：{e}"))?;
    if root != proposal.project_root { return Err("提案所属项目已切换，必须重新生成提案".into()); }
    let active_project_id = state.project_id.lock().map_err(|_| "项目身份锁不可用".to_string())?.clone();
    if active_project_id.as_deref() != Some(proposal.project_id.as_str()) { return Err("提案所属项目会话已变化".into()); }
    let relative = safe_relative_path(&proposal.path)?;
    let target = root.join(relative);
    ensure_parent_inside(&root, &target)?;
    let current = match fs::symlink_metadata(&target) {
        Ok(meta) => {
            if meta.file_type().is_symlink() || !meta.is_file() { return Err("目标文件类型已变化".into()); }
            let canonical = target.canonicalize().map_err(|e| format!("目标文件不可用：{e}"))?;
            if canonical != target || !canonical.starts_with(&root) { return Err("目标文件路径已变化".into()); }
            if meta.len() > MAX_FILE_BYTES { return Err("目标文件超过 2 MB 保护上限".into()); }
            Some(fs::read(&target).map_err(|e| format!("无法重新读取目标文件：{e}"))?)
        }
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => None,
        Err(error) => return Err(format!("无法检查目标文件：{error}")),
    };
    if current != proposal.original { return Err("文件在提案生成后发生变化，已阻止覆盖。请重新读取并生成提案。".into()); }
    let action = if proposal.original.is_some() { "覆盖现有文件" } else { "创建新文件" };
    let preview = String::from_utf8_lossy(&proposal.proposed);
    let preview = preview.chars().take(900).collect::<String>();
    let description = format!("操作：{action}\n路径：{}\n原因：{}\n提案 ID：{}\n\n提议内容预览：\n{}\n\n确认后将写入项目文件。", proposal.path, proposal.reason, proposal_id, preview);
    let confirmed = rfd::MessageDialog::new()
        .set_level(rfd::MessageLevel::Warning)
        .set_title("AI Development Studio · 文件变更审批")
        .set_description(&description)
        .set_buttons(rfd::MessageButtons::YesNo)
        .show() == rfd::MessageDialogResult::Yes;
    if !confirmed { return Err("用户取消了文件变更".into()); }

    let root_now = current_root(&state)?.canonicalize().map_err(|e| format!("项目根目录不可用：{e}"))?;
    if root_now != root || root_now != proposal.project_root { return Err("审批期间项目根目录发生变化，已取消写入".into()); }
    let target_now = root_now.join(safe_relative_path(&proposal.path)?);
    ensure_parent_inside(&root_now, &target_now)?;
    let current_now = match fs::symlink_metadata(&target_now) {
        Ok(meta) => {
            if meta.file_type().is_symlink() || !meta.is_file() { return Err("审批期间目标文件类型发生变化".into()); }
            let canonical = target_now.canonicalize().map_err(|e| format!("目标文件不可用：{e}"))?;
            if canonical != target_now || !canonical.starts_with(&root_now) { return Err("审批期间目标文件路径发生变化".into()); }
            if meta.len() > MAX_FILE_BYTES { return Err("目标文件超过 2 MB 保护上限".into()); }
            let bytes = fs::read(&target_now).map_err(|e| format!("无法重新读取目标文件：{e}"))?;
            if bytes.len() as u64 > MAX_FILE_BYTES { return Err("目标文件读取期间超过 2 MB 限制".into()); }
            Some(bytes)
        }
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => None,
        Err(error) => return Err(format!("无法重新检查目标文件：{error}")),
    };
    if current_now != proposal.original { return Err("审批期间文件内容发生变化，已取消写入".into()); }

    let mut snapshot_id = None;
    if let Some(original) = &proposal.original {
        let mut backup_dir = app.path().app_data_dir().map_err(|e| format!("无法定位应用数据目录：{e}"))?;
        backup_dir.push("snapshots");
        fs::create_dir_all(&backup_dir).map_err(|e| format!("无法创建快照目录：{e}"))?;
        let backup = backup_dir.join(format!("{proposal_id}.bak"));
        fs::write(&backup, original).map_err(|e| format!("无法创建写入前快照：{e}"))?;
        snapshot_id = Some(proposal_id.clone());
    }

    let mut temporary = tempfile::NamedTempFile::new_in(target.parent().ok_or_else(|| "目标父目录不存在".to_string())?)
        .map_err(|e| format!("无法创建临时文件：{e}"))?;
    temporary.write_all(&proposal.proposed).map_err(|e| format!("写入临时文件失败：{e}"))?;
    if let Some(permissions) = &proposal.original_permissions {
        temporary.as_file().set_permissions(permissions.clone()).map_err(|e| format!("无法保留原文件权限：{e}"))?;
    }
    temporary.as_file().sync_all().map_err(|e| format!("同步临时文件失败：{e}"))?;
    if proposal.original.is_some() {
        temporary.persist(&target).map_err(|e| format!("原子替换失败，原文件保持不变：{}", e.error))?;
    } else {
        temporary.persist_noclobber(&target).map_err(|e| format!("新文件创建失败，目标可能已存在：{}", e.error))?;
    }
    state.proposals.lock().map_err(|_| "提案状态锁不可用".to_string())?.remove(&proposal_id);
    state.revision.fetch_add(1, Ordering::Relaxed);
    Ok(ApplyResult { path: proposal.path, snapshot_id })
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    tauri::Builder::default()
        .manage(WorkspaceState::default())
        .invoke_handler(tauri::generate_handler![
            get_host_status,
            select_project_root,
            list_project_files,
            read_project_file,
            propose_file_write,
            apply_file_proposal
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
    fn sha256_matches_known_vector() {
        assert_eq!(sha256_hex(b"abc"), "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    #[test]
    fn diff_preview_marks_removed_and_added_lines() {
        let diff = make_diff_preview(Some(b"before\\n"), b"after\\n");
        assert!(diff.contains("-before"));
        assert!(diff.contains("+after"));
    }

    #[test]
    fn accepts_project_relative_file() {
        assert_eq!(safe_relative_path("./src/main.rs").unwrap(), PathBuf::from("src/main.rs"));
    }
}
