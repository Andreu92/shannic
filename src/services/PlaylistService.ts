import { useDatabase } from "@/database";
import { nanoid } from "nanoid";
import type {
  PlaylistAudio,
  PlaylistCollection,
  PlaylistDocument,
} from "@/types";
import { RxPlaylist } from "@/schemas/playlist";
import { DeepReadonlyObject } from "rxdb";

const usePlaylistService = () => {
  const db = useDatabase();
  const playlist_collection: PlaylistCollection = db.playlists;

  const get = async (id: string): Promise<PlaylistDocument> => {
    const playlist: PlaylistDocument | null = await playlist_collection
      .findOne(id)
      .exec();

    if (!playlist) throw Error("Playlist not found");

    return playlist;
  };

  const subscribe = (
    callback: (playlists_as_json: DeepReadonlyObject<RxPlaylist>[]) => void,
  ) => {
    return playlist_collection
      .find({ sort: [{ created_at: "asc" }] })
      .$.subscribe((playlists) => {
        callback(playlists.map((p) => p.toJSON()));
      });
  };

  const add = (playlist_name: string) => {
    playlist_collection.insert({
      id: nanoid(),
      name: playlist_name,
      created_at: Date.now(),
    });
  };

  const remove = (playlist_id: string) => {
    playlist_collection.findOne(playlist_id).remove();
  };

  const updateAudios = async (
    playlist_id: string,
    playlist_audios: PlaylistAudio[],
  ) => {
    const playlist = await get(playlist_id);

    await playlist.incrementalPatch({
      audios: playlist_audios,
    });
  };

  const isAudioIn = async (
    playlist_id: string,
    audio_id: string,
  ): Promise<boolean> => {
    const playlist: PlaylistDocument | null = await get(playlist_id);
    return playlist?.audios?.some((o) => o.audio_id === audio_id) ?? false;
  };

  const addAudio = async (playlist_id: string, audio_id: string) => {
    const playlist = await get(playlist_id);

    await playlist.incrementalModify((data) => {
      const audios: PlaylistAudio[] = data.audios ?? [];

      if (audios.some((a) => a.audio_id === audio_id)) return data;

      const position = audios.length
        ? Math.max(...audios.map((a) => a.position)) + 1
        : 0;

      data.audios = [...audios, { audio_id, position }];
      return data;
    });
  };

  const removeAudio = async (playlist_id: string, audio_id: string) => {
    const playlist = await get(playlist_id);

    await playlist.incrementalModify((data) => {
      const audios: PlaylistAudio[] = data.audios ?? [];

      if (!audios.some((a) => a.audio_id === audio_id)) return data;

      data.audios = audios
        .filter((a) => a.audio_id !== audio_id)
        .map((a, i) => ({ ...a, position: i }));

      return data;
    });
  };

  const getSortedAudiosAsJson = async (playlist_id: string) => {
    const playlist = await get(playlist_id);

    const entries = [...(playlist.audios ?? [])].sort(
      (a, b) => a.position - b.position,
    );
    
    if (!entries.length) return [];

    const audio_docs = await db.audios
      .findByIds(entries.map((e) => e.audio_id))
      .exec();

    return entries.flatMap((e) => {
      const doc = audio_docs.get(e.audio_id);
      return doc ? [doc.toJSON()] : [];
    });
  };

  return {
    get,
    subscribe,
    add,
    remove,
    updateAudios,
    isAudioIn,
    addAudio,
    removeAudio,
    getSortedAudiosAsJson,
  };
};

export default usePlaylistService;
