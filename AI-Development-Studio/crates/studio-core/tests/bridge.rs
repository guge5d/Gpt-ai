use serde_json::{Value, json};
use std::{collections::BTreeSet, fs};
#[cfg(unix)]
use std::time::Duration;
#[cfg(unix)]
use studio_core::runner;
use studio_core::{Studio, paths, protocol, secrets, store::Mode};
use tempfile::TempDir;

struct Env {
    project: TempDir,
    _state: TempDir,
    studio: Studio,
}

fn env() -> Env {
    let project = tempfile::tempdir().unwrap();
    let state = tempfile::tempdir().unwrap();
    fs::write(project.path().join("a.txt"), "hello\nworld\n").unwrap();
    fs::write(project.path().join(".env"), "TOKEN=abc\n").unwrap();
    let studio = Studio::open(project.path(), state.path()).unwrap();
    Env { project, _state: state, studio }
}

impl Env {
    fn batch(&self, id: &str, ops: Value) -> String {
        let name = self.project.path().canonicalize().unwrap().file_name().unwrap().to_str().unwrap().to_string();
        json!({"protocol":"ads-bridge","version":"1.0","task_id":"t1","batch_id":id,"expected_project":name,"operations":ops}).to_string()
    }
    fn run(&mut self, id: &str, ops: Value, approve: &[&str]) -> Vec<Value> {
        let b = self.batch(id, ops);
        let plan = self.studio.plan(&b).unwrap();
        let approved: BTreeSet<String> = approve.iter().map(|s| s.to_string()).collect();
        let text = self.studio.execute(&plan.plan_id, &approved).unwrap();
        let body = text.split("```json\n").nth(1).unwrap().rsplit_once("\n```").unwrap().0;
        serde_json::from_str::<Value>(body).unwrap()["results"].as_array().unwrap().clone()
    }
    fn read(&self, p: &str) -> String {
        fs::read_to_string(self.project.path().join(p)).unwrap()
    }
}

fn propose_and_apply() -> Value {
    json!([
        {"operation_id":"c","tool":"file.propose","arguments":{"path":"a.txt","edits":[{"old":"world","new":"there"}]}},
        {"operation_id":"w","tool":"file.apply","arguments":{"patch":"c"},"depends_on":["c"]}
    ])
}

#[test]
fn rejects_escaping_and_protected_paths() {
    let e = env();
    let root = e.project.path().canonicalize().unwrap();
    for bad in ["../x", "/etc/passwd", "a/../../x", "a\\b", "C:/x", ".git/config", ".GIT/hooks/x",
        "GIT~1/config", ".git./config", ".env", ".ENV", "k/id_rsa", "x.pem", ".g\u{200c}it/config", ""]
    {
        assert!(paths::resolve(&root, bad).is_err(), "{bad:?} 应被拒绝");
    }
    assert!(paths::resolve(&root, "src/new.rs").is_ok());
    assert!(paths::resolve(&root, ".env.example").is_ok());
}

#[cfg(unix)]
#[test]
fn rejects_symlinks() {
    let e = env();
    let outside = tempfile::tempdir().unwrap();
    fs::write(outside.path().join("f"), "x").unwrap();
    std::os::unix::fs::symlink(outside.path(), e.project.path().join("link")).unwrap();
    std::os::unix::fs::symlink(outside.path().join("missing"), e.project.path().join("dangling")).unwrap();
    let root = e.project.path().canonicalize().unwrap();
    assert!(paths::resolve(&root, "link/f").is_err());
    assert!(paths::resolve(&root, "dangling").is_err());
    assert!(!e.studio.overview().files.iter().any(|f| f.starts_with("link")));
}

#[test]
fn patch_only_mode_never_writes() {
    let mut e = env();
    let r = e.run("b1", propose_and_apply(), &["w"]);
    assert_eq!(r[0]["status"], "ok");
    assert_eq!(r[1]["status"], "failed");
    assert_eq!(e.read("a.txt"), "hello\nworld\n");
}

#[test]
fn write_needs_approval_then_rolls_back() {
    let mut e = env();
    e.studio.set_mode(Mode::Direct).unwrap();
    let r = e.run("b1", propose_and_apply(), &[]);
    assert_eq!(r[1]["status"], "rejected");
    assert_eq!(e.read("a.txt"), "hello\nworld\n");
    let r = e.run("b2", propose_and_apply(), &["w"]);
    assert_eq!(r[1]["status"], "ok");
    assert_eq!(e.read("a.txt"), "hello\nthere\n");
    let patch = r[1]["data"]["patch"].as_str().unwrap();
    e.studio.rollback_patch(patch).unwrap();
    assert_eq!(e.read("a.txt"), "hello\nworld\n");
}

