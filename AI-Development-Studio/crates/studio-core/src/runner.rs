//! 固定命令的构建/测试执行。没有沙箱：构建脚本以当前用户权限运行，因此必须逐次审批。
use crate::{Result, bail, secrets};
use serde::Serialize;
use std::{
    io::Read,
    path::Path,
    process::{Command, Stdio},
    thread,
    time::{Duration, Instant},
};

const TIMEOUT: Duration = Duration::from_secs(600);
const KEEP: usize = 40_000;
/// 脱敏在这个较大的窗口上进行，之后才截到 KEEP
const CAPTURE: usize = 2 * 1024 * 1024;

#[derive(Serialize, Clone)]
pub struct Output {
    pub command: String,
    pub success: bool,
    pub exit_code: Option<i32>,
    pub timed_out: bool,
    pub duration_ms: u128,
    pub stdout: String,
    pub stderr: String,
}

pub fn command_for(system: &str, test: bool) -> Result<Vec<&'static str>> {
    let npm = if cfg!(windows) { "npm.cmd" } else { "npm" };
    let mvn = if cfg!(windows) { "mvn.cmd" } else { "mvn" };
    let gradle = "gradle";
    let composer = if cfg!(windows) { "composer.bat" } else { "composer" };
    Ok(match (system, test) {
        ("cargo", false) => vec!["cargo", "build"],
        ("cargo", true) => vec!["cargo", "test"],
        ("maven", false) => vec![mvn, "-B", "-q", "compile"],
        ("maven", true) => vec![mvn, "-B", "test"],
        ("gradle", false) => vec![gradle, "--no-daemon", "assemble"],
        ("gradle", true) => vec![gradle, "--no-daemon", "test"],
        ("npm", false) => vec![npm, "run", "build"],
        ("npm", true) => vec![npm, "test"],
        ("cmake", false) => vec!["cmake", "--build", "build"],
        ("cmake", true) => vec!["ctest", "--test-dir", "build", "--output-on-failure"],
        ("dotnet", false) => vec!["dotnet", "build"],
        ("dotnet", true) => vec!["dotnet", "test"],
        ("composer", true) => vec![composer, "test"],
        _ => bail!("{system} 暂不支持该操作"),
    })
}

/// 只透传运行工具链所需的环境变量，避免把密钥带进子进程。
fn base_command(program: &str, dir: &Path) -> Command {
    const ALLOW: [&str; 22] = [
        "PATH", "HOME", "USER", "LANG", "LC_ALL", "TMPDIR", "TEMP", "TMP", "CARGO_HOME",
        "RUSTUP_HOME", "JAVA_HOME", "ANDROID_HOME", "DOTNET_ROOT", "PREFIX", "LD_LIBRARY_PATH",
        "SystemRoot", "SystemDrive", "USERPROFILE", "APPDATA", "LOCALAPPDATA", "ProgramFiles", "PATHEXT",
    ];
    let mut cmd = Command::new(program);
    cmd.current_dir(dir).env_clear().stdin(Stdio::null());
    for key in ALLOW {
        if let Some(v) = std::env::var_os(key) {
            cmd.env(key, v);
        }
    }
    cmd
}

/// 读到 EOF，只保留末尾 KEEP 字节。
fn drain(mut r: impl Read + Send + 'static) -> std::sync::mpsc::Receiver<Vec<u8>> {
    let (tx, rx) = std::sync::mpsc::channel();
    thread::spawn(move || {
        let (mut kept, mut buf) = (Vec::new(), [0u8; 8192]);
        while let Ok(n) = r.read(&mut buf) {
            if n == 0 {
                break;
            }
            kept.extend_from_slice(&buf[..n]);
            if kept.len() > CAPTURE * 2 {
                kept.drain(..kept.len() - CAPTURE);
            }
        }
        let start = kept.len().saturating_sub(CAPTURE);
        let _ = tx.send(kept.split_off(start));
    });
    rx
}

