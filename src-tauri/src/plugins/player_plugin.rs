use serde_json::Value;
use tauri::plugin::{Builder as PluginBuilder, TauriPlugin};
use tauri::{AppHandle, Wry};

#[cfg(target_os = "android")]
const PLUGIN_IDENTIFIER: &str = "com.andreu92.shannic.player";
#[cfg(target_os = "android")]
const PLUGIN_CLASS: &str = "PlayerPlugin";

#[cfg(target_os = "android")]
pub struct PlayerPlugin {
    handle: tauri::plugin::PluginHandle<Wry>,
}

#[cfg(target_os = "android")]
impl PlayerPlugin {
    async fn call(&self, method: &str, payload: Value) -> Result<Value, String> {
        self.handle
            .run_mobile_plugin_async(method, payload)
            .await
            .map_err(|e| e.to_string())
    }
}

pub fn init() -> TauriPlugin<Wry, Value> {
    let builder =
        PluginBuilder::<Wry, Value>::new("player").invoke_handler(tauri::generate_handler![
            play,
            seek_to,
            resume,
            pause,
            stop,
            skip_next,
            skip_previous,
            set_repeat,
            get_current_position,
            is_in_queue,
            has_next,
            clear_cache,
            get_native_status,
        ]);

    #[cfg(target_os = "android")]
    let builder = builder.setup(|app, api| {
        use tauri::Manager;
        let handle = api.register_android_plugin(PLUGIN_IDENTIFIER, PLUGIN_CLASS)?;
        app.manage(PlayerPlugin { handle });
        Ok(())
    });

    builder.build()
}

async fn run(app: AppHandle, method: &str, payload: Value) -> Result<Value, String> {
    #[cfg(target_os = "android")]
    {
        use tauri::Manager;
        app.state::<PlayerPlugin>().call(method, payload).await
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = (app, method, payload);
        Err("Player plugin not implemented on desktop yet".into())
    }
}

#[tauri::command]
pub async fn play(app: AppHandle, payload: Value) -> Result<Value, String> {
    run(app, "play", payload).await
}

#[tauri::command]
pub async fn seek_to(app: AppHandle, payload: Value) -> Result<Value, String> {
    run(app, "seekTo", payload).await
}

#[tauri::command]
pub async fn resume(app: AppHandle, payload: Value) -> Result<Value, String> {
    run(app, "resume", payload).await
}

#[tauri::command]
pub async fn pause(app: AppHandle, payload: Value) -> Result<Value, String> {
    run(app, "pause", payload).await
}

#[tauri::command]
pub async fn stop(app: AppHandle, payload: Value) -> Result<Value, String> {
    run(app, "stop", payload).await
}

#[tauri::command]
pub async fn skip_next(app: AppHandle, payload: Value) -> Result<Value, String> {
    run(app, "skipNext", payload).await
}

#[tauri::command]
pub async fn skip_previous(app: AppHandle, payload: Value) -> Result<Value, String> {
    run(app, "skipPrevious", payload).await
}

#[tauri::command]
pub async fn set_repeat(app: AppHandle, payload: Value) -> Result<Value, String> {
    run(app, "setRepeat", payload).await
}

#[tauri::command]
pub async fn get_current_position(app: AppHandle, payload: Value) -> Result<Value, String> {
    run(app, "getCurrentPosition", payload).await
}

#[tauri::command]
pub async fn is_in_queue(app: AppHandle, payload: Value) -> Result<Value, String> {
    run(app, "isInQueue", payload).await
}

#[tauri::command]
pub async fn has_next(app: AppHandle, payload: Value) -> Result<Value, String> {
    run(app, "hasNext", payload).await
}

#[tauri::command]
pub async fn clear_cache(app: AppHandle, payload: Value) -> Result<Value, String> {
    run(app, "clearCache", payload).await
}

#[tauri::command]
pub async fn get_native_status(app: AppHandle, payload: Value) -> Result<Value, String> {
    run(app, "getNativeStatus", payload).await
}