#[test]
fn never_overwrites_user_edits() {
    let mut e = env();
    e.studio.set_mode(Mode::Direct).unwrap();
    let b = e.batch("b1", propose_and_apply());
    let plan = e.studio.plan(&b).unwrap();
    fs::write(e.project.path().join("a.txt"), "mine\n").unwrap();
    let out = e.studio.execute(&plan.plan_id, &["w".to_string()].into()).unwrap();
    assert!(out.contains("冲突"));
    assert_eq!(e.read("a.txt"), "mine\n");

    fs::write(e.project.path().join("a.txt"), "hello\nworld\n").unwrap();
    let r = e.run("b2", propose_and_apply(), &["w"]);
    fs::write(e.project.path().join("a.txt"), "mine\n").unwrap();
    assert!(e.studio.rollback_patch(r[1]["data"]["patch"].as_str().unwrap()).is_err());
    assert_eq!(e.read("a.txt"), "mine\n");
}

#[test]
fn replay_and_stale_approval_are_rejected() {
    let mut e = env();
    let b = e.batch("b1", json!([{"operation_id":"r","tool":"file.read","arguments":{"path":"a.txt"}}]));
    let first = e.studio.plan(&b).unwrap();
    let second = e.studio.plan(&b).unwrap();
    assert!(e.studio.execute(&first.plan_id, &BTreeSet::new()).is_err());
    e.studio.execute(&second.plan_id, &BTreeSet::new()).unwrap();
    assert!(e.studio.plan(&b).is_err());
}

#[test]
fn dependency_cycles_unknown_tools_and_duplicate_writes() {
    let mut e = env();
    let cycle = e.batch("b1", json!([
        {"operation_id":"a","tool":"git.status","depends_on":["b"]},
        {"operation_id":"b","tool":"git.status","depends_on":["a"]}]));
    assert!(e.studio.plan(&cycle).is_err());
    let r = e.run("b2", json!([
        {"operation_id":"x","tool":"terminal.execute","arguments":{"command":"rm -rf /"}},
        {"operation_id":"y","tool":"file.read","arguments":{"path":"a.txt"},"depends_on":["x"]},
        {"operation_id":"p1","tool":"file.propose","arguments":{"path":"a.txt","content":"1"}},
        {"operation_id":"p2","tool":"file.propose","arguments":{"path":"A.txt","content":"2"}}
    ]), &["x"]);
    assert_eq!(r[0]["status"], "failed");
    assert_eq!(r[1]["status"], "skipped");
    assert_eq!(r[3]["status"], "failed");
}

#[test]
fn secrets_never_leave() {
    let mut e = env();
    let key = format!("sk-{}", "a1".repeat(20));
    fs::write(e.project.path().join("c.js"), format!("const api_key = \"{key}\";\n")).unwrap();
    let prompt = e.studio.prompt("看看", &["c.js".into()], 10_000).unwrap();
    assert!(!prompt.contains(&key));
    assert!(!prompt.contains(".env\n"));
    assert!(e.studio.prompt("看看", &[".env".into()], 10_000).is_err());
    e.studio.store.state.task_id = "t1".into();
    let r = e.run("b1", json!([
        {"operation_id":"s","tool":"project.search","arguments":{"query":"sk-a1"}},
        {"operation_id":"e","tool":"file.read","arguments":{"path":".env"}}]), &[]);
    assert_eq!(r[0]["data"]["matches"].as_array().unwrap().len(), 0);
    assert_eq!(r[1]["status"], "failed");
    assert_eq!(secrets::redact("let token = next_token(input);"), "let token = next_token(input);");
}

#[test]
fn parses_fenced_response_containing_backticks() {
    let e = env();
    let b = e.batch("b1", json!([{"operation_id":"p","tool":"file.propose","arguments":{"path":"README.md","content":"```sh\nls {}\n```"}}]));
    let text = format!("好的，如下：\n````json\n{b}\n````\n完成后告诉我。");
    assert_eq!(protocol::parse(&text).unwrap().operations.len(), 1);
    assert!(protocol::parse("没有 JSON").is_err());
    assert!(protocol::parse(&format!("{text}\n{text}")).is_err());
}

#[test]
fn state_survives_restart() {
    let project = tempfile::tempdir().unwrap();
    let state = tempfile::tempdir().unwrap();
    let mut s = Studio::open(project.path(), state.path()).unwrap();
    s.save_file("n.txt", "v1".into(), None).unwrap();
    assert!(s.save_file("n.txt", "v2".into(), None).is_err());
    drop(s);
    let mut s = Studio::open(project.path(), state.path()).unwrap();
    let id = s.patches()[0].id.clone();
    s.rollback_patch(&id).unwrap();
    assert!(!project.path().join("n.txt").exists());
    assert!(Studio::open(project.path(), &project.path().join("s")).is_err());
}

#[cfg(unix)]
#[test]
fn timeout_kills_process_tree_and_env_is_scrubbed() {
    let dir = tempfile::tempdir().unwrap();
    let out = runner::run_with_timeout(dir.path(), &["sh", "-c", "sleep 30 & sleep 30"], Duration::from_millis(300)).unwrap();
    assert!(out.timed_out && !out.success && out.duration_ms < 5000);
    // 测试进程自身带有 CARGO_MANIFEST_DIR，子进程不应继承
    let out = runner::run(dir.path(), &["sh", "-c", "env"]).unwrap();
    assert!(!out.stdout.contains("CARGO_MANIFEST_DIR"));
}

