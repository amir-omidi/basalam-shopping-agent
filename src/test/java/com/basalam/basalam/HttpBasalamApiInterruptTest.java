package com.basalam.basalam;

import com.basalam.config.AppConfig;
import com.basalam.support.TestData;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.SSLSession;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Milestone 4.1 regression coverage for F3: an interrupted transport IOException must
 * map to TIMEOUT, preserve the interrupt flag, and stop retries (never become NETWORK).
 */
class HttpBasalamApiInterruptTest {
    private static AppConfig config(int maxRetries) {
        return TestData.config()
                .basalamBaseUrl("http://127.0.0.1:1")
                .basalamToken("test-token")
                .httpRequestTimeoutMs(1000)
                .httpMaxRetries(maxRetries)
                .build();
    }

    private static HttpResponse<String> response(int status, String body) {
        return new HttpResponse<>() {
            @Override
            public int statusCode() {
                return status;
            }

            @Override
            public HttpRequest request() {
                return null;
            }

            @Override
            public Optional<HttpResponse<String>> previousResponse() {
                return Optional.empty();
            }

            @Override
            public HttpHeaders headers() {
                return HttpHeaders.of(Map.<String, List<String>>of(), (name, value) -> true);
            }

            @Override
            public String body() {
                return body;
            }

            @Override
            public Optional<SSLSession> sslSession() {
                return Optional.empty();
            }

            @Override
            public URI uri() {
                return URI.create("http://127.0.0.1:1");
            }

            @Override
            public HttpClient.Version version() {
                return HttpClient.Version.HTTP_1_1;
            }
        };
    }

    @Test
    void interruptedIOExceptionOnFinalAttemptMapsToTimeoutAndPreservesInterruptFlag() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        HttpBasalamApi api = new HttpBasalamApi(config(0)) {
            @Override
            protected HttpResponse<String> dispatch(HttpRequest request,
                                                    HttpResponse.BodyHandler<String> handler) throws IOException {
                calls.incrementAndGet();
                Thread.currentThread().interrupt();
                throw new IOException("interrupted transport");
            }
        };
        AtomicReference<Throwable> error = new AtomicReference<>();
        AtomicBoolean interruptPreserved = new AtomicBoolean();
        Thread worker = new Thread(() -> {
            try {
                api.listCategories();
            } catch (Throwable t) {
                error.set(t);
            } finally {
                interruptPreserved.set(Thread.currentThread().isInterrupted());
            }
        }, "basalam-interrupted-final");
        worker.start();
        worker.join(3000);
        assertFalse(worker.isAlive(), "worker did not finish");
        assertNotNull(error.get());
        assertTrue(error.get() instanceof BasalamException be && be.kind() == BasalamException.Kind.TIMEOUT,
                "interrupted IOException must map to TIMEOUT, got " + error.get());
        assertTrue(interruptPreserved.get(), "interrupt status must be preserved");
        assertEquals(1, calls.get(), "no retry may be sent after interrupted IOException");
    }

    @Test
    void interruptedIOExceptionAfterRetryableAttemptStopsWithoutExtraRetry() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        HttpBasalamApi api = new HttpBasalamApi(config(1)) {
            @Override
            protected HttpResponse<String> dispatch(HttpRequest request,
                                                    HttpResponse.BodyHandler<String> handler) throws IOException {
                if (calls.incrementAndGet() == 1) {
                    return response(500, "{\"detail\":\"fail\"}");
                }
                Thread.currentThread().interrupt();
                throw new IOException("interrupted after retry");
            }
        };
        AtomicReference<Throwable> error = new AtomicReference<>();
        AtomicBoolean interruptPreserved = new AtomicBoolean();
        Thread worker = new Thread(() -> {
            try {
                api.listCategories();
            } catch (Throwable t) {
                error.set(t);
            } finally {
                interruptPreserved.set(Thread.currentThread().isInterrupted());
            }
        }, "basalam-interrupted-retry");
        worker.start();
        worker.join(3000);
        assertFalse(worker.isAlive(), "worker did not finish");
        assertNotNull(error.get());
        assertTrue(error.get() instanceof BasalamException be && be.kind() == BasalamException.Kind.TIMEOUT,
                "interrupted retry IOException must map to TIMEOUT, got " + error.get());
        assertTrue(interruptPreserved.get(), "interrupt status must be preserved");
        assertEquals(2, calls.get(), "exactly the initial attempt and interrupted retry may run");
    }
}
