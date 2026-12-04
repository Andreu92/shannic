import { BROWSER_USER_AGENT, FAKE_SRC } from "@/constants";
import { AudioDocument } from "@/types";
import {
  type ExtractDocumentTypeFromTypedRxJsonSchema,
  KeyFunctionMap,
  type RxJsonSchema,
  toTypedRxJsonSchema,
} from "rxdb";
import { appLocalDataDir, join } from "@tauri-apps/api/path";
import { mkdir, remove, BaseDirectory } from "@tauri-apps/plugin-fs";
import { downloadFile } from "@/utils";

const color_theme_schema = {
  type: "object",
  properties: {
    main_color: { type: "string", maxLength: 10 },
    title_text_color: { type: "string", maxLength: 10 },
    body_text_color: { type: "string", maxLength: 10 },
  },
  required: ["main_color", "title_text_color", "body_text_color"],
} as const;

export const audio_schema_literal = {
  title: "Audio schema",
  description: "Shannic audio model abstraction",
  version: 1,
  primaryKey: "id",
  type: "object",
  properties: {
    id: { type: "string", maxLength: 100 },
    title: { type: "string", maxLength: 255 },
    author: { type: "string", maxLength: 255 },
    duration: { type: "integer", minimum: 0 },
    thumbnail: { type: "string" },
    src: { type: "string", default: FAKE_SRC },
    expires_at: { type: "integer", minimum: 0 },
    colors: {
      type: "object",
      properties: {
        dark_muted: color_theme_schema,
        dark_vibrant: color_theme_schema,
        light_muted: color_theme_schema,
        light_vibrant: color_theme_schema,
        muted: color_theme_schema,
        vibrant: color_theme_schema,
      },
    },
    created_at: { type: "integer", minimum: 0 },
    updated_at: { type: "integer", minimum: 0 },
  },
  required: [
    "id",
    "title",
    "author",
    "duration",
    "thumbnail",
    "src",
    "colors",
    "created_at",
  ],
  indexes: ["title", "author"],
} as const;

export const audio_methods: KeyFunctionMap = {
  isUnresolved(this: AudioDocument): boolean {
    return this.src.startsWith(FAKE_SRC);
  },

  isDownloaded(this: AudioDocument): boolean {
    return !this.isUnresolved() && !this.src.startsWith("http");
  },

  isExpired(this: AudioDocument): boolean {
    if (this.isUnresolved()) return true;
    if (this.isDownloaded()) return false;
    return (this.expires_at ?? 0 - 10) < Date.now() / 1000;
  },

  async downloadThumbnail(this: AudioDocument) {
    if (this.thumbnail.startsWith("http")) {
      const img_dir = "img";

      await mkdir(img_dir, {
        baseDir: BaseDirectory.AppLocalData,
        recursive: true,
      });

      const path = `${img_dir}/${this.id}`;
      await downloadFile(this.thumbnail, path);
      const absolute_path = await join(await appLocalDataDir(), path);
      this.incrementalPatch({ thumbnail: absolute_path });
    }
  },

  async deleteThumbnail(this: AudioDocument) {
    try {
      await remove(this.thumbnail);
    } catch (err) {
      console.error(err);
    }
  },

  async downloadAudio(
    this: AudioDocument,
    onProgress?: (progress: number) => void,
  ) {
    await downloadFile(
      this.src,
      this.id,
      {
        "User-Agent": BROWSER_USER_AGENT,
        Accept:
          "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
        Range: "bytes=0-",
      },
      onProgress,
    );

    const absolute_path = await join(await appLocalDataDir(), this.id);

    this.refreshSrc(absolute_path);
  },

  async deleteFile(this: AudioDocument) {
    if (this.isDownloaded()) {
      try {
        await remove(this.src);
      } catch (err) {
        console.error(err);
      } finally {
        this.refreshSrc(FAKE_SRC + this.id, 0);
      }
    }
  },

  refreshSrc(this: AudioDocument, src: string, expires_at?: number) {
    this.incrementalPatch({
      src: src,
      expires_at: expires_at,
      updated_at: Date.now(),
    });
  },
};

const schema_typed = toTypedRxJsonSchema(audio_schema_literal);

export type RxAudio = ExtractDocumentTypeFromTypedRxJsonSchema<
  typeof schema_typed
>;

export type RxAudioMethods = {
  isUnresolved: (this: AudioDocument) => boolean;
  isDownloaded: (this: AudioDocument) => boolean;
  isExpired: (this: AudioDocument) => boolean;
  downloadThumbnail: (this: AudioDocument) => Promise<void>;
  deleteThumbnail: (this: AudioDocument) => void;
  downloadAudio: (
    this: AudioDocument,
    onProgress?: (progress: number) => void,
  ) => Promise<void>;
  deleteFile: (this: AudioDocument) => Promise<void>;
  refreshSrc: (this: AudioDocument, src: string, expires_at?: number) => void;
};

export const audio_schema: RxJsonSchema<RxAudio> = audio_schema_literal;
