package com.CharunCore.server.network;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

public final class MojangProfileService {

    public record ProfileProperty(String name, String value, String signature) {}

    public record ResolvedProfile(java.util.UUID uuid, String name, List<ProfileProperty> properties) {}

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    private static final Map<String, CacheEntry> CACHE = new ConcurrentHashMap<>();
    private static final Map<String, ResolvedProfile> LAST_KNOWN = new ConcurrentHashMap<>();
    private static final long CACHE_TTL_MS = 10 * 60 * 1000L;
    private static final long NEGATIVE_CACHE_TTL_MS = 10_000L;
    private static final java.io.File USERCACHE_FILE = new java.io.File("world/usercache.json");

    private record CacheEntry(long fetchedAt, Optional<ResolvedProfile> profile) {}

    static {
        loadUserCache();
    }

    private MojangProfileService() {}

    /** 返回最近一次成功解析的正版档案(内存 + world/usercache.json 持久化兜底, 防止 API 超时回退离线 UUID)。 */
    public static Optional<ResolvedProfile> cachedProfile(String name) {
        if (name == null || name.isEmpty()) return Optional.empty();
        return Optional.ofNullable(LAST_KNOWN.get(name.toLowerCase()));
    }

    public static CompletableFuture<Optional<ResolvedProfile>> lookup(String name) {
        if (name == null || name.isEmpty() || name.length() > 16) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        String key = name.toLowerCase();
        CacheEntry cached = CACHE.get(key);
        if (cached != null) {
            long ttl = cached.profile().isPresent() ? CACHE_TTL_MS : NEGATIVE_CACHE_TTL_MS;
            if (System.currentTimeMillis() - cached.fetchedAt() < ttl) {
                return CompletableFuture.completedFuture(cached.profile());
            }
        }
        return httpGet("https://api.mojang.com/users/profiles/minecraft/" + name)
                .orTimeout(6, java.util.concurrent.TimeUnit.SECONDS)
                .thenCompose(opt -> {
                    if (opt.isEmpty() || opt.get().isBlank()) {
                        return CompletableFuture.completedFuture(Optional.<ResolvedProfile>empty());
                    }
                    try {
                        com.google.gson.JsonObject obj = com.google.gson.JsonParser.parseString(opt.get()).getAsJsonObject();
                        String id = obj.get("id").getAsString();
                        String resolvedName = obj.has("name") ? obj.get("name").getAsString() : name;
                        java.util.UUID uuid = parseUndashed(id);
                        return fetchTextures(uuid).thenApply(props ->
                                Optional.of(new ResolvedProfile(uuid, resolvedName, props)));
                    } catch (Exception e) {
                        return CompletableFuture.completedFuture(Optional.<ResolvedProfile>empty());
                    }
                })
                .thenApply(profile -> {
                    if (profile.isPresent()) {
                        ResolvedProfile rp = profile.get();
                        CACHE.put(key, new CacheEntry(System.currentTimeMillis(), profile));
                        LAST_KNOWN.put(key, rp);
                        saveUserCache();
                        return profile;
                    }
                    // API 失败/限流时绝不用空结果覆盖已知正版 UUID; 短缓存空结果并回退 LAST_KNOWN
                    ResolvedProfile fallback = LAST_KNOWN.get(key);
                    if (fallback != null) {
                        return Optional.of(fallback);
                    }
                    CACHE.put(key, new CacheEntry(System.currentTimeMillis(), Optional.empty()));
                    return Optional.<ResolvedProfile>empty();
                })
                .exceptionally(t -> Optional.ofNullable(LAST_KNOWN.get(key)));
    }

    private static synchronized void loadUserCache() {
        try {
            if (!USERCACHE_FILE.isFile()) return;
            String raw = java.nio.file.Files.readString(USERCACHE_FILE.toPath(), java.nio.charset.StandardCharsets.UTF_8);
            com.google.gson.JsonArray arr = com.google.gson.JsonParser.parseString(raw).getAsJsonArray();
            for (com.google.gson.JsonElement el : arr) {
                if (!el.isJsonObject()) continue;
                com.google.gson.JsonObject o = el.getAsJsonObject();
                String name = o.has("name") ? o.get("name").getAsString() : null;
                String uuidStr = o.has("uuid") ? o.get("uuid").getAsString() : null;
                if (name == null || uuidStr == null) continue;
                java.util.UUID uuid = java.util.UUID.fromString(uuidStr);
                List<ProfileProperty> props = new java.util.ArrayList<>();
                if (o.has("properties") && o.get("properties").isJsonArray()) {
                    for (com.google.gson.JsonElement pel : o.getAsJsonArray("properties")) {
                        com.google.gson.JsonObject po = pel.getAsJsonObject();
                        props.add(new ProfileProperty(
                            po.get("name").getAsString(),
                            po.get("value").getAsString(),
                            po.has("signature") && !po.get("signature").isJsonNull()
                                ? po.get("signature").getAsString() : null));
                    }
                }
                LAST_KNOWN.put(name.toLowerCase(), new ResolvedProfile(uuid, name, props));
            }
        } catch (Exception ignored) {}
    }

