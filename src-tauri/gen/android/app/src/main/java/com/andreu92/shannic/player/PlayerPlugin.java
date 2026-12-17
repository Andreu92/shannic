package com.andreu92.shannic.player;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.webkit.WebView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.cache.SimpleCache;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionCommand;
import androidx.media3.session.SessionResult;
import androidx.media3.session.SessionToken;

import com.andreu92.shannic.Constants;
import com.andreu92.shannic.models.AudioItem;
import com.andreu92.shannic.models.PlayerItem;
import com.andreu92.shannic.youtube.YoutubeConstants;
import com.andreu92.shannic.youtube.YoutubeService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;

import org.json.JSONException;

import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import app.tauri.annotation.Command;
import app.tauri.annotation.TauriPlugin;
import app.tauri.plugin.Invoke;
import app.tauri.plugin.JSObject;
import app.tauri.plugin.Plugin;

@TauriPlugin
public class PlayerPlugin extends Plugin {
    private final Activity activity;
    private YoutubeService youtubeService;
    private MediaController mediaController;
    private ListenableFuture<MediaController> controllerFuture;
    private Future<?> autoPlayTask;
    private final AtomicInteger autoPlaySession = new AtomicInteger(0);
    private int autoPlaySessionId = 0;
    private final ExecutorService executorService = Executors.newSingleThreadExecutor();

    public PlayerPlugin(Activity activity) {
        super(activity);
        this.activity = activity;
    }

    public static class PlayArgs {
        public List<PlayerItem> items;
        public Boolean shuffle;
    }

    public static class SeekToArgs {
        public Long position;
    }

    public static class SetRepeatArgs {
        public Boolean repeating;
    }

    public static class IdArgs {
        public String id;
    }

    private void fail(Invoke invoke, Exception e) {
        String msg = e.getMessage();
        invoke.reject(msg != null ? msg : e.getClass().getSimpleName());
    }

    @OptIn(markerClass = UnstableApi.class)
    @Override
    public void load(@NonNull WebView webView) {
        super.load(webView);

        youtubeService = YoutubeService.getInstance();

        SessionToken sessionToken = new SessionToken(
            activity,
            new ComponentName(activity, PlayerService.class)
        );

        controllerFuture = new MediaController.Builder(activity, sessionToken)
            .setListener(new MediaController.Listener() {
                @NonNull
                @Override
                public ListenableFuture<SessionResult> onCustomCommand(
                    @NonNull MediaController controller,
                    @NonNull SessionCommand command,
                    @NonNull Bundle args
                ) {
                    if (command.customAction.equals(PlayerActions.ACTION_SRC_REFRESH))
                        onSrcRefresh(
                            args.getString("id"),
                            args.getString("src"),
                            args.getLong("expires_at")
                        );

                    return Futures.immediateFuture(
                        new SessionResult(SessionResult.RESULT_SUCCESS)
                    );
                }
            })
            .buildAsync();

        controllerFuture.addListener(() -> {
            try {
                mediaController = controllerFuture.get();

                mediaController.addListener(new Player.Listener() {
                    @Override
                    public void onMediaItemTransition(@Nullable MediaItem mediaItem, int reason) {
                        if (mediaItem == null || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT)
                            return;

                        JSObject data = new JSObject();
                        data.put("id", mediaController.getCurrentMediaItem().mediaId);
                        data.put("index", mediaController.getCurrentMediaItemIndex());
                        trigger("onMediaItemChanged", data);

                        int nextMediaItemIndex = mediaController.getNextMediaItemIndex();
                        if (autoPlayTask != null && autoPlayTask.isDone()
                            && nextMediaItemIndex >= mediaController.getMediaItemCount() - 2) {
                            runAutoPlay();
                        }
                    }

                    @Override
                    public void onIsPlayingChanged(boolean isPlaying) {
                        refreshPlaybackState(isPlaying);
                    }

                    @Override
                    public void onPlaybackStateChanged(int playbackState) {
                        switch (playbackState) {
                            case Player.STATE_BUFFERING:
                                trigger("onBuffering", new JSObject());
                                break;
                            case Player.STATE_READY:
                                refreshPlaybackState(mediaController.isPlaying());
                                break;
                            case Player.STATE_ENDED:
                                if (mediaController.getRepeatMode() == Player.REPEAT_MODE_OFF) {
                                    mediaController.seekToDefaultPosition(0);
                                    mediaController.pause();
                                }
                        }
                    }

                    @Override
                    public void onPlayerError(@NonNull PlaybackException error) {
                        MediaItem item = mediaController.getCurrentMediaItem();
                        if (item == null) return;
                        int index = mediaController.getCurrentMediaItemIndex();
                        long currentPos = mediaController.getCurrentPosition();

                        // Audio unplayable (age restriction or something like that)
                        if (error.errorCode == PlaybackException.ERROR_CODE_IO_NO_PERMISSION) {
                            trigger("onAudioUnplayable", new JSObject());
                            if (mediaController.hasNextMediaItem()) {
                                mediaController.seekToNext();
                                mediaController.play();
                            } else {
                                mediaController.stop();
                                mediaController.clearMediaItems();
                            }
                            return;
                        }

                        // Decoder OPUS sometimes fails in older androids
                        if (error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED) {
                            mediaController.prepare();
                            mediaController.seekTo(currentPos);
                            mediaController.play();
                            return;
                        }

                        // File not found (user manually or android deleted it?)
                        Future<?> refreshTask;
                        if (error.errorCode == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND) {
                            try {
                                refreshTask = refreshAudioSrc(item, index);
                                if (refreshTask != null) refreshTask.get();
                                mediaController.prepare();
                                mediaController.play();
                            } catch (Exception ignored) {
                            }
                            return;
                        }

                        // Dirty cache error
                        if (error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED
                            && error.getCause() instanceof EOFException) {
                            try {
                                removeMediaItemFromCache(item);
                                refreshTask = refreshAudioSrc(item, index);
                                if (refreshTask != null) refreshTask.get();
                                mediaController.prepare();
                                mediaController.seekTo(currentPos);
                                mediaController.play();
                            } catch (Exception ignored) {
                            }
                            return;
                        }

                        Log.e("PlayerPlugin", "onPlayerError for audio: " + item.mediaId);
                        Log.e("PlayerPlugin", "Audio SRC: " + item.localConfiguration.uri);
                        Log.e("PlayerPlugin", "Error Code: " + error.errorCode);
                        Log.e("PlayerPlugin", "Error Code name: " + error.getErrorCodeName());
                        Log.e("PlayerPlugin", "Error Cause: " + error.getCause());
                        Log.e("PlayerPlugin", "Error Message: " + error.getMessage());

                        JSObject data = new JSObject();
                        data.put("code", error.errorCode);
                        data.put("name", error.getErrorCodeName());
                        data.put("message", error.getMessage());
                        trigger("onSourceError", data);
                    }
                });

            } catch (ExecutionException | InterruptedException ignored) {
            }
        }, ContextCompat.getMainExecutor(activity));
    }

