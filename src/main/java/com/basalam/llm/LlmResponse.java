package com.basalam.llm;

public record LlmResponse(LlmMessage message, LlmUsage usage, String finishReason) {
    public LlmResponse {
        usage = usage == null ? LlmUsage.zero() : usage;
        finishReason = normalizeFinishReason(finishReason);
    }

    /**
     * Backward-compatible constructor for callers that do not have provider finish metadata.
     */
    public LlmResponse(LlmMessage message, LlmUsage usage) {
        this(message, usage, null);
    }

    private static String normalizeFinishReason(String finishReason) {
        if (finishReason == null) {
            return null;
        }
        String normalized = finishReason.strip();
        return normalized.isEmpty() ? null : normalized;
    }
}
