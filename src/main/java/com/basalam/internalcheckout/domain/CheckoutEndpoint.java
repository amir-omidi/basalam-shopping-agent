package com.basalam.internalcheckout.domain;

/**
 * Structured endpoint metadata. Every field is derived from the research artifacts:
 * downloaded public frontend bundles for the internal website API and the local
 * official OpenAPI snapshot for the public gateway.
 */
public record CheckoutEndpoint(
        String id,
        String category,
        String method,
        String baseUrl,
        String path,
        String stage,
        String purpose,
        String payloadDescription,
        String responseDescription,
        String authentication,
        String sideEffect,
        CheckoutEvidence evidence,
        String implementationStatus,
        String testStatus,
        boolean liveExecutionAllowed,
        boolean builderSupported,
        boolean mockSupported,
        String limitation,
        String sourceReference) {

    public boolean stateChanging() {
        return "STATE_CHANGING".equals(sideEffect);
    }

    public boolean official() {
        return baseUrl.contains("openapi.basalam.com");
    }
}
