package com.basalam;

import com.basalam.basalam.BasalamAuthCheck;
import com.basalam.config.AppConfig;
import com.basalam.support.TestData;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BasalamAuthCheckTest {
    private static final String ACCESS = "fake-check-access-token-not-real";
    private static final String REFRESH = "fake-check-refresh-token-not-real";

    private HttpServer server;
    private final List<String> paths = Collections.synchronizedList(new ArrayList<>());
    private final List<String> authHeaders = Collections.synchronizedList(new ArrayList<>());
    private final List<String> withOutVendorHeaders = Collections.synchronizedList(new ArrayList<>());
    private final AtomicInteger hits = new AtomicInteger();
    private volatile int status = 200;
    private volatile String responseBody = "{\"id\":4242,\"name\":\"نام حساس\",\"mobile\":\"09120000000\","
            + "\"email\":\"secret-profile@example.test\"}";

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/", exchange -> {
            hits.incrementAndGet();
            paths.add(exchange.getRequestURI().getPath());
            authHeaders.add(exchange.getRequestHeaders().getFirst("Authorization"));
            withOutVendorHeaders.add(exchange.getRequestHeaders().getFirst("with-out-vendor"));
            try (InputStream ignored = exchange.getRequestBody()) {
                // Consume the request body; GET /v1/users/me must not send one.
            }
            byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    private AppConfig config(String token) {
        return TestData.config()
                .basalamBaseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                .basalamToken(token)
                .basalamRefreshToken(REFRESH)
                .httpMaxRetries(0)
                .httpConnectTimeoutMs(500)
                .httpRequestTimeoutMs(1000)
                .build();
    }

    private static String capture(AppConfig config, boolean[] result) {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (PrintStream out = new PrintStream(buffer, true, StandardCharsets.UTF_8)) {
            result[0] = BasalamAuthCheck.run(config, out);
        }
        return buffer.toString(StandardCharsets.UTF_8);
    }

    @Test
    void successfulCheckUsesGetMeAndPrintsOnlySafeStatus() {
        boolean[] ok = new boolean[1];
        String output = capture(config(ACCESS), ok);

        assertTrue(ok[0]);
        assertEquals(1, hits.get());
        assertEquals(List.of("/v1/users/me"), paths);
        assertEquals("Bearer " + ACCESS, authHeaders.get(0));
        assertEquals("true", withOutVendorHeaders.get(0));
        assertTrue(output.contains("GET /v1/users/me: OK (user id 4242)"));
        assertTrue(output.contains("RESULT: Basalam authentication VERIFIED."));
        assertTrue(output.contains("configured (hidden)"));
        assertTrue(output.contains("BASALAM_REFRESH_TOKEN"));
        assertFalse(output.contains(ACCESS));
        assertFalse(output.contains(REFRESH));
        assertFalse(output.contains("نام حساس"));
        assertFalse(output.contains("09120000000"));
        assertFalse(output.contains("secret-profile@example.test"));
        assertFalse(output.contains("\"id\""));
    }

    @Test
    void missingTokenFailsClearlyWithoutAnyNetworkRequest() {
        boolean[] ok = new boolean[1];
        String output = capture(config("   "), ok);

        assertFalse(ok[0]);
        assertEquals(0, hits.get());
        assertTrue(paths.isEmpty());
        assertTrue(output.contains("NOT CONFIGURED"));
        assertTrue(output.contains("FAIL: BASALAM_ACCESS_TOKEN is missing"));
        assertTrue(output.contains("RESULT: Basalam authentication FAILED."));
        assertFalse(output.contains(ACCESS));
        assertFalse(output.contains(REFRESH));
    }

    @Test
    void authAndForbiddenFailuresPrintSafeDiagnosticsWithoutLeakingSecrets() {
        for (int code : List.of(401, 403)) {
            hits.set(0);
            paths.clear();
            authHeaders.clear();
            status = code;
            responseBody = "{\"http_status\":" + code + ",\"message\":\"failure containing " + ACCESS + " and "
                    + REFRESH + " and profile-secret@example.test\",\"errors\":[]}";

            boolean[] ok = new boolean[1];
            String output = capture(config(ACCESS), ok);

            assertFalse(ok[0]);
            assertEquals(1, hits.get());
            assertEquals(List.of("/v1/users/me"), paths);
            String expectedKind = code == 401 ? "AUTH" : "FORBIDDEN";
            assertTrue(output.contains("FAIL " + expectedKind + " (HTTP " + code + ")"), output);
            assertTrue(output.contains("RESULT: Basalam authentication FAILED."));
            assertFalse(output.contains(ACCESS));
            assertFalse(output.contains(REFRESH));
            assertFalse(output.contains("profile-secret@example.test"));
            assertFalse(output.contains("failure containing"));
        }
    }
}
