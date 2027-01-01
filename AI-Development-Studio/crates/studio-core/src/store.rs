//! 补丁、快照与审计记录。状态保存在项目目录之外，AI 工具无法触及。
use crate::{Result, bail, hash, paths, random_id, secrets};
use serde::{Deserialize, Serialize};
use std::{
    collections::{BTreeMap, BTreeSet},
    fs,
    io::Write,
    path::{Path, PathBuf},
    time::{SystemTime, UNIX_EPOCH},
};

/// 单个文件的变化；`None` 表示文件不存在。
#[derive(Serialize, Deserialize, Clone, PartialEq, Debug)]
pub struct Change {
    pub path: String,
    pub before: Option<String>,
    pub after: Option<String>,
}

impl Change {
    /// 给用户本人看的原始 diff。
    pub fn diff(&self) -> String {
        self.diff_of(self.before.as_deref().unwrap_or(""), self.after.as_deref().unwrap_or(""))
    }

    /// 外发用：先对两侧整体脱敏再比较，片段里缺少上下文也不会漏。
    pub fn diff_redacted(&self) -> String {
        let clean = |s: &Option<String>| secrets::redact(s.as_deref().unwrap_or(""));
        self.diff_of(&clean(&self.before), &clean(&self.after))
    }

    fn diff_of(&self, a: &str, b: &str) -> String {
        let from = if self.before.is_some() { format!("a/{}", self.path) } else { "/dev/null".into() };
        let to = if self.after.is_some() { format!("b/{}", self.path) } else { "/dev/null".into() };
        similar::TextDiff::from_lines(a, b)
            .unified_diff()
            .context_radius(3)
            .header(&from, &to)
            .to_string()
    }
}

#[derive(Serialize, Deserialize, Clone, Copy, PartialEq, Debug)]
#[serde(rename_all = "snake_case")]
pub enum PatchStatus {
    Proposed,
    /// 正在写盘；若启动后仍为此状态说明上次中断，可回滚
    Applying,
    Applied,
    RolledBack,
}

#[derive(Serialize, Deserialize, Clone)]
pub struct Patch {
    pub id: String,
    pub changes: Vec<Change>,
    pub status: PatchStatus,
    pub source: String,
    pub created_at: u64,
}

#[derive(Serialize, Deserialize, Clone)]
pub struct Audit {
    pub at: u64,
    pub source: String,
    pub action: String,
    pub approved: bool,
    pub outcome: String,
}

#[derive(Serialize, Deserialize, Clone, Copy, PartialEq, Default)]
#[serde(rename_all = "snake_case")]
pub enum Mode {
    /// 默认：AI 只能生成补丁，由用户在界面里应用
    #[default]
    PatchOnly,
    Direct,
}

#[derive(Serialize, Deserialize, Default)]
pub struct State {
    pub mode: Mode,
    pub task: String,
    pub task_id: String,
    /// 外发文件哈希的盐，避免用哈希离线穷举文件里的密钥
    #[serde(default)]
    pub salt: String,
    pub patches: BTreeMap<String, Patch>,
    pub executed_batches: BTreeSet<String>,
    pub audit: Vec<Audit>,
    pub last_result: Option<String>,
}

pub fn now() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_secs()).unwrap_or(0)
}

pub struct Store {
    file: PathBuf,
    /// 独占锁：同一项目只允许一个实例
    _lock: fs::File,
    pub state: State,
}

impl Store {
    pub fn open(dir: &Path) -> Result<Self> {
        fs::create_dir_all(dir)?;
        #[cfg(unix)]
        fs::set_permissions(dir, std::os::unix::fs::PermissionsExt::from_mode(0o700))?;
        let lock = fs::OpenOptions::new().create(true).truncate(false).write(true).open(dir.join("lock"))?;
        if lock.try_lock().is_err() {
            bail!("该项目已被另一个实例打开");
        }
        let file = dir.join("state.json");
        let state = match fs::read(&file) {
            Ok(bytes) => serde_json::from_slice(&bytes)?,
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => State::default(),
            Err(e) => return Err(e.into()),
        };
        Ok(Self { file, _lock: lock, state })
    }

    pub fn save(&self) -> Result<()> {
        atomic_write(&self.file, &serde_json::to_vec_pretty(&self.state)?)
    }

    pub fn audit(&mut self, source: &str, action: String, approved: bool, outcome: String) {
        self.state.audit.push(Audit { at: now(), source: source.into(), action, approved, outcome });
        let extra = self.state.audit.len().saturating_sub(1000);
        self.state.audit.drain(..extra);
    }

