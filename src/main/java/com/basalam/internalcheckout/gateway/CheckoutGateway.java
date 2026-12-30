package com.basalam.internalcheckout.gateway;

import com.basalam.internalcheckout.domain.CheckoutEndpoint;
import com.basalam.internalcheckout.domain.CheckoutRequestPreview;
import com.basalam.internalcheckout.domain.GatewayResponse;

/**
 * Execution gateway abstraction. Real writes are never implemented by any gateway.
 */
public interface CheckoutGateway {
    default String name() {
        return "custom";
    }

    GatewayResponse execute(CheckoutEndpoint endpoint, CheckoutRequestPreview preview, String scenario);
}
