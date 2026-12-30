package com.basalam.internalcheckout;

import com.basalam.internalcheckout.config.CheckoutCredentials;
import com.basalam.internalcheckout.config.CheckoutEndpointRegistry;
import com.basalam.internalcheckout.config.CheckoutOperationCatalog;
import com.basalam.internalcheckout.domain.CheckoutEndpoint;
import com.basalam.internalcheckout.domain.CheckoutEvidence;
import com.basalam.internalcheckout.domain.CheckoutExecutionMode;
import com.basalam.internalcheckout.domain.CheckoutExecutionResult;
import com.basalam.internalcheckout.domain.CheckoutRequestPreview;
import com.basalam.internalcheckout.domain.GatewayResponse;
import com.basalam.internalcheckout.gateway.CheckoutGateway;
import com.basalam.internalcheckout.gateway.InternalBasalamCheckoutGateway;
import com.basalam.internalcheckout.gateway.MockCheckoutFixtures;
import com.basalam.internalcheckout.gateway.MockCheckoutGateway;
import com.basalam.internalcheckout.gateway.OfficialBasalamCheckoutGateway;
import com.basalam.internalcheckout.service.CheckoutRedactor;
import com.basalam.internalcheckout.service.CheckoutService;
import com.basalam.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CheckoutServiceTest {
    private final MockCheckoutGateway mock = new MockCheckoutGateway();
    private final CheckoutGateway forbidden = (endpoint, preview, scenario) -> {
        throw new AssertionError("Gateway must not be called for this operation: " + endpoint.id());
    };

    private CheckoutService service(CheckoutGateway live) {
        return new CheckoutService(mock, live, live);
    }

    private JsonNode sample(String operation) {
        return CheckoutOperationCatalog.sampleInput(operation);
    }

    @Test
    void everyBuilderSupportedOperationHasAValidMockSuccessResult() {
        CheckoutService service = service(forbidden);
        int count = 0;
        for (CheckoutEndpoint endpoint : CheckoutEndpointRegistry.all()) {
            if (!endpoint.builderSupported()) continue;
            count++;
            CheckoutExecutionResult result = service.execute(endpoint.id(), CheckoutExecutionMode.MOCK,
                    sample(endpoint.id()), null);
            assertEquals("MOCK_RESULT", result.status(), endpoint.id());
            assertEquals("mock", result.mode(), endpoint.id());
            assertEquals("MOCK TESTED", result.evidence(), endpoint.id());
            assertTrue(result.executed(), endpoint.id());
            assertTrue(result.synthetic(), endpoint.id());
            assertFalse(result.unknownResponseStructure(), endpoint.id());
            assertNotNull(result.request(), endpoint.id());
            assertTrue(result.message().contains("MOCK RESULT"), endpoint.id());
            JsonNode serialized = Json.parse(Json.write(result));
            assertEquals("MOCK_RESULT", serialized.path("status").asText(), endpoint.id());
            assertFalse(serialized.toString().contains("MOCK_REAL_SECRET"), endpoint.id());
        }
        assertEquals(34, count);
    }

    @Test
    void mockFailureUnknownResponseAndUnknownScenarioAreMappedExplicitly() {
        CheckoutService service = service(forbidden);
        CheckoutExecutionResult failure = service.execute("internal.basket.read", CheckoutExecutionMode.MOCK,
                Json.parse("{\"refresh\":false}"), "http-error");
        assertEquals("MOCK_FAILURE", failure.status());
        assertEquals("MOCK TESTED", failure.evidence());
        assertTrue(failure.executed());
        assertTrue(failure.synthetic());
        assertTrue(failure.parsedResponse().get("errorCode").equals("MOCK_SIMULATED_HTTP_ERROR"));

        CheckoutExecutionResult unknown = service.execute("internal.basket.read", CheckoutExecutionMode.MOCK,
                Json.parse("{}"), "unknown-response");
        assertEquals("MOCK_RESULT", unknown.status());
        assertTrue(unknown.unknownResponseStructure());
        assertFalse(unknown.unknownFields().isEmpty());
        assertTrue(unknown.parsedResponse().get("structureStatus").equals("UNKNOWN_RESPONSE_STRUCTURE"));

        CheckoutExecutionResult badScenario = service.execute("internal.basket.read", CheckoutExecutionMode.MOCK,
                Json.parse("{}"), "made-up");
        assertEquals("MOCK_FAILURE", badScenario.status());
        assertTrue(String.valueOf(badScenario.parsedResponse().get("errorCode")).equals("MOCK_UNKNOWN_SCENARIO"));
    }

    @Test
    void unsupportedOperationReturnsNotExecutedAndNeverSynthesizesARequest() {
        CheckoutService service = service(forbidden);
        for (String operation : new String[]{
                "internal.basket.echo-update", "internal.address.create", "internal.address.update",
                "internal.factor.address.update", "internal.factor.method"}) {
            CheckoutExecutionResult result = service.execute(operation, CheckoutExecutionMode.MOCK,
                    Json.parse("{}"), null);
            assertEquals("NOT_EXECUTED", result.status(), operation);
            assertEquals("BLOCKED", result.evidence(), operation);
            assertFalse(result.executed(), operation);
            assertTrue(result.message().startsWith("UNSUPPORTED_OPERATION"), operation);
            assertNotNull(result.limitations(), operation);
        }
    }

    @Test
    void liveStateChangingIsRejectedBeforeAnyGatewayAndThereIsNoBypass() {
        AtomicInteger calls = new AtomicInteger();
        CheckoutGateway counting = (endpoint, preview, scenario) -> {
            calls.incrementAndGet();
            return GatewayResponse.live(200, "application/json",
                    MockCheckoutFixtures.forOperation(endpoint.id()));
        };
        CheckoutService service = service(counting);
        String[] writes = {
                "internal.basket.add-item", "internal.basket.add-batch", "internal.basket.delete-item",
                "internal.factor.create", "internal.factor.payment", "internal.invoice.payment",
                "internal.invoice.delete", "official.invoice.payment",
                "official.wallet.spend-credit", "official.wallet.balance"
        };
        for (String operation : writes) {
            CheckoutExecutionResult result = service.execute(operation, CheckoutExecutionMode.LIVE_STATE_CHANGING,
                    sample(operation), null);
            assertEquals("LIVE_EXECUTION_DISABLED", result.status(), operation);
            assertEquals("BLOCKED", result.evidence(), operation);
            assertFalse(result.executed(), operation);
            assertFalse(result.synthetic(), operation);
            assertEquals("live-state-changing", result.mode(), operation);
            assertTrue(result.message().contains("LIVE_EXECUTION_DISABLED"), operation);

            // Supplying the live-read-only mode cannot unlock a state-changing operation either.
            CheckoutExecutionResult readOnlyAttempt = service.execute(operation, CheckoutExecutionMode.LIVE_READ_ONLY,
                    sample(operation), null);
            assertEquals("LIVE_EXECUTION_DISABLED", readOnlyAttempt.status(), operation);
            assertFalse(readOnlyAttempt.executed(), operation);
        }
        assertEquals(0, calls.get(), "No gateway may be called for blocked writes");
    }

    @Test
    void liveReadOnlyRequiresCredentialsAndSkipsWithZeroNetworkWhenMissing() {
        CheckoutService service = new CheckoutService(mock,
                new InternalBasalamCheckoutGateway(new CheckoutCredentials("", "")),
                new OfficialBasalamCheckoutGateway(""));
        for (String operation : new String[]{"internal.basket.read", "official.basket.read"}) {
            CheckoutExecutionResult result = service.execute(operation, CheckoutExecutionMode.LIVE_READ_ONLY,
                    sample(operation), null);
            assertEquals("SKIPPED_MISSING_CREDENTIALS", result.status(), operation);
            assertEquals("UNVERIFIED", result.evidence(), operation);
            assertFalse(result.executed(), operation);
            assertFalse(result.synthetic(), operation);
            assertTrue(result.message().contains("هیچ درخواست شبکه‌ای"), operation);
        }
        // Also no request for official POST balance even if a token were configured.
        CheckoutExecutionResult balance = service.execute("official.wallet.balance",
                CheckoutExecutionMode.LIVE_READ_ONLY, sample("official.wallet.balance"), null);
        assertEquals("LIVE_EXECUTION_DISABLED", balance.status());
        assertFalse(balance.executed());
    }

    @Test
    void liveReadOnlyResultUsesVerifiedLabelOnlyForActualReadOnlyGatewayResponse() {
        CheckoutGateway live = (endpoint, preview, scenario) -> GatewayResponse.live(
                200, "application/json", MockCheckoutFixtures.forOperation(endpoint.id()));
        CheckoutService service = service(live);
        CheckoutExecutionResult result = service.execute("internal.basket.read",
                CheckoutExecutionMode.LIVE_READ_ONLY, sample("internal.basket.read"), null);
        assertEquals("LIVE_READ_ONLY_RESULT", result.status());
        assertEquals("LIVE READ-ONLY VERIFIED", result.evidence());
        assertTrue(result.executed());
        assertFalse(result.synthetic());
        assertNotNull(result.parsedResponse());
        assertFalse(result.unknownResponseStructure());

        CheckoutExecutionResult unknown = service.execute("internal.basket.read",
                CheckoutExecutionMode.LIVE_READ_ONLY, sample("internal.basket.read"), "unknown-response");
        // Scenario is ignored for live mode; fake gateway still returns fixture.
        assertEquals("LIVE_READ_ONLY_RESULT", unknown.status());
    }

    @Test
    void liveReadOnlyUnknownResponseAndLiveFailureAreReportedConservatively() {
        CheckoutGateway unknown = (endpoint, preview, scenario) -> GatewayResponse.live(
                200, "application/json", Json.parse("{\"unexpected_root\":true}"));
        CheckoutService service = service(unknown);
        CheckoutExecutionResult unknownResult = service.execute("official.basket.read",
                CheckoutExecutionMode.LIVE_READ_ONLY, sample("official.basket.read"), null);
        assertEquals("LIVE_READ_ONLY_RESULT", unknownResult.status());
        assertEquals("LIVE READ-ONLY VERIFIED", unknownResult.evidence());
        assertTrue(unknownResult.unknownResponseStructure());
        assertTrue(unknownResult.limitations().stream().anyMatch(l -> l.contains("ناشناخته")));

        CheckoutGateway failure = (endpoint, preview, scenario) ->
                GatewayResponse.liveFailure("TIMEOUT", "Bearer super-secret-token timed out token=abc123");
        CheckoutService failing = service(failure);
        CheckoutExecutionResult failed = failing.execute("official.basket.read",
                CheckoutExecutionMode.LIVE_READ_ONLY, sample("official.basket.read"), null);
        assertEquals("LIVE_READ_ONLY_FAILED", failed.status());
        assertEquals("UNVERIFIED", failed.evidence());
        assertFalse(failed.executed());
        String serialized = Json.write(failed);
        assertFalse(serialized.contains("super-secret-token"));
        assertFalse(serialized.contains("abc123"));
        assertTrue(failed.message().contains("[REDACTED]"));
    }

    @Test
    void credentialsAndSensitiveResponseValuesAreRedactedFromResultAndErrors() {
        JsonNode body = Json.parse("""
                {"id":7002,"status":{"code":7,"title":"UNPAID"},
                 "authorization":"Bearer mock-secret-token-value",
                 "cookie":"sessionid=mock-cookie-value",
                 "mobile":"09120000000","email":"mock@example.invalid",
                 "address":"mock street","national_id":"0012345678",
                 "note":"contact mock@example.invalid with token=topsecretvalue"}
                """);
        CheckoutGateway gateway = (endpoint, preview, scenario) -> GatewayResponse.mock(body);
        CheckoutService service = new CheckoutService(gateway, forbidden, forbidden);
        CheckoutExecutionResult result = service.execute("internal.invoice.get", CheckoutExecutionMode.MOCK,
                sample("internal.invoice.get"), null);
        assertEquals("MOCK_RESULT", result.status());
        String serialized = Json.write(result);
        for (String secret : new String[]{
                "mock-secret-token-value", "mock-cookie-value", "09120000000",
                "mock@example.invalid", "mock street", "0012345678", "topsecretvalue"}) {
            assertFalse(serialized.contains(secret), "leaked: " + secret);
        }
        assertTrue(serialized.contains("[REDACTED]"));

        JsonNode redacted = CheckoutRedactor.redact(body);
        assertEquals("[REDACTED]", redacted.path("authorization").asText());
        assertEquals("[REDACTED]", redacted.path("cookie").asText());
        assertEquals("[REDACTED]", redacted.path("mobile").asText());
        assertEquals("[REDACTED]", redacted.path("address").asText());
        assertEquals(7002, redacted.path("id").asLong());
        assertTrue(CheckoutRedactor.redactText("Bearer abcdef123456").contains("[REDACTED]"));
        assertTrue(CheckoutRedactor.redactText("password=my-secret-value").contains("[REDACTED]"));
        assertFalse(CheckoutRedactor.redactText("password=my-secret-value").contains("my-secret-value"));
    }

    @Test
    void liveGatewayRejectsWrongGatewayAndNonGetBeforeNetwork() {
        InternalBasalamCheckoutGateway internal =
                new InternalBasalamCheckoutGateway(new CheckoutCredentials("mock-token", ""));
        OfficialBasalamCheckoutGateway official = new OfficialBasalamCheckoutGateway("mock-official");
        CheckoutEndpoint internalRead = CheckoutEndpointRegistry.require("internal.basket.read");
        CheckoutEndpoint internalWrite = CheckoutEndpointRegistry.require("internal.basket.add-item");
        CheckoutEndpoint officialRead = CheckoutEndpointRegistry.require("official.basket.read");

        var builders = new com.basalam.internalcheckout.builder.CheckoutRequestBuilderRegistry();
        var internalPreview = builders.preview(internalRead.id(), sample(internalRead.id()));
        var writePreview = builders.preview(internalWrite.id(), sample(internalWrite.id()));
        var officialPreview = builders.preview(officialRead.id(), sample(officialRead.id()));

        GatewayResponse wrong = official.execute(internalRead, internalPreview, null);
        assertEquals("WRONG_GATEWAY", wrong.errorCode());
        GatewayResponse wrongOfficial = internal.execute(officialRead, officialPreview, null);
        assertEquals("WRONG_GATEWAY", wrongOfficial.errorCode());
        GatewayResponse blockedWrite = internal.execute(internalWrite, writePreview, null);
        assertEquals("LIVE_EXECUTION_DISABLED", blockedWrite.errorCode());
        assertEquals("internal-basalam", internal.name());
        assertEquals("official-basalam", official.name());

        // Host and path allowlists reject tampered previews before any network call.
        CheckoutRequestPreview tamperedUrl = new CheckoutRequestPreview(
                internalPreview.operation(), internalPreview.method(), internalPreview.baseUrl(),
                internalPreview.resolvedPath(), "https://evil.example/web/v1/order/basket",
                internalPreview.headersDescription(), internalPreview.query(), internalPreview.body(),
                internalPreview.evidence(), internalPreview.sideEffect(), internalPreview.executionAllowed(),
                internalPreview.liveReadOnlyAllowed(), internalPreview.executionReason(),
                internalPreview.payloadSemanticsVerified(), internalPreview.payloadUncertainty(),
                internalPreview.wrapperBehavior(), internalPreview.destination());
        assertEquals("URL_NOT_ALLOWED", internal.execute(internalRead, tamperedUrl, null).errorCode());

        CheckoutRequestPreview prefixAttack = new CheckoutRequestPreview(
                internalPreview.operation(), internalPreview.method(), internalPreview.baseUrl(),
                internalPreview.resolvedPath(), "https://services.basalam.com/web/v1/order/basket-evil",
                internalPreview.headersDescription(), internalPreview.query(), internalPreview.body(),
                internalPreview.evidence(), internalPreview.sideEffect(), internalPreview.executionAllowed(),
                internalPreview.liveReadOnlyAllowed(), internalPreview.executionReason(),
                internalPreview.payloadSemanticsVerified(), internalPreview.payloadUncertainty(),
                internalPreview.wrapperBehavior(), internalPreview.destination());
        assertEquals("URL_NOT_ALLOWED", internal.execute(internalRead, prefixAttack, null).errorCode());
    }

    @Test
    void metadataViewsExposeBackendCountersArchitectureAndFindings() {
        CheckoutService service = service(forbidden);
        var overview = service.overview();
        assertEquals("روند بررسی خرید", overview.get("title"));
        assertEquals("در حال بررسی مسیر ثبت سفارش و آماده‌سازی درخواست‌های خرید...", overview.get("subtitle"));
        @SuppressWarnings("unchecked")
        var counters = (java.util.Map<String, Object>) overview.get("counters");
        assertEquals(39L, ((Number) counters.get("totalEndpoints")).longValue());
        assertEquals(34L, ((Number) counters.get("builderSupported")).longValue());
        assertEquals(5L, ((Number) counters.get("unsupportedOperations")).longValue());
        long expectedLive = CheckoutEndpointRegistry.all().stream()
                .filter(CheckoutEndpoint::liveExecutionAllowed).count();
        assertEquals(expectedLive, ((Number) counters.get("liveReadOnlyAllowed")).longValue());
        assertEquals(39L - expectedLive, ((Number) counters.get("liveExecutionBlocked")).longValue());

        var endpoints = service.endpointsView();
        assertEquals(39, endpoints.get("count"));
        // Verify key metadata fields and sample input are present without hardcoding in frontend.
        @SuppressWarnings("unchecked")
        var list = (java.util.List<java.util.Map<String, Object>>) endpoints.get("endpoints");
        for (var row : list) {
            assertNotNull(row.get("purpose"));
            assertNotNull(row.get("evidence"));
            assertNotNull(row.get("implementationStatus"));
            assertNotNull(row.get("testStatus"));
            assertNotNull(row.get("sideEffect"));
            assertNotNull(row.get("liveExecutionAllowed"));
            assertNotNull(row.get("sampleInput"));
            assertNotNull(row.get("inputFields"));
        }

        var capabilities = service.capabilitiesView();
        assertEquals(false, capabilities.get("liveStateChangingSupported"));
        assertEquals("LIVE_EXECUTION_DISABLED", capabilities.get("stateChangingPolicy"));
        var architecture = service.architectureView();
        @SuppressWarnings("unchecked")
        var unresolved = (java.util.List<java.util.Map<String, Object>>) architecture.get("unresolvedTransitions");
        assertTrue(unresolved.stream().anyMatch(t -> "factor_to_payable_invoice".equals(t.get("id"))));
        @SuppressWarnings("unchecked")
        var stages = (java.util.List<java.util.Map<String, Object>>) architecture.get("stages");
        assertEquals(6, stages.size());
        var research = service.researchView();
        @SuppressWarnings("unchecked")
        var findings = (java.util.List<java.util.Map<String, Object>>) research.get("findings");
        assertEquals(5, findings.size());
        assertEquals("LIVE READ-ONLY VERIFIED", CheckoutEvidence.LIVE_READ_ONLY_VERIFIED.label());
    }
}
