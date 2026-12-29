package me.bill.fakePlayerPlugin.util;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/** Fetches signed player textures directly from Mojang's public profile services. */
public final class MojangSkinService {

    private static final String PROFILE_ENDPOINT = "https://api.mojang.com/users/profiles/minecraft/";
    private static final String SESSION_ENDPOINT = "https://sessionserver.mojang.com/session/minecraft/profile/";
    private static final String USER_AGENT = "FakePlayerPlugin/2.1.12";

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private MojangSkinService() {}

    /**
     * Resolves a Minecraft account name to its current signed textures property.
     * Returns {@code null} when Mojang has no account or texture for the name.
     */
    public static Lookup fetch(String playerName) throws IOException {
        String encodedName = URLEncoder.encode(playerName, StandardCharsets.UTF_8);
        HttpResponse<String> profileResponse = get(PROFILE_ENDPOINT + encodedName);
        if (isNotFound(profileResponse.statusCode())) return null;
        requireSuccess(profileResponse, "player profile");

        JsonObject profile = parseObject(profileResponse.body(), "player profile");
        String id = string(profile, "id");
        String resolvedName = string(profile, "name");
        if (id == null || id.isBlank()) return null;

        HttpResponse<String> textureResponse = get(SESSION_ENDPOINT + id + "?unsigned=false");
        if (isNotFound(textureResponse.statusCode())) return null;
        requireSuccess(textureResponse, "player skin");

        JsonObject textureProfile = parseObject(textureResponse.body(), "player skin");
        JsonArray properties = textureProfile.has("properties") && textureProfile.get("properties").isJsonArray()
                ? textureProfile.getAsJsonArray("properties")
                : null;
        if (properties == null) return null;

        for (JsonElement element : properties) {
            if (!element.isJsonObject()) continue;
            JsonObject property = element.getAsJsonObject();
            if (!"textures".equalsIgnoreCase(string(property, "name"))) continue;
            String value = string(property, "value");
            if (value == null || value.isBlank()) return null;
            return new Lookup(
                    resolvedName == null || resolvedName.isBlank() ? playerName : resolvedName,
                    value,
                    string(property, "signature"));
        }
        return null;
    }

    private static HttpResponse<String> get(String url) throws IOException {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(15))
                    .header("Accept", "application/json")
                    .header("User-Agent", USER_AGENT)
                    .GET()
                    .build();
            return HTTP.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("Mojang skin request was interrupted", interrupted);
        } catch (RuntimeException error) {
            throw new IOException("Could not connect to Mojang skin services", error);
        }
    }

    private static void requireSuccess(HttpResponse<String> response, String resource) throws IOException {
        int status = response.statusCode();
        if (status < 200 || status >= 300) {
            throw new IOException("Mojang " + resource + " request returned HTTP " + status);
        }
    }

    private static boolean isNotFound(int status) {
        return status == 204 || status == 404;
    }

    private static JsonObject parseObject(String body, String resource) throws IOException {
        try {
            JsonElement root = JsonParser.parseString(body);
            if (!root.isJsonObject()) throw new IllegalStateException("response is not an object");
            return root.getAsJsonObject();
        } catch (RuntimeException error) {
            throw new IOException("Mojang " + resource + " response was invalid", error);
        }
    }

    private static String string(JsonObject object, String key) {
        JsonElement value = object.get(key);
        return value == null || value.isJsonNull() ? null : value.getAsString();
    }

    public record Lookup(String name, String textureValue, String textureSignature) {}
}
