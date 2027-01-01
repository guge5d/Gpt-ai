use serde::Serialize;

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct HostStatus {
    host: &'static str,
    version: &'static str,
    project_attached: bool,
    filesystem_ready: bool,
    execution_ready: bool,
}

#[tauri::command]
fn get_host_status() -> HostStatus {
    HostStatus {
        host: "tauri",
        version: env!("CARGO_PKG_VERSION"),
        project_attached: false,
        filesystem_ready: false,
        execution_ready: false,
    }
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    tauri::Builder::default()
        .invoke_handler(tauri::generate_handler![get_host_status])
        .run(tauri::generate_context!())
        .expect("failed to run AI Development Studio");
}
