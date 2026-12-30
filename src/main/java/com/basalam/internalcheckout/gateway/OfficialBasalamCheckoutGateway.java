package com.basalam.internalcheckout.gateway;

import com.basalam.internalcheckout.domain.CheckoutEndpoint;
import com.basalam.internalcheckout.domain.CheckoutRequestPreview;
import com.basalam.internalcheckout.domain.GatewayResponse;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Optional live read-only gateway for official openapi.basalam.com GET endpoints using the
 * existing BASALAM_ACCESS_TOKEN. No official payment, wallet POST, Spend Credit, or customer-order
 * mutation is implemented here. On-disk state-changing endpoints are blocked before this class.
 */
public final class OfficialBasalamCheckoutGateway implements CheckoutGateway {
    private final String officialToken;

    public OfficialBasalamCheckoutGateway(String officialToken) {
        this.officialToken = officialToken == null ? "" : officialToken.trim();
    }

    @Override
    public String name() {
        return "official-basalam";
    }

    @Override
    public GatewayResponse execute(CheckoutEndpoint endpoint, CheckoutRequestPreview preview, String scenario) {
        if (!endpoint.official()) {
            return GatewayResponse.liveFailure("WRONG_GATEWAY", "این عملیات متعلق به درگاه رسمی نیست.");
        }
        if (officialToken.isBlank()) {
            return GatewayResponse.skippedMissingCredentials();
        }
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Authorization", "Bearer " + officialToken);
        return LiveGatewaySupport.get(endpoint, preview, headers);
    }
}
