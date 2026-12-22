import {
  addPluginListener,
  invoke,
  type PluginListener,
} from "@tauri-apps/api/core";
import { platform } from "@tauri-apps/plugin-os";
import { listen, type UnlistenFn } from "@tauri-apps/api/event";

export const browser_plugin = {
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

  listenBrowserEvent: async <T>(
    event: string,
    callback: (payload: T) => void,
  ): Promise<() => Promise<void> | void> => {
    if (platform() === "android") {
      const listener: PluginListener = await addPluginListener<T>(
        "browser",
        event,
        callback,
      );
      return () => listener.unregister();
    }
    
    const unlisten: UnlistenFn = await listen<T>(event, (e) =>
      callback(e.payload),
    );
    
    return () => unlisten();
  },
};
