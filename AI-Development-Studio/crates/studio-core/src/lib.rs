//! AI Development Studio 核心引擎。所有文件写入与命令执行都必须经过这里。
pub mod bridge;
pub mod error;
pub mod paths;
pub mod project;
pub mod prompt;
pub mod protocol;
pub mod runner;
pub mod secrets;
pub mod store;

pub use bridge::Studio;
pub use error::{Error, Result};

use sha2::{Digest, Sha256};

pub fn hash(data: &[u8]) -> String {
    Sha256::digest(data).iter().map(|b| format!("{b:02x}")).collect()
}

pub fn random_id(bytes: usize) -> String {
    let mut buf = vec![0u8; bytes];
    getrandom::fill(&mut buf).expect("系统随机数不可用");
    buf.iter().map(|b| format!("{b:02x}")).collect()
}
