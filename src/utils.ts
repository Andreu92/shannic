import { toastController } from "@ionic/vue";
import { alertOutline } from "ionicons/icons";
import { BROWSER_USER_AGENT, FAKE_SRC } from "@/constants";
import { fetch as tauriFetch } from "@tauri-apps/plugin-http";
import {
  create,
  remove,
  writeFile,
  BaseDirectory,
} from "@tauri-apps/plugin-fs";
import iconLight from "@/assets/img/icon-light.png";

export const formatDuration = (sec: number) => {
  const h = Math.floor(sec / 3600);
  const m = Math.floor((sec % 3600) / 60);
  const s = sec % 60;

  if (h > 0) {
    return [h, m, s].map((v) => String(v).padStart(2, "0")).join(":");
  } else {
    return [m, s].map((v) => String(v).padStart(2, "0")).join(":");
  }
};

export const isLocalPath = (path: string): boolean =>
  !path.startsWith("http") && !path.startsWith(FAKE_SRC);

export const showToast = async (
  message: string,
  color: string = "danger",
  icon: string = alertOutline,
) => {
  const toast = await toastController.create({
    message: message,
    duration: 5000,
    color: color,
    position: "bottom",
    swipeGesture: "vertical",
    icon: icon,
  });

  await toast.present();
};

const WRITE_BUFFER = 512 * 1024; // escribe en bloques de ~512 KB

export const downloadFile = async (
  url: string,
  path: string,
  headers?: Record<string, string>,
  onProgress?: (progress: number) => void,
): Promise<void> => {
  const response = await tauriFetch(url, { headers });

  if (!response.ok) {
    throw new Error(`Download failed with status ${response.status}`);
  }

  const options = { baseDir: BaseDirectory.AppLocalData };

  if (!response.body) {
    const data = new Uint8Array(await response.arrayBuffer());
    await writeFile(path, data, options);
    onProgress?.(1);
    return;
  }

  const total = Number(response.headers.get("content-length")) || 0;
  let received = 0;
  let lastPercent = 0;

  let pending: Uint8Array[] = [];
  let pendingSize = 0;

  const file = await create(path, options);
  const reader = response.body.getReader();
  let completed = false;

  const flush = async () => {
    if (!pendingSize) return;
    const merged = new Uint8Array(pendingSize);
    let offset = 0;
    for (const chunk of pending) {
      merged.set(chunk, offset);
      offset += chunk.byteLength;
    }
    pending = [];
    pendingSize = 0;
    await file.write(merged);
  };

  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      if (!value) continue;

      pending.push(value);
      pendingSize += value.byteLength;
      received += value.byteLength;

      if (pendingSize >= WRITE_BUFFER) await flush();

      if (total > 0) {
        const progress = Math.min(received / total, 1);
        const percent = Math.floor(progress * 100);
        if (percent !== lastPercent) {
          lastPercent = percent;
          onProgress?.(progress);
        }
      }
    }

    await flush();
    completed = true;
  } finally {
    if (!completed) await reader.cancel().catch(() => {});
    reader.releaseLock();
    await file.close().catch(() => {});
    if (!completed) await remove(path, options).catch(() => {});
  }

  onProgress?.(1);
};

export const fetchImage = async (url: string) => {
  try {
    const response = await tauriFetch(url, {
      headers: {
        "User-Agent": BROWSER_USER_AGENT,
      },
    });

    if (response.ok && response.body) return { blob: await response.blob() };
  } catch {
    throw new Error("Failed to fetch image");
  }
  return null;
};

export const onImgError = async (url: string, e: Event) => {
  const img = e.target as HTMLImageElement;

  try {
    const response = await fetchImage(url);
    img.src = URL.createObjectURL(response!.blob);
  } catch {
    if (img.src !== iconLight) img.src = iconLight;
  }
};

export const urlStartsWithPattern = (url: string, pattern: string): boolean => {
  const regex = pattern
    .split("*")
    .map((part) => part.replace(/[.*+?^${}()|[\]\\]/g, "\\$&"))
    .join(".*");

  return new RegExp(`^${regex}`).test(url);
}
