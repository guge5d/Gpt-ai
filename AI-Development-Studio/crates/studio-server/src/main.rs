use axum::{
    Json, Router,
    extract::{DefaultBodyLimit, Path as UrlPath, Query, Request, State},
    http::{StatusCode, header},
    middleware::{self, Next},
    response::{Html, IntoResponse, Response},
    routing::{get, post},
};
use serde::Deserialize;
use serde_json::{Value, json};
use std::{
    collections::BTreeSet,
    path::PathBuf,
    sync::{Arc, Mutex},
};
use studio_core::{Studio, random_id, store};

#[derive(rust_embed::RustEmbed)]
#[folder = "../../web/dist"]
struct Web;

struct App {
    studio: Mutex<Studio>,
    token: String,
    hosts: [String; 2],
}
type Shared = Arc<App>;
type Api = Result<Json<Value>, (StatusCode, Json<Value>)>;

fn fail(code: StatusCode, msg: String) -> (StatusCode, Json<Value>) {
    (code, Json(json!({ "error": msg })))
}

/// 核心是同步的；放到阻塞线程执行，避免长时间构建卡住网络线程。
async fn with<F>(app: Shared, f: F) -> Api
where
    F: FnOnce(&mut Studio) -> studio_core::Result<Value> + Send + 'static,
{
    tokio::task::spawn_blocking(move || {
        let mut studio = app.studio.lock().unwrap_or_else(|e| e.into_inner());
        f(&mut studio)
    })
    .await
    .map_err(|e| fail(StatusCode::INTERNAL_SERVER_ERROR, e.to_string()))?
    .map(Json)
    .map_err(|e| fail(StatusCode::BAD_REQUEST, e.to_string()))
}

/// 校验 Host（防 DNS 重绑定）和访问令牌（防其他网页或本机其他用户调用）。
async fn guard(State(app): State<Shared>, req: Request, next: Next) -> Response {
    let host = req.headers().get(header::HOST).and_then(|h| h.to_str().ok()).unwrap_or("");
    if !app.hosts.iter().any(|h| h == host) {
        return fail(StatusCode::FORBIDDEN, "Host 不允许".into()).into_response();
    }
    if req.uri().path().starts_with("/api/") {
        let given = req.headers().get("x-studio-token").and_then(|h| h.to_str().ok()).unwrap_or("");
        if studio_core::hash(given.as_bytes()) != studio_core::hash(app.token.as_bytes()) {
            return fail(StatusCode::UNAUTHORIZED, "访问令牌无效，请使用启动时打印的链接".into()).into_response();
        }
    }
    let mut res = next.run(req).await;
    let h = res.headers_mut();
    h.insert(header::X_FRAME_OPTIONS, "DENY".parse().unwrap());
    h.insert(header::REFERRER_POLICY, "no-referrer".parse().unwrap());
    h.insert(
        header::CONTENT_SECURITY_POLICY,
        "default-src 'self'; style-src 'self' 'unsafe-inline'; font-src 'self' data:; img-src 'self' data:; worker-src 'self' blob:; frame-ancestors 'none'"
            .parse()
            .unwrap(),
    );
    res
}

async fn asset(req: Request) -> Response {
    let path = req.uri().path().trim_start_matches('/');
    let path = if path.is_empty() { "index.html" } else { path };
    match Web::get(path) {
        Some(f) => {
            let mime = mime_guess::from_path(path).first_or_octet_stream();
            ([(header::CONTENT_TYPE, mime.as_ref().to_string())], f.data).into_response()
        }
        None if path == "index.html" => {
            Html("<p>前端尚未构建：在 web/ 目录运行 <code>npm ci &amp;&amp; npm run build</code> 后重新编译。</p>").into_response()
        }
        None => StatusCode::NOT_FOUND.into_response(),
    }
}

async fn project(State(app): State<Shared>) -> Api {
    with(app, |s| {
        let st = &s.store.state;
        Ok(json!({
            "overview": s.overview(),
            "mode": st.mode,
            "task": st.task,
            "last_result": st.last_result,
            "patches": s.patches().iter().take(30).map(|p| json!({
                "id": p.id, "status": p.status, "source": p.source,
                "paths": p.changes.iter().map(|c| &c.path).collect::<Vec<_>>(),
                "diff": p.changes.iter().map(store::Change::diff).collect::<String>(),
            })).collect::<Vec<_>>(),
            "audit": st.audit.iter().rev().take(100).collect::<Vec<_>>(),
        }))
    })
    .await
}

#[derive(Deserialize)]
struct FileQuery {
    path: String,
}