    private void refreshPlaybackState(boolean isPlaying) {
        JSObject data = new JSObject();
        data.put("position", mediaController.getCurrentPosition());
        if (isPlaying) trigger("onPlay", data);
        else trigger("onPause", data);
    }

    private Future<?> refreshAudioSrc(MediaItem itemToRefresh, int index) {
        MediaItem.LocalConfiguration localConfig = itemToRefresh.localConfiguration;
        if (localConfig == null) return null;

        String uriStr = localConfig.uri.toString();
        if (uriStr.isBlank() || uriStr.startsWith(Constants.FAKE_SRC)) {
            return refresh(itemToRefresh, index);
        }

        String expires_at_str = localConfig.uri
            .getQueryParameter(YoutubeConstants.EXPIRE_QUERY_PARAM);
        if (expires_at_str == null) return null;
        long expires_at = Long.parseLong(expires_at_str) * 1000;
        if ((expires_at - 10000) < System.currentTimeMillis())
            return refresh(itemToRefresh, index);

        return null;
    }

    private Future<?> refresh(MediaItem itemToRefresh, int index) {
        return executorService.submit(() -> {
            try {
                final AudioItem item = youtubeService.get(itemToRefresh.mediaId);
                if (item == null) return;
                onSrcRefresh(item.id, item.src, item.expiresAt);

                activity.runOnUiThread(() -> {
                    if (index < mediaController.getMediaItemCount()) {
                        MediaItem oldItem = mediaController.getMediaItemAt(index);
                        if (oldItem.mediaId.equals(itemToRefresh.mediaId)) {
                            MediaItem newItem = oldItem.buildUpon().setUri(item.src).build();
                            mediaController.replaceMediaItem(index, newItem);
                        }
                    }
                });
            } catch (Exception e) {
                Log.e("PlayerPlugin", "Error refreshing SRC:", e);
            }
        });
    }

