use serde_json::{json, Value};
use tauri::plugin::{Builder as PluginBuilder, TauriPlugin};
use tauri::{AppHandle, Wry};

#[cfg(not(target_os = "android"))]
use tauri::webview::PageLoadEvent;
#[cfg(not(target_os = "android"))]
use tauri::{Emitter, Manager, Url, WebviewUrl, WebviewWindowBuilder};

#[cfg(target_os = "android")]
const PLUGIN_IDENTIFIER: &str = "com.andreu92.shannic.browser";
#[cfg(target_os = "android")]
const PLUGIN_CLASS: &str = "BrowserPlugin";

#[cfg(target_os = "android")]
pub struct BrowserPlugin {
    handle: tauri::plugin::PluginHandle<Wry>,
}

#[cfg(target_os = "android")]
impl BrowserPlugin {
    async fn call(&self, method: &str, payload: Value) -> Result<Value, String> {
        self.handle
            .run_mobile_plugin_async(method, payload)
            .await
            .map_err(|e| e.to_string())
    }
}

#[cfg(not(target_os = "android"))]
const WINDOW_LABEL: &str = "browser";

#[cfg(not(target_os = "android"))]
fn browser_window(app: &AppHandle) -> Option<tauri::WebviewWindow> {
    app.get_webview_window(WINDOW_LABEL)
}

pub fn init() -> TauriPlugin<Wry, Value> {
    let builder = PluginBuilder::<Wry, Value>::new("browser").invoke_handler(
        tauri::generate_handler![open, load, show, hide, close, get_cookies, clear_cookies],
    );

    #[cfg(target_os = "android")]
    let builder = builder.setup(|app, api| {
        use tauri::Manager;
        let handle = api.register_android_plugin(PLUGIN_IDENTIFIER, PLUGIN_CLASS)?;
        app.manage(BrowserPlugin { handle });
        Ok(())
    });

    builder.build()
}

async fn run(app: AppHandle, method: &str, payload: Value) -> Result<Value, String> {
    #[cfg(target_os = "android")]
    {
        use tauri::Manager;
        app.state::<BrowserPlugin>().call(method, payload).await
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = (app, method, payload);
        Err("Browser plugin needs a platform branch".into())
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

/// Opens the browser at `url` (payload: `{ url, inject_script, visible }`).
/// `inject_script` runs on every page load; `visible` defaults to true.
#[tauri::command]
pub async fn open(app: AppHandle, payload: Value) -> Result<Value, String> {
    #[cfg(target_os = "android")]
    {
        run(app, "open", payload).await
    }
    #[cfg(not(target_os = "android"))]
    {
        let url: Url = payload_string(&payload, "url")
            .parse()
            .map_err(|e| format!("invalid url: {e}"))?;
        let inject_script = payload_string(&payload, "inject_script");
        let visible = payload.get("visible").and_then(|v| v.as_bool()).unwrap_or(true);
        if let Some(existing) = browser_window(&app) {
            let _ = existing.close();
        }
        let window = WebviewWindowBuilder::new(&app, WINDOW_LABEL, WebviewUrl::External(url))
            .title("Browser")
            .inner_size(420.0, 700.0)
            .visible(visible)
            .initialization_script(inject_script)
            .on_page_load(|webview, payload| {
                if payload.event() == PageLoadEvent::Started {
                    let _ = webview.emit(
                        "browser-url-change",
                        json!({ "url": payload.url().to_string() }),
                    );
                }
            })
            .build()
            .map_err(|e| e.to_string())?;
        #[cfg(debug_assertions)]
        window.open_devtools();
        Ok(Value::Null)
    }
}

/// Navigates the already open browser to `url` (payload: `{ url }`).
#[tauri::command]
pub async fn load(app: AppHandle, payload: Value) -> Result<Value, String> {
    #[cfg(target_os = "android")]
    {
        run(app, "load", payload).await
    }
    #[cfg(not(target_os = "android"))]
    {
        let url: Url = payload_string(&payload, "url")
            .parse()
            .map_err(|e| format!("invalid url: {e}"))?;
        browser_window(&app)
            .ok_or_else(|| "browser window not found".to_string())?
            .navigate(url)
            .map_err(|e| e.to_string())?;
        Ok(Value::Null)
    }
}

/// Shows the browser window again after it was hidden.
#[tauri::command]
pub async fn show(app: AppHandle, payload: Value) -> Result<Value, String> {
    #[cfg(target_os = "android")]
    {
        run(app, "show", payload).await
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = payload;
        browser_window(&app)
            .ok_or_else(|| "browser window not found".to_string())?
            .show()
            .map_err(|e| e.to_string())?;
        Ok(Value::Null)
    }
}

#[tauri::command]
pub async fn hide(app: AppHandle, payload: Value) -> Result<Value, String> {
    #[cfg(target_os = "android")]
    {
        run(app, "hide", payload).await
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = payload;
        browser_window(&app)
            .ok_or_else(|| "browser window not found".to_string())?
            .hide()
            .map_err(|e| e.to_string())?;
        Ok(Value::Null)
    }
}

#[tauri::command]
pub async fn close(app: AppHandle, payload: Value) -> Result<Value, String> {
    #[cfg(target_os = "android")]
    {
        run(app, "close", payload).await
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = payload;
        if let Some(window) = browser_window(&app) {
            let _ = window.close();
        }
        let _ = app.emit("browser-closed", ());
        Ok(Value::Null)
    }
}

/// Deletes the browser webview's cookies for each of `domains`
/// (payload: `{ domains }`), including their subdomains.
#[tauri::command]
pub async fn clear_cookies(app: AppHandle, payload: Value) -> Result<Value, String> {
    #[cfg(target_os = "android")]
    {
        run(app, "clearCookies", payload).await
    }
    #[cfg(not(target_os = "android"))]
    {
        let domains: Vec<String> = payload
            .get("domains")
            .and_then(|v| v.as_array())
            .map(|list| {
                list.iter()
                    .filter_map(|v| v.as_str())
                    .map(|d| d.trim_start_matches('.').to_string())
                    .collect()
            })
            .unwrap_or_default();
        let window = browser_window(&app)
            .ok_or_else(|| "browser window not found".to_string())?;
        let cookies = window.cookies().map_err(|e| e.to_string())?;
        for cookie in cookies {
            let matches = cookie.domain().is_some_and(|d| {
                let d = d.trim_start_matches('.');
                domains
                    .iter()
                    .any(|domain| d == domain || d.ends_with(&format!(".{domain}")))
            });
            if matches {
                window.delete_cookie(cookie).map_err(|e| e.to_string())?;
            }
        }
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
        let window = browser_window(&app)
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
