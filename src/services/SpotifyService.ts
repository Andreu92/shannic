import { useI18n } from "vue-i18n";
import { BROWSER_USER_AGENT } from "@/constants";
import useSpotifySyncStore from "@/stores/SpotifySyncStore";
import type { AccessToken } from "@/types";
import type {
  SpotifyAccessToken,
  SpotifyClientToken,
  Track,
  UserLibraryTrackPage,
  SpotifyTokenEvent,
} from "@/spotify-types";
import useFavoritesStore from "@/stores/FavoritesStore";
import useAudioService from "@/services/AudioService";
import { youtube_plugin, YoutubeAudioItem } from "@/plugins/YoutubePlugin";
import { browser_plugin } from "@/plugins/BrowserPlugin";
import { showToast } from "@/utils";
import { fetch as tauriFetch } from "@tauri-apps/plugin-http";
import SPOTIFY_PATCH from "./spotify_patch.js?raw";
import { platform } from "@tauri-apps/plugin-os";
import { urlStartsWithPattern } from "@/utils";

let spotify_user_token: AccessToken | null = null;
let spotify_client_token: AccessToken | null = null;

const useSpotifyService = () => {
  const { t, locale } = useI18n();

  const SPOTIFY_APP_URL = "https://open.spotify.com";
  const SPOTIFY_AUTH_URL = `https://accounts.spotify.com/${locale.value.replace("_", "-")}/login`;
  const SPOTIFY_STATUS_URL_PATTERN = `https://accounts.spotify.com/*/status`;

  const SPOTIFY_GRAPHQL_URL =
    "https://api-partner.spotify.com/pathfinder/v2/query";

  const DEFAULT_HEADERS = {
    Accept: "application/json",
    "Content-Type": "application/json;charset=UTF-8",
    "Accept-Language": "en",
    Priority: "u=1, i",
    Referrer: SPOTIFY_APP_URL,
    "User-Agent": BROWSER_USER_AGENT,
  };

  const audio_service = useAudioService();

  const favorites_store = useFavoritesStore();
  const spotify_sync_store = useSpotifySyncStore();

  const isTokenExpired = (): boolean => {
    const user_token_expired =
      Date.now() >= (spotify_user_token?.expires_at ?? 0);
    const client_token_expired =
      Date.now() >= (spotify_client_token?.expires_at ?? 0);
    return user_token_expired || client_token_expired;
  };

  const isLinked = async (): Promise<boolean> => {
    const cookies = await browser_plugin.getCookies({
      url: SPOTIFY_APP_URL,
    });

    if (cookies && Object.hasOwn(cookies, "sp_dc")) return true;
    return false;
  };

  const getSavedTracks = async (
    callback: (track: Track) => Promise<void>,
  ): Promise<void> => {
    let offset: number | null = 0;
    do {
      const response = await tauriFetch(SPOTIFY_GRAPHQL_URL, {
        method: "POST",
        headers: {
          ...DEFAULT_HEADERS,
          Authorization: `Bearer ${spotify_user_token!.access_token}`,
          "Client-Token": spotify_client_token!.access_token,
        },
        body: JSON.stringify({
          variables: {
            offset,
          },
          operationName: "getLikedSongs",
          extensions: {
            persistedQuery: {
              version: 1,
              sha256Hash:
                "c5a5d136c801b6d6036a0a88cb9b655e174be50dceed80a18648b4749d3ab88d",
            },
          },
        }),
      });

      const status = response.status;
      const data = await response.json();

      if (status !== 200) {
        showToast(t("spotify.import_error"));
        console.error(data);
        return;
      }

      const tracks: UserLibraryTrackPage = data.data.me.library.tracks;

      if (!spotify_sync_store.total_saved_tracks)
        spotify_sync_store.total_saved_tracks = tracks.totalCount;

      for (const item of tracks.items ?? []) {
        if (spotify_sync_store.cancel_sync) break;
        await callback(item.track.data);
      }

      offset = tracks.pagingInfo.nextOffset;
    } while (offset != null && !spotify_sync_store.cancel_sync);
  };

  const importSavedTracks = async () => {
    if (spotify_sync_store.is_syncing) return;

    if (!navigator.onLine) {
      showToast(t("network.offline"), "warning");
      return;
    }

    spotify_sync_store.is_syncing = true;

    const is_linked = await isLinked();
    try {
      if (!is_linked) await fetchTokens(false);
      else if (isTokenExpired()) await fetchTokens(true);
    } catch (error) {
      spotify_sync_store.finishSync();
      showToast(t("spotify.link_process_failed"), "warning");
      console.error(error);
      return;
    }

    if (platform() == "android") window.ScreenBridge?.setKeepScreenOn(true);

    getSavedTracks(async (track: Track) => {
      try {
        const yt_audio_item: YoutubeAudioItem = await youtube_plugin.getByQuery(
          {
            artist: track.artists.items[0].profile.name,
            title: track.name,
          },
        );

        if (!favorites_store.isFavorite(yt_audio_item.id)) {
          const created_audio = await audio_service.create(yt_audio_item);
          await favorites_store.add(created_audio.id);
        }
      } catch (error) {
        //TO DO: Show songs that failed to import
        showToast(t("spotify.sync.error") + error);
      } finally {
        spotify_sync_store.incrementCounter();
      }
    }).finally(() => {
      spotify_sync_store.finishSync();

      if (platform() == "android") window.ScreenBridge?.setKeepScreenOn(false);
    });
  };

  const fetchTokens = async (hidden: boolean): Promise<void> => {
    const USER_TOKEN_TYPE = "USER_TOKEN";
    const CLIENT_TOKEN_TYPE = "CLIENT_TOKEN";

    let resolveUserToken!: (v: SpotifyAccessToken) => void;
    let resolveClientToken!: (v: SpotifyClientToken) => void;
    let rejectAll!: (e: Error) => void;

    const userTokenP = new Promise<SpotifyAccessToken>(
      (r) => (resolveUserToken = r),
    );
    const clientTokenP = new Promise<SpotifyClientToken>(
      (r) => (resolveClientToken = r),
    );
    const guard = new Promise<never>((_, reject) => (rejectAll = reject));

    const unlisteners = [
      await browser_plugin.listenBrowserEvent<SpotifyTokenEvent>(
        "browser-message",
        (event) => {
          if (event?.type === USER_TOKEN_TYPE)
            resolveUserToken(JSON.parse(event.response));
          if (event?.type === CLIENT_TOKEN_TYPE)
            resolveClientToken(JSON.parse(event.response));
        },
      ),
      await browser_plugin.listenBrowserEvent("browser-closed", () => {
        showToast(t("spotify.link_process_failed"), "warning");
        spotify_sync_store.finishSync();
        rejectAll(new Error("Webview closed before tokens arrived"));
      }),
      await browser_plugin.listenBrowserEvent<{ url: string }>(
        "browser-url-change",
        ({ url }) => {
          if (urlStartsWithPattern(url, SPOTIFY_STATUS_URL_PATTERN)) {
            browser_plugin.hide();
            browser_plugin.load(SPOTIFY_APP_URL);
          }
        },
      ),
    ];

    try {
      await browser_plugin.open(SPOTIFY_AUTH_URL, SPOTIFY_PATCH, !hidden);

      const [userToken, clientToken] = await Promise.race([
        Promise.all([userTokenP, clientTokenP]),
        guard,
      ]);

      spotify_user_token = {
        client_id: userToken.clientId,
        access_token: userToken.accessToken,
        expires_at: userToken.accessTokenExpirationTimestampMs,
      };

      spotify_client_token = {
        access_token: clientToken.granted_token.token,
        expires_at:
          Date.now() + clientToken.granted_token.expires_after_seconds * 1000,
      };
    } finally {
      await Promise.all(unlisteners.map((unlisten) => unlisten()));
      await browser_plugin.close();
    }
  };

  return {
    getSavedTracks,
    importSavedTracks,
  };
};

export default useSpotifyService;