    private void runAutoPlay() {
        autoPlayTask = executorService.submit(() -> {
            try {
                pushAutoPlayItems(autoPlaySessionId);
            } catch (RuntimeException e) {
                Log.d("AutoPlay", e.toString());
            } catch (Exception e) {
                JSObject error = new JSObject();
                error.put("msg", e.getMessage());
                trigger("onAutoPlayError", error);
                Log.e("AutoPlay", e.toString());
            }
        });
    }

    @OptIn(markerClass = UnstableApi.class)
    private void pushAutoPlayItems(int sessionId)
        throws JSONException, JsonProcessingException, ExecutionException, InterruptedException {
        List<AudioItem> nextItems = youtubeService.getNextItems();
        if (nextItems == null || nextItems.isEmpty()) return;

        for (AudioItem item : nextItems) {
            if (isInQueue(item.id).get()) continue;

            MediaItem nextMediaItem = createMediaItem(item);

            if (sessionId == autoPlaySession.get()) {
                activity.runOnUiThread(() -> mediaController.addMediaItem(nextMediaItem));
                String json = Constants.mapper.writeValueAsString(item);
                trigger("onSetNextItem", new JSObject(json));
            }
        }
    }

    @OptIn(markerClass = UnstableApi.class)
    private void removeMediaItemFromCache(MediaItem item) {
        if (item == null || item.localConfiguration == null) return;
        String cacheKey = item.localConfiguration.customCacheKey;
        SimpleCache cache = PlayerCache.getInstance(activity);
        if (cacheKey != null) cache.removeResource(cacheKey);
    }

    private void onSrcRefresh(String id, String src, Long expires_at) {
        JSObject data = new JSObject();
        data.put("id", id);
        data.put("src", src);
        data.put("expires_at", expires_at);
        trigger("onSrcRefresh", data);
    }

    @OptIn(markerClass = UnstableApi.class)
    @Command
    public void play(final Invoke invoke) {
        try {
            if (autoPlayTask != null && !autoPlayTask.isDone()) {
                autoPlayTask.cancel(true);
            }
            youtubeService.clearCurrentPlaylistExtractor();

            PlayArgs args = invoke.parseArgs(PlayArgs.class);
            boolean shuffle = Boolean.TRUE.equals(args.shuffle);

            List<PlayerItem> playerItems = args.items;

            // Enable autoplay if is not a playlist
            if (playerItems.size() == 1) {
                autoPlaySessionId = autoPlaySession.incrementAndGet();
                youtubeService.setCurrentItemId(playerItems.get(0).id);
                runAutoPlay();
            } else youtubeService.setCurrentItemId(null);

            ArrayList<MediaItem> mediaItems = new ArrayList<>();
            for (PlayerItem item : playerItems) {
                MediaItem mediaItem = createMediaItem(item);
                mediaItems.add(mediaItem);
            }

            activity.runOnUiThread(() -> {
                mediaController.stop();
                mediaController.setShuffleModeEnabled(shuffle);
                mediaController.setMediaItems(mediaItems);
                mediaController.prepare();
                mediaController.play();
                invoke.resolve();
            });
        } catch (Exception e) {
            fail(invoke, e);
        }
    }

    @OptIn(markerClass = UnstableApi.class)
    private MediaItem createMediaItem(PlayerItem item) {
        MediaMetadata.Builder metadataBuilder = new MediaMetadata.Builder()
            .setArtist(item.author)
            .setTitle(item.title);

        if (item.thumbnail.startsWith("file")) {
            Uri uri = FileProvider.getUriForFile(
                activity,
                activity.getPackageName() + ".fileprovider",
                new File(Uri.parse(item.thumbnail).getPath())
            );
            activity.grantUriPermission("com.android.systemui", uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION);
            try {
                byte[] artworkData = Files.readAllBytes(Paths.get(item.thumbnail));
                metadataBuilder.setArtworkData(artworkData, MediaMetadata.PICTURE_TYPE_FRONT_COVER);
            } catch (IOException ignored) {
            }
            metadataBuilder.setArtworkUri(uri);
        } else {
            metadataBuilder.setArtworkUri(Uri.parse(item.thumbnail));
        }

        return new MediaItem.Builder()
            .setMediaId(item.id)
            .setCustomCacheKey(item.id)
            .setUri(item.src)
            .setMediaMetadata(metadataBuilder.build())
            .build();
    }

    @Command
    public void resume(final Invoke invoke) {
        activity.runOnUiThread(() -> {
            mediaController.play();
            invoke.resolve();
        });
    }

    @Command
    public void pause(final Invoke invoke) {
        activity.runOnUiThread(() -> {
            mediaController.pause();
            invoke.resolve();
        });
    }

