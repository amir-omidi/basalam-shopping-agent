package com.basalam.internalcheckout.domain;

import java.util.List;
import java.util.Map;

public record CheckoutExecutionResult(
        String operation,
        String mode,
        String status,
        String evidence,
        boolean executed,
        boolean synthetic,
        Integer httpStatus,
        String contentType,
        CheckoutRequestPreview request,
        Map<String, Object> parsedResponse,
        Object rawResponse,
        List<String> unknownFields,
        boolean unknownResponseStructure,
        List<String> limitations,
        String message) {

    public boolean mockResult() {
        return "MOCK_RESULT".equals(status);
    }

    public boolean liveResult() {
        return "LIVE_READ_ONLY_RESULT".equals(status);
    }
}
