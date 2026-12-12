package net.rimaki.rimakisb.downloader;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ProviderClientTest {
    @Test
    void parsesAuthManifestAndFormatsAuthHeaders() {
        String json = """
            {
              "rimakisb": true,
              "name": "Studio Vault",
              "version": "1.1",
              "auth": {
                "required": true,
                "type": "bearer",
                "header": "Authorization",
                "hint": "Use studio token"
              }
            }
            """;
        ProviderClient.ManifestInfo info = ProviderClient.parseManifest(json);
        assertNotNull(info);
        assertEquals("Studio Vault", info.name());
        assertTrue(info.authRequired());
        assertEquals(ProviderClient.AuthType.BEARER, info.authType());
        assertEquals("Authorization", info.authHeader());
        assertEquals("Use studio token", info.authHint());

        ProviderClient.ProviderAuth bearer = new ProviderClient.ProviderAuth(ProviderClient.AuthType.BEARER, "", "secret123");
        assertEquals("Authorization", bearer.effectiveHeaderName());
        assertEquals("Bearer secret123", bearer.effectiveHeaderValue());

        ProviderClient.ProviderAuth apiKey = new ProviderClient.ProviderAuth(ProviderClient.AuthType.API_KEY, "X-Custom-Key", "k_99");
        assertEquals("X-Custom-Key", apiKey.effectiveHeaderName());
        assertEquals("k_99", apiKey.effectiveHeaderValue());

        ProviderClient.ProviderAuth basic = new ProviderClient.ProviderAuth(ProviderClient.AuthType.BASIC, "", "alice:pass");
        assertEquals("Basic YWxpY2U6cGFzcw==", basic.effectiveHeaderValue());
    }

    @Test
    void originMatchingPreventsCredentialLeakage() {
        assertTrue(ProviderClient.originMatches("https://sounds.example.com/sub", "https://sounds.example.com:443/files/a.mp3"));
        assertFalse(ProviderClient.originMatches("https://sounds.example.com", "https://other.example.com/files/a.mp3"));
        assertFalse(ProviderClient.originMatches("https://sounds.example.com:8443", "https://sounds.example.com/files/a.mp3"));
        assertFalse(ProviderClient.originMatches("http://sounds.example.com", "https://sounds.example.com/files/a.mp3"));
    }

    @Test
    void probesAndFetchesAuthenticatedProviderCatalogOverHttp() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = server.getAddress().getPort();
        String baseUrl = "http://127.0.0.1:" + port;

        server.createContext("/rimakisb/manifest.json", exchange -> {
            byte[] body = """
                {
                  "rimakisb": true,
                  "name": "Auth Test Provider",
                  "version": "1.1",
                  "auth": {
                    "required": true,
                    "type": "bearer",
                    "header": "Authorization",
                    "hint": "Provide dev token"
                  }
                }
                """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });

        server.createContext("/rimakisb/sounds.json", exchange -> {
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            if (!"Bearer dev-token".equals(auth)) {
                byte[] err = "{\"error\":\"Unauthorized\"}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(401, err.length);
                exchange.getResponseBody().write(err);
                exchange.close();
                return;
            }
            byte[] body = """
                {
                  "sounds": [
                    { "title": "Airhorn", "uploader": "Tester", "duration": "0:03", "url": "/files/airhorn.wav" }
                  ]
                }
                """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });

        server.start();
        try {
            ProviderClient.ProbeResult missing = ProviderClient.probeProvider(baseUrl, ProviderClient.ProviderAuth.NONE);
            assertEquals(ProviderClient.ProbeStatus.AUTH_REQUIRED, missing.status());
            assertEquals(ProviderClient.AuthType.BEARER, missing.authType());

            ProviderClient.ProbeResult wrong = ProviderClient.probeProvider(
                baseUrl, new ProviderClient.ProviderAuth(ProviderClient.AuthType.BEARER, "Authorization", "bad"));
            assertEquals(ProviderClient.ProbeStatus.AUTH_FAILED, wrong.status());

            ProviderClient.ProviderAuth valid = new ProviderClient.ProviderAuth(ProviderClient.AuthType.BEARER, "Authorization", "dev-token");
            ProviderClient.ProbeResult ok = ProviderClient.probeProvider(baseUrl, valid);
            assertEquals(ProviderClient.ProbeStatus.OK, ok.status());
            assertEquals("Auth Test Provider", ok.name());

            List<ProviderClient.CatalogItem> items = ProviderClient.fetchCatalog(baseUrl, valid);
            assertEquals(1, items.size());
            assertEquals("Airhorn", items.get(0).title());
            assertEquals(3.0, items.get(0).duration());
            assertEquals(baseUrl + "/files/airhorn.wav", items.get(0).url());

            assertThrows(ProviderClient.AuthException.class,
                () -> ProviderClient.fetchCatalog(baseUrl, new ProviderClient.ProviderAuth(ProviderClient.AuthType.BEARER, "Authorization", "bad")));
        } finally {
            server.stop(0);
        }
    }
}
