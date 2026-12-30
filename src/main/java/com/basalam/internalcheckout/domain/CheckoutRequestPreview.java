package com.basalam.internalcheckout.domain;

import java.util.Map;

/**
 * Backend-generated request preview. Header values never contain real secrets;
 * the gateway injects credentials only at execution time.
 */
public record CheckoutRequestPreview(
        String operation,
        String method,
        String baseUrl,
        String resolvedPath,
        String url,
        Map<String, Object> headersDescription,
        Map<String, String> query,
        Object body,
        CheckoutEvidence evidence,
        String sideEffect,
        boolean executionAllowed,
        boolean liveReadOnlyAllowed,
        String executionReason,
        boolean payloadSemanticsVerified,
        String payloadUncertainty,
        String wrapperBehavior,
        String destination) {
}