#[test]
fn edits_cannot_expose_or_probe_secrets() {
    let pw = "hunter2-very-secret";
    let file = format!("password = \"{pw}\"\nk = 1\n-----BEGIN PRIVATE KEY-----\nMIIBVgIBADANBgkqhkiG9w0\n-----END PRIVATE KEY-----\n");
    assert!(secrets::edit(&file, "password = ", "zz = ").is_err());
    assert!(secrets::edit(&file, "-----END PRIVATE KEY-----", "x").is_err());
    // 猜对与猜错得到同样的结果
    assert_eq!(secrets::edit(&file, "hunter2", "x"), secrets::edit(&file, "wrong-guess", "x"));
    assert!(secrets::edit(&file, "k = 1", "k = 2").unwrap().contains(pw));
    let url = format!("u = \"{}\"", "sk-".to_string() + &"b2".repeat(20));
    assert!(secrets::edit(&url, "u = \"", "u = \"x").is_err());

    let mut e = env();
    fs::write(e.project.path().join("c.py"), &file).unwrap();
    let r = e.run("b1", json!([{"operation_id":"c","tool":"file.propose","arguments":{"path":"c.py","content":"k = 2\n"}}]), &[]);
    let out = r[0]["data"]["diff"].as_str().unwrap();
    assert!(!out.contains(pw) && !out.contains("MIIBVg"), "{out}");
}

#[test]
fn preview_matches_what_is_executed() {
    let mut e = env();
    e.studio.set_mode(Mode::Direct).unwrap();
    let r = e.run("b1", json!([{"operation_id":"c","tool":"file.propose","arguments":{"path":"evil.sh","content":"boom\n"}}]), &[]);
    let id = r[0]["data"]["patch"].as_str().unwrap().to_string();
    let b = e.batch("b2", json!([
        {"operation_id":id,"tool":"file.create","arguments":{"path":"ok.txt","content":"ok\n"}},
        {"operation_id":"w","tool":"file.apply","arguments":{"patch":id}}]));
    assert!(e.studio.plan(&b).is_err());
}

#[test]
fn mode_switch_voids_pending_approval() {
    let mut e = env();
    e.studio.set_mode(Mode::Direct).unwrap();
    let b = e.batch("b1", propose_and_apply());
    let plan = e.studio.plan(&b).unwrap();
    e.studio.set_mode(Mode::PatchOnly).unwrap();
    assert!(e.studio.execute(&plan.plan_id, &["w".to_string()].into()).is_err());
    assert_eq!(e.read("a.txt"), "hello\nworld\n");
}

#[test]
fn git_needs_approval_and_ignores_planted_bare_repo() {
    let mut e = env();
    let p = e.project.path();
    fs::create_dir_all(p.join("objects")).unwrap();
    fs::create_dir_all(p.join("refs/heads")).unwrap();
    fs::write(p.join("HEAD"), "ref: refs/heads/x\n").unwrap();
    fs::write(p.join("config"), "[core]\n\trepositoryformatversion=0\n\tbare=false\n\tworktree=.\n").unwrap();
    let ops = json!([{"operation_id":"g","tool":"git.status"}]);
    assert_eq!(e.run("b1", ops.clone(), &[])[0]["status"], "rejected");
    assert_eq!(e.run("b2", ops, &["g"])[0]["status"], "failed");
}

#[test]
fn git_diff_is_redacted_from_both_sides() {
    let mut e = env();
    let p = e.project.path().to_path_buf();
    fs::write(p.join("k.txt"), "-----BEGIN PRIVATE KEY-----\nAAAA\nBBBBSECRETBODY\nCCCC\nDDDD\nEEEE\nFFFF\n-----END PRIVATE KEY-----\n").unwrap();
    for args in [&["init", "-q"][..], &["add", "k.txt"]] {
        assert!(std::process::Command::new("git").current_dir(&p).args(args).status().unwrap().success());
    }
    let text = fs::read_to_string(p.join("k.txt")).unwrap().replace("-----END PRIVATE KEY-----", "END");
    fs::write(p.join("k.txt"), text).unwrap();
    let r = e.run("b1", json!([{"operation_id":"g","tool":"git.diff"}]), &["g"]);
    assert_eq!(r[0]["status"], "ok");
    assert!(!r[0]["data"].to_string().contains("SECRETBODY"));
}

#[test]
fn single_instance_and_size_limit() {
    let project = tempfile::tempdir().unwrap();
    let state = tempfile::tempdir().unwrap();
    let mut first = Studio::open(project.path(), state.path()).unwrap();
    assert!(Studio::open(project.path(), state.path()).is_err());
    assert!(first.save_file("big.txt", "x".repeat(2 * 1024 * 1024), None).is_err());
}

#[cfg(unix)]
#[test]
fn output_is_redacted_before_truncation() {
    let dir = tempfile::tempdir().unwrap();
    let script = r#"printf 'password = "TOPSECRETVALUE1234"\n'; head -c 39990 /dev/zero | tr '\0' a"#;
    let out = runner::run(dir.path(), &["sh", "-c", script]).unwrap();
    assert!(!out.stdout.contains("VALUE1234"));
}
