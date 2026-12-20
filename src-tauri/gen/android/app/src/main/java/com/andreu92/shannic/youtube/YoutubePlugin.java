package com.andreu92.shannic.youtube;

import android.app.Activity;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import app.tauri.annotation.Command;
import app.tauri.annotation.TauriPlugin;
import app.tauri.plugin.Invoke;
import app.tauri.plugin.JSObject;
import app.tauri.plugin.Plugin;

@TauriPlugin
public class YoutubePlugin extends Plugin {
    private final YoutubeApi youtubeApi = new YoutubeApi();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    public YoutubePlugin(Activity activity) {
        super(activity);
    }

    public static class SearchArgs {
        public String query;
        public Boolean only_music;
    }

    public static class GetArgs {
        public String id;
    }

    public static class GetByQueryArgs {
        public String artist;
        public String title;
    }

    private void run(Invoke invoke, ThrowingSupplier action) {
        executor.execute(() -> {
            try {
                respond(invoke, action.get());
            } catch (Exception e) {
                invoke.reject(YoutubeApi.errorMessage(e));
            }
        });
    }

    private void respond(Invoke invoke, String json) throws Exception {
        invoke.resolve(new JSObject(json));
    }

    @Command
    public void search(final Invoke invoke) {
        run(invoke, () -> {
            SearchArgs args = invoke.parseArgs(SearchArgs.class);
            return youtubeApi.search(args.query, Boolean.TRUE.equals(args.only_music));
        });
    }

    @Command
    public void fetchNextPage(final Invoke invoke) {
        run(invoke, youtubeApi::fetchNextPage);
    }

    @Command
    public void get(final Invoke invoke) {
        run(invoke, () -> {
            GetArgs args = invoke.parseArgs(GetArgs.class);
            return youtubeApi.get(args.id);
        });
    }

    @Command
    public void getByQuery(final Invoke invoke) {
        run(invoke, () -> {
            GetByQueryArgs args = invoke.parseArgs(GetByQueryArgs.class);
            return youtubeApi.getByQuery(args.artist, args.title);
        });
    }

    private interface ThrowingSupplier {
        String get() throws Exception;
    }
}
