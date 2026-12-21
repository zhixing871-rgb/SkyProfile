package com.skyprofile.data;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;

final class Http {
    /** 不跟随跳转到别的协议；key 只会带给 api.hypixel.net（见 Api） */
    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build();

    private Http() {}

    record Result(int status, String body) {
        boolean ok() { return status / 100 == 2; }

        JsonObject json() { return JsonParser.parseString(body).getAsJsonObject(); }
    }

    static CompletableFuture<Result> get(String url, String hypixelKey) {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(30))
                .header("User-Agent", "SkyProfileMod/1.0")
                .header("Accept", "application/json").GET();
        if (hypixelKey != null) b.header("API-Key", hypixelKey);
        return CLIENT.sendAsync(b.build(), HttpResponse.BodyHandlers.ofString())
                .thenApply(r -> new Result(r.statusCode(), r.body()));
    }
}
