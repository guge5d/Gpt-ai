//! 人工中转与（后续）API 模式共用的请求协议。
use crate::{Result, bail};
use serde::{Deserialize, Serialize};
use serde_json::Value;

pub const PROTOCOL: &str = "ads-bridge";
pub const VERSION: &str = "1.0";
pub const MAX_RESPONSE: usize = 4 * 1024 * 1024;
pub const MAX_OPERATIONS: usize = 40;

#[derive(Deserialize, Serialize, Clone)]
pub struct Batch {
    pub protocol: String,
    pub version: String,
    pub task_id: String,
    pub batch_id: String,
    pub expected_project: String,
    pub operations: Vec<Operation>,
    #[serde(default)]
    pub request_metadata: Value,
}

#[derive(Deserialize, Serialize, Clone)]
pub struct Operation {
    pub operation_id: String,
    pub tool: String,
    #[serde(default)]
    pub arguments: Value,
    #[serde(default)]
    pub depends_on: Vec<String>,
    #[serde(default)]
    pub expected_file_hash: Option<String>,
}

#[derive(Serialize, Clone, Copy, PartialEq, Debug)]
#[serde(rename_all = "snake_case")]
pub enum Risk {
    /// 只读或只生成补丁，无需审批
    Safe,
    /// 修改项目文件
    Write,
    /// 删除、回滚、执行项目代码
    High,
}

pub fn risk_of(tool: &str) -> Result<Risk> {
    Ok(match tool {
        "project.inspect" | "project.search" | "file.read" | "file.diff" | "file.propose"
        => Risk::Safe,
        "file.create" | "file.apply" | "file.rename" => Risk::Write,
        // git 会执行仓库配置里的过滤器，与构建同级
        "file.delete" | "file.rollback" | "build.run" | "test.run" | "git.status" | "git.diff" => Risk::High,
        "debug.start" | "terminal.execute" => bail!("{tool} 尚未实现"),
        _ => bail!("未知工具: {tool}"),
    })
}

/// 从 AI 回复中提取 JSON：整段 JSON，或唯一一个含本协议标记的代码块。
pub fn parse(response: &str) -> Result<Batch> {
    if response.len() > MAX_RESPONSE {
        bail!("响应超过 4 MB");
    }
    let trimmed = response.trim();
    let mut found: Vec<Batch> = Vec::new();
    let mut last_error = None;
    let mut try_parse = |text: &str, found: &mut Vec<Batch>| match serde_json::from_str::<Batch>(text) {
        Ok(b) => found.push(b),
        Err(e) => last_error = Some(e.to_string()),
    };
    if trimmed.starts_with('{') {
        try_parse(trimmed, &mut found);
    } else {
        // 按 JSON 语法逐个定位对象，不依赖 Markdown 代码块（文件内容里可能含 ```）
        let mut pos = 0;
        while let Some(offset) = trimmed[pos..].find('{') {
            let start = pos + offset;
            let mut stream = serde_json::Deserializer::from_str(&trimmed[start..]).into_iter::<Value>();
            match stream.next() {
                Some(Ok(v)) => {
                    let end = start + stream.byte_offset();
                    if v.get("protocol").is_some() {
                        try_parse(&trimmed[start..end], &mut found);
                    }
                    pos = end;
                }
                _ => pos = start + 1,
            }
        }
    }
    if found.len() > 1 {
        bail!("回复中包含多个请求批次，请只保留一个");
    }
    let Some(batch) = found.pop() else {
        bail!("没有找到有效的请求 JSON{}", last_error.map(|e| format!(": {e}")).unwrap_or_default())
    };
    if batch.protocol != PROTOCOL || batch.version != VERSION {
        bail!("协议不匹配，需要 {PROTOCOL} {VERSION}");
    }
    if batch.operations.is_empty() || batch.operations.len() > MAX_OPERATIONS {
        bail!("operations 数量需在 1 到 {MAX_OPERATIONS} 之间");
    }
    Ok(batch)
}
