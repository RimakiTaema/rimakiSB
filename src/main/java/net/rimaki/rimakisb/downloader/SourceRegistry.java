package net.rimaki.rimakisb.downloader;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

public final class SourceRegistry {
    private static final Map<String, SourceInfo> sources = new LinkedHashMap<>();
    private static final Gson GSON = new Gson();

    static {
        registerBuiltIn("youtube", "YouTube", "https://www.youtube.com/", true);
        registerBuiltIn("soundcloud", "SoundCloud", "https://soundcloud.com/", true);
        registerBuiltIn("bandcamp", "Bandcamp", "https://bandcamp.com/", true);
        registerBuiltIn("vimeo", "Vimeo", "https://vimeo.com/", true);
        registerBuiltIn("direct", "Direct URL", "", true);
    }

    private static void registerBuiltIn(String id, String name, String urlPattern, boolean enabled) {
        sources.put(id, new SourceInfo(id, name, urlPattern, enabled, true));
    }

    public static List<SourceInfo> getAllSources() {
        return new ArrayList<>(sources.values());
    }

    public static List<SourceInfo> getEnabledSources() {
        List<SourceInfo> list = new ArrayList<>();
        for (SourceInfo info : sources.values()) {
            if (info.enabled) list.add(info);
        }
        return list;
    }

    public static SourceInfo getSource(String id) {
        return sources.get(id);
    }

    public static void setEnabled(String id, boolean enabled) {
        SourceInfo info = sources.get(id);
        if (info != null) {
            info.enabled = enabled;
            save();
        }
    }

    public static void addCustomSource(String id, String name, String urlPattern, String customArgs) {
        if (sources.containsKey(id)) return;
        SourceInfo source = new SourceInfo(id, name, urlPattern, true, false);
        source.customArgs = customArgs == null ? "" : customArgs;
        sources.put(id, source);
        save();
    }

    /** Registers a hosted RimakiSB provider whose manifest was verified by the caller. The host is used to recognise pasted links from this provider. */
    public static void addHostedProvider(String id, String name, String host, String providerUrl) {
        addHostedProvider(id, name, host, providerUrl, null, null, null);
    }

    /** Registers a hosted RimakiSB provider with optional authentication settings. */
    public static void addHostedProvider(String id, String name, String host, String providerUrl,
                                         String authType, String authHeader, String authToken) {
        if (sources.containsKey(id)) return;
        SourceInfo source = new SourceInfo(id, name, host, true, false);
        source.providerUrl = providerUrl;
        source.authType = normalizeAuth(authType);
        source.authHeader = authHeader == null ? "" : authHeader.trim();
        source.authToken = authToken == null ? "" : authToken.trim();
        sources.put(id, source);
        save();
    }

    /** Updates authentication settings on an existing hosted provider. */
    public static void updateHostedProviderAuth(String id, String authType, String authHeader, String authToken) {
        SourceInfo source = sources.get(id);
        if (source == null || source.builtIn) return;
        source.authType = normalizeAuth(authType);
        source.authHeader = authHeader == null ? "" : authHeader.trim();
        source.authToken = authToken == null ? "" : authToken.trim();
        save();
    }

    private static String normalizeAuth(String authType) {
        if (authType == null || authType.isBlank()) return "none";
        return authType.trim().toLowerCase(Locale.ROOT);
    }

    public static void removeCustomSource(String id) {
        SourceInfo info = sources.get(id);
        if (info != null && !info.builtIn) {
            sources.remove(id);
            save();
        }
    }

    public static void load() {
        Path configDir = FabricLoader.getInstance().getConfigDir();
        Path file = configDir.resolve("rimakisb_sources.json");
        if (!Files.exists(file)) return;
        try {
            String json = Files.readString(file);
            JsonObject obj = GSON.fromJson(json, JsonObject.class);
            for (Map.Entry<String, com.google.gson.JsonElement> entry : obj.entrySet()) {
                SourceInfo info = GSON.fromJson(entry.getValue(), SourceInfo.class);
                sources.put(entry.getKey(), info);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public static void save() {
        Path configDir = FabricLoader.getInstance().getConfigDir();
        Path file = configDir.resolve("rimakisb_sources.json");
        try {
            JsonObject obj = new JsonObject();
            for (Map.Entry<String, SourceInfo> entry : sources.entrySet()) {
                obj.add(entry.getKey(), GSON.toJsonTree(entry.getValue()));
            }
            Files.writeString(file, GSON.toJson(obj));
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    public static class SourceInfo {
        public String id;
        public String name;
        public String urlPattern;
        public boolean enabled;
        public boolean builtIn;
        public String customArgs;
        /** Verified base URL of a hosted RimakiSB sound provider (null for plain custom sources). */
        public String providerUrl;
        /** Optional provider auth mode: "none", "bearer", "api_key", or "basic". */
        public String authType;
        /** Optional custom header name (e.g. "X-API-Key" or "Authorization"). */
        public String authHeader;
        /** Optional API token, key, or user:pass credential (never logged). */
        public String authToken;

        public SourceInfo() {}

        public SourceInfo(String id, String name, String urlPattern, boolean enabled, boolean builtIn) {
            this.id = id;
            this.name = name;
            this.urlPattern = urlPattern;
            this.enabled = enabled;
            this.builtIn = builtIn;
        }

        public String getTranslationKey() {
            return "rimakisb.downloader.source." + id;
        }
    }
}
