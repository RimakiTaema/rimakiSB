package net.rimaki.rimakisb.downloader;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

/**
 * HTTP client and parser for RimakiSB Hosted Sound Providers (API v1 / v1.1 with optional auth).
 */
public final class ProviderClient {
    public static final String[] MANIFEST_PATHS = {"/rimakisb/manifest.json", "/.well-known/rimakisb", "/rimakisb.json"};
    public static final String[] CATALOG_PATHS = {"/rimakisb/sounds.json", "/rimakisb/catalog.json", "/rimakisb/sounds"};

    private static final HttpClient HTTP = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(3))
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build();

    private ProviderClient() {}

    public enum AuthType {
        NONE("none", "None", ""),
        BEARER("bearer", "Bearer", "Authorization"),
        API_KEY("api_key", "API Key", "X-API-Key"),
        BASIC("basic", "Basic", "Authorization");

        public final String wireName;
        public final String displayName;
        public final String defaultHeader;

        AuthType(String wireName, String displayName, String defaultHeader) {
            this.wireName = wireName;
            this.displayName = displayName;
            this.defaultHeader = defaultHeader;
        }

        public static AuthType fromString(String value) {
            if (value == null || value.isBlank()) return NONE;
            String normalized = value.trim().toLowerCase(Locale.ROOT);
            return switch (normalized) {
                case "bearer", "token", "oauth" -> BEARER;
                case "api_key", "apikey", "api-key", "header", "x-api-key" -> API_KEY;
                case "basic" -> BASIC;
                default -> NONE;
            };
        }

        public AuthType next() {
            AuthType[] values = values();
            return values[(ordinal() + 1) % values.length];
        }
    }

    public record ProviderAuth(AuthType type, String headerName, String token) {
        public static final ProviderAuth NONE = new ProviderAuth(AuthType.NONE, "", "");

        public boolean isConfigured() {
            return type != null && type != AuthType.NONE && token != null && !token.isBlank();
        }

        public String effectiveHeaderName() {
            if (headerName != null && !headerName.isBlank()) return sanitizeHeaderComponent(headerName);
            return type == null ? "" : type.defaultHeader;
        }

        public String effectiveHeaderValue() {
            if (!isConfigured()) return "";
            String clean = sanitizeHeaderComponent(token);
            return switch (type) {
                case BEARER -> clean.regionMatches(true, 0, "Bearer ", 0, 7) ? clean : "Bearer " + clean;
                case BASIC -> {
                    if (clean.regionMatches(true, 0, "Basic ", 0, 6)) yield clean;
                    if (clean.contains(":")) {
                        yield "Basic " + Base64.getEncoder().encodeToString(clean.getBytes(StandardCharsets.UTF_8));
                    }
                    yield "Basic " + clean;
                }
                case API_KEY -> clean;
                case NONE -> "";
            };
        }
    }

    public record ParsedProvider(String baseUrl, String host) {}

    public enum ProbeStatus { OK, AUTH_REQUIRED, AUTH_FAILED, NOT_PROVIDER, UNREACHABLE }

    public record ProbeResult(ProbeStatus status, String name, AuthType authType, String authHeader, String message) {
        public boolean ok() { return status == ProbeStatus.OK; }
    }

    public record CatalogItem(String title, String uploader, double duration, String url, String thumbnail) {}

    public static final class AuthException extends RuntimeException {
        public AuthException(String message) { super(message); }
    }

    public static ProviderAuth authFromSource(SourceRegistry.SourceInfo source) {
        if (source == null) return ProviderAuth.NONE;
        AuthType type = AuthType.fromString(source.authType);
        if (type == AuthType.NONE && source.authToken != null && !source.authToken.isBlank()) {
            type = AuthType.BEARER;
        }
        return new ProviderAuth(type, source.authHeader == null ? "" : source.authHeader, source.authToken == null ? "" : source.authToken);
    }

    /** Returns matching provider auth only when the target URL shares the provider's scheme/host/port. */
    public static ProviderAuth findAuthForUrl(String targetUrl) {
        if (targetUrl == null || targetUrl.isBlank()) return null;
        for (SourceRegistry.SourceInfo s : SourceRegistry.getEnabledSources()) {
            if (s.builtIn || s.providerUrl == null || s.providerUrl.isBlank()) continue;
            ProviderAuth auth = authFromSource(s);
            if (auth.isConfigured() && originMatches(s.providerUrl, targetUrl)) {
                return auth;
            }
        }
        return null;
    }

    public static ParsedProvider parseProviderUrl(String raw) {
        if (raw == null) return null;
        String candidate = raw.trim();
        if (candidate.isBlank() || candidate.contains(" ") || candidate.contains("\t")) return null;
        if (!candidate.contains("://")) candidate = "https://" + candidate;
        try {
            URI uri = new URI(candidate);
            String scheme = uri.getScheme(), host = uri.getHost();
            if (host == null || scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) return null;
            String path = uri.getRawPath() == null ? "" : uri.getRawPath();
            while (path.endsWith("/")) path = path.substring(0, path.length() - 1);
            String base = scheme.toLowerCase(Locale.ROOT) + "://" + uri.getAuthority() + path;
            return new ParsedProvider(base, host.toLowerCase(Locale.ROOT));
        } catch (Exception e) {
            return null;
        }
    }

    public static boolean originMatches(String baseUrl, String targetUrl) {
        try {
            URI a = URI.create(baseUrl);
            URI b = URI.create(targetUrl);
            if (a.getScheme() == null || b.getScheme() == null || a.getHost() == null || b.getHost() == null) return false;
            return a.getScheme().equalsIgnoreCase(b.getScheme())
                && a.getHost().equalsIgnoreCase(b.getHost())
                && effectivePort(a) == effectivePort(b);
        } catch (Exception e) {
            return false;
        }
    }

    private static int effectivePort(URI uri) {
        if (uri.getPort() > 0) return uri.getPort();
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    public static ProbeResult probeProvider(String baseUrl, ProviderAuth auth) {
        ProviderAuth safeAuth = auth == null ? ProviderAuth.NONE : auth;
        boolean reached = false;
        boolean sawAuthChallenge = false;
        AuthType discoveredType = AuthType.NONE;
        String discoveredHeader = "";
        String hint = "";

        for (String path : MANIFEST_PATHS) {
            try {
                URI target = URI.create(baseUrl + path);
                HttpRequest.Builder req = HttpRequest.newBuilder(target)
                    .timeout(Duration.ofSeconds(4))
                    .header("Accept", "application/json")
                    .header("User-Agent", "RimakiSB/1.1 (provider check)")
                    .GET();
                applyAuthHeader(req, baseUrl, target, safeAuth);
                HttpResponse<String> response = HTTP.send(req.build(), HttpResponse.BodyHandlers.ofString());
                reached = true;
                int code = response.statusCode();
                if (code == 401 || code == 403) {
                    sawAuthChallenge = true;
                    ManifestAuth challenge = parseAuthChallenge(response);
                    if (challenge.type != AuthType.NONE) discoveredType = challenge.type;
                    if (!challenge.header.isBlank()) discoveredHeader = challenge.header;
                    if (!challenge.hint.isBlank()) hint = challenge.hint;
                    continue;
                }
                if (code == 200) {
                    ManifestInfo manifest = parseManifest(response.body());
                    if (manifest != null) {
                        AuthType effectiveType = safeAuth.isConfigured() ? safeAuth.type() : manifest.authType;
                        String effectiveHeader = !safeAuth.effectiveHeaderName().isBlank() ? safeAuth.effectiveHeaderName() : manifest.authHeader;
                        if (manifest.authRequired && !safeAuth.isConfigured()) {
                            String msg = !manifest.authHint.isBlank()
                                ? manifest.authHint
                                : "Authentication required — enter token/API key and click Add source.";
                            return new ProbeResult(
                                ProbeStatus.AUTH_REQUIRED,
                                manifest.name,
                                manifest.authType == AuthType.NONE ? AuthType.BEARER : manifest.authType,
                                manifest.authHeader,
                                msg
                            );
                        }
                        if (manifest.authRequired || safeAuth.isConfigured()) {
                            int catalogAuth = verifyCatalogAuth(baseUrl, safeAuth);
                            if (catalogAuth == 401 || catalogAuth == 403) {
                                return new ProbeResult(
                                    safeAuth.isConfigured() ? ProbeStatus.AUTH_FAILED : ProbeStatus.AUTH_REQUIRED,
                                    manifest.name,
                                    effectiveType == AuthType.NONE ? AuthType.BEARER : effectiveType,
                                    effectiveHeader,
                                    safeAuth.isConfigured()
                                        ? "Authentication failed (" + catalogAuth + ") — check your token or API key."
                                        : (!manifest.authHint.isBlank() ? manifest.authHint : "Authentication required for this provider.")
                                );
                            }
                        }
                        return new ProbeResult(ProbeStatus.OK, manifest.name, effectiveType, effectiveHeader, "");
                    }
                }
            } catch (Exception ignored) {}
        }
        if (sawAuthChallenge) {
            AuthType suggested = discoveredType == AuthType.NONE ? AuthType.BEARER : discoveredType;
            if (safeAuth.isConfigured()) {
                return new ProbeResult(ProbeStatus.AUTH_FAILED, null, suggested, discoveredHeader,
                    "Authentication failed (401/403) — check your token or API key.");
            }
            String msg = !hint.isBlank() ? hint : "Authentication required — enter token/API key and click Add source.";
            return new ProbeResult(ProbeStatus.AUTH_REQUIRED, null, suggested, discoveredHeader, msg);
        }
        return reached
            ? new ProbeResult(ProbeStatus.NOT_PROVIDER, null, AuthType.NONE, "", "Not a RimakiSB sound provider — no RimakiSB manifest found at that URL.")
            : new ProbeResult(ProbeStatus.UNREACHABLE, null, AuthType.NONE, "", "Couldn't reach that host — check the URL and your connection.");
    }

    private static int verifyCatalogAuth(String baseUrl, ProviderAuth auth) {
        for (String path : CATALOG_PATHS) {
            try {
                URI target = URI.create(baseUrl + path);
                HttpRequest.Builder req = HttpRequest.newBuilder(target)
                    .timeout(Duration.ofSeconds(4))
                    .header("Accept", "application/json")
                    .header("User-Agent", "RimakiSB/1.1 (provider check)")
                    .GET();
                applyAuthHeader(req, baseUrl, target, auth);
                HttpResponse<Void> response = HTTP.send(req.build(), HttpResponse.BodyHandlers.discarding());
                int code = response.statusCode();
                if (code == 200 || code == 401 || code == 403) return code;
            } catch (Exception ignored) {}
        }
        return 0;
    }

    /** Fetches and parses a hosted RimakiSB provider catalog. Throws AuthException on 401/403. */
    public static List<CatalogItem> fetchCatalog(String baseUrl, ProviderAuth auth) {
        boolean sawAuthFailure = false;
        for (String path : CATALOG_PATHS) {
            try {
                URI target = URI.create(baseUrl + path);
                HttpRequest.Builder req = HttpRequest.newBuilder(target)
                    .timeout(Duration.ofSeconds(6))
                    .header("Accept", "application/json")
                    .header("User-Agent", "RimakiSB/1.1 (provider catalog)")
                    .GET();
                applyAuthHeader(req, baseUrl, target, auth);
                HttpResponse<String> response = HTTP.send(req.build(), HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() == 401 || response.statusCode() == 403) {
                    sawAuthFailure = true;
                    continue;
                }
                if (response.statusCode() == 200) {
                    List<CatalogItem> sounds = parseCatalog(response.body(), baseUrl);
                    if (sounds != null) return sounds;
                }
            } catch (Exception ignored) {}
        }
        if (sawAuthFailure) {
            throw new AuthException("Authentication failed for provider at " + baseUrl);
        }
        throw new IllegalStateException("Provider catalog not found at " + baseUrl);
    }

    /** Parses a provider catalog ({"sounds":[...]}, {"results":[...]}, or a bare array). */
    public static List<CatalogItem> parseCatalog(String body, String baseUrl) {
        try {
            JsonElement root = JsonParser.parseString(body);
            JsonArray array = null;
            if (root.isJsonArray()) array = root.getAsJsonArray();
            else if (root.isJsonObject()) {
                JsonObject obj = root.getAsJsonObject();
                if (obj.has("sounds") && obj.get("sounds").isJsonArray()) array = obj.getAsJsonArray("sounds");
                else if (obj.has("results") && obj.get("results").isJsonArray()) array = obj.getAsJsonArray("results");
            }
            if (array == null) return null;
            List<CatalogItem> sounds = new ArrayList<>();
            for (JsonElement el : array) {
                if (!el.isJsonObject()) continue;
                JsonObject o = el.getAsJsonObject();
                String title = jsonString(o, "title", "name");
                String soundUrl = jsonString(o, "url", "direct", "link", "file", "download");
                if (title.isBlank() || soundUrl.isBlank()) continue;
                try {
                    URI resolved = new URI(baseUrl).resolve(soundUrl.trim());
                    String scheme = resolved.getScheme();
                    if (!resolved.isAbsolute() || resolved.getHost() == null || scheme == null
                        || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) continue;
                    soundUrl = resolved.toString();
                } catch (Exception ignored) { continue; }
                String uploader = jsonString(o, "uploader", "author", "artist", "channel");
                String thumb = jsonString(o, "thumbnail", "thumb", "image");
                sounds.add(new CatalogItem(title, uploader, jsonDuration(o), soundUrl, thumb.isBlank() ? null : thumb));
            }
            return sounds;
        } catch (Exception e) {
            return null;
        }
    }

    public static ManifestInfo parseManifest(String body) {
        try {
            JsonObject obj = JsonParser.parseString(body).getAsJsonObject();
            boolean marker = (obj.has("rimakisb") && obj.get("rimakisb").isJsonPrimitive()
                    && obj.getAsJsonPrimitive("rimakisb").isBoolean() && obj.getAsJsonPrimitive("rimakisb").getAsBoolean())
                || stringField(obj, "provider").equalsIgnoreCase("rimakisb")
                || stringField(obj, "type").equalsIgnoreCase("rimakisb-sound-provider")
                || stringField(obj, "app").equalsIgnoreCase("rimakisb");
            if (!marker) return null;
            String name = stringField(obj, "name").trim();
            if (name.length() > 48) name = name.substring(0, 48);

            boolean authRequired = false;
            AuthType authType = AuthType.NONE;
            String authHeader = "";
            String authHint = "";
            if (obj.has("auth") && obj.get("auth").isJsonObject()) {
                JsonObject authObj = obj.getAsJsonObject("auth");
                authRequired = authObj.has("required") && authObj.get("required").isJsonPrimitive()
                    && authObj.getAsJsonPrimitive("required").isBoolean() && authObj.getAsJsonPrimitive("required").getAsBoolean();
                authType = AuthType.fromString(stringField(authObj, "type"));
                if (authRequired && authType == AuthType.NONE) authType = AuthType.BEARER;
                authHeader = stringField(authObj, "header").trim();
                authHint = stringField(authObj, "hint").trim();
            }
            return new ManifestInfo(name, authRequired, authType, authHeader, authHint);
        } catch (Exception e) {
            return null;
        }
    }

    public record ManifestInfo(String name, boolean authRequired, AuthType authType, String authHeader, String authHint) {}

    private record ManifestAuth(AuthType type, String header, String hint) {}

    private static ManifestAuth parseAuthChallenge(HttpResponse<String> response) {
        AuthType type = AuthType.NONE;
        String header = "";
        String hint = "";
        String www = response.headers().firstValue("WWW-Authenticate").orElse("");
        if (!www.isBlank()) {
            String lower = www.toLowerCase(Locale.ROOT);
            if (lower.startsWith("bearer")) type = AuthType.BEARER;
            else if (lower.startsWith("basic")) type = AuthType.BASIC;
        }
        try {
            JsonObject obj = JsonParser.parseString(response.body()).getAsJsonObject();
            if (obj.has("auth") && obj.get("auth").isJsonObject()) {
                JsonObject authObj = obj.getAsJsonObject("auth");
                AuthType parsed = AuthType.fromString(stringField(authObj, "type"));
                if (parsed != AuthType.NONE) type = parsed;
                header = stringField(authObj, "header").trim();
                hint = stringField(authObj, "hint").trim();
            } else {
                hint = stringField(obj, "error").trim();
            }
        } catch (Exception ignored) {}
        return new ManifestAuth(type, header, hint);
    }

    private static void applyAuthHeader(HttpRequest.Builder req, String baseUrl, URI target, ProviderAuth auth) {
        if (auth == null || !auth.isConfigured()) return;
        if (!originMatches(baseUrl, target.toString())) return;
        String name = auth.effectiveHeaderName();
        String value = auth.effectiveHeaderValue();
        if (!name.isBlank() && !value.isBlank()) {
            req.header(name, value);
        }
    }

    private static String sanitizeHeaderComponent(String s) {
        return s == null ? "" : s.replace("\r", "").replace("\n", "").trim();
    }

    private static String stringField(JsonObject obj, String key) {
        return obj.has(key) && obj.get(key).isJsonPrimitive() && obj.getAsJsonPrimitive(key).isString()
            ? obj.getAsJsonPrimitive(key).getAsString() : "";
    }

    private static String jsonString(JsonObject o, String... keys) {
        for (String key : keys) {
            if (o.has(key) && o.get(key).isJsonPrimitive() && o.getAsJsonPrimitive(key).isString()) {
                String v = o.getAsJsonPrimitive(key).getAsString().trim();
                if (!v.isBlank()) return v;
            }
        }
        return "";
    }

    private static double jsonDuration(JsonObject o) {
        if (!o.has("duration")) return 0;
        try {
            JsonElement v = o.get("duration");
            if (v.isJsonPrimitive() && v.getAsJsonPrimitive().isNumber()) return v.getAsDouble();
            if (v.isJsonPrimitive() && v.getAsJsonPrimitive().isString()) {
                String s = v.getAsString().trim();
                try { return Double.parseDouble(s); } catch (NumberFormatException ignored) {}
                double total = 0;
                for (String part : s.split(":")) total = total * 60 + Double.parseDouble(part);
                return total;
            }
        } catch (Exception ignored) {}
        return 0;
    }
}
