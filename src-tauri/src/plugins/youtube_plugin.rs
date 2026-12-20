use serde_json::Value;
use tauri::plugin::{Builder as PluginBuilder, TauriPlugin};
use tauri::{AppHandle, Wry};

#[cfg(target_os = "android")]
const PLUGIN_IDENTIFIER: &str = "com.andreu92.shannic.youtube";
#[cfg(target_os = "android")]
const PLUGIN_CLASS: &str = "YoutubePlugin";

#[cfg(target_os = "android")]
pub struct YoutubePlugin {
    handle: tauri::plugin::PluginHandle<Wry>,
}

#[cfg(target_os = "android")]
impl YoutubePlugin {
    async fn call(&self, method: &str, payload: Value) -> Result<Value, String> {
        self.handle
            .run_mobile_plugin_async(method, payload)
            .await
            .map_err(|e| e.to_string())
    }
}

pub fn init() -> TauriPlugin<Wry, Value> {
    let builder =
        PluginBuilder::<Wry, Value>::new("youtube").invoke_handler(tauri::generate_handler![
            search,
            fetch_next_page,
            get,
            get_by_query
        ]);

    #[cfg(target_os = "android")]
    let builder = builder.setup(|app, api| {
        use tauri::Manager;
        let handle = api.register_android_plugin(PLUGIN_IDENTIFIER, PLUGIN_CLASS)?;
        app.manage(YoutubePlugin { handle });
        Ok(())
    });

    builder.build()
}

async fn run(app: AppHandle, method: &str, payload: Value) -> Result<Value, String> {
    #[cfg(target_os = "android")]
    {
        use tauri::Manager;
        app.state::<YoutubePlugin>().call(method, payload).await
    }
    #[cfg(not(target_os = "android"))]
    {
        desktop::call(app, method, payload).await
    }
}

/// Desktop implementation: the shared Java core runs in a sidecar JVM and is
/// driven with newline delimited JSON over its stdin/stdout.
#[cfg(not(target_os = "android"))]
mod desktop {
    use std::env;
    use std::io::{BufRead, BufReader, Write};
    use std::path::{Path, PathBuf};
    use std::process::{Child, ChildStdin, ChildStdout, Command, Stdio};
    use std::sync::{Mutex, OnceLock};

    use serde_json::{Value, json};
    use tauri::path::BaseDirectory;
    use tauri::{AppHandle, Manager};

    /// Jar bundled as a resource, relative to the resource directory.
    const BUNDLED_JAR: &str = "youtube/shannic-youtube.jar";
    /// Jar produced by `mvn package` in src-tauri/java, used while developing.
    const DEV_JAR: &str = "java/target/shannic-youtube.jar";

    struct Sidecar {
        child: Child,
        stdin: ChildStdin,
        stdout: BufReader<ChildStdout>,
        next_id: u64,
        /// Set when the process can no longer be talked to.
        broken: bool,
    }

    static SIDECAR: OnceLock<Mutex<Option<Sidecar>>> = OnceLock::new();

    pub async fn call(app: AppHandle, method: &str, payload: Value) -> Result<Value, String> {
        let method = method.to_string();
        tauri::async_runtime::spawn_blocking(move || call_blocking(&app, &method, payload))
            .await
            .map_err(|e| e.to_string())?
    }

    /// Calls are serialized: the extractor keeps the pagination state between
    /// requests, so they have to reach the same process one at a time.
    fn call_blocking(app: &AppHandle, method: &str, payload: Value) -> Result<Value, String> {
        let jar = locate_jar(app)?;

        let cell = SIDECAR.get_or_init(|| Mutex::new(None));
        let mut sidecar = cell.lock().unwrap_or_else(|e| e.into_inner());

        if sidecar.is_none() {
            *sidecar = Some(Sidecar::spawn(&jar)?);
        }

        let result = sidecar
            .as_mut()
            .expect("sidecar just started")
            .request(method, payload);

        // A failed extraction leaves the process usable, a broken pipe does not.
        if sidecar.as_ref().is_some_and(|sidecar| sidecar.broken) {
            if let Some(mut dead) = sidecar.take() {
                let _ = dead.child.kill();
                let _ = dead.child.wait();
            }
        }

        result
    }

