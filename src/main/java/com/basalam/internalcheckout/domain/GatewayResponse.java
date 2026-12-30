package com.basalam.internalcheckout.domain;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Raw gateway result before response parsing/redaction. Gateways never expose credential values.
 */
public record GatewayResponse(
        boolean synthetic,
        boolean skipped,
        boolean missingCredentials,
        Integer httpStatus,
        String contentType,
        JsonNode body,
        String errorCode,
        String errorMessage) {

    public static GatewayResponse mock(JsonNode body) {
        return new GatewayResponse(true, false, false, 200, "application/json", body, null, null);
    }

    public static GatewayResponse mockFailure(String code, String message) {
        return new GatewayResponse(true, false, false, 502, "application/json", null, code, message);
    }

    public static GatewayResponse skippedMissingCredentials() {
        return new GatewayResponse(false, true, true, null, null, null,
                "SKIPPED_MISSING_CREDENTIALS", "اعتبارنامهٔ لازم برای اجرای زندهٔ فقط‌خواندنی تنظیم نشده است؛ هیچ درخواست شبکه‌ای ارسال نشد.");
    }

    public static GatewayResponse live(Integer status, String contentType, JsonNode body) {
        return new GatewayResponse(false, false, false, status, contentType, body, null, null);
    }

    public static GatewayResponse liveFailure(String code, String message) {
        return new GatewayResponse(false, false, false, null, null, null, code, message);
    }
}