    private static synchronized void saveUserCache() {
        try {
            java.io.File parent = USERCACHE_FILE.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            com.google.gson.JsonArray arr = new com.google.gson.JsonArray();
            for (ResolvedProfile rp : LAST_KNOWN.values()) {
                com.google.gson.JsonObject o = new com.google.gson.JsonObject();
                o.addProperty("name", rp.name());
                o.addProperty("uuid", rp.uuid().toString());
                com.google.gson.JsonArray parr = new com.google.gson.JsonArray();
                if (rp.properties() != null) {
                    for (ProfileProperty pp : rp.properties()) {
                        com.google.gson.JsonObject po = new com.google.gson.JsonObject();
                        po.addProperty("name", pp.name());
                        po.addProperty("value", pp.value());
                        if (pp.signature() != null) po.addProperty("signature", pp.signature());
                        parr.add(po);
                    }
                }
                o.add("properties", parr);
                arr.add(o);
            }
            java.nio.file.Files.writeString(USERCACHE_FILE.toPath(),
                new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(arr),
                java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception ignored) {}
    }

    public static CompletableFuture<List<ProfileProperty>> fetchTextures(java.util.UUID uuid) {
        String dashed = uuid.toString().replace("-", "");
        return httpGet("https://sessionserver.mojang.com/session/minecraft/profile/" + dashed + "?unsigned=false")
                .thenApply(opt -> {
                    List<ProfileProperty> empty = List.of();
                    if (opt.isEmpty() || opt.get().isBlank()) return empty;
                    try {
                        com.google.gson.JsonObject obj = com.google.gson.JsonParser.parseString(opt.get()).getAsJsonObject();
                        if (!obj.has("properties")) return empty;
                        com.google.gson.JsonArray arr = obj.getAsJsonArray("properties");
                        List<ProfileProperty> props = new java.util.ArrayList<>();
                        for (com.google.gson.JsonElement el : arr) {
                            com.google.gson.JsonObject p = el.getAsJsonObject();
                            String pname = p.get("name").getAsString();
                            String pvalue = p.get("value").getAsString();
                            String psig = p.has("signature") ? p.get("signature").getAsString() : null;
                            props.add(new ProfileProperty(pname, pvalue, psig));
                        }
                        return props;
                    } catch (Exception e) {
                        return empty;
                    }
                })
                .exceptionally(t -> List.of());
    }

    public static CompletableFuture<Optional<ResolvedProfile>> hasJoined(String username, String serverHash) {
        String url = "https://sessionserver.mojang.com/session/minecraft/hasJoined?username="
                + urlEncode(username) + "&serverId=" + urlEncode(serverHash);
        return httpGet(url)
                .orTimeout(6, java.util.concurrent.TimeUnit.SECONDS)
                .thenApply(opt -> {
            if (opt.isEmpty() || opt.get().isBlank()) return Optional.<ResolvedProfile>empty();
            try {
                com.google.gson.JsonObject obj = com.google.gson.JsonParser.parseString(opt.get()).getAsJsonObject();
                java.util.UUID uuid = parseUndashed(obj.get("id").getAsString());
                String name = obj.get("name").getAsString();
                List<ProfileProperty> props = new java.util.ArrayList<>();
                if (obj.has("properties")) {
                    for (com.google.gson.JsonElement el : obj.getAsJsonArray("properties")) {
                        com.google.gson.JsonObject p = el.getAsJsonObject();
                        props.add(new ProfileProperty(
                                p.get("name").getAsString(),
                                p.get("value").getAsString(),
                                p.has("signature") ? p.get("signature").getAsString() : null));
                    }
                }
                return Optional.of(new ResolvedProfile(uuid, name, props));
            } catch (Exception e) {
                return Optional.<ResolvedProfile>empty();
            }
        });
    }

    private static CompletableFuture<Optional<String>> httpGet(String url) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(8))
                .header("User-Agent", "CharunCoreServer/1.21.11")
                .GET()
                .build();
        return HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .thenApply(resp -> resp.statusCode() == 200 ? Optional.of(resp.body()) : Optional.<String>empty());
    }

    private static java.util.UUID parseUndashed(String id) {
        return java.util.UUID.fromString(id.substring(0, 8) + "-" + id.substring(8, 12) + "-" + id.substring(12, 16)
                + "-" + id.substring(16, 20) + "-" + id.substring(20, 32));
    }

    private static String urlEncode(String s) {
        return java.net.URLEncoder.encode(s, java.nio.charset.StandardCharsets.UTF_8);
    }
}
