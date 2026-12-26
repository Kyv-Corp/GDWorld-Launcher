mod config;
mod runner;

use tauri::Manager;
use tauri_plugin_dialog::DialogExt;
use tauri_plugin_opener::OpenerExt;

const GUIDE_URL: &str = "https://gd-network.ddns.net/java";

#[tauri::command]
async fn launch_java(app: tauri::AppHandle, manual: bool) -> Result<&'static str, &'static str> {
    tauri::async_runtime::spawn_blocking(move || {
        let started = std::time::Instant::now();
        config::debug(if manual { "Choosing Java manually" } else { "Searching for launcher Java" });
        let java = if manual {
            let picker = app.dialog().file();
            #[cfg(windows)]
            let picker = picker.add_filter("Java", &["exe"]);
            let Some(file) = picker.blocking_pick_file() else { return "cancelled" };
            let Ok(path) = file.into_path() else { return "invalid" };
            let Some(java) = runner::validated(&path) else { return "invalid" };
            java
        } else {
            let Some(java) = runner::find_java() else {
                config::log("No compatible local Java with JavaFX was found");
                return "missing";
            };
            java
        };
        config::debug(format_args!("Launcher Java selected in {} ms: {}", started.elapsed().as_millis(), java.display()));
        if let Err(error) = runner::relaunch_using_java(&java) {
            config::log(format_args!("Could not start Java at {}: {error}", java.display()));
            return "failed";
        }
        if manual {
            if let Err(error) = config::save_java(&java) {
                config::log(format_args!("Could not save Java selection: {error}"));
            }
        }
        app.exit(0);
        "started"
    }).await.map_err(|_| "failed")
}

#[tauri::command]
fn open_guide(app: tauri::AppHandle) -> Result<(), &'static str> {
    app.opener().open_url(GUIDE_URL, None::<&str>).map_err(|error| {
        config::log(format_args!("Could not open the Java guide: {error}"));
        "guideError"
    })
}

#[tauri::command]
fn close_app(app: tauri::AppHandle) {
    app.exit(0);
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    config::debug("Native launcher starting");
    tauri::Builder::default()
        .plugin(tauri_plugin_dialog::init())
        .plugin(tauri_plugin_opener::init())
        .setup(|app| {
            config::debug("Native launcher UI initialized");
            if let Some(window) = app.get_webview_window("main") {
                window.show()?;
            }
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![launch_java, open_guide, close_app])
        .run(tauri::generate_context!())
        .expect("error while running GDWorld Prestarter");
}