    @Command
    public void seekTo(final Invoke invoke) {
        try {
            SeekToArgs args = invoke.parseArgs(SeekToArgs.class);
            long position = args.position != null ? args.position : 0L;
            activity.runOnUiThread(() -> {
                mediaController.seekTo(position);
                invoke.resolve();
            });
        } catch (Exception e) {
            fail(invoke, e);
        }
    }

    @Command
    public void setRepeat(final Invoke invoke) {
        try {
            SetRepeatArgs args = invoke.parseArgs(SetRepeatArgs.class);
            boolean repeating = Boolean.TRUE.equals(args.repeating);
            activity.runOnUiThread(() -> {
                mediaController.setRepeatMode(repeating ? Player.REPEAT_MODE_ONE : Player.REPEAT_MODE_OFF);
                invoke.resolve();
            });
        } catch (Exception e) {
            fail(invoke, e);
        }
    }

    @Command
    public void skipPrevious(final Invoke invoke) {
        activity.runOnUiThread(() -> {
            mediaController.seekToPrevious();
            invoke.resolve();
        });
    }

    @Command
    public void skipNext(final Invoke invoke) {
        activity.runOnUiThread(() -> {
            mediaController.seekToNext();
            invoke.resolve();
        });
    }

    @Command
    public void getCurrentPosition(final Invoke invoke) {
        activity.runOnUiThread(() -> {
            JSObject data = new JSObject();
            data.put("position", mediaController.getCurrentPosition());
            invoke.resolve(data);
        });
    }

    private CompletableFuture<Boolean> isInQueue(String id) {
        CompletableFuture<Boolean> isInQueue = new CompletableFuture<>();

        activity.runOnUiThread(() -> {
            for (int i = 0; i < mediaController.getMediaItemCount(); i++) {
                MediaItem item = mediaController.getMediaItemAt(i);
                if (id.equals(item.mediaId)) {
                    isInQueue.complete(true);
                }
            }
            isInQueue.complete(false);
        });

        return isInQueue;
    }

    @Command
    public void isInQueue(final Invoke invoke) {
        try {
            IdArgs args = invoke.parseArgs(IdArgs.class);
            
            JSObject data = new JSObject();
            boolean isIn = isInQueue(args.id).get();
            data.put("is_in_queue", isIn);
            
            invoke.resolve(data);
        } catch (Exception e) {
            fail(invoke, e);
        }
    }

    @OptIn(markerClass = UnstableApi.class)
    @Command
    public void getNativeStatus(final Invoke invoke) {
        activity.runOnUiThread(() -> {
            try {
                MediaItem current = mediaController.getCurrentMediaItem();
                if (current == null || current.localConfiguration == null) {
                    invoke.reject("No audio playing");
                    return;
                }
                
                Uri src = current.localConfiguration.uri;
                
                String expiresAtParam = src.getQueryParameter(YoutubeConstants.EXPIRE_QUERY_PARAM);
                long expiresAt = 0;
                if (expiresAtParam != null) expiresAt = Long.parseLong(expiresAtParam);
                
                AudioItem item = new AudioItem(
                    current.mediaId,
                    current.mediaMetadata.title.toString(),
                    current.mediaMetadata.author.toString(),
                    mediaController.getDuration() / 1000,
                    current.mediaMetadata.artworkUri.toString(),
                    src.toString(),
                    expiresAt
                );
                
                Map<String, Object> data = new HashMap<>();
                data.put("item", item);
                data.put("playing", mediaController.isPlaying());
                data.put("repeating", mediaController.getRepeatMode() == Player.REPEAT_MODE_ONE);
                
                invoke.resolveObject(data);
            } catch (Exception e) {
                fail(invoke, e);
            }
        });
    }

    @Command
    public void hasNext(final Invoke invoke) {
        activity.runOnUiThread(() -> {
            JSObject data = new JSObject();
            data.put("has_next", mediaController.hasNextMediaItem());
            invoke.resolve(data);
        });
    }

    @OptIn(markerClass = UnstableApi.class)
    @Command
    public void clearCache(final Invoke invoke) {
        PlayerCache.clear();
        invoke.resolve();
    }

    @Command
    public void stop(final Invoke invoke) {
        if (autoPlayTask != null && !autoPlayTask.isDone()) {
            autoPlayTask.cancel(true);
        }

        activity.runOnUiThread(() -> {
            mediaController.stop();
            mediaController.clearMediaItems();
            invoke.resolve();
        });
    }
}