    pub fn add_patch(&mut self, changes: Vec<Change>, source: &str) -> String {
        let id = format!("p-{}", random_id(6));
        self.state.patches.insert(
            id.clone(),
            Patch { id: id.clone(), changes, status: PatchStatus::Proposed, source: source.into(), created_at: now() },
        );
        id
    }

    /// 应用补丁。任一文件与生成补丁时不一致则整体拒绝。
    pub fn apply(&mut self, root: &Path, id: &str) -> Result<()> {
        let Some(patch) = self.state.patches.get(id).cloned() else { bail!("补丁不存在: {id}") };
        if patch.status != PatchStatus::Proposed {
            bail!("补丁 {id} 已处理过");
        }
        for c in &patch.changes {
            if read_current(root, &c.path)? != c.before {
                bail!("冲突：{} 在生成补丁后已被修改，请重新读取后再提案", c.path);
            }
        }
        self.set_status(id, PatchStatus::Applying)?;
        for (i, c) in patch.changes.iter().enumerate() {
            if let Err(e) = put(root, &c.path, c.after.as_deref()) {
                let mut restored = true;
                for done in &patch.changes[..i] {
                    restored &= put(root, &done.path, done.before.as_deref()).is_ok();
                }
                // 无法复原时保留 Applying，之后仍可回滚
                if restored {
                    self.set_status(id, PatchStatus::Proposed)?;
                }
                bail!("写入 {} 失败: {e}", c.path);
            }
        }
        self.set_status(id, PatchStatus::Applied)
    }

    /// 回滚。用户在应用后又改过文件时拒绝，避免覆盖。
    pub fn rollback(&mut self, root: &Path, id: &str) -> Result<()> {
        let Some(patch) = self.state.patches.get(id).cloned() else { bail!("补丁不存在: {id}") };
        if !matches!(patch.status, PatchStatus::Applied | PatchStatus::Applying) {
            bail!("补丁 {id} 当前状态不可回滚");
        }
        for c in &patch.changes {
            let cur = read_current(root, &c.path)?;
            let interrupted = patch.status == PatchStatus::Applying && cur == c.before;
            if cur != c.after && !interrupted {
                bail!("冲突：{} 在应用后又被修改，拒绝覆盖", c.path);
            }
        }
        // 中途失败时保持 Applying，可以重试回滚
        self.set_status(id, PatchStatus::Applying)?;
        for c in patch.changes.iter().rev() {
            put(root, &c.path, c.before.as_deref())?;
        }
        self.set_status(id, PatchStatus::RolledBack)
    }

    fn set_status(&mut self, id: &str, status: PatchStatus) -> Result<()> {
        if let Some(p) = self.state.patches.get_mut(id) {
            p.status = status;
        }
        self.save()
    }
}

/// 读取 UTF-8 文本文件；不存在返回 None。
pub fn read_current(root: &Path, rel: &str) -> Result<Option<String>> {
    let path = paths::resolve(root, rel)?;
    match fs::metadata(&path) {
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(None),
        Err(e) => Err(e.into()),
        Ok(m) if !m.is_file() => bail!("不是普通文件: {rel}"),
        Ok(m) if m.len() > crate::project::MAX_FILE_BYTES => bail!("文件超过 1 MB: {rel}"),
        Ok(_) => match String::from_utf8(fs::read(&path)?) {
            Ok(s) => Ok(Some(s)),
            Err(_) => bail!("二进制或非 UTF-8 文件: {rel}"),
        },
    }
}

pub fn file_hash(content: &str) -> String {
    hash(content.as_bytes())
}

fn put(root: &Path, rel: &str, content: Option<&str>) -> Result<()> {
    let path = paths::resolve(root, rel)?;
    match content {
        Some(c) => {
            if let Some(parent) = path.parent() {
                fs::create_dir_all(parent)?;
            }
            atomic_write(&path, c.as_bytes())
        }
        None => match fs::remove_file(path) {
            Err(e) if e.kind() != std::io::ErrorKind::NotFound => Err(e.into()),
            _ => Ok(()),
        },
    }
}

/// 同目录临时文件 + rename，保留原权限位。
fn atomic_write(path: &Path, data: &[u8]) -> Result<()> {
    let tmp = path.with_file_name(format!(".studio-{}.tmp", random_id(8)));
    let result = (|| -> Result<()> {
        let mut f = fs::OpenOptions::new().write(true).create_new(true).open(&tmp)?;
        f.write_all(data)?;
        f.sync_all()?;
        if let Ok(m) = fs::metadata(path) {
            fs::set_permissions(&tmp, m.permissions())?;
        }
        fs::rename(&tmp, path)?;
        Ok(())
    })();
    if result.is_err() {
        let _ = fs::remove_file(&tmp);
    }
    result
}
