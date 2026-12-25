#[cfg(not(target_os = "android"))]
mod desktop;
mod plugins;

#[cfg(debug_assertions)]
use tauri::Manager;

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    let mut builder = tauri::Builder::default();

    #[cfg(debug_assertions)]
    {
        builder = builder
            .plugin(
                tauri_plugin_log::Builder::default()
                    .level(log::LevelFilter::Info)
                    .build(),
            )
            .setup(|app| {
                app.get_webview_window("main").unwrap().open_devtools();
                Ok(())
            });
    }

    #[cfg(mobile)]
    {
        builder = builder.plugin(tauri_plugin_haptics::init());
    }

    builder
        .plugin(tauri_plugin_os::init())
        .plugin(tauri_plugin_fs::init())
        .plugin(tauri_plugin_http::init())
        .plugin(plugins::player_plugin::init())
        .plugin(plugins::youtube_plugin::init())
        .plugin(plugins::browser_plugin::init())
        .run(tauri::generate_context!())
        .expect("error while running tauri application");
}
