import { addPluginListener, invoke } from "@tauri-apps/api/core";
import { platform } from "@tauri-apps/plugin-os";
import { listen } from "@tauri-apps/api/event";

interface BrowserPlugin {
  open(url: string, inject_script?: string, visible?: boolean): Promise<void>;
  load(url: string): Promise<void>;
  show(): Promise<void>;
  hide(): Promise<void>;
  close(): Promise<void>;
  clearCookies(options: { domains: string[] }): Promise<void>;
  getCookies(options: { url: string }): Promise<Record<string, string>>;
  addListener<T>(
    event: string,
    callback: (payload: T) => void,
  ): Promise<() => Promise<void> | void>;
}

export const browser_plugin: BrowserPlugin = {
  open(url: string, inject_script = "", visible = true) {
    return invoke<void>(`plugin:browser|open`, {
      payload: { url, inject_script, visible },
    });
  },

  load(url: string) {
    return invoke<void>(`plugin:browser|load`, { payload: { url } });
  },

  show() {
    return invoke<void>(`plugin:browser|show`, { payload: {} });
  },

  hide() {
    return invoke<void>(`plugin:browser|hide`, { payload: {} });
  },

  close() {
    return invoke<void>(`plugin:browser|close`, { payload: {} });
  },

  clearCookies(options: { domains: string[] }) {
    return invoke<void>(`plugin:browser|clear_cookies`, { payload: options });
  },

  getCookies(options: { url: string }) {
    return invoke<Record<string, string>>(`plugin:browser|get_cookies`, {
      payload: options,
    });
  },

  addListener: async <T>(
    event: string,
    callback: (payload: T) => void,
  ) => {
    if (platform() === "android") {
      const listener = await addPluginListener<T>("browser", event, callback);
      return () => listener.unregister();
    } else {
      const unlisten = await listen<T>(event, (e) => callback(e.payload));
      return () => unlisten();
    }
  },
};