    impl Sidecar {
        fn spawn(jar: &Path) -> Result<Self, String> {
            let mut command = Command::new(java_binary());
            command
                .arg("-jar")
                .arg(jar)
                .stdin(Stdio::piped())
                .stdout(Stdio::piped())
                .stderr(Stdio::piped());

            #[cfg(windows)]
            {
                use std::os::windows::process::CommandExt;
                const CREATE_NO_WINDOW: u32 = 0x0800_0000;
                command.creation_flags(CREATE_NO_WINDOW);
            }

            let mut child = command
                .spawn()
                .map_err(|e| format!("Could not start the YouTube sidecar: {e}"))?;

            let stdin = child
                .stdin
                .take()
                .ok_or("Could not open the YouTube sidecar stdin")?;
            let stdout = child
                .stdout
                .take()
                .ok_or("Could not open the YouTube sidecar stdout")?;

            if let Some(stderr) = child.stderr.take() {
                std::thread::spawn(move || {
                    for line in BufReader::new(stderr).lines().map_while(Result::ok) {
                        log::warn!("[youtube sidecar] {line}");
                    }
                });
            }

            Ok(Self {
                child,
                stdin,
                stdout: BufReader::new(stdout),
                next_id: 0,
                broken: false,
            })
        }

        fn request(&mut self, method: &str, payload: Value) -> Result<Value, String> {
            self.next_id += 1;
            let id = self.next_id;

            let mut request = json!({ "id": id, "method": method, "payload": payload }).to_string();
            request.push('\n');

            self.stdin
                .write_all(request.as_bytes())
                .and_then(|_| self.stdin.flush())
                .map_err(|e| self.fail(format!("Could not write to the YouTube sidecar: {e}")))?;

            let mut line = String::new();
            loop {
                line.clear();
                let read = self.stdout.read_line(&mut line).map_err(|e| {
                    self.fail(format!("Could not read from the YouTube sidecar: {e}"))
                })?;
                if read == 0 {
                    return Err(self.fail("The YouTube sidecar exited unexpectedly".into()));
                }

                // Anything that is not a response for this request is ignored.
                let Ok(response) = serde_json::from_str::<Value>(&line) else {
                    continue;
                };
                if response.get("id").and_then(Value::as_u64) != Some(id) {
                    continue;
                }

                if response.get("ok").and_then(Value::as_bool) == Some(true) {
                    return Ok(response.get("result").cloned().unwrap_or(Value::Null));
                }

                return Err(response
                    .get("error")
                    .and_then(Value::as_str)
                    .unwrap_or("Unknown YouTube sidecar error")
                    .to_string());
            }
        }

        fn fail(&mut self, message: String) -> String {
            self.broken = true;
            message
        }
    }

    fn locate_jar(app: &AppHandle) -> Result<PathBuf, String> {
        let mut candidates = Vec::new();

        if let Some(jar) = env::var_os("SHANNIC_YOUTUBE_JAR") {
            candidates.push(PathBuf::from(jar));
        }
        if let Ok(jar) = app.path().resolve(BUNDLED_JAR, BaseDirectory::Resource) {
            candidates.push(jar);
        }
        candidates.push(Path::new(env!("CARGO_MANIFEST_DIR")).join(DEV_JAR));

        candidates
            .into_iter()
            .find(|jar| jar.is_file())
            .ok_or_else(|| {
                "YouTube sidecar jar not found, build it with `mvn -f java/pom.xml package` or set SHANNIC_YOUTUBE_JAR"
                    .to_string()
            })
    }

    fn java_binary() -> PathBuf {
        let name = if cfg!(windows) { "java.exe" } else { "java" };

        for variable in ["SHANNIC_JAVA_HOME", "JAVA_HOME"] {
            if let Some(home) = env::var_os(variable) {
                let binary = Path::new(&home).join("bin").join(name);
                if binary.is_file() {
                    return binary;
                }
            }
        }

        PathBuf::from(name)
    }
}

#[tauri::command]
pub async fn search(app: AppHandle, payload: Value) -> Result<Value, String> {
    run(app, "search", payload).await
}

#[tauri::command]
pub async fn fetch_next_page(app: AppHandle, payload: Value) -> Result<Value, String> {
    run(app, "fetchNextPage", payload).await
}

#[tauri::command]
pub async fn get(app: AppHandle, payload: Value) -> Result<Value, String> {
    run(app, "get", payload).await
}

#[tauri::command]
pub async fn get_by_query(app: AppHandle, payload: Value) -> Result<Value, String> {
    run(app, "getByQuery", payload).await
}
