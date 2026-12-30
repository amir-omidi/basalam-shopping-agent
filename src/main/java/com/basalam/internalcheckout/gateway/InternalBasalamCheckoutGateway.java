package com.basalam.internalcheckout.gateway;

import com.basalam.internalcheckout.config.CheckoutCredentials;
import com.basalam.internalcheckout.domain.CheckoutEndpoint;
import com.basalam.internalcheckout.domain.CheckoutRequestPreview;
import com.basalam.internalcheckout.domain.GatewayResponse;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Optional live read-only gateway for internal services.basalam.com / order-stage-1.basalam.com
 * GET endpoints. Missing environment credentials skip with zero network requests. No state-changing
 * endpoint can ever reach the HTTP client.
 */
public final class InternalBasalamCheckoutGateway implements CheckoutGateway {
    private final CheckoutCredentials credentials;

    public InternalBasalamCheckoutGateway(CheckoutCredentials credentials) {
        this.credentials = credentials == null ? new CheckoutCredentials("", "") : credentials;
    }

    @Override
    public String name() {
        return "internal-basalam";
    }

    @Override
    public GatewayResponse execute(CheckoutEndpoint endpoint, CheckoutRequestPreview preview, String scenario) {
        if (endpoint.official()) {
            return GatewayResponse.liveFailure("WRONG_GATEWAY", "این عملیات متعلق به درگاه داخلی نیست.");
        }
        if (!credentials.internalConfigured()) {
            return GatewayResponse.skippedMissingCredentials();
        }
        Map<String, String> headers = new LinkedHashMap<>();
        if (!credentials.internalBearerToken().isBlank()) {
            headers.put("Authorization", "Bearer " + credentials.internalBearerToken());
        }
        if (!credentials.internalCookie().isBlank()) {
            headers.put("Cookie", credentials.internalCookie());
        }
        headers.put("X-Client-Info",
                "{\"platform\":\"web\",\"project\":\"dalan\",\"name\":\"web.public\",\"version\":\"4.0.39\",\"deviceId\":\"internal-checkout-module\"}");
        return LiveGatewaySupport.get(endpoint, preview, headers);
    }
}
