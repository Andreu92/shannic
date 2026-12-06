use serde_json::Value;
use tauri::plugin::{Builder as PluginBuilder, TauriPlugin};
use tauri::{AppHandle, Wry};

#[cfg(not(target_os = "android"))]
use tauri::{Emitter, Manager, Url, WebviewUrl, WebviewWindowBuilder};

#[cfg(target_os = "android")]
const PLUGIN_IDENTIFIER: &str = "com.andreu92.shannic.spotify";
#[cfg(target_os = "android")]
const PLUGIN_CLASS: &str = "SpotifyPlugin";

#[cfg(target_os = "android")]
pub struct SpotifyPlugin {
    handle: tauri::plugin::PluginHandle<Wry>,
}

#[cfg(target_os = "android")]
impl SpotifyPlugin {
    async fn call(&self, method: &str, payload: Value) -> Result<Value, String> {
        self.handle
            .run_mobile_plugin_async(method, payload)
            .await
            .map_err(|e| e.to_string())
    }
}

#[cfg(not(target_os = "android"))]
const SPOTIFY_PATCH: &str = include_str!("spotify_patch.js");

#[cfg(not(target_os = "android"))]
fn spotify_window(app: &AppHandle) -> Option<tauri::WebviewWindow> {
    app.get_webview_window("spotify-login")
}

pub fn init() -> TauriPlugin<Wry, Value> {
    let builder =
        PluginBuilder::<Wry, Value>::new("spotify").invoke_handler(tauri::generate_handler![
            open_spotify_login,
            hide_spotify_login,
            close_spotify_login,
            navigate_spotify_login,
            get_cookies
        ]);

    #[cfg(target_os = "android")]
    let builder = builder.setup(|app, api| {
        use tauri::Manager;
        let handle = api.register_android_plugin(PLUGIN_IDENTIFIER, PLUGIN_CLASS)?;
        app.manage(SpotifyPlugin { handle });
        Ok(())
    });

    builder.build()
}

async fn run(app: AppHandle, method: &str, payload: Value) -> Result<Value, String> {
    #[cfg(target_os = "android")]
    {
        use tauri::Manager;
        app.state::<SpotifyPlugin>().call(method, payload).await
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = (app, method, payload);
        Err("Spotify plugin needs a platform branch".into())
    }
}

#[cfg(not(target_os = "android"))]
fn payload_string(payload: &Value, key: &str) -> String {
    payload
        .get(key)
        .and_then(|v| v.as_str())
        .unwrap_or_default()
        .to_string()
}

#[cfg(not(target_os = "android"))]
fn payload_bool(payload: &Value, key: &str) -> bool {
    payload.get(key).and_then(|v| v.as_bool()).unwrap_or(false)
}

#[tauri::command]
pub async fn open_spotify_login(app: AppHandle, payload: Value) -> Result<Value, String> {
    #[cfg(target_os = "android")]
    {
        let mut payload = payload;
        if let Some(obj) = payload.as_object_mut() {
            obj.insert("script".into(), Value::String(SPOTIFY_PATCH.into()));
        }
        run(app, "openSpotifyLogin", payload).await
    }
    #[cfg(not(target_os = "android"))]
    {
        let auth_url = payload_string(&payload, "auth_url");
        let visible = payload_bool(&payload, "visible");
        if let Some(existing) = spotify_window(&app) {
            let _ = existing.close();
        }
        let url: Url = auth_url
            .parse()
            .map_err(|e| format!("invalid auth url: {e}"))?;
        let window = WebviewWindowBuilder::new(&app, "spotify-login", WebviewUrl::External(url))
            .title("Spotify")
            .inner_size(420.0, 700.0)
            .visible(visible)
            .initialization_script(SPOTIFY_PATCH)
            .build()
            .map_err(|e| e.to_string())?;
        #[cfg(debug_assertions)]
        window.open_devtools();
        Ok(Value::Null)
    }
}

#[tauri::command]
pub async fn hide_spotify_login(app: AppHandle, payload: Value) -> Result<Value, String> {
    #[cfg(target_os = "android")]
    {
        run(app, "hideSpotifyLogin", payload).await
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = payload;
        spotify_window(&app)
            .ok_or_else(|| "spotify-login window not found".to_string())?
            .hide()
            .map_err(|e| e.to_string())?;
        Ok(Value::Null)
    }
}

#[tauri::command]
pub async fn close_spotify_login(app: AppHandle, payload: Value) -> Result<Value, String> {
    #[cfg(target_os = "android")]
    {
        run(app, "closeSpotifyLogin", payload).await
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = payload;
        if let Some(window) = spotify_window(&app) {
            let _ = window.close();
        }
        let _ = app.emit("spotify-login-closed", ());
        Ok(Value::Null)
    }
}

#[tauri::command]
pub async fn navigate_spotify_login(app: AppHandle, payload: Value) -> Result<Value, String> {
    #[cfg(target_os = "android")]
    {
        run(app, "navigateSpotifyLogin", payload).await
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = payload;
        spotify_window(&app)
            .ok_or_else(|| "spotify-login window not found".to_string())?
            .eval("location.replace('https://open.spotify.com')")
            .map_err(|e| e.to_string())?;
        Ok(Value::Null)
    }
}

#[tauri::command]
pub async fn get_cookies(app: AppHandle, payload: Value) -> Result<Value, String> {
    #[cfg(target_os = "android")]
    {
        run(app, "getCookies", payload).await
    }
    #[cfg(not(target_os = "android"))]
    {
        let url: Url = payload_string(&payload, "url")
            .parse()
            .map_err(|e| format!("invalid url: {e}"))?;
        let window = spotify_window(&app)
            .or_else(|| app.get_webview_window("main"))
            .ok_or_else(|| "no webview available to read cookies".to_string())?;
        let cookies = window.cookies_for_url(url).map_err(|e| e.to_string())?;
        let map = cookies
            .iter()
            .map(|c| (c.name().to_string(), Value::String(c.value().to_string())))
            .collect();
        Ok(Value::Object(map))
    }
}
