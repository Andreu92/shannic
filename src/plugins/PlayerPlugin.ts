import { addPluginListener, invoke } from "@tauri-apps/api/core";
import { platform } from "@tauri-apps/plugin-os";
import { listen } from "@tauri-apps/api/event";
import { YoutubeAudioItem } from "./YoutubePlugin";

export interface PlayerAudio {
  id: string;
  title: string;
  author: string;
  thumbnail: string;
  src: string;
}

interface PlayerPlugin {
  play(options: { items: PlayerAudio[]; shuffle: boolean }): Promise<void>;
  seekTo(options: { position: number }): Promise<void>;
  resume(): Promise<void>;
  pause(): Promise<void>;
  stop(): Promise<void>;
  skipNext(): Promise<void>;
  skipPrevious(): Promise<void>;
  setRepeat(options: { repeating: boolean }): Promise<void>;
  getCurrentPosition(): Promise<{ position: number }>;
  isInQueue(options: { id: string }): Promise<{ is_in_queue: boolean }>;
  hasNext(): Promise<{ has_next: boolean }>;
  getNativeStatus(): Promise<{
    item: YoutubeAudioItem;
    playing: boolean;
    repeating: boolean;
  }>;
  clearCache(): Promise<void>;
  addListener<T>(
    event: string,
    callback: (data: T) => void,
  ): Promise<() => Promise<void> | void>;
}

export const player_plugin: PlayerPlugin = {
  play(options) {
    return invoke<void>(`plugin:player|play`, { payload: options });
  },

  seekTo(options) {
    return invoke<void>(`plugin:player|seek_to`, { payload: options });
  },

  resume() {
    return invoke<void>(`plugin:player|resume`, { payload: {} });
  },

  pause() {
    return invoke<void>(`plugin:player|pause`, { payload: {} });
  },

  stop() {
    return invoke<void>(`plugin:player|stop`, { payload: {} });
  },

  skipNext() {
    return invoke<void>(`plugin:player|skip_next`, { payload: {} });
  },

  skipPrevious() {
    return invoke<void>(`plugin:player|skip_previous`, { payload: {} });
  },

  setRepeat(options) {
    return invoke<void>(`plugin:player|set_repeat`, { payload: options });
  },

  getCurrentPosition() {
    return invoke<{ position: number }>(`plugin:player|get_current_position`, {
      payload: {},
    });
  },

  isInQueue(options) {
    return invoke<{ is_in_queue: boolean }>(`plugin:player|is_in_queue`, {
      payload: options,
    });
  },

  hasNext() {
    return invoke<{ has_next: boolean }>(`plugin:player|has_next`, {
      payload: {},
    });
  },

  getNativeStatus() {
    return invoke<{
      item: YoutubeAudioItem;
      playing: boolean;
      repeating: boolean;
    }>(`plugin:player|get_native_status`, { payload: {} });
  },

  clearCache() {
    return invoke<void>(`plugin:player|clear_cache`, { payload: {} });
  },

  addListener: async <T>(event: string, callback: (payload: T) => void) => {
    if (platform() === "android") {
      const listener = await addPluginListener("player", event, callback);
      return () => listener.unregister();
    } else {
      const unlisten = await listen<T>(event, (e) => callback(e.payload));
      return () => unlisten();
    }
  },
};