pub fn run(dir: &Path, argv: &[&str]) -> Result<Output> {
    run_with_timeout(dir, argv, TIMEOUT)
}

pub fn run_with_timeout(dir: &Path, argv: &[&str], timeout: Duration) -> Result<Output> {
    let (mut out, stdout, stderr) = capture(dir, argv, timeout)?;
    let clean = |bytes: &[u8]| {
        let text = secrets::redact(&String::from_utf8_lossy(bytes));
        let skip = text.chars().count().saturating_sub(KEEP);
        text.chars().skip(skip).collect::<String>()
    };
    out.stdout = clean(&stdout);
    out.stderr = clean(&stderr);
    Ok(out)
}

fn capture(dir: &Path, argv: &[&str], timeout: Duration) -> Result<(Output, Vec<u8>, Vec<u8>)> {
    let mut cmd = base_command(argv[0], dir);
    cmd.args(&argv[1..]).stdout(Stdio::piped()).stderr(Stdio::piped());
    #[cfg(unix)]
    std::os::unix::process::CommandExt::process_group(&mut cmd, 0);
    let started = Instant::now();
    let mut child = cmd
        .spawn()
        .map_err(|e| crate::Error(format!("无法启动 {}: {e}（是否已安装？）", argv[0])))?;
    let out = drain(child.stdout.take().unwrap());
    let err = drain(child.stderr.take().unwrap());
    let mut timed_out = false;
    let status = loop {
        if let Some(s) = child.try_wait()? {
            break s;
        }
        if started.elapsed() > timeout {
            timed_out = true;
            kill_tree(&mut child);
            break child.wait()?;
        }
        thread::sleep(Duration::from_millis(50));
    };
    // 清理遗留的后台子进程，否则管道不会关闭
    kill_group(child.id());
    let bytes = |rx: std::sync::mpsc::Receiver<Vec<u8>>| rx.recv_timeout(Duration::from_secs(2)).unwrap_or_default();
    let output = Output {
        command: argv.join(" "),
        success: status.success() && !timed_out,
        exit_code: status.code(),
        timed_out,
        duration_ms: started.elapsed().as_millis(),
        stdout: String::new(),
        stderr: String::new(),
    };
    Ok((output, bytes(out), bytes(err)))
}

fn kill_tree(child: &mut std::process::Child) {
    kill_group(child.id());
    let _ = child.kill();
}

#[cfg(unix)]
fn kill_group(pid: u32) {
    // SAFETY: 仅向本函数调用方创建的进程组发送信号
    unsafe { libc::kill(-(pid as i32), libc::SIGKILL) };
}
#[cfg(not(unix))]
fn kill_group(_pid: u32) {}

/// Git 查询仍需用户审批：仓库配置中的过滤器可以执行任意程序。
/// `safe.bareRepository` 阻止把项目里伪造的 HEAD/config 当成仓库。
fn git_argv<'a>(args: &[&'a str]) -> Vec<&'a str> {
    let hooks = if cfg!(windows) { "core.hooksPath=NUL" } else { "core.hooksPath=/dev/null" };
    let mut argv = vec![
        "git", "--no-pager", "--literal-pathspecs", "--no-optional-locks",
        "-c", "safe.bareRepository=explicit", "-c", "core.fsmonitor=false", "-c", hooks,
        "-c", "core.quotepath=false",
    ];
    argv.extend_from_slice(args);
    argv
}

pub fn git(dir: &Path, args: &[&str]) -> Result<Output> {
    run_with_timeout(dir, &git_argv(args), Duration::from_secs(30))
}

/// 未脱敏、未截断的标准输出，仅供内部处理，不可直接外发。
pub fn git_bytes(dir: &Path, args: &[&str]) -> Result<Option<Vec<u8>>> {
    let (out, stdout, _) = capture(dir, &git_argv(args), Duration::from_secs(30))?;
    if stdout.len() >= CAPTURE {
        bail!("git 输出过大");
    }
    Ok(out.success.then_some(stdout))
}
