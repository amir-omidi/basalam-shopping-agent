package com.basalam.internalcheckout.gateway;

import com.basalam.internalcheckout.domain.CheckoutEndpoint;
import com.basalam.internalcheckout.domain.CheckoutRequestPreview;
import com.basalam.internalcheckout.domain.GatewayResponse;
import com.basalam.util.Json;

/**
 * Deterministic local mock gateway. Supports synthetic success, simulated failure, and an
 * intentionally unknown response shape for parser/UI tests. No network access exists here.
 */
public final class MockCheckoutGateway implements CheckoutGateway {
    @Override
    public String name() {
        return "mock";
    }

    @Override
    public GatewayResponse execute(CheckoutEndpoint endpoint, CheckoutRequestPreview preview, String scenario) {
        String mode = scenario == null || scenario.isBlank() ? "success" : scenario.trim();
        return switch (mode) {
            case "success" -> GatewayResponse.mock(MockCheckoutFixtures.forOperation(endpoint.id()));
            case "http-error" -> GatewayResponse.mockFailure(
                    "MOCK_SIMULATED_HTTP_ERROR",
                    "خطای شبیه‌سازی‌شدهٔ سرور mock برای آزمون نگاشت خطا.");
            case "unknown-response" -> GatewayResponse.mock(Json.parse(
                    "{\"unexpected_root\":{\"unmapped_field\":true},\"traceId\":\"mock-trace\"}"));
            default -> GatewayResponse.mockFailure(
                    "MOCK_UNKNOWN_SCENARIO",
                    "سناریوی mock ناشناخته است؛ فقط success، http-error و unknown-response مجاز هستند.");
        };
    }
}