async fn read_file(State(app): State<Shared>, Query(q): Query<FileQuery>) -> Api {
    with(app, move |s| match store::read_current(s.root(), &q.path)? {
        Some(c) => Ok(json!({ "hash": store::file_hash(&c), "content": c })),
        None => Err(studio_core::Error("文件不存在".into())),
    })
    .await
}

#[derive(Deserialize)]
struct Save {
    path: String,
    content: String,
    base_hash: Option<String>,
}

async fn save_file(State(app): State<Shared>, Json(b): Json<Save>) -> Api {
    with(app, move |s| Ok(json!({ "hash": s.save_file(&b.path, b.content, b.base_hash.as_deref())? }))).await
}

#[derive(Deserialize)]
struct PromptReq {
    task: String,
    #[serde(default)]
    files: Vec<String>,
}

async fn prompt(State(app): State<Shared>, Json(b): Json<PromptReq>) -> Api {
    with(app, move |s| Ok(json!({ "prompt": s.prompt(&b.task, &b.files, 60_000)? }))).await
}

#[derive(Deserialize)]
struct PlanReq {
    response: String,
}

async fn plan(State(app): State<Shared>, Json(b): Json<PlanReq>) -> Api {
    with(app, move |s| Ok(serde_json::to_value(s.plan(&b.response)?)?)).await
}

#[derive(Deserialize)]
struct Execute {
    plan_id: String,
    approved: BTreeSet<String>,
}

async fn execute(State(app): State<Shared>, Json(b): Json<Execute>) -> Api {
    with(app, move |s| Ok(json!({ "result": s.execute(&b.plan_id, &b.approved)? }))).await
}

async fn patch_action(State(app): State<Shared>, UrlPath((id, action)): UrlPath<(String, String)>) -> Api {
    with(app, move |s| {
        match action.as_str() {
            "apply" => s.apply_patch(&id)?,
            "rollback" => s.rollback_patch(&id)?,
            _ => return Err(studio_core::Error("未知操作".into())),
        }
        Ok(json!({}))
    })
    .await
}

#[derive(Deserialize)]
struct SetMode {
    mode: store::Mode,
}

async fn set_mode(State(app): State<Shared>, Json(b): Json<SetMode>) -> Api {
    with(app, move |s| {
        s.set_mode(b.mode)?;
        Ok(json!({}))
    })
    .await
}

const USAGE: &str = "用法: ai-dev-studio <项目目录> [--port 7878] [--state-dir 目录]";

#[tokio::main]
async fn main() -> Result<(), Box<dyn std::error::Error>> {
    let mut args = std::env::args().skip(1);
    let (mut root, mut port, mut state_dir) = (None, 7878u16, None);
    while let Some(a) = args.next() {
        match a.as_str() {
            "--port" => port = args.next().ok_or(USAGE)?.parse()?,
            "--state-dir" => state_dir = Some(PathBuf::from(args.next().ok_or(USAGE)?)),
            "-h" | "--help" => {
                println!("{USAGE}");
                return Ok(());
            }
            _ if root.is_none() && !a.starts_with('-') => root = Some(PathBuf::from(a)),
            _ => return Err(USAGE.into()),
        }
    }
    let root = root.ok_or(USAGE)?;
    let state_dir = match state_dir {
        Some(d) => d,
        None => {
            let home = std::env::var_os("HOME").or_else(|| std::env::var_os("USERPROFILE"));
            PathBuf::from(home.ok_or("找不到主目录，请用 --state-dir 指定")?).join(".ai-dev-studio")
        }
    };
    let studio = Studio::open(&root, &state_dir)?;
    let listener = tokio::net::TcpListener::bind(("127.0.0.1", port)).await?;
    let port = listener.local_addr()?.port();
    let app = Arc::new(App {
        studio: Mutex::new(studio),
        token: random_id(24),
        hosts: [format!("127.0.0.1:{port}"), format!("localhost:{port}")],
    });
    println!("AI Development Studio 已启动，在浏览器打开：\n  http://127.0.0.1:{port}/#token={}", app.token);
    let router = Router::new()
        .route("/api/project", get(project))
        .route("/api/file", get(read_file).put(save_file))
        .route("/api/prompt", post(prompt))
        .route("/api/plan", post(plan))
        .route("/api/execute", post(execute))
        .route("/api/patches/{id}/{action}", post(patch_action))
        .route("/api/mode", post(set_mode))
        .fallback(asset)
        .layer(DefaultBodyLimit::max(6 * 1024 * 1024))
        .layer(middleware::from_fn_with_state(app.clone(), guard))
        .with_state(app);
    axum::serve(listener, router).await?;
    Ok(())
}
