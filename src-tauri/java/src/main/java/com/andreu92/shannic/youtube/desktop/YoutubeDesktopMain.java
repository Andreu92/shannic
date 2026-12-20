package com.andreu92.shannic.youtube.desktop;

import com.andreu92.shannic.youtube.YoutubeApi;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.BufferedReader;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

/**
 * Desktop entry point of the YouTube plugin, run as a sidecar process by the
 * Tauri app.
 *
 * It speaks newline delimited JSON on stdin/stdout, one request per line and
 * one response per line:
 *
 *   {"id":1,"method":"search","payload":{"query":"...","only_music":true}}
 *   {"id":1,"ok":true,"result":{...}}
 *   {"id":1,"ok":false,"error":"NO_RESULTS"}
 *
 * Requests are handled one at a time, as the extractor keeps the pagination
 * state between calls. Everything that is not a response goes to stderr.
 */
public final class YoutubeDesktopMain {
    public static void main(String[] args) throws Exception {
        PrintStream out = new PrintStream(
                new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8);
        System.setOut(System.err);

        ObjectMapper mapper = new ObjectMapper();
        YoutubeApi api = new YoutubeApi();

        BufferedReader in = new BufferedReader(
                new InputStreamReader(System.in, StandardCharsets.UTF_8));

        String line;
        while ((line = in.readLine()) != null) {
            if (line.isBlank()) continue;

            JsonNode request;
            try {
                request = mapper.readTree(line);
            } catch (Exception e) {
                out.println(mapper.writeValueAsString(error(null, e)));
                continue;
            }

            JsonNode id = request.get("id");
            try {
                out.println(mapper.writeValueAsString(
                        success(mapper, id, handle(api, request))));
            } catch (Throwable e) {
                out.println(mapper.writeValueAsString(error(id, e)));
            }
        }
    }

    private static String handle(YoutubeApi api, JsonNode request) throws Exception {
        String method = request.path("method").asText();
        JsonNode payload = request.path("payload");

        switch (method) {
            case "search":
                return api.search(
                        payload.path("query").asText(),
                        payload.path("only_music").asBoolean(false));
            case "fetchNextPage":
                return api.fetchNextPage();
            case "get":
                return api.get(payload.path("id").asText());
            case "getByQuery":
                return api.getByQuery(
                        payload.path("artist").asText(),
                        payload.path("title").asText());
            default:
                throw new IllegalArgumentException("Unknown method: " + method);
        }
    }

    private static ObjectNode success(ObjectMapper mapper, JsonNode id, String result)
            throws Exception {
        ObjectNode response = mapper.createObjectNode();
        response.set("id", id);
        response.put("ok", true);
        response.set("result", mapper.readTree(result));
        return response;
    }

    private static ObjectNode error(JsonNode id, Throwable e) {
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode response = mapper.createObjectNode();
        response.set("id", id);
        response.put("ok", false);
        response.put("error", YoutubeApi.errorMessage(e));
        return response;
    }

    private YoutubeDesktopMain() {
    }
}
