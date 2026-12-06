import {
  addPluginListener,
  invoke,
  type PluginListener,
} from "@tauri-apps/api/core";
import { platform } from "@tauri-apps/plugin-os";
import { listen, type UnlistenFn } from "@tauri-apps/api/event";

export const spotify_plugin = {
  openLogin(options: { auth_url: string; visible: boolean }) {
    return invoke<void>(`plugin:spotify|open_spotify_login`, {
      payload: options,
    });
  },

  closeLogin() {
    return invoke<void>(`plugin:spotify|close_spotify_login`, { payload: {} });
  },

  getCookies(options: { url: string }) {
    return invoke<Record<string, string>>(`plugin:spotify|get_cookies`, {
      payload: options,
    });
  },

  listenSpotifyEvent: async <T>(
    event: string,
    callback: (payload: T) => void,
  ): Promise<() => Promise<void> | void> => {
    if (platform() === "android") {
      const listener: PluginListener = await addPluginListener<T>(
        "spotify",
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
