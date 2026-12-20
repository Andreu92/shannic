package com.andreu92.shannic.youtube;

import com.andreu92.shannic.Constants;
import com.andreu92.shannic.models.SearchResponse;

import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.search.SearchExtractor;

import java.io.IOException;

/**
 * Platform independent entry point for the YouTube plugin.
 *
 * Every method returns the JSON representation of the model, so the Android
 * plugin and the desktop sidecar only have to forward the payload and the
 * errors to their own transport.
 */
public final class YoutubeApi {
    public static final String NO_RESULTS = "NO_RESULTS";

    private final YoutubeService youtubeService = YoutubeService.getInstance();

    public static final class NoResultsException extends Exception {
        public NoResultsException() {
            super(NO_RESULTS);
        }
    }

    public String search(String query, boolean onlyMusic) throws Exception {
        SearchResponse response = onlyMusic
                ? youtubeService.searchMusic(query)
                : youtubeService.search(query);

        if (response.items.isEmpty()) {
            throw new NoResultsException();
        }
        return toJson(response);
    }

    public String fetchNextPage() throws Exception {
        return toJson(youtubeService.fetchNextPage());
    }

    public String get(String id) {
        return toJson(youtubeService.get(id));
    }

    public String getByQuery(String artist, String title) throws ExtractionException, IOException {
        return toJson(youtubeService.getByQuery(artist, title));
    }

    /**
     * Message used to reject an invocation, shared so both platforms report
     * errors the same way.
     */
    public static String errorMessage(Throwable e) {
        if (e instanceof SearchExtractor.NothingFoundException) {
            return NO_RESULTS;
        }
        String message = e.getMessage();
        return message != null ? message : e.getClass().getSimpleName();
    }

    private static String toJson(Object model) {
        try {
            return Constants.mapper.writeValueAsString(model);
        } catch (Exception e) {
            throw new IllegalStateException(errorMessage(e), e);
        }
    }
}
